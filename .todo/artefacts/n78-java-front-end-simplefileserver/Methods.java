// Written here (.kb/java-frontend-provenance.md): which methods a JDK's SimpleFileServer
// handler answers 405 and which 501, asked through an exchange of the program's own; run in
// a directory holding site/plain.txt.
import com.sun.net.httpserver.Authenticator;
import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpPrincipal;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.SimpleFileServer;
import com.sun.net.httpserver.SimpleFileServer.OutputLevel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;

public class Methods {

    static String ROOT = "<none>";

    // A context of the program's own: the path a handler is found under.
    static final class Place extends HttpContext {

        final String path;

        final Map<String, Object> attributes = new HashMap<>();

        Place(String path) {
            this.path = path;
        }

        public HttpHandler getHandler() {
            return null;
        }

        public void setHandler(HttpHandler handler) {
        }

        public String getPath() {
            return path;
        }

        public HttpServer getServer() {
            return null;
        }

        public Map<String, Object> getAttributes() {
            return attributes;
        }

        public List<Filter> getFilters() {
            return new ArrayList<>();
        }

        public Authenticator setAuthenticator(Authenticator auth) {
            return null;
        }

        public Authenticator getAuthenticator() {
            return null;
        }
    }

    // An exchange of the program's own: what a handler does to it is written down.
    static final class Asked extends HttpExchange {

        final String method;

        final URI uri;

        final Place place;

        final Headers request = new Headers();

        final Headers response = new Headers();

        final Map<String, Object> attributes = new HashMap<>();

        final ByteArrayOutputStream body = new ByteArrayOutputStream();

        final StringBuilder told = new StringBuilder();

        int code = -1;

        Asked(String method, String uri, Place place) {
            this.method = method;
            this.uri = URI.create(uri);
            this.place = place;
            request.add("X-Probe", "1");
            request.add("x-probe", "2");
        }

        public Headers getRequestHeaders() {
            return request;
        }

        public Headers getResponseHeaders() {
            return response;
        }

        public URI getRequestURI() {
            return uri;
        }

        public String getRequestMethod() {
            return method;
        }

        public HttpContext getHttpContext() {
            return place;
        }

        public void close() {
            told.append(" closed");
        }

        public InputStream getRequestBody() {
            return new ByteArrayInputStream(new byte[0]);
        }

        public OutputStream getResponseBody() {
            return body;
        }

        public void sendResponseHeaders(int rCode, long responseLength) {
            code = rCode;
            told.append(" sent ").append(rCode).append(' ').append(responseLength);
        }

        public InetSocketAddress getRemoteAddress() {
            return new InetSocketAddress(InetAddress.getLoopbackAddress(), 4321);
        }

        public int getResponseCode() {
            return code;
        }

        public InetSocketAddress getLocalAddress() {
            return new InetSocketAddress(InetAddress.getLoopbackAddress(), 8000);
        }

        public String getProtocol() {
            return "HTTP/1.1";
        }

        public Object getAttribute(String name) {
            return attributes.get(name);
        }

        public void setAttribute(String name, Object value) {
            told.append(" attribute ").append(name).append('=').append(String.valueOf(value).replace(ROOT, "<root>"))
                .append(value == null ? "" : " (" + value.getClass().getSimpleName() + ")");
            attributes.put(name, value);
        }

        public void setStreams(InputStream i, OutputStream o) {
        }

        public HttpPrincipal getPrincipal() {
            return null;
        }
    }

    static String attempt(Callable<Object> body) {
        try {
            return String.valueOf(body.call()).replace(ROOT, "<root>");
        }
        catch (Throwable thrown) {
            return thrown.toString().replace(ROOT, "<root>");
        }
    }

    static String fields(Headers fields) {
        return new TreeMap<>(fields).toString();
    }

    static Asked ask(HttpHandler handler, String context, String method, String uri) throws IOException {
        Asked asked = new Asked(method, uri, new Place(context));
        handler.handle(asked);
        return asked;
    }

    static void show(HttpHandler handler, String context, String method, String uri) throws IOException {
        Asked asked = ask(handler, context, method, uri);
        String body = asked.body.toString(StandardCharsets.UTF_8);
        System.out.println(method + " " + uri + (context.equals("/") ? "" : " under " + context) + ":" + asked.told + " "
                + fields(asked.response) + (body.isEmpty() ? "" : "\n" + body.replace(ROOT, "<root>")));
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of("site").toAbsolutePath();
        ROOT = root.toString();
        FileTime then = FileTime.fromMillis(1_000_000_000_000L);
        try (var all = Files.walk(root)) {
            for (Path path : all.toList()) {
                Files.setLastModifiedTime(path, then);
            }
        }
        Files.setLastModifiedTime(root.resolve("sub"), FileTime.fromMillis(-1000L));
        Files.setLastModifiedTime(root.resolve("indexed/index.html"), FileTime.fromMillis(1_100_000_000_999L));

        HttpHandler handler = SimpleFileServer.createFileHandler(root);
        for (String method : new String[] { "GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS", "TRACE", "PATCH", "CONNECT", "FOO",
                "get", "head", "Get", "", "PROPFIND", "MKCOL", "LOCK", "QUERY", "post" }) {
            show(handler, "/", method, "/plain.txt");
        }
        show(handler, "/", "FOO", "/absent");
    }
}
