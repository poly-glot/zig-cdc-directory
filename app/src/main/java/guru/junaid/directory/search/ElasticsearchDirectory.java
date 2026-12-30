package guru.junaid.directory.search;

import static java.util.Comparator.comparing;
import static java.util.Comparator.reverseOrder;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.CategoryPage;
import guru.junaid.directory.catalog.Directory;
import guru.junaid.directory.catalog.Facet;
import guru.junaid.directory.catalog.SearchHit;
import guru.junaid.directory.catalog.SearchMode;
import guru.junaid.directory.catalog.SearchPage;
import guru.junaid.directory.catalog.Store;
import guru.junaid.directory.catalog.TextEmbedder;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.elasticsearch.client.elc.ElasticsearchAggregations;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.client.elc.NativeQueryBuilder;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.stereotype.Component;

@Component("elasticsearch")
class ElasticsearchDirectory implements Directory {

    private static final int HITS_PER_PAGE = 10;
    private static final int RESULT_WINDOW = LINKS_LISTED;
    private static final Pageable WHOLE_WINDOW = PageRequest.of(0, RESULT_WINDOW);
    private static final Pageable CANDIDATES = PageRequest.of(0, LinkQueries.CANDIDATES);

    private final ElasticsearchOperations operations;
    private final TextEmbedder embedder;

    ElasticsearchDirectory(ElasticsearchOperations operations, TextEmbedder embedder) {
        this.operations = operations;
        this.embedder = embedder;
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
        return categories(NativeQuery.builder()
                .withQuery(query -> query.bool(bool -> bool
                        .mustNot(parent -> parent.exists(exists -> exists.field("parent_id"))))));
    }

    @Override
    public List<Category> children(long id) {
        return categories(NativeQuery.builder()
                .withQuery(query -> query.term(term -> term.field("parent_id").value(id))));
    }

    @Override
    public Optional<CategoryPage> category(long id, int page) {
        return Optional.ofNullable(operations.get(Long.toString(id), CategoryDocument.class))
                .map(category -> categoryPage(category, page));
    }

    @Override
    public SearchPage search(String text, SearchMode mode, Optional<String> top, int page) {
        if (text.isBlank()) {
            return new SearchPage(List.of(), 0, List.of(), 1, 1);
        }

        return switch (mode) {
            case KEYWORD -> countedSearch(LinkQueries.keyword(text), top, page);
            case SEMANTIC -> countedSearch(LinkQueries.semantic(embedder.query(text)), top, page);
            case HYBRID -> hybridSearch(text, top, page);
        };
    }

    private CategoryPage categoryPage(CategoryDocument category, int requested) {
        FoundLinks links = findLinks(LinkQueries.under(category.path()), requested, LINKS_PER_PAGE);

        return new CategoryPage(
                category.toCategory(),
                category.ancestors(),
                children(category.id()),
                contents(links.found()).stream().map(LinkDocument::toSearchHit).toList(),
                links.page(),
                links.pages());
    }

    private List<Category> categories(NativeQueryBuilder query) {
        SearchHits<CategoryDocument> found =
                operations.search(query.withPageable(WHOLE_WINDOW).build(), CategoryDocument.class);

        return contents(found).stream()
                .map(CategoryDocument::toCategory)
                .sorted(Category.BY_NAME)
                .toList();
    }

    private SearchPage countedSearch(NativeQueryBuilder query, Optional<String> top, int requested) {
        FoundLinks links = findLinks(LinkQueries.withTops(query, top), requested, HITS_PER_PAGE);

        return new SearchPage(
                contents(links.found()).stream().map(LinkDocument::toSearchHit).toList(),
                links.found().getTotalHits(),
                facets(links.found()),
                links.page(),
                links.pages());
    }

    private FoundLinks findLinks(NativeQueryBuilder query, int requested, int size) {
        int page = Math.clamp(requested, 1, RESULT_WINDOW / size);
        NativeQuery counted = query.withPageable(PageRequest.of(page - 1, size)).withTrackTotalHits(true).build();

        SearchHits<LinkDocument> found = operations.search(counted, LinkDocument.class);
        int pages = pages(found.getTotalHits(), size);

        return page > pages ? findLinks(query, pages, size) : new FoundLinks(found, page, pages);
    }

    private SearchPage hybridSearch(String text, Optional<String> top, int requested) {
        List<LinkDocument> byEveryWord = candidates(LinkQueries.everyWord(text));
        List<LinkDocument> byMeaning = candidates(LinkQueries.semantic(embedder.query(text)));
        List<LinkDocument> fused = RankFusion.fuse(List.of(byEveryWord, byMeaning), LinkDocument::id);

        List<LinkDocument> narrowed = top
                .map(name -> fused.stream().filter(link -> name.equals(link.top())).toList())
                .orElse(fused);

        int pages = pages(narrowed.size(), HITS_PER_PAGE);
        int page = Math.clamp(requested, 1, pages);

        List<SearchHit> hits = narrowed.stream()
                .skip((page - 1L) * HITS_PER_PAGE)
                .limit(HITS_PER_PAGE)
                .map(LinkDocument::toSearchHit)
                .toList();

        return new SearchPage(hits, narrowed.size(), facets(fused), page, pages);
    }

    private List<LinkDocument> candidates(NativeQueryBuilder query) {
        return contents(operations.search(query.withPageable(CANDIDATES).build(), LinkDocument.class));
    }

    private static List<Facet> facets(SearchHits<LinkDocument> found) {
        var aggregations = (ElasticsearchAggregations) found.getAggregations();

        return aggregations.get(LinkQueries.TOPS).aggregation().getAggregate().sterms().buckets().array().stream()
                .map(bucket -> new Facet(bucket.key().stringValue(), bucket.docCount()))
                .toList();
    }

    private static List<Facet> facets(List<LinkDocument> links) {
        return links.stream()
                .filter(link -> !link.top().isEmpty())
                .collect(groupingBy(LinkDocument::top, counting()))
                .entrySet().stream()
                .map(entry -> new Facet(entry.getKey(), entry.getValue()))
                .sorted(comparing(Facet::count, reverseOrder()).thenComparing(Facet::top))
                .toList();
    }

    private static <T> List<T> contents(SearchHits<T> found) {
        return found.stream().map(hit -> hit.getContent()).toList();
    }

    private static int pages(long total, int size) {
        return Math.clamp(Math.ceilDiv(total, size), 1, RESULT_WINDOW / size);
    }

    private record FoundLinks(SearchHits<LinkDocument> found, int page, int pages) {}
}
