package io.github.yuvrajtiwary.earlybird.poller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.yuvrajtiwary.earlybird.common.Cities;
import io.github.yuvrajtiwary.earlybird.persistence.Board;
import io.github.yuvrajtiwary.earlybird.persistence.BoardRepository;
import io.github.yuvrajtiwary.earlybird.persistence.PostingRepository;
import io.github.yuvrajtiwary.earlybird.persistence.PostingRepository.CatchUpCandidate;
import io.github.yuvrajtiwary.earlybird.persistence.Source;
import io.github.yuvrajtiwary.earlybird.sources.JobSource;
import io.github.yuvrajtiwary.earlybird.sources.JobSources;
import io.github.yuvrajtiwary.earlybird.sources.SourceException;
import io.github.yuvrajtiwary.earlybird.sources.SourceException.Kind;
import io.github.yuvrajtiwary.earlybird.sources.SourceJob;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CatchUpTest {

    private static final Instant NOW = Instant.parse("2026-11-29T22:00:00Z");

    private final PostingRepository postings = mock(PostingRepository.class);
    private final BoardRepository boards = mock(BoardRepository.class);

    private static Board board(long id, String token, boolean enabled) {
        return new Board(id, Source.LEVER, token, "Co " + token, enabled, 180, NOW, NOW, NOW, 0, null, 3, NOW, 0, null);
    }

    private static SourceJob job(String id, String description) {
        return new SourceJob(id, "Engineer " + id, "https://jobs.example.com/" + id, "Pune, India", List.of(), null, description);
    }

    /** Every platform answers with these jobs (the boards here are all Lever), or fails if the token is "down". */
    private CatchUp catchUp(List<SourceJob> jobs) {
        List<JobSource> all = java.util.Arrays.stream(Source.values()).<JobSource>map(source -> new JobSource() {
            @Override
            public Source source() {
                return source;
            }

            @Override
            public FetchResult fetch(String token, String etag, boolean withDescriptions) {
                if (token.equals("down")) {
                    throw new SourceException(Kind.SERVER_ERROR, 503, "503 from " + token);
                }
                assertThat(withDescriptions).isTrue();
                assertThat(etag).isNull(); // a full list, never a 304
                return new FetchResult.Jobs(jobs, null);
            }
        }).toList();
        return new CatchUp(postings, boards, new JobSources(all), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void recognisesIndianLocations() {
        for (String yes : List.of("Bengaluru, Karnataka", "Bangalore", "Remote - India", "Gurugram, HR", "New Delhi",
                "Hyderabad / Pune", "MUMBAI", "Kochi, Kerala", "Thiruvananthapuram", "India", "Delhi-NCR",
                "Remote (India)")) {
            assertThat(CatchUp.isIndian(yes)).as(yes).isTrue();
        }
        for (String no : List.of("London", "Remote - US", "San Francisco, CA", "Singapore", "Indianapolis, IN",
                "Indiana, United States", "INDIANA")) {
            assertThat(CatchUp.isIndian(no)).as(no).isFalse();
        }
        assertThat(CatchUp.isIndian(null)).isFalse();
    }

    /** Issue #33: every city the tagger and matcher know counts as India here too, by any spelling it has. */
    @Test
    void everyCityTheTaggerKnowsCountsAsIndia() {
        assertThat(Cities.names()).isNotEmpty().allSatisfy(name -> {
            assertThat(CatchUp.isIndian(name)).as(name).isTrue();
            assertThat(CatchUp.isIndian(name.toUpperCase(java.util.Locale.ROOT) + ", India")).as(name).isTrue();
        });
        for (String yes : List.of("Lucknow, Uttar Pradesh", "Thane, Maharashtra", "Secunderabad", "Navi Mumbai",
                "Greater Noida", "Visakhapatnam", "Surat", "Ghaziabad", "Faridabad", "Mohali, Punjab", "Bombay",
                "Madras", "Calcutta")) {
            assertThat(CatchUp.isIndian(yes)).as(yes).isTrue();
        }
        // Still whole words: Thanet is in England, not Thane.
        assertThat(CatchUp.isIndian("Thanet, Kent")).isFalse();
    }

    /**
     * Issue #33: the names go into {@link CatchUp#INDIA_LOCATION} unquoted, because Postgres runs that pattern too
     * and has no {@code \Q...\E}. So each must be plain lower-case words: a name with a regex character in it would
     * change what the pattern matches.
     */
    @Test
    void cityNamesAreSafeToJoinIntoThePattern() {
        assertThat(Cities.names()).allSatisfy(name -> assertThat(name).matches("[a-z]+( [a-z]+)*"));
        assertThat(CatchUp.INDIA_LOCATION).contains("|lucknow|", "|new delhi|");
    }

    @Test
    void fillsDescriptionsForTheWantedJobsOnly() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), gone = UUID.randomUUID();
        when(postings.catchUpCandidates(eq(CatchUp.INDIA_LOCATION), eq(NOW.minus(CatchUp.MAX_AGE)), eq(CatchUp.MAX_PER_RUN)))
                .thenReturn(List.of(new CatchUpCandidate(a, 1, "a"), new CatchUpCandidate(b, 1, "b"),
                        new CatchUpCandidate(gone, 1, "gone")));
        when(boards.findById(1)).thenReturn(Optional.of(board(1, "acme", true)));
        when(postings.fillCatchUpDescription(any(), anyString(), eq(NOW))).thenReturn(true);

        // "b" is listed without a description; "gone" isn't listed any more; "other" wasn't asked for.
        CatchUp.Result result = catchUp(List.of(job("a", "Java and SQL."), job("b", " "), job("other", "x"))).run();

        assertThat(result).isEqualTo(new CatchUp.Result(3, 1, 1, 0));
        verify(postings).fillCatchUpDescription(a, "Java and SQL.", NOW);
        verify(postings, never()).fillCatchUpDescription(eq(b), anyString(), any());
        verify(postings, never()).fillCatchUpDescription(eq(gone), anyString(), any());
    }

    @Test
    void aFailingOrDisabledBoardIsSkippedAndTheRestStillRun() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        when(postings.catchUpCandidates(anyString(), any(), anyInt())).thenReturn(List.of(
                new CatchUpCandidate(a, 1, "a"), new CatchUpCandidate(b, 2, "b"), new CatchUpCandidate(c, 3, "c")));
        when(boards.findById(1)).thenReturn(Optional.of(board(1, "down", true)));
        when(boards.findById(2)).thenReturn(Optional.of(board(2, "off", false)));
        when(boards.findById(3)).thenReturn(Optional.of(board(3, "fine", true)));
        when(postings.fillCatchUpDescription(any(), anyString(), any())).thenReturn(true);

        CatchUp.Result result = catchUp(List.of(job("c", "Python."))).run();

        assertThat(result.described()).isEqualTo(1);
        assertThat(result.boardsFailed()).isEqualTo(1);
        verify(postings).fillCatchUpDescription(c, "Python.", NOW);
    }
}
