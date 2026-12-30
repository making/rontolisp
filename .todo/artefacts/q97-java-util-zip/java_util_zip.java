import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.zip.*;

public class java_util_zip {
    static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    interface Step {
        void run() throws Exception;
    }

    static void tryIt(String label, Step step) {
        try {
            step.run();
        }
        catch (Throwable e) {
            System.out.println(label + " threw " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static void tryItType(String label, Step step) {
        try {
            step.run();
        }
        catch (Throwable e) {
            System.out.println(label + " threw " + e.getClass().getName());
        }
    }

    static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[64];
        int n;
        while ((n = in.read(b)) >= 0) {
            out.write(b, 0, n);
        }
        return out.toString();
    }

    public static void main(String[] args) throws Exception {
        String zlibHex = "789ccb48cdc9c957c84022cbf38b725200687d08c5";
        String rawHex = "cb48cdc9c957c84022cbf38b725200";
        String g1Hex = "1f8b08000000000000ff4bcb2c2a2e010057ee719205000000";
        String g2Hex = "1f8b08000000000000ff2b4e4dcecf4b010069111fb606000000";
        String gEmptyHex = "1f8b08000000000000ff03000000000000000000";
        String gFieldsHex = "1f8b081e010203040703050041426e616d6500636f6d6d656e7400080b4bcb4ccd4929060088e3e57e06000000";
        String zDictHex = "78bb687d08c54362220b030069e708d9";
        byte[] z = hex(zlibHex);
        byte[] r = hex(rawHex);
        byte[] g1 = hex(g1Hex);
        byte[] g2 = hex(g2Hex);
        byte[] gEmpty = hex(gEmptyHex);
        byte[] gFields = hex(gFieldsHex);
        byte[] zDict = hex(zDictHex);
        byte[] dict = "hello hello hello world".getBytes();

        CRC32 crc = new CRC32();
        System.out.println("crc fresh " + crc.getValue());
        crc.update("abc".getBytes());
        System.out.println("crc abc " + crc.getValue());
        crc.update(0xff);
        System.out.println("crc ff " + crc.getValue());
        crc.reset();
        crc.update(256);
        System.out.println("crc 256 " + crc.getValue());
        crc.update(new byte[] { 1, 2, 3, 4, 5 }, 1, 3);
        System.out.println("crc slice " + crc.getValue());
        crc.update(new byte[] { 1, 2, 3, 4, 5 }, 4, 1);
        System.out.println("crc one " + crc.getValue());
        CRC32 crcBuf = new CRC32();
        ByteBuffer bb = ByteBuffer.wrap(new byte[] { 1, 2, 3, 4, 5 });
        bb.position(1).limit(4);
        crcBuf.update(bb);
        System.out.println("crc buffer " + crcBuf.getValue() + " " + bb.position() + " " + bb.limit());
        ByteBuffer ro = ByteBuffer.wrap(new byte[] { 9, 8, 7, 6, 5 }).asReadOnlyBuffer();
        ro.position(1).limit(3);
        crcBuf.reset();
        crcBuf.update(ro);
        System.out.println("crc readonly " + crcBuf.getValue() + " " + ro.position());
        tryItType("crc null", () -> new CRC32().update((byte[]) null));
        tryIt("crc range", () -> new CRC32().update(new byte[3], 2, 2));
        tryIt("crc len0 bad", () -> new CRC32().update(new byte[3], 4, 0));

        Adler32 adler = new Adler32();
        System.out.println("adler fresh " + adler.getValue());
        adler.update("abc".getBytes());
        System.out.println("adler abc " + adler.getValue());
        adler.update(0xff);
        System.out.println("adler ff " + adler.getValue());
        adler.reset();
        adler.update(new byte[] { 1, 2, 3, 4, 5 }, 1, 3);
        System.out.println("adler slice " + adler.getValue());
        ByteBuffer ab = ByteBuffer.wrap(new byte[] { 1, 2, 3, 4 });
        ab.position(1).limit(3);
        Adler32 abuf = new Adler32();
        abuf.update(ab);
        System.out.println("adler buffer " + abuf.getValue() + " " + ab.position());
        tryIt("adler range", () -> new Adler32().update(new byte[3], -1, 1));

        Inflater inf = new Inflater();
        System.out.println("inflater fresh " + inf.needsInput() + " " + inf.getRemaining() + " " + inf.getAdler() + " " + inf.finished() + " " + inf.needsDictionary());
        inf.setInput(z);
        System.out.println("inflater set " + inf.needsInput() + " " + inf.getRemaining());
        byte[] out = new byte[100];
        int n = inf.inflate(out);
        System.out.println("inflater zlib " + n + " " + new String(out, 0, n) + " totalIn=" + inf.getTotalIn() + " totalOut=" + inf.getTotalOut() + " rem=" + inf.getRemaining() + " finished=" + inf.finished() + " needIn=" + inf.needsInput() + " adler=" + inf.getAdler());
        System.out.println("inflater again " + inf.inflate(out) + " bytes=" + inf.getBytesRead() + "/" + inf.getBytesWritten());
        inf.reset();
        System.out.println("inflater reset " + inf.getTotalIn() + " " + inf.getTotalOut() + " " + inf.getRemaining() + " " + inf.getAdler() + " " + inf.finished());
        inf.setInput(z);
        StringBuilder small = new StringBuilder();
        while (!inf.finished()) {
            int k = inf.inflate(out, 0, 5);
            small.append(new String(out, 0, k));
        }
        System.out.println("inflater small " + small + " totalIn=" + inf.getTotalIn() + " totalOut=" + inf.getTotalOut() + " rem=" + inf.getRemaining());
        byte[] zt = new byte[z.length + 2];
        System.arraycopy(z, 0, zt, 0, z.length);
        zt[z.length] = 9;
        zt[z.length + 1] = 9;
        inf.reset();
        inf.setInput(zt);
        n = inf.inflate(out);
        System.out.println("inflater trailing " + n + " finished=" + inf.finished() + " rem=" + inf.getRemaining() + " totalIn=" + inf.getTotalIn());

        Inflater raw = new Inflater(true);
        raw.setInput(r);
        n = raw.inflate(out);
        System.out.println("raw " + n + " " + new String(out, 0, n) + " totalIn=" + raw.getTotalIn() + " rem=" + raw.getRemaining() + " finished=" + raw.finished() + " adler=" + raw.getAdler());

        Inflater d = new Inflater();
        d.setInput(zDict);
        int dk = d.inflate(out);
        System.out.println("dict " + dk + " needDict=" + d.needsDictionary() + " rem=" + d.getRemaining() + " totalIn=" + d.getTotalIn() + " adler=" + d.getAdler() + " needIn=" + d.needsInput());
        tryIt("dict wrong", () -> d.setDictionary("wrong".getBytes()));
        d.setDictionary(dict);
        System.out.println("dict set needDict=" + d.needsDictionary() + " adler=" + d.getAdler() + " needIn=" + d.needsInput());
        dk = d.inflate(out);
        System.out.println("dict inflate " + dk + " " + new String(out, 0, dk) + " finished=" + d.finished() + " totalIn=" + d.getTotalIn() + " totalOut=" + d.getTotalOut() + " adler=" + d.getAdler());
        tryIt("dict after finished", () -> d.setDictionary(dict));

        Inflater bad = new Inflater();
        bad.setInput(hex("799c010203"));
        tryIt("bad header", () -> bad.inflate(out));
        tryIt("bad header again", () -> bad.inflate(out));
        bad.reset();
        bad.setInput(z);
        System.out.println("after reset " + bad.inflate(out));
        Inflater badRaw = new Inflater(true);
        badRaw.setInput(hex("07"));
        tryIt("bad raw", () -> badRaw.inflate(out));
        tryIt("closed getTotalIn", () -> {
            Inflater closed = new Inflater();
            closed.end();
            closed.getTotalIn();
        });
        tryIt("closed inflate", () -> {
            Inflater closed = new Inflater();
            closed.end();
            closed.inflate(out);
        });
        Inflater closed2 = new Inflater();
        closed2.end();
        System.out.println("closed state " + closed2.needsInput() + " " + closed2.needsDictionary() + " " + closed2.finished() + " " + closed2.getRemaining());
        tryIt("setInput range", () -> new Inflater().setInput(z, z.length, 1));
        tryIt("inflate range", () -> new Inflater().inflate(new byte[3], 2, 2));

        InflaterInputStream iis = new InflaterInputStream(new ByteArrayInputStream(z));
        System.out.println("iis " + iis.markSupported() + " " + iis.available() + " " + (char) iis.read() + " " + iis.skip(5) + " " + readAll(iis) + " avail=" + iis.available() + " eof=" + iis.read());
        tryIt("iis reset", () -> iis.reset());
        iis.close();
        tryIt("iis closed read", () -> iis.read());
        tryIt("iis closed avail", () -> iis.available());
        tryIt("iis skip neg", () -> new InflaterInputStream(new ByteArrayInputStream(z)).skip(-1));
        tryIt("iis size 0", () -> new InflaterInputStream(new ByteArrayInputStream(z), new Inflater(), 0));
        tryIt("iis cut", () -> {
            InflaterInputStream cut = new InflaterInputStream(new ByteArrayInputStream(Arrays.copyOf(z, z.length - 3)));
            byte[] b = new byte[100];
            System.out.println("iis cut first " + cut.read(b) + " " + new String(b, 0, 23));
            cut.read(b);
        });
        tryIt("iis corrupt", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(hex("799c010203")))));
        tryIt("iis dict", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(zDict))));
        tryIt("iis raw", () -> readAll(new InflaterInputStream(new ByteArrayInputStream(r), new Inflater(true))));

        GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(g1));
        System.out.println("gzip " + gz.markSupported() + " " + gz.available() + " " + (char) gz.read() + " " + gz.skip(2) + " " + readAll(gz) + " avail=" + gz.available() + " eof=" + gz.read());
        gz.close();
        tryIt("gzip closed", () -> gz.read());
        GZIPInputStream two = new GZIPInputStream(new ByteArrayInputStream(concat(g1, g2)));
        System.out.println("gzip two " + readAll(two));
        GZIPInputStream twoSmall = new GZIPInputStream(new ByteArrayInputStream(concat(g1, g2)), 4);
        System.out.println("gzip two small " + readAll(twoSmall));
        GZIPInputStream emptyThen = new GZIPInputStream(new ByteArrayInputStream(concat(gEmpty, g2)));
        System.out.println("gzip empty then " + readAll(emptyThen));
        System.out.println("gzip fields " + readAll(new GZIPInputStream(new ByteArrayInputStream(gFields))));
        System.out.println("gzip garbage " + readAll(new GZIPInputStream(new ByteArrayInputStream(concat(g1, new byte[] { 1, 2, 3 })))));
        System.out.println("gzip one 1f " + readAll(new GZIPInputStream(new ByteArrayInputStream(concat(g1, new byte[] { 0x1f })))));
        tryIt("gzip empty", () -> new GZIPInputStream(new ByteArrayInputStream(new byte[0])));
        tryIt("gzip header cut", () -> new GZIPInputStream(new ByteArrayInputStream(Arrays.copyOf(g1, 9))));
        tryIt("gzip bad magic", () -> new GZIPInputStream(new ByteArrayInputStream(new byte[] { 0x1f, 0x00, 8, 0, 0, 0, 0, 0, 0, 0 })));
        tryIt("gzip bad method", () -> new GZIPInputStream(new ByteArrayInputStream(new byte[] { 0x1f, (byte) 0x8b, 7, 0, 0, 0, 0, 0, 0, 0 })));
        tryIt("gzip bad hcrc", () -> {
            byte[] badHcrc = gFields.clone();
            badHcrc[27] ^= 1;
            new GZIPInputStream(new ByteArrayInputStream(badHcrc));
        });
        tryIt("gzip bad crc", () -> {
            byte[] badCrc = g1.clone();
            badCrc[badCrc.length - 8] ^= 1;
            readAll(new GZIPInputStream(new ByteArrayInputStream(badCrc)));
        });
        tryIt("gzip bad size", () -> {
            byte[] badSize = g1.clone();
            badSize[badSize.length - 1] ^= 1;
            readAll(new GZIPInputStream(new ByteArrayInputStream(badSize)));
        });
        tryIt("gzip cut body", () -> readAll(new GZIPInputStream(new ByteArrayInputStream(Arrays.copyOf(g1, g1.length - 10)))));
        tryIt("gzip cut trailer", () -> {
            GZIPInputStream s = new GZIPInputStream(new ByteArrayInputStream(Arrays.copyOf(g1, g1.length - 3)));
            readAll(s);
        });
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] c = new byte[a.length + b.length];
        System.arraycopy(a, 0, c, 0, a.length);
        System.arraycopy(b, 0, c, a.length, b.length);
        return c;
    }
}
