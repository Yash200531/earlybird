package io.github.yuvrajtiwary.earlybird.web;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * Issue #143: the bytes the web layer sent today (UTC), as Tomcat counts them after compression, against a daily
 * budget. Render suspends the service past 5 GB of outbound traffic a month and job checks use about half of that, so
 * the website gets at most {@value #DAILY_BYTES} bytes a day, about 1.2 GB a month. Normal traffic is a few MB a
 * day; only a flood reaches it, and then pages and images are refused until the next UTC day.
 */
final class OutboundBudget {

    static final long DAILY_BYTES = 40L * 1024 * 1024;

    private final Clock clock;
    private final long dailyBytes;
    private LocalDate day = LocalDate.MIN;
    private long sent;

    OutboundBudget(Clock clock) {
        this(clock, DAILY_BYTES);
    }

    OutboundBudget(Clock clock, long dailyBytes) {
        this.clock = clock;
        this.dailyBytes = dailyBytes;
    }

    /** One response's bytes, as written to the client. */
    synchronized void add(long bytes) {
        roll();
        if (bytes > 0) {
            sent += bytes;
        }
    }

    /** True once today's budget is used up. */
    synchronized boolean spent() {
        roll();
        return sent >= dailyBytes;
    }

    synchronized long sentToday() {
        roll();
        return sent;
    }

    private void roll() {
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (!today.equals(day)) {
            day = today;
            sent = 0;
        }
    }
}
