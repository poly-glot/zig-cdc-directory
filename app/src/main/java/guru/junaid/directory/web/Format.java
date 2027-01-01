package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Category;
import guru.junaid.directory.catalog.Directory;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public final class Format {

    static final String DASH = "–";
    static final int TEXT_LIMIT = 200;

    private static final int[] INDEX_CUTS = {6, 40};
    private static final Pattern LINKED_SCHEME = Pattern.compile("^(https?|ftp|gopher)://", Pattern.CASE_INSENSITIVE);
    private static final Pattern WEB_SCHEME = Pattern.compile("^https?://", Pattern.CASE_INSENSITIVE);

    static String capped(String text) {
        if (text.codePointCount(0, text.length()) <= TEXT_LIMIT) {
            return text;
        }

        return text.substring(0, text.offsetByCodePoints(0, TEXT_LIMIT));
    }

    public String name(String stored) {
        return stored.replace('_', ' ');
    }

    public String number(long value) {
        return String.format(Locale.UK, "%,d", value);
    }

    public String links(long count) {
        return number(count) + (count == 1 ? " link" : " links");
    }

    public String linksOnDesk(long approved, long listed) {
        var others = listed - approved;

        return links(approved) + (listed > Directory.LINKS_LISTED || others <= 0 ? "" : " and " + number(others) + " not approved");
    }

    public String listingEnd(long total, boolean hasSubcategories) {
        if (total <= Directory.LINKS_LISTED) {
            return null;
        }

        return "Showing the first " + links(Directory.LINKS_LISTED) + "."
                + (hasSubcategories ? " Open a subcategory to see the rest." : "");
    }

    public String below(Category category, String linkPath) {
        if (linkPath.equals(category.path())) {
            return null;
        }

        var start = category.path() + Category.PATH_SEPARATOR;

        return linkPath.startsWith(start) ? linkPath.substring(start.length()) : linkPath;
    }

    public Map<Long, String> cuts(List<Category> subcategories) {
        var largest = subcategories.stream()
                .sorted(Comparator.comparingInt(Category::subtreeCount).reversed())
                .map(Category::id)
                .toList();

        return IntStream.range(0, largest.size())
                .boxed()
                .collect(Collectors.toMap(largest::get, Format::past));
    }

    private static String past(int rank) {
        return IntStream.of(INDEX_CUTS)
                .filter(cut -> rank >= cut)
                .mapToObj(cut -> "index__item--past" + cut)
                .collect(Collectors.joining(" "));
    }

    public String href(String url) {
        return LINKED_SCHEME.matcher(url).find() ? url : "https://" + url;
    }

    public String address(String url) {
        var bare = WEB_SCHEME.matcher(url).replaceFirst("");

        return bare.endsWith("/") ? bare.substring(0, bare.length() - 1) : bare;
    }

    String count(Long value) {
        return value == null ? DASH : number(value);
    }

    String milliseconds(Duration duration) {
        return duration == null ? DASH : number(duration.toMillis()) + " ms";
    }

    String seconds(Duration duration) {
        return duration == null ? DASH : String.format(Locale.UK, "%.2f s", duration.toNanos() / 1e9);
    }

    String megabytes(Long bytes) {
        return bytes == null ? DASH : String.format(Locale.UK, "%.1f MB", bytes / 1e6);
    }

    String behind(Double seconds) {
        return seconds == null ? DASH : String.format(Locale.UK, "%.1f s", seconds);
    }

    String minutes(Double seconds) {
        if (seconds == null) {
            return DASH;
        }

        var whole = Math.round(seconds);

        return whole < 60 ? whole + " s" : whole / 60 + " min " + whole % 60 + " s";
    }

    String span(Duration time) {
        if (time.toHours() > 0 && time.equals(Duration.ofHours(time.toHours()))) {
            return time.toHours() == 1 ? "an hour" : number(time.toHours()) + " hours";
        }

        if (time.toMinutes() > 0 && time.equals(Duration.ofMinutes(time.toMinutes()))) {
            return time.toMinutes() == 1 ? "a minute" : number(time.toMinutes()) + " minutes";
        }

        return time.toSeconds() == 1 ? "a second" : number(time.toSeconds()) + " seconds";
    }

    String searchBox(long totalLinks) {
        if (totalLinks == 0) {
            return "Search links";
        }

        var size = totalLinks < 1_000_000
                ? number(totalLinks)
                : String.format(Locale.UK, "%.2f million", totalLinks / 1e6);

        return "Search " + size + " links";
    }
}
