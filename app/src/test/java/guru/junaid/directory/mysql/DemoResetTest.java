package guru.junaid.directory.mysql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;

class DemoResetTest {

    private static final Instant START = Instant.parse("2027-01-01T10:00:00Z");
    private static final Duration HOUR = Duration.ofHours(1);

    private final DemoBaseline baseline = mock(DemoBaseline.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(START);
    private final List<Runnable> background = new ArrayList<>();
    private final AtomicInteger restored = new AtomicInteger();
    private final AtomicBoolean isRebuilding = new AtomicBoolean();

    @Test
    void offMeansTheDatabaseIsNeverAsked() {
        var demo = demo("");

        change(demo, true);
        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);

        assertThat(demo.undoneAfter()).isEmpty();
        verifyNoInteractions(baseline);
    }

    @Test
    void aMissingBaselineTurnsItOff() {
        var demo = demo("PT1H");

        change(demo, true);

        assertThat(demo.undoneAfter()).isEmpty();
        verify(baseline, never()).markChanged();
    }

    @Test
    void onlyTheFirstSuccessfulChangeIsMarked() {
        var demo = ready();

        change(demo, false);
        verify(baseline, never()).markChanged();

        change(demo, true);
        change(demo, true);
        verify(baseline).markChanged();
    }

    @Test
    void nothingIsRestoredBeforeTheDurationHasPassed() {
        var demo = ready();
        change(demo, true);

        now.set(START.plus(HOUR).minusSeconds(1));
        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);

        assertThat(background).isEmpty();
    }

    @Test
    void nothingIsRestoredWhenNothingWasChanged() {
        var demo = ready();

        now.set(START.plus(HOUR));
        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);

        assertThat(background).isEmpty();
    }

    @Test
    void manyRequestsStartOneRestoreAndDoNotWaitForIt() {
        var demo = ready();
        change(demo, true);
        now.set(START.plus(HOUR));

        IntStream.range(0, 50).parallel().forEach(request -> demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet));

        assertThat(background).hasSize(1);
        verify(baseline, never()).restore();

        background.getFirst().run();
        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);

        verify(baseline).restore();
        verify(baseline).markRestored();
        assertThat(background).hasSize(1);
        assertThat(restored).hasValue(1);
    }

    @Test
    void changesAreRefusedWhileTheDataIsBeingRestored() {
        var demo = ready();
        change(demo, true);
        now.set(START.plus(HOUR));
        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);

        assertThatThrownBy(demo::beginChange).isInstanceOf(Refusal.class).hasMessage(DemoReset.RESETTING);

        background.getFirst().run();
        change(demo, true);

        verify(baseline, times(2)).markChanged();
    }

    @Test
    void aFailedRestoreIsTriedAgainAndStaysMarked() {
        var demo = ready();
        change(demo, true);
        now.set(START.plus(HOUR));
        when(baseline.restore()).thenThrow(new CannotAcquireLockException("locked")).thenReturn(1L);

        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);
        background.getFirst().run();
        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);

        verify(baseline, never()).markRestored();
        assertThat(background).hasSize(1);

        now.set(now.get().plus(DemoReset.RETRY_AFTER));
        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);
        background.getLast().run();

        verify(baseline).markRestored();
        assertThat(restored).hasValue(1);
    }

    @Test
    void anOldMarkerIsRestoredByAFreshInstance() {
        when(baseline.firstChange()).thenReturn(Optional.of(START.minus(HOUR)));
        var demo = ready();

        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);

        assertThat(background).hasSize(1);
    }

    @Test
    void aRestoreThatFallsDueDuringARebuildWaitsForItsEnd() {
        var demo = ready();
        change(demo, true);
        now.set(START.plus(HOUR));

        isRebuilding.set(true);
        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);
        assertThat(background).isEmpty();
        change(demo, true);

        isRebuilding.set(false);
        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);
        background.getFirst().run();
        verify(baseline).restore();
    }

    @Test
    void aRebuildThatBeginsBeforeTheRestoreHasTheLockComesFirst() {
        var demo = ready();
        change(demo, true);
        now.set(START.plus(HOUR));
        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);

        isRebuilding.set(true);
        background.getFirst().run();

        verify(baseline, never()).restore();
        change(demo, true);

        isRebuilding.set(false);
        demo.restoreIfDue(isRebuilding::get, restored::incrementAndGet);
        background.getLast().run();
        verify(baseline).restore();
    }

    private DemoReset ready() {
        when(baseline.isTaken()).thenReturn(true);

        return demo("PT1H");
    }

    private DemoReset demo(String after) {
        return new DemoReset(baseline, after, now::get, background::add);
    }

    private static void change(DemoReset demo, boolean succeeded) {
        demo.beginChange();
        demo.endChange(succeeded);
    }
}
