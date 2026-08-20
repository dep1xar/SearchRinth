package com.dep1xar.searchrinth.restart;

import com.dep1xar.searchrinth.SearchRinth;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Перезапуск игры.
 *
 * Схема: пишем во временную папку argfile с аргументами JVM и скрипт-обёртку,
 * запускаем скрипт отсоединённым процессом, затем корректно гасим игру через
 * Minecraft.stop(). Скрипт ждёт, пока текущий PID исчезнет (иначе новый экземпляр
 * упрётся в session.lock мира и в занятые файлы натив-библиотек), после чего
 * стартует java и удаляет за собой argfile со скриптом.
 */
public final class RestartManager {

    private RestartManager() {
    }

    /**
     * Прогрев определения команды запуска. WMI поднимает PowerShell, поэтому
     * делается один раз в фоновом пуле, чтобы GUI не подвисал на диалоге.
     */
    public static void warmUp() {
        if (LaunchCommand.isDetectionDone()) {
            return;
        }
        com.dep1xar.searchrinth.modrinth.ModrinthApi.executor().execute(LaunchCommand::detectCached);
    }

    /** Есть ли возможность автоперезапуска. До завершения прогрева считаем, что да. */
    public static boolean isSupported() {
        if (!LaunchCommand.isDetectionDone()) {
            warmUp();
            return true;
        }
        return LaunchCommand.cached() != null;
    }

    /**
     * Готовит и запускает перезапуск. Вызывать из главного потока —
     * Minecraft.stop() требует именно его.
     *
     * @return false, если команду запуска восстановить не удалось; игра не тронута
     */
    public static boolean restart() {
        LaunchCommand launch = LaunchCommand.detectCached();
        if (launch == null) {
            return false;
        }

        try {
            long pid = ProcessHandle.current().pid();
            Path dir = Files.createTempDirectory("searchrinth-restart");
            Path argFile = dir.resolve("launch.args");
            Files.write(argFile, buildArgFile(launch.command), StandardCharsets.UTF_8);

            Path script = LaunchCommand.isWindows()
                    ? writeWindowsScript(dir, pid, launch, argFile)
                    : writeUnixScript(dir, pid, launch, argFile);

            List<String> spawn = LaunchCommand.isWindows()
                    ? List.of("cmd.exe", "/c", "start", "\"SearchRinth restart\"", "/min",
                              "cmd.exe", "/c", script.toString())
                    : List.of("/bin/sh", script.toString());

            ProcessBuilder pb = new ProcessBuilder(spawn);
            pb.directory(launch.workingDirectory.toFile());
            // Никаких pipe'ов: игра сейчас умрёт, читать их будет некому.
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            pb.start();

            SearchRinth.LOGGER.info("Restart helper spawned, stopping game (pid {})", pid);
            Minecraft.getInstance().stop();
            return true;
        } catch (IOException e) {
            SearchRinth.LOGGER.error("Failed to prepare restart", e);
            return false;
        }
    }

    /**
     * Формат @argfile: по одному аргументу на строку, значения в кавычках,
     * обратные слэши удваиваются — иначе java-лончер съедает их как escape.
     * Проверено на путях вида D:\mineportative\instances\my inst.
     */
    private static List<String> buildArgFile(List<String> command) {
        List<String> lines = new ArrayList<>();
        // Первый элемент — сам java, он идёт в командную строку, а не в argfile.
        for (int i = 1; i < command.size(); i++) {
            lines.add(quote(command.get(i)));
        }
        return lines;
    }

    private static String quote(String value) {
        return '"' + value.replace("\\", "\\\\") + '"';
    }

    private static Path writeWindowsScript(Path dir, long pid, LaunchCommand launch, Path argFile)
            throws IOException {
        Path script = dir.resolve("restart.cmd");
        String java = launch.command.get(0);

        // Все утилиты вызываем по абсолютным путям через %SystemRoot%: иначе на
        // машинах с Git Bash / MSYS / Cygwin в PATH вместо System32\find.exe
        // подхватывается unix-овый find, проверка PID всегда даёт "процесс мёртв"
        // и новый клиент стартует до закрытия старого.
        String tasklist = "%SystemRoot%\\System32\\tasklist.exe";
        String findstr = "%SystemRoot%\\System32\\findstr.exe";
        String ping = "%SystemRoot%\\System32\\ping.exe";

        // Задержка через ping, а не timeout: timeout требует консольный stdin,
        // а помощник запускается с отброшенными потоками — там он завершается
        // мгновенно (проверено: 156 мс вместо 3 с), и argfile с токеном удалялся
        // раньше, чем новая JVM успевала его прочитать. ping -n N ждёт N-1 секунду.
        String sleep1s = ping + " -n 2 127.0.0.1 >nul 2>&1";
        String sleep4s = ping + " -n 5 127.0.0.1 >nul 2>&1";

        List<String> lines = List.of(
                "@echo off",
                "setlocal",
                "rem Ждём завершения процесса игры, иначе новый клиент упрётся в занятые файлы.",
                ":waitloop",
                tasklist + " /FI \"PID eq " + pid + "\" /NH | " + findstr
                        + " /r /c:\"[^0-9]" + pid + "[^0-9]\" >nul 2>&1",
                "if not errorlevel 1 (",
                "  " + sleep1s,
                "  goto waitloop",
                ")",
                "cd /d \"" + launch.workingDirectory + "\"",
                "start \"\" \"" + java + "\" \"@" + argFile + "\"",
                "rem Argfile содержит accessToken — удаляем, но только после того,",
                "rem как новая JVM его прочитала.",
                sleep4s,
                "del /q \"" + argFile + "\" >nul 2>&1",
                "(goto) 2>nul & rmdir /s /q \"" + dir + "\"");

        Files.write(script, lines, StandardCharsets.UTF_8);
        return script;
    }

    private static Path writeUnixScript(Path dir, long pid, LaunchCommand launch, Path argFile)
            throws IOException {
        Path script = dir.resolve("restart.sh");
        String java = launch.command.get(0);

        List<String> lines = List.of(
                "#!/bin/sh",
                "# Ждём завершения процесса игры.",
                "while kill -0 " + pid + " 2>/dev/null; do sleep 1; done",
                "cd \"" + launch.workingDirectory + "\" || exit 1",
                "\"" + java + "\" \"@" + argFile + "\" &",
                "# Argfile содержит accessToken — удаляем сразу после старта.",
                "sleep 2",
                "rm -rf \"" + dir + "\"");

        Files.write(script, lines, StandardCharsets.UTF_8);
        try {
            Files.setPosixFilePermissions(script, Set.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE));
        } catch (UnsupportedOperationException ignored) {
            // Не POSIX-ФС — запускаем через /bin/sh, бит выполнения не нужен.
        }
        return script;
    }
}
