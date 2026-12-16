package com.example.banking.common;

import org.jboss.logging.Logger;

import jakarta.validation.ConstraintViolationException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
public class ApiExceptionMapper implements ExceptionMapper<Exception> {
    private static final Logger LOG = Logger.getLogger(ApiExceptionMapper.class);

    @Override
    public Response toResponse(Exception exception) {
        if (exception instanceof ConstraintViolationException) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(new ErrorResponse("invalid_request", "One or more request fields are invalid"))
                    .build();
        }
        if (exception instanceof WebApplicationException webException) {
            return Response.status(webException.getResponse().getStatus())
                    .entity(new ErrorResponse("request_failed", "The request could not be completed"))
                    .build();
        }
        LOG.error("Unhandled API failure", exception);
        return Response.serverError()
                .entity(new ErrorResponse("internal_error", "An unexpected error occurred"))
                .build();
    }

    public record ErrorResponse(String code, String message) {
    }
}
