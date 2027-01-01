import java.io.*;
import java.net.*;

/** What a Socket/ServerSocket subclass over the documented implAccept answers where the plain classes do. */
public class SubProbe {

	static class Listener extends ServerSocket {
		Listener() throws IOException {
		}
		@Override
		public Socket accept() throws IOException {
			Socket s = new Sub();
			implAccept(s);
			return s;
		}
	}

	static class Sub extends Socket {
	}

	interface Body {
		Object run() throws Exception;
	}

	static void show(String label, Body body) {
		String out;
		try {
			out = "answered " + body.run();
		}
		catch (Throwable ex) {
			out = "threw " + ex.getClass().getName() + ": " + ex.getMessage();
		}
		System.out.println("  " + label + " " + out);
	}

	static ServerSocket listener(boolean sub) throws IOException {
		ServerSocket l = sub ? new Listener() : new ServerSocket();
		l.setReuseAddress(true);
		l.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
		return l;
	}

	static Socket connect(String how, String host, int port) throws IOException {
		switch (how) {
			case "constructor":
				return new Socket(host, port);
			case "address":
				Socket s = new Sub();
				s.connect(new InetSocketAddress(InetAddress.getByName(host), port), 0);
				return s;
			default:
				Socket t = new Sub();
				t.connect(new InetSocketAddress(host, port), 0);
				return t;
		}
	}

	public static void main(String[] args) throws Exception {
		for (boolean sub : new boolean[] { false, true }) {
			System.out.println(sub ? "== subclass" : "== plain");
			ServerSocket l = listener(sub);
			l.setSoTimeout(100);
			show("accept/limit", l::accept);
			l.setSoTimeout(0);
			Thread t = new Thread(() -> show("accept/closed while waiting", l::accept));
			t.start();
			Thread.sleep(200);
			l.close();
			t.join();
			show("accept/closed before", l::accept);
			ServerSocket l2 = listener(sub);
			Socket c = new Socket("127.0.0.1", l2.getLocalPort());
			Socket s = l2.accept();
			System.out.println("  accepted port ok=" + (s.getPort() == c.getLocalPort()) + " local ok=" + (s.getLocalPort() == l2.getLocalPort()) + " " + s.getInetAddress().getHostAddress() + " " + s.getLocalAddress().getHostAddress() + " connected=" + s.isConnected() + " bound=" + s.isBound() + " nodelay=" + s.getTcpNoDelay() + " linger=" + s.getSoLinger() + " keepalive=" + s.getKeepAlive() + " rcv=" + s.getReceiveBufferSize() + " snd=" + s.getSendBufferSize());
		}
		for (String how : new String[] { "constructor", "address", "name" }) {
			System.out.println("== connect by " + how);
			show("refused", () -> connect(how, "127.0.0.1", 1));
			show("port 0", () -> connect(how, "127.0.0.1", 0));
			show("port 70000", () -> connect(how, "127.0.0.1", 70000));
			show("port -1", () -> connect(how, "127.0.0.1", -1));
			show("unknown name", () -> connect(how, "no-such-host.invalid", 80));
			show("empty name", () -> connect(how, "", 1));
			show("bad address", () -> connect(how, "999.1.1.1", 80));
			show("space", () -> connect(how, "a b", 80));
			ServerSocket l = listener(false);
			Socket c = connect(how, "localhost", l.getLocalPort());
			Socket s = l.accept();
			System.out.println("  connected " + c.getInetAddress() + " nodelay=" + c.getTcpNoDelay() + " rcv=" + c.getReceiveBufferSize() + " snd=" + c.getSendBufferSize() + " reuse=" + c.getReuseAddress());
		}
	}

}
