package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Directory;
import guru.junaid.directory.catalog.Proof;
import guru.junaid.directory.catalog.RebuildState;
import guru.junaid.directory.catalog.Store;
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

        var rebuild = proof.rebuild();
        if (rebuild.indexUsable()) {
            return new Choice(directories.get("elasticsearch"), null);
        }

        var notice = rebuild.state() == RebuildState.RUNNING ? "Rebuild running" : "The search index is not complete";

        return new Choice(directories.get("mysql"), notice + ", so MySQL is answering");
    }

    static <T> Timed<T> timed(Directory directory, Function<Directory, T> call) {
        var start = System.nanoTime();
        var value = answered(directory, call);
        var millis = Math.round((System.nanoTime() - start) / 1e6);

        return new Timed<>(value, millis < 1 ? "<1 ms" : new Format().number(millis) + " ms");
    }

    static <T> T answered(Directory directory, Function<Directory, T> call) {
        try {
            return call.apply(directory);
        } catch (RuntimeException failure) {
            throw new StoreFailure(directory.store(), failure);
        }
    }

    static Map<String, Object> shell(Store store, long totalLinks) {
        var isMySql = store == Store.MYSQL;
        var format = new Format();

        return Map.of(
                "format", format,
                "otherStoreName", isMySql ? "Elasticsearch" : "MySQL",
                "searchBox", format.searchBox(totalLinks),
                "store", isMySql ? "mysql" : "elasticsearch",
                "storeName", isMySql ? "MySQL" : "Elasticsearch");
    }

    record Choice(Directory directory, String notice) {
    }

    record Timed<T>(T value, String took) {
    }
}
