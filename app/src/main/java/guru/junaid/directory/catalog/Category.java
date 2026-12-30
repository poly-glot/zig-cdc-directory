package guru.junaid.directory.catalog;

import static java.util.Comparator.comparing;

import java.text.Collator;
import java.util.Comparator;
import java.util.Locale;

public record Category(long id, Long parentId, String name, String slug, String path, String top, int linkCount, int subtreeCount) {

    public static final String PATH_SEPARATOR = " › ";
    public static final Comparator<Category> BY_NAME =
            comparing(Category::name, Collator.getInstance(Locale.ROOT)::compare).thenComparing(Category::id);
}
