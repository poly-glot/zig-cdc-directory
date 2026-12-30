package guru.junaid.directory.search;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.Crumb;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;

@Document(indexName = "categories", createIndex = false)
record CategoryDocument(
        @Id long id,
        @Field(name = "parent_id") Long parentId,
        String name,
        String slug,
        String path,
        @Field(name = "id_path") String idPath,
        String top,
        @Field(name = "link_count") int linkCount,
        @Field(name = "subtree_count") int subtreeCount) {

    static final String NAME_SEPARATOR = " › ";

    Category toCategory() {
        return new Category(id, parentId, name, slug, path, top, linkCount, subtreeCount);
    }

    List<Crumb> ancestors() {
        long[] ids = Arrays.stream(idPath.split("/"))
                .filter(part -> !part.isEmpty())
                .mapToLong(Long::parseLong)
                .toArray();
        String[] names = path.split(NAME_SEPARATOR);

        return IntStream.range(0, ids.length - 1)
                .mapToObj(depth -> new Crumb(ids[depth], names[depth]))
                .toList();
    }
}
