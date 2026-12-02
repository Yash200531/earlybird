package io.github.yuvrajtiwary.earlybird.sources;

import static io.github.yuvrajtiwary.earlybird.sources.JsonStream.text;

import io.github.yuvrajtiwary.earlybird.persistence.Source;
import io.github.yuvrajtiwary.earlybird.poller.CatchUp;
import io.github.yuvrajtiwary.earlybird.sources.SourceException.Kind;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Workday career sites (issue #110), where MNCs and their India tech centres post most SDE1 and fresher roles. The
 * token is {@code {tenant}.{wdN}.{site}}, e.g. {@code nvidia.wd5.NVIDIAExternalCareerSite} for
 * {@code https://nvidia.wd5.myworkdayjobs.com/NVIDIAExternalCareerSite}. The site's pages call a JSON API, which is
 * what's read here, and its robots.txt allows the site:
 *
 * <ul>
 *   <li>{@code POST /wday/cxs/{tenant}/{site}/jobs} with {@code {"appliedFacets":{},"limit":20,"offset":0,
 *       "searchText":""}}: 20 jobs, newest first. Only the first page carries the total and the facets.
 *   <li>{@code GET /wday/cxs/{tenant}/{site}{externalPath}}: one job, with its description, every location and
 *       its posting date.
 * </ul>
 *
 * <p>Kept cheap for Render's outbound allowance:
 * <ul>
 *   <li><b>India only.</b> The facets name India, as a country value or as locations, and every list call applies
 *       that filter. Its ids are cached per board and refreshed with each full list.
 *   <li><b>A regular check reads only the newest jobs</b>: pages until one holds a job posted
 *       {@value #RECENT_DAYS}+ days ago, usually one page of about 2 KB gzipped. It says the list is partial, so
 *       nothing is closed from it.
 *   <li><b>One full India list a day</b> (IST), and on a board's first check, of at most {@value #MAX_PAGES_FULL}
 *       pages, which notices closed jobs. Workday has no ETag, so the board's etag column keeps
 *       {@code full:<day>} to remember it.
 *   <li><b>Descriptions</b> come one detail call per new job, about 3 KB, never for the whole list.
 * </ul>
 *
 * <p>Polite to each data centre (issue #120). Workday answered 429 when checks bunched up on its busiest data centres
 * (wd1, wd5), so every call waits for its data centre's next slot, at most one every {@link #CLUSTER_GAP}. After a 429
 * the data centre cools down: its calls fail at once, without being sent, for {@link #COOL_DOWN} (or its Retry-After,
 * up to {@link #MAX_COOL_DOWN}), and their boards back off as for any 429.
 */
public final class WorkdaySource implements JobSource {

    /** {@code {host}} is replaced by the token's {@code {tenant}.{wdN}}. */
    public static final String DEFAULT_BASE_URL = "https://{host}.myworkdayjobs.com";

    static final int PAGE_SIZE = 20;
    /**
     * A regular check stops at the page holding a job posted this many days ago or more. Boards are checked at
     * least every 30 minutes, so anything new since the last check is "Posted Today" or, across midnight,
     * "Posted Yesterday"; 2 leaves a day's margin for the site's own time zone.
     */
    static final int RECENT_DAYS = 2;
    /** Busy sites post dozens a day; past this, the day's full list picks up the rest. */
    static final int MAX_PAGES_RECENT = 3;
    static final int MAX_PAGES_FULL = 50;
    static final String FULL_LIST_MARK = "full:";
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** The least time between two calls to one data centre (wd1, wd5, ...). */
    static final Duration CLUSTER_GAP = Duration.ofSeconds(1);
    static final Duration COOL_DOWN = Duration.ofMinutes(2);
    static final Duration MAX_COOL_DOWN = Duration.ofMinutes(10);

    private static final Pattern TOKEN = Pattern.compile("([a-z0-9][a-z0-9-]*)\\.(wd\\d{1,3})\\.([A-Za-z0-9][A-Za-z0-9_-]*)");
    private static final Pattern DAYS_AGO = Pattern.compile("(\\d+)\\+?\\s+days?\\s+ago", Pattern.CASE_INSENSITIVE);
    private static final Pattern SEVERAL_PLACES = Pattern.compile("\\d+\\s+locations?", Pattern.CASE_INSENSITIVE);

    private final SourceHttp http;
    private final ObjectMapper mapper;
    private final String baseUrlTemplate;
    private final Clock clock;
    private final Duration gap;
    /** The India filter of each board, by token: facet parameter to value ids. Empty = no jobs in India now. */
    private final Map<String, Map<String, List<String>>> indiaFilters = new ConcurrentHashMap<>();
    private final Map<String, DataCentre> dataCentres = new ConcurrentHashMap<>();

    public WorkdaySource(SourceHttp http, ObjectMapper mapper, String baseUrlTemplate, Clock clock) {
        this(http, mapper, baseUrlTemplate, clock, CLUSTER_GAP);
    }

    /** @param gap the least time between two calls to one data centre; tests use zero */
    WorkdaySource(SourceHttp http, ObjectMapper mapper, String baseUrlTemplate, Clock clock, Duration gap) {
        if (!baseUrlTemplate.contains("{host}")) {
            throw new IllegalArgumentException("Workday base URL needs a {host} placeholder: " + baseUrlTemplate);
        }
        this.http = http;
        this.mapper = mapper;
        this.baseUrlTemplate = baseUrlTemplate.replaceAll("/+$", "");
        this.clock = clock;
        this.gap = gap;
    }

    @Override
    public Source source() {
        return Source.WORKDAY;
    }

    /** A board's site, from its token. */
    record Site(String tenant, String host, String name) {

        static Site of(String token) {
            Matcher m = TOKEN.matcher(token == null ? "" : token);
            if (!m.matches()) {
                throw new SourceException(Kind.NOT_FOUND, 0,
                        "invalid Workday token '" + token + "': expected {tenant}.{wdN}.{site}");
            }
            return new Site(m.group(1), m.group(1) + "." + m.group(2), m.group(3));
        }

        /** The data centre, e.g. {@code wd5}. */
        String dataCentre() {
            return host.substring(host.indexOf('.') + 1);
        }
    }

    @Override
    public FetchResult fetch(String token, String etag, boolean withDescriptions) {
        Site site = Site.of(token);
        String base = base(site);
        URI list = URI.create(base + "/wday/cxs/" + site.tenant() + "/" + site.name() + "/jobs");
        Instant now = clock.instant();
        String today = FULL_LIST_MARK + LocalDate.ofInstant(now, IST);
        boolean full = !today.equals(etag);

        Map<String, List<String>> india = full ? null : indiaFilters.get(token);
        if (india == null) {
            india = indiaFilter(page(site, list, Map.of(), 0).path("facets"));
            indiaFilters.put(token, india);
        }
        String nextEtag = full ? today : etag;
        if (india.isEmpty()) {
            return new FetchResult.Jobs(List.of(), nextEtag, true);
        }

        List<SourceJob> jobs = new ArrayList<>();
        int total = 0;
        boolean complete = false;
        int maxPages = full ? MAX_PAGES_FULL : MAX_PAGES_RECENT;
        for (int page = 0; page < maxPages; page++) {
            JsonNode body = page(site, list, india, page * PAGE_SIZE);
            if (page == 0) {
                total = body.path("total").asInt(0); // only the first page says it
            }
            int listed = 0;
            int oldest = 0;
            for (JsonNode posting : body.path("jobPostings")) {
                listed++;
                SourceJob job = job(posting, base, site, now);
                if (job != null) {
                    jobs.add(job);
                }
                oldest = Math.max(oldest, daysAgo(text(posting, "postedOn")));
            }
            // The end: a short page, or the total reached. Without a total, keep paging rather than call a cut list whole.
            if (listed < PAGE_SIZE || (total > 0 && (page + 1) * PAGE_SIZE >= total)) {
                complete = true;
                break;
            }
            if (!full && oldest >= RECENT_DAYS) {
                break;
            }
        }
        return new FetchResult.Jobs(jobs, nextEtag, complete);
    }

    /** One detail call per job without a description; a job that's gone by now is left out. */
    @Override
    public List<SourceJob> describe(String token, List<SourceJob> jobs) {
        Site site = Site.of(token);
        String base = base(site);
        String sitePrefix = base + "/" + site.name();
        List<SourceJob> described = new ArrayList<>(jobs.size());
        for (SourceJob job : jobs) {
            if (job.description() != null || !job.url().startsWith(sitePrefix + "/")) {
                described.add(job);
                continue;
            }
            URI detail;
            try {
                detail = URI.create(base + "/wday/cxs/" + site.tenant() + "/" + site.name()
                        + job.url().substring(sitePrefix.length()));
            } catch (IllegalArgumentException notAUri) {
                continue; // a path we can't call; the job stays undescribed rather than failing the board
            }
            JsonNode info;
            try {
                URI uri = detail;
                SourceHttp.Result<JsonNode> answer = call(site, () -> http.get(uri, null, in -> mapper.readTree(in)));
                info = answer instanceof SourceHttp.Result.Ok<JsonNode>(JsonNode body, String ignored)
                        ? body.path("jobPostingInfo") : null;
            } catch (SourceException e) {
                if (e.kind() == Kind.NOT_FOUND) {
                    continue; // closed between the list and now
                }
                throw e;
            }
            if (info == null || info.isMissingNode() || text(info, "title") == null) {
                continue;
            }
            described.add(new SourceJob(job.externalId(), job.title(), job.url(), places(info, job.locationRaw()),
                    job.departments(), job.publishedAt(), description(info)));
        }
        return described;
    }

    private String base(Site site) {
        return baseUrlTemplate.replace("{host}", site.host());
    }

    private JsonNode page(Site site, URI list, Map<String, List<String>> facets, int offset) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("appliedFacets", facets);
        request.put("limit", PAGE_SIZE);
        request.put("offset", offset);
        request.put("searchText", "");
        String json = mapper.writeValueAsString(request);
        return call(site, () -> http.post(list, json, in -> mapper.readTree(in)));
    }

    /** When a data centre may next be called, and until when it is cooling down after a 429. */
    private static final class DataCentre {
        long nextSlot = Long.MIN_VALUE; // System.nanoTime() of the next free slot
        Instant coolingUntil = Instant.MIN;
    }

    /** Waits for the data centre's next slot and makes the call; a 429 starts its cool-down. */
    private <T> T call(Site site, Supplier<T> request) {
        DataCentre dc = dataCentres.computeIfAbsent(site.dataCentre(), k -> new DataCentre());
        long wait;
        synchronized (dc) {
            Instant now = clock.instant();
            if (now.isBefore(dc.coolingUntil)) {
                throw new SourceException(Kind.RATE_LIMITED, 429, Duration.between(now, dc.coolingUntil),
                        "Workday " + site.dataCentre() + " is cooling down after a 429; not sent", null);
            }
            long t = System.nanoTime();
            long slot = dc.nextSlot == Long.MIN_VALUE || dc.nextSlot - t < 0 ? t : dc.nextSlot;
            dc.nextSlot = slot + gap.toNanos();
            wait = slot - t;
        }
        if (wait > 0) {
            try {
                Thread.sleep(Duration.ofNanos(wait));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SourceException(Kind.NETWORK, 0, null, "interrupted", e);
            }
        }
        try {
            return request.get();
        } catch (SourceException e) {
            if (e.kind() == Kind.RATE_LIMITED) {
                Duration pause = e.retryAfter() == null || e.retryAfter().compareTo(COOL_DOWN) < 0 ? COOL_DOWN
                        : e.retryAfter().compareTo(MAX_COOL_DOWN) > 0 ? MAX_COOL_DOWN : e.retryAfter();
                synchronized (dc) {
                    Instant until = clock.instant().plus(pause);
                    if (until.isAfter(dc.coolingUntil)) {
                        dc.coolingUntil = until;
                    }
                }
            }
            throw e;
        }
    }

    private static SourceJob job(JsonNode posting, String base, Site site, Instant now) {
        String path = text(posting, "externalPath");
        String title = text(posting, "title");
        if (path == null || title == null || !path.startsWith("/")) {
            return null;
        }
        int days = daysAgo(text(posting, "postedOn"));
        return new SourceJob(id(path), title, base + "/" + site.name() + path, listedPlace(text(posting, "locationsText")),
                List.of(), days == Integer.MAX_VALUE ? null : now.minus(Duration.ofDays(days)), null);
    }

    /**
     * The requisition at the end of the path, e.g. {@code JR2030586} from {@code /job/India-Pune/Senior-Data-
     * Platform-Engineer_JR2030586}, so a retitled or moved job keeps its id. A second posting of one requisition
     * ends in {@code -1}, which stays. Without an underscore, the last segment is the id.
     */
    static String id(String externalPath) {
        String last = externalPath.substring(externalPath.lastIndexOf('/') + 1);
        int underscore = last.lastIndexOf('_');
        return underscore >= 0 && underscore < last.length() - 1 ? last.substring(underscore + 1) : last;
    }

    /**
     * "India, Pune" as listed; "3 Locations" becomes "India (3 locations)", since the list is filtered to India. A
     * site code such as "IND07" gets ", India", so the live feed's India filter and the catch-up still find it.
     */
    static String listedPlace(String locationsText) {
        if (locationsText == null || locationsText.isBlank()) {
            return "India";
        }
        String text = locationsText.strip();
        return SEVERAL_PLACES.matcher(text).matches() ? "India (" + text.toLowerCase(Locale.ROOT) + ")" : inIndia(text);
    }

    /** Every job on these lists is in India; says so when the site's own place names don't. */
    static String inIndia(String place) {
        return CatchUp.isIndian(place) ? place : place + ", India";
    }

    /** Every place a job's detail names, e.g. "India, Pune / India, Hyderabad". */
    static String places(JsonNode info, String fallback) {
        List<String> places = new ArrayList<>();
        String primary = text(info, "location");
        if (primary != null && !primary.isBlank()) {
            places.add(primary.strip());
        }
        for (JsonNode more : info.path("additionalLocations")) {
            String place = more.asString("").strip();
            if (!place.isEmpty() && !places.contains(place)) {
                places.add(place);
            }
        }
        return places.isEmpty() ? fallback : inIndia(String.join(" / ", places));
    }

    /**
     * Days since posting, from "Posted Today", "Posted Yesterday", "Posted 4 Days Ago" or "Posted 30+ Days Ago";
     * {@link Integer#MAX_VALUE} when unreadable, which also stops a regular check's paging.
     */
    static int daysAgo(String postedOn) {
        if (postedOn == null) {
            return Integer.MAX_VALUE;
        }
        String text = postedOn.toLowerCase(Locale.ROOT);
        if (text.contains("today")) {
            return 0;
        }
        if (text.contains("yesterday")) {
            return 1;
        }
        Matcher m = DAYS_AGO.matcher(text);
        return m.find() ? Integer.parseInt(m.group(1)) : Integer.MAX_VALUE;
    }

    /** The time type first, when given, then the description as plain text. */
    private static String description(JsonNode info) {
        String timeType = text(info, "timeType");
        String body = HtmlText.toPlainText(text(info, "jobDescription"));
        return HtmlText.normalize((timeType == null || timeType.isBlank() ? "" : "Time type: " + timeType.strip() + ".\n\n")
                + (body == null ? "" : body));
    }

    /**
     * Which facet values mean India: a country facet's "India" first, then any facet's "India" (some sites build
     * their own location tree), then every location value in India. Empty when the site has no jobs in India now.
     */
    static Map<String, List<String>> indiaFilter(JsonNode facets) {
        List<String[]> values = new ArrayList<>(); // {parameter, descriptor, id}
        collect(facets, values);
        for (boolean countryOnly : new boolean[] {true, false}) {
            for (String[] v : values) {
                if ("india".equalsIgnoreCase(v[1].strip())
                        && (!countryOnly || v[0].toLowerCase(Locale.ROOT).contains("country"))) {
                    return Map.of(v[0], List.of(v[2]));
                }
            }
        }
        Map<String, List<String>> places = new LinkedHashMap<>();
        for (String[] v : values) {
            if (v[0].toLowerCase(Locale.ROOT).contains("location") && CatchUp.isIndian(v[1])) {
                places.computeIfAbsent(v[0], k -> new ArrayList<>()).add(v[2]);
            }
        }
        return places.entrySet().stream().max(java.util.Comparator.comparingInt(e -> e.getValue().size()))
                .map(e -> Map.of(e.getKey(), List.copyOf(e.getValue()))).orElse(Map.of());
    }

    /** Leaf values of the facet tree, with the parameter they belong to; groups nest facets in their values. */
    private static void collect(Iterable<JsonNode> facets, List<String[]> into) {
        for (JsonNode facet : facets) {
            String parameter = text(facet, "facetParameter");
            for (JsonNode value : facet.path("values")) {
                if (value.has("values")) {
                    collect(List.of(value), into);
                } else if (parameter != null && text(value, "id") != null && text(value, "descriptor") != null) {
                    into.add(new String[] {parameter, text(value, "descriptor"), text(value, "id")});
                }
            }
        }
    }
}
