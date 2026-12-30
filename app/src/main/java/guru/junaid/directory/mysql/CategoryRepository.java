package guru.junaid.directory.mysql;

import guru.junaid.directory.catalog.Crumb;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface CategoryRepository extends JpaRepository<CategoryEntity, Long> {

    List<CategoryEntity> findByParentIdIsNullOrderByName();

    List<CategoryEntity> findByParentIdOrderByName(long parentId);

    default List<CategoryEntity> findByTypedName(String typed, Limit limit) {
        var spaced = SubtreeLinks.escaped(typed.replace('_', ' ').strip()) + "%";

        return findByNameLike(spaced.replace(' ', '_'), spaced, limit);
    }

    default List<CategoryEntity> findByTypedNameOrderByPath(String typed, Limit limit) {
        var spaced = SubtreeLinks.escaped(typed.replace('_', ' ').strip()) + "%";

        return findByNameLikeOrderByPath(spaced.replace(' ', '_'), spaced, limit);
    }

    @Query("""
            select c from CategoryEntity c
            where c.name like :indexed escape '\\' and replace(c.name, '_', ' ') like :spaced escape '\\'
            """)
    List<CategoryEntity> findByNameLike(String indexed, String spaced, Limit limit);

    @Query("""
            select c from CategoryEntity c
            where c.name like :indexed escape '\\' and replace(c.name, '_', ' ') like :spaced escape '\\'
            order by c.path
            """)
    List<CategoryEntity> findByNameLikeOrderByPath(String indexed, String spaced, Limit limit);

    boolean existsByParentId(long parentId);

    @Query("select distinct c.parentId from CategoryEntity c where c.parentId in :ids")
    Set<Long> parentsAmong(Collection<Long> ids);

    default List<Crumb> crumbs(List<Long> ids) {
        var byId = findAllById(ids).stream()
                .collect(Collectors.toMap(CategoryEntity::getId, Function.identity()));

        return ids.stream().map(byId::get).map(CategoryEntity::toCrumb).toList();
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CategoryEntity c where c.id = :id")
    Optional<CategoryEntity> lockById(long id);

    @Query(value = "SELECT UNIX_TIMESTAMP(NOW(6))", nativeQuery = true)
    BigDecimal clock();

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CategoryEntity c set c.linkCount = c.linkCount + :delta where c.id = :id")
    void addToLinkCount(long id, int delta);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CategoryEntity c set c.subtreeCount = c.subtreeCount + :delta where c.id in :ids")
    void addToSubtreeCounts(Collection<Long> ids, int delta);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE categories
            SET name = IF(id = :id, :name, name),
                path = CONCAT(:newPath, SUBSTRING(path, CHAR_LENGTH(:oldPath) + 1)),
                top = :top
            WHERE id_path LIKE CONCAT(:idPath, '%')
            """, nativeQuery = true)
    void renameSubtree(long id, String idPath, String name, String oldPath, String newPath, String top);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE categories
            SET parent_id = IF(id = :id, :parentId, parent_id),
                path = CONCAT(:newPath, SUBSTRING(path, CHAR_LENGTH(:oldPath) + 1)),
                id_path = CONCAT(:newIdPath, SUBSTRING(id_path, CHAR_LENGTH(:oldIdPath) + 1)),
                top = :top
            WHERE id_path LIKE CONCAT(:oldIdPath, '%')
            """, nativeQuery = true)
    void moveSubtree(long id, long parentId, String oldPath, String newPath, String oldIdPath, String newIdPath, String top);
}
