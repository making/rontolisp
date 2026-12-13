package am.ik.servlet.httpserver.springboot;

import java.io.IOException;

import am.ik.servlet.httpserver.ServletHttpServer;
import jakarta.servlet.ServletException;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import org.springframework.boot.web.server.PortInUseException;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.WebServerException;

/**
 * A {@link WebServer} over a {@link ServletHttpServer}: the context and the filters are
 * initialized when the server is made; the servlets are loaded and the address is bound
 * and served by {@link #start()}, as Spring Boot asks of a web server. A server that was
 * stopped is not started again.
 */
public final class ServletHttpServerWebServer implements WebServer {

	private static final Log logger = LogFactory.getLog(ServletHttpServerWebServer.class);

	private final ServletHttpServer.Prepared prepared;

	private final int port;

	private final String contextPath;

	private @Nullable ServletHttpServer server;

	private boolean stopped;

	/**
	 * A server of an application whose context was initialized.
	 * @param prepared the application, its servlets not loaded, its address not bound
	 * @param port the port asked for: a negative one binds no address
	 * @param contextPath the application's context path, empty for the root
	 */
	ServletHttpServerWebServer(ServletHttpServer.Prepared prepared, int port, String contextPath) {
		this.prepared = prepared;
		this.port = port;
		this.contextPath = contextPath;
	}

	@Override
	public synchronized void start() throws WebServerException {
		if (this.server != null || this.port < 0) {
			return;
		}
		if (this.stopped) {
			throw new WebServerException("servlet-httpserver is not started again once it was stopped", null);
		}
		ServletHttpServer started;
		try {
			started = this.prepared.start();
		}
		catch (IOException ex) {
			PortInUseException.throwIfPortBindingException(ex, () -> this.port);
			throw new WebServerException("Unable to start servlet-httpserver", ex);
		}
		catch (ServletException ex) {
			// a servlet refused to initialize: the application was destroyed
			this.stopped = true;
			throw new WebServerException("Unable to start servlet-httpserver", ex);
		}
		this.server = started;
		logger.info("servlet-httpserver started on port " + started.port() + " (http) with context path '"
				+ (this.contextPath.isEmpty() ? "/" : this.contextPath) + "'");
	}

	@Override
	public synchronized void stop() throws WebServerException {
		this.stopped = true;
		ServletHttpServer started = this.server;
		if (started != null) {
			this.server = null;
			started.stop();
		}
		else {
			this.prepared.close();
		}
	}

	@Override
	public synchronized int getPort() {
		ServletHttpServer started = this.server;
		return (started != null) ? started.port() : -1;
	}

}
