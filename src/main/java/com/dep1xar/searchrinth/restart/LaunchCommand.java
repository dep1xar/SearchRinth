package com.dep1xar.searchrinth.restart;

import com.dep1xar.searchrinth.SearchRinth;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Восстановление команды запуска текущей JVM.
 *
 * ProcessHandle.current().info().commandLine()/arguments() на Windows возвращают
 * Optional.empty (проверено на Win11 + JDK17), поэтому используется каскад:
 *   1) WMI-запрос Win32_Process по своему PID — отдаёт исходную строку целиком;
 *   2) реконструкция из RuntimeMXBean.getInputArguments() + sun.java.command —
 *      кроссплатформенный запасной путь, покрывающий и classpath-, и module-запуск.
 */
public final class LaunchCommand {

    /** Готовая команда: [java, jvmArg..., mainOrModule, gameArg...]. */
    public final List<String> command;

    /** Рабочая директория процесса на момент старта. */
    public final Path workingDirectory;

    private LaunchCommand(List<String> command, Path workingDirectory) {
        this.command = command;
        this.workingDirectory = workingDirectory;
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /**
     * Результат определения кэшируется: WMI-запрос поднимает PowerShell,
     * и делать это повторно (тем более из главного потока) нельзя.
     */
    private static volatile LaunchCommand cached;
    private static volatile boolean detectionDone;

    /** Готов ли результат определения. */
    public static boolean isDetectionDone() {
        return detectionDone;
    }

    /** Кэшированный результат; null = либо не готово, либо определить не удалось. */
    public static LaunchCommand cached() {
        return cached;
    }

    /**
     * Определение с кэшированием. Блокирующий вызов (WMI + запуск процесса),
     * поэтому вызывать только из фонового пула.
     */
    public static synchronized LaunchCommand detectCached() {
        if (detectionDone) {
            return cached;
        }
        cached = detect();
        detectionDone = true;
        return cached;
    }

    /**
     * @return восстановленная команда или null, если ни один способ не сработал —
     *         тогда автоперезапуск предлагать нельзя.
     */
    public static LaunchCommand detect() {
        Path cwd = Path.of("").toAbsolutePath();

        List<String> fromWmi = isWindows() ? viaWmi() : null;
        if (fromWmi != null && !fromWmi.isEmpty()) {
            SearchRinth.LOGGER.debug("Launch command recovered via WMI ({} tokens)", fromWmi.size());
            return new LaunchCommand(fromWmi, cwd);
        }

        List<String> rebuilt = viaRuntimeMxBean();
        if (rebuilt != null && !rebuilt.isEmpty()) {
            SearchRinth.LOGGER.debug("Launch command rebuilt from RuntimeMXBean ({} tokens)", rebuilt.size());
            return new LaunchCommand(rebuilt, cwd);
        }

        SearchRinth.LOGGER.warn("Could not reconstruct launch command; auto-restart disabled");
        return null;
    }

    /** Путь к java-исполняемому файлу текущей JVM. */
    public static String javaBinary() {
        String home = System.getProperty("java.home");
        String exe = isWindows() ? "javaw.exe" : "java";
        Path candidate = Path.of(home, "bin", exe);
        if (!Files.isRegularFile(candidate) && isWindows()) {
            candidate = Path.of(home, "bin", "java.exe");
        }
        return candidate.toString();
    }

    /**
     * Спрашиваем у Windows собственную командную строку через CIM.
     * Возвращается уже разобранный на токены список.
     */
    private static List<String> viaWmi() {
        long pid = ProcessHandle.current().pid();
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                    "(Get-CimInstance Win32_Process -Filter \"ProcessId=" + pid + "\").CommandLine");
            pb.redirectErrorStream(true);

            Process process = pb.start();
            String output;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                output = sb.toString().trim();
            }

            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            if (process.exitValue() != 0 || output.isEmpty()) {
                return null;
            }
            return tokenize(output);
        } catch (Exception e) {
            SearchRinth.LOGGER.debug("WMI command-line lookup failed", e);
            return null;
        }
    }

    /**
     * Сборка команды из данных JVM. getInputArguments() отдаёт -X/-D/--add-opens/
     * --module-path, sun.java.command — main-класс (или module/main) и игровые аргументы,
     * включая --accessToken текущей сессии.
     */
    private static List<String> viaRuntimeMxBean() {
        String mainAndArgs = System.getProperty("sun.java.command");
        if (mainAndArgs == null || mainAndArgs.isBlank()) {
            return null;
        }

        List<String> jvmArgs = ManagementFactory.getRuntimeMXBean().getInputArguments();
        List<String> result = new ArrayList<>();
        result.add(javaBinary());

        boolean hasModulePath = false;
        for (String arg : jvmArgs) {
            // -agentlib/-javaagent от профайлеров и IDE переносить не нужно.
            if (arg.startsWith("-agentlib:") || arg.startsWith("-javaagent:")
                    || arg.startsWith("-agentpath:")) {
                continue;
            }
            if (arg.startsWith("--module-path") || arg.startsWith("-p=")) {
                hasModulePath = true;
            }
            result.add(arg);
        }

        // classpath в getInputArguments() не попадает — добавляем вручную.
        String classPath = System.getProperty("java.class.path");
        boolean moduleLaunch = System.getProperty("jdk.module.main") != null;
        if (classPath != null && !classPath.isBlank() && !moduleLaunch) {
            result.add("-cp");
            result.add(classPath);
        }

        if (moduleLaunch) {
            if (!hasModulePath) {
                String modulePath = System.getProperty("jdk.module.path");
                if (modulePath != null && !modulePath.isBlank()) {
                    result.add("--module-path");
                    result.add(modulePath);
                }
            }
            result.add("-m");
        }

        result.addAll(tokenize(mainAndArgs));
        return result;
    }

    /**
     * Разбор строки на аргументы с учётом кавычек — Windows-команды содержат
     * пути с пробелами, а игровые аргументы могут быть в кавычках.
     */
    static List<String> tokenize(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean started = false;

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
                started = true;
            } else if (Character.isWhitespace(c) && !inQuotes) {
                if (started) {
                    tokens.add(current.toString());
                    current.setLength(0);
                    started = false;
                }
            } else {
                current.append(c);
                started = true;
            }
        }
        if (started) {
            tokens.add(current.toString());
        }
        return tokens;
    }
}
