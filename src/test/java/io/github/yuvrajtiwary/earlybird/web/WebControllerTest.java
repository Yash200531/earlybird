package io.github.yuvrajtiwary.earlybird.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.ui.ExtendedModelMap;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** Issue #26: optional build metadata is rendered without a separate Spring application context. */
class WebControllerTest {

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
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode("HTML");
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);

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
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode("HTML");
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        var context = new Context();
        context.setVariable("rows", java.util.List.of());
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
}
