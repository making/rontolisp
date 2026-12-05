// Written here (.kb/java-frontend-provenance.md): what a JDK's SimpleFileServer.createFileServer
// throws when its address cannot be bound.
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.SimpleFileServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;

public class Bound {
    public static void main(String[] args) throws Exception {
        HttpServer first = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        try {
            SimpleFileServer.createFileServer(first.getAddress(), Path.of("/"), SimpleFileServer.OutputLevel.NONE);
        }
        catch (Throwable thrown) {
            System.out.println(thrown + " caused by " + thrown.getCause());
        }
        first.stop(0);
    }
}
