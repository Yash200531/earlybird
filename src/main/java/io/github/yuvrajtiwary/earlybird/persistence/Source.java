package io.github.yuvrajtiwary.earlybird.persistence;

/** Careers-board platforms EarlyBird reads. Stored lowercase in {@code boards.source} and {@code postings.source}. */
public enum Source {
    GREENHOUSE, LEVER, ASHBY, KEKA, WORKDAY, EIGHTFOLD;

    /**
     * The fastest a board is checked: hot boards always, every board with adaptive scheduling off (issue #18). Keka
     * has no ETag, so every check downloads the full list; 10 minutes keeps that polite. Workday has no ETag either,
     * but a regular check reads only its newest India jobs, about one page (issue #110); 6 minutes. Eightfold
     * (Microsoft, issue #118) is read the same way, about two pages; 6 minutes too. The others answer
     * 304 when nothing changed, so every 3 minutes is cheap for them, though not for Render's outbound allowance.
     */
    public int checkIntervalSeconds() {
        return switch (this) {
            case KEKA -> 600;
            case WORKDAY, EIGHTFOLD -> 360;
            default -> 180;
        };
    }
}
