package io.github.yuvrajtiwary.earlybird.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ExperienceTest {

    @Test
    void yearsCoversEveryBoundCombination() {
        assertThat(Experience.years(null, null)).isNull();
        assertThat(Experience.years(3.0, null)).isEqualTo("3+ yrs");
        assertThat(Experience.years(null, 3.0)).isEqualTo("up to 3 yrs");
        assertThat(Experience.years(2.0, 2.0)).isEqualTo("2 yrs");
        assertThat(Experience.years(0.0, 0.0)).isEqualTo("0 yrs");
        assertThat(Experience.years(0.0, 2.0)).isEqualTo("0–2 yrs");
        assertThat(Experience.years(1.5, 3.0)).isEqualTo("1.5–3 yrs");
    }
}
