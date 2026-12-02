package io.github.yuvrajtiwary.earlybird.sources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.yuvrajtiwary.earlybird.persistence.Source;
import io.github.yuvrajtiwary.earlybird.sources.SeedBoards.SeedBoard;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class SeedBoardsTest {

    private static final String HEADER = "source,token,domain,company\n";

    private static List<SeedBoard> parse(String csv) throws Exception {
        return SeedBoards.parse(new StringReader(csv));
    }

    @Test
    void parsesBoardsSkippingCommentsAndBlankLines() throws Exception {
        List<SeedBoard> boards = parse("""
                # comment
                source,token,domain,company

                greenhouse,stripe,stripe.com,Stripe
                lever,cred,,CRED
                ashby,notion,notion.com,Notion, Inc.
                """);

        assertThat(boards).containsExactly(
                new SeedBoard(Source.GREENHOUSE, "stripe", "stripe.com", "Stripe"),
                new SeedBoard(Source.LEVER, "cred", null, "CRED"), // the domain may be left empty
                new SeedBoard(Source.ASHBY, "notion", "notion.com", "Notion, Inc.")); // commas allowed in the last column
    }

    @Test
    void rejectsBadLinesWithTheirLineNumber() {
        assertThatThrownBy(() -> parse("greenhouse,stripe,stripe.com,Stripe\n")).hasMessageContaining("header");
        assertThatThrownBy(() -> parse("source,token,company\ngreenhouse,stripe,Stripe\n")).hasMessageContaining("header");
        assertThatThrownBy(() -> parse(HEADER + "smartrecruiters,x,x.com,X\n"))
                .hasMessageContaining("line 2").hasMessageContaining("unknown source");
        assertThatThrownBy(() -> parse(HEADER + "greenhouse,../etc,x.com,X\n")).hasMessageContaining("invalid token");
        assertThatThrownBy(() -> parse(HEADER + "greenhouse,x,x.com,\n")).hasMessageContaining("company is empty");
        assertThatThrownBy(() -> parse(HEADER + "greenhouse,x,X\n")).hasMessageContaining("line 2");
        assertThatThrownBy(() -> parse(HEADER + "lever,cred,a.com,A\nlever,CRED,b.com,B\n"))
                .hasMessageContaining("duplicate");
        assertThatThrownBy(() -> parse(HEADER + "greenhouse,x,x.com,\"\"\n")).hasMessageContaining("company is empty");
    }

    /** The domain becomes part of a logo URL, so only a bare lower-case host name is accepted. */
    @Test
    void rejectsAnythingButABareDomain() {
        for (String bad : List.of("https://x.com", "X.com", "x", "x.com/careers", "-x.com", "x..com", "x.com?a=b")) {
            assertThatThrownBy(() -> parse(HEADER + "greenhouse,x," + bad + ",X\n"))
                    .as(bad).hasMessageContaining("invalid domain");
        }
    }

    /** The real seed list ships in the jar; this keeps it loadable and big enough. */
    @Test
    void theRealSeedListIsValid() throws Exception {
        List<SeedBoard> boards;
        try (var reader = new InputStreamReader(
                SeedBoardsTest.class.getResourceAsStream("/boards/seed-boards.csv"), StandardCharsets.UTF_8)) {
            boards = SeedBoards.parse(reader);
        }
        Map<Source, Long> bySource = boards.stream().collect(Collectors.groupingBy(SeedBoard::source, Collectors.counting()));

        assertThat(boards).hasSizeGreaterThanOrEqualTo(120);
        assertThat(bySource).containsOnlyKeys(Source.values());
        // Every seed company has a website, so every alert can carry its logo (issue #10).
        assertThat(boards).allSatisfy(b -> assertThat(b.domain()).as(b.company()).isNotNull());
    }

    private static List<SeedBoard> load(String resource) throws Exception {
        try (var reader = new InputStreamReader(
                SeedBoardsTest.class.getResourceAsStream(resource), StandardCharsets.UTF_8)) {
            return SeedBoards.parse(reader);
        }
    }

    /** Issue #28: discovery's list loads like the seed list and never repeats a seed board. */
    @Test
    void theDiscoveredListIsValidAndSeparateFromTheSeedList() throws Exception {
        java.util.Set<String> seeds = load("/boards/seed-boards.csv").stream()
                .map(b -> b.source() + "/" + b.token().toLowerCase()).collect(Collectors.toSet());

        assertThat(load("/boards/discovered-boards.csv"))
                .noneMatch(b -> seeds.contains(b.source() + "/" + b.token().toLowerCase()));
    }

    @Test
    void parsesAFileSavedWithAByteOrderMark() throws Exception {
        List<SeedBoard> boards = parse("\uFEFF" + HEADER + "greenhouse,acme,acme.com,Acme\n");

        assertThat(boards).containsExactly(
            new SeedBoard(Source.GREENHOUSE, "acme", "acme.com", "Acme"));
    }

    @Test
    void unquotesCompanyNamesSavedByASpreadsheet() throws Exception {
        List<SeedBoard> boards = parse(HEADER + """
                greenhouse,siftstack,siftstack.com,"Sift Stack, Inc."
                lever,quoteco,,"The ""Quote"" Co"
                """);

        assertThat(boards).containsExactly(
            new SeedBoard(Source.GREENHOUSE, "siftstack", "siftstack.com", "Sift Stack, Inc."),
            new SeedBoard(Source.LEVER, "quoteco", null, "The \"Quote\" Co"));
    }
}
