package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Directory;
import guru.junaid.directory.catalog.Proof;
import java.util.Map;
import java.util.function.Function;
import org.springframework.stereotype.Component;

@Component
class Answering {

    private final Map<String, Directory> directories;
    private final Proof proof;

    Answering(Map<String, Directory> directories, Proof proof) {
        this.directories = directories;
        this.proof = proof;
    }

    Choice choose(String cookie) {
        if ("mysql".equals(cookie)) {
            return new Choice(directories.get("mysql"), null);
        }

        return switch (proof.rebuild().state()) {
            case "running" -> new Choice(directories.get("mysql"), "Rebuild running, so MySQL is answering");
            case "failed" -> new Choice(directories.get("mysql"), "The search index is not complete, so MySQL is answering");
            default -> new Choice(directories.get("elasticsearch"), null);
        };
    }

    static <T> Timed<T> timed(Directory directory, Function<Directory, T> call) {
        var start = System.nanoTime();
        var value = call.apply(directory);
        var millis = Math.round((System.nanoTime() - start) / 1e6);

        return new Timed<>(value, millis < 1 ? "<1 ms" : new Format().number(millis) + " ms");
    }

    record Choice(Directory directory, String notice) {
    }

    record Timed<T>(T value, String took) {
    }
}
