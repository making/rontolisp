import java.io.IOException;
import java.net.*;
import java.nio.channels.*;
import java.util.concurrent.*;

public class AcceptProbe {
    static ServerSocket listener() throws IOException {
        return new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
    }
    static Object timed(ServerSocket l, int ms) {
        try {
            l.setSoTimeout(ms);
            Socket s = l.accept();
            return s;
        } catch (IOException ex) {
            return ex.getClass().getName() + ": " + ex.getMessage();
        }
    }
    static Thread start(boolean virtual, Runnable r) {
        return virtual ? Thread.ofVirtual().start(r) : Thread.ofPlatform().daemon().start(r);
    }
    public static void main(String[] a) throws Exception {
        // 1. cost and text of a timed accept with nothing waiting
        for (boolean virtual : new boolean[] { false, true }) {
            FutureTask<String> task = new FutureTask<>(() -> {
                ServerSocket l = listener();
                timed(l, 1);
                long t0 = System.nanoTime();
                Object r = null;
                for (int i = 0; i < 100; i++) r = timed(l, 1);
                long t1 = System.nanoTime();
                String s = "1 virtual=" + virtual + " " + r + " mean us " + (t1 - t0) / 100 / 1000;
                l.close();
                return s;
            });
            start(virtual, task);
            System.out.println(task.get());
        }
        // 2. another thread is in an accept with no limit
        for (boolean av : new boolean[] { false, true }) for (boolean bv : new boolean[] { false, true }) {
            ServerSocket l = listener();
            CompletableFuture<Object> first = new CompletableFuture<>();
            start(av, () -> { try { first.complete(l.accept()); } catch (IOException ex) { first.complete(ex.toString()); } });
            Thread.sleep(200);
            FutureTask<String> b = new FutureTask<>(() -> {
                long t0 = System.nanoTime();
                Object r = timed(l, 1);
                return r + " after ms " + (System.nanoTime() - t0) / 1_000_000;
            });
            start(bv, b);
            String got;
            try { got = b.get(1, TimeUnit.SECONDS); } catch (TimeoutException ex) { got = "still waiting after 1 s"; }
            System.out.println("2 blocked virtual=" + av + " asking virtual=" + bv + " " + got + " first done " + first.isDone());
            try (Socket c = new Socket("127.0.0.1", l.getLocalPort())) {
                System.out.println("  first got " + (first.get(2, TimeUnit.SECONDS) instanceof Socket));
                try { System.out.println("  second " + b.get(2, TimeUnit.SECONDS)); } catch (TimeoutException ex) { System.out.println("  second still waiting"); }
            }
            l.close();
        }
        // 3/4. interrupted in a timed accept
        for (boolean virtual : new boolean[] { false, true }) {
            ServerSocket l = listener();
            CompletableFuture<Object> got = new CompletableFuture<>();
            Thread t = start(virtual, () -> { got.complete(timed(l, 700) + " interrupted=" + Thread.currentThread().isInterrupted()); });
            Thread.sleep(200);
            t.interrupt();
            System.out.println("3 virtual=" + virtual + " " + got.get(3, TimeUnit.SECONDS) + " closed=" + l.isClosed());
            l.close();
            // interrupted before
            ServerSocket l2 = listener();
            CompletableFuture<Object> got2 = new CompletableFuture<>();
            start(virtual, () -> { Thread.currentThread().interrupt(); got2.complete(timed(l2, 300) + " interrupted=" + Thread.currentThread().isInterrupted()); });
            System.out.println("4 virtual=" + virtual + " before: " + got2.get(3, TimeUnit.SECONDS) + " closed=" + l2.isClosed());
            l2.close();
        }
        // 5. a connection in the queue
        {
            ServerSocket l = listener();
            Socket c = new Socket("127.0.0.1", l.getLocalPort());
            long t0 = System.nanoTime();
            Object r = timed(l, 1);
            System.out.println("5 queued " + (r instanceof Socket) + " us " + (System.nanoTime() - t0) / 1000);
            l.close();
        }
        // 6. closed by another thread meanwhile
        for (boolean virtual : new boolean[] { false, true }) {
            ServerSocket l = listener();
            CompletableFuture<Object> got = new CompletableFuture<>();
            start(virtual, () -> got.complete(timed(l, 2000)));
            Thread.sleep(200);
            l.close();
            System.out.println("6 closed meanwhile virtual=" + virtual + " " + got.get(3, TimeUnit.SECONDS) + "; after: " + timed(l, 1));
        }
        // 7. the peer of a queued connection closed / reset before the accept
        for (boolean reset : new boolean[] { false, true }) {
            ServerSocket l = listener();
            Socket c = new Socket("127.0.0.1", l.getLocalPort());
            if (reset) c.setSoLinger(true, 0);
            c.close();
            Thread.sleep(50);
            Object r = timed(l, 100);
            String read = "";
            if (r instanceof Socket s) { try { read = " read " + s.getInputStream().read(); } catch (IOException ex) { read = " read " + ex.getMessage(); } }
            System.out.println("7 reset=" + reset + " " + (r instanceof Socket ? "socket" : r) + read);
            l.close();
        }
        // 8. a listener closed with a connection in its queue: what the peer reads
        {
            ServerSocket l = listener();
            Socket c = new Socket("127.0.0.1", l.getLocalPort());
            l.close();
            c.setSoTimeout(1000);
            String read;
            try { read = "" + c.getInputStream().read(); } catch (IOException ex) { read = ex.toString(); }
            System.out.println("8 queue dropped, peer reads " + read);
            ServerSocket l2 = listener();
            Socket c2 = new Socket("127.0.0.1", l2.getLocalPort());
            Socket taken = l2.accept();
            l2.close(); taken.close();
            c2.setSoTimeout(1000);
            try { read = "" + c2.getInputStream().read(); } catch (IOException ex) { read = ex.toString(); }
            System.out.println("8 taken and closed, peer reads " + read);
        }
    }
}
