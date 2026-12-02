package io.github.yuvrajtiwary.earlybird.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.yuvrajtiwary.earlybird.common.PrepLink;
import io.github.yuvrajtiwary.earlybird.persistence.PublicStatsRepository;
import io.github.yuvrajtiwary.earlybird.persistence.PublicStatsRepository.LiveQuery;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** Issue #143: the website runs at most two database queries at once, so a burst can't starve the job checks. */
class PublicDataTest {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> none() {
        return mock(ObjectProvider.class);
    }

    private static LiveQuery search(String words) {
        return new LiveQuery(null, null, false, false, false, null, words);
    }

    @Test
    void aBurstOfSearchesGetsTwoQueriesAtATimeAndTheRestAreTurnedAway() throws Exception {
        PublicStatsRepository stats = mock(PublicStatsRepository.class);
        CountDownLatch slow = new CountDownLatch(1);
        CountDownLatch running = new CountDownLatch(2);
        when(stats.latest(any(LiveQuery.class), anyInt())).thenAnswer(call -> {
            LiveQuery query = call.getArgument(0);
            if (!"cached".equals(query.text())) {
                running.countDown();
                slow.await(10, TimeUnit.SECONDS); // a slow query holding its connection
            }
            return List.of();
        });
        PublicData data = new PublicData(stats, none(), none(), none(), Clock.systemUTC(), Set.of(), new PrepLink(""));
        data.live(search("cached")); // in the cache before the burst

        var first = CompletableFuture.runAsync(() -> data.live(search("java")));
        var second = CompletableFuture.runAsync(() -> data.live(search("react")));
        assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(data.freeDbSlots()).isZero();

        assertThatThrownBy(() -> data.live(search("golang"))).isInstanceOf(PublicData.SiteBusyException.class);
        assertThat(data.live(search("cached"))).as("a cache hit needs no turn").isEmpty();

        slow.countDown();
        first.get(5, TimeUnit.SECONDS);
        second.get(5, TimeUnit.SECONDS);
        assertThat(data.freeDbSlots()).isEqualTo(PublicData.DB_SLOTS);
        assertThat(data.live(search("golang"))).isEmpty();
    }
}
