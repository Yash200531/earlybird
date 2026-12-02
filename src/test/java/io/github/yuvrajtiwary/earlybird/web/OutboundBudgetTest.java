package io.github.yuvrajtiwary.earlybird.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.yuvrajtiwary.earlybird.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Issue #143: the web layer's bytes, counted per UTC day against a budget. */
class OutboundBudgetTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-02T23:30:00Z"));
    private final OutboundBudget budget = new OutboundBudget(clock, 1_000);

    @Test
    void theBudgetIsSpentAtItsBytesAndRefillsAtUtcMidnight() {
        budget.add(600);
        budget.add(-5); // nothing written: Tomcat reports 0 or less
        assertThat(budget.spent()).isFalse();
        budget.add(400);
        assertThat(budget.spent()).isTrue();
        assertThat(budget.sentToday()).isEqualTo(1_000);

        clock.advance(Duration.ofMinutes(30));
        assertThat(budget.spent()).isFalse();
        assertThat(budget.sentToday()).isZero();
    }

    @Test
    void theDailyBudgetKeepsTheWebsiteFarUnderRendersMonth() {
        assertThat(OutboundBudget.DAILY_BYTES * 31).isLessThan(1_500L * 1024 * 1024);
    }
}
