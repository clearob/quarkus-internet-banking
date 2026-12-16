package com.example.banking.common;

import java.io.IOException;
import java.util.UUID;

import org.jboss.logging.Logger;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.ext.Provider;
import jakarta.annotation.Priority;

@Provider
@Priority(Priorities.AUTHENTICATION)
public class InvocationLogFilter implements ContainerRequestFilter, ContainerResponseFilter {
    private static final Logger LOG = Logger.getLogger(InvocationLogFilter.class);
    private static final String START = InvocationLogFilter.class.getName() + ".start";
    private static final String CORRELATION = InvocationLogFilter.class.getName() + ".correlation";
    private static final String REQUEST_ID_HEADER = "X-Correlation-ID";

    @Override
    public void filter(ContainerRequestContext requestContext) {
        String supplied = requestContext.getHeaderString(REQUEST_ID_HEADER);
        String correlationId = supplied != null && supplied.matches("[A-Za-z0-9._-]{1,80}")
                ? supplied : UUID.randomUUID().toString();
        requestContext.setProperty(START, System.nanoTime());
        requestContext.setProperty(CORRELATION, correlationId);
        requestContext.getHeaders().putSingle(REQUEST_ID_HEADER, correlationId);
    }

    @Override
    public void filter(ContainerRequestContext requestContext, ContainerResponseContext responseContext)
            throws IOException {
        Object start = requestContext.getProperty(START);
        Object correlation = requestContext.getProperty(CORRELATION);
        String correlationId = correlation == null ? "unavailable" : correlation.toString();
        long durationMs = start instanceof Long startTime ? (System.nanoTime() - startTime) / 1_000_000 : -1;
        int status = responseContext.getStatus();
        String path = requestContext.getUriInfo().getPath();
        String normalizedPath = path.startsWith("/") ? path.substring(1) : path;
        String[] segments = normalizedPath.split("/");
        String routeGroup = String.join("/", java.util.Arrays.copyOf(segments, Math.min(3, segments.length)));
        if (status >= 400) {
            LOG.warnf("api_invocation_failed correlation_id=%s method=%s route_group=%s status=%d duration_ms=%d",
                    correlationId, requestContext.getMethod(), routeGroup, status, durationMs);
        } else {
            LOG.infof("api_invocation correlation_id=%s method=%s route_group=%s status=%d duration_ms=%d",
                    correlationId, requestContext.getMethod(), routeGroup, status, durationMs);
        }
        responseContext.getHeaders().putSingle(REQUEST_ID_HEADER, correlationId);
    }
}
