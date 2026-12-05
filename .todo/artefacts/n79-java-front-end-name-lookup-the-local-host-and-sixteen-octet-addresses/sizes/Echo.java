import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

public class Echo {
    public static void main(String[] args) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
                Socket client = new Socket("127.0.0.1", server.getLocalPort());
                Socket served = server.accept()) {
            OutputStream out = client.getOutputStream();
            out.write(new byte[] { 1, 2, 3 });
            out.flush();
            InputStream in = served.getInputStream();
            System.out.println(in.read() + " " + in.read() + " " + in.read() + " " + served.getInetAddress());
        }
    }
}
