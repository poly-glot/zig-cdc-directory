package guru.junaid.directory.mysql;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;

import guru.junaid.directory.catalog.Category;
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
import java.util.stream.Stream;
import org.hibernate.exception.LockTimeoutException;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Retryable(includes = CannotAcquireLockException.class, excludes = LockTimeoutException.class,
        maxRetries = 3, delay = 50, jitter = 25)
@Transactional
public class CatalogAdmin {

    private record Passage(String path, String title, String description) {}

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
        var categoryId = draft.categoryId();
        var vectors = vectors(Stream.of(passage(pathOf(categoryId), draft)));
        var category = lockedWithAncestors(categoryId);

        return save(LinkEntity.pendingIn(categoryId), category, category, draft, vectors);
    }

    public LinkChange editLink(long linkId, Long openedIn, LinkDraft draft) {
        var filed = links.findFiledById(linkId).orElseThrow(CatalogAdmin::noSuchLink);
        var fromId = filed.getCategoryId();

        if (openedIn != null && openedIn != fromId) {
            throw linkIsElsewhere();
        }

        var toId = draft.categoryId() == null ? fromId : draft.categoryId();

        var before = new Passage(pathOf(fromId), filed.getTitle(), filed.getDescription());
        var after = passage(pathOf(toId), draft.withDescriptionOr(filed.getDescription()));
        var vectors = vectors(Stream.of(after).filter(passage -> !passage.equals(before)));

        var locked = lockedWithAncestors(List.of(fromId, toId));
        var link = lockedLink(linkId, fromId);

        return save(link, locked.get(fromId), locked.get(toId), draft.withDescriptionOr(link.getDescription()), vectors);
    }

    public Change deleteLink(long linkId) {
        var category = lockedWithAncestors(categoryIdOf(linkId));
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
        var path = pathOf(categoryId);
        var vectors = vectors(links.findFiledByIdIn(linkIds).stream()
                .filter(link -> link.getCategoryId() != categoryId)
                .map(link -> new Passage(path, link.getTitle(), link.getDescription())));

        var selection = lockedSelection(linkIds, List.of(categoryId));
        var category = selection.categories().get(categoryId);
        var moved = selection.links().stream().filter(link -> link.getCategoryId() != categoryId).toList();
        var searched = approved(moved);
        var counts = counts(searched, selection.categories(), -1);

        counts.put(category, searched.size());
        moved.forEach(link -> refile(link, category, vectors));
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
        var category = lockedWithAncestors(categoryId);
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

        categories.renameSubtree(categoryId, category.getIdPath(), name, slug(name), oldPath, newPath, top);

        return change(ChangeKind.CATEGORY_RENAMED, categoryId, List.of(), category.getSubtreeCount());
    }

    public Change move(long categoryId, long parentId) {
        var locked = lockedWithAncestors(List.of(categoryId, parentId));
        var category = locked.get(categoryId);
        var parent = locked.get(parentId);

        if (parent.getIdPath().startsWith(category.getIdPath())) {
            throw new Refusal("A category cannot move under itself or one of its subcategories.");
        }

        var moved = category.getSubtreeCount();
        var oldAncestors = category.ancestorIds();
        var newAncestors = parent.lineageIds();

        categories.moveSubtree(categoryId, parentId,
                category.getPath(), parent.getPath() + Category.PATH_SEPARATOR + category.getName(),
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
        var category = lockedWithAncestors(categoryId);

        if (categories.findFirstByParentId(categoryId).isPresent()) {
            throw new Refusal("This category has subcategories. Move or delete them first.");
        }

        var removed = category.getSubtreeCount();
        var ancestors = category.ancestorIds();

        categories.delete(category);
        addToSubtrees(ancestors, -removed);

        return change(ChangeKind.CATEGORY_DELETED, categoryId, List.of(), removed);
    }

    private LinkChange save(LinkEntity link, CategoryEntity from, CategoryEntity to, LinkDraft draft,
                            Map<Passage, byte[]> vectors) {
        var wasApproved = link.isApproved();
        var isMoved = !from.getId().equals(to.getId());
        var passage = passage(to.getPath(), draft);

        if (!passage.equals(passage(from.getPath(), link))) {
            link.embed(vectors.computeIfAbsent(passage, this::vector));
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

    private void refile(LinkEntity link, CategoryEntity category, Map<Passage, byte[]> vectors) {
        link.embed(vectors.computeIfAbsent(passage(category.getPath(), link), this::vector));
        link.fileUnder(category.getId());
    }

    private Map<Passage, byte[]> vectors(Stream<Passage> passages) {
        var vectors = new HashMap<Passage, byte[]>();
        passages.forEach(passage -> vectors.computeIfAbsent(passage, this::vector));

        return vectors;
    }

    private byte[] vector(Passage passage) {
        return embedder.document(passage.path(), passage.title(), passage.description());
    }

    private static Passage passage(String path, LinkDraft draft) {
        return new Passage(path, draft.title(), draft.description());
    }

    private static Passage passage(String path, LinkEntity link) {
        return new Passage(path, link.getTitle(), link.getDescription());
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
        return categories.lockById(id).orElseThrow(CatalogAdmin::noSuchCategory);
    }

    private CategoryEntity lockedWithAncestors(long id) {
        return lockedWithAncestors(List.of(id)).get(id);
    }

    private Map<Long, CategoryEntity> lockedWithAncestors(Collection<Long> ids) {
        var ascending = new TreeSet<>(ids);
        categories.idPathsOf(ids).forEach(idPath -> ascending.addAll(CategoryEntity.idsIn(idPath)));

        var locked = new HashMap<Long, CategoryEntity>();

        for (var id : ascending) {
            categories.lockById(id).ifPresent(category -> locked.put(id, category));
        }

        if (!locked.keySet().containsAll(ids)) {
            throw noSuchCategory();
        }

        return locked;
    }

    private String pathOf(long id) {
        return categories.pathOf(id).orElseThrow(CatalogAdmin::noSuchCategory);
    }

    private long categoryIdOf(long linkId) {
        return links.findFiledById(linkId).orElseThrow(CatalogAdmin::noSuchLink).getCategoryId();
    }

    private LinkEntity lockedLink(long id, long categoryId) {
        var link = links.lockById(id).orElseThrow(CatalogAdmin::noSuchLink);

        if (link.getCategoryId() != categoryId) {
            throw linkIsElsewhere();
        }

        return link;
    }

    private Selection lockedSelection(Collection<Long> linkIds, List<Long> targetIds) {
        var places = new TreeMap<Long, Long>();
        links.findFiledByIdIn(linkIds).forEach(place -> places.put(place.getId(), place.getCategoryId()));

        if (!places.keySet().containsAll(linkIds)) {
            throw selectionIsOutdated();
        }

        var categoryIds = new TreeSet<>(places.values());
        categoryIds.addAll(targetIds);

        var lockedCategories = lockedWithAncestors(categoryIds);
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

    private static Refusal linkIsElsewhere() {
        return new Refusal("Someone else has just moved this link. Open it again.");
    }

    private static Refusal selectionIsOutdated() {
        return new Refusal("Someone else has just moved or deleted one of these links. Open the list again.");
    }

    private static Refusal noSuchCategory() {
        return new Refusal("That category no longer exists.");
    }

    private static Refusal noSuchLink() {
        return new Refusal("That link no longer exists.");
    }

    private static Instant instant(BigDecimal epochSeconds) {
        return Instant.ofEpochSecond(0, epochSeconds.movePointRight(9).longValueExact());
    }

    private static String slug(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "-").replaceAll("^-|-$", "");
    }
}
