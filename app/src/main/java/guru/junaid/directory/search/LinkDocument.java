package guru.junaid.directory.search;

import guru.junaid.directory.catalog.Link;
import guru.junaid.directory.catalog.LinkStatus;
import guru.junaid.directory.catalog.SearchHit;
import java.util.Locale;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;

@Document(indexName = "links", createIndex = false)
record LinkDocument(
        @Id long id,
        @Field(name = "category_id") long categoryId,
        String url,
        String title,
        String description,
        String status,
        EmbeddedCategory category) {

    private static final EmbeddedCategory NOT_YET_EMBEDDED = new EmbeddedCategory("", "");

    LinkDocument {
        category = category == null ? NOT_YET_EMBEDDED : category;
    }

    Link toLink() {
        return new Link(id, categoryId, url, title, description, LinkStatus.valueOf(status.toUpperCase(Locale.ROOT)));
    }

    SearchHit toSearchHit() {
        return new SearchHit(toLink(), category.path());
    }

    String top() {
        return category.top();
    }

    record EmbeddedCategory(String path, String top) {}
}
