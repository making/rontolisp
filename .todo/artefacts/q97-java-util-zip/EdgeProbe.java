import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.zip.*;

public class EdgeProbe {
    static void t(String label, java.util.concurrent.Callable<Object> c) {
        try { System.out.println(label + ": " + c.call()); }
        catch (Throwable e) { System.out.println(label + ": THREW " + e.getClass().getName() + ": " + e.getMessage()); }
    }
    static byte[] deflate(byte[] plain, boolean nowrap) {
        Deflater d = new Deflater(6, nowrap); d.setInput(plain); d.finish();
        byte[] o = new byte[plain.length + 64]; int n = d.deflate(o); d.end();
        return Arrays.copyOf(o, n);
    }
    static byte[] gzip(byte[] plain) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(b)) { g.write(plain); }
        return b.toByteArray();
    }
    static byte[] concat(byte[]... ps) { ByteArrayOutputStream b = new ByteArrayOutputStream(); for (byte[] p : ps) b.writeBytes(p); return b.toByteArray(); }
    static String st(Inflater inf) { return "totalIn=" + inf.getTotalIn() + " totalOut=" + inf.getTotalOut() + " rem=" + inf.getRemaining() + " needIn=" + inf.needsInput() + " needDict=" + inf.needsDictionary() + " fin=" + inf.finished() + " adler=" + inf.getAdler(); }
    public static void main(String[] a) throws Exception {
        byte[] plain = "hello hello hello world".getBytes();
        byte[] z = deflate(plain, false);
        System.out.println("== inflate len0 ==");
        Inflater inf = new Inflater();
        inf.setInput(z);
        System.out.println("before: " + st(inf));
        byte[] out = new byte[100];
        System.out.println("len0 k=" + inf.inflate(out, 0, 0) + " after: " + st(inf));
        System.out.println("len0 again k=" + inf.inflate(out, 0, 0) + " after: " + st(inf));
        System.out.println("empty array k=" + inf.inflate(new byte[0]) + " after: " + st(inf));
        System.out.println("normal k=" + inf.inflate(out, 0, 100) + " after: " + st(inf));
        Inflater raw = new Inflater(true);
        byte[] r = deflate(plain, true);
        raw.setInput(r);
        System.out.println("raw before: " + st(raw));
        System.out.println("raw len0 k=" + raw.inflate(out, 0, 0) + " after: " + st(raw));
        // and with off out of range len0
        try { inf.inflate(out, 0, 0); } catch (Throwable e) { System.out.println("len0 ok"); }

        System.out.println("== inflate len0 when output buffer param invalid ==");
        Inflater fresh = new Inflater();
        t("len0 bad off", () -> fresh.inflate(new byte[5], 6, 0));
        t("len0 neg len", () -> fresh.inflate(new byte[5], 0, -1));
        t("null len0", () -> fresh.inflate((byte[]) null, 0, 0));

        System.out.println("== setInput ByteBuffer position ==");
        t("bb pos2", () -> {
            Inflater i = new Inflater();
            ByteBuffer b = ByteBuffer.wrap(z);
            b.position(2);
            i.setInput(b);
            return "pos=" + b.position() + " rem=" + i.getRemaining() + " " + st(i);
        });
        t("bb readonly", () -> {
            Inflater i = new Inflater();
            ByteBuffer b = ByteBuffer.wrap(z).asReadOnlyBuffer();
            i.setInput(b);
            return "pos=" + b.position() + " rem=" + i.getRemaining();
        });
        t("bb null", () -> { new Inflater().setInput((ByteBuffer) null); return "ok"; });

        System.out.println("== setDictionary ==");
        byte[] dict = plain;
        byte[] dz = deflateDict(dict, "hello world hello world".getBytes());
        t("wrong dict", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50]; i.inflate(o);
            String before = st(i);
            try { i.setDictionary("wrong dictionary".getBytes()); } catch (Throwable e) { return before + " -> THREW " + e.getClass().getName() + ":" + e.getMessage() + " after " + st(i); }
            return before + " -> ok " + st(i);
        });
        t("empty dict", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50]; i.inflate(o);
            i.setDictionary(new byte[0]);
            return st(i);
        });
        t("right dict partial slice", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50]; i.inflate(o);
            i.setDictionary(dict, 1, dict.length - 1);
            return st(i);
        });
        t("bytebuffer dict pos", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50]; i.inflate(o);
            ByteBuffer b = ByteBuffer.wrap(dict);
            i.setDictionary(b);
            return "ok " + st(i) + " bbpos=" + b.position();
        });
        t("bytebuffer dict null", () -> { Inflater i = new Inflater(); i.setDictionary((ByteBuffer) null); return "ok"; });
        t("setDictionary twice", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50]; i.inflate(o);
            i.setDictionary(dict);
            try { i.setDictionary(dict); } catch (Throwable e) { return "second threw " + e.getClass().getName() + ":" + e.getMessage(); }
            return "second ok " + st(i);
        });
        t("inflate after wrong dict then right", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50]; i.inflate(o);
            try { i.setDictionary(new byte[3]); } catch (IllegalArgumentException e) { }
            i.setDictionary(dict);
            int k = i.inflate(o);
            return "k=" + k + " " + st(i);
        });

        System.out.println("== gzip read chunk sizes ==");
        byte[] g1 = gzip("first".getBytes());
        byte[] g2 = gzip("second".getBytes());
        byte[] two = concat(g1, g2);
        t("single read 512 two members", () -> {
            GZIPInputStream g = new GZIPInputStream(new ByteArrayInputStream(two));
            byte[] b = new byte[512];
            int n = g.read(b);
            return "n=" + n + " text=" + new String(b, 0, n);
        });
        t("single read 6 two members", () -> {
            GZIPInputStream g = new GZIPInputStream(new ByteArrayInputStream(two));
            byte[] b = new byte[6];
            int n = g.read(b);
            return "n=" + n + " text=" + new String(b, 0, n);
        });
        t("single read 5 then 512", () -> {
            GZIPInputStream g = new GZIPInputStream(new ByteArrayInputStream(two));
            byte[] b = new byte[5];
            int n = g.read(b);
            String s = "n=" + n + " text=" + new String(b, 0, n);
            byte[] c = new byte[512];
            int m = g.read(c);
            return s + " then m=" + m + " text=" + new String(c, 0, Math.max(m,0));
        });
        t("single read 4 two members avail0 buf512", () -> {
            InputStream in = new FilterInputStream(new ByteArrayInputStream(two)) {
                public int available() { return 0; }
            };
            GZIPInputStream g = new GZIPInputStream(in, 512);
            byte[] b = new byte[4];
            int n = g.read(b);
            String s = "n=" + n + " text=" + new String(b, 0, n);
            byte[] c = new byte[512];
            int m = g.read(c);
            return s + " then m=" + m + " text=" + new String(c, 0, Math.max(m,0));
        });
        // Determine buffer 'n > 26' rule boundary: modify trailer padding? We control available=0 and buf size.
        // Construct stream with first member and second where leftover after trailer varies; use big first member to control last fill size.
        for (int pad : new int[]{0, 1, 2, 10, 40}) {
            byte[] body1 = new byte[1];
            Arrays.fill(body1, (byte)'x');
            // make payload incompressible-ish of length L to control compressed size
            byte[] p = new byte[pad + 20];
            new Random(pad).nextBytes(p);
            byte[] gg1 = gzip(p);
            byte[] gg2 = gzip("tail".getBytes());
            byte[] all = concat(gg1, gg2);
            t("avail0 buf512 garble len=" + all.length + " p=" + p.length, () -> {
                InputStream in = new FilterInputStream(new ByteArrayInputStream(all)) {
                    public int available() { return 0; }
                };
                GZIPInputStream g = new GZIPInputStream(in, 512);
                byte[] b = new byte[200];
                int n = g.read(b);
                byte[] c = new byte[200];
                int m = g.read(c);
                return "n=" + n + " m=" + m + " total=" + (n + m) + " textEnd=" + new String(c, 0, Math.max(m,0));
            });
        }
        // exact n threshold: stream where last fill n is controllable with buf length 30 (n<=30).
        for (int bufsize : new int[]{25, 26, 27, 28, 29, 30, 31}) {
            byte[] gz1 = gzip(new byte[0]);
            byte[] gz2 = gzip("x".getBytes());
            byte[] all = concat(gz1, gz2);
            t("empty1+x buf=" + bufsize + " avail0", () -> {
                InputStream in = new FilterInputStream(new ByteArrayInputStream(all)) {
                    public int available() { return 0; }
                };
                GZIPInputStream g = new GZIPInputStream(in, bufsize);
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] bb = new byte[100]; int n;
                while ((n = g.read(bb)) >= 0) b.write(bb, 0, n);
                return b.size() + ":" + b.toString() + " (all=" + all.length + ")";
            });
        }
        System.out.println("== gzip next member errors ==");
        byte[] badBody2 = concat(g1, Arrays.copyOf(g2, g2.length - 5));
        t("second cut body avail1", () -> readAll(new GZIPInputStream(new FilterInputStream(new ByteArrayInputStream(badBody2)) { public int available() { return 1; } })));
        t("second cut body avail0 buf512", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(badBody2))));
        byte[] badTrailer2 = concat(g1, g2); badTrailer2[badTrailer2.length - 8] ^= 1;
        t("second bad trailer avail0", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(badTrailer2))));
        t("second bad trailer avail1", () -> readAll(new GZIPInputStream(new FilterInputStream(new ByteArrayInputStream(badTrailer2)) { public int available() { return 1; } })));
        // second header with fextra cut after member: should be ignored?
        byte[] cutHdr2 = concat(g1, new byte[]{0x1f,(byte)0x8b,8,4,0,0,0,0,0,3, 2,0, 65});
        t("second hdr cut mid fextra avail1", () -> readAll(new GZIPInputStream(new FilterInputStream(new ByteArrayInputStream(cutHdr2)) { public int available() { return 1; } })));
        System.out.println("== gzip flag/header order ==");
        // bad magic + bad method: which message?
        t("bad magic bad method", () -> new GZIPInputStream(new ByteArrayInputStream(new byte[]{0x1f,0x00,7,0,0,0,0,0,0,0})));
        // cut after magic but bad method check comes before read rest? lengths
        // FTEXT only header then no body
        t("ftext only header ok", () -> new GZIPInputStream(new ByteArrayInputStream(new byte[]{0x1f,(byte)0x8b,8,1,0,0,0,0,0,3})));
        // mtime xfl os arbitrary?
        t("os/mtime arbitrary", () -> new GZIPInputStream(new ByteArrayInputStream(new byte[]{0x1f,(byte)0x8b,8,0,(byte)0xff,(byte)0xff,(byte)0xff,(byte)0xff,2,99})));
        // fextra size read partial
        t("fextra trunc size", () -> new GZIPInputStream(new ByteArrayInputStream(new byte[]{0x1f,(byte)0x8b,8,4,0,0,0,0,0,3, 1})));
        t("fextra trunc data", () -> new GZIPInputStream(new ByteArrayInputStream(new byte[]{0x1f,(byte)0x8b,8,4,0,0,0,0,0,3, 2,0, 65})));
        t("fname unterminated", () -> new GZIPInputStream(new ByteArrayInputStream(new byte[]{0x1f,(byte)0x8b,8,8,0,0,0,0,0,3, 65})));
        t("fcomment unterminated", () -> new GZIPInputStream(new ByteArrayInputStream(new byte[]{0x1f,(byte)0x8b,8,16,0,0,0,0,0,3, 65})));
        // header crc using trailing FHCRC but short
        t("fhcrc short", () -> new GZIPInputStream(new ByteArrayInputStream(new byte[]{0x1f,(byte)0x8b,8,2,0,0,0,0,0,3, 1})));
        System.out.println("== InflaterInputStream read loop ==");
        t("iis read with len big returns how many", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Deflater d = new Deflater(); d.setInput(new byte[1000]); d.finish();
            byte[] o = new byte[2000]; int n = d.deflate(o); d.end();
            byte[] zd = Arrays.copyOf(o, n);
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(zd));
            byte[] buf = new byte[5000];
            int k = s.read(buf);
            return "k=" + k + " available=" + s.available();
        });
        t("iis read small buf returns", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Deflater d = new Deflater(); d.setInput(new byte[1000]); d.finish();
            byte[] o = new byte[2000]; int n = d.deflate(o); d.end();
            byte[] zd = Arrays.copyOf(o, n);
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(zd), new Inflater(), 64);
            byte[] buf = new byte[10];
            int k = s.read(buf);
            return "k=" + k;
        });
    }
    static byte[] deflateDict(byte[] dict, byte[] data) {
        Deflater d = new Deflater(6, false); d.setDictionary(dict); d.setInput(data); d.finish();
        byte[] o = new byte[200]; int n = d.deflate(o); d.end();
        return Arrays.copyOf(o, n);
    }
    static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[512]; int n;
        while ((n = in.read(buf)) >= 0) b.write(buf, 0, n);
        return b.size() + ":" + b.toString();
    }
}
