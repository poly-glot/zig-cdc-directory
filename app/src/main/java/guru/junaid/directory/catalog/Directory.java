package guru.junaid.directory.catalog;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface Directory {
    int HITS_PER_PAGE = 10;
    int LINKS_PER_PAGE = 25;
    int LINKS_LISTED = 10_000;

    Store store();
    Set<SearchMode> modes();
    List<Category> topCategories();
    List<Category> children(long id);
    Optional<CategoryPage> category(long id, int page);
    SearchPage search(String text, SearchMode mode, Optional<String> top, int page);
}
