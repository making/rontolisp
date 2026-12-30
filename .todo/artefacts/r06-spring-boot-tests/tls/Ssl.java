import java.net.http.HttpClient;
import javax.net.ssl.*;
public class Ssl {
    static void t(String n, java.util.concurrent.Callable<?> c) {
        try { System.out.println(n + " " + c.call()); } catch (Throwable e) { System.out.println(n + " " + e); }
    }
    public static void main(String[] a) throws Exception {
        t("null name", () -> SSLContext.getInstance(null));
        t("no such", () -> SSLContext.getInstance("Foo"));
        t("null ctx", () -> HttpClient.newBuilder().sslContext(null));
        t("null params", () -> HttpClient.newBuilder().sslParameters(null));
        t("null ctor", () -> java.util.Arrays.toString(new SSLParameters(null).getCipherSuites()));
        SSLParameters p = new SSLParameters();
        t("none", () -> p.getCipherSuites() + " " + p.getProtocols());
        String[] s = { "a", "b" };
        p.setCipherSuites(s); p.setProtocols(s);
        t("copied", () -> (p.getCipherSuites() != s) + " " + (p.getProtocols() != p.getProtocols()) + java.util.Arrays.toString(p.getProtocols()));
        HttpClient.Builder b = HttpClient.newBuilder();
        t("same", () -> b.sslParameters(p) == b);
    }
}
