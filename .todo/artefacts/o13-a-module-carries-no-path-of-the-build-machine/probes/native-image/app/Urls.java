import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

// What a resource's URL says: on a JDK (java -cp app.jar:lib.jar) and in a native image.
public class Urls {

    static String read(URL url) {
        try (InputStream in = url.openStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\n", "\\n");
        }
        catch (Exception ex) {
            return ex.toString();
        }
    }

    static void tell(String name, URL url) throws Exception {
        if (url == null) {
            System.out.println(name + ": null");
            return;
        }
        System.out.println(name + ": " + url + " | protocol=" + url.getProtocol() + " host=[" + url.getHost()
                + "] authority=[" + url.getAuthority() + "] port=" + url.getPort() + " path=" + url.getPath()
                + " file=" + url.getFile() + " ref=" + url.getRef() + " query=" + url.getQuery() + " uri="
                + url.toURI() + " uriPath=" + url.toURI().getPath() + " opaque=" + url.toURI().isOpaque()
                + " read=" + read(url) + " conn=" + url.openConnection().getClass().getName()
                + " len=" + url.openConnection().getContentLengthLong());
    }

    public static void main(String[] args) throws Exception {
        ClassLoader loader = Urls.class.getClassLoader();
        for (String name : new String[] { "data.txt", "sub/deep.txt", "sub", "sub/", "geo/note.txt", "geo",
                "geo/", "META-INF/MANIFEST.MF", "missing.txt" }) {
            tell(name, loader.getResource(name));
        }
        tell("class data.txt", Urls.class.getResource("data.txt"));
        tell("class /geo/note.txt", Urls.class.getResource("/geo/note.txt"));
        tell("class ''", Urls.class.getResource(""));
        for (String name : new String[] { "geo/note.txt", "META-INF/MANIFEST.MF", "data.txt" }) {
            List<URL> every = Collections.list(loader.getResources(name));
            System.out.println("every " + name + ": " + every.size() + " " + every);
        }
        URL url = loader.getResource("geo/note.txt");
        if (url != null) {
            System.out.println("equal again: " + url.equals(loader.getResource("geo/note.txt")) + " made again: "
                    + read(new URL(url.toString())) + " relative: " + read(new URL(url, "note.txt")));
        }
    }
}
