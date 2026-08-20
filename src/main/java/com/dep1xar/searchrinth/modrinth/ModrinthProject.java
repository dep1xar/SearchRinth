package com.dep1xar.searchrinth.modrinth;

/**
 * Одна запись выдачи поиска Modrinth (эндпоинт /v2/search).
 * Поля соответствуют JSON-именам ответа — Gson маппит их напрямую.
 */
public class ModrinthProject {

    public String project_id;
    public String slug;
    public String title;
    public String description;
    public String author;
    public long downloads;
    public String icon_url;

    public String displayTitle() {
        return (title == null || title.isBlank()) ? String.valueOf(slug) : title;
    }

    public String displayAuthor() {
        return (author == null || author.isBlank()) ? "—" : author;
    }

    public String displayDescription() {
        return (description == null) ? "" : description;
    }

    /** Идентификатор для запроса версий: project_id надёжнее slug. */
    public String resolveId() {
        return (project_id == null || project_id.isBlank()) ? slug : project_id;
    }
}
