// A greeting whose words are the host's settings, read through wasi:config/store
// (am.ik.rontolisp.wasi.config.Config of rontolisp-java-api): GREETING, a plain
// setting, and ADMIN_TOKEN, a secret, which /settings asks for before it lists the
// names of the settings (never their values).
//
//   java -cp rontolisp-java-api.jar Greeting.java     a JDK: the environment variables
//   rontolisp Greeting.java $API                       the interpreter: the same
//   rontolisp Greeting.java $API -o greeting.wasm --component
//     + wasmtime serve -S cli -S config -S config-var=GREETING=Hi ..   wasmtime's settings
//   ./build.sh && npx wrangler dev                     a Worker's variables and secrets
//
// where API="--java-source-path rontolisp-java-api/src/main/java:rontolisp-java-api/src/main/resources".
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.ServiceLoader;

import am.ik.rontolisp.wasi.config.Config;

public class Greeting {

    static final Config CONFIG = ServiceLoader.load(Config.class).findFirst().orElseThrow();

    static void answer(HttpExchange exchange) throws IOException {
        int status = 200;
        String said;
        if (exchange.getRequestURI().getPath().equals("/settings")) {
            String token = CONFIG.get("ADMIN_TOKEN").orElse(null);
            String asked = exchange.getRequestHeaders().getFirst("Authorization");
            if (token == null || !("Bearer " + token).equals(asked)) {
                status = 401;
                said = "a Bearer token, the setting ADMIN_TOKEN, is asked for";
            }
            else {
                List<String> names = CONFIG.getAll().stream().map(Config.Setting::key).sorted().toList();
                said = String.join("\n", names);
            }
        }
        else {
            said = CONFIG.get("GREETING").orElse("Hello") + ", " + exchange.getRequestURI().getPath().substring(1)
                    + "!";
        }
        byte[] body = (said + "\n").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    public static void main(String[] args) throws IOException {
        // read while the program starts: on a Worker, when the first request makes the
        // instance
        String port = CONFIG.get("PORT").orElse("8080");
        HttpServer server = HttpServer.create(new InetSocketAddress(Integer.parseInt(port)), 0);
        server.createContext("/", Greeting::answer);
        server.start();
        System.out.println("Listening on http://localhost:" + server.getAddress().getPort() + "/");
    }

}
