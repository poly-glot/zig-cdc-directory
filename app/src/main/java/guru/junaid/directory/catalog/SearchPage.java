package guru.junaid.directory.catalog;

import java.util.List;

public record SearchPage(List<SearchHit> hits, long total, List<Facet> facets, int page, int pages) {}
