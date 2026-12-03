// Written here (.kb/java-frontend-provenance.md): what More.java left of a JDK's
// SimpleFileServer -- a relative directory of a name, where the filter of a server made
// with a level writes, and the type of every extension this host's registry of media
// types names (/etc/mime.types, Debian's media-types package: the extensions to ask are
// read from it as the program runs, none is written here), each asked of the server.
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.SimpleFileServer;
import com.sun.net.httpserver.SimpleFileServer.OutputLevel;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

public class Rest {

    static String head(int port, String path) throws Exception {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(3000);
            OutputStream out = socket.getOutputStream();
            out.write(("HEAD " + path + " HTTP/1.1\r\nHost: probe\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            in.transferTo(all);
            return new String(all.toByteArray(), StandardCharsets.UTF_8).replace("\r", "");
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("k15-rest").toRealPath();
        Path named = Path.of("k15-relative-directory");
        Files.createDirectories(named);
        try {
            SimpleFileServer.createFileHandler(named);
            System.out.println("a relative directory of a name: made");
        }
        catch (Throwable thrown) {
            System.out.println("a relative directory of a name: " + thrown);
        }
        Files.delete(named);

        TreeSet<String> extensions = new TreeSet<>();
        for (String line : Files.readAllLines(Path.of("/etc/mime.types"), StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] words = line.trim().split("\\s+");
            for (int i = 1; i < words.length; i++) {
                // a name the directory can hold and a request line can ask plainly
                if (words[i].matches("[A-Za-z0-9_+-]+")) {
                    extensions.add(words[i]);
                }
            }
        }
        for (String extension : extensions) {
            Files.writeString(root.resolve("f." + extension), "x");
        }
        PrintStream standard = System.out;
        ByteArrayOutputStream caught = new ByteArrayOutputStream();
        System.setOut(new PrintStream(caught, true, StandardCharsets.UTF_8));
        HttpServer server = SimpleFileServer.createFileServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), root,
                OutputLevel.INFO);
        server.start();
        int port = server.getAddress().getPort();
        Map<String, StringBuilder> byType = new TreeMap<>();
        int unknown = 0;
        for (String extension : extensions) {
            String type = null;
            for (String line : head(port, "/f." + extension).split("\n")) {
                if (line.toLowerCase().startsWith("content-type:")) {
                    type = line.substring("content-type:".length()).trim();
                }
            }
            if ("application/octet-stream".equals(type)) {
                unknown++;
            }
            else {
                byType.computeIfAbsent(String.valueOf(type), made -> new StringBuilder()).append(' ').append(extension);
            }
        }
        Thread.sleep(300);
        server.stop(0);
        System.setOut(standard);
        int lines = caught.toString(StandardCharsets.UTF_8).split("\n").length;
        System.out.println("the filter of a server made with INFO wrote " + lines + " lines on the standard output for "
                + extensions.size() + " requests");
        System.out.println("--- the types of the " + extensions.size() + " extensions of /etc/mime.types: " + unknown
                + " are application/octet-stream, the others");
        byType.forEach((type, names) -> System.out.println(type + ":" + names));
    }
}
