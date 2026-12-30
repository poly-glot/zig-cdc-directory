package guru.junaid.directory.mysql;

import guru.junaid.directory.catalog.LinkStatus;

public record LinkDraft(Long categoryId, String url, String title, String description, LinkStatus status) {}
