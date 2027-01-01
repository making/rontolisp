import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import javax.net.ssl.*;

/** A TLS listener's own accepted sockets beside server-mode sockets layered over a plain listener's (documented createSocket(Socket, InputStream, boolean)). */
public class TlsProbe {

	static SSLContext context;

	static class Layered extends ServerSocket {
		Layered(int port, int backlog, InetAddress a) throws IOException { super(port, backlog, a); }
		@Override
		public Socket accept() throws IOException {
			Socket raw = super.accept();
			return context.getSocketFactory().createSocket(raw, null, true);
		}
	}

	interface Body { Object run() throws Exception; }

	static void show(String label, Body body) {
		String out;
		try { out = "answered " + body.run(); }
		catch (Throwable ex) { out = "threw " + ex.getClass().getName() + ": " + ex.getMessage(); }
		System.out.println("  " + label + " " + out);
	}

	static ServerSocket listener(boolean layered) throws Exception {
		InetAddress lo = InetAddress.getByName("127.0.0.1");
		return layered ? new Layered(0, 50, lo) : context.getServerSocketFactory().createServerSocket(0, 50, lo);
	}

	static SSLSocket client(int port) throws Exception {
		SSLContext c = SSLContext.getInstance("TLS");
		c.init(null, new TrustManager[] { new X509TrustManager() {
			public void checkClientTrusted(java.security.cert.X509Certificate[] x, String a) { }
			public void checkServerTrusted(java.security.cert.X509Certificate[] x, String a) { }
			public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
		} }, null);
		return (SSLSocket) c.getSocketFactory().createSocket("127.0.0.1", port);
	}

	public static void main(String[] args) throws Exception {
		KeyStore ks = KeyStore.getInstance("PKCS12");
		try (InputStream in = new FileInputStream("ks.p12")) { ks.load(in, "changeit".toCharArray()); }
		KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
		kmf.init(ks, "changeit".toCharArray());
		context = SSLContext.getInstance("TLS");
		context.init(kmf.getKeyManagers(), null, null);
		List<String> first = null;
		for (boolean layered : new boolean[] { false, true }) {
			System.out.println(layered ? "== layered" : "== own");
			ServerSocket l = listener(layered);
			SSLSocket[] cl = new SSLSocket[1];
			Thread t = new Thread(() -> { try { cl[0] = client(l.getLocalPort()); cl[0].startHandshake(); cl[0].getOutputStream().write("hi\n".getBytes()); } catch (Exception ex) { System.out.println("  client " + ex); } });
			t.start();
			SSLSocket s = (SSLSocket) l.accept();
			System.out.println("  clientMode=" + s.getUseClientMode() + " need=" + s.getNeedClientAuth() + " want=" + s.getWantClientAuth() + " creation=" + s.getEnableSessionCreation() + " protocols=" + Arrays.toString(s.getEnabledProtocols()));
			List<String> suites = List.of(s.getEnabledCipherSuites());
			System.out.println("  suites=" + suites.size() + " same=" + (first == null ? "-" : first.equals(suites)));
			first = suites;
			SSLParameters p = s.getSSLParameters();
			System.out.println("  params alg=" + p.getEndpointIdentificationAlgorithm() + " order=" + p.getUseCipherSuitesOrder() + " retrans=" + p.getEnableRetransmissions() + " groups=" + Arrays.toString(p.getNamedGroups()) + " sigs=" + (p.getSignatureSchemes() == null ? null : p.getSignatureSchemes().length));
			BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream()));
			show("read", r::readLine);
			t.join();
			System.out.println("  session " + s.getSession().getProtocol() + " " + s.getSession().getCipherSuite() + " port ok=" + (s.getPort() == cl[0].getLocalPort()) + " local ok=" + (s.getLocalPort() == l.getLocalPort()) + " " + s.getInetAddress().getHostAddress() + " " + s.getLocalAddress().getHostAddress());
			cl[0].close();
			show("read after peer close", () -> s.getInputStream().read());
			s.close();
			// a peer that speaks no TLS
			Socket plain = new Socket("127.0.0.1", l.getLocalPort());
			Socket s2 = l.accept();
			plain.getOutputStream().write("GET / HTTP/1.0\r\n\r\n".getBytes());
			show("no TLS", () -> s2.getInputStream().read());
			byte[] got = new byte[64];
			int n = plain.getInputStream().read(got);
			System.out.println("  peer got " + n);
			// a peer that closes at once
			Socket gone = new Socket("127.0.0.1", l.getLocalPort());
			Socket s3 = l.accept();
			gone.close();
			show("peer gone", () -> s3.getInputStream().read());
			// a limit before the handshake
			Socket quiet = new Socket("127.0.0.1", l.getLocalPort());
			Socket s4 = l.accept();
			s4.setSoTimeout(200);
			show("limit", () -> s4.getInputStream().read());
			// closed by another while waiting for the handshake
			Socket quiet2 = new Socket("127.0.0.1", l.getLocalPort());
			Socket s5 = l.accept();
			Thread w = new Thread(() -> show("closed while waiting", () -> s5.getInputStream().read()));
			w.start();
			Thread.sleep(300);
			s5.close();
			w.join(3000);
			System.out.println("  ended=" + !w.isAlive());
			// accept limit, closed
			l.setSoTimeout(100);
			show("accept limit", l::accept);
			l.setSoTimeout(0);
			Thread a = new Thread(() -> show("accept closed while waiting", l::accept));
			a.start();
			Thread.sleep(200);
			l.close();
			a.join(3000);
			show("accept closed", l::accept);
			System.out.println("  " + quiet.isClosed() + quiet2.isClosed());
		}
		System.exit(0);
	}
}
