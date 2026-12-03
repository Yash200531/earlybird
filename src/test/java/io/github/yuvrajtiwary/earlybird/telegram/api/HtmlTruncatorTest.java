package io.github.yuvrajtiwary.earlybird.telegram.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.yuvrajtiwary.earlybird.support.HtmlBalance;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Issue #84: cutting a message at Telegram's limit must never leave broken HTML behind. */
class HtmlTruncatorTest {

    private static final int MAX = TelegramApi.MAX_MESSAGE_LENGTH;
    private static final String EMOJI = "\uD83D\uDE80"; // 🚀: two chars in a Java String

    /** What Telegram counts, worked out without the code under test: tags removed, each entity one character. */
    private static int visible(String html) {
        return html.replaceAll("<[^>]*>", "").replaceAll("&(lt|gt|amp|quot);", "x").length();
    }

    /** Tags balanced, no half an entity, no half an emoji. */
    private static void assertWellFormed(String html) {
        assertThat(HtmlBalance.unbalanced(html)).as(html).isEmpty();
        assertThat(html).as("a & that starts no entity").doesNotContainPattern("&(?!(lt|gt|amp|quot);)");
        for (int i = 0; i < html.length(); i++) {
            char c = html.charAt(i);
            if (Character.isHighSurrogate(c)) {
                assertThat(i + 1 < html.length() && Character.isLowSurrogate(html.charAt(i + 1)))
                    .as("half an emoji at " + i).isTrue();
                i++;
            } else {
                assertThat(Character.isLowSurrogate(c)).as("half an emoji at " + i).isFalse();
            }
        }
    }

    @Test
    void rawHtmlOverTheLimitButVisibleTextUnderIsReturnedUnchanged() {
        String link = "<a href=\"https://jobs.lever.co/acme/" + "x".repeat(300) + "\">Engineer</a>\n";
        String html = link.repeat(12); // ~4,900 raw characters, 120 visible
        assertThat(html.length()).isGreaterThan(MAX);

        assertThat(HtmlTruncator.truncate(html, MAX)).isSameAs(html);
    }

    @Test
    void textExactlyAtTheLimitIsUnchangedAndAnEntityCountsAsOne() {
        String exact = "<b>" + "a".repeat(MAX) + "</b>";
        String entities = "&amp;".repeat(MAX); // 5 raw characters each, 1 visible

        assertThat(HtmlTruncator.truncate(exact, MAX)).isSameAs(exact);
        assertThat(HtmlTruncator.truncate(entities, MAX)).isSameAs(entities);
    }

    @Test
    void doesNotCutInsideATag() {
        String html = "a".repeat(MAX - 5) + "<a href=\"https://jobs.lever.co/acme/1\">" + "b".repeat(50) + "</a>";

        String cut = HtmlTruncator.truncate(html, MAX);

        assertWellFormed(cut);
        // a tag has no width, so it stays whole and only as much of its text as fits comes with it
        assertThat(cut).endsWith("<a href=\"https://jobs.lever.co/acme/1\">bbbb…</a>");
    }

    @Test
    void doesNotCutInsideAnEntity() {
        for (int offset = 0; offset < 6; offset++) {
            String html = "a".repeat(MAX - 3 - offset) + "&amp;&quot;&lt;&gt;".repeat(5) + "tail";

            String cut = HtmlTruncator.truncate(html, MAX);

            assertWellFormed(cut);
            assertThat(visible(cut)).isLessThanOrEqualTo(MAX);
        }
    }

    @Test
    void doesNotCutBetweenTheHalvesOfAnEmoji() {
        String html = "a".repeat(MAX - 2) + EMOJI + EMOJI + "tail"; // the first emoji would end on the 4,096th char

        String cut = HtmlTruncator.truncate(html, MAX);

        assertWellFormed(cut);
        assertThat(cut).isEqualTo("a".repeat(MAX - 2) + "…");
    }

    @Test
    void anEmojiCountsAsTwo() {
        String fits = EMOJI.repeat(MAX / 2);
        assertThat(HtmlTruncator.truncate(fits, MAX)).isSameAs(fits);

        String cut = HtmlTruncator.truncate(EMOJI.repeat(MAX / 2 + 1), MAX);

        assertThat(cut).isEqualTo(EMOJI.repeat(MAX / 2 - 1) + "…");
        assertWellFormed(cut);
    }

    @Test
    void closesEveryOpenTagNewestFirst() {
        String html = "<b><a href=\"https://example.com/job\">" + "x".repeat(MAX + 100) + "</a></b>";

        String cut = HtmlTruncator.truncate(html, MAX);

        assertThat(cut).startsWith("<b><a href=\"https://example.com/job\">").endsWith("…</a></b>");
        assertWellFormed(cut);
        assertThat(visible(cut)).isEqualTo(MAX); // the … counts too
    }

    @Test
    void closesOnlyTheTagsStillOpen() {
        String html = "<b>title</b>\n<i>x</i> <pre><code>" + "x".repeat(MAX) + "</code></pre>";

        String cut = HtmlTruncator.truncate(html, MAX);

        assertThat(cut).startsWith("<b>title</b>\n<i>x</i> <pre><code>").endsWith("…</code></pre>");
        assertWellFormed(cut);
    }

    @Test
    void aLongDigestIsCutWithinTheLimit() {
        StringBuilder sb = new StringBuilder("<b>Your evening digest</b>\n");
        for (int i = 0; i < 200; i++) {
            sb.append("<b>Engineer &amp; Lead ").append(i).append("</b> · <i>Acme</i>\n")
                .append("<a href=\"https://jobs.lever.co/acme/").append("z".repeat(80)).append("\">Apply</a>\n");
        }

        String cut = HtmlTruncator.truncate(sb.toString(), MAX);

        assertWellFormed(cut);
        assertThat(visible(cut)).isLessThanOrEqualTo(MAX);
    }

    @Test
    void smallLimits() {
        assertThat(HtmlTruncator.truncate("hello", 1)).isEqualTo("…");
        assertThat(HtmlTruncator.truncate("<b><i>hello</i></b>", 1)).isEqualTo("<b><i>…</i></b>");
        assertThat(HtmlTruncator.truncate("&amp;&amp;", 1)).isEqualTo("…");
        assertThat(HtmlTruncator.truncate("x", 1)).isEqualTo("x");

        assertThat(HtmlTruncator.truncate("<b>hello</b>", 2)).isEqualTo("<b>h…</b>");
        assertThat(HtmlTruncator.truncate("&amp;&amp;&amp;", 2)).isEqualTo("&amp;…");
        assertThat(HtmlTruncator.truncate(EMOJI + EMOJI, 2)).isEqualTo("…"); // an emoji and … would make 3
        assertThat(HtmlTruncator.truncate(EMOJI + EMOJI, 3)).isEqualTo(EMOJI + "…");
        assertThat(HtmlTruncator.truncate("ab", 2)).isEqualTo("ab");
    }

    @Test
    void textThatIsNotMarkupIsJustText() {
        // Not something the bot writes, but it must neither throw nor be taken for a tag or an entity.
        assertThat(HtmlTruncator.visibleLength("<x>&nbsp; a < b & c")).isEqualTo(19);
        assertThat(HtmlTruncator.truncate("<x>" + "a".repeat(20) + "</x>", 5)).isEqualTo("<x>a…");
    }

    @Test
    void rejectsALimitBelowOne() {
        assertThatThrownBy(() -> HtmlTruncator.truncate("x", 0)).isInstanceOf(IllegalArgumentException.class);
    }

    private static final String[] TEXT = {"a", " ", "\n", "&lt;", "&gt;", "&amp;", "&quot;", EMOJI};
    private static final String[][] TAGS = {{"<b>", "</b>"}, {"<i>", "</i>"}, {"<code>", "</code>"},
        {"<pre>", "</pre>"}, {"<a href=\"https://e.co/p?q=1&amp;r=2\">", "</a>"}};

    @Test
    void anyWellFormedMessageStaysWellFormedAndWithinAnyLimit() {
        Random random = new Random(84);
        for (int round = 0; round < 1000; round++) {
            StringBuilder sb = new StringBuilder();
            Deque<String> closers = new ArrayDeque<>();
            while (sb.length() < 300) {
                int pick = random.nextInt(10);
                if (pick < 5) {
                    sb.append(TEXT[random.nextInt(TEXT.length)]);
                } else if (pick < 8 && closers.size() < 3) {
                    String[] tag = TAGS[random.nextInt(TAGS.length)];
                    sb.append(tag[0]);
                    closers.push(tag[1]);
                } else if (!closers.isEmpty()) {
                    sb.append(closers.pop());
                }
            }
            while (!closers.isEmpty()) {
                sb.append(closers.pop());
            }
            String html = sb.toString();
            int max = 1 + random.nextInt(120);

            String cut = HtmlTruncator.truncate(html, max);

            if (visible(html) <= max) {
                assertThat(cut).isSameAs(html);
            } else {
                assertWellFormed(cut);
                assertThat(visible(cut)).as("max " + max + ": " + html).isLessThanOrEqualTo(max);
                assertThat(html.startsWith(cut.substring(0, cut.indexOf('…')))).isTrue(); // only the end is cut
            }
        }
    }
}
