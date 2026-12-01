package io.github.yuvrajtiwary.earlybird.poller;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.yuvrajtiwary.earlybird.persistence.Board;
import io.github.yuvrajtiwary.earlybird.persistence.Source;
import io.github.yuvrajtiwary.earlybird.support.HtmlBalance;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class BoardCheckerTest {

    private static Board board(String company, String token) {
        return new Board(9, Source.ASHBY, token, company, false, 180, Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, 20,
                null, 12, Instant.EPOCH, 0, null);
    }

    /** Issue #108: the notice says one company's board went quiet, and that alerts carry on. */
    @Test
    void theDisabledNoticeSaysWhichBoardStoppedAndThatAlertsCarryOn() {
        String text = BoardChecker.disabledNotice(board("R&D <Labs>", "rnd"),
                "404 Not Found: api.ashbyhq.com/posting-api/job-board/rnd");

        assertThat(text).startsWith("<b>Stopped checking R&amp;D &lt;Labs&gt;'s job board</b>\n")
                .contains("20 times in a row", "<code>404 Not Found: api.ashbyhq.com/posting-api/job-board/rnd</code>",
                        "(ashby rnd)", "moved or closed the board", "Alerts and every other board carry on")
                .doesNotContain("failed");
        assertThat(HtmlBalance.unbalanced(text)).isEmpty();
    }

    @Test
    void onlyA404BlamesAMovedBoard() {
        assertThat(BoardChecker.disabledNotice(board("Acme", "acme"), "timed out after 20 s"))
                .contains("<code>timed out after 20 s</code>").doesNotContain("moved or closed");
        assertThat(BoardChecker.disabledNotice(board("Acme", "acme"), null)).contains("<code>null</code>");
    }
}
