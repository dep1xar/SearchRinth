package com.dep1xar.searchrinth.modrinth;

import java.util.List;

/**
 * Версия проекта (эндпоинт /v2/project/{id}/version).
 * Нас интересует только первый primary-файл и его SHA1 для проверки целостности.
 */
public class ModrinthVersion {

    public String id;
    public String version_number;
    public String name;
    public String version_type;
    public List<VersionFile> files;

    public static class VersionFile {
        public String url;
        public String filename;
        public long size;
        public boolean primary;
        public Hashes hashes;
    }

    public static class Hashes {
        public String sha1;
        public String sha512;
    }

    /** Основной jar версии; если primary не помечен — берём первый доступный. */
    public VersionFile primaryFile() {
        if (files == null || files.isEmpty()) {
            return null;
        }
        for (VersionFile f : files) {
            if (f.primary && f.url != null && f.filename != null) {
                return f;
            }
        }
        for (VersionFile f : files) {
            if (f.url != null && f.filename != null) {
                return f;
            }
        }
        return null;
    }
}
