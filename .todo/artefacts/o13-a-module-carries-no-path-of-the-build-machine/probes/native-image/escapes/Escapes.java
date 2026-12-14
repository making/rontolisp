import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

// How a resource's URL escapes its name, and what its connection answers: on a JDK
// (java -cp escapes.jar) and in a native image.
public class Escapes {

    public static void main(String[] args) throws Exception {
        ClassLoader loader = Escapes.class.getClassLoader();
        for (String name : new String[] { "esc/a b.txt", "esc/é.txt", "esc/h#x.txt", "esc/p%y.txt",
                "esc/s;e=q.txt", "esc/q[1].txt", "esc/c:d.txt", "esc", "esc/" }) {
            URL url = loader.getResource(name);
            if (url == null) {
                System.out.println(name + ": null");
                continue;
            }
            String uri;
            try {
                uri = url.toURI().toString();
            }
            catch (Exception ex) {
                uri = ex.toString();
            }
            URLConnection con;
            String read;
            try {
                con = url.openConnection();
                try (InputStream in = con.getInputStream()) {
                    read = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\n", "\\n");
                }
            }
            catch (Exception ex) {
                System.out.println(name + ": " + url.toExternalForm().substring(url.toExternalForm().indexOf("esc"))
                        + " " + ex);
                continue;
            }
            System.out.println(name + ": " + url.toExternalForm().substring(url.toExternalForm().indexOf("esc")) + " uri="
                    + uri.substring(Math.max(0, uri.indexOf("esc"))) + " path=" + url.getPath().substring(url.getPath().indexOf("esc"))
                    + " ref=" + url.getRef() + " length=" + con.getContentLength() + " long=" + con.getContentLengthLong()
                    + " type=" + con.getContentType() + " modified=" + (con.getLastModified() == 0 ? "0" : "nonzero")
                    + " date=" + (con.getDate() == 0 ? "0" : "nonzero") + " read=" + read + " every="
                    + Collections.list(loader.getResources(name)).size());
        }
    }
}
