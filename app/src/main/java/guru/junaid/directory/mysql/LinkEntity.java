package guru.junaid.directory.mysql;

import guru.junaid.directory.catalog.Link;
import guru.junaid.directory.catalog.LinkStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Objects;

@Entity
@Table(name = "links")
public class LinkEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "category_id")
    private Long categoryId;

    private String url;

    private String title;

    private String description;

    @Convert(converter = LinkStatusConverter.class)
    private LinkStatus status;

    @Column(length = 384)
    private byte[] embedding;

    protected LinkEntity() {
    }

    static LinkEntity pendingIn(long categoryId) {
        var link = new LinkEntity();
        link.categoryId = categoryId;
        link.status = LinkStatus.PENDING;
        return link;
    }

    boolean isDescribedBy(LinkDraft draft) {
        return Objects.equals(title, draft.title()) && Objects.equals(description, draft.description());
    }

    void write(LinkDraft draft) {
        url = draft.url();
        title = draft.title();
        description = draft.description();
        status = draft.status() == null ? status : draft.status();
    }

    void fileUnder(long categoryId) {
        this.categoryId = categoryId;
    }

    void review(LinkStatus status) {
        this.status = status;
    }

    void embed(byte[] embedding) {
        this.embedding = embedding.clone();
    }

    public Link toLink() {
        return new Link(id, categoryId, url, title, description, status);
    }

    boolean isApproved() {
        return status == LinkStatus.APPROVED;
    }

    public Long getId() {
        return id;
    }

    LinkStatus getStatus() {
        return status;
    }

    public Long getCategoryId() {
        return categoryId;
    }
}
