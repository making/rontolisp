import java.io.*;
import java.net.*;
import java.nio.channels.*;
import java.util.concurrent.*;

/** What a blocked accept/read/write of a plain and of a channel socket answers to an interrupt, a close, a limit. */
public class ChProbe {

	interface Body {

		Object run() throws Exception;

	}

	static String desc(Throwable t) {
		return t.getClass().getName() + ": " + t.getMessage();
	}

	static Thread start(String kind, String label, Body body) {
		Runnable r = () -> {
			String out;
			try {
				out = "answered " + body.run();
			}
			catch (Throwable t) {
				out = "threw " + desc(t);
			}
			System.out.println("  [" + kind + "] " + label + " " + out + " interrupted=" + Thread.currentThread().isInterrupted());
		};
		return kind.equals("virtual") ? Thread.ofVirtual().start(r) : Thread.ofPlatform().daemon().start(r);
	}

	static ServerSocket listener(boolean channel) throws IOException {
		ServerSocket l = channel ? ServerSocketChannel.open().socket() : new ServerSocket();
		l.setReuseAddress(true);
		l.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
		return l;
	}

	static Socket client(boolean channel, int port) throws IOException {
		if (!channel) {
			return new Socket("127.0.0.1", port);
		}
		Socket s = SocketChannel.open().socket();
		s.connect(new InetSocketAddress("127.0.0.1", port));
		return s;
	}

	static void settle(Thread t, String what) throws Exception {
		t.join(1500);
		if (t.isAlive()) {
			System.out.println("  STILL BLOCKED after " + what);
		}
	}

	public static void main(String[] args) throws Exception {
		for (boolean channel : new boolean[] { false, true }) {
			for (String kind : new String[] { "platform", "virtual" }) {
				System.out.println("== " + (channel ? "channel" : "plain") + " " + kind);
				ServerSocket l = listener(channel);
				Thread t = start(kind, "accept/interrupt", l::accept);
				Thread.sleep(300);
				t.interrupt();
				settle(t, "interrupt");
				System.out.println("  listener closed=" + l.isClosed());
				ServerSocket l2 = listener(channel);
				t = start(kind, "accept/close", l2::accept);
				Thread.sleep(300);
				l2.close();
				settle(t, "close");
				ServerSocket l3 = listener(channel);
				l3.setSoTimeout(200);
				t = start(kind, "accept/timeout", l3::accept);
				settle(t, "timeout");
				l3.setSoTimeout(0);
				// reads
				Socket c = client(channel, l3.getLocalPort());
				Socket s = l3.accept();
				System.out.println("  accepted channel=" + (s.getChannel() != null) + " client channel=" + (c.getChannel() != null));
				t = start(kind, "read/interrupt", () -> s.getInputStream().read());
				Thread.sleep(300);
				t.interrupt();
				settle(t, "interrupt");
				System.out.println("  socket closed=" + s.isClosed());
				Socket c2 = client(channel, l3.getLocalPort());
				Socket s2 = l3.accept();
				t = start(kind, "read/close", () -> s2.getInputStream().read());
				Thread.sleep(300);
				s2.close();
				settle(t, "close");
				Socket c3 = client(channel, l3.getLocalPort());
				Socket s3 = l3.accept();
				s3.setSoTimeout(200);
				t = start(kind, "read/timeout", () -> s3.getInputStream().read());
				settle(t, "timeout");
				c3.getOutputStream().write(65);
				t = start(kind, "read/after-timeout", () -> s3.getInputStream().read());
				settle(t, "after timeout");
				s3.setSoTimeout(0);
				// a concurrent write while another thread reads
				Thread r = start(kind, "read/concurrent", () -> s3.getInputStream().read());
				Thread.sleep(200);
				t = start(kind, "write/while-other-reads", () -> {
					s3.getOutputStream().write(66);
					return "wrote";
				});
				settle(t, "concurrent write");
				System.out.println("  peer read " + c3.getInputStream().read());
				c3.getOutputStream().write(67);
				settle(r, "concurrent read");
				// close from another with unread data, write to a reset peer
				Socket c4 = client(channel, l3.getLocalPort());
				Socket s4 = l3.accept();
				c4.setSoLinger(true, 0);
				c4.close();
				Thread.sleep(100);
				t = start(kind, "read/reset", () -> s4.getInputStream().read());
				settle(t, "reset");
				t = start(kind, "write/reset", () -> {
					for (int i = 0; i < 4; i++) {
						s4.getOutputStream().write(new byte[10]);
						Thread.sleep(50);
					}
					return "wrote";
				});
				settle(t, "reset write");
				// interrupted status already set
				Socket c5 = client(channel, l3.getLocalPort());
				Socket s5 = l3.accept();
				t = start(kind, "write/already-interrupted", () -> {
					Thread.currentThread().interrupt();
					s5.getOutputStream().write(65);
					return "wrote";
				});
				settle(t, "already interrupted write");
				System.out.println("  s5 closed=" + s5.isClosed() + " peer reads " + c5.getInputStream().read());
				// blocked write
				Socket c6 = client(channel, l3.getLocalPort());
				Socket s6 = l3.accept();
				t = start(kind, "write/interrupt", () -> {
					byte[] b = new byte[1 << 20];
					for (int i = 0; i < 64; i++) {
						s6.getOutputStream().write(b);
					}
					return "wrote";
				});
				Thread.sleep(400);
				t.interrupt();
				settle(t, "interrupt write");
				s6.close();
				c6.close();
				// closed socket use
				try {
					s6.getInputStream();
				}
				catch (IOException ex) {
					System.out.println("  getInputStream closed " + desc(ex));
				}
				InputStream in2 = null;
				Socket c7 = client(channel, l3.getLocalPort());
				Socket s7 = l3.accept();
				in2 = s7.getInputStream();
				s7.close();
				try {
					in2.read();
				}
				catch (IOException ex) {
					System.out.println("  read closed " + desc(ex));
				}
				try {
					in2.available();
				}
				catch (IOException ex) {
					System.out.println("  available closed " + desc(ex));
				}
				System.out.println("  peer after close " + c7.getInputStream().read());
				l3.close();
				try {
					l3.accept();
				}
				catch (IOException ex) {
					System.out.println("  accept closed " + desc(ex));
				}
				try {
					client(channel, l3.getLocalPort());
				}
				catch (IOException ex) {
					System.out.println("  connect refused " + desc(ex));
				}
				try {
					ServerSocket busy = listener(channel);
					ServerSocket again = channel ? ServerSocketChannel.open().socket() : new ServerSocket();
					again.setReuseAddress(true);
					again.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), busy.getLocalPort()));
				}
				catch (IOException ex) {
					System.out.println("  bind busy " + desc(ex));
				}
				System.out.println("  l3 port after close " + l3.getLocalPort() + " addr " + l3.getInetAddress());
			}
		}
	}

}
