import java.io.*;
import java.util.*;
import java.util.zip.*;

// What InflaterInputStream and GZIPInputStream ask of the stream under them, and when: a
// stream of the program's own notes each call it gets.
public class Beneath {

    static byte[] deflate(byte[] plain, boolean nowrap) {
        Deflater d = new Deflater(6, nowrap);
        d.setInput(plain);
        d.finish();
        byte[] out = new byte[plain.length + 64];
        int n = d.deflate(out);
        d.end();
        return Arrays.copyOf(out, n);
    }

    static byte[] gzip(String plain) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(b)) {
            g.write(plain.getBytes());
        }
        return b.toByteArray();
    }

    static byte[] concat(byte[]... ps) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] p : ps) {
            b.writeBytes(p);
        }
        return b.toByteArray();
    }

    /** Gives at most {@code chunk} octets a read, answers {@code avail} (or what is left). */
    static final class Noting extends InputStream {

        final byte[] data;

        final int chunk;

        final int avail;

        int pos;

        final List<String> calls = new ArrayList<>();

        Noting(byte[] data, int chunk, int avail) {
            this.data = data;
            this.chunk = chunk;
            this.avail = avail;
        }

        public int read() {
            int r = this.pos < this.data.length ? this.data[this.pos++] & 0xff : -1;
            this.calls.add("read()=" + r);
            return r;
        }

        public int read(byte[] b, int off, int len) {
            int n = Math.min(Math.min(len, this.chunk), this.data.length - this.pos);
            if (n <= 0 && len > 0) {
                n = -1;
            }
            else {
                System.arraycopy(this.data, this.pos, b, off, n);
                this.pos += n;
            }
            this.calls.add("read(" + off + "," + len + ")=" + n);
            return n;
        }

        public long skip(long n) {
            this.calls.add("skip(" + n + ")");
            return 0;
        }

        public int available() {
            int a = this.avail < 0 ? this.data.length - this.pos : this.avail;
            this.calls.add("available()=" + a);
            return a;
        }

        public void close() {
            this.calls.add("close()");
        }

        String take() {
            StringBuilder text = new StringBuilder();
            String last = null;
            int times = 0;
            for (String call : this.calls) {
                if (call.equals(last)) {
                    times++;
                    continue;
                }
                if (times > 1) {
                    text.append(" x").append(times);
                }
                text.append(text.isEmpty() ? "" : " ").append(call);
                last = call;
                times = 1;
            }
            if (times > 1) {
                text.append(" x").append(times);
            }
            this.calls.clear();
            return text + " | at " + this.pos + " of " + this.data.length;
        }

    }

    interface Step {

        Object run() throws Exception;

    }

    static void step(String label, Noting in, Step step) {
        Object answer;
        try {
            answer = step.run();
        }
        catch (Throwable e) {
            answer = "THREW " + e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println("  " + label + " -> " + answer + "   asked: " + in.take());
    }

    static String text(InputStream in, int size) throws IOException {
        byte[] b = new byte[size];
        int n = in.read(b, 0, size);
        return n < 0 ? "" + n : n + " " + new String(b, 0, n);
    }

    public static void main(String[] args) throws Exception {
        byte[] plain = "hello hello hello world".getBytes();
        byte[] z = deflate(plain, false);

        for (int which = 0; which < 3; which++) {
            Noting in = new Noting(z, 1000, -1);
            InflaterInputStream s = which == 0 ? new InflaterInputStream(in)
                    : which == 1 ? new InflaterInputStream(in, new Inflater()) : new InflaterInputStream(in, new Inflater(), 7);
            System.out.println("zlib, constructor " + which);
            step("made", in, () -> "");
            step("read(b,0,100)", in, () -> text(s, 100));
            step("read(b,0,100)", in, () -> text(s, 100));
            step("available", in, () -> s.available());
            step("close", in, () -> {
                s.close();
                return "";
            });
            step("close", in, () -> {
                s.close();
                return "";
            });
        }

        System.out.println("zlib, no octet asked");
        Noting none = new Noting(z, 1000, -1);
        InflaterInputStream ns = new InflaterInputStream(none);
        step("read(b,0,0)", none, () -> ns.read(new byte[4], 0, 0));
        step("skip(0)", none, () -> ns.skip(0));
        step("available", none, () -> ns.available());

        System.out.println("zlib, cut");
        Noting cut = new Noting(Arrays.copyOf(z, z.length - 3), 1000, -1);
        InflaterInputStream cs = new InflaterInputStream(cut);
        step("read(b,0,100)", cut, () -> text(cs, 100));
        step("available", cut, () -> cs.available());
        step("read(b,0,100)", cut, () -> text(cs, 100));
        step("available", cut, () -> cs.available());
        step("read(b,0,100)", cut, () -> text(cs, 100));
        step("read(b,0,0)", cut, () -> cs.read(new byte[4], 0, 0));

        System.out.println("zlib, malformed");
        Noting bad = new Noting(new byte[] {0x79, (byte) 0x9c, 1, 2, 3}, 1000, -1);
        InflaterInputStream bs = new InflaterInputStream(bad);
        step("read(b,0,100)", bad, () -> text(bs, 100));
        step("available", bad, () -> bs.available());
        step("read(b,0,100)", bad, () -> text(bs, 100));
        step("skip(3)", bad, () -> bs.skip(3));

        byte[] one = gzip("first");
        byte[] two = concat(one, gzip("second"));
        for (int size : new int[] {-1, 512, 9, 25}) {
            for (int avail : new int[] {-1, 0}) {
                for (byte[] data : List.of(one, two)) {
                    Noting in = new Noting(data, 1000, avail);
                    System.out.println("gzip, size " + size + ", " + (data == one ? "one member" : "two members") + ", available "
                            + (avail < 0 ? "what is left" : avail));
                    GZIPInputStream[] s = new GZIPInputStream[1];
                    step("make", in, () -> {
                        s[0] = size < 0 ? new GZIPInputStream(in) : new GZIPInputStream(in, size);
                        return "";
                    });
                    step("available", in, () -> s[0].available());
                    step("read(b,0,5)", in, () -> text(s[0], 5));
                    step("available", in, () -> s[0].available());
                    step("read(b,0,0)", in, () -> s[0].read(new byte[1], 0, 0));
                    step("read(b,0,100)", in, () -> text(s[0], 100));
                    step("available", in, () -> s[0].available());
                    step("read(b,0,100)", in, () -> text(s[0], 100));
                    step("read(b,0,100)", in, () -> text(s[0], 100));
                    step("close", in, () -> {
                        s[0].close();
                        return "";
                    });
                    step("close", in, () -> {
                        s[0].close();
                        return "";
                    });
                }
            }
        }

        System.out.println("gzip, a header refused");
        Noting refused = new Noting(new byte[] {0x1f, 0, 8, 0, 0, 0, 0, 0, 0, 0, 1, 2, 3}, 1000, -1);
        step("make", refused, () -> new GZIPInputStream(refused));
        Noting shorter = new Noting(Arrays.copyOf(one, 9), 1000, -1);
        step("make", shorter, () -> new GZIPInputStream(shorter));
    }

}
