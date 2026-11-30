package com.example.spring;

import org.springframework.context.annotation.AnnotationConfigApplicationContext;

public class Application {

	public static void main(String[] args) {
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(AppConfig.class)) {
			System.out.println(context.getBean(GreetingService.class).welcome("Spring"));
		}
	}

}
