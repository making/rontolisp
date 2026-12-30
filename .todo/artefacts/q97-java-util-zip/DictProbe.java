import java.nio.*;
import java.util.*;
import java.util.zip.*;
public class DictProbe {
    static byte[] deflateDict(byte[] dict, byte[] data) {
        Deflater d = new Deflater(6, false); d.setDictionary(dict); d.setInput(data); d.finish();
        byte[] o = new byte[200]; int n = d.deflate(o); d.end();
        return Arrays.copyOf(o, n);
    }
    static void t(String label, java.util.concurrent.Callable<Object> c) {
        try { System.out.println(label + ": " + c.call()); }
        catch (Throwable e) { System.out.println(label + ": THREW " + e.getClass().getName() + ": " + e.getMessage()); }
    }
    public static void main(String[] a) {
        byte[] dict = "hello hello hello world".getBytes();
        byte[] dz = deflateDict(dict, "hello world hello world".getBytes());
        t("fresh setDict", () -> { new Inflater().setDictionary(dict); return "ok"; });
        t("raw setDict", () -> { new Inflater(true).setDictionary(dict); return "ok"; });
        t("after setDict done second", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50]; i.inflate(o);
            i.setDictionary(dict);
            String s1 = "needsDict=" + i.needsDictionary();
            i.setDictionary(dict);
            return s1 + " after2=" + i.needsDictionary();
        });
        t("after setDict then wrong second", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50]; i.inflate(o);
            i.setDictionary(dict);
            i.setDictionary("wrong".getBytes());
            return "ok";
        });
        t("finished then setDict", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50]; i.inflate(o);
            i.setDictionary(dict); i.inflate(o);
            i.setDictionary(dict);
            return "ok fin=" + i.finished();
        });
        t("inflate before dict returns 0?", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50];
            int k = i.inflate(o);
            int k2 = i.inflate(o);
            return k + "," + k2 + " needDict=" + i.needsDictionary() + " rem=" + i.getRemaining() + " totalIn=" + i.getTotalIn();
        });
        t("reset after needsDict", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50]; i.inflate(o);
            i.reset();
            return "needDict=" + i.needsDictionary() + " rem=" + i.getRemaining() + " totalIn=" + i.getTotalIn() + " adler=" + i.getAdler() + " fin=" + i.finished();
        });
        t("dict with zero-length input stream", () -> {
            Deflater d = new Deflater(6, false); d.setDictionary(dict); d.setInput(new byte[0]); d.finish();
            byte[] o = new byte[200]; int n = d.deflate(o); d.end();
            byte[] x = Arrays.copyOf(o, n);
            Inflater i = new Inflater(); i.setInput(x); byte[] b = new byte[50];
            int k = i.inflate(b);
            String s = "k=" + k + " needDict=" + i.needsDictionary() + " adler=" + i.getAdler() + " rem=" + i.getRemaining();
            i.setDictionary(dict);
            int k2 = i.inflate(b);
            return s + " then k2=" + k2 + " fin=" + i.finished() + " adler=" + i.getAdler() + " totalIn=" + i.getTotalIn();
        });
        t("setInput bytebuffer empty", () -> {
            Inflater i = new Inflater();
            ByteBuffer b = ByteBuffer.wrap(new byte[3]);
            b.position(1); b.limit(1);
            i.setInput(b);
            return "rem=" + i.getRemaining() + " pos=" + b.position() + " needIn=" + i.needsInput();
        });
        t("setInput bytebuffer after input", () -> {
            Inflater i = new Inflater(); i.setInput(dz);
            ByteBuffer b = ByteBuffer.wrap(dict);
            i.setInput(b);
            return "rem=" + i.getRemaining() + " pos=" + b.position();
        });
        t("setDictionary bytebuffer wrong dict pos", () -> {
            Inflater i = new Inflater(); i.setInput(dz); byte[] o = new byte[50]; i.inflate(o);
            ByteBuffer b = ByteBuffer.wrap("wrong".getBytes());
            try { i.setDictionary(b); } catch (Throwable e) { return "THREW " + e.getClass().getSimpleName() + ":" + e.getMessage() + " pos=" + b.position(); }
            return "ok pos=" + b.position();
        });
        t("setInput bytebuffer slice offset", () -> {
            ByteBuffer base = ByteBuffer.wrap(dict);
            ByteBuffer sl = base.slice(3, 10);
            Inflater i = new Inflater();
            i.setInput(sl);
            return "rem=" + i.getRemaining() + " slpos=" + sl.position() + " basepos=" + base.position();
        });
    }
}
