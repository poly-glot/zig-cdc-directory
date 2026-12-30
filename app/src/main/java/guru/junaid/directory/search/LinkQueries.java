package guru.junaid.directory.search;

import co.elastic.clients.elasticsearch._types.aggregations.Aggregation;
import co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType;
import guru.junaid.directory.catalog.Category;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.client.elc.NativeQueryBuilder;

final class LinkQueries {

    static final String TOPS = "tops";
    static final int CANDIDATES = 100;

    private static final int NEIGHBOURS_EXAMINED = 500;
    private static final int TOPS_LIMIT = 100;
    private static final String PATH_FIELD = "category.path.keyword";
    private static final String TOP_FIELD = "category.top";
    private static final String ALL_OF_THREE_WORDS_THEN_THREE_QUARTERS = "3<75%";
    private static final String EVERY_WORD = "100%";

    private LinkQueries() {}

    static NativeQueryBuilder keyword(String text) {
        return matching(text, ALL_OF_THREE_WORDS_THEN_THREE_QUARTERS);
    }

    static NativeQueryBuilder everyWord(String text) {
        return matching(text, EVERY_WORD);
    }

    private static NativeQueryBuilder matching(String text, String minimumShouldMatch) {
        return NativeQuery.builder()
                .withQuery(query -> query.multiMatch(match -> match
                        .query(text)
                        .fields("title^2", "description", "category.path")
                        .type(TextQueryType.CrossFields)
                        .minimumShouldMatch(minimumShouldMatch)));
    }

    static NativeQueryBuilder under(String categoryPath) {
        return NativeQuery.builder()
                .withQuery(query -> query.bool(bool -> bool.filter(filter -> filter.bool(place -> place
                        .should(own -> own.term(term -> term.field(PATH_FIELD).value(categoryPath)))
                        .should(below -> below.prefix(prefix -> prefix
                                .field(PATH_FIELD)
                                .value(categoryPath + Category.PATH_SEPARATOR)))))))
                .withSort(sort -> sort.field(field -> field.field(PATH_FIELD)))
                .withSort(sort -> sort.field(field -> field.field("id")));
    }

    static NativeQueryBuilder semantic(byte[] vector) {
        List<Float> components = components(vector);

        return NativeQuery.builder()
                .withKnnSearches(knn -> knn
                        .field("embedding")
                        .queryVector(components)
                        .k(CANDIDATES)
                        .numCandidates(NEIGHBOURS_EXAMINED));
    }

    static NativeQueryBuilder withTops(NativeQueryBuilder builder, Optional<String> top) {
        top.ifPresent(name -> builder.withFilter(filter -> filter.term(term -> term.field(TOP_FIELD).value(name))));

        return builder.withAggregation(TOPS, tops());
    }

    private static Aggregation tops() {
        return Aggregation.of(aggregation ->
                aggregation.terms(terms -> terms.field(TOP_FIELD).size(TOPS_LIMIT)));
    }

    private static List<Float> components(byte[] vector) {
        List<Float> components = new ArrayList<>(vector.length);

        for (byte component : vector) {
            components.add((float) component);
        }

        return components;
    }
}
