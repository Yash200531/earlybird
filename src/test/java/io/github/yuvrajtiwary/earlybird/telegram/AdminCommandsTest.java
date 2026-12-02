package io.github.yuvrajtiwary.earlybird.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.yuvrajtiwary.earlybird.common.RateLimiter;
import io.github.yuvrajtiwary.earlybird.common.RateLimiter.Bandwidth;
import io.github.yuvrajtiwary.earlybird.common.redis.RedisGuard;
import io.github.yuvrajtiwary.earlybird.enrich.GeminiBudget;
import io.github.yuvrajtiwary.earlybird.events.KafkaMonitor;
import io.github.yuvrajtiwary.earlybird.ops.DistributedLock;
import io.github.yuvrajtiwary.earlybird.persistence.OpsStatsRepository;
import io.github.yuvrajtiwary.earlybird.persistence.TickRepository;
import io.github.yuvrajtiwary.earlybird.poller.TickService;
import io.github.yuvrajtiwary.earlybird.telegram.api.TelegramApi;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** Issue #71: unit coverage for /admin and /admin_tick without Spring. */
class AdminCommandsTest {

    private static final Instant NOW = Instant.parse("2026-11-24T08:30:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final TelegramApi api = mock(TelegramApi.class);
    private final OpsStatsRepository stats = mock(OpsStatsRepository.class);
    private final DistributedLock lock = mock(DistributedLock.class);
    private final RateLimiter rateLimiter = mock(RateLimiter.class);

    @BeforeEach
    void commonStats() {
        when(stats.boardHealth()).thenReturn(new OpsStatsRepository.BoardHealth(10, 1));
        when(stats.newPostingsSince(any())).thenReturn(5);
        when(stats.alertsSince(any())).thenReturn(2);
        when(stats.activeUsers()).thenReturn(3);
    }

    @Test
    void statusSaysNoneYetWhenThereIsNoTick() {
        when(stats.latestTick()).thenReturn(Optional.empty());
        AdminCommands commands = commands(null, null, null, null);

        commands.status(42);

        assertThat(textSent()).contains("<b>Last tick:</b> none yet")
                .contains("<b>Kafka:</b> not used (in-process event bus)")
                .contains("<b>Redis:</b> not configured (in-memory fallbacks)")
                .doesNotContain("Gemini calls left today");
    }

    @Test
    void statusShowsAFinishedTickInIst() {
        Instant started = Instant.parse("2026-11-24T08:00:00Z");
        Instant finished = Instant.parse("2026-11-24T08:00:45Z");
        when(stats.latestTick()).thenReturn(Optional.of(new TickRepository.Tick(
                17, started, finished, 40, 2, 9, 1, TickRepository.Status.OK)));
        AdminCommands commands = commands(null, null, null, null);

        commands.status(42);

        assertThat(textSent())
                .contains("<b>Last tick:</b> #17 at ")
                .contains("13:30 IST · ok · 40 boards, 2 failed, 9 new · 45 s");
    }

    @Test
    void statusFormatsKafkaDeadLetters() {
        when(stats.latestTick()).thenReturn(Optional.empty());
        KafkaMonitor kafka = mock(KafkaMonitor.class);
        when(kafka.summary()).thenReturn("connected");
        when(kafka.deadLetters()).thenReturn(OptionalLong.of(1));
        assertThat(textForKafka(kafka)).contains("<b>Kafka:</b> connected · 1 dead letter\n");

        when(kafka.deadLetters()).thenReturn(OptionalLong.of(2));
        assertThat(textForKafka(kafka)).contains("<b>Kafka:</b> connected · 2 dead letters\n");
    }

    @Test
    void statusShowsRedisAndGeminiWhenPresent() {
        when(stats.latestTick()).thenReturn(Optional.empty());
        RedisGuard redis = mock(RedisGuard.class);
        when(redis.coolingDown()).thenReturn(true);
        GeminiBudget gemini = mock(GeminiBudget.class);
        when(gemini.remainingToday()).thenReturn(12);
        when(gemini.maxPerDay()).thenReturn(100);

        AdminCommands cooling = commands(gemini, null, null, redis);
        cooling.status(42);
        assertThat(textSent()).contains("<b>Gemini calls left today:</b> 12 of 100")
                .contains("<b>Redis:</b> unreachable, using fallbacks");

        when(redis.coolingDown()).thenReturn(false);
        AdminCommands ok = commands(gemini, null, null, redis);
        ok.status(7);
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(api).sendMessage(eq(7L), text.capture(), isNull());
        assertThat(text.getValue()).contains("<b>Redis:</b> OK");
    }

    @Test
    void tickRefusesWhenThisProcessIsNotThePoller() {
        AdminCommands commands = commands(null, null, null, null);

        commands.tick(42);

        assertThat(textSent()).isEqualTo("This process doesn't run the poller role.");
    }

    @Test
    void tickRefusesWhenRateLimited() {
        TickService ticks = mock(TickService.class);
        when(rateLimiter.tryAcquire(eq("admin:tick"), any(Bandwidth.class))).thenReturn(Duration.ofSeconds(30));
        AdminCommands commands = commands(null, ticks, null, null);

        commands.tick(42);

        assertThat(textSent()).isEqualTo("At most one manual tick a minute.");
    }

    @Test
    void tickRefusesWhenATickIsAlreadyRunning() {
        TickService ticks = mock(TickService.class);
        when(rateLimiter.tryAcquire(eq("admin:tick"), any(Bandwidth.class))).thenReturn(Duration.ZERO);
        when(lock.tryAcquire(any(), any())).thenReturn(Optional.empty());
        AdminCommands commands = commands(null, ticks, null, null);

        commands.tick(42);

        assertThat(textSent()).isEqualTo("A tick is already running.");
    }

    private String textForKafka(KafkaMonitor kafka) {
        AdminCommands commands = commands(null, null, kafka, null);
        commands.status(42);
        return textSent();
    }

    private String textSent() {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(api).sendMessage(anyLong(), text.capture(), isNull());
        return text.getValue();
    }

    private AdminCommands commands(GeminiBudget gemini, TickService ticks, KafkaMonitor kafka, RedisGuard redis) {
        return new AdminCommands(api, stats, provider(gemini), provider(ticks), provider(kafka), provider(redis),
                lock, rateLimiter, CLOCK);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }
}
