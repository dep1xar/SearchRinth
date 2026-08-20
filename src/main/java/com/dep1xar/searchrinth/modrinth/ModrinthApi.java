package com.dep1xar.searchrinth.modrinth;

import com.dep1xar.searchrinth.SearchRinth;
import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Клиент Modrinth API v2.
 *
 * ВСЕ методы этого класса блокирующие и НЕ должны вызываться из главного потока —
 * для этого есть {@link #executor()}, на котором крутятся все сетевые задачи мода.
 */
public final class ModrinthApi {

    private static final String API_BASE = "https://api.modrinth.com/v2";

    /** Modrinth требует осмысленный User-Agent, иначе агрессивно троттлит. */
    private static final String USER_AGENT = "dep1xar/SearchRinth/1.0.0 (Minecraft 1.20.1 Forge mod)";

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final int SEARCH_LIMIT = 30;

    /**
     * Жёстко зашитая фильтрация: только моды под Forge 1.20.1.
     * Формат facets — массив массивов (внешние элементы = AND, внутренние = OR).
     */
    private static final String FACETS =
            "[[\"versions:1.20.1\"],[\"categories:forge\"],[\"project_type:mod\"]]";

    private static final Gson GSON = new Gson();

    /** Демон-пул: не мешает JVM завершиться при выходе из игры. */
    private static final Executor EXECUTOR = Executors.newFixedThreadPool(3, new ThreadFactory() {
        private final AtomicInteger counter = new AtomicInteger();

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "SearchRinth-Net-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        }
    });

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .executor(EXECUTOR)
            .build();

    private ModrinthApi() {
    }

    public static Executor executor() {
        return EXECUTOR;
    }

    public static HttpClient client() {
        return CLIENT;
    }

    public static HttpRequest.Builder request(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .timeout(TIMEOUT)
                .GET();
    }

    /**
     * Поиск модов. Блокирующий вызов.
     *
     * @throws IOException при сетевой ошибке, не-200 ответе или битом JSON
     */
    public static List<ModrinthProject> search(String query) throws IOException {
        String url = API_BASE + "/search"
                + "?limit=" + SEARCH_LIMIT
                + "&index=relevance"
                + "&facets=" + enc(FACETS)
                + "&query=" + enc(query == null ? "" : query.trim());

        String body = sendForString(url);
        try {
            SearchResponse parsed = GSON.fromJson(body, SearchResponse.class);
            if (parsed == null || parsed.hits == null) {
                return Collections.emptyList();
            }
            return parsed.hits;
        } catch (JsonSyntaxException e) {
            throw new IOException("Malformed search response", e);
        }
    }

    /**
     * Список версий проекта, отфильтрованный сервером по 1.20.1 + Forge.
     * Modrinth возвращает их отсортированными от новых к старым.
     */
    public static ModrinthVersion latestForgeVersion(String projectId) throws IOException {
        String url = API_BASE + "/project/" + enc(projectId) + "/version"
                + "?game_versions=" + enc("[\"1.20.1\"]")
                + "&loaders=" + enc("[\"forge\"]");

        String body = sendForString(url);
        try {
            ModrinthVersion[] versions = GSON.fromJson(body, ModrinthVersion[].class);
            if (versions == null || versions.length == 0) {
                return null;
            }
            // Предпочитаем release, но если их нет — берём самую свежую любую.
            for (ModrinthVersion v : versions) {
                if ("release".equals(v.version_type) && v.primaryFile() != null) {
                    return v;
                }
            }
            for (ModrinthVersion v : versions) {
                if (v.primaryFile() != null) {
                    return v;
                }
            }
            return null;
        } catch (JsonSyntaxException e) {
            throw new IOException("Malformed version response", e);
        }
    }

    private static String sendForString(String url) throws IOException {
        try {
            HttpResponse<String> response =
                    CLIENT.send(request(url).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

            int code = response.statusCode();
            if (code == 429) {
                throw new IOException("Rate limited by Modrinth (429), try again later");
            }
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " from Modrinth");
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Request interrupted", e);
        } catch (IOException e) {
            SearchRinth.LOGGER.warn("Modrinth request failed: {}", url, e);
            throw e;
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
