package guru.junaid.directory.mysql;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DemoReset {

    static final Duration RETRY_AFTER = Duration.ofMinutes(1);
    static final String RESETTING = "The demo data is being reset. Try again in a moment.";

    private static final Logger LOG = LoggerFactory.getLogger(DemoReset.class);

    private final DemoBaseline baseline;
    private final InstantSource clock;
    private final Executor background;
    private final Duration after;
    private final ReadWriteLock changes = new ReentrantReadWriteLock();
    private final AtomicBoolean restoring = new AtomicBoolean();
    private final AtomicReference<Instant> firstChange = new AtomicReference<>();

    @Autowired
    DemoReset(DemoBaseline baseline, @Value("${demo.reset-after:}") String after) {
        this(baseline, after, InstantSource.system(), Thread::startVirtualThread);
    }

    DemoReset(DemoBaseline baseline, String after, InstantSource clock, Executor background) {
        this.baseline = baseline;
        this.clock = clock;
        this.background = background;
        this.after = usable(after);
    }

    public Optional<Duration> undoneAfter() {
        return Optional.ofNullable(after);
    }

    public void restoreIfDue(BooleanSupplier isHeldBack, Runnable onRestored) {
        if (!isDue() || isHeldBack.getAsBoolean() || !restoring.compareAndSet(false, true)) {
            return;
        }

        if (!isDue()) {
            restoring.set(false);
            return;
        }

        background.execute(() -> restore(isHeldBack, onRestored));
    }

    public void beginChange() {
        if (restoring.get() || !changes.readLock().tryLock()) {
            throw new Refusal(RESETTING);
        }
    }

    public void endChange(boolean succeeded) {
        try {
            if (succeeded && after != null && firstChange.compareAndSet(null, clock.instant())) {
                baseline.markChanged();
            }
        } finally {
            changes.readLock().unlock();
        }
    }

    private Duration usable(String configured) {
        if (configured.isBlank()) {
            return null;
        }

        var duration = Duration.parse(configured);

        if (!baseline.isTaken()) {
            LOG.error("DEMO_RESET_AFTER is set but the baseline or state table is missing or empty, so nothing is reset");
            return null;
        }

        baseline.firstChange().ifPresent(firstChange::set);

        return duration;
    }

    private boolean isDue() {
        var since = firstChange.get();

        return after != null && since != null && !clock.instant().isBefore(since.plus(after));
    }

    private void restore(BooleanSupplier isHeldBack, Runnable onRestored) {
        changes.writeLock().lock();

        try {
            if (isHeldBack.getAsBoolean()) {
                return;
            }

            var started = clock.instant();
            var rows = baseline.restore();
            baseline.markRestored();
            firstChange.set(null);
            onRestored.run();

            LOG.info("Demo data reset: {} rows in {} ms", rows, Duration.between(started, clock.instant()).toMillis());
        } catch (RuntimeException failure) {
            firstChange.set(clock.instant().minus(after).plus(RETRY_AFTER));
            LOG.error("Demo data not reset, trying again in {}", RETRY_AFTER, failure);
        } finally {
            changes.writeLock().unlock();
            restoring.set(false);
        }
    }
}
