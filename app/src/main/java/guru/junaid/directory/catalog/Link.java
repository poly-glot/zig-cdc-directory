package guru.junaid.directory.catalog;

public record Link(long id, long categoryId, String url, String title, String description, LinkStatus status) {}
