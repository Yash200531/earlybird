package io.github.yuvrajtiwary.earlybird.sources.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.yuvrajtiwary.earlybird.persistence.Source;
import io.github.yuvrajtiwary.earlybird.sources.SeedBoards;
import io.github.yuvrajtiwary.earlybird.sources.SeedBoards.SeedBoard;
import io.github.yuvrajtiwary.earlybird.sources.discovery.BoardDiscovery.Found;
import io.github.yuvrajtiwary.earlybird.sources.discovery.BoardDiscovery.Result;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Issue #28: the files and report the monthly discovery run produces. */
class DiscoverBoardsCommandTest {

    @Test
    void theIgnoreListTakesSourceAndTokenLines(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("discovery-ignore.csv");
        Files.writeString(file, """
                # comments and the header are skipped
                source,token
                greenhouse,SpamCo
                keka, demo-tenant   # a reason can follow
                """, StandardCharsets.UTF_8);

        assertThat(DiscoverBoardsCommand.ignored(file)).containsExactlyInAnyOrder("greenhouse:spamco", "keka:demo-tenant");
        assertThat(DiscoverBoardsCommand.ignored(dir.resolve("missing.csv"))).isEmpty();
    }

    @Test
    void aBoardWrittenAsALineParsesBackTheSame() throws Exception {
        var withSite = new SeedBoard(Source.KEKA, "academian", "academian.com", "Academian, Inc.");
        var withoutSite = new SeedBoard(Source.LEVER, "acme", null, "Acme");
        String csv = SeedBoards.header() + "\n" + SeedBoards.line(withSite) + "\n" + SeedBoards.line(withoutSite) + "\n";

        assertThat(SeedBoards.parse(new StringReader(csv))).containsExactly(withSite, withoutSite);
    }

    @Test
    void theReportSummarisesAndListsTheBiggestIndiaHirersFirst() {
        List<Found> found = IntStream.range(0, DiscoverBoardsCommand.REPORT_ROWS + 5)
                .mapToObj(i -> new Found(new SeedBoard(Source.GREENHOUSE, "co" + i, i % 2 == 0 ? "co" + i + ".com" : null,
                        "Co | " + i), 10, 3, i))
                .toList();
        var result = new Result(Map.of(Source.GREENHOUSE, 900, Source.KEKA, 40), 800, 700, found,
                List.of("CC-MAIN-2026-47", "CC-MAIN-2026-43"), Duration.ofMinutes(21));

        String report = DiscoverBoardsCommand.report(result, 1234);

        assertThat(report)
                .contains("found **305 companies**", "CC-MAIN-2026-47, CC-MAIN-2026-43", "Not yet watched and checked: 800",
                        "after this PR: 1234", "took 21 min", "The table shows the 300 with the most India tech jobs")
                .contains("| Co \\| 304 | greenhouse `co304` | 304 | 10 | co304.com |")
                .contains("| Co \\| 303 | greenhouse `co303` | 303 | 10 | – |")
                .doesNotContain("`co4` |"); // among the 5 smallest, left out of the table
    }

    @Test
    void theIgnoreListReadsAFileSavedWithAByteOrderMark(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("discovery-ignore.csv");
        Files.writeString(file, """
            \uFEFFsource,token
            greenhouse,SpamCo
            """, StandardCharsets.UTF_8);

        assertThat(DiscoverBoardsCommand.ignored(file)).containsExactly("greenhouse:spamco");
    }
}
