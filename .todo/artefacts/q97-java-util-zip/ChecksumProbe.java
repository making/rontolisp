import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.zip.*;

public class ChecksumProbe {
    static void t(String label, java.util.concurrent.Callable<Object> c) {
        try { System.out.println(label + ": " + c.call()); }
        catch (Throwable e) { System.out.println(label + ": THREW " + e.getClass().getName() + ": " + e.getMessage()); }
    }
    public static void main(String[] a) {
        System.out.println("== CRC32 ==");
        t("empty", () -> new CRC32().getValue());
        t("abc", () -> { CRC32 c = new CRC32(); c.update("abc".getBytes()); return c.getValue(); });
        t("byte int", () -> { CRC32 c = new CRC32(); c.update(0xff); return c.getValue(); });
        t("byte int neg", () -> { CRC32 c = new CRC32(); c.update(-1); return c.getValue(); });
        t("byte int 256", () -> { CRC32 c = new CRC32(); c.update(256); return c.getValue(); });
        t("single byte array", () -> { CRC32 c = new CRC32(); c.update(new byte[]{(byte)0xff}); return c.getValue(); });
        t("reset", () -> { CRC32 c = new CRC32(); c.update(1); c.reset(); return c.getValue(); });
        t("null array", () -> { new CRC32().update((byte[]) null); return "ok"; });
        t("null buf", () -> { new CRC32().update(null, 0, 0); return "ok"; });
        t("off neg", () -> { new CRC32().update(new byte[3], -1, 1); return "ok"; });
        t("len neg", () -> { new CRC32().update(new byte[3], 0, -1); return "ok"; });
        t("range", () -> { new CRC32().update(new byte[3], 2, 2); return "ok"; });
        t("len0 at end", () -> { new CRC32().update(new byte[3], 3, 0); return "ok"; });
        t("len0 bad off", () -> { new CRC32().update(new byte[3], 4, 0); return "ok"; });
        t("bytebuffer", () -> {
            CRC32 c = new CRC32();
            ByteBuffer b = ByteBuffer.wrap(new byte[]{1,2,3,4});
            b.position(1); b.limit(3);
            c.update(b);
            return c.getValue() + " pos=" + b.position() + " lim=" + b.limit() + " val3=" + crcOf(new byte[]{2,3});
        });
        t("bytebuffer slice/arrayoffset", () -> {
            CRC32 c = new CRC32();
            ByteBuffer b = ByteBuffer.wrap(new byte[]{9,8,7,6,5}).slice();
            b.position(1); b.limit(3);
            c.update(b);
            return c.getValue() + " pos=" + b.position() + " val=" + crcOf(new byte[]{8,7});
        });
        t("bytebuffer ro", () -> {
            CRC32 c = new CRC32();
            ByteBuffer b = ByteBuffer.wrap(new byte[]{9,8,7,6,5}).asReadOnlyBuffer();
            b.position(1); b.limit(3);
            c.update(b);
            return "ok " + c.getValue();
        });
        t("bytebuffer empty", () -> { CRC32 c = new CRC32(); c.update(ByteBuffer.allocate(0)); return c.getValue(); });
        t("bytebuffer null", () -> { new CRC32().update((ByteBuffer) null); return "ok"; });

        System.out.println("== Adler32 ==");
        t("empty", () -> new Adler32().getValue());
        t("abc", () -> { Adler32 c = new Adler32(); c.update("abc".getBytes()); return c.getValue(); });
        t("byte int", () -> { Adler32 c = new Adler32(); c.update(0xff); return c.getValue(); });
        t("byte int neg", () -> { Adler32 c = new Adler32(); c.update(-1); return c.getValue(); });
        t("reset", () -> { Adler32 c = new Adler32(); c.update(1); c.reset(); return c.getValue(); });
        t("null array", () -> { new Adler32().update((byte[]) null); return "ok"; });
        t("range", () -> { new Adler32().update(new byte[3], 2, 2); return "ok"; });
        t("len0 bad off", () -> { new Adler32().update(new byte[3], 4, 0); return "ok"; });
        t("bytebuffer", () -> {
            Adler32 c = new Adler32();
            ByteBuffer b = ByteBuffer.wrap(new byte[]{1,2,3,4});
            b.position(1); b.limit(3);
            c.update(b);
            return c.getValue() + " pos=" + b.position() + " val=" + adlerOf(new byte[]{2,3});
        });
        t("checksum iface", () -> { Checksum c = new CRC32(); c.update((byte) 65); return c.getValue(); });
        t("large", () -> {
            byte[] data = new byte[100000];
            for (int i=0;i<data.length;i++) data[i]=(byte)(i*13+7);
            CRC32 c = new CRC32(); c.update(data);
            Adler32 d = new Adler32(); d.update(data);
            return c.getValue() + " " + d.getValue();
        });
        System.out.println("== exceptions ==");
        t("DFE()", () -> { DataFormatException e = new DataFormatException(); return e.getMessage() + " " + e.getCause() + " " + (e instanceof Exception); });
        t("DFE(msg)", () -> new DataFormatException("bad").getMessage());
        t("Zip()", () -> new ZipException().getMessage());
        t("Zip(msg)", () -> new ZipException("bad").getMessage());
        t("Zip super", () -> new ZipException("bad") instanceof IOException);
        System.out.println("== Inflater more ==");
        t("inflate len0 with input consumed?", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Deflater d = new Deflater(); d.setInput("hello hello".getBytes()); d.finish();
            byte[] o = new byte[100]; int n = d.deflate(o); d.end();
            byte[] z = Arrays.copyOf(o, n);
            Inflater inf = new Inflater();
            inf.setInput(z);
            byte[] out = new byte[100];
            int k = inf.inflate(out, 0, 0);
            return k + " totalIn=" + inf.getTotalIn() + " rem=" + inf.getRemaining();
        });
        t("setInput len0 while remaining", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Deflater d = new Deflater(); d.setInput("hello hello hello hello".getBytes()); d.finish();
            byte[] o = new byte[100]; int n = d.deflate(o); d.end();
            byte[] z = Arrays.copyOf(o, n);
            Inflater inf = new Inflater();
            inf.setInput(z);
            inf.setInput(z, 0, 0);
            return "totalIn=" + inf.getTotalIn() + " rem=" + inf.getRemaining() + " needIn=" + inf.needsInput();
        });
        t("setInput len0 mid partial", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Deflater d = new Deflater(); d.setInput("hello hello hello hello".getBytes()); d.finish();
            byte[] o = new byte[100]; int n = d.deflate(o); d.end();
            byte[] z = Arrays.copyOf(o, n);
            Inflater inf = new Inflater();
            inf.setInput(z);
            byte[] out = new byte[1];
            inf.inflate(out);
            String before = "totalIn=" + inf.getTotalIn() + " rem=" + inf.getRemaining();
            inf.setInput(new byte[0]);
            String after = "totalIn=" + inf.getTotalIn() + " rem=" + inf.getRemaining() + " needIn=" + inf.needsInput();
            return before + " -> " + after;
        });
        t("end then methods", () -> {
            Inflater inf = new Inflater();
            inf.end();
            StringBuilder sb = new StringBuilder();
            try { inf.setInput((byte[]) null); } catch (Throwable e) { sb.append("setInputNull=" + e.getClass().getSimpleName() + ":" + e.getMessage() + "; "); }
            try { inf.setInput(new byte[2], -1, 1); } catch (Throwable e) { sb.append("setInputRange=" + e.getClass().getSimpleName() + ":" + e.getMessage() + "; "); }
            try { inf.inflate((byte[]) null); } catch (Throwable e) { sb.append("inflateNull=" + e.getClass().getSimpleName() + ":" + e.getMessage() + "; "); }
            try { inf.inflate(new byte[2], 0, 0); } catch (Throwable e) { sb.append("inflateLen0=" + e.getClass().getSimpleName() + ":" + e.getMessage() + "; "); }
            try { inf.setDictionary((byte[]) null); } catch (Throwable e) { sb.append("setDictNull=" + e.getClass().getSimpleName() + ":" + e.getMessage() + "; "); }
            try { inf.setDictionary(new byte[2], -1, 1); } catch (Throwable e) { sb.append("setDictRange=" + e.getClass().getSimpleName() + ":" + e.getMessage() + "; "); }
            return sb.toString();
        });
        t("setDict null when needsDict", () -> {
            byte[] dict = "hello hello hello world".getBytes();
            Deflater dd = new Deflater(6, false); dd.setDictionary(dict); dd.setInput("hi".getBytes()); dd.finish();
            byte[] o = new byte[100]; int n = dd.deflate(o); dd.end();
            byte[] dz = Arrays.copyOf(o, n);
            Inflater inf = new Inflater();
            inf.setInput(dz);
            byte[] out = new byte[100];
            inf.inflate(out);
            inf.setDictionary((byte[]) null);
            return "ok";
        });
        t("setDict len0", () -> {
            byte[] dict = "hello hello hello world".getBytes();
            Deflater dd = new Deflater(6, false); dd.setDictionary(dict); dd.setInput("hi".getBytes()); dd.finish();
            byte[] o = new byte[100]; int n = dd.deflate(o); dd.end();
            byte[] dz = Arrays.copyOf(o, n);
            Inflater inf = new Inflater();
            inf.setInput(dz);
            byte[] out = new byte[100];
            inf.inflate(out);
            inf.setDictionary(new byte[0], 0, 0);
            return "needsDict=" + inf.needsDictionary() + " adler=" + inf.getAdler() + " rem=" + inf.getRemaining();
        });
        t("dict with buffer", () -> {
            byte[] dict = "hello hello hello world".getBytes();
            Deflater dd = new Deflater(6, false); dd.setDictionary(dict); dd.setInput("hello world hello world".getBytes()); dd.finish();
            byte[] o = new byte[100]; int n = dd.deflate(o); dd.end();
            byte[] dz = Arrays.copyOf(o, n);
            Inflater inf = new Inflater();
            ByteBuffer inb = ByteBuffer.wrap(dz);
            inf.setInput(inb);
            ByteBuffer outb = ByteBuffer.allocate(100);
            int k = inf.inflate(outb);
            if (inf.needsDictionary()) inf.setDictionary(ByteBuffer.wrap(dict, 3, 10));
            k += inf.inflate(outb);
            return "k=" + k + " pos=" + inb.position() + " outpos=" + outb.position() + " text=" + new String(outb.array(), 0, outb.position()) + " fin=" + inf.finished();
        });
        t("inflate ByteBuffer", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Deflater d = new Deflater(); d.setInput("abcdef".getBytes()); d.finish();
            byte[] o = new byte[100]; int n = d.deflate(o); d.end();
            byte[] z = Arrays.copyOf(o, n);
            Inflater inf = new Inflater();
            ByteBuffer inb = ByteBuffer.wrap(z);
            inf.setInput(inb);
            ByteBuffer outb = ByteBuffer.allocate(3);
            int k = inf.inflate(outb);
            String s1 = "k=" + k + " pos=" + inb.position() + " outpos=" + outb.position() + " rem=" + inf.getRemaining();
            outb.clear();
            int k2 = inf.inflate(outb);
            return s1 + " k2=" + k2 + " outpos=" + outb.position() + " pos=" + inb.position() + " fin=" + inf.finished();
        });
        t("inflate ByteBuffer readonly out", () -> {
            Inflater inf = new Inflater();
            return inf.inflate(ByteBuffer.allocate(3).asReadOnlyBuffer());
        });
        t("setInput ByteBuffer pos advanced", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Deflater d = new Deflater(); d.setInput("abcdef".getBytes()); d.finish();
            byte[] o = new byte[100]; int n = d.deflate(o); d.end();
            byte[] z = Arrays.copyOf(o, n);
            Inflater inf = new Inflater();
            ByteBuffer inb = ByteBuffer.wrap(z);
            inf.setInput(inb);
            return "pos=" + inb.position() + " rem=" + inf.getRemaining() + " limit=" + inb.limit();
        });
        System.out.println("== streams close/inf ==");
        t("close ends inf?", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Deflater d = new Deflater(); d.setInput("abcdef".getBytes()); d.finish();
            byte[] o = new byte[100]; int n = d.deflate(o); d.end();
            byte[] z = Arrays.copyOf(o, n);
            Inflater f = new Inflater();
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(z), f);
            s.close();
            String r = "needsInput=" + f.needsInput() + " rem=" + f.getRemaining();
            try { f.getTotalIn(); r += " totalOK"; } catch (Throwable e) { r += " totalThrew:" + e.getMessage(); }
            try { f.inflate(new byte[2]); r += " inflateOK"; } catch (Throwable e) { r += " inflateThrew:" + e.getMessage(); }
            return r;
        });
        t("gzip close ends inf?", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (GZIPOutputStream g = new GZIPOutputStream(bo)) { g.write("abc".getBytes()); }
            byte[] gz = bo.toByteArray();
            GZIPInputStream s = new GZIPInputStream(new ByteArrayInputStream(gz));
            s.close();
            return "closed";
        });
        t("zlib cut partial read returns bytes first?", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Deflater d = new Deflater(); d.setInput("hello hello hello world".getBytes()); d.finish();
            byte[] o = new byte[100]; int n = d.deflate(o); d.end();
            byte[] z = Arrays.copyOf(o, n - 3);
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(z));
            byte[] buf = new byte[100];
            int k = s.read(buf);
            return "first read=" + k + " text=" + new String(buf, 0, Math.max(k,0));
        });
        t("zlib cut read byte by byte", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Deflater d = new Deflater(); d.setInput("hello hello hello world".getBytes()); d.finish();
            byte[] o = new byte[100]; int n = d.deflate(o); d.end();
            byte[] z = Arrays.copyOf(o, n - 3);
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(z));
            int c = 0;
            try { int b; while ((b = s.read()) >= 0) c++; return "count=" + c; } catch (IOException e) { return "count=" + c + " threw " + e.getClass().getSimpleName() + ":" + e.getMessage(); }
        });
        t("raw partial inflate at end", () -> {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Deflater d = new Deflater(6, true); d.setInput("heap".getBytes()); d.finish();
            byte[] o = new byte[100]; int n = d.deflate(o); d.end();
            byte[] raw = Arrays.copyOf(o, n);
            InflaterInputStream s = new InflaterInputStream(new ByteArrayInputStream(raw), new Inflater(true));
            byte[] buf = new byte[2];
            String r = "";
            int k;
            while ((k = s.read(buf)) >= 0) r += k + ",";
            return r;
        });
    }
    static long crcOf(byte[] b) { CRC32 c = new CRC32(); c.update(b); return c.getValue(); }
    static long adlerOf(byte[] b) { Adler32 c = new Adler32(); c.update(b); return c.getValue(); }
}
