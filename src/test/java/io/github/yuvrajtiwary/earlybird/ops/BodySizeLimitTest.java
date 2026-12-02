package io.github.yuvrajtiwary.earlybird.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Issue #143: oversized request bodies are refused before the webhook or a job endpoint reads them. */
class BodySizeLimitTest {

    private final BodySizeLimit limit = new BodySizeLimit();

    private static MockHttpServletRequest post(byte[] body, boolean declareLength) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/telegram/webhook") {
            @Override
            public long getContentLengthLong() {
                return declareLength ? super.getContentLengthLong() : -1;
            }
        };
        request.setContent(body);
        return request;
    }

    @Test
    void aDeclaredBodyOverTheLimitGets413AndIsNeverRead() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<HttpServletRequest> reached = new AtomicReference<>();

        limit.doFilter(post(new byte[(int) BodySizeLimit.MAX_BYTES + 1], true), response,
                (req, res) -> reached.set((HttpServletRequest) req));

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(reached.get()).isNull();
    }

    @Test
    void anUpdateOfAFewKilobytesPassesUntouched() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<byte[]> read = new AtomicReference<>();

        limit.doFilter(post(new byte[4_000], true), response,
                (req, res) -> read.set(req.getInputStream().readAllBytes()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(read.get()).hasSize(4_000);
    }

    @Test
    void aBodyWithoutALengthIsCutOffAtTheLimit() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> limit.doFilter(post(new byte[(int) BodySizeLimit.MAX_BYTES + 10], false), response,
                (req, res) -> req.getInputStream().readAllBytes())).isInstanceOf(IOException.class);

        AtomicReference<String> small = new AtomicReference<>();
        limit.doFilter(post("{\"update_id\":1}".getBytes(), false), new MockHttpServletResponse(),
                (req, res) -> small.set(req.getReader().readLine()));
        assertThat(small.get()).isEqualTo("{\"update_id\":1}");
    }
}
