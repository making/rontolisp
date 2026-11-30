// A visit counter kept in PostgreSQL through plain JDBC, written for a host that calls
// the program for each request: a Cloudflare Worker, whose sockets are connect() of
// cloudflare:sockets and whose database is a Hyperdrive binding.
//
// A Worker's socket lives as long as the request that opened it, so each request makes
// its connection and closes it: the pool is Hyperdrive's. The database's address is the
// setting DATABASE_URL, read through wasi:config/store (Config of rontolisp-java-wasi-config):
// on a Worker src/index.js makes it of the Hyperdrive binding, and where the program
// runs as a process (a JDK, the interpreter, the JVM) it is the environment variable.
// Either form:
//
//   postgresql://user:password@host:port/database   (a Hyperdrive connection string)
//   jdbc:postgresql://host:port/database?user=..&password=..
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import java.util.ServiceLoader;

import am.ik.rontolisp.wasi.config.Config;

public class Visits {

    static final Config CONFIG = ServiceLoader.load(Config.class).findFirst().orElseThrow();

    static Connection connect(String address) throws SQLException {
        if (address == null) {
            throw new SQLException("no setting DATABASE_URL: where is the database?");
        }
        if (address.startsWith("jdbc:")) {
            return DriverManager.getConnection(address);
        }
        URI uri = URI.create(address);
        Properties login = new Properties();
        String user = uri.getUserInfo();
        if (user != null) {
            int colon = user.indexOf(':');
            login.setProperty("user", colon < 0 ? user : user.substring(0, colon));
            if (colon >= 0) {
                login.setProperty("password", user.substring(colon + 1));
            }
        }
        return DriverManager.getConnection("jdbc:postgresql://" + uri.getHost() + ":" + uri.getPort() + uri.getPath(),
                login);
    }

    static String visit(Connection connection, String path) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("create table if not exists visit (path text primary key, count bigint not null)");
        }
        try (PreparedStatement upsert = connection.prepareStatement("""
                insert into visit (path, count) values (?, 1)
                on conflict (path) do update set count = visit.count + 1
                returning count""")) {
            upsert.setString(1, path);
            try (ResultSet row = upsert.executeQuery()) {
                row.next();
                return path + " " + row.getLong(1);
            }
        }
    }

    static void answer(HttpExchange exchange) throws IOException {
        int status = 200;
        String said;
        try (Connection connection = connect(CONFIG.get("DATABASE_URL").orElse(null))) {
            said = visit(connection, exchange.getRequestURI().getPath());
        }
        catch (SQLException e) {
            status = 500;
            said = String.valueOf(e);
        }
        byte[] body = (said + "\n").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    public static void main(String[] args) throws IOException {
        String port = CONFIG.get("PORT").orElse("8080");
        HttpServer server = HttpServer.create(new InetSocketAddress(Integer.parseInt(port)), 0);
        server.createContext("/", Visits::answer);
        server.start();
        System.out.println("Listening on http://localhost:" + server.getAddress().getPort() + "/");
    }

}
