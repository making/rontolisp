/*
 * Third-party: the names and signatures of this class are those of the class of the same
 * name in Spring Framework 7.1 (Apache-2.0), Copyright 2002-present the original author
 * or authors. Changed: a part of the members, their bodies written for this module.
 * Notice: THIRD-PARTY-NOTICES.txt, "Spring Framework".
 */
package org.springframework.web.servlet;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;

/** Answers an exception a handler, or the dispatch to it, threw. */
public interface HandlerExceptionResolver {

	/**
	 * Answers the exception: a {@link ModelAndView}, empty once the response is written,
	 * or {@code null} for an exception this resolver leaves to the next.
	 */
	@Nullable ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, @Nullable Object handler,
			Exception ex);

}
