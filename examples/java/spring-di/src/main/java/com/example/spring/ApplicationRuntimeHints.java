package com.example.spring;

import org.apache.commons.logging.impl.Jdk14Logger;

import org.springframework.aot.hint.ExecutableMode;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.hint.TypeReference;

// What the program looks up by a name it computes, declared where it is built, as a native
// image needs it: META-INF/spring/aot.factories lists this class, as Spring Framework's
// jars list their own, and the rontolisp plugin's runtime-hints goal writes its hints as
// the reachability metadata the wasm goal reads.
class ApplicationRuntimeHints implements RuntimeHintsRegistrar {

	@Override
	public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
		// Commons Logging's java.util.logging logger, the first of the names it tries
		hints.reflection()
			.registerType(Jdk14Logger.class,
					type -> type.withConstructor(TypeReference.listOf(String.class), ExecutableMode.INVOKE));
		// the files Spring and Commons Logging look for
		hints.resources()
			.registerPattern("META-INF/services/org.apache.commons.logging.LogFactory")
			.registerPattern("META-INF/spring.components")
			.registerPattern("META-INF/spring.factories")
			.registerPattern("commons-logging.properties")
			.registerPattern("spring.properties");
	}

}
