package com.example;

import java.util.List;

import org.apache.commons.logging.impl.Jdk14Logger;

import org.springframework.aot.hint.ExecutableMode;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.hint.TypeReference;
import org.springframework.web.servlet.function.support.HandlerFunctionAdapter;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;
import org.springframework.web.servlet.mvc.HttpRequestHandlerAdapter;
import org.springframework.web.servlet.mvc.SimpleControllerHandlerAdapter;
import org.springframework.web.servlet.mvc.annotation.ResponseStatusExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver;
import org.springframework.web.servlet.support.SessionFlashMapManager;
import org.springframework.web.servlet.view.DefaultRequestToViewNameTranslator;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

// What the program looks up by a name it computes on Spring Framework (the spring profile,
// whose src/spring holds this class), declared where it is built, as a native image needs
// it: src/spring/resources/META-INF/spring/aot.factories lists this class, as Spring
// Framework's jars list their own, and the rontolisp plugin's runtime-hints goal writes its
// hints as the reachability metadata the wasm goal reads. webmvc-fn-lite needs none.
class ApplicationRuntimeHints implements RuntimeHintsRegistrar {

	@Override
	public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
		// Commons Logging's java.util.logging logger, the first of the names it tries
		hints.reflection()
			.registerType(Jdk14Logger.class,
					type -> type.withConstructor(TypeReference.listOf(String.class), ExecutableMode.INVOKE));
		// DispatcherServlet makes the defaults its DispatcherServlet.properties names of each
		// strategy the context has no bean of, all but the handler mapping; and Spring reads
		// the factories of META-INF/spring.factories.
		for (Class<?> strategy : List.of(AcceptHeaderLocaleResolver.class, HttpRequestHandlerAdapter.class,
				SimpleControllerHandlerAdapter.class, RequestMappingHandlerAdapter.class,
				HandlerFunctionAdapter.class, ExceptionHandlerExceptionResolver.class,
				ResponseStatusExceptionResolver.class, DefaultHandlerExceptionResolver.class,
				DefaultRequestToViewNameTranslator.class, InternalResourceViewResolver.class,
				SessionFlashMapManager.class)) {
			hints.reflection().registerType(strategy);
		}
		hints.resources()
			.registerPattern("org/springframework/web/servlet/DispatcherServlet.properties")
			.registerPattern("META-INF/spring.factories");
	}

}
