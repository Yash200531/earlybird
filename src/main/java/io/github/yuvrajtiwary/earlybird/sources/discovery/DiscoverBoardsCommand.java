package io.github.yuvrajtiwary.earlybird.sources.discovery;

import io.github.yuvrajtiwary.earlybird.persistence.Source;
import io.github.yuvrajtiwary.earlybird.sources.AshbySource;
import io.github.yuvrajtiwary.earlybird.sources.GreenhouseSource;
import io.github.yuvrajtiwary.earlybird.sources.JobSources;
import io.github.yuvrajtiwary.earlybird.sources.KekaSource;
import io.github.yuvrajtiwary.earlybird.sources.LeverSource;
import io.github.yuvrajtiwary.earlybird.sources.SeedBoards;
import io.github.yuvrajtiwary.earlybird.sources.SeedBoards.SeedBoard;
import io.github.yuvrajtiwary.earlybird.sources.SourceHttp;
import io.github.yuvrajtiwary.earlybird.sources.discovery.BoardDiscovery.Found;
import io.github.yuvrajtiwary.earlybird.sources.discovery.BoardDiscovery.Result;
import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code java -jar earlybird.jar --discover-boards [--crawls=3] [--limit=N] [--seed=…] [--discovered=…] [--ignore=…]
 * [--out=dir]}
 *
 * <p>Board discovery (issue #28), without Spring, a web server or a database: it only needs the internet. Run monthly
 * by {@code .github/workflows/discover.yml}. It adds the boards it finds to {@code --discovered} (kept sorted by
 * company), and writes two files to {@code --out} (default {@code reports/discovery}):
 * <ul>
 *   <li>{@code new-boards.csv}: the new boards that have a website, for {@code scripts/logos/};</li>
 *   <li>{@code report.md}: what was found, used as the pull request's description.</li>
 * </ul>
 * Boards in the seed list, already discovered, or listed in {@code --ignore} ({@code source,token} lines) are skipped.
 * {@code --limit} checks only the first N new boards, for a quick trial.
 */
public final class DiscoverBoardsCommand {

    public static final String FLAG = "--discover-boards";
    private static final String REPO = "src/main/resources/boards/";
    private static final String REPO_URL = "https://github.com/yuvrajtiwary-bitmesraece/earlybird";
    private static final char BOM = '\uFEFF';
    static final int REPORT_ROWS = 300;

    private DiscoverBoardsCommand() {}

    public static boolean requested(String[] args) {
        return Arrays.asList(args).contains(FLAG);
    }

    public static int run(String[] args) {
        int crawls = Integer.parseInt(option(args, "--crawls=", "3"));
        int limit = Integer.parseInt(option(args, "--limit=", String.valueOf(Integer.MAX_VALUE)));
        Path seedFile = Path.of(option(args, "--seed=", REPO + "seed-boards.csv"));
        Path discoveredFile = Path.of(option(args, "--discovered=", REPO + "discovered-boards.csv"));
        Path ignoreFile = Path.of(option(args, "--ignore=", REPO + "discovery-ignore.csv"));
        Path out = Path.of(option(args, "--out=", "reports/discovery"));
        try {
            List<SeedBoard> seeds = read(seedFile);
            List<SeedBoard> discovered = Files.exists(discoveredFile) ? read(discoveredFile) : List.of();
            Set<String> known = new HashSet<>();
            seeds.forEach(b -> known.add(BoardTokens.Candidate.key(b.source(), b.token())));
            discovered.forEach(b -> known.add(BoardTokens.Candidate.key(b.source(), b.token())));
            known.addAll(ignored(ignoreFile));

            var mapper = JsonMapper.builder().build();
            String userAgent = SourceHttp.userAgent(System.getenv("PUBLIC_BASE_URL"));
            var sources = JobSources.live(new SourceHttp(userAgent), mapper);
            var companies = new CompanyLookup(userAgent, mapper, URI.create(GreenhouseSource.DEFAULT_BASE_URL),
                    URI.create("https://jobs.ashbyhq.com"), URI.create("https://jobs.lever.co"),
                    KekaSource.DEFAULT_BASE_URL);
            var index = new CommonCrawlIndex(URI.create("https://index.commoncrawl.org"), userAgent, mapper);

            Result result = new BoardDiscovery(index, sources, companies, System.out::println).run(crawls, known, limit);

            List<SeedBoard> all = new ArrayList<>(discovered);
            result.found().forEach(f -> all.add(f.board()));
            all.sort(Comparator.comparing((SeedBoard b) -> b.company().toLowerCase(Locale.ROOT))
                    .thenComparing(SeedBoard::source).thenComparing(SeedBoard::token));
            writeDiscovered(discoveredFile, all);

            Files.createDirectories(out);
            List<String> withSite = new ArrayList<>(List.of(SeedBoards.header()));
            result.found().stream().map(Found::board).filter(b -> b.domain() != null).map(SeedBoards::line)
                    .forEach(withSite::add);
            Files.write(out.resolve("new-boards.csv"), withSite, StandardCharsets.UTF_8);
            Files.writeString(out.resolve("report.md"), report(result, all.size()), StandardCharsets.UTF_8);

            System.out.printf("Found %d new boards (%d checked, %d answered) in %d min; %s now lists %d%n",
                    result.found().size(), result.candidates(), result.answered(), result.took().toMinutes(),
                    discoveredFile, all.size());
            return 0;
        } catch (IOException | RuntimeException e) {
            System.err.println("Discovery failed: " + e);
            return 1;
        }
    }

    private static List<SeedBoard> read(Path file) throws IOException {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return SeedBoards.parse(reader);
        }
    }

    /** {@code source,token} lines; {@code #} starts a comment, also after a board (for the reason it's ignored). */
    static Set<String> ignored(Path file) throws IOException {
        Set<String> keys = new HashSet<>();
        if (!Files.exists(file)) {
            return keys;
        }
        List<String> lines = new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8));
        // A file saved as "CSV UTF-8" by Excel starts with a byte-order mark.
        if (!lines.isEmpty() && !lines.get(0).isEmpty() && lines.get(0).charAt(0) == BOM) {
            lines.set(0, lines.get(0).substring(1));
        }
        for (String line : lines) {
            int comment = line.indexOf('#');
            String l = (comment < 0 ? line : line.substring(0, comment)).strip();
            if (l.isEmpty() || l.equalsIgnoreCase("source,token")) {
                continue;
            }
            String[] parts = l.split(",");
            if (parts.length >= 2) {
                Source source = Source.valueOf(parts[0].strip().toUpperCase(Locale.ROOT));
                keys.add(BoardTokens.Candidate.key(source, parts[1].strip()));
            }
        }
        return keys;
    }

    private static void writeDiscovered(Path file, List<SeedBoard> boards) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("# Boards found by board discovery (issue #28): java -jar earlybird.jar --discover-boards, run monthly");
        lines.add("# by .github/workflows/discover.yml. Same format as seed-boards.csv. To stop watching a company,");
        lines.add("# delete its line here and add \"source,token\" to discovery-ignore.csv, or the next run adds it back.");
        lines.add(SeedBoards.header());
        boards.stream().map(SeedBoards::line).forEach(lines::add);
        Files.write(file, lines, StandardCharsets.UTF_8);
    }

    static String report(Result result, int totalDiscovered) {
        StringBuilder md = new StringBuilder();
        md.append("Board discovery (#28) found **").append(result.found().size())
                .append(" companies** with open tech jobs in India that EarlyBird doesn't watch yet.\n\n");
        md.append("- Common Crawl indexes: ").append(String.join(", ", result.crawls())).append('\n');
        md.append("- Board tokens seen: ");
        md.append(String.join(", ", result.harvested().entrySet().stream()
                .map(e -> e.getKey().name().toLowerCase(Locale.ROOT) + " " + e.getValue()).toList())).append('\n');
        md.append("- Not yet watched and checked: ").append(result.candidates()).append(", of which ")
                .append(result.answered()).append(" answered\n");
        md.append("- Discovered boards after this PR: ").append(totalDiscovered).append('\n');
        md.append("- Run on ").append(LocalDate.now(ZoneOffset.UTC)).append(", took ")
                .append(result.took().toMinutes()).append(" min\n\n");
        int india = result.found().stream().mapToInt(Found::indiaJobs).sum();
        int tech = result.found().stream().mapToInt(Found::indiaTechJobs).sum();
        md.append("Together they list **").append(india).append(" open jobs in India**, ").append(tech)
                .append(" of them tech roles.\n\n");
        md.append("**Before merging:** skim the list. To drop a company, delete its line from ")
                .append("`src/main/resources/boards/discovered-boards.csv` and add `source,token` to ")
                .append("`discovery-ignore.csv`. Logo cards were made for every company with a known website.\n\n");
        // A pull request description holds about 65,000 characters, so the table lists the biggest India hirers.
        List<Found> shown = result.found().stream()
                .sorted(Comparator.comparingInt(Found::indiaTechJobs).reversed()).limit(REPORT_ROWS).toList();
        if (shown.size() < result.found().size()) {
            md.append("The table shows the ").append(REPORT_ROWS).append(" with the most India tech jobs; the diff has ")
                    .append("all ").append(result.found().size()).append(".\n\n");
        }
        md.append("| Company | Platform | India tech jobs | Jobs | Website |\n|---|---|---|---|---|\n");
        for (Found f : shown) {
            SeedBoard b = f.board();
            md.append("| ").append(b.company().replace("|", "\\|")).append(" | ")
                    .append(b.source().name().toLowerCase(Locale.ROOT)).append(" `").append(b.token()).append("` | ")
                    .append(f.indiaTechJobs()).append(" | ").append(f.jobs()).append(" | ")
                    .append(b.domain() == null ? "–" : b.domain()).append(" |\n");
        }
        md.append("\nOpened by `.github/workflows/discover.yml`. See [the issue](").append(REPO_URL)
                .append("/issues/28) for how discovery works.\n");
        return md.toString();
    }

    private static String option(String[] args, String prefix, String fallback) {
        return Arrays.stream(args).filter(a -> a.startsWith(prefix)).map(a -> a.substring(prefix.length()))
                .findFirst().orElse(fallback);
    }

}
