package guru.junaid.directory.web;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeKind;
import guru.junaid.directory.catalog.Directory;
import guru.junaid.directory.catalog.LinkStatus;
import guru.junaid.directory.catalog.Proof;
import guru.junaid.directory.catalog.RebuildState;
import guru.junaid.directory.mysql.CatalogAdmin;
import guru.junaid.directory.mysql.CategoryEntity;
import guru.junaid.directory.mysql.CategoryRepository;
import guru.junaid.directory.mysql.LinkChange;
import guru.junaid.directory.mysql.LinkDraft;
import guru.junaid.directory.mysql.LinksChange;
import guru.junaid.directory.mysql.Refusal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin")
class AdminActions {

    private final CatalogAdmin admin;
    private final CategoryRepository categories;
    private final Proof proof;

    AdminActions(CatalogAdmin admin, CategoryRepository categories, Proof proof) {
        this.admin = admin;
        this.categories = categories;
        this.proof = proof;
    }

    @PostMapping(path = "/categories/{id}/links", consumes = APPLICATION_JSON_VALUE)
    Outcome addLink(@PathVariable long id, @Valid @RequestBody LinkForm form) {
        return outcome(admin.addLink(form.draft(id, "")));
    }

    @PostMapping(path = "/links/{id}", consumes = APPLICATION_JSON_VALUE)
    Outcome editLink(@PathVariable long id, @Valid @RequestBody LinkForm form) {
        return outcome(admin.editLink(id, form.openedIn(), form.draft(null, null)));
    }

    @PostMapping(path = "/links/{id}/delete", consumes = APPLICATION_JSON_VALUE)
    Outcome deleteLink(@PathVariable long id) {
        var change = admin.deleteLink(id);
        var phrase = change.rows() == 0 ? "1 link deleted. It was not in search." : "1 link removed from search";

        return outcome(change, phrase, change.categoryId());
    }

    @PostMapping(path = "/links/approve", consumes = APPLICATION_JSON_VALUE)
    Outcome approveLinks(@Valid @RequestBody LinksForm form) {
        return outcome(admin.reviewLinks(form.links(), LinkStatus.APPROVED), "added to search", "approved");
    }

    @PostMapping(path = "/links/reject", consumes = APPLICATION_JSON_VALUE)
    Outcome rejectLinks(@Valid @RequestBody LinksForm form) {
        return outcome(admin.reviewLinks(form.links(), LinkStatus.REJECTED), "removed from search", "rejected");
    }

    @PostMapping(path = "/links/move", consumes = APPLICATION_JSON_VALUE)
    Outcome moveLinks(@Valid @RequestBody MoveLinksForm form) {
        var saved = admin.moveLinks(form.links(), form.categoryId());
        var moved = "moved to " + new Format().name(saved.place());

        return outcome(saved, moved, moved);
    }

    @PostMapping(path = "/links/delete", consumes = APPLICATION_JSON_VALUE)
    Outcome deleteLinks(@Valid @RequestBody LinksForm form) {
        return outcome(admin.deleteLinks(form.links()), "deleted", "deleted");
    }

    @PostMapping(path = "/categories/{id}/approve", consumes = APPLICATION_JSON_VALUE)
    Outcome approve(@PathVariable long id) {
        return outcome(admin.approvePending(id), "one transaction", id);
    }

    @PostMapping(path = "/categories/{id}/rename", consumes = APPLICATION_JSON_VALUE)
    Outcome rename(@PathVariable long id, @Valid @RequestBody NameForm form) {
        var source = categories.existsByParentId(id) ? "one transaction" : "one row change";

        return outcome(admin.rename(id, form.name().strip()), source, id);
    }

    @PostMapping(path = "/categories/{id}/move", consumes = APPLICATION_JSON_VALUE)
    Outcome move(@PathVariable long id, @Valid @RequestBody MoveForm form) {
        return outcome(admin.move(id, form.parentId()), "one transaction", id);
    }

    @PostMapping(path = "/categories/{id}/children", consumes = APPLICATION_JSON_VALUE)
    Outcome addCategory(@PathVariable long id, @Valid @RequestBody NameForm form) {
        var change = admin.addCategory(id, form.name().strip());

        return outcome(change, "added", change.categoryId());
    }

    @PostMapping(path = "/categories/{id}/delete", consumes = APPLICATION_JSON_VALUE)
    Outcome deleteCategory(@PathVariable long id) {
        var parent = categories.findById(id).map(CategoryEntity::getParentId).orElse(null);

        return outcome(admin.deleteCategory(id), "one transaction", parent);
    }

    @PostMapping(path = "/rebuild", consumes = APPLICATION_JSON_VALUE)
    RebuildView startRebuild() {
        if (!proof.canRebuild()) {
            throw new Refusal("This application does not manage the connector, so it cannot rebuild the search index.");
        }

        proof.startRebuild();

        return RebuildView.of(proof.rebuild());
    }

    @GetMapping("/rebuild")
    RebuildView rebuild() {
        return RebuildView.of(proof.followRebuild());
    }

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    Map<String, String> refused(Refusal refusal) {
        return Map.of("message", refusal.getMessage());
    }

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    Map<String, String> doesNotFit(DataIntegrityViolationException exception) {
        return Map.of("message", "MySQL refused that change. The name may already be used there, or the name or path may be too long.");
    }

    @ExceptionHandler
    @ResponseStatus(HttpStatus.CONFLICT)
    Map<String, String> collided(PessimisticLockingFailureException exception) {
        return Map.of("message", "Someone else changed this at the same time. Try again.");
    }

    @ExceptionHandler
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> invalid(MethodArgumentNotValidException exception) {
        var field = exception.getBindingResult().getFieldErrors().getFirst();

        return Map.of("message", field.getField() + " " + field.getDefaultMessage());
    }

    private Outcome outcome(LinkChange saved) {
        var change = saved.change();
        var phrase = change.rows() == 0 ? notInSearch(saved) : "1 link " + phrase(change.kind(), saved.movedTo());

        return outcome(change, phrase, change.categoryId());
    }

    private Outcome outcome(LinksChange saved, String inSearch, String inMySql) {
        var change = saved.change();

        return outcome(change, phrase(saved.changed(), change.rows(), inSearch, inMySql), change.categoryId());
    }

    private static String phrase(int changed, long searched, String inSearch, String inMySql) {
        if (changed == 0) {
            return "No links needed changing.";
        }

        var format = new Format();
        var links = format.links(changed) + " ";

        if (searched == 0) {
            return links + inMySql + " in MySQL. " + (changed == 1 ? "It was not" : "None was") + " in search.";
        }

        if (searched == changed) {
            return links + inSearch;
        }

        return links + inMySql + ", " + format.number(searched) + " of which " + (searched == 1 ? "was" : "were") + " in search,";
    }

    private static String notInSearch(LinkChange saved) {
        var place = saved.movedTo() == null ? "" : " under " + new Format().name(saved.movedTo());
        var status = saved.status().name().toLowerCase(Locale.ROOT);

        return "Saved in MySQL" + place + ". A " + status + " link is not in the search index.";
    }

    private static String phrase(ChangeKind kind, String movedTo) {
        var effect = switch (kind) {
            case LINK_PUBLISHED -> "added to search";
            case LINK_WITHDRAWN -> "removed from search";
            default -> "updated";
        };

        if (movedTo == null) {
            return effect;
        }

        var moved = "moved to " + new Format().name(movedTo);

        return kind == ChangeKind.LINK_SAVED ? moved : moved + " and " + effect;
    }

    private Outcome outcome(Change change, String phrase, Long select) {
        var report = proof.observe(change);
        var isRebuilding = proof.rebuild().state() == RebuildState.RUNNING;

        return Outcome.of(change, report, phrase, select, isRebuilding);
    }

    record NameForm(@NotBlank @Size(max = 128)
                    @Pattern(regexp = "[^›]*", message = "cannot contain ›, which separates the levels of a path")
                    String name) {
    }

    record MoveForm(@NotNull Long parentId) {
    }

    record LinksForm(@NotEmpty(message = LinksForm.NONE)
                     @Size(max = Directory.LINKS_PER_PAGE, message = LinksForm.TOO_MANY)
                     List<@NotNull Long> links) {

        static final String NONE = "must be selected first";
        static final String TOO_MANY = "can be changed " + Directory.LINKS_PER_PAGE + " at a time, not more";
    }

    record MoveLinksForm(@NotEmpty(message = LinksForm.NONE)
                         @Size(max = Directory.LINKS_PER_PAGE, message = LinksForm.TOO_MANY)
                         List<@NotNull Long> links,
                         @NotNull Long categoryId) {
    }

    record LinkForm(@NotBlank @Size(max = 512) String url,
                    @NotBlank @Size(max = 255) String title,
                    @Size(max = 1024) String description,
                    LinkStatus status,
                    Long categoryId,
                    Long openedIn) {

        LinkDraft draft(Long defaultCategory, String defaultDescription) {
            var text = description == null ? defaultDescription : description.strip();
            var category = categoryId == null ? defaultCategory : categoryId;

            return new LinkDraft(category, url.strip(), title.strip(), text, status);
        }
    }
}
