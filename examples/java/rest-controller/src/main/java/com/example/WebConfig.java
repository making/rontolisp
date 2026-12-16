// The configuration @EnableWebMvc imports Spring MVC's into: the beans of a
// DispatcherServlet's strategies, which a WebMvcConfigurer customizes -- here the body
// converters, tiny-json's ahead of Spring's own. Its @Bean methods are not proxied
// (proxyBeanMethods = false): a proxy's class is defined where the program runs.
package com.example;

import am.ik.json.spring.TinyJsonHttpMessageConverter;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@EnableWebMvc
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.addCustomConverter(new TinyJsonHttpMessageConverter());
    }
}
