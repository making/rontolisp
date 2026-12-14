/*
 * Third-party: this class has the name of a class of Spring Framework 7.1 (Apache-2.0),
 * Copyright 2002-present the original author or authors, and stands for it. Changed:
 * written for this module with none of the original's code; it dispatches to handler
 * functions alone, through the adapters and exception resolvers of its context or, where
 * the context has none, the original's defaults for handler functions.
 * Notice: THIRD-PARTY-NOTICES.txt, "Spring Framework".
 */
package org.springframework.web.servlet;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.support.HandlerFunctionAdapter;
import org.springframework.web.servlet.function.support.RouterFunctionMapping;
import org.springframework.web.servlet.mvc.annotation.ResponseStatusExceptionResolver;
import org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver;

/**
 * The servlet in front of the handler functions of a context: a request goes to the
 * handler the context's mappings find for it, which the first of the context's adapters
 * supporting it runs, and an exception goes to the context's exception resolvers. The
 * mappings are the context's {@link HandlerMapping}s, in the order they were registered;
 * a context with none is given one over its {@link RouterFunction}s. A context with no
 * {@link HandlerAdapter} is given a {@link HandlerFunctionAdapter}, one with no
 * {@link HandlerExceptionResolver} a {@link ResponseStatusExceptionResolver} and a
 * {@link DefaultHandlerExceptionResolver}.
 */
public class DispatcherServlet extends HttpServlet {

	private static final long serialVersionUID = 1L;

	/** The name a context's handler mapping is registered under. */
	public static final String HANDLER_MAPPING_BEAN_NAME = "handlerMapping";

	/** The name a context's handler adapter is registered under. */
	public static final String HANDLER_ADAPTER_BEAN_NAME = "handlerAdapter";

	private final transient WebApplicationContext webApplicationContext;

	private transient @Nullable List<HandlerMapping> handlerMappings;

	private transient @Nullable List<HandlerAdapter> handlerAdapters;

	private transient @Nullable List<HandlerExceptionResolver> handlerExceptionResolvers;

	public DispatcherServlet(WebApplicationContext webApplicationContext) {
		this.webApplicationContext = webApplicationContext;
	}

	public WebApplicationContext getWebApplicationContext() {
		return this.webApplicationContext;
	}

	@Override
	public void init() throws ServletException {
		if (this.webApplicationContext instanceof StaticWebApplicationContext context
				&& context.getServletContext() == null) {
			context.setServletContext(getServletContext());
		}
		List<HandlerMapping> mappings = new ArrayList<>(
				this.webApplicationContext.getBeansOfType(HandlerMapping.class).values());
		if (mappings.isEmpty()) {
			RouterFunction<?> routes = null;
			for (Map.Entry<String, RouterFunction> bean : this.webApplicationContext
				.getBeansOfType(RouterFunction.class)
				.entrySet()) {
				routes = (routes == null) ? bean.getValue() : routes.andOther(bean.getValue());
			}
			mappings.add((routes != null) ? new RouterFunctionMapping(routes) : new RouterFunctionMapping());
		}
		this.handlerMappings = mappings;
		List<HandlerAdapter> adapters = new ArrayList<>(
				this.webApplicationContext.getBeansOfType(HandlerAdapter.class).values());
		if (adapters.isEmpty()) {
			adapters.add(new HandlerFunctionAdapter());
		}
		this.handlerAdapters = adapters;
		List<HandlerExceptionResolver> resolvers = new ArrayList<>(
				this.webApplicationContext.getBeansOfType(HandlerExceptionResolver.class).values());
		if (resolvers.isEmpty()) {
			resolvers.add(new ResponseStatusExceptionResolver());
			resolvers.add(new DefaultHandlerExceptionResolver());
		}
		this.handlerExceptionResolvers = resolvers;
	}

	/** Every method goes to the handler functions: a route says which it is for. */
	@Override
	protected void service(HttpServletRequest request, HttpServletResponse response)
			throws ServletException, IOException {
		Object handler = null;
		try {
			if (this.handlerMappings != null) {
				for (HandlerMapping mapping : this.handlerMappings) {
					HandlerExecutionChain chain = mapping.getHandler(request);
					if (chain != null) {
						handler = chain.getHandler();
						break;
					}
				}
			}
			if (handler == null) {
				response.sendError(HttpServletResponse.SC_NOT_FOUND,
						"No endpoint " + request.getMethod() + " " + request.getRequestURI() + ".");
				return;
			}
			if (handlerAdapter(handler).handle(request, response, handler) != null) {
				throw new ServletException("webmvc-fn-lite renders no view");
			}
		}
		catch (Exception ex) {
			if (this.handlerExceptionResolvers != null) {
				for (HandlerExceptionResolver resolver : this.handlerExceptionResolvers) {
					if (resolver.resolveException(request, response, handler, ex) != null) {
						return;
					}
				}
			}
			if (ex instanceof ServletException servletException) {
				throw servletException;
			}
			if (ex instanceof IOException ioException) {
				throw ioException;
			}
			throw new ServletException("Request processing failed: " + ex, ex);
		}
	}

	private HandlerAdapter handlerAdapter(Object handler) throws ServletException {
		if (this.handlerAdapters != null) {
			for (HandlerAdapter adapter : this.handlerAdapters) {
				if (adapter.supports(handler)) {
					return adapter;
				}
			}
		}
		throw new ServletException(
				"No adapter for handler [" + handler + "]: webmvc-fn-lite dispatches to handler functions alone");
	}

}
