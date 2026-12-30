import java.io.*;
import java.util.*;
import java.util.zip.*;

public class StreamsProbe {
    static byte[] deflate(byte[] plain, boolean nowrap) {
        Deflater d = new Deflater(6, nowrap);
        d.setInput(plain); d.finish();
        byte[] out = new byte[plain.length + 64];
        int n = d.deflate(out); d.end();
        return Arrays.copyOf(out, n);
    }
    static byte[] gzip(byte[] plain) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(b)) { g.write(plain); }
        return b.toByteArray();
    }
    static class Avail extends FilterInputStream {
        int a;
        Avail(InputStream in, int a) { super(in); this.a = a; }
        public int available() { return a; }
    }
    static void t(String label, Callable c) { try { System.out.println(label + ": " + c.call()); } catch (Throwable e) { System.out.println(label + ": THREW " + e.getClass().getName() + ": " + e.getMessage()); } }
    interface Callable { Object call() throws Exception; }
    static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[512];
        int n;
        while ((n = in.read(buf)) >= 0) b.write(buf, 0, n);
        return b.toString() + " [" + b.size() + "]";
    }
    public static void main(String[] a) throws Exception {
        byte[] plain = "hello hello hello world".getBytes();
        byte[] z = deflate(plain, false);
        byte[] raw = deflate(plain, true);
        byte[] gz = gzip(plain);

        System.out.println("== InflaterInputStream ctor ==");
        t("null in", () -> new InflaterInputStream(null));
        t("null inf", () -> new InflaterInputStream(new ByteArrayInputStream(z), (Inflater) null));
        t("null inf size", () -> new InflaterInputStream(new ByteArrayInputStream(z), (Inflater) null, 4));
        t("size 0", () -> new InflaterInputStream(new ByteArrayInputStream(z), new Inflater(), 0));
        t("size -1", () -> new InflaterInputStream(new ByteArrayInputStream(z), new Inflater(), -1));
        t("size 1", () -> { InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(z), new Inflater(), 1); return readAll(s); });
        t("end via ctor inflater?", () -> { Inflater f = new Inflater(); InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(z), f); readAll(s); s.close(); return "fin=" + f.finished(); });
        t("close calls inflater end?", () -> {
            Inflater f = new Inflater();
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(z), f);
            s.close();
            try { f.getBytesRead(); return "still open"; } catch (IllegalStateException e) { return "ended: " + e.getMessage(); }
        });

        System.out.println("== InflaterInputStream read ==");
        InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(z));
        System.out.println("markSupported=" + s.markSupported() + " available=" + s.available());
        t("read()", () -> (char) s.read());
        t("available mid", () -> s.available());
        t("read(b,0,0)", () -> s.read(new byte[10], 0, 0));
        t("read(null)", () -> s.read((byte[]) null));
        t("read(b,0,11)", () -> s.read(new byte[10], 0, 11));
        t("read(b,-1,1)", () -> s.read(new byte[10], -1, 1));
        t("read(b,0,-1)", () -> s.read(new byte[10], 0, -1));
        t("skip 5", () -> s.skip(5));
        t("skip -1", () -> s.skip(-1));
        t("skip 0", () -> s.skip(0));
        byte[] rest = new byte[100];
        t("read rest", () -> s.read(rest));
        t("read at eof", () -> s.read());
        t("read eof buf", () -> s.read(rest));
        t("available eof", () -> s.available());
        t("skip eof", () -> s.skip(5));
        s.close();
        t("read closed", () -> s.read());
        t("read closed len0", () -> s.read(rest, 0, 0));
        t("available closed", () -> s.available());
        t("close twice", () -> { s.close(); return "ok"; });
        t("mark", () -> { s.mark(10); return "ok"; });
        t("reset", () -> { s.reset(); return "ok"; });

        System.out.println("== InflaterInputStream truncation ==");
        byte[] zcut = Arrays.copyOf(z, z.length - 3);
        t("zlib cut", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(zcut))));
        byte[] racc = Arrays.copyOf(raw, raw.length - 1);
        t("raw cut", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(racc), new Inflater(true))));
        t("empty zlib", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(new byte[0]))));
        t("empty raw", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(new byte[0]), new Inflater(true))));
        t("corrupt zlib", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(new byte[]{0x79,(byte)0x9c,1,2,3}))));
        t("corrupt raw", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(new byte[]{7}), new Inflater(true))));
        // underlying throws IOException
        t("underlying io", () -> readAll(new InflaterInputStream(new InputStream() { public int read() throws IOException { throw new IOException("boom"); } })));
        // preset dict stream through stream
        byte[] dict = plain;
        Deflater dd = new Deflater(6, false); dd.setDictionary(dict); dd.setInput("hello world hello world".getBytes()); dd.finish();
        byte[] dout = new byte[100]; int dn = dd.deflate(dout); dd.end();
        byte[] dz = Arrays.copyOf(dout, dn);
        t("zlib dict stream", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(dz))));
        // exact zlib without trailer? zlib requires trailer
        // raw extra trailing bytes: does stream stop at end of raw stream and leave them?
        byte[] rextra = Arrays.copyOf(raw, raw.length + 4);
        t("raw+extra", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(rextra), new Inflater(true))));
        t("zlib+extra", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(Arrays.copyOf(z, z.length + 4)))));

        System.out.println("== GZIPInputStream ctor/header ==");
        t("gzip null", () -> new GZIPInputStream(null));
        t("gzip size 0", () -> new GZIPInputStream(new ByteArrayInputStream(gz), 0));
        t("gzip size -1", () -> new GZIPInputStream(new ByteArrayInputStream(gz), -1));
        t("gzip default markSupported", () -> new GZIPInputStream(new ByteArrayInputStream(gz)).markSupported());
        t("GZIP_MAGIC", () -> Integer.toHexString(GZIPInputStream.GZIP_MAGIC));
        t("empty gz", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(new byte[0]))));
        t("1 byte gz", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(new byte[]{0x1f}))));
        t("bad magic", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(new byte[]{0x1f,0x00,8,0,0,0,0,0,0,0,1,2,3}))));
        t("bad method", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(new byte[]{0x1f,(byte)0x8b,7,0,0,0,0,0,0,3}))));
        t("reserved flag", () -> {
            byte[] h = Arrays.copyOf(gz, gz.length); h[3] = (byte)0x80;
            return readAll(new GZIPInputStream(new ByteArrayInputStream(h)));
        });
        t("corrupt trailer crc", () -> {
            byte[] h = Arrays.copyOf(gz, gz.length); h[h.length-8] ^= 1;
            return readAll(new GZIPInputStream(new ByteArrayInputStream(h)));
        });
        t("corrupt trailer size", () -> {
            byte[] h = Arrays.copyOf(gz, gz.length); h[h.length-1] ^= 1;
            return readAll(new GZIPInputStream(new ByteArrayInputStream(h)));
        });
        t("truncated trailer half", () -> {
            byte[] h = Arrays.copyOf(gz, gz.length - 4);
            return readAll(new GZIPInputStream(new ByteArrayInputStream(h)));
        });
        t("truncated body", () -> {
            byte[] h = Arrays.copyOf(gz, gz.length - 10);
            return readAll(new GZIPInputStream(new ByteArrayInputStream(h)));
        });
        t("header crc flag", () -> {
            byte[] h = new byte[]{0x1f,(byte)0x8b,8,2,0,0,0,0,0,3, 0,0};
            return readAll(new GZIPInputStream(new ByteArrayInputStream(h)));
        });
        t("header crc flag ok", () -> {
            byte[] base = new byte[]{0x1f,(byte)0x8b,8,2,0,0,0,0,0,3};
            CRC32 c = new CRC32(); c.update(base); long v = c.getValue();
            byte[] h = new byte[base.length+2]; System.arraycopy(base,0,h,0,base.length); h[10]=(byte)v; h[11]=(byte)(v>>8);
            byte[] body = deflate(new byte[0], true);
            byte[] tr = new byte[]{0,0,0,0,0,0,0,0};
            byte[] all = new byte[h.length+body.length+tr.length];
            System.arraycopy(h,0,all,0,h.length); System.arraycopy(body,0,all,h.length,body.length); System.arraycopy(tr,0,all,h.length+body.length,tr.length);
            return readAll(new GZIPInputStream(new ByteArrayInputStream(all)));
        });
        t("header crc flag bad", () -> {
            byte[] h = new byte[]{0x1f,(byte)0x8b,8,2,0,0,0,0,0,3,1,2};
            return readAll(new GZIPInputStream(new ByteArrayInputStream(h)));
        });
        t("fextra with size", () -> {
            byte[] h = new byte[]{0x1f,(byte)0x8b,8,4,0,0,0,0,0,3, 2,0, 65,66};
            return readAll(new GZIPInputStream(new ByteArrayInputStream(h)));
        });
        t("fname", () -> {
            byte[] h = new byte[]{0x1f,(byte)0x8b,8,8,0,0,0,0,0,3, 65,66,0};
            return readAll(new GZIPInputStream(new ByteArrayInputStream(h)));
        });
        t("fcomment", () -> {
            byte[] h = new byte[]{0x1f,(byte)0x8b,8,16,0,0,0,0,0,3, 65,0};
            return readAll(new GZIPInputStream(new ByteArrayInputStream(h)));
        });

        System.out.println("== GZIPInputStream multi-member ==");
        byte[] g2 = concat(gz, gzip(" world".getBytes()));
        byte[] g3 = concat(concat(gz, gzip(new byte[0])), gzip("!".getBytes()));
        t("two members avail 1", () -> readAll(new GZIPInputStream(new Avail(new ByteArrayInputStream(g2), 1))));
        t("two members avail 0", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(g2))));
        t("two members avail 0 smallbuf", () -> {
            GZIPInputStream g = new GZIPInputStream(new ByteArrayInputStream(g2));
            return readAll(g);
        });
        t("three members avail 1", () -> readAll(new GZIPInputStream(new Avail(new ByteArrayInputStream(g3), 1))));
        t("three members avail 0", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(g3))));
        t("two members small buf 4", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(g2), 4)));
        t("gzip + garbage avail 1", () -> readAll(new GZIPInputStream(new Avail(new ByteArrayInputStream(concat(gz, new byte[]{1,2,3})), 1))));
        t("gzip + garbage avail 0", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(concat(gz, new byte[]{1,2,3})))));
        t("gzip + 1f avail 1", () -> readAll(new GZIPInputStream(new Avail(new ByteArrayInputStream(concat(gz, new byte[]{0x1f})), 1))));
        t("gzip + 1f avail 0", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(concat(gz, new byte[]{0x1f})))));
        t("gzip + cut2 avail 1", () -> readAll(new GZIPInputStream(new Avail(new ByteArrayInputStream(concat(gz, Arrays.copyOf(gzip("x".getBytes()), 5))), 1))));
        t("gzip + cut2 avail 0", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(concat(gz, Arrays.copyOf(gzip("x".getBytes()), 5))))));
        // member boundaries with small buffer
        t("gzip+cut2 small buf 4", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(concat(gz, Arrays.copyOf(gzip("x".getBytes()), 5))), 4)));
        t("gzip+cut2 small buf 512", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(concat(gz, Arrays.copyOf(gzip("x".getBytes()), 5))), 512)));
        // large first member > 512 buffer
        byte[] bigtxt = new byte[1000];
        for (int i=0;i<bigtxt.length;i++) bigtxt[i]=(byte)('a'+i%26);
        byte[] gbig = gzip(bigtxt);
        byte[] gbig2 = concat(gbig, gzip(" tail".getBytes()));
        t("big two members avail 0", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(gbig2))).length());
        t("big two members avail 1", () -> readAll(new GZIPInputStream(new Avail(new ByteArrayInputStream(gbig2), 1))).length());

        System.out.println("== GZIPInputStream read ops ==");
        GZIPInputStream gs = new GZIPInputStream(new ByteArrayInputStream(gz));
        t("available start", () -> gs.available());
        t("markSupported", () -> gs.markSupported());
        t("read()", () -> (char) gs.read());
        t("read(b,0,0)", () -> gs.read(new byte[5], 0, 0));
        t("read bad", () -> gs.read(new byte[5], 0, 6));
        t("read null", () -> gs.read((byte[]) null));
        t("skip", () -> gs.skip(3));
        t("reset", () -> { gs.reset(); return "ok"; });
        t("mark", () -> { gs.mark(1); return "ok"; });
        t("read rest", () -> readAll(gs));
        gs.close();
        t("read closed", () -> gs.read());
        t("close twice", () -> { gs.close(); return "ok"; });
        t("available closed", () -> gs.available());
                
        System.out.println("== merge ==");
        byte[] gzcat = concat(gz, gzip(" world".getBytes()));
        t("default 512 read big", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(gzcat))));
    }
    static byte[] concat(byte[]... ps) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] p : ps) b.writeBytes(p);
        return b.toByteArray();
    }
}
