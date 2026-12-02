package io.github.yuvrajtiwary.earlybird.common.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.yuvrajtiwary.earlybird.support.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Issue #141: Redis stops at a daily budget, and callers use their fallbacks until the next UTC day. */
class RedisGuardTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-02T23:00:00Z"));
    private final AtomicInteger sent = new AtomicInteger();
    private final RedisGuard guard = new RedisGuard("test", clock, new SimpleMeterRegistry(), 5);

    @Test
    void pastTheDailyBudgetNoCommandIsSentUntilTheNextUtcDay() {
        for (int i = 0; i < 4; i++) {
            assertThat(guard.call(1, sent::incrementAndGet)).isPresent();
        }
        assertThat(guard.call(2, sent::incrementAndGet)).as("would make 6").isEmpty();
        assertThat(guard.call(1, sent::incrementAndGet)).as("the fifth").isPresent();
        assertThat(guard.call(1, sent::incrementAndGet)).isEmpty();
        assertThat(sent).hasValue(5);

        clock.advance(Duration.ofHours(1)); // 00:00 UTC
        assertThat(guard.call(1, sent::incrementAndGet)).isPresent();
        assertThat(sent).hasValue(6);
    }

    @Test
    void theProductionBudgetFitsUpstashsFreeMonth() {
        assertThat(RedisGuard.DAILY_BUDGET * 31).isLessThanOrEqualTo(500_000);
    }
}
