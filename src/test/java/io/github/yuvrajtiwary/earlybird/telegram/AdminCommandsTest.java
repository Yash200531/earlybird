package io.github.yuvrajtiwary.earlybird.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.yuvrajtiwary.earlybird.persistence.OpsStatsRepository;
import io.github.yuvrajtiwary.earlybird.telegram.api.TelegramApi;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.TimeGauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

class AdminCommandsTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private double uptimeMinutes;

    @Test
    void showsResidentMegabytesAndHoursAfterRedis() {
        Gauge.builder("process.memory.rss", () -> 242.0 * 1024 * 1024).register(registry);
        uptime(192);
        assertThat(status()).endsWith("<b>Redis:</b> not configured (in-memory fallbacks)\n"
                + "<b>Memory:</b> 242 MB resident · up 3 h 12 min\n");
    }

    @Test
    void showsOnlyUptimeWhenResidentMemoryIsUnknown() {
        Gauge.builder("process.memory.rss", () -> Double.NaN).register(registry);
        uptime(26 * 60);
        assertThat(status()).endsWith("<b>Uptime:</b> 1 d 2 h\n").doesNotContain("Memory:");
    }

    @Test
    void showsMinutesForAShortUptime() {
        uptime(7);
        assertThat(status()).endsWith("<b>Uptime:</b> 7 min\n");
    }

    @Test
    void showsOnlyMemoryWhenUptimeIsUnknown() {
        Gauge.builder("process.memory.rss", () -> 1024 * 1024).register(registry);
        uptime(Double.NaN);
        assertThat(status()).endsWith("<b>Memory:</b> 1 MB resident\n");
    }

    @Test
    void omitsProcessLineWhenBothGaugesAreMissing() {
        assertThat(status()).endsWith("<b>Redis:</b> not configured (in-memory fallbacks)\n");
    }

    private void uptime(double minutes) {
        uptimeMinutes = minutes;
        TimeGauge.builder("process.uptime", this, TimeUnit.MINUTES, test -> test.uptimeMinutes)
                .register(registry);
    }

    private String status() {
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("metrics", registry);
        TelegramApi api = mock();
        OpsStatsRepository stats = mock();
        when(stats.boardHealth()).thenReturn(new OpsStatsRepository.BoardHealth(1, 0));
        var commands = new AdminCommands(api, stats, mock(), mock(), mock(), mock(),
                beans.getBeanProvider(MeterRegistry.class), mock(), mock(), Clock.systemUTC());
        commands.status(42L);
        var message = ArgumentCaptor.forClass(String.class);
        verify(api).sendMessage(eq(42L), message.capture(), isNull());
        return message.getValue();
    }
}
