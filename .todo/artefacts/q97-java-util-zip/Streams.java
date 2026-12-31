import java.io.*;
import java.util.*;
import java.util.zip.*;

// What a subclass and a caller of InflaterInputStream and GZIPInputStream see: the protected
// fields at each step, an overridden fill(), what comes first of octets and an exception, a
// stream beneath that fails, answers no octet or fails to close.
public class Streams {

    static byte[] deflate(byte[] plain, boolean nowrap, byte[] dictionary) {
        Deflater d = new Deflater(6, nowrap);
        if (dictionary != null) {
            d.setDictionary(dictionary);
        }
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

    static byte[] octets(int... values) {
        byte[] b = new byte[values.length];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) values[i];
        }
        return b;
    }

    interface Step {

        Object run() throws Exception;

    }

    static void step(String label, Step step) {
        Object answer;
        try {
            answer = step.run();
        }
        catch (Throwable e) {
            answer = "THREW " + e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println("  " + label + " -> " + answer);
    }

    static String text(InputStream in, int size) throws IOException {
        byte[] b = new byte[size];
        int n = in.read(b, 0, size);
        return n < 0 ? "" + n : n + " " + new String(b, 0, n);
    }

    static String state(Inflater inf) {
        return "inf rem=" + inf.getRemaining() + " in=" + inf.getBytesRead() + " out=" + inf.getBytesWritten() + " fin="
                + inf.finished() + " needs=" + inf.needsInput();
    }

    static class Plain extends InflaterInputStream {

        Plain(InputStream in, Inflater inf, int size) {
            super(in, inf, size);
        }

        String look() {
            return "len=" + this.len + " buf=" + this.buf.length + " " + state(this.inf);
        }

        void more() throws IOException {
            fill();
        }

        Inflater inflater() {
            return this.inf;
        }

    }

    static class Zipped extends GZIPInputStream {

        int fills;

        Zipped(InputStream in, int size) throws IOException {
            super(in, size);
        }

        protected void fill() throws IOException {
            super.fill();
            this.fills++;
        }

        String look() {
            return "crc=" + this.crc.getValue() + " eos=" + this.eos + " len=" + this.len + " buf=" + this.buf.length + " "
                    + state(this.inf) + " fills=" + this.fills;
        }

        String fields() {
            return "crc=" + this.crc.getValue() + " eos=" + this.eos + " len=" + this.len;
        }

    }

    public static void main(String[] args) throws Exception {
        byte[] plain = "hello hello hello world".getBytes();
        byte[] z = deflate(plain, false, null);
        byte[] r = deflate(plain, true, null);
        byte[] one = gzip("first");
        byte[] two = concat(one, gzip("second"));

        System.out.println("InflaterInputStream, what a subclass sees");
        Plain p = new Plain(new ByteArrayInputStream(concat(z, octets(9, 9))), new Inflater(), 16);
        step("made", p::look);
        step("read 5", () -> text(p, 5) + " | " + p.look());
        step("read 100", () -> text(p, 100) + " | " + p.look());
        step("read 100", () -> text(p, 100) + " | " + p.look());
        step("read 100", () -> text(p, 100) + " | " + p.look());
        Plain q = new Plain(new ByteArrayInputStream(Arrays.copyOf(z, 10)), new Inflater(), 16);
        step("cut: read 100", () -> text(q, 100) + " | " + q.look());
        step("cut: read 100", () -> text(q, 100));
        step("cut: then", q::look);
        Plain f = new Plain(new ByteArrayInputStream(z), new Inflater(), 512);
        step("fill() called by the subclass", () -> {
            f.more();
            return f.look();
        });
        step("then read", () -> text(f, 100));
        step("fill() at the end", () -> {
            f.more();
            return f.look();
        });
        step("then", f::look);

        System.out.println("a fill() of the subclass");
        step("sets buf and len, gives inf nothing", () -> {
            int[] calls = {0};
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(z), new Inflater(), 64) {
                protected void fill() throws IOException {
                    if (calls[0]++ > 3) {
                        throw new IOException("asked again");
                    }
                    this.len = this.in.read(this.buf, 0, this.buf.length);
                }
            };
            return text(s, 100);
        });
        step("gives inf its own octets", () -> {
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(new byte[0]), new Inflater(), 64) {
                protected void fill() throws IOException {
                    this.inf.setInput(z);
                }
            };
            return text(s, 100) + " then " + text(s, 100);
        });
        step("a dummy octet after a raw stream", () -> {
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(r), new Inflater(true), 8) {
                boolean over;

                protected void fill() throws IOException {
                    if (this.over) {
                        throw new EOFException("twice");
                    }
                    this.len = this.in.read(this.buf, 0, this.buf.length);
                    if (this.len == -1) {
                        this.buf[0] = 0;
                        this.len = 1;
                        this.over = true;
                    }
                    this.inf.setInput(this.buf, 0, this.len);
                }
            };
            return new String(s.readAllBytes());
        });

        System.out.println("GZIPInputStream, what a subclass sees");
        for (int size : new int[] {512, 9}) {
            System.out.println(" two members, buffer " + size);
            Zipped[] g = new Zipped[1];
            step("made", () -> {
                g[0] = new Zipped(new ByteArrayInputStream(two), size);
                return g[0].look();
            });
            step("read 2", () -> text(g[0], 2) + " | " + g[0].look());
            step("read 3", () -> text(g[0], 3) + " | " + g[0].look());
            step("read 100", () -> text(g[0], 100) + " | " + g[0].look());
            step("read 100", () -> text(g[0], 100) + " | " + g[0].look());
            step("read 100", () -> text(g[0], 100) + " | " + g[0].look());
            step("close", () -> {
                g[0].close();
                return g[0].fields();
            });
        }

        System.out.println("octets or the exception first");
        byte[] storedThenBad = octets(0, 3, 0, 0xfc, 0xff, 'a', 'b', 'c', 7, 0, 0, 0);
        for (int size : new int[] {100, 3, 2}) {
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(storedThenBad), new Inflater(true));
            step("raw, abc then a bad block: read " + size, () -> text(s, size));
            step("  again", () -> text(s, size));
            step("  again", () -> text(s, size));
        }
        byte[] badCheck = z.clone();
        badCheck[badCheck.length - 1] ^= 1;
        for (int size : new int[] {100, 23, 22}) {
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(badCheck));
            step("zlib, a bad check: read " + size, () -> text(s, size));
            step("  again", () -> text(s, size));
            step("  again", () -> text(s, size));
        }
        byte[] badTrailer = one.clone();
        badTrailer[badTrailer.length - 8] ^= 1;
        for (int size : new int[] {100, 5, 4}) {
            Zipped s = new Zipped(new ByteArrayInputStream(badTrailer), 512);
            step("gzip, a bad trailer: read " + size, () -> text(s, size) + " " + s.fields());
            step("  again", () -> text(s, size));
            step("  again", () -> text(s, size));
            step("  available", () -> s.available() + " " + s.fields());
        }
        Zipped cutTrailer = new Zipped(new ByteArrayInputStream(Arrays.copyOf(one, one.length - 3)), 512);
        step("gzip, a cut trailer: read 100", () -> text(cutTrailer, 100));
        step("  again", () -> text(cutTrailer, 100));
        step("  again", () -> text(cutTrailer, 100));
        step("  then", () -> cutTrailer.available() + " " + cutTrailer.fields());
        Zipped cutBody = new Zipped(new ByteArrayInputStream(Arrays.copyOf(one, one.length - 11)), 512);
        step("gzip, a cut body: read 100", () -> text(cutBody, 100));
        step("  again", () -> text(cutBody, 100));
        step("  again", () -> text(cutBody, 100));
        byte[] secondBadBlock = concat(one, octets(0x1f, 0x8b, 8, 0, 0, 0, 0, 0, 0, 0), storedThenBad, new byte[20]);
        Zipped sb = new Zipped(new ByteArrayInputStream(secondBadBlock), 512);
        step("gzip, a bad block in the second member: read 100", () -> text(sb, 100));
        step("  again", () -> text(sb, 100));
        step("  again", () -> text(sb, 100));

        System.out.println("a second member whose header is malformed");
        for (Map.Entry<String, byte[]> e : new TreeMap<>(Map.of("method 7", octets(0x1f, 0x8b, 7, 0, 0, 0, 0, 0, 0, 0),
                "header check wrong", octets(0x1f, 0x8b, 8, 2, 0, 0, 0, 0, 0, 0, 1, 1), "zeros", new byte[12])).entrySet()) {
            Zipped s = new Zipped(new ByteArrayInputStream(concat(one, e.getValue(), new byte[30])), 512);
            step(e.getKey() + ": all", () -> new String(s.readAllBytes()) + " " + s.fields());
        }

        System.out.println("a stream beneath that throws");
        for (int at : new int[] {5, 12, 20, 25, 27, 40}) {
            InputStream in = new InputStream() {
                int pos;

                public int read() throws IOException {
                    if (this.pos == at) {
                        throw new IOException("boom at " + at);
                    }
                    return this.pos < two.length ? two[this.pos++] & 0xff : -1;
                }

                public int read(byte[] b, int off, int len) throws IOException {
                    int c = read();
                    if (c < 0) {
                        return -1;
                    }
                    b[off] = (byte) c;
                    return 1;
                }

                public int available() {
                    return 1;
                }
            };
            step("at " + at, () -> {
                StringBuilder all = new StringBuilder();
                GZIPInputStream s = new GZIPInputStream(in, 4);
                try {
                    int c;
                    while ((c = s.read()) >= 0) {
                        all.append((char) c);
                    }
                    return all + " and the end";
                }
                catch (IOException e) {
                    return all + " then " + e;
                }
            });
        }

        System.out.println("a stream beneath that answers no octet");
        for (int what = 0; what < 2; what++) {
            byte[] data = what == 0 ? z : one;
            InputStream in = new InputStream() {
                int pos;

                int turn;

                public int read() {
                    return this.pos < data.length ? data[this.pos++] & 0xff : -1;
                }

                public int read(byte[] b, int off, int len) {
                    if (this.turn++ % 2 == 0) {
                        return 0;
                    }
                    int c = read();
                    if (c < 0) {
                        return -1;
                    }
                    b[off] = (byte) c;
                    return 1;
                }
            };
            int kind = what;
            step(what == 0 ? "zlib" : "gzip", () -> new String((kind == 0 ? new InflaterInputStream(in) : new GZIPInputStream(in)).readAllBytes()));
        }

        System.out.println("a preset dictionary");
        byte[] dictionary = "hello world".getBytes();
        byte[] zd = deflate(plain, false, dictionary);
        Plain d = new Plain(new ByteArrayInputStream(zd), new Inflater(), 512);
        step("available", d::available);
        step("read 100", () -> text(d, 100) + " needs a dictionary: " + d.inflater().needsDictionary());
        step("available", d::available);
        step("read()", d::read);
        step("skip(3)", () -> d.skip(3));
        step("given it: read 100", () -> {
            d.inflater().setDictionary(dictionary);
            return "available " + d.available() + " " + text(d, 100);
        });
        step("read 100", () -> text(d, 100));

        System.out.println("closing");
        for (int kind = 0; kind < 3; kind++) {
            int[] closes = {0};
            InputStream in = new ByteArrayInputStream(kind == 2 ? one : z) {
                public void close() throws IOException {
                    closes[0]++;
                    throw new IOException("close " + closes[0]);
                }
            };
            Inflater given = new Inflater();
            InflaterInputStream s = kind == 0 ? new InflaterInputStream(in) : kind == 1 ? new InflaterInputStream(in, given) : new GZIPInputStream(in);
            String name = List.of("own Inflater", "given Inflater", "gzip").get(kind);
            step(name + ": close", () -> {
                s.close();
                return "";
            });
            step("  read", s::read);
            step("  close", () -> {
                s.close();
                return "";
            });
            step("  given still open", () -> given.getBytesRead());
            step("  closes", () -> closes[0]);
        }
        InflaterInputStream c = new InflaterInputStream(new ByteArrayInputStream(z));
        c.close();
        step("closed: read(null,0,1)", () -> c.read(null, 0, 1));
        step("closed: read(b,0,2) of one", () -> c.read(new byte[1], 0, 2));
        step("closed: skip(-1)", () -> c.skip(-1));
        step("closed: skip(0)", () -> c.skip(0));
        step("closed: skip(1)", () -> c.skip(1));
        step("closed: mark, markSupported", () -> {
            c.mark(1);
            return c.markSupported();
        });
        step("closed: reset", () -> {
            c.reset();
            return "";
        });
        GZIPInputStream cg = new GZIPInputStream(new ByteArrayInputStream(one));
        cg.close();
        step("gzip closed: read(b,0,0)", () -> cg.read(new byte[1], 0, 0));
        step("gzip closed: read(null,0,1)", () -> cg.read(null, 0, 1));
        step("gzip closed: skip(0)", () -> cg.skip(0));

        System.out.println("at the end");
        InflaterInputStream e = new InflaterInputStream(new ByteArrayInputStream(z));
        e.readAllBytes();
        step("read(b,0,0)", () -> e.read(new byte[1], 0, 0));
        step("read(null,0,1)", () -> e.read(null, 0, 1));
        step("read(b,0,2) of one", () -> e.read(new byte[1], 0, 2));
        step("skip(1)", () -> e.skip(1));
        GZIPInputStream eg = new GZIPInputStream(new ByteArrayInputStream(one));
        eg.readAllBytes();
        step("gzip read(b,0,0)", () -> eg.read(new byte[1], 0, 0));
        step("gzip read(null,0,1)", () -> eg.read(null, 0, 1));
        step("gzip read(b,0,2) of one", () -> eg.read(new byte[1], 0, 2));

        System.out.println("others");
        step("the octet ff read as", () -> new InflaterInputStream(new ByteArrayInputStream(deflate(octets(0xff), false, null))).read());
        step("skip past an int", () -> new InflaterInputStream(new ByteArrayInputStream(z)).skip(Long.MAX_VALUE));
        step("a given inflater with input", () -> {
            Inflater inf = new Inflater();
            inf.setInput(z);
            return text(new InflaterInputStream(new ByteArrayInputStream(new byte[0]), inf), 100);
        });
        step("read() calls the subclass's read(b,off,len)", () -> {
            int[] n = {0};
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(z)) {
                public int read(byte[] b, int off, int len) throws IOException {
                    n[0]++;
                    return super.read(b, off, len);
                }
            };
            s.read();
            int afterRead = n[0];
            s.skip(3);
            return afterRead + ", with skip(3) " + n[0];
        });
        step("a null stream in a subclass's constructor", () -> new GZIPInputStream(null, 0));
        step("a null inflater and size 0", () -> new InflaterInputStream(new ByteArrayInputStream(z), null, 0));
    }

}
