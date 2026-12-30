import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.zip.*;

// What an Inflater answers where its page is silent: an output array the data fills
// exactly, a malformed stream after octets, input replaced, changed or given as a buffer,
// a raw dictionary, a closed one.
public class Inflaters {

    static byte[] deflate(byte[] plain, boolean nowrap, byte[] dictionary, int level) {
        Deflater d = new Deflater(level, nowrap);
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

    static byte[] octets(int... values) {
        byte[] b = new byte[values.length];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) values[i];
        }
        return b;
    }

    static byte[] concat(byte[]... ps) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] p : ps) {
            b.writeBytes(p);
        }
        return b.toByteArray();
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

    static String state(Inflater inf) {
        return "rem=" + inf.getRemaining() + " in=" + inf.getBytesRead() + " out=" + inf.getBytesWritten() + " fin="
                + inf.finished() + " needs=" + inf.needsInput() + " dict=" + inf.needsDictionary() + " adler=" + inf.getAdler();
    }

    static String inflate(Inflater inf, int size) throws DataFormatException {
        byte[] b = new byte[size];
        int n = inf.inflate(b, 0, size);
        return n + " " + new String(b, 0, n) + " | " + state(inf);
    }

    static Inflater of(boolean nowrap, byte[] input) {
        Inflater inf = new Inflater(nowrap);
        inf.setInput(input);
        return inf;
    }

    public static void main(String[] args) throws Exception {
        byte[] plain = "hello hello hello world".getBytes();
        byte[] z = deflate(plain, false, null, 6);
        byte[] r = deflate(plain, true, null, 6);

        System.out.println("an output array the data fills exactly");
        Inflater a = of(false, z);
        step("zlib 23 of 23", () -> inflate(a, 23));
        Inflater b = of(true, r);
        step("raw 23 of 23", () -> inflate(b, 23));
        Inflater cut = of(false, Arrays.copyOf(z, z.length - 3));
        step("zlib 23 of 23, the check cut", () -> inflate(cut, 23));
        step("  then 5", () -> inflate(cut, 5));
        step("  the rest given", () -> {
            cut.setInput(z, z.length - 3, 3);
            return state(cut);
        });
        step("  then 5", () -> inflate(cut, 5));
        Inflater emptied = of(false, deflate(new byte[0], false, null, 6));
        step("nothing, into an empty array", () -> inflate(emptied, 0));
        Inflater emptyRaw = of(true, deflate(new byte[0], true, null, 6));
        step("nothing raw, into an empty array", () -> inflate(emptyRaw, 0));
        Inflater zero = of(false, z);
        step("no octet asked", () -> inflate(zero, 0));
        step("  then 100", () -> inflate(zero, 100));

        System.out.println("output that waits while no input is left");
        byte[] run = new byte[600];
        Arrays.fill(run, (byte) 'A');
        Inflater w = of(true, deflate(run, true, null, 9));
        for (int i = 0; i < 4; i++) {
            step("200 of a run of 600", () -> {
                byte[] out = new byte[200];
                return w.inflate(out) + " | " + state(w);
            });
        }

        System.out.println("a malformed stream after octets");
        byte[] storedThenBad = octets(0, 3, 0, 0xfc, 0xff, 'a', 'b', 'c', 7, 0, 0, 0);
        for (int size : new int[] {100, 3, 2}) {
            Inflater inf = of(true, storedThenBad);
            byte[] out = new byte[size];
            step("abc then a bad block into " + size, () -> inf.inflate(out));
            step("  the array", () -> new String(out, 0, Math.min(3, size)).replace('\0', '.') + " | " + state(inf));
            step("  again", () -> inf.inflate(out));
            step("  after", () -> state(inf));
            step("  new input", () -> {
                inf.setInput(r);
                return inf.inflate(new byte[100]);
            });
        }
        byte[] badCheck = z.clone();
        badCheck[badCheck.length - 1] ^= 1;
        for (int size : new int[] {100, 23, 22}) {
            Inflater inf = of(false, badCheck);
            step("a bad check into " + size, () -> inflate(inf, size));
            step("  after", () -> state(inf));
            step("  again", () -> inflate(inf, size));
        }
        ByteBuffer given = ByteBuffer.wrap(storedThenBad);
        ByteBuffer taken = ByteBuffer.allocate(20);
        Inflater buffers = new Inflater(true);
        buffers.setInput(given);
        step("the same, buffers", () -> buffers.inflate(taken));
        step("  after", () -> "in " + given.position() + " out " + taken.position() + " | " + state(buffers));

        System.out.println("input");
        Inflater reused = of(false, z);
        step("5 octets", () -> inflate(reused, 5));
        step("  input replaced by the whole again, 100", () -> {
            reused.setInput(z);
            return state(reused);
        });
        byte[] changing = r.clone();
        Inflater seen = of(true, changing);
        step("an array changed after setInput", () -> {
            Arrays.fill(changing, (byte) 7);
            return inflate(seen, 100);
        });
        Inflater done = of(false, z);
        step("finished", () -> inflate(done, 100));
        step("  new input without reset", () -> {
            done.setInput(z);
            return state(done);
        });
        step("  inflate", () -> inflate(done, 100));
        Inflater kept = of(false, concat(z, z));
        step("two streams back to back", () -> inflate(kept, 100));
        step("  reset", () -> {
            kept.reset();
            return state(kept);
        });
        Inflater half = of(false, Arrays.copyOf(z, 7));
        step("7 octets of input, 100", () -> inflate(half, 100));
        step("  one more", () -> {
            half.setInput(z, 7, 1);
            return state(half);
        });
        step("  100", () -> inflate(half, 100));

        System.out.println("input as a buffer");
        ByteBuffer buffer = ByteBuffer.wrap(z);
        Inflater bi = new Inflater();
        bi.setInput(buffer);
        step("made", () -> buffer.position() + " | " + state(bi));
        step("5 octets", () -> inflate(bi, 5) + " | " + buffer.position());
        step("the buffer moved back by the program", () -> {
            buffer.position(0);
            return state(bi);
        });
        step("moved on to its end", () -> {
            buffer.position(buffer.limit());
            return state(bi) + " | " + inflate(bi, 100);
        });
        ByteBuffer direct = ByteBuffer.wrap(z).asReadOnlyBuffer();
        Inflater ro = new Inflater();
        ro.setInput(direct);
        step("read-only, 100", () -> inflate(ro, 100) + " | " + direct.position());
        ByteBuffer first = ByteBuffer.wrap(z);
        Inflater both = new Inflater();
        both.setInput(first);
        step("5 octets, then an array", () -> {
            String s = inflate(both, 5);
            both.setInput(z, first.position(), z.length - first.position());
            return s + " | " + first.position() + " | " + state(both) + " | " + inflate(both, 100);
        });
        ByteBuffer roomy = ByteBuffer.allocate(10);
        step("output buffer from its position", () -> {
            roomy.position(3);
            Inflater inf = of(false, z);
            int n = inf.inflate(roomy);
            return n + " " + roomy.position() + " " + new String(roomy.array(), 3, n);
        });
        step("output buffer with no room", () -> {
            Inflater inf = of(false, z);
            return inf.inflate(ByteBuffer.allocate(0)) + " | " + state(inf);
        });

        System.out.println("a dictionary");
        byte[] dictionary = "hello world".getBytes();
        byte[] rawWith = deflate(plain, true, dictionary, 6);
        Inflater raw = of(true, rawWith);
        step("raw, the dictionary before", () -> {
            raw.setDictionary(dictionary);
            return state(raw) + " | " + inflate(raw, 100);
        });
        Inflater without = of(true, rawWith);
        step("raw, no dictionary", () -> inflate(without, 100));
        Inflater late = of(true, r);
        step("raw, a dictionary after 5 octets", () -> {
            String s = inflate(late, 5);
            late.setDictionary("jello".getBytes());
            return s + " | " + inflate(late, 100);
        });
        Inflater rawDone = of(true, r);
        step("raw, a dictionary after the end", () -> {
            String s = inflate(rawDone, 100);
            rawDone.setDictionary(dictionary);
            return state(rawDone);
        });
        byte[] zd = deflate(plain, false, dictionary, 6);
        Inflater withRest = of(false, zd);
        step("zlib: 0", () -> inflate(withRest, 100));
        step("  0 again", () -> inflate(withRest, 100));
        step("  the dictionary", () -> {
            withRest.setDictionary(dictionary);
            return state(withRest);
        });
        step("  100", () -> inflate(withRest, 100));

        System.out.println("closed");
        Inflater closed = of(false, z);
        closed.end();
        step("state", () -> closed.getRemaining() + " " + closed.needsInput() + " " + closed.finished() + " " + closed.needsDictionary());
        step("setInput", () -> {
            closed.setInput(z);
            return closed.getRemaining() + " " + closed.needsInput();
        });
        step("setInput of a buffer", () -> {
            closed.setInput(ByteBuffer.wrap(z, 0, 4));
            return closed.getRemaining() + " " + closed.needsInput();
        });
        step("inflate", () -> closed.inflate(new byte[3]));
        step("inflate a buffer", () -> closed.inflate(ByteBuffer.allocate(3)));
        step("inflate a read-only buffer", () -> closed.inflate(ByteBuffer.allocate(3).asReadOnlyBuffer()));
        step("end again, close", () -> {
            closed.end();
            closed.close();
            return "";
        });
        Inflater endedDone = of(false, z);
        endedDone.inflate(new byte[100]);
        endedDone.end();
        step("closed after its end: finished", () -> endedDone.finished() + " " + endedDone.getRemaining());
        Inflater endedDict = of(false, zd);
        endedDict.inflate(new byte[100]);
        endedDict.end();
        step("closed while it needs a dictionary", () -> endedDict.needsDictionary() + " " + endedDict.getRemaining());
        step("is AutoCloseable", () -> (Object) closed instanceof AutoCloseable);

        System.out.println("counts octet by octet: size of the output array; then after each call: octets in, out");
        Random random = new Random(5);
        StringBuilder words = new StringBuilder();
        String[] pool = {"alpha ", "beta ", "gamma ", "delta\n", "x", "yy", "zeta "};
        for (int i = 0; i < 400; i++) {
            words.append(pool[random.nextInt(pool.length)]);
        }
        byte[] text = words.toString().getBytes();
        for (boolean nowrap : new boolean[] {false, true}) {
            for (int level : new int[] {0, 1, 9}) {
                byte[] c = deflate(text, nowrap, null, level);
                for (int size : new int[] {1, 7, 100, 700}) {
                    Inflater inf = of(nowrap, c);
                    StringBuilder line = new StringBuilder();
                    long sum = 0;
                    int calls = 0;
                    while (!inf.finished() && calls < 5000) {
                        inf.inflate(new byte[size]);
                        calls++;
                        sum = sum * 31 + inf.getBytesRead();
                        if (calls <= 6) {
                            line.append(' ').append(inf.getBytesRead()).append('/').append(inf.getBytesWritten());
                        }
                    }
                    System.out.println("  " + (nowrap ? "raw" : "zlib") + " level " + level + " " + c.length + " octets, by " + size + ":"
                            + line + " ... " + calls + " calls, sum " + sum);
                }
            }
        }
    }

}
