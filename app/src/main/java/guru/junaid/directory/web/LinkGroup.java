package guru.junaid.directory.web;

import static guru.junaid.directory.catalog.Category.PATH_SEPARATOR;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.SearchHit;
import java.util.LinkedHashMap;
import java.util.List;

record LinkGroup(String below, List<SearchHit> hits) {

    static List<LinkGroup> of(Category category, List<SearchHit> hits) {
        var format = new Format();
        var byPath = hits.stream()
                .collect(groupingBy(SearchHit::categoryPath, LinkedHashMap::new, toList()));

        return byPath.entrySet().stream()
                .map(entry -> new LinkGroup(format.below(category, entry.getKey()), entry.getValue()))
                .toList();
    }

    public long categoryId() {
        return hits.getFirst().link().categoryId();
    }

    public String parents() {
        var last = below.lastIndexOf(PATH_SEPARATOR);

        return last < 0 ? null : below.substring(0, last + PATH_SEPARATOR.length()).strip();
    }

    public String name() {
        var last = below.lastIndexOf(PATH_SEPARATOR);

        return last < 0 ? below : below.substring(last + PATH_SEPARATOR.length());
    }
}
