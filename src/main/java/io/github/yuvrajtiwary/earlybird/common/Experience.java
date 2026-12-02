package io.github.yuvrajtiwary.earlybird.common;

/**
 * One place for experience-range text used by Telegram alerts and the website, so both always agree
 * (issue #83).
 */
public final class Experience {

    private Experience() {}

    /**
     * Human-readable years of experience, or {@code null} when neither bound is known (nothing should be
     * shown).
     *
     * <pre>
     * none, none → null
     * 3,    none → "3+ yrs"
     * none, 3    → "up to 3 yrs"
     * 2,    2    → "2 yrs"
     * 0,    2    → "0–2 yrs"
     * 1.5,  3    → "1.5–3 yrs"
     * </pre>
     */
    public static String years(Double min, Double max) {
        if (min == null && max == null) {
            return null;
        }
        if (min == null) {
            return "up to " + trim(max) + " yrs";
        }
        if (max == null) {
            return trim(min) + "+ yrs";
        }
        if (min.equals(max)) {
            return trim(min) + " yrs";
        }
        return trim(min) + "–" + trim(max) + " yrs";
    }

    private static String trim(double years) {
        return years == Math.rint(years) ? String.valueOf((long) years) : String.valueOf(years);
    }
}
