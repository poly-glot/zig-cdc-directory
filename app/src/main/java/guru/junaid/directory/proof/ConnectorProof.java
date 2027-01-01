package guru.junaid.directory.proof;

import guru.junaid.directory.catalog.Change;
import guru.junaid.directory.catalog.ChangeReport;
import guru.junaid.directory.catalog.ConnectorFigures;
import guru.junaid.directory.catalog.Proof;
import guru.junaid.directory.catalog.RebuildStatus;
import guru.junaid.directory.catalog.SearchCheck;
import guru.junaid.directory.catalog.Stages;
import guru.junaid.directory.catalog.SyncCheck;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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

    private record Sighting(SearchCheck check, Instant at) {}

    private final RowVersions versions;
    private final Expectations expectations;
    private final ConnectorContainer container;
    private final Reconciliation reconciliation;
    private final Telemetry telemetry;
    private final Rebuild rebuild;
    private final InstantSource clock;

    private CompletableFuture<Measured> lastSync;
    private int observing;

    @Autowired
    ConnectorProof(RowVersions versions,
                   Expectations expectations,
                   ConnectorContainer container,
                   Reconciliation reconciliation,
                   Telemetry telemetry,
                   Rebuild rebuild) {
        this(versions, expectations, container, reconciliation, telemetry, rebuild, InstantSource.system());
    }

    ConnectorProof(RowVersions versions,
                   Expectations expectations,
                   ConnectorContainer container,
                   Reconciliation reconciliation,
                   Telemetry telemetry,
                   Rebuild rebuild,
                   InstantSource clock) {
        this.versions = versions;
        this.expectations = expectations;
        this.container = container;
        this.reconciliation = reconciliation;
        this.telemetry = telemetry;
        this.rebuild = rebuild;
        this.clock = clock;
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
        return currentCheck().map(check -> check.join().check()).orElse(null);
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
    public boolean canRebuild() {
        return rebuild.isPossible();
    }

    @Override
    public RebuildStatus rebuild() {
        return rebuild.status();
    }

    @Override
    public RebuildStatus followRebuild() {
        return rebuild.latest();
    }

    @Override
    public synchronized void discardMeasurements() {
        lastSync = null;
        versions.forget();
    }

    private ChangeReport report(Change change) {
        var rebuilds = rebuild.begun();
        if (!rebuild.status().indexUsable()) {
            return unmeasured(SearchCheck.NOT_MEASURED);
        }

        var version = measured(() -> versions.claim(change).orElse(null));
        var expected = version == null ? null : measured(() -> expectations.of(change).orElse(null));
        if (expected == null) {
            return unmeasured(SearchCheck.NOT_MEASURED);
        }

        var sighting = sighting(expected, rebuilds);
        if (rebuild.begun() != rebuilds) {
            return unmeasured(SearchCheck.NOT_MEASURED);
        }

        if (container.isUnmanaged()) {
            var stages = Evidence.searchAlone(change.committedAt(), sighting.at());

            return new ChangeReport(null, stages, null, sighting.check(), connector());
        }

        var evidence = measured(() -> evidence(change.committedAt(), version));
        if (evidence == null) {
            return unmeasured(sighting.check());
        }

        return new ChangeReport(
                sighting.check() == SearchCheck.SEEN ? evidence.documents(change.kind()) : null,
                evidence.stages(change.committedAt(), sighting.at()),
                evidence.lines(),
                sighting.check(),
                connector());
    }

    private ChangeReport unmeasured(SearchCheck search) {
        return new ChangeReport(null, new Stages(null, null, null), null, search, connector());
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
                    () -> new Measured(measured(reconciliation::check), clock.instant()), Thread::startVirtualThread);
        }

        return Optional.of(lastSync);
    }

    private boolean isOutdated(CompletableFuture<Measured> check) {
        if (!check.isDone()) {
            return false;
        }

        return check.isCompletedExceptionally() || check.resultNow().at().plus(SYNC_KEPT).isBefore(clock.instant());
    }

    private Sighting sighting(BooleanSupplier expected, int rebuilds) {
        var deadline = clock.instant().plus(SEARCHABLE_LIMIT);
        var hasAnswered = false;
        RuntimeException lastFailure = null;

        while (clock.instant().isBefore(deadline) && rebuild.begun() == rebuilds) {
            try {
                if (expected.getAsBoolean()) {
                    return new Sighting(SearchCheck.SEEN, clock.instant());
                }
                hasAnswered = true;
            } catch (RuntimeException failure) {
                lastFailure = failure;
            }

            if (!pause(SEARCH_EVERY)) {
                return new Sighting(SearchCheck.NOT_MEASURED, null);
            }
        }

        if (lastFailure != null) {
            LOG.warn("Search did not answer every time it was asked", lastFailure);
        }

        return new Sighting(hasAnswered ? SearchCheck.TIMED_OUT : SearchCheck.NOT_MEASURED, null);
    }

    private Evidence evidence(Instant committedAt, RowVersion version) {
        var latest = Evidence.of(ConnectorLog.parse(container.logs(committedAt)), version);
        var deadline = clock.instant().plus(ECHO_LIMIT);

        while (!latest.settled() && clock.instant().isBefore(deadline) && pause(ECHO_EVERY)) {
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
            LOG.warn("Not measured", failure);
            return null;
        }
    }
}
