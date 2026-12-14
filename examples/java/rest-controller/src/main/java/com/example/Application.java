// The bootstrap of a Spring MVC application of annotated controllers on servlet-httpserver,
// with no Spring Boot and no @EnableWebMvc: a DispatcherServlet over a context holding the
// controller, the handler mapping that finds its @RequestMapping methods and the handler
// adapter that calls them, given the converters of the bodies.
package com.example;

import java.util.List;
import java.util.Optional;

import am.ik.json.spring.TinyJsonHttpMessageConverter;
import am.ik.servlet.httpserver.ServletHttpServer;

import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.HandlerAdapter;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

public class Application {

    public static void main(String[] args) throws Exception {
        int port = Optional.ofNullable(System.getenv("PORT")).map(Integer::parseInt).orElse(8080);
        ServletHttpServer server = ServletHttpServer.builder()
            .port(port)
            .servlet("dispatcherServlet", new DispatcherServlet(applicationContext()),
                    servlet -> servlet.urlPatterns("/").loadOnStartup(1))
            .start();
        System.out.println("Listening on http://localhost:" + server.port() + "/");
    }

    // The beans DispatcherServlet looks for by type; the strategies it finds none of are
    // its defaults (DispatcherServlet.properties), as without @EnableWebMvc.
    static StaticWebApplicationContext applicationContext() {
        StaticWebApplicationContext context = new StaticWebApplicationContext();
        context.registerBean("helloController", HelloController.class, HelloController::new);
        context.registerBean(DispatcherServlet.HANDLER_MAPPING_BEAN_NAME, HandlerMapping.class,
                RequestMappingHandlerMapping::new);
        context.registerBean("requestMappingHandlerAdapter", HandlerAdapter.class, () -> {
            RequestMappingHandlerAdapter adapter = new RequestMappingHandlerAdapter();
            adapter.setMessageConverters(List.of(new StringHttpMessageConverter(),
                    new ByteArrayHttpMessageConverter(), new TinyJsonHttpMessageConverter()));
            return adapter;
        });
        return context;
    }
}
