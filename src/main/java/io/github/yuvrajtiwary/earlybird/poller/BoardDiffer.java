package io.github.yuvrajtiwary.earlybird.poller;

import io.github.yuvrajtiwary.earlybird.persistence.Board;
import io.github.yuvrajtiwary.earlybird.sources.SourceJob;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The poller's decision rules, as pure functions so they can be tested without a database or network
 * (spec section 3.6, plus the baseline rule).
 */
public final class BoardDiffer {

    /** A posting missing from this many successful checks in a row is closed. */
    public static final int CLOSE_AFTER_MISSES = 2;

    /** A board that had at least this many jobs and suddenly lists none is suspicious... */
    static final int SUSPICIOUS_IF_HAD_AT_LEAST = 5;

    /** ...until it has said "0 jobs" this many times in a row. */
    static final int EMPTY_CHECKS_BEFORE_BELIEVED = 3;

    /** Baseline jobs published within this window are still tagged, for "recent matches" and the digest. */
    static final Duration RECENT_BASELINE_WINDOW = Duration.ofHours(48);

    /** A regular check finding more new jobs than this, and more than half its list, is a flood (issue #145). */
    static final int FLOOD_NEW_JOBS = 100;

    private BoardDiffer() {}

    /** The first successful check of a board finds jobs that were already there: they are the baseline. */
    public static boolean isBaselineCheck(Board board) {
        return board.lastSuccessAt() == null;
    }

    /**
     * Issue #145: a regular check that suddenly finds more than {@value #FLOOD_NEW_JOBS} new jobs, over half of what
     * it listed, most likely saw the site change its job ids (a migration, a new ATS setup), not a hiring spree.
     * Treated like a first check: only the jobs posted in the last {@link #RECENT_BASELINE_WINDOW} are described and
     * announced, instead of one detail call per job and every one inserted as new.
     */
    public static boolean isFlood(int newJobs, int listed) {
        return newJobs > FLOOD_NEW_JOBS && newJobs * 2 > listed;
    }

    /**
     * A board that had {@value #SUSPICIOUS_IF_HAD_AT_LEAST}+ jobs and now returns 0 is more likely broken
     * (a bad deploy, an auth glitch) than truly empty. Closing every posting would be wrong, so the first
     * {@code EMPTY_CHECKS_BEFORE_BELIEVED - 1} such answers are ignored.
     */
    public static boolean isSuspiciousEmpty(Board board, int jobsNow) {
        return jobsNow == 0
                && board.lastJobCount() != null
                && board.lastJobCount() >= SUSPICIOUS_IF_HAD_AT_LEAST
                && board.consecutiveEmptyChecks() + 1 < EMPTY_CHECKS_BEFORE_BELIEVED;
    }

    /** Drops repeated ids (keeps the first), since a list is keyed by id from here on. */
    public static List<SourceJob> dedupe(List<SourceJob> jobs) {
        Set<String> seen = new HashSet<>();
        List<SourceJob> unique = new ArrayList<>(jobs.size());
        for (SourceJob job : jobs) {
            if (seen.add(job.externalId())) {
                unique.add(job);
            }
        }
        return unique;
    }

    /** Jobs whose id this board has never had. */
    public static List<SourceJob> newJobs(List<SourceJob> current, Set<String> knownIds) {
        return current.stream().filter(j -> !knownIds.contains(j.externalId())).toList();
    }

    /**
     * The baseline jobs that will be announced ({@link #shouldPublish}) but came without a description, newest first,
     * at most {@code cap} (issue #112). Workday lists carry no descriptions.
     */
    public static List<SourceJob> recentWithoutDescription(List<SourceJob> fresh, Instant now, int cap) {
        return fresh.stream()
                .filter(j -> j.description() == null && shouldPublish(true, false, j.publishedAt(), now))
                .sorted(java.util.Comparator.comparing(SourceJob::publishedAt).reversed())
                .limit(cap)
                .toList();
    }

    /** {@code jobs}, with each one {@code described} lists replaced by that version; the rest unchanged. */
    public static List<SourceJob> withDescriptions(List<SourceJob> jobs, List<SourceJob> described) {
        Map<String, SourceJob> byId = new java.util.HashMap<>();
        described.forEach(j -> byId.putIfAbsent(j.externalId(), j));
        return jobs.stream().map(j -> byId.getOrDefault(j.externalId(), j)).toList();
    }

    /**
     * Whether a posting goes on to tagging and matching (PostingDiscovered). Reposts never do. Baseline
     * postings do only if the source gives a trustworthy publish time within the last 48 hours of when we
     * first saw them. Uses {@code firstSeenAt}, not the current time, so the answer never changes later
     * (the outbox relay relies on that).
     */
    public static boolean shouldPublish(boolean baseline, boolean repost, Instant publishedAt, Instant firstSeenAt) {
        if (repost) {
            return false;
        }
        if (!baseline) {
            return true;
        }
        return publishedAt != null && !publishedAt.isBefore(firstSeenAt.minus(RECENT_BASELINE_WINDOW));
    }
}
