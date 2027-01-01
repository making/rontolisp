import java.io.*;
import java.net.*;

/** A virtual thread whose interrupt status is set before the socket operation starts. */
public class StatusProbe {

	interface Body {
		Object run() throws Exception;
	}

	static final java.util.List<Object> KEEP = new java.util.ArrayList<>();

	static void run(String label, Body body) throws Exception {
		Thread t = Thread.ofVirtual().start(() -> {
			Thread.currentThread().interrupt();
			String out;
			try {
				out = "answered " + body.run();
			}
			catch (Throwable ex) {
				out = "threw " + ex.getClass().getName() + ": " + ex.getMessage();
			}
			System.out.println(label + " " + out + " status=" + Thread.currentThread().isInterrupted());
		});
		t.join(3000);
		if (t.isAlive()) {
			System.out.println(label + " STILL BLOCKED");
		}
	}

	public static void main(String[] args) throws Exception {
		InetAddress lo = InetAddress.getByName("127.0.0.1");
		ServerSocket l = new ServerSocket(0, 50, lo);
		run("accept/nothing queued", l::accept);
		System.out.println("  closed=" + l.isClosed());
		ServerSocket l2 = new ServerSocket(0, 50, lo);
		Socket queued = new Socket(lo, l2.getLocalPort());
		Thread.sleep(100);
		run("accept/one queued", () -> l2.accept() != null);
		System.out.println("  closed=" + l2.isClosed());
		ServerSocket l3 = new ServerSocket(0, 50, lo);
		Socket c = new Socket(lo, l3.getLocalPort());
		Socket s = l3.accept();
		run("read/nothing", () -> s.getInputStream().read());
		System.out.println("  closed=" + s.isClosed());
		Socket c2 = new Socket(lo, l3.getLocalPort());
		Socket s2 = l3.accept();
		c2.getOutputStream().write(65);
		Thread.sleep(100);
		run("read/one octet there", () -> s2.getInputStream().read());
		System.out.println("  closed=" + s2.isClosed());
		run("connect(constructor)", () -> new Socket(lo, l3.getLocalPort()).isConnected());
		run("connect(method)", () -> {
			Socket x = new Socket();
			try {
				x.connect(new InetSocketAddress(lo, l3.getLocalPort()));
				return x.isConnected();
			}
			finally {
				System.out.println("  closed=" + x.isClosed());
			}
		});
		run("connect(method, limit)", () -> {
			Socket x = new Socket();
			x.connect(new InetSocketAddress(lo, l3.getLocalPort()), 1000);
			return x.isConnected();
		});
		ServerSocket l4 = new ServerSocket(0, 50, lo);
		Socket c3 = new Socket(lo, l4.getLocalPort());
		Socket s3 = l4.accept();
		KEEP.add(c3);
		KEEP.add(s3);
		run("write/peer does not read", () -> {
			byte[] b = new byte[1 << 20];
			for (int i = 0; i < 64; i++) {
				s3.getOutputStream().write(b);
			}
			return "wrote";
		});
		System.out.println("  closed=" + s3.isClosed());
		// a limit and the status
		Socket c4 = new Socket(lo, l4.getLocalPort());
		Socket s4 = l4.accept();
		KEEP.add(c4);
		KEEP.add(s4);
		s4.setSoTimeout(500);
		run("read/limit", () -> s4.getInputStream().read());
		System.out.println("  closed=" + s4.isClosed());
		System.exit(0);
	}

}
