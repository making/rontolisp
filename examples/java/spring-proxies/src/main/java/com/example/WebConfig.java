// The configuration @EnableWebMvc imports Spring MVC's into: the beans of a
// DispatcherServlet's strategies, which a WebMvcConfigurer customizes -- here the body
// converters, tiny-json's ahead of Spring's own. The converter is a bean of its own, which
// configureMessageConverters asks its @Bean method for: the configuration's @Bean methods
// are proxied, as a @Configuration's are unless it says proxyBeanMethods = false, so the
// call answers the bean and makes no second converter. Built for wasm, the proxy's class
// is the one Spring's AOT engine wrote where the program was built (process-aot).
//
// The beans below are proxied classes with no interface, one for each way Spring AOP makes
// a class-based proxy: a scoped proxy's prototype target (ScopedProxyFactoryBean), a bean
// injected through a @Lazy parameter (ContextAnnotationAutowireCandidateResolver's lazy
// resolution proxy), and a ProxyFactoryBean with an advice (CglibAopProxy). Their CGLIB
// proxy classes -- each a Factory of its own callbacks -- are the ones the AOT engine
// wrote, too.
package com.example;

import am.ik.json.spring.TinyJsonHttpMessageConverter;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.framework.ProxyFactoryBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableWebMvc
public class WebConfig implements WebMvcConfigurer {

    // a scoped proxy's target class: the bean of 'greeter' is a proxy of this class
    public static class Greeter {

        public String greet() {
            return "hello";
        }

    }

    // the class type of a @Lazy parameter: Spring proxies it lazily, with no interface
    public static class Service {

        public String name() {
            return "lazy";
        }

    }

    public static class Helper {

        private final Service service;

        public Helper(@Lazy Service service) {
            this.service = service;
        }

        public String describe() {
            return this.service.name();
        }

    }

    // an advised class with no interface: ProxyFactoryBean makes a CGLIB proxy of it
    public static class Speaker {

        public String speak() {
            return "hello";
        }

    }

    public static class SpeakerInterceptor implements MethodInterceptor {

        @Override
        public Object invoke(MethodInvocation invocation) throws Throwable {
            return "advised:" + invocation.proceed();
        }

    }

    @Bean
    public TinyJsonHttpMessageConverter jsonConverter() {
        return new TinyJsonHttpMessageConverter();
    }

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.addCustomConverter(jsonConverter());
    }

    @Bean
    @Scope(scopeName = "prototype", proxyMode = ScopedProxyMode.TARGET_CLASS)
    public Greeter greeter() {
        return new Greeter();
    }

    @Bean
    public Service service() {
        return new Service();
    }

    @Bean
    public Helper helper(@Lazy Service service) {
        return new Helper(service);
    }

    @Bean
    public SpeakerInterceptor speakerInterceptor() {
        return new SpeakerInterceptor();
    }

    @Bean
    public ProxyFactoryBean speakerProxy(SpeakerInterceptor speakerInterceptor) {
        ProxyFactoryBean factory = new ProxyFactoryBean();
        factory.setTarget(new Speaker());
        factory.addAdvice(speakerInterceptor);
        return factory;
    }

    // The proxy that factory bean makes. In AOT mode a bean definition of a FactoryBean
    // keeps the FactoryBean's own type (ProxyFactoryBean) where the type of its object is
    // asked for, so the Speaker bean injected by type is this one.
    @Bean
    @Primary
    public Speaker speaker(ProxyFactoryBean speakerProxy) throws Exception {
        return (Speaker) speakerProxy.getObject();
    }

}
