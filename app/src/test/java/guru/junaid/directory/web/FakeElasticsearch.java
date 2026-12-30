package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.CategoryPage;
import guru.junaid.directory.catalog.Directory;
import guru.junaid.directory.catalog.Facet;
import guru.junaid.directory.catalog.Link;
import guru.junaid.directory.catalog.LinkStatus;
import guru.junaid.directory.catalog.SearchHit;
import guru.junaid.directory.catalog.SearchMode;
import guru.junaid.directory.catalog.SearchPage;
import guru.junaid.directory.catalog.Store;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.springframework.dao.DataAccessResourceFailureException;

class FakeElasticsearch implements Directory {

    record Asked(String text, SearchMode mode, Optional<String> top, int page) {
    }

    static final long MISSING = 999;

    private final Category arts = new Category(1, null, "Fake Arts", "arts", "Fake Arts", "Fake Arts", 0, 9);
    private final Category music = new Category(2, 1L, "Fake_Music", "music", "Fake Arts › Fake_Music", "Fake Arts", 9, 9);
    private final Link link = new Link(1, 2, "https://fake.example", "Fake link", "Fake text", LinkStatus.APPROVED);

    private boolean unreachable;
    private Runnable meanwhile;
    private Asked asked;

    FakeElasticsearch() {
        reset();
    }

    void reset() {
        unreachable = false;
        meanwhile = () -> { };
        asked = null;
    }

    void disconnect() {
        unreachable = true;
    }

    void whenAsked(Runnable action) {
        meanwhile = action;
    }

    Asked asked() {
        return asked;
    }

    private void answer() {
        meanwhile.run();

        if (unreachable) {
            throw new DataAccessResourceFailureException("Connection refused");
        }
    }

    @Override
    public Store store() {
        return Store.ELASTICSEARCH;
    }

    @Override
    public Set<SearchMode> modes() {
        return Set.of(SearchMode.values());
    }

    @Override
    public List<Category> topCategories() {
        answer();

        return List.of(arts);
    }

    @Override
    public List<Category> children(long id) {
        return id == arts.id() ? List.of(music) : List.of();
    }

    @Override
    public Optional<CategoryPage> category(long id, int page) {
        answer();

        if (id == MISSING) {
            return Optional.empty();
        }

        if (id == 9) {
            return Optional.of(new CategoryPage(arts, List.of(), many(), List.of(), page, 1));
        }

        return Optional.of(id == music.id()
                ? new CategoryPage(music, List.of(), List.of(), List.of(new SearchHit(link, music.path())), page, 1)
                : new CategoryPage(arts, List.of(), List.of(music), List.of(new SearchHit(link, music.path())), page, 3));
    }

    private List<Category> many() {
        return IntStream.range(100, 142)
                .mapToObj(id -> new Category(id, 9L, "Fake " + id, "s", "Fake " + id, "Fake Arts", 0, id))
                .toList();
    }

    @Override
    public SearchPage search(String text, SearchMode mode, Optional<String> top, int page) {
        answer();
        asked = new Asked(text, mode, top, page);

        return new SearchPage(List.of(new SearchHit(link, "Fake Arts")), 1930,
                List.of(new Facet("Arts", 1402)), page, 193);
    }
}
