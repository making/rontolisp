package am.ik.servlet.httpserver.springboot.app;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The application the tests start: a controller, a failure, a session and a servlet
 * loaded on startup that tells when.
 */
@SpringBootApplication(proxyBeanMethods = false)
public class HelloApplication {

	@Bean
	Life life() {
		return new Life();
	}

	@Bean
	ServletRegistrationBean<HttpServlet> lifeServlet(Life life) {
		ServletRegistrationBean<HttpServlet> registration = new ServletRegistrationBean<>(new HttpServlet() {
			@Override
			public void init() {
				life.seen.add("the servlet initialized");
			}

			@Override
			protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
				response.setContentType("text/plain");
				response.getWriter().print(String.join(", ", life.seen));
			}
		}, "/life");
		registration.setLoadOnStartup(1);
		return registration;
	}

	/** What the application saw of its start, in order. */
	static class Life implements SmartInitializingSingleton {

		final List<String> seen = new CopyOnWriteArrayList<>();

		@Override
		public void afterSingletonsInstantiated() {
			this.seen.add("the singletons made");
		}

	}

	@RestController
	static class HelloController {

		@GetMapping("/")
		String hello() {
			return "Hello World!";
		}

		@GetMapping("/hello/{name}")
		String hello(@PathVariable String name, @RequestParam(defaultValue = "Hello") String greeting) {
			return greeting + ", " + name + "!";
		}

		@GetMapping("/fail")
		String fail() {
			throw new IllegalStateException("failed");
		}

		@GetMapping("/count")
		String count(HttpSession session) {
			Integer count = (Integer) session.getAttribute("count");
			int next = (count != null) ? count + 1 : 1;
			session.setAttribute("count", next);
			return next + " of " + session.getMaxInactiveInterval() + " s";
		}

	}

}
