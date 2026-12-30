package guru.junaid.directory.proof;

import java.util.regex.Pattern;

record SnapshotProgress(long links, Long linksTotal, Double linksPerSecond, Double seconds, boolean done) {

    private static final String LINKS = "directory.links";
    private static final Pattern TABLE =
            Pattern.compile("snapshot table=(\\S+) rows=(\\d+) total=(\\d+|-) seconds=([\\d.]+)");
    private static final Pattern DONE = Pattern.compile("snapshot done rows=\\d+ seconds=([\\d.]+)");

    static SnapshotProgress parse(String log) {
        var links = 0L;
        Long total = null;
        Double seconds = null;
        var linksStarted = 0.0;
        var linksSeconds = 0.0;
        var done = false;

        for (var line : log.split("\n")) {
            var table = TABLE.matcher(line);
            if (table.find()) {
                seconds = Double.valueOf(table.group(4));

                if (LINKS.equals(table.group(1))) {
                    links = Long.parseLong(table.group(2));
                    total = "-".equals(table.group(3)) ? null : Long.valueOf(table.group(3));
                    linksSeconds = seconds - linksStarted;
                } else {
                    linksStarted = seconds;
                }
                continue;
            }

            var finished = DONE.matcher(line);
            if (finished.find()) {
                seconds = Double.valueOf(finished.group(1));
                done = true;
            }
        }

        var rate = linksSeconds > 0 ? links / linksSeconds : null;

        return new SnapshotProgress(links, total, rate, seconds, done);
    }
}
