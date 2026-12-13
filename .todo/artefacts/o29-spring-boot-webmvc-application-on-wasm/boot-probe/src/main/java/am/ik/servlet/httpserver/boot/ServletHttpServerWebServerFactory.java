package am.ik.servlet.httpserver.boot;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;

import am.ik.servlet.httpserver.ServletHttpServer;
import jakarta.servlet.ServletException;

import org.springframework.boot.web.server.AbstractConfigurableWebServerFactory;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.WebServerException;
import org.springframework.boot.web.server.servlet.ConfigurableServletWebServerFactory;
import org.springframework.boot.web.server.servlet.ServletContextInitializers;
import org.springframework.boot.web.server.servlet.ServletWebServerSettings;
import org.springframework.boot.web.servlet.ServletContextInitializer;

// Probe: Spring Boot's servlet web server over servlet-httpserver, started where it is made.
public class ServletHttpServerWebServerFactory extends AbstractConfigurableWebServerFactory
        implements ConfigurableServletWebServerFactory {

    private final ServletWebServerSettings settings = new ServletWebServerSettings();

    @Override
    public ServletWebServerSettings getSettings() {
        return this.settings;
    }

    @Override
    public WebServer getWebServer(ServletContextInitializer... initializers) {
        InetAddress address = getAddress();
        InetSocketAddress bind = (address != null) ? new InetSocketAddress(address, getPort())
                : new InetSocketAddress(getPort());
        ServletContextInitializers merged = ServletContextInitializers.from(this.settings, initializers);
        ServletHttpServer.Builder builder = ServletHttpServer.builder()
            .address(bind)
            .contextPath(getContextPath())
            .onStartup((servletContext) -> {
                try {
                    for (ServletContextInitializer initializer : merged) {
                        initializer.onStartup(servletContext);
                    }
                }
                catch (ServletException ex) {
                    throw new WebServerException("the servlet context failed to initialize", ex);
                }
            });
        try {
            ServletHttpServer server = builder.start();
            return new WebServer() {
                @Override
                public void start() {
                }

                @Override
                public void stop() {
                    server.stop();
                }

                @Override
                public int getPort() {
                    return server.port();
                }
            };
        }
        catch (IOException | ServletException ex) {
            throw new WebServerException("servlet-httpserver failed to start", ex);
        }
    }

}
