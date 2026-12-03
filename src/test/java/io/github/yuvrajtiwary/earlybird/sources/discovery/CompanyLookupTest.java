package io.github.yuvrajtiwary.earlybird.sources.discovery;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.yuvrajtiwary.earlybird.persistence.Source;
import io.github.yuvrajtiwary.earlybird.sources.SourceJob;
import io.github.yuvrajtiwary.earlybird.sources.discovery.CompanyLookup.Company;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** Issue #28: each platform's public page gives the company's name and website, shaped like the real responses. */
class CompanyLookupTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private CompanyLookup lookup() {
        URI base = URI.create(wm.baseUrl());
        return new CompanyLookup("EarlyBirdBot/test", JsonMapper.builder().build(), base,
                URI.create(wm.baseUrl() + "/ashby"), URI.create(wm.baseUrl() + "/lever"), wm.baseUrl() + "/keka/{tenant}");
    }

    private static SourceJob job(String url) {
        return new SourceJob("1", "Software Engineer", url, "Bengaluru, India", List.of(), null, null);
    }

    @Test
    void greenhouseNamesTheBoardAndJobLinksOnTheCompanySiteGiveItsDomain() {
        wm.stubFor(get(urlPathEqualTo("/v1/boards/airbnb")).willReturn(okJson("{\"name\": \"Airbnb\", \"content\": \"\"}")));

        assertThat(lookup().find(Source.GREENHOUSE, "airbnb", List.of(
                job("https://job-boards.greenhouse.io/airbnb/jobs/1"),
                job("https://careers.airbnb.com/positions/7234123?gh_jid=7234123"))))
                .contains(new Company("Airbnb", "airbnb.com", true));
    }

    @Test
    void greenhouseBoardsHostedOnGreenhouseHaveNoDomain() {
        wm.stubFor(get(urlPathEqualTo("/v1/boards/acme")).willReturn(okJson("{\"name\": \"  Acme\\n Labs \"}")));

        assertThat(lookup().find(Source.GREENHOUSE, "acme", List.of(job("https://job-boards.greenhouse.io/acme/jobs/1"))))
                .contains(new Company("Acme Labs", null, true));
    }

    @Test
    void ashbyReadsTheOrganizationEmbeddedInTheBoardPage() {
        wm.stubFor(get(urlPathEqualTo("/ashby/1password")).willReturn(aResponse().withBody("""
                <html><head><title>1Password Jobs</title></head><body><script>
                window.__appData = {"ddRumApplicationId":"x","organization":{"organizationId":"b88",
                "name":"1Password","publicWebsite":"https://1password.com/","customJobsPageUrl":null,
                "hostedJobsPageSlug":"1password","allowJobPostIndexing":true,"isDemoOrg":false},"posting":null};
                window.__other = {};</script></body></html>""")));

        assertThat(lookup().find(Source.ASHBY, "1password", List.of()))
                .contains(new Company("1Password", "1password.com", true));
    }

    @Test
    void ashbyDemoBoardsAndBoardsThatOptOutOfIndexingAreNotListable() {
        wm.stubFor(get(urlPathEqualTo("/ashby/demo")).willReturn(aResponse().withBody(
                "<script>window.__appData = {\"organization\":{\"name\":\"Demo Co\",\"isDemoOrg\":true}};</script>")));
        wm.stubFor(get(urlPathEqualTo("/ashby/private")).willReturn(aResponse().withBody(
                "<script>window.__appData = {\"organization\":{\"name\":\"Quiet Co\",\"allowJobPostIndexing\":false}};</script>")));

        assertThat(lookup().find(Source.ASHBY, "demo", List.of())).get().extracting(Company::listable).isEqualTo(false);
        assertThat(lookup().find(Source.ASHBY, "private", List.of())).get().extracting(Company::listable).isEqualTo(false);
    }

    @Test
    void kekaReadsTheCareerPortalInfo() {
        wm.stubFor(get(urlPathEqualTo("/keka/academian/careers/api/organization/default/careerportalinfo"))
                .willReturn(okJson("""
                        {"name":"Academian","logoPath":"orglogo/5380.png","shortName":"Academian",
                         "careersPortalDomain":"academian.keka.com","companyWebsite":"https://www.academian.com/"}""")));

        assertThat(lookup().find(Source.KEKA, "academian", List.of()))
                .contains(new Company("Academian", "academian.com", true));
    }

    @Test
    void leverTakesTheNameFromThePageTitle() {
        wm.stubFor(get(urlPathEqualTo("/lever/acme")).willReturn(aResponse().withBody(
                "<html><head><title>Smith &amp; Jones</title><meta property=\"og:title\" content=\"x\"></head></html>")));

        assertThat(lookup().find(Source.LEVER, "acme", List.of())).contains(new Company("Smith & Jones", null, true));
    }

    @Test
    void anUnreadablePageGivesNothing() {
        wm.stubFor(get(urlPathEqualTo("/v1/boards/gone")).willReturn(notFound()));
        wm.stubFor(get(urlPathEqualTo("/ashby/odd")).willReturn(aResponse().withBody("<html>no data here</html>")));

        assertThat(lookup().find(Source.GREENHOUSE, "gone", List.of())).isEmpty();
        assertThat(lookup().find(Source.ASHBY, "odd", List.of())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "'INFINITE LOCUS PRIVATE LIMITED', 'Infinite Locus'",
        "'QUINTESSENTIAL INNOVATIONS', 'Quintessential Innovations'",
        "'Softobiz Technologies Pvt. Ltd.', 'Softobiz Technologies'",
        "'Sift Stack, Inc.', 'Sift Stack'",
        "'TraceLink, Inc', 'TraceLink'",
        "'Acme Inc', 'Acme'",
        "'Acme Inc.', 'Acme'",
        "'Acme LLC', 'Acme'",
        "'Acme Ltd', 'Acme'",
        "'Acme Ltd.', 'Acme'",
        "'Acme Limited', 'Acme'",
        "'Acme Pvt Ltd', 'Acme'",
        "'Acme Private Limited', 'Acme'",
        "'Acme GmbH', 'Acme'",
        "'AST SPACEMOBILE', 'AST Spacemobile'",
        "'IBM', 'IBM'",
        "'PubMatic', 'PubMatic'",
        "'1Password', '1Password'",
        "'Five9', 'Five9'",
        "'LLC', 'LLC'",
        "'Inc.', 'Inc.'",
    })
    void normalizesDiscoveredCompanyNames(String rawName, String expected) {
        assertThat(CompanyLookup.normalizeName(rawName)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(nullValues = "null", value = {
        "https://www.example.com/about, example.com",
        "careers.example.co.in, example.co.in",
        "https://jobs.example.io/, example.io",
        "HTTPS://WWW.Example.COM, example.com",
        "https://job-boards.greenhouse.io/x/jobs/1, null",
        "https://acme.myworkdayjobs.com/en-US/careers, null",
        "https://www.linkedin.com/company/acme, null",
        "https://localhost:8080, null",
        "'', null",
        "null, null",
    })
    void websitesBecomeBareDomains(String url, String domain) {
        assertThat(CompanyLookup.domainOf(url)).isEqualTo(domain);
    }
}
