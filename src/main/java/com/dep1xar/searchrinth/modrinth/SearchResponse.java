package com.dep1xar.searchrinth.modrinth;

import java.util.List;

/** Обёртка ответа /v2/search. */
public class SearchResponse {

    public List<ModrinthProject> hits;
    public int offset;
    public int limit;
    public int total_hits;
}
