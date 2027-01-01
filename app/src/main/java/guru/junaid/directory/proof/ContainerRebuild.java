package guru.junaid.directory.proof;

import guru.junaid.directory.catalog.RebuildState;
import guru.junaid.directory.catalog.RebuildStatus;
import guru.junaid.directory.catalog.SyncCheck;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnExpression("'${KUBERNETES_URL:}'.isBlank()")
class ContainerRebuild implements Rebuild {

    private enum Standing { BROKEN, COPYING, COMPLETE }

    private static final Logger LOG = LoggerFactory.getLogger(ContainerRebuild.class);
    private static final List<String> INDICES = List.of("categories", "links");
    private static final String BOTH_INDICES = String.join(",", INDICES);
    private static final String SAVED_POSITION = "gtid_executed";
    private static final Duration LIMIT = Duration.ofHours(1);
    private static final Duration FOLLOW_EVERY = Duration.ofSeconds(1);
    private static final Duration RECOVER_EVERY = Duration.ofSeconds(5);
    private static final Duration CATCH_UP_LIMIT = Duration.ofSeconds(30);
    private static final int CHECK_TRIES = 3;

    private static final RebuildStatus IDLE = new RebuildStatus(RebuildState.IDLE, true, 0, null, null, null, null);
    private static final RebuildStatus RUNNING = new RebuildStatus(RebuildState.RUNNING, false, 0, null, null, null, null);
    private static final RebuildStatus NOT_KNOWN_COMPLETE =
            new RebuildStatus(RebuildState.FAILED, false, 0, null, null, null, null);

    private final ConnectorContainer connector;
    private final SearchCluster search;
    private final Reconciliation reconciliation;
    private final Path state;
    private final Path mappings;
    private final InstantSource clock;

    private final AtomicInteger begun = new AtomicInteger();
    private final AtomicReference<RebuildStatus> status = new AtomicReference<>(NOT_KNOWN_COMPLETE);

    @Autowired
    ContainerRebuild(ConnectorContainer connector,
                     SearchCluster search,
                     Reconciliation reconciliation,
                     @Value("${CDC_STATE_DIR:/state}") Path state,
                     @Value("${MAPPINGS_DIR:../elasticsearch}") Path mappings) {
        this(connector, search, reconciliation, state, mappings, InstantSource.system());
    }

    ContainerRebuild(ConnectorContainer connector,
                     SearchCluster search,
                     Reconciliation reconciliation,
                     Path state,
                     Path mappings,
                     InstantSource clock) {
        this.connector = connector;
        this.search = search;
        this.reconciliation = reconciliation;
        this.state = state;
        this.mappings = mappings;
        this.clock = clock;
    }

    @Override
    public boolean isPossible() {
        return !connector.isUnmanaged();
    }

    @Override
    public RebuildStatus status() {
        return status.get();
    }

    @Override
    public RebuildStatus latest() {
        return status();
    }

    @Override
    public int begun() {
        return begun.get();
    }

    @PostConstruct
    void resume() {
        if (connector.isUnmanaged() || standing() == Standing.COMPLETE) {
            status.set(IDLE);
            return;
        }

        launch(() -> {
            settle();
            recover();
        });
    }

    @Override
    public void start() {
        var before = status.get();
        if (isRunning(before) || !status.compareAndSet(before, RUNNING)) {
            return;
        }

        begun.incrementAndGet();
        launch(() -> {
            attempt(() -> {
                restart();
                follow();
            });
            recover();
        });
    }

    private void recover() {
        while (isIncomplete(status.get())) {
            pause(RECOVER_EVERY);
            settle();
        }
    }

    private void settle() {
        var before = status.get();
        if (!isIncomplete(before)) {
            return;
        }

        var standing = standing();
        if (standing == Standing.COMPLETE) {
            status.compareAndSet(before, begun.get() == 0 ? IDLE : usable(before));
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
        var snapshot = connector.state();
        var deadline = clock.instant().plus(LIMIT);

        while (clock.instant().isBefore(deadline)) {
            var progress = SnapshotProgress.parse(connector.logs(snapshot.startedAt()));
            status.set(new RebuildStatus(RebuildState.RUNNING, false, progress.links(), progress.linksTotal(),
                    progress.linksPerSecond(), progress.seconds(), null));

            if (progress.done()) {
                finish(progress, checkedOnceCaughtUp());
                return;
            }

            var current = connector.state();
            if (!current.isRunning() || current.restarts() > snapshot.restarts()) {
                throw new IllegalStateException("The connector stopped during the snapshot");
            }

            pause(FOLLOW_EVERY);
        }

        throw new IllegalStateException("The snapshot did not finish within " + LIMIT);
    }

    private SyncCheck checkedOnceCaughtUp() {
        var deadline = clock.instant().plus(CATCH_UP_LIMIT);
        var check = checked();

        while (!check.checksumsMatch() && clock.instant().isBefore(deadline)) {
            pause(FOLLOW_EVERY);
            check = checked();
        }

        return check;
    }

    private SyncCheck checked() {
        for (var left = CHECK_TRIES - 1; left > 0; left--) {
            try {
                return check();
            } catch (RuntimeException failure) {
                LOG.warn("The copy is complete but could not be checked, so the check is tried again", failure);
                pause(FOLLOW_EVERY);
            }
        }

        return check();
    }

    private SyncCheck check() {
        search.endBulkLoad(BOTH_INDICES);

        return reconciliation.check();
    }

    private void finish(SnapshotProgress progress, SyncCheck sync) {
        status.set(new RebuildStatus(RebuildState.DONE, true, sync.elasticsearchLinks(), sync.mysqlLinks(),
                progress.linksPerSecond(), progress.seconds(), sync));
    }

    private void attempt(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException | Error failure) {
            LOG.warn("The rebuild failed", failure);

            var last = status.get();
            status.set(new RebuildStatus(
                    RebuildState.FAILED, false, last.rowsDone(), last.rowsTotal(), null, last.seconds(), null));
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
        var mapping = JsonMapper.shared().readTree(file);

        if (!mapping.path("mappings").isObject()) {
            throw new IllegalStateException(file + " holds no mappings");
        }

        return mapping.toString();
    }

    private static boolean isRunning(RebuildStatus status) {
        return status.state() == RebuildState.RUNNING;
    }

    private static boolean isIncomplete(RebuildStatus status) {
        return status.state() == RebuildState.FAILED && !status.indexUsable();
    }

    private static RebuildStatus usable(RebuildStatus failed) {
        return new RebuildStatus(
                RebuildState.FAILED, true, failed.rowsDone(), failed.rowsTotal(), null, failed.seconds(), null);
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
