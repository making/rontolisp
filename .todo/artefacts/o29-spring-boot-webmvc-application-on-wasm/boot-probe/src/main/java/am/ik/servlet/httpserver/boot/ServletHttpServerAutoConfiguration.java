package am.ik.servlet.httpserver.boot;

import am.ik.servlet.httpserver.ServletHttpServer;
import jakarta.servlet.ServletRequest;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.autoconfigure.condition.SearchStrategy;
import org.springframework.boot.web.server.autoconfigure.servlet.ServletWebServerConfiguration;
import org.springframework.boot.web.server.servlet.ServletWebServerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

@AutoConfiguration
@ConditionalOnClass({ ServletRequest.class, ServletHttpServer.class })
@ConditionalOnWebApplication(type = Type.SERVLET)
@Import(ServletWebServerConfiguration.class)
public final class ServletHttpServerAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(value = ServletWebServerFactory.class, search = SearchStrategy.CURRENT)
    ServletHttpServerWebServerFactory servletHttpServerWebServerFactory() {
        return new ServletHttpServerWebServerFactory();
    }

}
