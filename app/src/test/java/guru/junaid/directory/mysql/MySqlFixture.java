package guru.junaid.directory.mysql;

import static org.testcontainers.utility.MountableFile.forHostPath;

import guru.junaid.directory.catalog.TextEmbedder;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Objects;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.mysql.MySQLContainer;

@TestConfiguration(proxyBeanMethods = false)
public class MySqlFixture {

    public static final long ARTS = 1;
    public static final long MUSIC = 2;
    public static final long GUITAR = 3;
    public static final long BUSINESS = 4;

    @Bean
    @ServiceConnection
    public static MySQLContainer mySqlServer() {
        return new MySQLContainer("mysql:8.4")
                .withDatabaseName("directory")
                .withCopyFileToContainer(forHostPath("../mysql/schema.sql"), "/docker-entrypoint-initdb.d/schema.sql");
    }

    @Bean
    TextEmbedder embedder() {
        return new TextEmbedder() {
            @Override
            public byte[] document(String categoryPath, String title, String description) {
                var vector = new byte[384];
                Arrays.fill(vector, (byte) categoryPath.length());
                ByteBuffer.wrap(vector).putInt(Integer.BYTES, Objects.hash(title, description));

                return vector;
            }

            @Override
            public byte[] query(String text) {
                return new byte[384];
            }
        };
    }

    public static void seed(JdbcClient jdbc) {
        jdbc.sql("DELETE FROM links").update();
        jdbc.sql("UPDATE categories SET parent_id = NULL").update();
        jdbc.sql("DELETE FROM categories").update();

        category(jdbc, ARTS, null, "Arts", "Arts", "/1/", "Arts", 0, 2);
        category(jdbc, MUSIC, ARTS, "Music", "Arts › Music", "/1/2/", "Arts", 0, 2);
        category(jdbc, GUITAR, MUSIC, "Guitar", "Arts › Music › Guitar", "/1/2/3/", "Arts", 2, 2);
        category(jdbc, BUSINESS, null, "Business", "Business", "/4/", "Business", 0, 0);

        link(jdbc, 11, GUITAR, "Slide Guitar Primer", "Lessons for beginners.", "approved");
        link(jdbc, 12, GUITAR, "Open Tunings Handbook", "Charts for slide players.", "approved");
        link(jdbc, 13, GUITAR, "Pending Slide Shop", "Glass slides.", "pending");
        link(jdbc, 14, GUITAR, "Pending Luthier", "Repair notes.", "pending");
        link(jdbc, 15, GUITAR, "Rejected Slide Spam", "Spam.", "rejected");
    }

    public static void fillGuitar(JdbcClient jdbc) {
        jdbc.sql("""
                        INSERT INTO links (id, category_id, url, title, status)
                        WITH RECURSIVE numbers AS (SELECT 0 AS n UNION ALL SELECT n + 1 FROM numbers WHERE n < 99)
                        SELECT 1000 + 100 * tens.n + ones.n, 3, 'u', 'Filler', 'approved' FROM numbers tens JOIN numbers ones
                        """)
                .update();
        jdbc.sql("UPDATE categories SET link_count = link_count + 10000 * (id = 3), subtree_count = subtree_count + 10000 WHERE id < 4")
                .update();
    }

    static void category(JdbcClient jdbc, long id, Long parentId, String name, String path, String idPath,
                                 String top, int linkCount, int subtreeCount) {
        jdbc.sql("""
                        INSERT INTO categories (id, parent_id, name, slug, path, id_path, top, link_count, subtree_count)
                        VALUES (?, ?, ?, LOWER(?), ?, ?, ?, ?, ?)
                        """)
                .params(id, parentId, name, name, path, idPath, top, linkCount, subtreeCount)
                .update();
    }

    static void link(JdbcClient jdbc, long id, long categoryId, String title, String description, String status) {
        jdbc.sql("INSERT INTO links (id, category_id, url, title, description, status) VALUES (?, ?, ?, ?, ?, ?)")
                .params(id, categoryId, "https://" + id + ".example/", title, description, status)
                .update();
    }
}
