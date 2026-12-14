import java.util.Optional;

import am.ik.servlet.httpserver.ServletHttpServer;

import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.HandlerAdapter;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;
import org.springframework.web.servlet.function.support.HandlerFunctionAdapter;
import org.springframework.web.servlet.function.support.RouterFunctionMapping;
import org.springframework.web.servlet.mvc.annotation.ResponseStatusExceptionResolver;
import org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver;

void main() throws Exception {
    int port = Optional.ofNullable(System.getenv("PORT")).map(Integer::parseInt).orElse(8080);
    RouterFunction<ServerResponse> routes = RouterFunctions.route()
        .GET("/", request -> ServerResponse.ok().body("Hello World!"))
        .build();
    // The beans of Spring MVC's functional endpoints: with a handler adapter and exception
    // resolvers of its own, DispatcherServlet makes none of its defaults for annotated
    // controllers.
    StaticWebApplicationContext context = new StaticWebApplicationContext();
    context.registerBean(DispatcherServlet.HANDLER_MAPPING_BEAN_NAME, HandlerMapping.class,
            () -> new RouterFunctionMapping(routes));
    context.registerBean(DispatcherServlet.HANDLER_ADAPTER_BEAN_NAME, HandlerAdapter.class,
            HandlerFunctionAdapter::new);
    context.registerBean("responseStatusExceptionResolver", HandlerExceptionResolver.class,
            ResponseStatusExceptionResolver::new);
    context.registerBean("defaultHandlerExceptionResolver", HandlerExceptionResolver.class,
            DefaultHandlerExceptionResolver::new);
    ServletHttpServer server = ServletHttpServer.builder()
        .port(port)
        .servlet("dispatcherServlet", new DispatcherServlet(context),
                servlet -> servlet.urlPatterns("/").loadOnStartup(1))
        .start();
    IO.println("Listening on http://localhost:" + server.port() + "/");
}
