package io.github.yuvrajtiwary.earlybird.poller;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.yuvrajtiwary.earlybird.persistence.Board;
import io.github.yuvrajtiwary.earlybird.persistence.Source;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class BoardCheckerTest {

    private static Board board(String company, String token) {
        return new Board(9, Source.ASHBY, token, company, false, 180, Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, 20,
                null, 12, Instant.EPOCH, 0, null);
    }

    /** Issues #108 and #114: the log line says which board stopped, why, and that it is retried nightly. */
    @Test
    void theDisabledMessageSaysWhichBoardStoppedAndWhy() {
        String text = BoardChecker.disabledMessage(board("R&D Labs", "rnd"),
                "404 Not Found: api.ashbyhq.com/posting-api/job-board/rnd");

        assertThat(text).startsWith("Stopped checking R&D Labs's job board (board 9, ashby rnd) after 20 failed checks")
                .contains(": 404 Not Found: api.ashbyhq.com/posting-api/job-board/rnd.", "moved or closed the board",
                        "retries it every night");
    }

    @Test
    void onlyA404BlamesAMovedBoard() {
        assertThat(BoardChecker.disabledMessage(board("Acme", "acme"), "timed out after 20 s"))
                .contains(": timed out after 20 s.").doesNotContain("moved or closed");
        assertThat(BoardChecker.disabledMessage(board("Acme", "acme"), null)).contains(": null.");
    }
}
