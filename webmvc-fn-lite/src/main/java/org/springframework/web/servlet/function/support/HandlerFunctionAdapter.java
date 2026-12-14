/*
 * Third-party: the names and signatures of this class are those of the class of the same
 * name in Spring Framework 7.1 (Apache-2.0), Copyright 2002-present the original author
 * or authors. Changed: a part of the members, their bodies written for this module.
 * Notice: THIRD-PARTY-NOTICES.txt, "Spring Framework".
 */
package org.springframework.web.servlet.function.support;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.servlet.HandlerAdapter;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The adapter of a handler function: it calls the function with the request its mapping
 * made and writes the response with the request's converters.
 */
public class HandlerFunctionAdapter implements HandlerAdapter {

	@Override
	public boolean supports(Object handler) {
		return handler instanceof HandlerFunction;
	}

	@Override
	public @Nullable ModelAndView handle(HttpServletRequest servletRequest, HttpServletResponse servletResponse,
			Object handler) throws Exception {
		ServerRequest request = (ServerRequest) servletRequest.getAttribute(RouterFunctions.REQUEST_ATTRIBUTE);
		if (request == null) {
			throw new IllegalStateException(
					"Required attribute '" + RouterFunctions.REQUEST_ATTRIBUTE + "' is missing");
		}
		ServerResponse response = ((HandlerFunction<?>) handler).handle(request);
		if (response == null) {
			return null;
		}
		List<HttpMessageConverter<?>> converters = request.messageConverters();
		return response.writeTo(servletRequest, servletResponse, () -> converters);
	}

}
