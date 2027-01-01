import java.io.*;
import java.net.*;
import java.security.*;
import javax.net.ssl.*;

public class FdProbe {
    static final class L extends ServerSocket {
        L() throws IOException { super(); }
        @Override public Socket accept() throws IOException { Socket s = new Socket(); implAccept(s); return s; }
    }
    static int fds() { return new File("/proc/self/fd").list().length; }
    public static void main(String[] a) throws Exception {
        // 9. timed accepts that find nothing leave no descriptor, accept() and implAccept alike
        for (ServerSocket l : new ServerSocket[] { new ServerSocket(), new L() }) {
            l.bind(new InetSocketAddress("127.0.0.1", 0));
            l.setSoTimeout(1);
            int before = fds();
            for (int i = 0; i < 500; i++) { try { l.accept(); } catch (SocketTimeoutException ex) { } }
            System.out.println("9 " + l.getClass().getSimpleName() + " descriptors " + before + " -> " + fds());
            l.close();
        }
        // 10. a connection taken and closed with SO_LINGER 0: what the peer reads
        for (boolean linger : new boolean[] { false, true }) {
            ServerSocket l = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            Socket c = new Socket("127.0.0.1", l.getLocalPort());
            c.setSoTimeout(1000);
            Socket taken = l.accept();
            if (linger) taken.setSoLinger(true, 0);
            taken.close();
            String read;
            try { read = "" + c.getInputStream().read(); } catch (IOException ex) { read = ex.toString(); }
            System.out.println("10 linger0=" + linger + " peer reads " + read);
            l.close();
        }
        // 11. a TLS listener: a timed accept answers before any handshake, and the connection closed unused
        SSLServerSocket t = (SSLServerSocket) SSLServerSocketFactory.getDefault().createServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        t.setSoTimeout(1);
        try { t.accept(); } catch (IOException ex) { System.out.println("11 tls quiet " + ex); }
        Socket c = new Socket("127.0.0.1", t.getLocalPort());
        c.setSoTimeout(1000);
        t.setSoTimeout(200);
        long t0 = System.nanoTime();
        Socket taken = t.accept();
        System.out.println("11 tls accepted without a handshake, us " + (System.nanoTime() - t0) / 1000);
        taken.setSoLinger(true, 0);
        t0 = System.nanoTime();
        taken.close();
        System.out.println("11 tls closed, us " + (System.nanoTime() - t0) / 1000);
        String read;
        try { read = "" + c.getInputStream().read(); } catch (IOException ex) { read = ex.toString(); }
        System.out.println("11 peer reads " + read);
        // 12. getSoTimeout / setSoTimeout of a closed listener
        t.close();
        try { t.getSoTimeout(); System.out.println("12 getSoTimeout answers"); } catch (IOException ex) { System.out.println("12 get " + ex); }
        try { t.setSoTimeout(5); System.out.println("12 setSoTimeout answers"); } catch (IOException ex) { System.out.println("12 set " + ex); }
    }
}
