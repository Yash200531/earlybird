package io.github.yuvrajtiwary.earlybird.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.yuvrajtiwary.earlybird.telegram.api.TelegramApi;
import io.github.yuvrajtiwary.earlybird.telegram.api.TelegramException;
import io.github.yuvrajtiwary.earlybird.telegram.api.Update;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Issue #72: local-development polling must advance offsets, retry full lanes, and survive errors. */
class PollingReceiverTest {

    private static final Duration TINY = Duration.ofMillis(5);

    private final TelegramApi api = mock(TelegramApi.class);
    private final UpdateDispatcher dispatcher = mock(UpdateDispatcher.class);
    private PollingReceiver receiver;

    @BeforeEach
    void stubBotProfile() {
        when(api.getMyShortDescription()).thenReturn(Texts.botShortDescription());
        when(api.getMyDescription()).thenReturn(Texts.botDescription());
    }

    @AfterEach
    void stopReceiver() {
        if (receiver != null) {
            receiver.stop();
        }
    }

    @Test
    void theOffsetAdvancesPastTheLastUpdate() throws Exception {
        Update first = update(42);
        CountDownLatch askedForNext = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(api.getUpdates(anyLong(), anyInt())).thenAnswer(inv -> {
            long offset = inv.getArgument(0);
            int n = calls.incrementAndGet();
            if (n == 1) {
                assertThat(offset).isZero();
                return List.of(first);
            }
            assertThat(offset).isEqualTo(43);
            askedForNext.countDown();
            hangUntilStopped();
            return List.of();
        });
        when(dispatcher.dispatch(first)).thenReturn(true);

        receiver = newReceiver();
        receiver.start();

        assertThat(askedForNext.await(2, TimeUnit.SECONDS)).isTrue();
        verify(api, timeout(1000).atLeastOnce()).getUpdates(eq(43L), anyInt());
    }

    @Test
    void aFullLaneIsRetriedUntilAccepted() throws Exception {
        Update update = update(7);
        CountDownLatch accepted = new CountDownLatch(1);
        AtomicInteger offers = new AtomicInteger();
        when(api.getUpdates(anyLong(), anyInt())).thenAnswer(inv -> {
            if (offers.get() == 0) {
                return List.of(update);
            }
            hangUntilStopped();
            return List.of();
        });
        when(dispatcher.dispatch(update)).thenAnswer(inv -> {
            int n = offers.incrementAndGet();
            if (n < 3) {
                return false;
            }
            accepted.countDown();
            return true;
        });

        receiver = newReceiver();
        receiver.start();

        assertThat(accepted.await(2, TimeUnit.SECONDS)).isTrue();
        verify(dispatcher, timeout(1000).times(3)).dispatch(update);
        verify(api, timeout(1000).atLeastOnce()).getUpdates(eq(8L), anyInt());
    }

    @Test
    void a409PausesLongerThanOtherErrorsThenPollingResumes() throws Exception {
        CountDownLatch resumed = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(api.getUpdates(anyLong(), anyInt())).thenAnswer(inv -> {
            int n = calls.incrementAndGet();
            if (n == 1) {
                throw new TelegramException(409, "Conflict: terminated by other getUpdates", null);
            }
            if (n == 2) {
                throw new TelegramException(500, "Internal Server Error", null);
            }
            resumed.countDown();
            hangUntilStopped();
            return List.of();
        });

        long conflictMs = 40;
        long otherMs = 10;
        receiver = new PollingReceiver(api, dispatcher, TINY, Duration.ofMillis(conflictMs), Duration.ofMillis(otherMs));
        long started = System.nanoTime();
        receiver.start();

        assertThat(resumed.await(2, TimeUnit.SECONDS)).isTrue();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertThat(elapsedMs).isGreaterThanOrEqualTo(conflictMs + otherMs);
        verify(api, timeout(1000).atLeast(3)).getUpdates(anyLong(), anyInt());
    }

    @Test
    void stopEndsTheLoopAndClearsRunning() throws Exception {
        CountDownLatch polling = new CountDownLatch(1);
        when(api.getUpdates(anyLong(), anyInt())).thenAnswer(inv -> {
            polling.countDown();
            hangUntilStopped();
            return List.of();
        });

        receiver = newReceiver();
        receiver.start();
        assertThat(polling.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(receiver.isRunning()).isTrue();

        receiver.stop();
        assertThat(receiver.isRunning()).isFalse();
        // Give the virtual thread a moment to leave the loop after interrupt.
        Thread.sleep(50);
    }

    private PollingReceiver newReceiver() {
        return new PollingReceiver(api, dispatcher, TINY, TINY, TINY);
    }

    private static Update update(long id) {
        return new Update(id, null, null);
    }

    private void hangUntilStopped() throws InterruptedException {
        while (receiver != null && receiver.isRunning()) {
            Thread.sleep(20);
        }
    }
}
