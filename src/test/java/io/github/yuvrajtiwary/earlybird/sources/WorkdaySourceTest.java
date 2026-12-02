package io.github.yuvrajtiwary.earlybird.sources;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.yuvrajtiwary.earlybird.persistence.Source;
import io.github.yuvrajtiwary.earlybird.sources.JobSource.FetchResult;
import io.github.yuvrajtiwary.earlybird.sources.SourceException.Kind;
import io.github.yuvrajtiwary.earlybird.support.Fixtures;
import io.github.yuvrajtiwary.earlybird.support.MutableClock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tools.jackson.databind.JsonNode;

/** Against real NVIDIA responses, trimmed, saved as fixtures (issue #110). */
class WorkdaySourceTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final String TOKEN = "nvidia.wd5.NVIDIAExternalCareerSite";
    private static final String API = "/workday/nvidia.wd5/wday/cxs/nvidia/NVIDIAExternalCareerSite";
    private static final String INDIA = "2fcb99c455831013ea52b82135ba3266";
    /** 15:30 IST on 2 December. */
    private static final Instant NOW = Instant.parse("2026-12-02T10:00:00Z");
    private static final String TODAY = "full:2026-12-02";

    private WorkdaySource source;

    @BeforeEach
    void setUp() {
        // Production timeouts: these tests are about parsing, and a busy laptop can miss the 0.8 s of TestHttp.fast().
        // No gap between calls to a data centre here; the pacing tests below set one.
        source = new WorkdaySource(new SourceHttp(TestHttp.USER_AGENT), TestHttp.MAPPER,
                wm.baseUrl() + "/workday/{host}", Clock.fixed(NOW, ZoneOffset.UTC), Duration.ZERO);
        wm.stubFor(post(urlPathEqualTo(API + "/jobs")).withRequestBody(matchingJsonPath("$.appliedFacets", equalToJson("{}")))
                .willReturn(okJson(Fixtures.read("workday/nvidia-all-page.json"))));
        wm.stubFor(post(urlPathEqualTo(API + "/jobs"))
                .withRequestBody(matchingJsonPath("$.appliedFacets.locationHierarchy1[0]", equalTo(INDIA)))
                .withRequestBody(matchingJsonPath("$.offset", equalTo("0")))
                .willReturn(okJson(Fixtures.read("workday/nvidia-india-page.json"))));
        // Later pages carry no total, as on Workday; this one is the last.
        wm.stubFor(post(urlPathEqualTo(API + "/jobs"))
                .withRequestBody(matchingJsonPath("$.appliedFacets.locationHierarchy1[0]", equalTo(INDIA)))
                .withRequestBody(matchingJsonPath("$.offset", equalTo("20")))
                .willReturn(okJson("""
                        {"total": 0, "jobPostings": [{"title": "Software Engineering Intern",
                          "externalPath": "/job/India-Bengaluru/Software-Engineering-Intern_JR2000001-1",
                          "locationsText": "India, Bengaluru", "postedOn": "Posted 30+ Days Ago"}]}""")));
    }

    private FetchResult.Jobs fetch(String etag) {
        return (FetchResult.Jobs) source.fetch(TOKEN, etag, false);
    }

    @Test
    void theFirstCheckListsEveryIndiaJobWithDirectLinksAndPlaces() {
        FetchResult.Jobs listed = fetch(null);

        assertThat(listed.complete()).isTrue();
        assertThat(listed.etag()).isEqualTo(TODAY);
        assertThat(listed.jobs()).hasSize(21);
        SourceJob first = listed.jobs().getFirst();
        assertThat(first.externalId()).isEqualTo("JR2030586");
        assertThat(first.title()).isEqualTo("Senior Data Platform Engineer");
        assertThat(first.url()).isEqualTo(wm.baseUrl()
                + "/workday/nvidia.wd5/NVIDIAExternalCareerSite/job/India-Pune/Senior-Data-Platform-Engineer_JR2030586");
        assertThat(first.locationRaw()).isEqualTo("India, Pune");
        assertThat(first.publishedAt()).isEqualTo(NOW);
        assertThat(first.description()).isNull();
        assertThat(listed.jobs().get(3).locationRaw()).isEqualTo("India (2 locations)");
        assertThat(listed.jobs().get(6).publishedAt()).isEqualTo(NOW.minus(Duration.ofDays(1)));
        assertThat(listed.jobs().getLast().externalId()).isEqualTo("JR2000001-1");
        assertThat(listed.jobs().getLast().publishedAt()).isEqualTo(NOW.minus(Duration.ofDays(30)));
        // The facets once, then two pages of India.
        wm.verify(1, postRequestedFor(urlPathEqualTo(API + "/jobs"))
                .withRequestBody(matchingJsonPath("$.appliedFacets", equalToJson("{}"))));
        wm.verify(2, postRequestedFor(urlPathEqualTo(API + "/jobs"))
                .withRequestBody(matchingJsonPath("$.appliedFacets.locationHierarchy1[0]", equalTo(INDIA)))
                .withRequestBody(matchingJsonPath("$.limit", equalTo("20"))));
    }

    @Test
    void laterChecksTheSameDayReadOnlyTheNewestPageAndSayTheListIsPartial() {
        fetch(null);
        wm.resetRequests();

        FetchResult.Jobs listed = fetch(TODAY);

        // The first page ends with jobs 4-6 days old, so the second isn't needed; the facets are remembered.
        assertThat(listed.complete()).isFalse();
        assertThat(listed.etag()).isEqualTo(TODAY);
        assertThat(listed.jobs()).hasSize(20);
        wm.verify(1, postRequestedFor(urlPathEqualTo(API + "/jobs")));
    }

    @Test
    void aNewDayBringsAFullListAgain() {
        FetchResult.Jobs listed = fetch("full:2026-12-01");

        assertThat(listed.complete()).isTrue();
        assertThat(listed.etag()).isEqualTo(TODAY);
        assertThat(listed.jobs()).hasSize(21);
    }

    @Test
    void aSiteWithNoJobsInIndiaListsNothing() {
        wm.stubFor(post(urlPathEqualTo("/workday/acme.wd1/wday/cxs/acme/Careers/jobs")).willReturn(okJson("""
                {"total": 3, "jobPostings": [], "facets": [{"facetParameter": "locationCountry", "values": [
                  {"descriptor": "United States of America", "id": "bc33", "count": 3}]}]}""")));

        FetchResult.Jobs listed = (FetchResult.Jobs) source.fetch("acme.wd1.Careers", null, false);

        assertThat(listed.jobs()).isEmpty();
        assertThat(listed.complete()).isTrue();
        wm.verify(1, postRequestedFor(urlPathEqualTo("/workday/acme.wd1/wday/cxs/acme/Careers/jobs")));
    }

    /** A first page without a total must not end the list early: a cut list called whole would close jobs. */
    @Test
    void withoutATotalItKeepsPagingToAShortPage() {
        String api = "/workday/acme.wd1/wday/cxs/acme/Careers/jobs";
        wm.stubFor(post(urlPathEqualTo(api)).withRequestBody(matchingJsonPath("$.appliedFacets", equalToJson("{}")))
                .willReturn(okJson("""
                        {"jobPostings": [], "facets": [{"facetParameter": "locationCountry",
                          "values": [{"descriptor": "India", "id": "in"}]}]}""")));
        StringBuilder full = new StringBuilder("{\"jobPostings\": [");
        for (int i = 0; i < 20; i++) {
            full.append(i == 0 ? "" : ",").append("{\"title\": \"Engineer\", \"externalPath\": \"/job/Pune/Engineer_R")
                    .append(i).append("\", \"postedOn\": \"Posted 9 Days Ago\"}");
        }
        wm.stubFor(post(urlPathEqualTo(api)).withRequestBody(matchingJsonPath("$.appliedFacets.locationCountry[0]", equalTo("in")))
                .withRequestBody(matchingJsonPath("$.offset", equalTo("0"))).willReturn(okJson(full + "]}")));
        wm.stubFor(post(urlPathEqualTo(api)).withRequestBody(matchingJsonPath("$.appliedFacets.locationCountry[0]", equalTo("in")))
                .withRequestBody(matchingJsonPath("$.offset", equalTo("20"))).willReturn(okJson("""
                        {"jobPostings": [{"title": "Analyst", "externalPath": "/job/Pune/Analyst_R20", "postedOn": "Posted 9 Days Ago"}]}""")));

        FetchResult.Jobs listed = (FetchResult.Jobs) source.fetch("acme.wd1.Careers", null, false);

        assertThat(listed.jobs()).hasSize(21);
        assertThat(listed.complete()).isTrue();
        assertThat(listed.jobs().getFirst().locationRaw()).isEqualTo("India"); // no place listed: the filter says India
    }

    @Test
    void newJobsAreDescribedOneCallEachAndGoneOnesAreLeftOut() {
        wm.stubFor(get(urlPathEqualTo(API + "/job/India-Pune/Senior-Data-Platform-Engineer_JR2030586"))
                .willReturn(okJson(Fixtures.read("workday/nvidia-job.json"))));
        wm.stubFor(get(urlPathEqualTo(API + "/job/India-Mumbai/Senior-Solutions-Architect--Engagement-Management---NVIS_JR2030723"))
                .willReturn(notFound()));
        List<SourceJob> listed = fetch(null).jobs().subList(0, 2);

        List<SourceJob> described = source.describe(TOKEN, listed);

        assertThat(described).hasSize(1);
        SourceJob job = described.getFirst();
        assertThat(job.externalId()).isEqualTo("JR2030586");
        assertThat(job.description()).startsWith("Time type: Full time.").contains("NVIDIA").hasSizeGreaterThan(1000)
                .doesNotContain("<p>");
        assertThat(job.locationRaw()).isEqualTo("India, Pune");
        wm.verify(1, getRequestedFor(urlPathEqualTo(API + "/job/India-Pune/Senior-Data-Platform-Engineer_JR2030586")));
    }

    @Test
    void aJobInSeveralPlacesNamesThemAll() {
        JsonNode info = TestHttp.MAPPER.readTree("""
                {"location": "India, Bengaluru", "additionalLocations": ["India, Hyderabad", "India, Bengaluru"]}""");

        assertThat(WorkdaySource.places(info, "India (2 locations)")).isEqualTo("India, Bengaluru / India, Hyderabad");
        assertThat(WorkdaySource.places(TestHttp.MAPPER.readTree("{}"), "India (2 locations)"))
                .isEqualTo("India (2 locations)");
    }

    /** NVIDIA keeps India in its own location tree; most sites have a country facet, and a few only list sites. */
    @Test
    void indiaIsFoundAsACountryAsAPlaceInATreeOrAsCities() {
        assertThat(WorkdaySource.indiaFilter(TestHttp.MAPPER.readTree(Fixtures.read("workday/nvidia-all-page.json"))
                .path("facets"))).isEqualTo(Map.of("locationHierarchy1", List.of(INDIA)));
        assertThat(WorkdaySource.indiaFilter(TestHttp.MAPPER.readTree("""
                [{"facetParameter": "locations", "values": [{"descriptor": "India", "id": "site"}]},
                 {"facetParameter": "locationCountry", "values": [{"descriptor": "India", "id": "c4f7"}]}]""")))
                .isEqualTo(Map.of("locationCountry", List.of("c4f7")));
        assertThat(WorkdaySource.indiaFilter(TestHttp.MAPPER.readTree("""
                [{"facetParameter": "locations", "values": [{"descriptor": "IND - Bengaluru", "id": "blr"},
                  {"descriptor": "Indianapolis, IN", "id": "indy"}, {"descriptor": "Hyderabad, India", "id": "hyd"}]}]""")))
                .isEqualTo(Map.of("locations", List.of("blr", "hyd")));
        assertThat(WorkdaySource.indiaFilter(TestHttp.MAPPER.readTree("[]"))).isEmpty();
    }

    @Test
    void readsIdsPlacesAndAges() {
        assertThat(WorkdaySource.id("/job/India-Pune/Senior-Data-Platform-Engineer_JR2030586")).isEqualTo("JR2030586");
        assertThat(WorkdaySource.id("/job/US-CA/Senior-Applied-AI-Engineer_JR2021231-1")).isEqualTo("JR2021231-1");
        assertThat(WorkdaySource.id("/job/Bangalore/Engineer")).isEqualTo("Engineer");
        assertThat(WorkdaySource.listedPlace("3 Locations")).isEqualTo("India (3 locations)");
        assertThat(WorkdaySource.listedPlace(null)).isEqualTo("India");
        // Cardinal Health lists its India jobs by site code.
        assertThat(WorkdaySource.listedPlace("IND07")).isEqualTo("IND07, India");
        assertThat(WorkdaySource.places(TestHttp.MAPPER.readTree("{\"location\": \"IND07\"}"), "IND07, India"))
                .isEqualTo("IND07, India");
        assertThat(WorkdaySource.daysAgo("Posted Today")).isZero();
        assertThat(WorkdaySource.daysAgo("Posted Yesterday")).isEqualTo(1);
        assertThat(WorkdaySource.daysAgo("Posted 12 Days Ago")).isEqualTo(12);
        assertThat(WorkdaySource.daysAgo("Posted 30+ Days Ago")).isEqualTo(30);
        assertThat(WorkdaySource.daysAgo("Publié aujourd'hui")).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void aTokenNeedsTenantDataCentreAndSite() {
        assertThat(source.source()).isEqualTo(Source.WORKDAY);
        assertThat(WorkdaySource.Site.of(TOKEN))
                .isEqualTo(new WorkdaySource.Site("nvidia", "nvidia.wd5", "NVIDIAExternalCareerSite"));
        for (String bad : new String[] {"nvidia", "nvidia.wd5", "nvidia.com.Careers", "../x.wd1.Careers"}) {
            assertThatThrownBy(() -> source.fetch(bad, null, false)).as(bad)
                    .isInstanceOfSatisfying(SourceException.class, e -> assertThat(e.kind()).isEqualTo(Kind.NOT_FOUND));
        }
    }

    /** Issue #120: calls to one data centre are spaced out, so checks that bunch up don't burst. */
    @Test
    void callsToOneDataCentreWaitForTheirTurn() {
        WorkdaySource paced = new WorkdaySource(new SourceHttp(TestHttp.USER_AGENT), TestHttp.MAPPER,
                wm.baseUrl() + "/workday/{host}", Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMillis(300));
        long start = System.nanoTime();

        paced.fetch(TOKEN, null, false); // the facets, then two pages of India jobs: three calls to wd5

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(600));
    }

    /** Issue #120: after a 429, the data centre gets no more calls until its cool-down ends. */
    @Test
    void a429CoolsTheDataCentreDownWithoutSendingMoreCalls() {
        MutableClock clock = new MutableClock(NOW);
        WorkdaySource cooling = new WorkdaySource(new SourceHttp(TestHttp.USER_AGENT), TestHttp.MAPPER,
                wm.baseUrl() + "/workday/{host}", clock, Duration.ZERO);
        wm.stubFor(post(urlPathEqualTo(API + "/jobs")).atPriority(1).willReturn(aResponse().withStatus(429)));

        assertThatThrownBy(() -> cooling.fetch(TOKEN, null, false)).isInstanceOfSatisfying(SourceException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.RATE_LIMITED));
        assertThatThrownBy(() -> cooling.fetch(TOKEN, null, false)).isInstanceOfSatisfying(SourceException.class,
                e -> assertThat(e).hasMessageContaining("cooling down").extracting(SourceException::kind)
                        .isEqualTo(Kind.RATE_LIMITED));
        wm.verify(1, postRequestedFor(urlPathEqualTo(API + "/jobs")));

        clock.advance(WorkdaySource.COOL_DOWN);
        wm.removeStub(wm.getStubMappings().stream().filter(m -> Integer.valueOf(1).equals(m.getPriority()))
                .findFirst().orElseThrow());
        assertThat(((FetchResult.Jobs) cooling.fetch(TOKEN, null, false)).jobs()).hasSize(21);
    }
}
