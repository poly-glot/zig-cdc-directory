package guru.junaid.directory.catalog;

public interface TextEmbedder {
    byte[] document(String categoryPath, String title, String description);
    byte[] query(String text);
}
