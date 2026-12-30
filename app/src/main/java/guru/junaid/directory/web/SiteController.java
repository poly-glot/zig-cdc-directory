package guru.junaid.directory.web;

import static guru.junaid.directory.web.Answering.timed;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.Directory;
import guru.junaid.directory.catalog.SearchMode;
import guru.junaid.directory.catalog.Store;
import guru.junaid.directory.mysql.MySqlDirectory;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

@Controller
class SiteController {

    private final Answering answering;

    SiteController(Answering answering) {
        this.answering = answering;
    }

    @GetMapping("/")
    String home(@CookieValue(name = "store", required = false) String store, Model model) {
        var choice = answering.choose(store);
        var directory = choice.directory();
        var tiles = timed(directory, SiteController::tiles);

        model.addAttribute("tiles", tiles.value());
        describe(model, choice, tiles.took(), tiles.value().stream().map(Tile::category).toList());

        return "home";
    }

    @GetMapping("/category/{id}")
    String category(@PathVariable long id, @RequestParam(defaultValue = "1") int page,
                    @CookieValue(name = "store", required = false) String store, Model model) {
        var choice = answering.choose(store);
        var directory = choice.directory();
        var found = timed(directory, answer -> answer.category(id, page));
        var view = found.value().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));

        model.addAttribute("view", view);
        model.addAttribute("groups", LinkGroup.of(view.category(), view.links()));
        describe(model, choice, found.took(), directory.topCategories());

        return "category";
    }

    @GetMapping("/search")
    String search(@RequestParam(defaultValue = "") String q, @RequestParam(required = false) String mode,
                  @RequestParam(required = false) String top, @RequestParam(defaultValue = "1") int page,
                  @CookieValue(name = "store", required = false) String store, Model model) {
        if (q.isBlank()) {
            return "redirect:/";
        }

        var text = Format.capped(q);

        var choice = answering.choose(store);
        var directory = choice.directory();
        var chosen = modeFor(directory, mode);
        var facet = Optional.ofNullable(top)
                .filter(name -> !name.isBlank() && directory.store() == Store.ELASTICSEARCH);
        var found = timed(directory, answer -> answer.search(text, chosen, facet, Math.max(page, 1)));

        model.addAttribute("q", text);
        model.addAttribute("mode", chosen.name().toLowerCase(Locale.ROOT));
        model.addAttribute("modes", Arrays.stream(SearchMode.values())
                .map(value -> new ModeButton(value, chosen, directory)).toList());
        model.addAttribute("top", facet.orElse(null));
        model.addAttribute("found", found.value());
        model.addAttribute("total", totalLabel(directory.store(), chosen, found.value().total()));
        describe(model, choice, found.took(), directory.topCategories());

        return "search";
    }

    private static List<Tile> tiles(Directory directory) {
        return directory.topCategories().stream()
                .map(category -> new Tile(category, examples(directory, category)))
                .toList();
    }

    private static List<Category> examples(Directory directory, Category top) {
        return directory.children(top.id()).stream()
                .sorted(Comparator.comparingInt(Category::subtreeCount).reversed())
                .limit(3)
                .toList();
    }

    private static SearchMode modeFor(Directory directory, String requested) {
        var modes = directory.modes();
        var fallback = modes.contains(SearchMode.HYBRID) ? SearchMode.HYBRID : SearchMode.KEYWORD;

        return modes.stream()
                .filter(value -> value.name().equalsIgnoreCase(requested))
                .findFirst()
                .orElse(fallback);
    }

    private static String totalLabel(Store store, SearchMode mode, long total) {
        var format = new Format();

        return switch (mode) {
            case KEYWORD -> store == Store.MYSQL && total > MySqlDirectory.COUNT_LIMIT
                    ? "Over " + format.number(MySqlDirectory.COUNT_LIMIT) + " results"
                    : format.number(total) + (total == 1 ? " result" : " results");
            case SEMANTIC -> total == 1 ? "The closest link" : "The " + format.number(total) + " closest links";
            case HYBRID -> format.links(total) + " from the best keyword and closest matches";
        };
    }

    private static void describe(Model model, Answering.Choice choice, String took, List<Category> tops) {
        var directory = choice.directory();
        var totalLinks = tops.stream().mapToLong(Category::subtreeCount).sum();
        var isMySql = directory.store() == Store.MYSQL;

        model.addAttribute("format", new Format());
        model.addAttribute("store", isMySql ? "mysql" : "elasticsearch");
        model.addAttribute("storeName", isMySql ? "MySQL" : "Elasticsearch");
        model.addAttribute("otherStoreName", isMySql ? "Elasticsearch" : "MySQL");
        model.addAttribute("took", took);
        model.addAttribute("notice", choice.notice());
        model.addAttribute("searchBox", new Format().searchBox(totalLinks));
    }

    record Tile(Category category, List<Category> examples) {
    }

    record ModeButton(String value, String label, boolean pressed, boolean disabled) {

        ModeButton(SearchMode mode, SearchMode chosen, Directory directory) {
            this(mode.name().toLowerCase(Locale.ROOT),
                    mode.name().charAt(0) + mode.name().substring(1).toLowerCase(Locale.ROOT),
                    mode == chosen,
                    !directory.modes().contains(mode));
        }
    }
}
