package io.github.yuvrajtiwary.earlybird.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.springframework.ui.ExtendedModelMap;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** Issue #26: optional build metadata is rendered without a separate Spring application context. */
class WebControllerTest {

    /** Renders the real templates without a Spring context. */
    private static SpringTemplateEngine engine() {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode("HTML");
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return engine;
    }

    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    @Test
    void validCommitUsesShortTextAndFullLink() {
        var model = new ExtendedModelMap();
        WebController.addBuildMetadata(model, "1.2.0", SHA);

        assertThat(model).containsEntry("buildVersion", "1.2.0")
                .containsEntry("buildCommit", "0123456")
                .containsEntry("buildCommitUrl", WebController.GITHUB + "/commit/" + SHA);
    }

    @Test
    void unavailableOrInvalidCommitsAreNotLinked() {
        for (String commit : new String[] {null, "", "unknown", "dev", "abcdef", "abcdefg", SHA + "0"}) {
            var model = new ExtendedModelMap();
            WebController.addBuildMetadata(model, "1.2.0", commit);

            assertThat(model).as("commit: %s", commit).containsOnlyKeys("buildVersion");
        }
    }

    @Test
    void absentOrBlankVersionIsOmitted() {
        for (String version : new String[] {null, "", " "}) {
            var model = new ExtendedModelMap();
            WebController.addBuildMetadata(model, version, SHA);

            assertThat(model).doesNotContainKey("buildVersion").containsEntry("buildCommit", "0123456");
        }
    }

    @Test
    void commitWithoutVersionRendersWithoutVersionLabel() {
        var engine = engine();

        var model = new ExtendedModelMap();
        WebController.addBuildMetadata(model, null, SHA);
        model.addAttribute("status", new PublicData.Status(true, "OK", "OK", "never", "unknown"));
        model.addAttribute("githubUrl", WebController.GITHUB);
        var context = new Context();
        context.setVariables(model);

        assertThat(engine.process("status", context)).contains("commit <a", "0123456",
                WebController.GITHUB + "/commit/" + SHA).doesNotContain("Version");
    }

    /** Issue #94: /live renders its filters (the template reads LiveFilter through SpEL) and an empty result. */
    @Test
    void liveRendersItsFiltersAndAnEmptyResult() {
        var engine = engine();
        var context = new Context();
        context.setVariable("rows", java.util.List.of());
        context.setVariable("page", new PublicData.LivePage(java.util.List.of(), 1, false));
        context.setVariable("filter", LiveFilter.of("backend", "india", "fresher", "kotlin"));
        context.setVariable("roles", Format.ROLES);
        context.setVariable("places", LiveFilter.PLACES);
        context.setVariable("levels", LiveFilter.LEVELS);

        assertThat(engine.process("live", context))
                .contains("<option value=\"backend\" selected=\"selected\">Backend</option>",
                        "<option value=\"india\" selected=\"selected\">India</option>",
                        "<option value=\"fresher\" selected=\"selected\">Fresher-friendly</option>",
                        "value=\"kotlin\"", ">Clear</a>", "No open jobs match these filters", "src=\"/live.js",
                        "<option value=\"senior\">Senior</option>");
    }

    /**
     * Issue #106: the hero is one headline, whose pink line is plain text in the same font, and three ways in, with
     * Explore Fledgling under Browse live jobs. No announcement pill, shortcuts, "why it matched" pane or logo strip.
     */
    @Test
    void theHomePageHeroIsCleanWithExploreFledglingUnderBrowseLiveJobs() {
        var context = new Context();
        context.setVariable("home", new PublicData.Home(763, 40, 12, "1.2 min", 3283));
        context.setVariable("latest", java.util.List.of());
        context.setVariable("telegramUrl", "https://t.me/EarlyBirdJobsBot");
        context.setVariable("fledglingUrl", WebController.FLEDGLING);
        context.setVariable("githubUrl", WebController.GITHUB);

        String html = engine().process("index", context);

        assertThat(html).contains("<span class=\"accent\">before everyone else.</span></h1>",
                        "<a class=\"button ghost\" href=\"" + WebController.FLEDGLING + "\" target=\"_blank\"", "Explore Fledgling")
                .doesNotContain("<em class=\"accent\"", "Every alert now comes with", "Jump into the live feed",
                        "Why it reached you", "teams like these", "/img/cloud/");
        assertThat(html.indexOf("Explore Fledgling")).isGreaterThan(html.indexOf("Browse live jobs"))
                .isLessThan(html.indexOf("class=\"assurances\""));
    }

    /** Issue #133: Fledgling opens in a new tab, so EarlyBird keeps its place; EarlyBird's own links don't. */
    @Test
    void fledglingLinksOpenInANewTab() {
        var context = new Context();
        context.setVariable("home", new PublicData.Home(763, 40, 12, "1.2 min", 3283));
        context.setVariable("latest", java.util.List.of());
        context.setVariable("telegramUrl", "https://t.me/EarlyBirdJobsBot");
        context.setVariable("fledglingUrl", WebController.FLEDGLING);
        context.setVariable("githubUrl", WebController.GITHUB);

        var page = Jsoup.parse(engine().process("index", context));

        var fledgling = page.select("a[href^=" + WebController.FLEDGLING + "]");
        assertThat(fledgling).hasSizeGreaterThanOrEqualTo(8) // nav, hero, section, footer
                .allSatisfy(a -> {
                    assertThat(a.attr("target")).as(a.text()).isEqualTo("_blank");
                    assertThat(a.attr("rel")).as(a.text()).contains("noopener");
                });
        assertThat(page.select("a[href^=/]")).isNotEmpty().allSatisfy(a -> assertThat(a.attr("target")).isEmpty());
    }

    /** Issue #147: a job whose company has no logo shows its name in the same white tile, never a bare icon. */
    @Test
    void aJobWithoutALogoShowsItsCompanysName() {
        var engine = engine();
        var context = new Context();
        java.time.Instant now = java.time.Instant.parse("2026-12-02T12:00:00Z");
        context.setVariable("rows", java.util.List.of(
                new PublicData.LiveRow("Stripe", "Backend Engineer", "Bengaluru", "", "backend", "4 min ago", "https://x/1",
                        now, "Backend", "/logos/mini/stripe.com.png", null),
                new PublicData.LiveRow("WPP Media", "Data Engineer", "Pune", "", "data_engineering", "5 min ago",
                        "https://x/2", now, "Data engineering", null, null)));
        context.setVariable("page", new PublicData.LivePage(java.util.List.of(), 1, false));
        context.setVariable("filter", LiveFilter.of(null, null, null, null));
        context.setVariable("roles", Format.ROLES);
        context.setVariable("places", LiveFilter.PLACES);
        context.setVariable("levels", LiveFilter.LEVELS);

        var page = Jsoup.parse(engine.process("live", context));

        assertThat(page.select("li.job .logo-tile img").attr("src")).isEqualTo("/logos/mini/stripe.com.png");
        assertThat(page.select("li.job .name-tile").text()).isEqualTo("WPP Media");
        assertThat(page.select("li.job .name-tile").attr("aria-hidden")).isEqualTo("true");
        assertThat(page.select("li.job .genre-tile")).isEmpty();
    }
}
