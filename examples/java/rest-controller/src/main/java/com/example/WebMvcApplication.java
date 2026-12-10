// The same controller under the configuration most Spring MVC applications without Spring
// Boot write: an annotation-config context given the @EnableWebMvc configuration and the
// controller by their classes, no component scanning.
package com.example;

import java.util.Optional;

import am.ik.servlet.httpserver.ServletHttpServer;

import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;

public class WebMvcApplication {

    public static void main(String[] args) throws Exception {
        int port = Optional.ofNullable(System.getenv("PORT")).map(Integer::parseInt).orElse(8080);
        AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext();
        context.register(WebConfig.class, HelloController.class);
        ServletHttpServer server = ServletHttpServer.builder()
            .port(port)
            .servlet("dispatcherServlet", new DispatcherServlet(context),
                    servlet -> servlet.urlPatterns("/").loadOnStartup(1))
            .start();
        System.out.println("Listening on http://localhost:" + server.port() + "/");
    }
}
