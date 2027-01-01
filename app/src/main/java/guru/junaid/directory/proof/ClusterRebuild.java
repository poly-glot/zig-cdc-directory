package guru.junaid.directory.proof;

import guru.junaid.directory.catalog.RebuildState;
import guru.junaid.directory.catalog.RebuildStatus;
import guru.junaid.directory.catalog.SyncCheck;
import guru.junaid.directory.mysql.Refusal;
import guru.junaid.directory.proof.ConnectorPod.Order;
import guru.junaid.directory.proof.ConnectorPod.Pod;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnExpression("!'${KUBERNETES_URL:}'.isBlank()")
class ClusterRebuild implements Rebuild {

    private static final Logger LOG = LoggerFactory.getLogger(ClusterRebuild.class);
    private static final String STREAMING = "streaming include=";
    private static final Duration LIMIT = Duration.ofHours(1);
    private static final Duration CATCH_UP_LIMIT = Duration.ofSeconds(30);
    private static final Duration KEPT = Duration.ofSeconds(5);
    private static final Duration PATIENCE = Duration.ofSeconds(20);

    private static final RebuildStatus IDLE = new RebuildStatus(RebuildState.IDLE, true, 0, null, null, null, null);
    private static final RebuildStatus RUNNING = new RebuildStatus(RebuildState.RUNNING, false, 0, null, null, null, null);
    private static final RebuildStatus NOT_KNOWN_COMPLETE =
            new RebuildStatus(RebuildState.FAILED, false, 0, null, null, null, null);

    record Result(String requested, Double linksPerSecond, Double seconds, SyncCheck sync) {}

    private final ConnectorPod connector;
    private final Reconciliation reconciliation;
    private final Duration interval;
    private final InstantSource clock;

    private final AtomicInteger begun = new AtomicInteger();
    private final AtomicReference<RebuildStatus> known = new AtomicReference<>();
    private final AtomicReference<Instant> lookedAt = new AtomicReference<>(Instant.MIN);
    private final Lock step = new ReentrantLock();
    private CompletableFuture<Void> looking = CompletableFuture.completedFuture(null);
    private Instant copiedAt;

    @Autowired
    ClusterRebuild(ConnectorPod connector,
                   Reconciliation reconciliation,
                   @Value("${demo.rebuild-interval}") Duration interval) {
        this(connector, reconciliation, interval, InstantSource.system());
    }

    ClusterRebuild(ConnectorPod connector, Reconciliation reconciliation, Duration interval, InstantSource clock) {
        this.connector = connector;
        this.reconciliation = reconciliation;
        this.interval = interval;
        this.clock = clock;
    }

    @Override
    public boolean isPossible() {
        return true;
    }

    @Override
    public int begun() {
        return begun.get();
    }

    @Override
    public RebuildStatus status() {
        var last = known.get();
        if (last == null) {
            return latest();
        }

        if (lookedAt.get().plus(KEPT).isBefore(clock.instant())) {
            look();
        }

        return last;
    }

    @Override
    public RebuildStatus latest() {
        look().copy().completeOnTimeout(null, PATIENCE.toSeconds(), TimeUnit.SECONDS).join();

        return Optional.ofNullable(known.get()).orElse(NOT_KNOWN_COMPLETE);
    }

    @Override
    public void start() {
        if (latest().state() == RebuildState.RUNNING) {
            return;
        }

        step.lock();
        try {
            advance();
            if (known.get().state() == RebuildState.RUNNING) {
                return;
            }

            request();
            advance();
        } catch (HttpClientErrorException.Conflict startedElsewhere) {
            advance();
        } catch (RestClientException unreachable) {
            LOG.warn("The rebuild could not be started", unreachable);
            throw new Refusal("The connector could not be reached, so the rebuild did not start. Try again in a moment.", unreachable);
        } finally {
            step.unlock();
        }
    }

    private void request() {
        var last = connector.order();
        var now = clock.instant();
        refuseTooSoon(last, now);

        if (connector.pod().isEmpty()) {
            throw new Refusal("The connector is paused, so the search index cannot be rebuilt now.");
        }

        connector.request(last, now);
        begun.incrementAndGet();
        copiedAt = null;
        known.set(RUNNING);
    }

    private void refuseTooSoon(Order last, Instant now) {
        if (last.requested() == null) {
            return;
        }

        var copied = resultOf(last).map(Result::seconds).orElse(0.0);
        var ended = Instant.parse(last.requested()).plusSeconds(Math.round(copied));
        var wait = Duration.between(now, ended.plus(interval));

        if (wait.isPositive()) {
            throw new Refusal("The next rebuild can start in " + minutes(wait) + ".");
        }
    }

    private synchronized CompletableFuture<Void> look() {
        if (looking.isDone()) {
            looking = CompletableFuture.runAsync(this::advance, Thread::startVirtualThread);
        }

        return looking;
    }

    private void advance() {
        step.lock();
        try {
            lookedAt.set(clock.instant());
            known.set(statusOf(connector.order()));
        } catch (RuntimeException unreachable) {
            LOG.warn("The rebuild could not be followed", unreachable);
            known.compareAndSet(null, NOT_KNOWN_COMPLETE);
        } finally {
            step.unlock();
        }
    }

    private RebuildStatus statusOf(Order order) {
        if (order.requested() == null) {
            return IDLE;
        }

        var status = resultOf(order).map(ClusterRebuild::done).orElseGet(() -> unfinished(order));
        var isOverdue = clock.instant().isAfter(Instant.parse(order.requested()).plus(LIMIT));

        return isOverdue && status.state() == RebuildState.RUNNING ? failed() : status;
    }

    private RebuildStatus unfinished(Order order) {
        var found = connector.pod().filter(pod -> !pod.isLeaving());
        if (found.isEmpty()) {
            return RUNNING;
        }

        var pod = found.get();
        if (isFromBefore(order, pod)) {
            connector.replace(pod);
            return RUNNING;
        }

        if (pod.isBroken()) {
            return failed();
        }

        return pod.rebuild() != null && pod.isRunning() ? copying(order) : RUNNING;
    }

    private RebuildStatus copying(Order order) {
        var log = connector.log();
        var progress = SnapshotProgress.parse(log);
        var copying = new RebuildStatus(RebuildState.RUNNING, false, progress.links(), progress.linksTotal(),
                progress.linksPerSecond(), progress.seconds(), null);

        if (!progress.done() && !log.contains(STREAMING)) {
            return copying;
        }

        known.set(copying);
        copiedAt = Optional.ofNullable(copiedAt).orElseGet(clock::instant);

        var sync = reconciliation.check();
        if (!sync.checksumsMatch() && clock.instant().isBefore(copiedAt.plus(CATCH_UP_LIMIT))) {
            return copying;
        }

        var result = new Result(order.requested(), progress.linksPerSecond(), progress.seconds(), sync);
        connector.finish(order, JsonMapper.shared().writeValueAsString(result));

        return done(result);
    }

    private RebuildStatus failed() {
        var last = Optional.ofNullable(known.get()).orElse(NOT_KNOWN_COMPLETE);

        return new RebuildStatus(
                RebuildState.FAILED, false, last.rowsDone(), last.rowsTotal(), null, last.seconds(), null);
    }

    private static RebuildStatus done(Result result) {
        var sync = result.sync();

        return new RebuildStatus(RebuildState.DONE, true, sync.elasticsearchLinks(), sync.mysqlLinks(),
                result.linksPerSecond(), result.seconds(), sync);
    }

    private static boolean isFromBefore(Order order, Pod pod) {
        return pod.rebuild() != null && !pod.rebuild().equals(order.requested());
    }

    private static Optional<Result> resultOf(Order order) {
        return Optional.ofNullable(order.finished())
                .map(finished -> JsonMapper.shared().readValue(finished, Result.class))
                .filter(result -> result.requested().equals(order.requested()));
    }

    private static String minutes(Duration time) {
        var whole = time.plusSeconds(59).toMinutes();

        return whole == 1 ? "1 minute" : whole + " minutes";
    }
}
