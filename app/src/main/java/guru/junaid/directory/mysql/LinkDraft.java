package guru.junaid.directory.mysql;

import guru.junaid.directory.catalog.LinkStatus;

public record LinkDraft(Long categoryId, String url, String title, String description, LinkStatus status) {

    LinkDraft withDescriptionOr(String stored) {
        return description == null ? new LinkDraft(categoryId, url, title, stored, status) : this;
    }
}
