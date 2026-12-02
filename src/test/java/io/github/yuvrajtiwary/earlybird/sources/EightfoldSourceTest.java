package io.github.yuvrajtiwary.earlybird.sources;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.yuvrajtiwary.earlybird.persistence.Source;
import io.github.yuvrajtiwary.earlybird.sources.JobSource.FetchResult;
import io.github.yuvrajtiwary.earlybird.sources.SourceException.Kind;
import io.github.yuvrajtiwary.earlybird.support.Fixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tools.jackson.databind.JsonNode;

/** Against real Microsoft responses, trimmed and with a short description, saved as fixtures (issue #118). */
class EightfoldSourceTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final String TOKEN = "apply.careers.microsoft.com";
    private static final String SITE = "/eightfold/apply.careers.microsoft.com";
    /** 15:30 IST on 2 December: the first page's oldest job (07:38 UTC on 1 December) is over a day old. */
    private static final Instant NOW = Instant.parse("2026-12-02T10:00:00Z");
    private static final String TODAY = "full:2026-12-02";

    private EightfoldSource source(Instant now) {
        // Production timeouts: these tests are about parsing, and a busy laptop can miss the 0.8 s of TestHttp.fast().
        return new EightfoldSource(new SourceHttp(TestHttp.USER_AGENT).withCookies(), TestHttp.MAPPER,
                wm.baseUrl() + "/eightfold/{host}", Clock.fixed(now, ZoneOffset.UTC));
    }

    @BeforeEach
    void setUp() {
        // As on Microsoft's site: robots.txt sets the session cookie, and the API turns away requests without it.
        wm.stubFor(get(urlPathEqualTo(SITE + "/robots.txt"))
                .willReturn(aResponse().withBody("User-agent: *\nAllow: /api/pcsx\n")
                        .withHeader("Set-Cookie", "_vs=abc; Path=/")));
        wm.stubFor(get(urlPathEqualTo(SITE + "/api/pcsx/search")).atPriority(10)
                .willReturn(aResponse().withStatus(429)));
        for (int page = 0; page <= 1; page++) {
            wm.stubFor(get(urlPathEqualTo(SITE + "/api/pcsx/search")).atPriority(1)
                    .withCookie("_vs", equalTo("abc"))
                    .withQueryParam("domain", equalTo("microsoft.com"))
                    .withQueryParam("location", equalTo("India"))
                    .withQueryParam("sort_by", equalTo("timestamp"))
                    .withQueryParam("start", equalTo(String.valueOf(page * 10)))
                    .willReturn(okJson(Fixtures.read("eightfold/microsoft-page" + page + ".json"))));
        }
    }

    @Test
    void theFirstCheckOfTheDayReadsTheWholeIndiaList() {
        var result = (FetchResult.Jobs) source(NOW).fetch(TOKEN, null, true);

        assertThat(result.jobs()).hasSize(12);
        assertThat(result.complete()).isTrue();
        assertThat(result.etag()).isEqualTo(TODAY);
        SourceJob first = result.jobs().getFirst();
        assertThat(first.externalId()).isEqualTo("1970393557045291");
        assertThat(first.title()).isEqualTo("Senior Software Engineer");
        assertThat(first.url()).isEqualTo(wm.baseUrl() + SITE + "/careers/job/1970393557045291");
        assertThat(first.locationRaw()).isEqualTo("India, Karnataka, Bangalore");
        assertThat(first.departments()).containsExactly("Software Engineering");
        assertThat(first.publishedAt()).isEqualTo("2026-12-01T15:59:23Z");
        assertThat(first.description()).isNull(); // one call per new job, later
        // A job open in several countries keeps them all; India is among them.
        assertThat(result.jobs().getLast().locationRaw()).startsWith("Singapore, Singapore, Singapore / Japan")
                .contains("India, Telangana, Hyderabad");
    }

    @Test
    void aLaterCheckReadsOnlyTheNewestPageAndClosesNothing() {
        var result = (FetchResult.Jobs) source(NOW).fetch(TOKEN, TODAY, false);

        assertThat(result.jobs()).hasSize(10);
        assertThat(result.complete()).isFalse();
        assertThat(result.etag()).isEqualTo(TODAY);
        wm.verify(0, getRequestedFor(urlPathEqualTo(SITE + "/api/pcsx/search")).withQueryParam("start", equalTo("10")));
    }

    @Test
    void aLaterCheckReadsOnWhileTheJobsAreLessThanADayOld() {
        // At 06:00 UTC every job on the first page was posted within the day, so the second page is read too.
        var result = (FetchResult.Jobs) source(Instant.parse("2026-12-02T06:00:00Z")).fetch(TOKEN, TODAY, false);

        assertThat(result.jobs()).hasSize(12);
        assertThat(result.complete()).isTrue(); // the count was reached: the whole list
    }

    @Test
    void aSiteSessionStartsOnceBeforeTheFirstCallAndAgainAfterA429() {
        EightfoldSource source = source(NOW);
        source.fetch(TOKEN, null, true);
        source.fetch(TOKEN, TODAY, false);
        wm.verify(1, getRequestedFor(urlPathEqualTo(SITE + "/robots.txt")));

        wm.stubFor(get(urlPathEqualTo(SITE + "/api/pcsx/search")).atPriority(0)
                .willReturn(aResponse().withStatus(429)));
        assertThatThrownBy(() -> source.fetch(TOKEN, TODAY, false))
                .isInstanceOfSatisfying(SourceException.class, e -> assertThat(e.kind()).isEqualTo(Kind.RATE_LIMITED));
        wm.removeStub(wm.getStubMappings().stream().filter(m -> m.getPriority() != null && m.getPriority() == 0)
                .findFirst().orElseThrow());
        source.fetch(TOKEN, TODAY, false);
        wm.verify(2, getRequestedFor(urlPathEqualTo(SITE + "/robots.txt")));
    }

    @Test
    void describesAJobFromItsDetails() {
        wm.stubFor(get(urlPathEqualTo(SITE + "/api/pcsx/position_details"))
                .withQueryParam("position_id", equalTo("1970393557108813"))
                .withQueryParam("domain", equalTo("microsoft.com"))
                .willReturn(okJson(Fixtures.read("eightfold/microsoft-job.json"))));
        var listed = (FetchResult.Jobs) source(NOW).fetch(TOKEN, null, true);
        SourceJob job = listed.jobs().get(1);

        SourceJob described = source(NOW).describe(TOKEN, List.of(job)).getFirst();

        assertThat(described.description())
                .startsWith("Employment type: Full-Time. Work site: 3 days / week in-office. Work option: onsite.\n\n")
                .contains("Join the team", "0-2 years of experience")
                .doesNotContain("<");
        assertThat(described.locationRaw()).isEqualTo(
                "India, Multiple Locations, Multiple Locations / India, Telangana, Hyderabad / India, Karnataka, Bangalore");
        assertThat(described.publishedAt()).isEqualTo(job.publishedAt());
    }

    @Test
    void aJobThatClosedIsLeftOutAndADescribedOneIsKept() {
        wm.stubFor(get(urlPathEqualTo(SITE + "/api/pcsx/position_details")).willReturn(notFound()));
        SourceJob gone = new SourceJob("1", "Software Engineer", wm.baseUrl() + SITE + "/careers/job/1", "India",
                List.of(), null, null);
        SourceJob already = new SourceJob("2", "Software Engineer", wm.baseUrl() + SITE + "/careers/job/2", "India",
                List.of(), null, "Known.");

        assertThat(source(NOW).describe(TOKEN, List.of(gone, already))).containsExactly(already);
    }

    @Test
    void theTokenIsTheSitesHostAndItsDomainTheLastTwoLabels() {
        assertThat(EightfoldSource.Site.of("apply.careers.microsoft.com").domain()).isEqualTo("microsoft.com");
        assertThat(EightfoldSource.Site.of("careers.qualcomm.com").domain()).isEqualTo("qualcomm.com");
        // Issue #135: on Eightfold's own hosting the subdomain names the company.
        assertThat(EightfoldSource.Site.of("vodafone.eightfold.ai").domain()).isEqualTo("vodafone.com");
        assertThat(source(NOW).source()).isEqualTo(Source.EIGHTFOLD);
        for (String bad : new String[] {"../etc", "microsoft", "Apply.Careers.Microsoft.com", "", null,
                "careers.vodafone.eightfold.ai"}) {
            assertThatThrownBy(() -> EightfoldSource.Site.of(bad)).as(String.valueOf(bad))
                    .isInstanceOfSatisfying(SourceException.class, e -> assertThat(e.kind()).isEqualTo(Kind.NOT_FOUND));
        }
    }

    @Test
    void placesSayIndiaWhenTheSiteDoesNot() {
        JsonNode bare = TestHttp.MAPPER.readTree("[\"Multiple Locations\", \"Multiple Locations\"]");
        assertThat(EightfoldSource.places(bare)).isEqualTo("Multiple Locations, India");
        assertThat(EightfoldSource.places(TestHttp.MAPPER.readTree("[]"))).isNull();
    }
}
