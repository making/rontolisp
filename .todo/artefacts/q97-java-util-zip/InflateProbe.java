import java.util.*;
import java.util.zip.*;

public class InflateProbe {
    static byte[] deflate(byte[] plain, boolean nowrap) {
        Deflater d = new Deflater(6, nowrap);
        d.setInput(plain);
        d.finish();
        byte[] out = new byte[plain.length + 64];
        int n = d.deflate(out);
        d.end();
        return Arrays.copyOf(out, n);
    }
    static String st(Inflater inf) {
        return "totalIn=" + inf.getTotalIn() + " totalOut=" + inf.getTotalOut() + " rem=" + inf.getRemaining()
            + " needIn=" + inf.needsInput() + " needDict=" + inf.needsDictionary() + " fin=" + inf.finished()
            + " adler=" + inf.getAdler() + " br=" + inf.getBytesRead() + " bw=" + inf.getBytesWritten();
    }
    static void report(String label, Runnable r) {
        try { r.run(); } catch (Throwable t) { System.out.println(label + " threw " + t.getClass().getName() + ": " + t.getMessage()); }
    }
    public static void main(String[] a) throws Exception {
        byte[] plain = "hello hello hello world".getBytes();
        byte[] z = deflate(plain, false);
        byte[] raw = deflate(plain, true);
        System.out.println("zlen=" + z.length + " rawlen=" + raw.length + " adler=" + new Adler32().getValue());

        System.out.println("== zlib whole ==");
        Inflater inf = new Inflater();
        System.out.println("fresh: " + st(inf));
        inf.setInput(z);
        System.out.println("after setInput: " + st(inf));
        byte[] out = new byte[100];
        int n = inf.inflate(out);
        System.out.println("inflate=" + n + " " + st(inf) + " text=" + new String(out, 0, n));
        n = inf.inflate(out);
        System.out.println("inflate2=" + n + " " + st(inf));

        System.out.println("== zlib 1 byte at a time ==");
        inf.reset();
        System.out.println("reset: " + st(inf));
        inf.setInput(z);
        for (int i = 0; i < 100; i++) {
            byte[] one = new byte[1];
            int k = inf.inflate(one);
            System.out.println(i + ": inflate=" + k + " " + st(inf));
            if (inf.finished()) { System.out.println("finished at " + i); break; }
            if (k == 0 && inf.needsInput()) { System.out.println("needsInput at " + i); break; }
        }

        System.out.println("== raw whole ==");
        Inflater ri = new Inflater(true);
        ri.setInput(raw);
        byte[] rout = new byte[100];
        int rn = ri.inflate(rout);
        System.out.println("inflate=" + rn + " " + st(ri));

        System.out.println("== trailing bytes ==");
        byte[] zt = Arrays.copyOf(z, z.length + 5);
        inf.reset(); inf.setInput(zt);
        n = inf.inflate(out);
        System.out.println("zlib+5: inflate=" + n + " " + st(inf));
        n = inf.inflate(out);
        System.out.println("again=" + n + " " + st(inf));
        byte[] rt = Arrays.copyOf(raw, raw.length + 5);
        ri.reset(); ri.setInput(rt);
        n = ri.inflate(rout);
        System.out.println("raw+5: inflate=" + n + " " + st(ri));
        n = ri.inflate(rout);
        System.out.println("again=" + n + " " + st(ri));

        System.out.println("== input cut short ==");
        inf.reset(); inf.setInput(z, 0, z.length - 3);
        n = inf.inflate(out);
        System.out.println("cut: inflate=" + n + " " + st(inf));
        n = inf.inflate(out);
        System.out.println("again=" + n + " " + st(inf));
        inf.setInput(z, z.length - 3, 3);
        n = inf.inflate(out);
        System.out.println("more: inflate=" + n + " " + st(inf));

        System.out.println("== setInput while remaining ==");
        inf.reset();
        inf.setInput(z, 0, 2);
        System.out.println("set2: " + st(inf));
        inf.setInput(new byte[]{9,9,9,9,9}, 0, 5);
        System.out.println("replace: " + st(inf));
        inf.reset();
        inf.setInput(z, 0, 10);
        System.out.println("set10: " + st(inf));
        n = inf.inflate(out);
        System.out.println("inflate10=" + n + " " + st(inf));
        inf.setInput(z, 10, z.length - 10);
        System.out.println("after append? " + st(inf));
        n = inf.inflate(out);
        System.out.println("inflate rest=" + n + " " + st(inf));
        System.out.println("== empty setInput ==");
        inf.reset();
        report("set null", () -> inf.setInput((byte[]) null));
        report("set null off", () -> inf.setInput(null, 0, 1));
        report("set off neg", () -> inf.setInput(z, -1, 1));
        report("set len neg", () -> inf.setInput(z, 0, -1));
        report("set range", () -> inf.setInput(z, z.length, 1));
        report("set range2", () -> inf.setInput(z, 2, z.length));
        report("set len0", () -> inf.setInput(new byte[0], 0, 0));
        System.out.println("after len0: " + st(inf));
        report("set len0 null", () -> inf.setInput(null, 0, 0));
        System.out.println("after len0 null: " + st(inf));

        System.out.println("== inflate arg checks ==");
        Inflater g = new Inflater();
        report("inflate null", () -> { try { g.inflate((byte[]) null); } catch (DataFormatException e) { throw new RuntimeException(e); } });
        report("inflate null3", () -> { try { g.inflate(null, 0, 0); } catch (DataFormatException e) { throw new RuntimeException(e); } });
        report("inflate off neg", () -> { try { g.inflate(out, -1, 1); } catch (DataFormatException e) { throw new RuntimeException(e); } });
        report("inflate len neg", () -> { try { g.inflate(out, 0, -1); } catch (DataFormatException e) { throw new RuntimeException(e); } });
        report("inflate range", () -> { try { g.inflate(out, 0, 101); } catch (DataFormatException e) { throw new RuntimeException(e); } });
        report("inflate range2", () -> { try { g.inflate(out, 100, 1); } catch (DataFormatException e) { throw new RuntimeException(e); } });
        report("inflate len0", () -> { try { System.out.println("len0=" + g.inflate(out, 0, 0)); } catch (DataFormatException e) { throw new RuntimeException(e); } });
        report("inflate len0 noinput", () -> { try { System.out.println("len0=" + g.inflate(new byte[0])); } catch (DataFormatException e) { throw new RuntimeException(e); } });
        report("inflate noinput", () -> { try { System.out.println("noinput=" + g.inflate(out)); } catch (DataFormatException e) { throw new RuntimeException(e); } });
        g.end();
        report("after end needsInput", () -> System.out.println(g.needsInput()));
        report("after end getRemaining", () -> System.out.println(g.getRemaining()));
        report("after end getTotalIn", () -> System.out.println(g.getTotalIn()));
        report("after end finished", () -> System.out.println(g.finished()));
        report("after end setInput", () -> g.setInput(z));
        report("after end inflate", () -> { try { g.inflate(out); } catch (DataFormatException e) { throw new RuntimeException(e); } });
        report("after end reset", () -> g.reset());
        report("after end end", () -> g.end());
        report("double end", () -> new Inflater().end());
        report("reset fresh", () -> new Inflater().reset());

        System.out.println("== corrupt ==");
        Inflater c = new Inflater();
        c.setInput(new byte[]{(byte)0x78,(byte)0x9c,1,2,3});
        report("corrupt zlib", () -> { try { System.out.println("n=" + c.inflate(out) + " " + st(c)); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });
        report("corrupt next", () -> { try { System.out.println("n=" + c.inflate(out)); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });
        Inflater c2 = new Inflater();
        c2.setInput(new byte[]{(byte)0x79,(byte)0x9c,1,2,3});
        report("bad header", () -> { try { System.out.println("n=" + c2.inflate(out)); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });
        Inflater c3 = new Inflater(true);
        c3.setInput(new byte[]{7});
        report("bad raw", () -> { try { System.out.println("n=" + c3.inflate(out)); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });

        System.out.println("== preset dictionary ==");
        byte[] dict = "hello hello hello world".getBytes();
        Deflater dd = new Deflater(6, false);
        dd.setDictionary(dict);
        dd.setInput("hello world hello world".getBytes());
        dd.finish();
        byte[] dout = new byte[100];
        int dn = dd.deflate(dout);
        dd.end();
        byte[] dz = Arrays.copyOf(dout, dn);
        Inflater di = new Inflater();
        di.setInput(dz);
        System.out.println("dict stream len=" + dz.length + " header=" + (dz[0]&255) + "," + (dz[1]&255));
        report("dict inflate", () -> { try { System.out.println("n=" + di.inflate(out) + " " + st(di)); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });
        report("dict set", () -> di.setDictionary(dict));
        System.out.println("after setDictionary: " + st(di));
        report("dict inflate2", () -> { try { int k = di.inflate(out); System.out.println("n=" + k + " text=" + new String(out, 0, k) + " " + st(di)); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });
        Inflater di2 = new Inflater();
        di2.setInput(dz);
        byte[] o2 = new byte[100];
        report("dict short out", () -> { try { System.out.println("n=" + di2.inflate(o2, 0, 2) + " " + st(di2) + " adler=" + di2.getAdler()); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });
        report("setDatabase null", () -> new Inflater().setDictionary((byte[]) null));
        report("setDatabase bounds", () -> new Inflater().setDictionary(new byte[2], 0, 3));

        System.out.println("== large ==");
        byte[] big = new byte[100000];
        new Random(1).nextBytes(big);
        byte[] zbig = deflate(big, false);
        Inflater bi = new Inflater();
        bi.setInput(zbig);
        byte[] bo = new byte[100000];
        report("big", () -> { try { System.out.println("n=" + bi.inflate(bo) + " " + st(bi)); } catch (DataFormatException e) { System.out.println("DFE " + e.getMessage()); } });
        // raw large total in/out > 2^16
        System.out.println("== multi-call chunked input ==");
        byte[] text = new byte[3000];
        for (int i=0;i<text.length;i++) text[i]=(byte)('a'+(i%26));
        byte[] ztext = deflate(text, false);
        Inflater ti = new Inflater();
        byte[] tout = new byte[3000];
        int got = 0;
        int pos = 0;
        while (!ti.finished()) {
            if (ti.needsInput()) {
                int chunk = Math.min(100, ztext.length - pos);
                ti.setInput(ztext, pos, chunk);
                pos += chunk;
            }
            int k = ti.inflate(tout, got, 3000 - got);
            got += k;
            System.out.println("pos=" + pos + " k=" + k + " got=" + got + " " + st(ti));
        }
    }
}
