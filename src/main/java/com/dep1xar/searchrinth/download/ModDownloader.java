package com.dep1xar.searchrinth.download;

import com.dep1xar.searchrinth.SearchRinth;
import com.dep1xar.searchrinth.modrinth.ModrinthApi;
import com.dep1xar.searchrinth.modrinth.ModrinthVersion;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Скачивание и установка модов.
 *
 * Все сетевые операции и файловый I/O выполняются на пуле {@link ModrinthApi#executor()};
 * рендер-поток только читает прогресс из {@link DownloadTask}.
 */
public final class ModDownloader {

    private static final int BUFFER_SIZE = 64 * 1024;

    private static final Map<String, DownloadTask> TASKS = new ConcurrentHashMap<>();
    private static final Set<String> INSTALLED_THIS_SESSION =
            Collections.synchronizedSet(new HashSet<>());

    private ModDownloader() {
    }

    /**
     * Папка mods. Берётся только из FMLPaths — путь зависит от лаунчера
     * (портативные сборки, MultiMC/Prism-инстансы), угадывать .minecraft нельзя.
     */
    public static Path modsDirectory() {
        return FMLPaths.MODSDIR.get();
    }

    public static DownloadTask taskFor(String projectId) {
        return TASKS.computeIfAbsent(projectId, DownloadTask::new);
    }

    public static int installedCount() {
        return INSTALLED_THIS_SESSION.size();
    }

    public static boolean hasInstalledAnything() {
        return !INSTALLED_THIS_SESSION.isEmpty();
    }

    /**
     * Запускает установку в фоне. Повторный вызов для уже качающегося проекта игнорируется.
     */
    public static void install(String projectId, String displayName) {
        DownloadTask task = taskFor(projectId);
        if (task.isBusy() || task.isDone()) {
            return;
        }

        task.resetProgress();
        task.setState(DownloadState.RESOLVING);

        ModrinthApi.executor().execute(() -> {
            try {
                ModrinthVersion version = ModrinthApi.latestForgeVersion(projectId);
                if (version == null) {
                    task.fail("no_version");
                    return;
                }

                ModrinthVersion.VersionFile file = version.primaryFile();
                if (file == null) {
                    task.fail("no_version");
                    return;
                }

                downloadToMods(task, file);
                INSTALLED_THIS_SESSION.add(projectId);
                SearchRinth.LOGGER.info("Installed {} -> {}", displayName, file.filename);
            } catch (IOException e) {
                SearchRinth.LOGGER.warn("Install failed for {}", projectId, e);
                task.fail(shortMessage(e));
            } catch (RuntimeException e) {
                SearchRinth.LOGGER.error("Unexpected install failure for {}", projectId, e);
                task.fail(shortMessage(e));
            }
        });
    }

    /**
     * Стриминговая загрузка в .part-файл рядом с целью, затем проверка SHA1
     * и атомарное перемещение. Игра никогда не видит недокачанный jar.
     */
    private static void downloadToMods(DownloadTask task, ModrinthVersion.VersionFile file) throws IOException {
        Path modsDir = modsDirectory();
        Files.createDirectories(modsDir);

        String safeName = sanitizeFileName(file.filename);
        Path target = modsDir.resolve(safeName);
        if (Files.exists(target)) {
            // Мод уже стоит — считаем задачу выполненной, файл не перезаписываем.
            task.succeed(safeName);
            return;
        }

        Path part = modsDir.resolve(safeName + ".part");
        Files.deleteIfExists(part);

        task.setState(DownloadState.DOWNLOADING);
        if (file.size > 0L) {
            task.setTotal(file.size);
        }

        MessageDigest sha1 = newSha1();

        try {
            HttpResponse<InputStream> response = ModrinthApi.client().send(
                    ModrinthApi.request(file.url).build(),
                    HttpResponse.BodyHandlers.ofInputStream());

            int code = response.statusCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " while downloading");
            }

            // Content-Length надёжнее размера из API, если он есть.
            response.headers().firstValueAsLong("content-length")
                    .ifPresent(len -> {
                        if (len > 0L) {
                            task.setTotal(len);
                        }
                    });

            try (InputStream in = response.body();
                 var out = Files.newOutputStream(part)) {

                byte[] buffer = new byte[BUFFER_SIZE];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    if (sha1 != null) {
                        sha1.update(buffer, 0, read);
                    }
                    task.addTransferred(read);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            safeDelete(part);
            throw new IOException("Download interrupted", e);
        } catch (IOException e) {
            safeDelete(part);
            throw e;
        }

        task.setState(DownloadState.VERIFYING);
        if (sha1 != null && file.hashes != null && file.hashes.sha1 != null) {
            String actual = toHex(sha1.digest());
            if (!actual.equalsIgnoreCase(file.hashes.sha1)) {
                safeDelete(part);
                throw new IOException("Checksum mismatch");
            }
        }

        try {
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            safeDelete(part);
            throw e;
        }

        task.succeed(safeName);
    }

    /** Имя файла приходит извне — вырезаем всё, что может уйти за пределы папки mods. */
    private static String sanitizeFileName(String raw) {
        String name = raw == null ? "" : raw;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            name = "downloaded-mod.jar";
        }
        if (!name.toLowerCase(Locale.ROOT).endsWith(".jar")) {
            name = name + ".jar";
        }
        return name;
    }

    private static MessageDigest newSha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            SearchRinth.LOGGER.warn("SHA-1 unavailable, skipping checksum verification");
            return null;
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static void safeDelete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // Остаток .part не критичен: Forge грузит только *.jar.
        }
    }

    private static String shortMessage(Exception e) {
        String msg = e.getMessage();
        if (msg == null || msg.isBlank()) {
            return e.getClass().getSimpleName();
        }
        return msg.length() > 60 ? msg.substring(0, 57) + "..." : msg;
    }
}
