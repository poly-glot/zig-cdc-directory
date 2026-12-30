package guru.junaid.directory.mysql;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeKind;
import guru.junaid.directory.catalog.LinkStatus;
import guru.junaid.directory.catalog.TextEmbedder;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class CatalogAdmin {

    private record Selection(List<LinkEntity> links, Map<Long, CategoryEntity> categories) {}

    private final CategoryRepository categories;
    private final LinkRepository links;
    private final TextEmbedder embedder;

    CatalogAdmin(CategoryRepository categories, LinkRepository links, TextEmbedder embedder) {
        this.categories = categories;
        this.links = links;
        this.embedder = embedder;
    }

    public LinkChange addLink(LinkDraft draft) {
        var category = locked(draft.categoryId());

        return save(LinkEntity.pendingIn(category.getId()), category, category, draft);
    }

    public LinkChange editLink(long linkId, LinkDraft draft) {
        var fromId = categoryIdOf(linkId);
        var toId = draft.categoryId() == null ? fromId : draft.categoryId();
        var first = locked(Math.min(fromId, toId));
        var second = fromId == toId ? first : locked(Math.max(fromId, toId));
        var link = lockedLink(linkId, fromId);

        return fromId < toId ? save(link, first, second, draft) : save(link, second, first, draft);
    }

    public Change deleteLink(long linkId) {
        var category = locked(categoryIdOf(linkId));
        var link = lockedLink(linkId, category.getId());
        var removed = link.isApproved() ? 1 : 0;

        links.delete(link);
        addToCounts(Map.of(category, -removed));

        return change(ChangeKind.LINK_DELETED, category.getId(), List.of(linkId), removed);
    }

    public LinksChange reviewLinks(Collection<Long> linkIds, LinkStatus status) {
        var selection = lockedSelection(linkIds, List.of());
        var changed = selection.links().stream().filter(link -> link.getStatus() != status).toList();
        var isPublished = status == LinkStatus.APPROVED;
        var searched = isPublished ? changed : approved(changed);
        var counts = counts(searched, selection.categories(), isPublished ? 1 : -1);

        changed.forEach(link -> link.review(status));
        addToCounts(counts);

        var kind = isPublished ? ChangeKind.LINK_PUBLISHED : ChangeKind.LINK_WITHDRAWN;

        return linksChange(kind, selection.links().getFirst().getCategoryId(), searched, changed.size(), null);
    }

    public LinksChange moveLinks(Collection<Long> linkIds, long categoryId) {
        var selection = lockedSelection(linkIds, List.of(categoryId));
        var category = selection.categories().get(categoryId);
        var moved = selection.links().stream().filter(link -> link.getCategoryId() != categoryId).toList();
        var searched = approved(moved);
        var counts = counts(searched, selection.categories(), -1);

        counts.put(category, searched.size());
        moved.forEach(link -> refile(link, category));
        addToCounts(counts);

        return linksChange(ChangeKind.LINK_SAVED, categoryId, searched, moved.size(), category.getPath());
    }

    public LinksChange deleteLinks(Collection<Long> linkIds) {
        var selection = lockedSelection(linkIds, List.of());
        var removed = selection.links();
        var searched = approved(removed);

        links.deleteAll(removed);
        addToCounts(counts(searched, selection.categories(), -1));

        return linksChange(ChangeKind.LINK_DELETED, removed.getFirst().getCategoryId(), searched, removed.size(), null);
    }

    public Change approvePending(long categoryId) {
        var category = locked(categoryId);
        var approved = links.approvePending(categoryId);

        addToCounts(Map.of(category, approved));

        return change(ChangeKind.LINKS_APPROVED, categoryId, List.of(), approved);
    }

    public Change rename(long categoryId, String name) {
        var category = locked(categoryId);
        var oldPath = category.getPath();
        var isTop = category.getParentId() == null;
        var newPath = oldPath.substring(0, oldPath.length() - category.getName().length()) + name;
        var top = isTop ? name : category.getTop();

        categories.renameSubtree(categoryId, category.getIdPath(), name, oldPath, newPath, top);

        return change(ChangeKind.CATEGORY_RENAMED, categoryId, List.of(), category.getSubtreeCount());
    }

    public Change move(long categoryId, long parentId) {
        var category = locked(categoryId);
        var parent = locked(parentId);

        if (parent.getIdPath().startsWith(category.getIdPath())) {
            throw new Refusal("A category cannot move under itself or one of its subcategories.");
        }

        var moved = category.getSubtreeCount();
        var oldAncestors = category.ancestorIds();
        var newAncestors = parent.lineageIds();

        categories.moveSubtree(categoryId, parentId,
                category.getPath(), parent.getPath() + CategoryEntity.PATH_SEPARATOR + category.getName(),
                category.getIdPath(), parent.getIdPath() + categoryId + "/",
                parent.getTop());
        addToSubtrees(oldAncestors, -moved);
        addToSubtrees(newAncestors, moved);

        return change(ChangeKind.CATEGORY_MOVED, categoryId, List.of(), moved);
    }

    public Change addCategory(long parentId, String name) {
        var parent = locked(parentId);
        var child = categories.save(CategoryEntity.childOf(parent, name, slug(name)));

        child.placeUnder(parent);

        return change(ChangeKind.CATEGORY_ADDED, child.getId(), List.of(), 0);
    }

    public Change deleteCategory(long categoryId) {
        var category = locked(categoryId);

        if (categories.existsByParentId(categoryId)) {
            throw new Refusal("This category has subcategories. Move or delete them first.");
        }

        var removed = category.getSubtreeCount();
        var ancestors = category.ancestorIds();

        categories.delete(category);
        addToSubtrees(ancestors, -removed);

        return change(ChangeKind.CATEGORY_DELETED, categoryId, List.of(), removed);
    }

    private LinkChange save(LinkEntity link, CategoryEntity from, CategoryEntity to, LinkDraft draft) {
        var wasApproved = link.isApproved();
        var isMoved = !from.getId().equals(to.getId());

        if (isMoved || !link.isDescribedBy(draft)) {
            link.embed(embedder.document(to.getPath(), draft.title(), draft.description()));
        }

        link.write(draft);
        link.fileUnder(to.getId());

        var saved = links.save(link);
        var isApproved = saved.isApproved();

        var counts = new HashMap<CategoryEntity, Integer>();

        counts.merge(from, wasApproved ? -1 : 0, Integer::sum);
        counts.merge(to, isApproved ? 1 : 0, Integer::sum);
        addToCounts(counts);

        var rows = wasApproved || isApproved ? 1 : 0;
        var change = change(kind(wasApproved, isApproved), to.getId(), List.of(saved.getId()), rows);

        return new LinkChange(change, saved.getStatus(), isMoved ? to.getPath() : null);
    }

    private static ChangeKind kind(boolean wasApproved, boolean isApproved) {
        if (wasApproved == isApproved) {
            return ChangeKind.LINK_SAVED;
        }

        return isApproved ? ChangeKind.LINK_PUBLISHED : ChangeKind.LINK_WITHDRAWN;
    }

    private void refile(LinkEntity link, CategoryEntity category) {
        var text = link.toLink();

        link.embed(embedder.document(category.getPath(), text.title(), text.description()));
        link.fileUnder(category.getId());
    }

    private static List<LinkEntity> approved(List<LinkEntity> links) {
        return links.stream().filter(LinkEntity::isApproved).toList();
    }

    private static Map<CategoryEntity, Integer> counts(List<LinkEntity> links, Map<Long, CategoryEntity> categories, int delta) {
        return links.stream()
                .collect(toMap(link -> categories.get(link.getCategoryId()), link -> delta, Integer::sum, HashMap::new));
    }

    private void addToCounts(Map<CategoryEntity, Integer> counts) {
        var subtrees = new TreeMap<Long, Integer>();

        counts.forEach((category, delta) -> {
            addToLinks(category, delta);
            category.lineageIds().forEach(id -> subtrees.merge(id, delta, Integer::sum));
        });

        subtrees.keySet().stream()
                .collect(groupingBy(subtrees::get))
                .forEach((delta, ids) -> addToSubtrees(ids, delta));
    }

    private void addToLinks(CategoryEntity category, int delta) {
        if (delta == 0) {
            return;
        }

        categories.addToLinkCount(category.getId(), delta);
    }

    private void addToSubtrees(List<Long> ids, int delta) {
        if (delta == 0) {
            return;
        }

        categories.addToSubtreeCounts(ids, delta);
    }

    private LinksChange linksChange(ChangeKind kind, long categoryId, List<LinkEntity> searched, int changed, String place) {
        var linkIds = searched.stream().map(LinkEntity::getId).toList();

        return new LinksChange(change(kind, categoryId, linkIds, linkIds.size()), changed, place);
    }

    private Change change(ChangeKind kind, long categoryId, List<Long> linkIds, long rows) {
        categories.flush();

        return new Change(kind, instant(categories.clock()), categoryId, linkIds, rows);
    }

    private CategoryEntity locked(long id) {
        return categories.lockById(id).orElseThrow(() -> new Refusal("That category no longer exists."));
    }

    private long categoryIdOf(long linkId) {
        return links.categoryIdOf(linkId).orElseThrow(CatalogAdmin::noSuchLink);
    }

    private LinkEntity lockedLink(long id, long categoryId) {
        var link = links.lockById(id).orElseThrow(CatalogAdmin::noSuchLink);

        if (link.getCategoryId() != categoryId) {
            throw new Refusal("Someone else has just moved this link. Open it again.");
        }

        return link;
    }

    private Selection lockedSelection(Collection<Long> linkIds, List<Long> targetIds) {
        var places = new TreeMap<Long, Long>();
        links.placesOf(linkIds).forEach(place -> places.put(place.getId(), place.getCategoryId()));

        if (!places.keySet().containsAll(linkIds)) {
            throw selectionIsOutdated();
        }

        var categoryIds = new TreeSet<>(places.values());
        categoryIds.addAll(targetIds);

        var lockedCategories = categoryIds.stream().collect(toMap(Function.identity(), this::locked));
        var lockedLinks = places.entrySet().stream()
                .map(place -> lockedIn(place.getValue(), place.getKey()))
                .toList();

        return new Selection(lockedLinks, lockedCategories);
    }

    private LinkEntity lockedIn(long categoryId, long linkId) {
        return links.lockById(linkId)
                .filter(link -> link.getCategoryId() == categoryId)
                .orElseThrow(CatalogAdmin::selectionIsOutdated);
    }

    private static Refusal selectionIsOutdated() {
        return new Refusal("Someone else has just moved or deleted one of these links. Open the list again.");
    }

    private static Refusal noSuchLink() {
        return new Refusal("That link no longer exists.");
    }

    private static Instant instant(BigDecimal epochSeconds) {
        var seconds = epochSeconds.longValue();
        var nanos = epochSeconds.subtract(BigDecimal.valueOf(seconds)).movePointRight(9).longValue();

        return Instant.ofEpochSecond(seconds, nanos);
    }

    private static String slug(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "-").replaceAll("^-|-$", "");
    }
}
