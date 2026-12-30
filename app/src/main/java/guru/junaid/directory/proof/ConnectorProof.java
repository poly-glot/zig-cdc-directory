package guru.junaid.directory.proof;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeReport;
import guru.junaid.directory.catalog.ConnectorFigures;
import guru.junaid.directory.catalog.Proof;
import guru.junaid.directory.catalog.RebuildStatus;
import guru.junaid.directory.catalog.Stages;
import guru.junaid.directory.catalog.SyncCheck;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class ConnectorProof implements Proof {

    private static final Logger LOG = LoggerFactory.getLogger(ConnectorProof.class);
    private static final Duration SEARCHABLE_LIMIT = Duration.ofSeconds(60);
    private static final Duration SEARCH_EVERY = Duration.ofMillis(25);
    private static final Duration ECHO_LIMIT = Duration.ofSeconds(3);
    private static final Duration ECHO_EVERY = Duration.ofMillis(200);

    private static final Duration SYNC_KEPT = Duration.ofSeconds(5);

    private record Measured(SyncCheck check, Instant at) {}

    private final RowVersions versions;
    private final Expectations expectations;
    private final ConnectorContainer container;
    private final Reconciliation reconciliation;
    private final Telemetry telemetry;
    private final Rebuild rebuild;

    private CompletableFuture<Measured> lastSync;
    private int observing;

    ConnectorProof(RowVersions versions,
                   Expectations expectations,
                   ConnectorContainer container,
                   Reconciliation reconciliation,
                   Telemetry telemetry,
                   Rebuild rebuild) {
        this.versions = versions;
        this.expectations = expectations;
        this.container = container;
        this.reconciliation = reconciliation;
        this.telemetry = telemetry;
        this.rebuild = rebuild;
    }

    @Override
    public ChangeReport observe(Change change) {
        beginObserving();

        try {
            return report(change);
        } finally {
            endObserving();
        }
    }

    @Override
    public SyncCheck sync() {
        var check = currentCheck();

        return check.isEmpty() ? null : check.get().join().check();
    }

    @Override
    public ConnectorFigures connector() {
        var memory = measured(container::memoryBytes);
        var behind = telemetry.behindSeconds();
        var binary = measured(container::binaryBytes);

        if (memory == null && behind == null && binary == null) {
            return null;
        }

        return new ConnectorFigures(memory, behind, binary);
    }

    @Override
    public void startRebuild() {
        rebuild.start();
    }

    @Override
    public RebuildStatus rebuild() {
        return rebuild.status();
    }

    private ChangeReport report(Change change) {
        if (!rebuild.isFinished()) {
            return unmeasured();
        }

        var version = measured(() -> versions.claim(change).orElse(null));
        var expected = version == null ? null : measured(() -> expectations.of(change).orElse(null));
        if (expected == null) {
            return unmeasured();
        }

        var searchableAt = measured(() -> firstTrue(expected).orElse(null));
        var evidence = measured(() -> evidence(change.committedAt(), version));
        if (evidence == null) {
            return unmeasured();
        }

        return new ChangeReport(
                searchableAt == null ? null : evidence.documents(change.kind()),
                evidence.stages(change.committedAt(), searchableAt),
                evidence.lines(),
                null,
                connector());
    }

    private ChangeReport unmeasured() {
        return new ChangeReport(null, new Stages(null, null, null), null, null, connector());
    }

    private synchronized void beginObserving() {
        observing++;
        lastSync = null;
    }

    private synchronized void endObserving() {
        observing--;
    }

    private synchronized Optional<CompletableFuture<Measured>> currentCheck() {
        if (observing > 0) {
            return Optional.empty();
        }

        if (lastSync == null || isOutdated(lastSync)) {
            lastSync = CompletableFuture.supplyAsync(
                    () -> new Measured(measured(reconciliation::check), Instant.now()));
        }

        return Optional.of(lastSync);
    }

    private static boolean isOutdated(CompletableFuture<Measured> check) {
        return check.isDone() && check.resultNow().at().plus(SYNC_KEPT).isBefore(Instant.now());
    }

    private static Optional<Instant> firstTrue(BooleanSupplier expected) {
        var deadline = Instant.now().plus(SEARCHABLE_LIMIT);

        while (Instant.now().isBefore(deadline)) {
            if (expected.getAsBoolean()) {
                return Optional.of(Instant.now());
            }
            if (!pause(SEARCH_EVERY)) {
                break;
            }
        }

        return Optional.empty();
    }

    private Evidence evidence(Instant committedAt, RowVersion version) {
        var latest = Evidence.of(ConnectorLog.parse(container.logs(committedAt)), version);
        var deadline = Instant.now().plus(ECHO_LIMIT);

        while (!latest.settled() && Instant.now().isBefore(deadline) && pause(ECHO_EVERY)) {
            var next = Evidence.of(ConnectorLog.parse(container.logs(committedAt)), version);
            latest = next.settledAfter(latest);
        }

        return latest;
    }

    private static boolean pause(Duration time) {
        try {
            Thread.sleep(time);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static <T> T measured(Supplier<T> measurement) {
        try {
            return measurement.get();
        } catch (RuntimeException failure) {
            LOG.warn("Not measured: {}", failure.toString());
            return null;
        }
    }
}
