package com.example;

import org.apache.commons.logging.impl.Jdk14Logger;

import org.springframework.aot.hint.ExecutableMode;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.hint.TypeReference;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;
import org.springframework.web.servlet.mvc.annotation.ResponseStatusExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;
import org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver;
import org.springframework.web.servlet.support.SessionFlashMapManager;
import org.springframework.web.servlet.view.DefaultRequestToViewNameTranslator;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

// What the program looks up by a name it computes, declared where it is built, as a native
// image needs it: META-INF/spring/aot.factories lists this class, as Spring Framework's
// jars list their own. Spring's AOT engine reads it for WebMvcApplication (the rontolisp
// plugin's process-aot goal), the plugin's runtime-hints goal for Application; each writes
// the hints as the reachability metadata the wasm goal reads.
class ApplicationRuntimeHints implements RuntimeHintsRegistrar {

	@Override
	public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
		// Commons Logging's java.util.logging logger, the first of the names it tries
		hints.reflection()
			.registerType(Jdk14Logger.class,
					type -> type.withConstructor(TypeReference.listOf(String.class), ExecutableMode.INVOKE));
		// Where Application is reached: DispatcherServlet makes the defaults its
		// DispatcherServlet.properties names of each strategy the context has no bean of,
		// all but the handler mapping and the handler adapter; and Spring reads the
		// factories of META-INF/spring.factories.
		hints.reflection()
			.registerTypes(TypeReference.listOf(AcceptHeaderLocaleResolver.class,
					ExceptionHandlerExceptionResolver.class, ResponseStatusExceptionResolver.class,
					DefaultHandlerExceptionResolver.class, DefaultRequestToViewNameTranslator.class,
					InternalResourceViewResolver.class, SessionFlashMapManager.class),
					type -> type.onReachableType(Application.class));
		hints.resources()
			.registerPattern(resource -> resource.includes(TypeReference.of(Application.class),
					"org/springframework/web/servlet/DispatcherServlet.properties", "META-INF/spring.factories"));
	}

}
