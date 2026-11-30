package com.example.spring;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// Two beans, the second taking the first as its method's parameter. proxyBeanMethods =
// false: Spring calls the methods as they are, where it would otherwise make a subclass
// of this class with CGLIB.
@Configuration(proxyBeanMethods = false)
public class AppConfig {

	@Bean
	Greeter greeter() {
		return new EnglishGreeter();
	}

	@Bean
	GreetingService greetingService(Greeter greeter) {
		return new GreetingService(greeter);
	}

}
