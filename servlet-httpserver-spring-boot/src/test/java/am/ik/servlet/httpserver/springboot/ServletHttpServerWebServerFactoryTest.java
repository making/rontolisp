package am.ik.servlet.httpserver.springboot;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import am.ik.servlet.httpserver.springboot.app.HelloApplication;
import org.junit.jupiter.api.Test;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.PortInUseException;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.WebServerException;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServletHttpServerWebServerFactoryTest {

	private static final HttpClient client = HttpClient.newHttpClient();

	private static ConfigurableApplicationContext run(String... arguments) {
		SpringApplication application = new SpringApplication(HelloApplication.class);
		String[] all = new String[arguments.length + 1];
		all[0] = "--spring.main.banner-mode=off";
		System.arraycopy(arguments, 0, all, 1, arguments.length);
		return application.run(all);
	}

	private static WebServer webServer(ConfigurableApplicationContext context) {
		WebServer server = ((WebServerApplicationContext) context).getWebServer();
		assertThat(server).isNotNull();
		return server;
	}

	private static HttpResponse<String> ask(int port, String method, String path, String... fields)
			throws IOException, InterruptedException {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
			.method(method, HttpRequest.BodyPublishers.noBody());
		for (int i = 0; i < fields.length; i += 2) {
			request.header(fields[i], fields[i + 1]);
		}
		return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}

	/** A response's status, type and body, without the times an error's body tells. */
	private static String answer(ConfigurableApplicationContext context, String method, String path, String accept)
			throws IOException, InterruptedException {
		HttpResponse<String> response = ask(webServer(context).getPort(), method, path, "Accept", accept);
		String body = response.body()
			.replaceAll("\"timestamp\":\"[^\"]*\"", "\"timestamp\":\"..\"")
			.replaceAll("<div id='created'>[^<]*</div>", "<div id='created'>..</div>");
		return response.statusCode() + " " + response.headers().firstValue("Content-Type").orElse("-") + " " + body;
	}

	@Test
	void anApplicationAnswersAsItDoesOnTomcat() throws Exception {
		try (ConfigurableApplicationContext here = run("--server.port=0");
				ConfigurableApplicationContext tomcat = run("--server.port=0",
						"--spring.autoconfigure.exclude=" + ServletHttpServerAutoConfiguration.class.getName())) {
			// With both servers on the class path this one's auto-configuration is the
			// first to define the factory.
			assertThat(webServer(here)).isInstanceOf(ServletHttpServerWebServer.class);
			assertThat(webServer(tomcat).getClass().getSimpleName()).isEqualTo("TomcatWebServer");
			assertThat(answer(here, "GET", "/hello/Spring?greeting=Hi", "*/*"))
				.isEqualTo("200 text/plain;charset=UTF-8 Hi, Spring!");
			// A path nothing maps, a handler that throws and a method not allowed are
			// answered by Spring Boot's error controller through the error page the
			// factory was given.
			assertThat(answer(here, "GET", "/nope", "application/json")).isEqualTo(
					"404 application/json {\"timestamp\":\"..\",\"status\":404,\"error\":\"Not Found\",\"path\":\"/nope\"}");
			// A servlet loaded on startup is initialized where the server starts, the
			// beans it may ask for made: not where the server is made, the context
			// half refreshed.
			assertThat(answer(here, "GET", "/life", "*/*"))
				.isEqualTo("200 text/plain;charset=ISO-8859-1 the singletons made, the servlet initialized");
			for (List<String> asked : List.of(List.of("GET", "/", "*/*"),
					List.of("GET", "/hello/Spring?greeting=Hi", "*/*"), List.of("GET", "/nope", "application/json"),
					List.of("GET", "/nope", "text/html"), List.of("GET", "/fail", "application/json"),
					List.of("POST", "/hello/Spring", "application/json"), List.of("GET", "/count", "*/*"),
					List.of("GET", "/life", "*/*"))) {
				assertThat(answer(here, asked.get(0), asked.get(1), asked.get(2))).as(asked.toString())
					.isEqualTo(answer(tomcat, asked.get(0), asked.get(1), asked.get(2)));
			}
		}
	}

	@Test
	void theServerTakesItsPropertiesAndRefusesWhatItCannotServe() throws Exception {
		int port;
		try (ConfigurableApplicationContext context = run("--server.port=0", "--server.address=127.0.0.1",
				"--server.servlet.context-path=/app", "--server.servlet.session.timeout=150s",
				"--server.servlet.session.cookie.name=SID", "--server.servlet.session.cookie.same-site=strict")) {
			port = webServer(context).getPort();
			// Every servlet is loaded where the server starts, one with no number to be
			// loaded by too: the first request finds the DispatcherServlet initialized.
			assertThat(context.getBean(DispatcherServlet.class).getHandlerMappings()).isNotEmpty();
			HttpResponse<String> first = ask(port, "GET", "/app/count");
			// a timeout is whole minutes, as on Tomcat
			assertThat(first.body()).isEqualTo("1 of 120 s");
			String cookie = first.headers().firstValue("Set-Cookie").orElseThrow();
			assertThat(cookie).startsWith("SID=").contains("SameSite=Strict");
			assertThat(ask(port, "GET", "/app/count", "Cookie", cookie.substring(0, cookie.indexOf(';'))).body())
				.isEqualTo("2 of 120 s");
			assertThat(ask(port, "GET", "/count").statusCode()).isEqualTo(404);
			// The port is this server's: another application fails to start, told the
			// port, and this one goes on.
			assertThatThrownBy(() -> run("--server.port=" + port, "--server.address=127.0.0.1"))
				.hasCauseInstanceOf(PortInUseException.class)
				.cause()
				.hasMessage("Port " + port + " is already in use");
			assertThat(ask(port, "GET", "/app/").body()).isEqualTo("Hello World!");
		}
		// The context closed, the server is stopped and the port free.
		try (ConfigurableApplicationContext again = run("--server.port=" + port, "--server.address=127.0.0.1")) {
			assertThat(ask(port, "GET", "/").body()).isEqualTo("Hello World!");
		}
		// What the server has no way to serve is refused where it is set.
		assertThatThrownBy(() -> run("--server.port=0", "--server.compression.enabled=true"))
			.hasCauseInstanceOf(WebServerException.class)
			.cause()
			.hasMessage("servlet-httpserver does not support compression (server.compression.enabled)");
	}

}
