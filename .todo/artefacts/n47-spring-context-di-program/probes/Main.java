package demo;

import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

public class Main {

	public interface Greeter {
		String greet(String name);
	}

	public static class EnglishGreeter implements Greeter {
		public String greet(String name) {
			return "Hello, " + name + "!";
		}
	}

	public static class GreetingService {
		private final Greeter greeter;

		public GreetingService(Greeter greeter) {
			this.greeter = greeter;
		}

		public String welcome(String name) {
			return this.greeter.greet(name);
		}
	}

	@Configuration(proxyBeanMethods = false)
	public static class AppConfig {
		@Bean
		Greeter greeter() {
			return new EnglishGreeter();
		}

		@Bean
		GreetingService greetingService(Greeter greeter) {
			return new GreetingService(greeter);
		}
	}

	public static void main(String[] args) {
		try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(AppConfig.class)) {
			System.out.println(ctx.getBean(GreetingService.class).welcome("Spring"));
		}
	}
}
