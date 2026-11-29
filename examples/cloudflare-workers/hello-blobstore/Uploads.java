// Files kept through wasi:blobstore (Blobstore of rontolisp-java-api), in the container
// "uploads": PUT /<name> stores the request's body as the object <name>, GET /<name>
// answers it, GET / lists the names, DELETE /<name> deletes it, and POST /report writes a
// report of what is kept as the object report.txt.
//
//   java -cp rontolisp-java-api.jar Uploads.java       a JDK: the directory ./blobstore
//   rontolisp Uploads.java $API                         the interpreter: the same
//   rontolisp Uploads.java $API -o uploads.wasm --component
//     + wash dev                                        wasmCloud's blobstore
//   ./build.sh && npx wrangler dev                      a Worker's R2 bucket
//
// where API="--java-source-path rontolisp-java-api/src/main/java:rontolisp-java-api/src/main/resources".
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

import am.ik.rontolisp.wasi.blobstore.Blobstore;
import am.ik.rontolisp.wasi.blobstore.Containers;
import am.ik.rontolisp.wasi.blobstore.Types;
import am.ik.rontolisp.wasi.io.Streams;
import am.ik.rontolisp.wit.WitException;

public class Uploads {

    static final Blobstore BLOBSTORE = ServiceLoader.load(Blobstore.class).findFirst().orElseThrow();

    static final Types TYPES = ServiceLoader.load(Types.class).findFirst().orElseThrow();

    // a container a Worker binds is there; a directory's or wasmCloud's is made once
    static Containers.Container uploads() {
        return BLOBSTORE.containerExists("uploads") ? BLOBSTORE.getContainer("uploads")
                : BLOBSTORE.createContainer("uploads");
    }

    // an object is written as a value: its body, then where it goes, then its end
    static void store(Containers.Container uploads, String name, byte[] octets) throws IOException {
        Types.OutgoingValue value = TYPES.outgoingValueNewOutgoingValue();
        try (OutputStream body = Streams.outputStream(value.outgoingValueWriteBody())) {
            body.write(octets);
        }
        uploads.writeData(name, value);
        TYPES.outgoingValueFinish(value);
    }

    // the names, read so many at a time, in the order of the names
    static List<String> names(Containers.Container uploads) {
        List<String> names = new ArrayList<>();
        try (Containers.StreamObjectNames listed = uploads.listObjects()) {
            for (Containers.NamesRead read = listed.readStreamObjectNames(100);; read = listed
                .readStreamObjectNames(100)) {
                names.addAll(read.names());
                if (read.end()) {
                    break;
                }
            }
        }
        names.sort(null);
        return names;
    }

    static void answer(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String name = exchange.getRequestURI().getPath().substring(1);
        int status = 200;
        String type = "text/plain; charset=utf-8";
        byte[] said;
        try (Containers.Container uploads = uploads()) {
            if (method.equals("PUT") && !name.isEmpty()) {
                byte[] octets = exchange.getRequestBody().readAllBytes();
                store(uploads, name, octets);
                status = 201;
                said = ("stored " + name + ", " + octets.length + " bytes\n").getBytes(StandardCharsets.UTF_8);
            }
            else if (method.equals("DELETE") && !name.isEmpty()) {
                uploads.deleteObject(name);
                status = 204;
                said = new byte[0];
            }
            else if (method.equals("POST") && name.equals("report")) {
                StringBuilder report = new StringBuilder();
                long total = 0;
                for (String each : names(uploads)) {
                    long size = uploads.objectInfo(each).size();
                    report.append(each).append(' ').append(size).append('\n');
                    total += size;
                }
                report.append(total).append(" bytes in all\n");
                said = report.toString().getBytes(StandardCharsets.UTF_8);
                store(uploads, "report.txt", said);
                status = 201;
            }
            else if (method.equals("GET") && name.isEmpty()) {
                said = (String.join("\n", names(uploads)) + "\n").getBytes(StandardCharsets.UTF_8);
            }
            else if (method.equals("GET")) {
                try {
                    said = TYPES.incomingValueIncomingValueConsumeSync(uploads.getData(name, 0, Long.MAX_VALUE));
                    type = "application/octet-stream";
                }
                catch (WitException e) {
                    status = 404;
                    said = (e.error() + "\n").getBytes(StandardCharsets.UTF_8);
                }
            }
            else {
                status = 405;
                said = "PUT, GET or DELETE /<name>, GET /, POST /report\n".getBytes(StandardCharsets.UTF_8);
            }
        }
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, status == 204 ? -1 : said.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(said);
        }
    }

    public static void main(String[] args) throws IOException {
        String port = System.getenv("PORT");
        HttpServer server = HttpServer.create(new InetSocketAddress(port == null ? 8080 : Integer.parseInt(port)), 0);
        server.createContext("/", Uploads::answer);
        server.start();
        System.out.println("Listening on http://localhost:" + server.getAddress().getPort() + "/");
    }

}
