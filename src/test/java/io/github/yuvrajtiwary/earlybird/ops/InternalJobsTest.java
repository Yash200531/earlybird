package io.github.yuvrajtiwary.earlybird.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.yuvrajtiwary.earlybird.alerts.DigestService;
import io.github.yuvrajtiwary.earlybird.poller.TickService;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** Issue #137: a run cut short by a shutdown gives its lock back, so the next instance can tick at once. */
class InternalJobsTest {

    /** A lock without a lease: held until released, counting releases. */
    private static final class FakeLock implements DistributedLock {
        final Map<String, Integer> owners = new HashMap<>();
        final AtomicInteger releases = new AtomicInteger();
        private int next;

        @Override
        public synchronized Optional<Handle> tryAcquire(String name, Duration ttl) {
            if (owners.containsKey(name)) {
                return Optional.empty();
            }
            int owner = ++next;
            owners.put(name, owner);
            return Optional.of(() -> {
                synchronized (this) {
                    releases.incrementAndGet();
                    owners.remove(name, owner); // only its owner can release it
                }
            });
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    @Test
    void aShutdownGivesBackTheLockOfATickStillRunning() throws Exception {
        FakeLock lock = new FakeLock();
        TickService ticks = mock(TickService.class);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        doAnswer(call -> {
            started.countDown();
            finish.await(5, TimeUnit.SECONDS);
            finished.countDown();
            return null;
        }).when(ticks).runTick();
        InternalJobs jobs = new InternalJobs(lock, provider(ticks), provider((DigestService) null), provider(null));

        assertThat(jobs.start(InternalJobs.Job.TICK)).isEqualTo(InternalJobs.Start.STARTED);
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(jobs.start(InternalJobs.Job.TICK)).as("while it runs").isEqualTo(InternalJobs.Start.SKIPPED);

        jobs.destroy(); // the app shuts down mid-tick

        assertThat(lock.owners).doesNotContainKey("tick");
        assertThat(lock.releases).hasValue(1);

        // The cut-short run, if it does end, doesn't release again: the lock may be someone else's by then.
        finish.countDown();
        assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(100);
        assertThat(lock.releases).hasValue(1);
    }

    @Test
    void aRunThatEndsReleasesItsLockOnceAndShutdownHasNothingLeft() {
        FakeLock lock = new FakeLock();
        InternalJobs jobs = new InternalJobs(lock, provider(mock(TickService.class)), provider(null), provider(null));

        assertThat(jobs.runNow(InternalJobs.Job.TICK)).isEqualTo(InternalJobs.Start.STARTED);
        jobs.destroy();

        assertThat(lock.releases).hasValue(1);
        assertThat(jobs.runNow(InternalJobs.Job.TICK)).isEqualTo(InternalJobs.Start.STARTED);
    }
}
