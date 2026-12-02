package io.github.yuvrajtiwary.earlybird.telegram.api;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shortens a Telegram HTML message to Telegram's length limit without breaking its markup.
 *
 * <p>Telegram counts the limit on the text it shows, so a tag counts as nothing and an entity as one character.
 * Characters are counted in UTF-16 units, like {@link String#length()}: an emoji is 2, which is never less than
 * Telegram's own count. When the message is too long it is cut only between tags, entities and whole characters,
 * ends with {@code …} (which counts too) and closes the tags still open, newest first. A half-cut tag or an
 * unclosed one would make Telegram reject the whole message ("can't parse entities").
 *
 * <p>This only knows what the bot writes: {@code <b> <i> <a href="…"> <code> <pre>} and the four entities
 * {@code Html.escape} produces. Anything else is plain text. The input is expected to be well formed.
 */
final class HtmlTruncator {

    private static final String ELLIPSIS = "…";
    /** An opening or closing tag. Attribute values are escaped, so they never contain a {@code >}. */
    private static final Pattern TAG = Pattern.compile("<(/?)(b|i|a|code|pre)(?:\\s[^>]*)?>");
    private static final Pattern ENTITY = Pattern.compile("&(?:lt|gt|amp|quot);");

    private HtmlTruncator() {}

    /**
     * @param max the most characters Telegram accepts, at least 1
     * @return {@code html} itself if its visible text fits, otherwise its start, then {@code …}, then the closing
     *         tags, with at most {@code max} visible characters
     */
    static String truncate(String html, int max) {
        if (max < 1) {
            throw new IllegalArgumentException("max must be at least 1");
        }
        if (visibleLength(html) <= max) {
            return html;
        }
        int budget = max - ELLIPSIS.length();
        Matcher tag = TAG.matcher(html);
        Matcher entity = ENTITY.matcher(html);
        StringBuilder out = new StringBuilder();
        Deque<String> open = new ArrayDeque<>();
        int visible = 0;
        int i = 0;
        while (i < html.length()) {
            int end;
            if (tag.region(i, html.length()).lookingAt()) {
                end = tag.end();
                if (tag.group(1).isEmpty()) {
                    open.push(tag.group(2));
                } else if (tag.group(2).equals(open.peek())) {
                    open.pop();
                }
            } else {
                boolean isEntity = entity.region(i, html.length()).lookingAt();
                end = isEntity ? entity.end() : i + Character.charCount(html.codePointAt(i));
                int width = isEntity ? 1 : end - i;
                if (visible + width > budget) {
                    break; // the next piece doesn't fit: stop before it
                }
                visible += width;
            }
            out.append(html, i, end);
            i = end;
        }
        out.append(ELLIPSIS);
        while (!open.isEmpty()) {
            out.append("</").append(open.pop()).append('>');
        }
        return out.toString();
    }

    /** The number of characters Telegram counts in {@code html}. */
    static int visibleLength(String html) {
        Matcher tag = TAG.matcher(html);
        Matcher entity = ENTITY.matcher(html);
        int visible = 0;
        int i = 0;
        while (i < html.length()) {
            if (tag.region(i, html.length()).lookingAt()) {
                i = tag.end();
            } else if (entity.region(i, html.length()).lookingAt()) {
                visible++;
                i = entity.end();
            } else {
                int width = Character.charCount(html.codePointAt(i));
                visible += width;
                i += width;
            }
        }
        return visible;
    }
}
