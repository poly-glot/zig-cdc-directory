package guru.junaid.directory.mysql;

import guru.junaid.directory.catalog.LinkStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface LinkRepository extends JpaRepository<LinkEntity, Long> {

    interface Place {
        Long getId();
        Long getCategoryId();
    }

    @Query("select l.categoryId from LinkEntity l where l.id = :id")
    Optional<Long> categoryIdOf(long id);

    @Query("select l.id as id, l.categoryId as categoryId from LinkEntity l where l.id in :ids")
    List<Place> placesOf(Collection<Long> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from LinkEntity l where l.id = :id")
    Optional<LinkEntity> lockById(long id);

    long countByCategoryId(long categoryId);

    long countByCategoryIdAndStatus(long categoryId, LinkStatus status);

    @Query(value = """
            SELECT * FROM links
            WHERE MATCH(title, description) AGAINST(:terms IN BOOLEAN MODE)
              AND title LIKE :titlePattern
            LIMIT 25
            """, nativeQuery = true)
    List<LinkEntity> findByTitle(String terms, String titlePattern);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update LinkEntity l set l.status = guru.junaid.directory.catalog.LinkStatus.APPROVED
            where l.categoryId = :categoryId and l.status = guru.junaid.directory.catalog.LinkStatus.PENDING
            """)
    int approvePending(long categoryId);
}
