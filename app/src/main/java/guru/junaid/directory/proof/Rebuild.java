package guru.junaid.directory.proof;

import guru.junaid.directory.catalog.RebuildStatus;
import guru.junaid.directory.catalog.SyncCheck;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class Rebuild {

    private enum Standing { BROKEN, COPYING, COMPLETE }

    private static final Logger LOG = LoggerFactory.getLogger(Rebuild.class);
    private static final List<String> INDICES = List.of("categories", "links");
    private static final String BOTH_INDICES = String.join(",", INDICES);
    private static final String SAVED_POSITION = "gtid_executed";
    private static final Duration LIMIT = Duration.ofHours(1);
    private static final Duration FOLLOW_EVERY = Duration.ofSeconds(1);
    private static final Duration RECOVER_EVERY = Duration.ofSeconds(5);

    private static final RebuildStatus IDLE = new RebuildStatus("idle", 0, null, null, null, null);
    private static final RebuildStatus RUNNING = new RebuildStatus("running", 0, null, null, null, null);
    private static final RebuildStatus NOT_KNOWN_COMPLETE = new RebuildStatus("failed", 0, null, null, null, null);

    private final ConnectorContainer connector;
    private final SearchCluster search;
    private final Reconciliation reconciliation;
    private final Path state;
    private final Path mappings;

    private final AtomicReference<RebuildStatus> status = new AtomicReference<>(NOT_KNOWN_COMPLETE);

    Rebuild(ConnectorContainer connector,
            SearchCluster search,
            Reconciliation reconciliation,
            @Value("${CDC_STATE_DIR:/state}") Path state,
            @Value("${MAPPINGS_DIR:../elasticsearch}") Path mappings) {
        this.connector = connector;
        this.search = search;
        this.reconciliation = reconciliation;
        this.state = state;
        this.mappings = mappings;
    }

    RebuildStatus status() {
        return status.get();
    }

    boolean isRunning() {
        return isRunning(status.get());
    }

    boolean isFinished() {
        var current = status.get();

        return !isRunning(current) && !isFailed(current);
    }

    @PostConstruct
    void resume() {
        if (standing() == Standing.COMPLETE) {
            status.set(IDLE);
            return;
        }

        launch(() -> {
            settle();
            recover();
        });
    }

    void start() {
        var before = status.get();
        if (isRunning(before) || !status.compareAndSet(before, RUNNING)) {
            return;
        }

        launch(() -> {
            attempt(() -> {
                restart();
                follow();
            });
            recover();
        });
    }

    private void recover() {
        while (isFailed(status.get())) {
            pause(RECOVER_EVERY);
            settle();
        }
    }

    private void settle() {
        var before = status.get();
        if (!isFailed(before)) {
            return;
        }

        var standing = standing();
        if (standing == Standing.COMPLETE) {
            status.compareAndSet(before, IDLE);
        }
        if (standing == Standing.COPYING && status.compareAndSet(before, RUNNING)) {
            attempt(this::follow);
        }
    }

    private Standing standing() {
        try {
            if (!connector.state().isRunning() || !INDICES.stream().allMatch(search::exists)) {
                return Standing.BROKEN;
            }

            if (!Files.exists(state.resolve(SAVED_POSITION))) {
                return Standing.COPYING;
            }

            search.endBulkLoad(BOTH_INDICES);

            return Standing.COMPLETE;
        } catch (RuntimeException unreachable) {
            LOG.debug("The index cannot be looked at yet", unreachable);
            return Standing.BROKEN;
        }
    }

    private void restart() {
        if (!Files.isDirectory(state)) {
            throw new IllegalStateException("The connector's state directory is not mounted at " + state);
        }

        var mappingOf = INDICES.stream().collect(Collectors.toMap(Function.identity(), this::mapping));

        connector.stop();
        forgetState();
        mappingOf.forEach(search::recreate);
        connector.start();
    }

    private void follow() {
        var begun = connector.state();
        var deadline = Instant.now().plus(LIMIT);

        while (Instant.now().isBefore(deadline)) {
            var progress = SnapshotProgress.parse(connector.logs(begun.startedAt()));

            if (progress.done()) {
                search.endBulkLoad(BOTH_INDICES);
                finish(progress, reconciliation.check());
                return;
            }

            var current = connector.state();
            if (!current.isRunning() || current.restarts() > begun.restarts()) {
                throw new IllegalStateException("The connector stopped during the snapshot");
            }

            status.set(new RebuildStatus("running", progress.links(), progress.linksTotal(),
                    progress.linksPerSecond(), progress.seconds(), null));
            pause(FOLLOW_EVERY);
        }

        throw new IllegalStateException("The snapshot did not finish within " + LIMIT);
    }

    private void finish(SnapshotProgress progress, SyncCheck sync) {
        status.set(new RebuildStatus("done", sync.elasticsearchLinks(), sync.mysqlLinks(),
                progress.linksPerSecond(), progress.seconds(), sync));
    }

    private void attempt(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException failure) {
            LOG.warn("The rebuild failed", failure);

            var last = status.get();
            status.set(new RebuildStatus("failed", last.rowsDone(), last.rowsTotal(), null, last.seconds(), null));
        }
    }

    private void forgetState() {
        try (var files = Files.newDirectoryStream(state)) {
            for (var file : files) {
                Files.delete(file);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private String mapping(String index) {
        var file = mappings.resolve(index + ".json");
        var text = read(file);

        if (!JsonMapper.shared().readTree(text).path("mappings").isObject()) {
            throw new IllegalStateException(file + " holds no mappings");
        }

        return text;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static boolean isRunning(RebuildStatus status) {
        return "running".equals(status.state());
    }

    private static boolean isFailed(RebuildStatus status) {
        return "failed".equals(status.state());
    }

    private static void launch(Runnable work) {
        Thread.ofVirtual().name("rebuild").start(work);
    }

    private static void pause(Duration time) {
        try {
            Thread.sleep(time);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
