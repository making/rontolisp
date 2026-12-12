// The same controller under the configuration a Spring MVC application without Spring Boot
// writes: the main class is the configuration, whose component scan finds the controller
// and the @EnableWebMvc configuration. Built for wasm, the program starts from what
// Spring's AOT engine generated where it was built (the plugin's process-aot goal), as
// a native image does; on a JDK it does so under -Dspring.aot.enabled=true.
package com.example;

import java.util.Optional;

import am.ik.servlet.httpserver.ServletHttpServer;

import org.springframework.aot.AotDetector;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.aot.AotApplicationContextInitializer;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;

@Configuration(proxyBeanMethods = false)
@ComponentScan
public class WebMvcApplication {

    public static void main(String[] args) throws Exception {
        int port = Optional.ofNullable(System.getenv("PORT")).map(Integer::parseInt).orElse(8080);
        GenericWebApplicationContext context = new GenericWebApplicationContext();
        if (AotDetector.useGeneratedArtifacts()) {
            AotApplicationContextInitializer
                .forInitializerClasses(WebMvcApplication.class.getName() + "__ApplicationContextInitializer")
                .initialize(context);
        }
        else {
            new AnnotatedBeanDefinitionReader(context).register(WebMvcApplication.class);
        }
        ServletHttpServer server = ServletHttpServer.builder()
            .port(port)
            .servlet("dispatcherServlet", new DispatcherServlet(context),
                    servlet -> servlet.urlPatterns("/").loadOnStartup(1))
            .start();
        System.out.println("Listening on http://localhost:" + server.port() + "/");
    }
}
