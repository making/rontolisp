// The configuration @EnableWebMvc imports Spring MVC's into: the beans of a
// DispatcherServlet's strategies, which a WebMvcConfigurer customizes -- here the body
// converters, tiny-json's ahead of Spring's own. The converter is a bean of its own, which
// configureMessageConverters asks its @Bean method for: the configuration's @Bean methods
// are proxied, as a @Configuration's are unless it says proxyBeanMethods = false, so the
// call answers the bean and makes no second converter. Built for wasm, the proxy's class
// is the one Spring's AOT engine wrote where the program was built (process-aot).
package com.example;

import am.ik.json.spring.TinyJsonHttpMessageConverter;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableWebMvc
public class WebConfig implements WebMvcConfigurer {

    @Bean
    public TinyJsonHttpMessageConverter jsonConverter() {
        return new TinyJsonHttpMessageConverter();
    }

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.addCustomConverter(jsonConverter());
    }
}
