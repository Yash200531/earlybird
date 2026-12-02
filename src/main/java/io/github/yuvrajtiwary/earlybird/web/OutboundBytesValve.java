package io.github.yuvrajtiwary.earlybird.web;

import jakarta.servlet.ServletException;
import java.io.IOException;
import org.apache.catalina.AccessLog;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;

/**
 * Issue #143: counts every response's bytes into the {@link OutboundBudget}. It's an access log, so Tomcat calls
 * {@link #log} after the response is finished, with the bytes actually written to the client, after compression:
 * what Render bills. It changes nothing about the response itself.
 */
final class OutboundBytesValve extends ValveBase implements AccessLog {

    private final OutboundBudget budget;

    OutboundBytesValve(OutboundBudget budget) {
        super(true);
        this.budget = budget;
    }

    @Override
    public void invoke(Request request, Response response) throws IOException, ServletException {
        getNext().invoke(request, response);
    }

    @Override
    public void log(Request request, Response response, long time) {
        budget.add(response.getBytesWritten(false));
    }

    @Override
    public void setRequestAttributesEnabled(boolean enabled) {
        // Not needed: only the byte count is read.
    }

    @Override
    public boolean getRequestAttributesEnabled() {
        return false;
    }
}
