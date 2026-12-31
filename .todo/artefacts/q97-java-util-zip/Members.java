import java.io.*;
import java.util.*;
import java.util.zip.*;

// Whether GZIPInputStream goes on to a member that follows: by the octets that had come past
// the first member's trailer when it ended ("at hand"), by what the stream beneath answers
// available() and by the buffer's size. The stream beneath gives, in one read, no octet past
// a barrier it has not passed; the first barrier stands AT HAND octets after the trailer.
public class Members {

    static byte[] gzip(byte[] plain) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(b)) {
            g.write(plain);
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

    static class Barrier extends InputStream {

        final byte[] data;

        final int barrier;

        final int avail;

        int pos;

        int asked;

        // the octets given past the barrier, and by how many reads
        int readsPast;

        Barrier(byte[] data, int barrier, int avail) {
            this.data = data;
            this.barrier = barrier;
            this.avail = avail;
        }

        public int read() {
            if (this.pos >= this.barrier) {
                this.readsPast++;
            }
            return this.pos < this.data.length ? this.data[this.pos++] & 0xff : -1;
        }

        public int read(byte[] b, int off, int len) {
            if (len == 0) {
                return 0;
            }
            if (this.pos >= this.barrier) {
                this.readsPast++;
            }
            int end = this.pos < this.barrier ? this.barrier : this.data.length;
            int n = Math.min(len, end - this.pos);
            if (n <= 0) {
                return -1;
            }
            System.arraycopy(this.data, this.pos, b, off, n);
            this.pos += n;
            return n;
        }

        public int available() throws IOException {
            this.asked++;
            return this.avail;
        }

    }

    static int readAll(InputStream in) throws IOException {
        return in.readAllBytes().length;
    }

    static String go(byte[] first, byte[] second, int atHand, int avail, int size) {
        Barrier in = new Barrier(concat(first, second), first.length + atHand, avail);
        try {
            int n = readAll(new GZIPInputStream(in, size));
            return n + (in.asked > 0 ? "a" : "-") + (in.readsPast > 0 ? "r" : "-");
        }
        catch (Throwable e) {
            return e.getClass().getSimpleName() + ":" + e.getMessage();
        }
    }

    public static void main(String[] args) throws Exception {
        Random random = new Random(1);
        byte[] noise = new byte[200];
        random.nextBytes(noise);
        byte[][] firsts = {gzip(new byte[0]), gzip("first".getBytes()), gzip(noise)};
        String[] firstNames = {"empty(0)", "first(5)", "noise(200)"};
        byte[][] seconds = {gzip("second".getBytes()), gzip(new byte[0]), gzip(noise)};
        String[] secondNames = {"second(6)", "empty(0)", "noise(200)"};
        System.out.println("each cell: octets decoded, then a = available() was asked, r = the stream beneath was read again");
        for (int f = 0; f < firsts.length; f++) {
            for (int s = 0; s < seconds.length; s++) {
                System.out.println("first " + firstNames[f] + " " + firsts[f].length + " octets, second " + secondNames[s] + " "
                        + seconds[s].length + " octets");
                System.out.println("  at hand | available()=0: buffer 300 | 512 | 8192 | available()=1: buffer 300 | 512 | 8192");
                for (int k = 0; k <= Math.min(24, seconds[s].length); k++) {
                    StringBuilder line = new StringBuilder(String.format("  %7d |", k));
                    for (int avail = 0; avail < 2; avail++) {
                        for (int size : new int[] {300, 512, 8192}) {
                            line.append(' ').append(go(firsts[f], seconds[s], k, avail, size)).append(" |");
                        }
                    }
                    System.out.println(line);
                }
            }
        }

        System.out.println("what follows is no member: at hand | available()=0 | available()=1");
        byte[] first = firsts[1];
        byte[] cut = Arrays.copyOf(seconds[0], 9);
        byte[] cutBody = Arrays.copyOf(seconds[0], 15);
        byte[] cutTrailer = Arrays.copyOf(seconds[0], seconds[0].length - 2);
        byte[] garbage = "no member at all, a longer line of text".getBytes();
        for (Map.Entry<String, byte[]> tail : new TreeMap<>(Map.of("garbage", garbage, "a header cut at 9", cut, "a body cut at 15",
                cutBody, "a trailer cut by 2", cutTrailer, "1f", new byte[] {0x1f}, "1f 8b", new byte[] {0x1f, (byte) 0x8b})).entrySet()) {
            for (int k : new int[] {0, 1, 2, 9, 15, 18, 19, 24, 39}) {
                if (k <= tail.getValue().length) {
                    System.out.println("  " + tail.getKey() + ": " + k + " | " + go(first, tail.getValue(), k, 0, 512) + " | "
                            + go(first, tail.getValue(), k, 1, 512));
                }
            }
        }

        System.out.println("available() that throws");
        for (int k : new int[] {0, 18, 19}) {
            Barrier in = new Barrier(concat(first, seconds[0]), first.length + k, 0) {
                public int available() throws IOException {
                    super.available();
                    throw new IOException("no answer");
                }
            };
            GZIPInputStream g = new GZIPInputStream(in);
            try {
                System.out.println("  at hand " + k + ": " + readAll(g) + (in.asked > 0 ? " asked" : " not asked"));
            }
            catch (IOException e) {
                System.out.println("  at hand " + k + ": THREW " + e.getClass().getName() + ": " + e.getMessage());
                try {
                    System.out.println("    then " + readAll(g));
                }
                catch (IOException again) {
                    System.out.println("    then THREW " + again.getClass().getName() + ": " + again.getMessage());
                }
            }
        }
    }

}
