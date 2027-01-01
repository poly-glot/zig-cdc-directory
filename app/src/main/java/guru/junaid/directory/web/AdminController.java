package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.Crumb;
import guru.junaid.directory.catalog.Directory;
import guru.junaid.directory.catalog.LinkStatus;
import guru.junaid.directory.catalog.Proof;
import guru.junaid.directory.catalog.SearchHit;
import guru.junaid.directory.mysql.CategoryEntity;
import guru.junaid.directory.mysql.CategoryRepository;
import guru.junaid.directory.mysql.DemoReset;
import guru.junaid.directory.mysql.LinkEntity;
import guru.junaid.directory.mysql.LinkRepository;
import guru.junaid.directory.mysql.SubtreeLinks;
import guru.junaid.directory.mysql.SubtreeLinks.Kept;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
@RequestMapping("/admin")
@Transactional(readOnly = true)
class AdminController {

    private static final Limit MATCHES = Limit.of(25);
    private static final int MIN_WORD_LENGTH = 3;
    private static final int PARENTS_SHOWN = 100;
    private static final Pattern CATEGORY_ID = Pattern.compile("\\d{1,18}");
    private static final Set<String> UNINDEXED_WORDS = Set.of(
            "about", "are", "com", "for", "from", "how", "that", "the", "this", "und",
            "was", "what", "when", "where", "who", "will", "with", "www");
    private static final Pattern NOT_A_WORD = Pattern.compile("[^\\p{L}\\p{M}\\p{N}_]+");

    private final CategoryRepository categories;
    private final LinkRepository links;
    private final SubtreeLinks subtree;
    private final Proof proof;
    private final DemoReset demo;

    AdminController(CategoryRepository categories, LinkRepository links, SubtreeLinks subtree, Proof proof,
                    DemoReset demo) {
        this.categories = categories;
        this.links = links;
        this.subtree = subtree;
        this.proof = proof;
        this.demo = demo;
    }

    @ModelAttribute("format")
    Format format() {
        return new Format();
    }

    @GetMapping
    String page(@RequestParam(required = false) Long category, Model model) {
        var selected = selected(category);

        model.addAttribute("nodes", tree(selected));
        model.addAttribute("desk", selected.map(entity -> desk(entity, 1)).orElse(null));
        model.addAttribute("canRebuild", proof.canRebuild());
        model.addAttribute("undoneAfter", demo.undoneAfter().map(format()::span).orElse(null));

        return "admin";
    }

    @GetMapping("/tree")
    String tree(@RequestParam(required = false) Long open, Model model) {
        model.addAttribute("nodes", tree(selected(open)));

        return "admin-parts :: tree";
    }

    @GetMapping("/tree/{id}")
    String children(@PathVariable long id, Model model) {
        var children = categories.findByParentIdOrderByName(id);
        model.addAttribute("nodes", nodes(children, Map.of(), null));

        return "admin-parts :: tree";
    }

    @GetMapping("/desk/{id}")
    String deskOf(@PathVariable long id, @RequestParam(defaultValue = "1") int page, Model model) {
        model.addAttribute("desk", selected(id).map(entity -> desk(entity, page)).orElse(null));

        return "admin-parts :: desk";
    }

    @GetMapping("/find/categories")
    String findCategories(@RequestParam String q, Model model) {
        var prefix = typed(q);
        var matches = prefix.isEmpty() ? List.<CategoryEntity>of() : categories.findByTypedName(prefix, Sort.unsorted(), MATCHES);

        model.addAttribute("matches", matches);
        model.addAttribute("parents", parentsAmong(matches));

        return "admin-parts :: matches";
    }

    @GetMapping("/find/links")
    String findLinks(@RequestParam String q, Model model) {
        var text = typed(q);
        var terms = NOT_A_WORD.splitAsStream(text)
                .filter(AdminController::isIndexed)
                .map(word -> "+" + word + "*")
                .collect(Collectors.joining(" "));
        var found = terms.isEmpty() ? List.<LinkEntity>of() : links.findByTitle(terms, "%" + SubtreeLinks.escaped(text) + "%");

        model.addAttribute("rows", withPaths(found));

        return "admin-parts :: found";
    }

    private List<SearchHit> withPaths(List<LinkEntity> found) {
        var paths = categories.findAllById(found.stream().map(LinkEntity::getCategoryId).toList()).stream()
                .collect(Collectors.toMap(CategoryEntity::getId, CategoryEntity::getPath));

        return found.stream()
                .map(link -> new SearchHit(link.toLink(), paths.get(link.getCategoryId())))
                .toList();
    }

    @GetMapping("/parents")
    String parents(@RequestParam String q, @RequestParam(required = false) Long moving, Model model) {
        var subtree = Optional.ofNullable(moving).flatMap(categories::findById).map(CategoryEntity::getIdPath).orElse(null);
        var text = typed(q);
        var named = text.isEmpty()
                ? List.<CategoryEntity>of()
                : categories.findByTypedName(text, Sort.by("path"), Limit.of(PARENTS_SHOWN + 1));
        var candidates = Stream.concat(numbered(text).stream(), named.stream().limit(PARENTS_SHOWN))
                .filter(match -> subtree == null || !match.getIdPath().startsWith(subtree))
                .toList();

        model.addAttribute("candidates", candidates);
        model.addAttribute("hasMore", named.size() > PARENTS_SHOWN);

        return "admin-parts :: parents";
    }

    private Optional<CategoryEntity> numbered(String text) {
        return CATEGORY_ID.matcher(text).matches() ? categories.findById(Long.valueOf(text)) : Optional.empty();
    }

    private static String typed(String text) {
        return Format.capped(text).strip();
    }

    private static boolean isIndexed(String word) {
        return word.length() >= MIN_WORD_LENGTH && !UNINDEXED_WORDS.contains(word.toLowerCase(Locale.ROOT));
    }

    private Optional<CategoryEntity> selected(Long id) {
        return Optional.ofNullable(id)
                .flatMap(categories::findById)
                .or(() -> categories.findByParentIdIsNullOrderByName().stream().findFirst());
    }

    private List<Node> tree(Optional<CategoryEntity> selected) {
        var open = selected.map(CategoryEntity::lineageIds).orElse(List.of());
        var childrenOf = open.stream()
                .collect(Collectors.toMap(Function.identity(), categories::findByParentIdOrderByName));
        var current = selected.map(CategoryEntity::getId).orElse(null);

        return nodes(categories.findByParentIdIsNullOrderByName(), childrenOf, current);
    }

    private List<Node> nodes(List<CategoryEntity> level, Map<Long, List<CategoryEntity>> childrenOf, Long current) {
        var parents = parentsAmong(level);

        return level.stream()
                .map(category -> {
                    var id = category.getId();
                    var children = childrenOf.get(id);
                    var open = children == null ? List.<Node>of() : nodes(children, childrenOf, current);

                    return new Node(id, category.getName(), parents.contains(id), id.equals(current), open);
                })
                .toList();
    }

    private Set<Long> parentsAmong(List<CategoryEntity> level) {
        if (level.isEmpty()) {
            return Set.of();
        }

        return categories.parentsAmong(level.stream().map(CategoryEntity::getId).toList());
    }

    private Desk desk(CategoryEntity category, int requested) {
        var id = category.getId();
        var listed = subtree.countUpTo(Directory.LINKS_LISTED + 1, category, Kept.EVERY_STATUS);
        var page = subtree.page(category, Kept.EVERY_STATUS, listed, requested);
        var children = categories.findByParentIdOrderByName(id).stream()
                .map(CategoryEntity::toCategory)
                .sorted(Category.BY_NAME)
                .toList();
        var pending = links.countByCategoryIdAndStatus(id, LinkStatus.PENDING);

        return new Desk(category.toCategory(), categories.crumbs(category.lineageIds()), children,
                links.countByCategoryId(id), pending, listed, page.links(),
                page.number(), page.pages());
    }

    record Node(long id, String name, boolean hasChildren, boolean current, List<Node> children) {

        public boolean isExpanded() {
            return !children.isEmpty();
        }
    }

    record Desk(Category category, List<Crumb> crumbs, List<Category> children, long filedHere, long pending,
                long listed, List<SearchHit> rows, int page, int pages) {

        public long linkTotal() {
            return listed > Directory.LINKS_LISTED ? category.subtreeCount() : listed;
        }
    }
}
