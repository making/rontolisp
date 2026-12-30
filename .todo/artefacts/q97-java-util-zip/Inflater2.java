import java.io.*;
import java.util.*;
import java.util.zip.*;

public class Inflater2 {
    static byte[] deflate(byte[] plain, boolean nowrap) {
        Deflater d = new Deflater(6, nowrap);
        d.setInput(plain); d.finish();
        byte[] out = new byte[plain.length + 64];
        int n = d.deflate(out); d.end();
        return Arrays.copyOf(out, n);
    }
    static String st(Inflater inf) {
        StringBuilder sb = new StringBuilder();
        sb.append("totalIn="); try { sb.append(inf.getTotalIn()); } catch (Throwable t) { sb.append(t.getClass().getSimpleName() + ":" + t.getMessage()); }
        sb.append(" totalOut="); try { sb.append(inf.getTotalOut()); } catch (Throwable t) { sb.append(t.getClass().getSimpleName() + ":" + t.getMessage()); }
        sb.append(" rem="); try { sb.append(inf.getRemaining()); } catch (Throwable t) { sb.append(t.getClass().getSimpleName() + ":" + t.getMessage()); }
        sb.append(" needIn="); try { sb.append(inf.needsInput()); } catch (Throwable t) { sb.append(t.getClass().getSimpleName() + ":" + t.getMessage()); }
        sb.append(" needDict="); try { sb.append(inf.needsDictionary()); } catch (Throwable t) { sb.append(t.getClass().getSimpleName() + ":" + t.getMessage()); }
        sb.append(" fin="); try { sb.append(inf.finished()); } catch (Throwable t) { sb.append(t.getClass().getSimpleName() + ":" + t.getMessage()); }
        sb.append(" adler="); try { sb.append(inf.getAdler()); } catch (Throwable t) { sb.append(t.getClass().getSimpleName() + ":" + t.getMessage()); }
        sb.append(" br="); try { sb.append(inf.getBytesRead()); } catch (Throwable t) { sb.append(t.getClass().getSimpleName() + ":" + t.getMessage()); }
        sb.append(" bw="); try { sb.append(inf.getBytesWritten()); } catch (Throwable t) { sb.append(t.getClass().getSimpleName() + ":" + t.getMessage()); }
        return sb.toString();
    }
    static void r(String label, Runnable r) {
        try { r.run(); } catch (Throwable t) { System.out.println(label + " threw " + t.getClass().getName() + ": " + t.getMessage()); }
    }
    public static void main(String[] a) throws Exception {
        byte[] plain = "hello hello hello world".getBytes();
        byte[] z = deflate(plain, false);
        byte[] raw = deflate(plain, true);
        byte[] out = new byte[100];

        System.out.println("== DFE state ==");
        Inflater c = new Inflater();
        c.setInput(new byte[]{(byte)0x79,(byte)0x9c,1,2,3});
        r("bad header", () -> { try { System.out.println("n=" + c.inflate(out)); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });
        System.out.println("after DFE: " + st(c));
        r("inflate again", () -> { try { System.out.println("n=" + c.inflate(out)); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });
        System.out.println("state2: " + st(c));
        r("setInput again", () -> c.setInput(z));
        System.out.println("after setInput: " + st(c));
        r("inflate after resetless", () -> { try { System.out.println("n=" + c.inflate(out)); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });
        r("reset", () -> c.reset());
        System.out.println("after reset: " + st(c));
        c.setInput(z);
        r("inflate ok", () -> { try { System.out.println("n=" + c.inflate(out)); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });
        System.out.println("state ok: " + st(c));

        System.out.println("== end() all members ==");
        Inflater e = new Inflater();
        e.setInput(z);
        e.inflate(out);
        e.end();
        r("getAdler", () -> System.out.println(e.getAdler()));
        r("getBytesRead", () -> System.out.println(e.getBytesRead()));
        r("getBytesWritten", () -> System.out.println(e.getBytesWritten()));
        r("setDictionary", () -> e.setDictionary(new byte[4]));
        r("setDictionary3", () -> e.setDictionary(new byte[4], 0, 2));
        r("end twice", () -> e.end());
        r("reset", () -> e.reset());
        Inflater e2 = new Inflater();
        e2.end();
        System.out.println("fresh ended: " + st(e2));
        r("fresh ended inflate", () -> { try { System.out.println(e2.inflate(out)); } catch (DataFormatException x) { System.out.println("DFE"); } });
        r("fresh ended close", () -> e2.close());
        r("close twice", () -> e2.close());
        Inflater e3 = new Inflater();
        r("close fresh", () -> e3.close());
        System.out.println("closed fresh: " + st(e3));

        System.out.println("== dictionary timing ==");
        Inflater d = new Inflater();
        r("setDict before needsDict", () -> d.setDictionary(new byte[4]));
        System.out.println("after early setDict: " + st(d));
        byte[] dict = plain;
        Deflater dd = new Deflater(6, false);
        dd.setDictionary(dict); dd.setInput("hello world hello world".getBytes()); dd.finish();
        byte[] dout = new byte[100]; int dn = dd.deflate(dout); dd.end();
        byte[] dz = Arrays.copyOf(dout, dn);
        Inflater d2 = new Inflater();
        d2.setInput(dz);
        try { d2.inflate(out); } catch (DataFormatException x) { throw new RuntimeException(x); }
        r("setDict short len", () -> d2.setDictionary(new byte[2], 0, 3));
        System.out.println("after bad dict: " + st(d2));
        d2.setDictionary(dict, 0, dict.length);
        System.out.println("dict full: " + st(d2));
        r("setDict then setInput", () -> d2.setInput(new byte[0]));
        try { int k = d2.inflate(out); System.out.println("k=" + k + " " + st(d2)); } catch (DataFormatException x) { System.out.println("DFE " + x.getMessage()); }
        r("setDict after finished", () -> d2.setDictionary(dict));
        System.out.println("after finished dict: " + st(d2));

        System.out.println("== deflater-produced preset dict variants ==");
        for (int dl : new int[]{1, 3}) {
            byte[] ddict = new byte[dl];
            for (int i=0;i<dl;i++) ddict[i]=(byte)(i*7+1);
            Deflater x = new Deflater(6, false);
            x.setDictionary(ddict); x.setInput(new byte[0]); x.finish();
            byte[] xo = new byte[100]; int xn = x.deflate(xo); x.end();
            byte[] xz = Arrays.copyOf(xo, xn);
            Inflater xi = new Inflater();
            xi.setInput(xz);
            try { xi.inflate(out); System.out.println("dl=" + dl + " len=" + xz.length + " n=" + xi.inflate(out) + " " + st(xi)); } catch (DataFormatException ex) { System.out.println("dl=" + dl + " DFE " + ex.getMessage()); }
            System.out.println("dl=" + dl + " after: " + st(xi));
        }

        System.out.println("== reset then reuse ==");
        Inflater ri = new Inflater(true);
        ri.setInput(raw);
        int n = ri.inflate(out);
        System.out.println("raw n=" + n + " " + st(ri));
        ri.reset();
        System.out.println("reset: " + st(ri));
        ri.setInput(raw);
        n = ri.inflate(out);
        System.out.println("again n=" + n + " " + st(ri));

        System.out.println("== raw: getAdler always 0? ==");
        Inflater rx = new Inflater(true);
        rx.setInput(raw);
        byte[] o1 = new byte[5];
        n = rx.inflate(o1);
        System.out.println("raw partial n=" + n + " " + st(rx));
    }
}
