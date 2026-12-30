package guru.junaid.directory.catalog;

import java.util.List;

public record CategoryPage(Category category, List<Crumb> crumbs, List<Category> children, List<SearchHit> links, int page, int pages) {}
