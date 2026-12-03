package io.github.yuvrajtiwary.earlybird.web;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.yuvrajtiwary.earlybird.common.PrepLink;
import io.github.yuvrajtiwary.earlybird.common.redis.RedisGuard;
import io.github.yuvrajtiwary.earlybird.enrich.GeminiBudget;
import io.github.yuvrajtiwary.earlybird.events.KafkaMonitor;
import io.github.yuvrajtiwary.earlybird.persistence.PublicStatsRepository;
import io.github.yuvrajtiwary.earlybird.persistence.PublicStatsRepository.Count;
import io.github.yuvrajtiwary.earlybird.persistence.PublicStatsRepository.LiveQuery;
import io.github.yuvrajtiwary.earlybird.persistence.PublicStatsRepository.Percentiles;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The numbers behind the website and the public API, cached for 60 s (spec 3.12): a page view costs no queries
 * most of the time, which matters on a 5-connection pool and a tenth of a CPU. Pages and JSON share these views.
 *
 * <p>Issue #143: at most {@value #DB_SLOTS} of these queries run at once. Web requests run on virtual threads with no
 * limit, and each /live filter is its own cache key, so a burst of different searches could take every connection
 * while board checks, the bot and the tagger waited and failed. A miss waits up to {@link #DB_WAIT} for a turn, else
 * the visitor gets 503 ("very busy"). Cache hits never wait.
 */
public class PublicData {

    static final Duration CACHE = Duration.ofSeconds(60);
    static final int DB_SLOTS = 2;
    static final Duration DB_WAIT = Duration.ofSeconds(2);

    /** The website's database share is busy: answered 503, so the visitor tries again shortly. */
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    static final class SiteBusyException extends RuntimeException {
        SiteBusyException() {
            super("EarlyBird is very busy right now. Please try again in a moment.");
        }
    }
    /** Rows of the JSON API's postings (docs/api.md). */
    static final int LIVE_LIMIT = 50;
    /** Issue #169: /live shows this many jobs a page, through at most {@link #LIVE_PAGES} pages. */
    static final int LIVE_PAGE_SIZE = 100;
    static final int LIVE_PAGES = 10;
    static final int HOME_LATEST = 5;

    /**
     * One page of /live.
     *
     * @param page  1 for the newest jobs
     * @param older whether an older page has jobs
     */
    public record LivePage(List<LiveRow> rows, int page, boolean older) {}
    static final int DAYS = 14;

    /** @param openTechJobs open postings in a tech role (issue #98), the home page's "right now" number */
    public record Home(int boards, int postings24h, int alerts7d, String p95Delivery, int openTechJobs) {}

    /**
     * A job on /live and the home page.
     *
     * @param roleLabel the role category's label, such as "Backend", or null when untagged or not a tech role
     * @param logo      the company's small logo tile ({@code /logos/mini/<domain>.png}), or null if it has none
     * @param practice  a mock interview for this job on Fledgling (issue #98), or null when prep links are off
     */
    public record LiveRow(String company, String title, String location, String tags, String role, String found,
            String url, Instant firstSeenAt, String roleLabel, String logo, String practice) {}

    /** One SVG bar, positioned in a 0..600 × 0..160 drawing. */
    public record Bar(String day, int value, int x, int y, int width, int height) {}

    public record Chart(List<Bar> bars, int max, int total) {}

    public record Stats(Chart postings, Chart alerts, String deliveryP50, String deliveryP95, int deliveryCount,
            String publishedP50, String publishedP95, int publishedCount, int relevant, int notRelevant,
            String relevancePercent, List<Count> topCompanies, List<Count> topSkills) {}

    public record Status(boolean database, String redis, String kafka, String lastTick, String gemini) {}

    private final PublicStatsRepository stats;
    private final ObjectProvider<KafkaMonitor> kafka;
    private final ObjectProvider<RedisGuard> redis;
    private final ObjectProvider<GeminiBudget> gemini;
    private final Clock clock;
    private final Cache<String, Object> cache;
    private final Semaphore dbSlots = new Semaphore(DB_SLOTS);
    private final Set<String> logoDomains;
    private final PrepLink prepLink;

    /**
     * @param logoDomains the company domains with a logo tile under {@code static/logos/mini/}
     * @param prepLink    the Practice link on every job, the same one as the alert's Mock interview button
     */
    public PublicData(PublicStatsRepository stats, ObjectProvider<KafkaMonitor> kafka, ObjectProvider<RedisGuard> redis,
            ObjectProvider<GeminiBudget> gemini, Clock clock, Set<String> logoDomains, PrepLink prepLink) {
        this.logoDomains = Set.copyOf(logoDomains);
        this.prepLink = prepLink;
        this.stats = stats;
        this.kafka = kafka;
        this.redis = redis;
        this.gemini = gemini;
        this.clock = clock;
        this.cache = Caffeine.newBuilder().expireAfterWrite(CACHE).maximumSize(50).build();
    }

    @SuppressWarnings("unchecked")
    private <T> T cached(String key, Supplier<T> load) {
        Object hit = cache.getIfPresent(key);
        if (hit != null) {
            return (T) hit;
        }
        boolean turn;
        try {
            turn = dbSlots.tryAcquire(DB_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SiteBusyException();
        }
        if (!turn) {
            throw new SiteBusyException();
        }
        try {
            return (T) cache.get(key, k -> load.get());
        } finally {
            dbSlots.release();
        }
    }

    /** Database turns free right now: for tests. */
    int freeDbSlots() {
        return dbSlots.availablePermits();
    }

    public Home home() {
        return cached("home", () -> {
            Instant now = clock.instant();
            return new Home(stats.enabledBoards(), stats.newPostingsSince(now.minus(Duration.ofHours(24))),
                    stats.alertsSentSince(now.minus(Duration.ofDays(7))),
                    Format.seconds(stats.deliveryLag(now.minus(Duration.ofDays(7)), now).p95()),
                    stats.openPostingsIn(Format.ROLES.keySet()));
        });
    }

    /** @param role a database role value, or null for all */
    public List<LiveRow> live(String role) {
        return live(LiveQuery.role(role));
    }

    /**
     * A page of the postings matching /live's filters (issues #94, #169), newest first. A page outside 1 to
     * {@value #LIVE_PAGES} is the nearest one. One row more than a page is read, to tell whether an older page exists.
     */
    public LivePage livePage(LiveQuery query, int page) {
        int p = Math.clamp(page, 1, LIVE_PAGES);
        return cached("live:" + p + ":" + query, () -> {
            Instant now = clock.instant();
            List<PublicStatsRepository.LivePosting> found =
                    stats.latest(query, LIVE_PAGE_SIZE + 1, (p - 1) * LIVE_PAGE_SIZE);
            return new LivePage(found.stream().limit(LIVE_PAGE_SIZE).map(r -> row(r, now)).toList(), p,
                    found.size() > LIVE_PAGE_SIZE && p < LIVE_PAGES);
        });
    }

    /** The newest postings matching a query, for the JSON API: at most {@value #LIVE_LIMIT}. */
    public List<LiveRow> live(LiveQuery query) {
        return cached("live:" + query, () -> {
            Instant now = clock.instant();
            return stats.latest(query, LIVE_LIMIT).stream().map(p -> row(p, now)).toList();
        });
    }

    /**
     * The home page's list: the newest open postings that the tagger placed in a tech role, wherever they are.
     * /live shows every posting, but most of the newest are sales or other roles, which would misrepresent a
     * product for tech jobs.
     */
    public List<LiveRow> newestTechJobs() {
        return cached("home:latest", () -> {
            Instant now = clock.instant();
            LiveQuery tech = new LiveQuery(Format.ROLES.keySet(), null, false, false, false, null, null);
            return stats.latest(tech, HOME_LATEST).stream().map(p -> row(p, now)).toList();
        });
    }

    private LiveRow row(PublicStatsRepository.LivePosting p, Instant now) {
        String logo = p.domain() != null && logoDomains.contains(p.domain())
                ? "/logos/mini/" + p.domain() + ".png" : null;
        return new LiveRow(p.company(), p.title(), p.location() == null ? "" : p.location(),
                p.role() == null ? "tagging…" : Format.tags(p.seniority(), p.workMode(), p.minYears(), p.maxYears()),
                p.role(), Format.ago(p.firstSeenAt(), now), p.url(), p.firstSeenAt(),
                p.role() == null ? null : Format.ROLES.get(p.role()), logo,
                prepLink.forJob(p.title(), p.company(), p.skills()));
    }

    public Stats stats() {
        return cached("stats", () -> {
            Instant now = clock.instant();
            Instant week = now.minus(Duration.ofDays(7));
            LocalDate today = LocalDate.ofInstant(now, Format.IST);
            LocalDate first = today.minusDays(DAYS - 1);
            Instant since = first.atStartOfDay(Format.IST).toInstant();
            Percentiles delivery = stats.deliveryLag(week, now);
            Percentiles published = stats.publishedToAlert(week, now);
            var relevance = stats.relevance(now.minus(Duration.ofDays(30)), now);
            int rated = relevance.relevant() + relevance.notRelevant();
            return new Stats(chart(stats.postingsPerDay(since), first), chart(stats.alertsPerDay(since), first),
                    Format.seconds(delivery.p50()), Format.seconds(delivery.p95()), delivery.count(),
                    Format.seconds(published.p50()), Format.seconds(published.p95()), published.count(),
                    relevance.relevant(), relevance.notRelevant(),
                    rated == 0 ? "–" : Math.round(100.0 * relevance.relevant() / rated) + "%",
                    stats.topCompanies(week, now, 10), stats.topFresherSkills(week, now, 10));
        });
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    /** 14 bars, one per India day (days with nothing get an empty bar), scaled to the busiest day. */
    static Chart chart(Map<LocalDate, Integer> perDay, LocalDate first) {
        int max = 0;
        int total = 0;
        for (int i = 0; i < DAYS; i++) {
            int v = perDay.getOrDefault(first.plusDays(i), 0);
            max = Math.max(max, v);
            total += v;
        }
        List<Bar> bars = new ArrayList<>();
        int slot = 600 / DAYS;
        for (int i = 0; i < DAYS; i++) {
            LocalDate day = first.plusDays(i);
            int v = perDay.getOrDefault(day, 0);
            int h = max == 0 ? 0 : Math.max(v > 0 ? 2 : 0, Math.round(140f * v / max));
            bars.add(new Bar(DAY.format(day), v, i * slot + 4, 140 - h, slot - 8, h));
        }
        return new Chart(bars, max, total);
    }

    public Status status() {
        return cached("status", () -> {
            boolean db;
            try {
                db = stats.databaseUp();
            } catch (RuntimeException e) {
                db = false;
            }
            KafkaMonitor monitor = kafka.getIfAvailable();
            RedisGuard guard = redis.getIfAvailable();
            GeminiBudget budget = gemini.getIfAvailable();
            String lastTick;
            try {
                lastTick = stats.lastSuccessfulTick().map(Format::when).orElse("none yet");
            } catch (RuntimeException e) {
                lastTick = "unknown";
            }
            return new Status(db,
                    guard == null ? "not used (in-memory fallbacks)" : guard.coolingDown() ? "unreachable (using fallbacks)" : "OK",
                    monitor == null ? "not used (in-process event bus)" : monitor.summary(),
                    lastTick,
                    budget == null ? "not in this process" : budget.remainingToday() + " of " + budget.maxPerDay() + " calls left today");
        });
    }

    /** For tests and the admin: forget everything cached. */
    void clear() {
        cache.invalidateAll();
    }
}
