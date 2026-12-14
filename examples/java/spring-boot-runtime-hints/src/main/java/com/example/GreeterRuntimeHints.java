// What GreetingController looks up by a name it computes, declared as Spring's runtime
// hints: Spring Boot's process-aot runs this registrar, which @ImportRuntimeHints names, on
// the JDK where the application is built and writes its hints as the reachability metadata
// GraalVM's native-image and rontolisp read.
package com.example;

import java.util.List;

import com.example.greeters.English;
import com.example.greeters.Japanese;

import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;

class GreeterRuntimeHints implements RuntimeHintsRegistrar {

    @Override
    public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
        for (Class<?> greeter : List.of(English.class, Japanese.class)) {
            hints.reflection().registerType(greeter, MemberCategory.INVOKE_DECLARED_CONSTRUCTORS);
        }
    }

}
