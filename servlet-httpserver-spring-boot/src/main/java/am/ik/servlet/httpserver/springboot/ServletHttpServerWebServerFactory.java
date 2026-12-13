package am.ik.servlet.httpserver.springboot;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;

import am.ik.servlet.httpserver.ServletHttpServer;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import org.springframework.boot.web.error.ErrorPage;
import org.springframework.boot.web.server.AbstractConfigurableWebServerFactory;
import org.springframework.boot.web.server.Compression;
import org.springframework.boot.web.server.Cookie.SameSite;
import org.springframework.boot.web.server.Http2;
import org.springframework.boot.web.server.Ssl;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.WebServerException;
import org.springframework.boot.web.server.servlet.ConfigurableServletWebServerFactory;
import org.springframework.boot.web.server.servlet.ServletContextInitializers;
import org.springframework.boot.web.server.servlet.ServletWebServerSettings;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;

/**
 * Spring Boot's servlet web server over {@link ServletHttpServer}, in the place of
 * Tomcat's or Jetty's factory. It takes the address, the port, the context path, the
 * error pages, the session's timeout and cookie and the context's parameters; what it has
 * no way to serve (TLS, HTTP/2, compression and the rest of {@code refuseWhatIsNotThere})
 * is refused where it is set, never ignored. Every servlet is loaded where the server
 * starts, one with no number to be loaded by after the others. A graceful shutdown is an
 * immediate one. The container's log is the logger's of
 * {@link ServletHttpServerWebServer}.
 */
public class ServletHttpServerWebServerFactory extends AbstractConfigurableWebServerFactory
		implements ConfigurableServletWebServerFactory {

	private static final Log logger = LogFactory.getLog(ServletHttpServerWebServer.class);

	private final ServletWebServerSettings settings = new ServletWebServerSettings();

	/** A factory of a server on Spring Boot's default port. */
	public ServletHttpServerWebServerFactory() {
	}

	/**
	 * A factory of a server on a port.
	 * @param port the port, 0 for a free one
	 */
	public ServletHttpServerWebServerFactory(int port) {
		super(port);
	}

	@Override
	public ServletWebServerSettings getSettings() {
		return this.settings;
	}

	@Override
	public WebServer getWebServer(ServletContextInitializer... initializers) {
		refuseWhatIsNotThere();
		int port = getPort();
		InetAddress address = getAddress();
		InetSocketAddress bind = (address != null) ? new InetSocketAddress(address, Math.max(port, 0))
				: new InetSocketAddress(Math.max(port, 0));
		String contextPath = getContextPath();
		ServletContextInitializers merged = ServletContextInitializers.from(this.settings, initializers);
		ServletHttpServer.Builder builder = ServletHttpServer.builder()
			.address(bind)
			.contextPath(contextPath)
			.log(ServletHttpServerWebServerFactory::log)
			.onStartup((servletContext) -> initialize(servletContext, merged));
		for (ErrorPage page : getErrorPages()) {
			Class<? extends Throwable> exception = page.getException();
			HttpStatus status = page.getStatus();
			if (exception != null) {
				builder.errorPage(exception, page.getPath());
			}
			else if (status != null) {
				builder.errorPage(status.value(), page.getPath());
			}
			else {
				builder.errorPage(page.getPath());
			}
		}
		try {
			// The context and the filters are initialized here. The servlets are loaded
			// and served by the web server's start, which Spring Boot calls once its
			// beans are made, as it has Tomcat and Jetty load them there: every servlet,
			// so that no first request waits for the DispatcherServlet's initialization
			// and a program started where it is compiled holds it.
			return new ServletHttpServerWebServer(builder.build().prepare().loadEveryServlet(), port, contextPath);
		}
		catch (ServletException ex) {
			throw new WebServerException("Unable to start servlet-httpserver", ex);
		}
	}

	private void initialize(ServletContext servletContext, ServletContextInitializers initializers) {
		Duration timeout = this.settings.getSession().getTimeout();
		// in minutes, at least one; none or not positive: a session never times out
		servletContext.setSessionTimeout((timeout == null || timeout.isZero() || timeout.isNegative()) ? 0
				: (int) Math.max(timeout.toMinutes(), 1));
		SameSite sameSite = this.settings.getSession().getCookie().getSameSite();
		if (sameSite != null && sameSite.attributeValue() != null) {
			servletContext.getSessionCookieConfig().setAttribute("SameSite", sameSite.attributeValue());
		}
		try {
			for (ServletContextInitializer initializer : initializers) {
				initializer.onStartup(servletContext);
			}
		}
		catch (ServletException ex) {
			throw new WebServerException("Unable to start servlet-httpserver", ex);
		}
	}

	/**
	 * The container's log and {@code ServletContext.log}, as a servlet container's are.
	 */
	private static void log(String message, @Nullable Throwable thrown) {
		if (thrown != null) {
			logger.error(message, thrown);
		}
		else {
			logger.info(message);
		}
	}

	private void refuseWhatIsNotThere() {
		refuse(Ssl.isEnabled(getSsl()), "TLS (server.ssl)");
		Http2 http2 = getHttp2();
		refuse(http2 != null && http2.isEnabled(), "HTTP/2 (server.http2.enabled)");
		Compression compression = getCompression();
		refuse(compression != null && compression.getEnabled(), "compression (server.compression.enabled)");
		refuse(StringUtils.hasText(getServerHeader()), "a Server header (server.server-header)");
		refuse(this.settings.getSession().isPersistent(),
				"sessions kept over a restart (server.servlet.session.persistent)");
		refuse(!this.settings.getCookieSameSiteSuppliers().isEmpty(),
				"a SameSite attribute by a CookieSameSiteSupplier");
		refuse(this.settings.getDocumentRoot() != null, "a document root");
		refuse(this.settings.isRegisterDefaultServlet(),
				"the default servlet asked for (server.servlet.register-default-servlet)");
		refuse(!this.settings.getWebListenerClassNames().isEmpty(),
				"listeners by their class names (@ServletComponentScan)");
		refuse(!this.settings.getLocaleCharsetMappings().isEmpty(),
				"charsets of locales (server.servlet.encoding.mapping)");
	}

	private static void refuse(boolean set, String what) {
		if (set) {
			throw new WebServerException("servlet-httpserver does not support " + what, null);
		}
	}

}
