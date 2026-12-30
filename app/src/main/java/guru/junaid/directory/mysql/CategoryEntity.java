package guru.junaid.directory.mysql;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.Crumb;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Arrays;
import java.util.List;

@Entity
@Table(name = "categories")
public class CategoryEntity {

    static final String PATH_SEPARATOR = " › ";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "parent_id")
    private Long parentId;

    private String name;

    private String slug;

    private String path;

    @Column(name = "id_path")
    private String idPath;

    private String top;

    @Column(name = "link_count")
    private int linkCount;

    @Column(name = "subtree_count")
    private int subtreeCount;

    protected CategoryEntity() {
    }

    static CategoryEntity childOf(CategoryEntity parent, String name, String slug) {
        var child = new CategoryEntity();
        child.parentId = parent.id;
        child.name = name;
        child.slug = slug;
        child.path = parent.path + PATH_SEPARATOR + name;
        child.idPath = "";
        child.top = parent.top;
        return child;
    }

    void placeUnder(CategoryEntity parent) {
        idPath = parent.idPath + id + "/";
    }

    public Category toCategory() {
        return new Category(id, parentId, name, slug, path, top, linkCount, subtreeCount);
    }

    public Crumb toCrumb() {
        return new Crumb(id, name);
    }

    public List<Long> ancestorIds() {
        var ids = lineageIds();
        return ids.subList(0, ids.size() - 1);
    }

    public List<Long> lineageIds() {
        return Arrays.stream(idPath.split("/"))
                .filter(part -> !part.isEmpty())
                .map(Long::valueOf)
                .toList();
    }

    public Long getId() {
        return id;
    }

    public Long getParentId() {
        return parentId;
    }

    public String getName() {
        return name;
    }

    public String getPath() {
        return path;
    }

    public String getIdPath() {
        return idPath;
    }

    public String getTop() {
        return top;
    }

    public int getLinkCount() {
        return linkCount;
    }

    public int getSubtreeCount() {
        return subtreeCount;
    }
}
