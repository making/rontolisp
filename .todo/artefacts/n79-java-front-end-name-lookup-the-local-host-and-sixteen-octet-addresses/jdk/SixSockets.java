// Written here: what a JDK answers of a socket and a server socket on the loopback
// address of sixteen octets, and of a server socket on every interface that a client
// of sixteen octets connects to.
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

public class SixSockets {

    static String port(int port, int real) {
        return port == real ? "P" : port == 0 ? "0" : "other";
    }

    public static void main(String[] args) throws Exception {
        try (ServerSocket server = new ServerSocket()) {
            server.bind(new InetSocketAddress("::1", 0));
            int p = server.getLocalPort();
            System.out.println("server: " + server.getInetAddress() + " " + server.getInetAddress().getClass().getSimpleName() + " "
                    + server.getLocalSocketAddress().toString().replace(":" + p, ":P") + " " + server.toString().replace("" + p, "P"));
            try (Socket client = new Socket("::1", p); Socket accepted = server.accept()) {
                int lp = client.getLocalPort();
                System.out.println("client: " + client.getInetAddress() + " " + client.getLocalAddress() + " "
                        + client.getRemoteSocketAddress().toString().replace(":" + p, ":P") + " "
                        + client.getLocalSocketAddress().toString().replace(":" + lp, ":L") + " "
                        + client.toString().replace("" + p, "P").replace("" + lp, "L"));
                System.out.println("accepted: " + accepted.getInetAddress() + " " + accepted.getLocalAddress() + " "
                        + accepted.getRemoteSocketAddress().toString().replace(":" + lp, ":L") + " "
                        + accepted.getLocalSocketAddress().toString().replace(":" + p, ":P") + " "
                        + accepted.toString().replace("" + p, "P").replace("" + lp, "L"));
                OutputStream out = client.getOutputStream();
                out.write("six\n".getBytes());
                out.flush();
                InputStream in = accepted.getInputStream();
                byte[] b = new byte[4];
                int n = in.readNBytes(b, 0, 4);
                System.out.println("read " + n + " " + new String(b, 0, n).strip());
            }
            try (Socket bracketed = new Socket("[::1]", p); Socket accepted = server.accept()) {
                System.out.println("bracketed: " + bracketed.getInetAddress());
            }
            catch (Exception e) {
                System.out.println("bracketed: " + e);
            }
        }
        try (ServerSocket wild = new ServerSocket(0)) {
            int p = wild.getLocalPort();
            System.out.println("wildcard: " + wild.getInetAddress() + " " + wild.getInetAddress().getClass().getSimpleName() + " "
                    + wild.getLocalSocketAddress().toString().replace(":" + p, ":P"));
            for (String host : new String[] { "::1", "127.0.0.1" }) {
                try (Socket client = new Socket(host, p); Socket accepted = wild.accept()) {
                    System.out.println("to a wildcard from " + host + ": client local " + client.getLocalAddress() + ", accepted peer "
                            + accepted.getInetAddress() + " " + accepted.getInetAddress().getClass().getSimpleName() + ", accepted local "
                            + accepted.getLocalAddress());
                }
            }
        }
        try (ServerSocket four = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            try (Socket client = new Socket("::1", four.getLocalPort())) {
                System.out.println("six to four: connected");
            }
            catch (Exception e) {
                System.out.println("six to four: " + e.getClass().getName() + " " + e.getMessage());
            }
        }
        try (ServerSocket six = new ServerSocket(0, 50, InetAddress.getByName("::"))) {
            int p = six.getLocalPort();
            System.out.println("bound to ::: " + six.getInetAddress() + " " + six.getLocalSocketAddress().toString().replace(":" + p, ":P"));
            try (Socket client = new Socket("127.0.0.1", p); Socket accepted = six.accept()) {
                System.out.println("four to ::: accepted peer " + accepted.getInetAddress());
            }
        }
        System.out.println("bound to a mapped address: " + attempt(() -> {
            try (ServerSocket mapped = new ServerSocket(0, 50, InetAddress.getByName("::ffff:127.0.0.1"))) {
                return mapped.getInetAddress().toString();
            }
        }));
        System.out.println("socket address forms: " + new InetSocketAddress("::1", 8080) + " " + new InetSocketAddress(InetAddress.getByName("fe80::1%1"), 1)
                + " " + new InetSocketAddress(InetAddress.getByAddress("named", InetAddress.getByName("::1").getAddress()), 2) + " "
                + InetSocketAddress.createUnresolved("::1", 3) + " " + new InetSocketAddress("::1", 4).getHostName() + " "
                + new InetSocketAddress("::1", 4).getHostString());
    }

    interface Body {
        String run() throws Exception;
    }

    static String attempt(Body body) {
        try {
            return body.run();
        }
        catch (Exception e) {
            return e.toString();
        }
    }
}
