/*
 * Third-party: the names and signatures of this class are those of the class of the same
 * name in Spring Framework 7.1 (Apache-2.0), Copyright 2002-present the original author
 * or authors. Changed: a part of the members, their bodies written for this module.
 * Notice: THIRD-PARTY-NOTICES.txt, "Spring Framework".
 */
package org.springframework.web.servlet.mvc.annotation;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * Answers a {@link ResponseStatusException} -- the exception or one of its causes -- by
 * its headers, status and reason. There is no {@code @ResponseStatus} here.
 */
public class ResponseStatusExceptionResolver implements HandlerExceptionResolver {

	@Override
	public @Nullable ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response,
			@Nullable Object handler, Exception ex) {
		for (Throwable cause = ex; cause instanceof Exception; cause = cause.getCause()) {
			if (cause instanceof ResponseStatusException status) {
				try {
					status.getHeaders()
						.forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
					String reason = status.getReason();
					if (reason == null || reason.isEmpty()) {
						response.sendError(status.getStatusCode().value());
					}
					else {
						response.sendError(status.getStatusCode().value(), reason);
					}
					return new ModelAndView();
				}
				catch (Exception sendFailed) {
					return null;
				}
			}
		}
		return null;
	}

}
