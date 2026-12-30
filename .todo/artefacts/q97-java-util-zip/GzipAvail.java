import java.io.*;
import java.util.*;
import java.util.zip.*;

public class GzipAvail {
    static class Avail extends FilterInputStream {
        int a;
        Avail(InputStream in, int a) { super(in); this.a = a; }
        public int available() { return a; }
    }
    static byte[] gzip(byte[] plain) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(b)) { g.write(plain); }
        return b.toByteArray();
    }
    static byte[] concat(byte[]... ps) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] p : ps) b.writeBytes(p);
        return b.toByteArray();
    }
    static void t(String label, java.util.concurrent.Callable<Object> c) { try { System.out.println(label + ": " + c.call()); } catch (Throwable e) { System.out.println(label + ": THREW " + e.getClass().getName() + ": " + e.getMessage()); } }
    static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[512];
        int n;
        while ((n = in.read(buf)) >= 0) b.write(buf, 0, n);
        return b.size() + ":" + b.toString();
    }
    public static void main(String[] a) throws Exception {
        byte[] g1 = gzip("first".getBytes());
        byte[] g2 = gzip("second".getBytes());
        byte[] g2small = gzip("".getBytes());
        byte[] two = concat(g1, g2);
        byte[] twoEmpty = concat(g1, g2small);
        System.out.println("g1len=" + g1.length + " g2len=" + g2.length + " g2empty=" + g2small.length);
        for (int avail : new int[]{0, 1}) {
            for (int buf : new int[]{4, 16, 512, 8192}) {
                t("two avail=" + avail + " buf=" + buf, () -> readAll(new GZIPInputStream(new Avail(new ByteArrayInputStream(two), avail), buf)));
                t("twoEmpty avail=" + avail + " buf=" + buf, () -> readAll(new GZIPInputStream(new Avail(new ByteArrayInputStream(twoEmpty), avail), buf)));
            }
        }
        // stream that delivers at most N bytes per read and available 0
        for (int chunk : new int[]{1, 5, 20, 30}) {
            t("trickle chunk=" + chunk, () -> {
                InputStream in = new Avail(new InputStream() {
                    int pos = 0; int[] p = {0}; byte[] data = two; int c = chunk;
                    public int read() { return pos < data.length ? data[pos++] & 0xff : -1; }
                    public int read(byte[] b, int off, int len) {
                        if (pos >= data.length) return -1;
                        int n = Math.min(Math.min(len, c), data.length - pos);
                        System.arraycopy(data, pos, b, off, n); pos += n; return n;
                    }
                }, 0);
                return readAll(new GZIPInputStream(in, 4));
            });
        }
        // trailing malformed after valid member, avail 0, buf sizes
        byte[] cut = concat(g1, Arrays.copyOf(g2, 5));
        for (int avail : new int[]{0, 1}) {
            t("cut2 avail=" + avail, () -> readAll(new GZIPInputStream(new Avail(new ByteArrayInputStream(cut), avail))));
        }
        // available on stream mid-way: GZIPInputStream.available() semantics
        GZIPInputStream gs = new GZIPInputStream(new ByteArrayInputStream(two));
        t("avail start", () -> gs.available());
        byte[] b1 = new byte[5];
        gs.read(b1);
        t("avail mid", () -> gs.available());
        t("read rest", () -> readAll(gs));
        t("avail eof", () -> gs.available());
        // InflaterInputStream available when inflater finished but buffer has data?
        byte[] z = "abcdefgh".getBytes();
        ByteArrayOutputStream def = new ByteArrayOutputStream();
        Deflater d = new Deflater(); DeflaterOutputStream dos = new DeflaterOutputStream(def); dos.write(z); dos.close();
        byte[] zd = def.toByteArray();
        InflaterInputStream is = new InflaterInputStream(new ByteArrayInputStream(zd));
        t("iis avail start", () -> is.available());
        byte[] tmp = new byte[3];
        is.read(tmp);
        t("iis avail mid", () -> is.available());
        t("iis read rest", () -> readAll(is));
        t("iis avail eof", () -> is.available());
        // skip across members
        GZIPInputStream sk = new GZIPInputStream(new ByteArrayInputStream(two));
        t("skip 8", () -> sk.skip(8));
        t("read after skip", () -> readAll(sk));
        // skip > available crossing member boundary
        GZIPInputStream sk2 = new GZIPInputStream(new ByteArrayInputStream(two));
        t("skip big", () -> sk2.skip(100));
        t("read after big skip", () -> readAll(sk2));
        // reading zero-length member then second
        GZIPInputStream z0 = new GZIPInputStream(new ByteArrayInputStream(twoEmpty));
        t("twoEmpty read()", () -> (char) z0.read());
        t("twoEmpty readAll", () -> readAll(z0));
        // GZIPInputStream with truncated single-byte header at various lengths
        for (int hc : new int[]{0, 1, 2, 3, 9, 10, 11, g1.length - 8, g1.length - 7, g1.length - 1}) {
            t("header/body cut=" + hc, () -> readAll(new GZIPInputStream(new ByteArrayInputStream(Arrays.copyOf(g1, hc)))));
        }
        // bad trailer crc on second member
        byte[] bad2 = concat(g1, Arrays.copyOf(g2, g2.length));
        bad2[bad2.length - 8] ^= 1;
        t("second bad crc", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(bad2))));
        // FHCRC with trailing extra
        // reserved bits in flags: 0x80 accepted? also 0x40?
        for (int flag : new int[]{0x20, 0x40, 0x80, 0xE0}) {
            byte[] h = concat(new byte[]{0x1f,(byte)0x8b,8,(byte)flag,0,0,0,0,0,3}, new byte[]{3,0});
            t("flag " + flag, () -> readAll(new GZIPInputStream(new ByteArrayInputStream(h))));
        }
        // trailing garbage short (e.g. 1f 8b then nothing) after member: avail 0 with trickle
        byte[] one = concat(g1, new byte[]{0x1f});
        t("g1+1f default", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(one))));
        t("g1+1f trickle", () -> {
            InputStream in = new Avail(new ByteArrayInputStream(one), 0);
            return readAll(new GZIPInputStream(in, 4));
        });
    }
}
