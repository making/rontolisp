/*
 * Third-party: the names and signatures of this class are those of the class of the same
 * name in Spring Framework 7.1 (Apache-2.0), Copyright 2002-present the original author
 * or authors. Changed: a part of the members, their bodies written for this module.
 * Notice: THIRD-PARTY-NOTICES.txt, "Spring Framework".
 */
package org.springframework.web.servlet.mvc.support;

import java.io.IOException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * Answers the exceptions that stand for a status: a {@link ResponseStatusException} (not
 * one that is a cause) by its headers, status and reason, an unsupported
 * {@code Content-Type} 415, a body no converter writes 406, a body that cannot be read
 * 400, a body that cannot be written 500.
 */
public class DefaultHandlerExceptionResolver implements HandlerExceptionResolver {

	@Override
	public @Nullable ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response,
			@Nullable Object handler, Exception ex) {
		try {
			return resolve(request, response, ex) ? new ModelAndView() : null;
		}
		catch (Exception sendFailed) {
			return null;
		}
	}

	private boolean resolve(HttpServletRequest request, HttpServletResponse response, Exception ex) throws IOException {
		if (ex instanceof ResponseStatusException status) {
			status.getHeaders().forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
			sendError(response, status.getStatusCode().value(), status.getReason());
			return true;
		}
		if (response.isCommitted()) {
			return ex instanceof HttpMediaTypeNotSupportedException || ex instanceof HttpMediaTypeNotAcceptableException
					|| ex instanceof HttpMessageNotReadableException || ex instanceof HttpMessageNotWritableException;
		}
		if (ex instanceof HttpMediaTypeNotSupportedException unsupported) {
			if (!unsupported.getSupportedMediaTypes().isEmpty()) {
				response.addHeader("Accept", MediaType.toString(unsupported.getSupportedMediaTypes()));
			}
			sendError(response, HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE,
					"Content-Type '" + unsupported.getContentType() + "' is not supported.");
			return true;
		}
		if (ex instanceof HttpMediaTypeNotAcceptableException unacceptable) {
			sendError(response, HttpServletResponse.SC_NOT_ACCEPTABLE,
					"Acceptable representations: " + unacceptable.getSupportedMediaTypes() + ".");
			return true;
		}
		if (ex instanceof HttpMessageNotReadableException) {
			sendError(response, HttpServletResponse.SC_BAD_REQUEST, null);
			return true;
		}
		if (ex instanceof HttpMessageNotWritableException) {
			request.getServletContext().log("a response could not be written", ex);
			sendError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, null);
			return true;
		}
		return false;
	}

	private static void sendError(HttpServletResponse response, int status, @Nullable String message)
			throws IOException {
		if (message == null || message.isEmpty()) {
			response.sendError(status);
		}
		else {
			response.sendError(status, message);
		}
	}

}
