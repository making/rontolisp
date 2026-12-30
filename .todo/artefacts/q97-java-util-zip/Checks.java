import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.zip.Adler32;
import java.util.zip.CRC32;
import java.util.zip.Checksum;
import java.util.zip.DataFormatException;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipException;

/** What the classes refuse and with which words, the forms of a header, the checksums. */
public class Checks {

    interface Act {
        Object run() throws Exception;
    }

    static void say(String label, Act act) {
        try {
            System.out.println("  " + label + " -> " + act.run());
        }
        catch (Throwable e) {
            System.out.println("  " + label + " -> THREW " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static byte[] hex(String s) {
        return HexFormat.of().parseHex(s.replace(" ", ""));
    }

    static final byte[] ZLIB = hex("789ccb48cdc9c957c84022cbf38b725200687d08c5");

    static final byte[] RAW = hex("cb48cdc9c957c84022cbf38b725200");

    // first: header 1f 8b 08 flags mtime(4) xfl os, body, CRC-32, size
    static final byte[] GZIP = hex("1f8b08000000000000ff 4bcb2c2a2e0100 57ee7192 05000000");

    static InputStream in(byte[] octets) {
        return new ByteArrayInputStream(octets);
    }

    static String all(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[64];
        for (int n; (n = in.read(b, 0, 64)) >= 0;) {
            out.write(b, 0, n);
        }
        return out.toString();
    }

    static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    static byte[] flip(byte[] octets, int at) {
        byte[] b = octets.clone();
        b[at] ^= 1;
        return b;
    }

    static int crc16(byte[] octets) {
        CRC32 crc = new CRC32();
        crc.update(octets, 0, octets.length);
        return (int) crc.getValue() & 0xffff;
    }

    static final byte[] BODY = Arrays.copyOfRange(GZIP, 10, GZIP.length);

    static byte[] withHeader(String header) {
        return join(hex(header), BODY);
    }

    static byte[] withHeaderCheck(String header) {
        byte[] h = hex(header);
        int c = crc16(h);
        return join(h, new byte[] { (byte) c, (byte) (c >> 8) }, BODY);
    }

    static void streams() {
        System.out.println("constructors");
        say("InflaterInputStream(null)", () -> new InflaterInputStream(null));
        say("(null, inflater)", () -> new InflaterInputStream(null, new Inflater()));
        say("(in, null)", () -> new InflaterInputStream(in(ZLIB), null));
        say("(in, inflater, 0)", () -> new InflaterInputStream(in(ZLIB), new Inflater(), 0));
        say("(in, inflater, -1)", () -> new InflaterInputStream(in(ZLIB), new Inflater(), -1));
        say("GZIPInputStream(null)", () -> new GZIPInputStream(null));
        say("(in, 0)", () -> new GZIPInputStream(in(GZIP), 0));
        say("(null, 0)", () -> new GZIPInputStream(null, 0));
        System.out.println("read's arguments");
        for (boolean gzip : new boolean[] { false, true }) {
            Act make = () -> gzip ? new GZIPInputStream(in(GZIP)) : new InflaterInputStream(in(ZLIB));
            byte[] ten = new byte[10];
            say("null", () -> ((InputStream) make.run()).read(null, 0, 1));
            say("null, length 0", () -> ((InputStream) make.run()).read(null, 0, 0));
            say("0, 11 of 10", () -> ((InputStream) make.run()).read(ten, 0, 11));
            say("-1, 1 of 10", () -> ((InputStream) make.run()).read(ten, -1, 1));
            say("0, -1 of 10", () -> ((InputStream) make.run()).read(ten, 0, -1));
            say("11, 0 of 10", () -> ((InputStream) make.run()).read(ten, 11, 0));
            say("10, 0 of 10", () -> ((InputStream) make.run()).read(ten, 10, 0));
        }
        System.out.println("input that ends or is malformed");
        say("nothing, zlib", () -> all(new InflaterInputStream(in(new byte[0]))));
        say("nothing, raw", () -> all(new InflaterInputStream(in(new byte[0]), new Inflater(true))));
        say("zlib cut in its header", () -> all(new InflaterInputStream(in(Arrays.copyOf(ZLIB, 1)))));
        say("zlib cut in its data", () -> all(new InflaterInputStream(in(Arrays.copyOf(ZLIB, 9)))));
        say("raw cut", () -> all(new InflaterInputStream(in(Arrays.copyOf(RAW, 9)), new Inflater(true))));
        say("raw whole", () -> all(new InflaterInputStream(in(RAW), new Inflater(true))));
        say("octets behind zlib", () -> all(new InflaterInputStream(in(join(ZLIB, ZLIB)))));
        say("a bad zlib header", () -> all(new InflaterInputStream(in(flip(ZLIB, 1)))));
        System.out.println("a gzip header");
        for (int n = 0; n < 12; n++) {
            int cut = n;
            say(n + " octets", () -> all(new GZIPInputStream(in(Arrays.copyOf(GZIP, cut)))));
        }
        say("first octet wrong", () -> new GZIPInputStream(in(flip(GZIP, 0))));
        say("second octet wrong", () -> new GZIPInputStream(in(flip(GZIP, 1))));
        say("both wrong and the method", () -> new GZIPInputStream(in(new byte[10])));
        say("method 9", () -> new GZIPInputStream(in(flip(GZIP, 2))));
        say("FTEXT", () -> all(new GZIPInputStream(in(withHeader("1f8b0801000000000003")))));
        say("time, XFL, OS set", () -> all(new GZIPInputStream(in(withHeader("1f8b0800010203040203")))));
        say("FEXTRA of 4", () -> all(new GZIPInputStream(in(withHeader("1f8b0804000000000003 0400 41420000")))));
        say("FEXTRA of 300",
                () -> all(new GZIPInputStream(in(join(hex("1f8b0804000000000003 2c01"), new byte[300], BODY)))));
        say("FNAME", () -> all(new GZIPInputStream(in(withHeader("1f8b0808000000000003 6e616d6500")))));
        say("FNAME empty", () -> all(new GZIPInputStream(in(withHeader("1f8b0808000000000003 00")))));
        say("FCOMMENT", () -> all(new GZIPInputStream(in(withHeader("1f8b0810000000000003 636f6d00")))));
        say("FHCRC", () -> all(new GZIPInputStream(in(withHeaderCheck("1f8b0802000000000003")))));
        say("all of them", () -> all(
                new GZIPInputStream(in(withHeaderCheck("1f8b081f000000000003 0200 0102 6e616d6500 636f6d00")))));
        say("FHCRC wrong", () -> new GZIPInputStream(in(withHeader("1f8b0802000000000003 0000"))));
        say("reserved flags 20 40 80", () -> all(new GZIPInputStream(in(withHeader("1f8b08e0000000000003")))));
        say("FEXTRA cut in its length", () -> new GZIPInputStream(in(hex("1f8b0804000000000003 04"))));
        say("FEXTRA cut", () -> new GZIPInputStream(in(hex("1f8b0804000000000003 0400 4142"))));
        say("FNAME cut", () -> new GZIPInputStream(in(hex("1f8b0808000000000003 6e61"))));
        say("FCOMMENT cut", () -> new GZIPInputStream(in(hex("1f8b0810000000000003 63"))));
        say("FHCRC cut", () -> new GZIPInputStream(in(hex("1f8b0802000000000003 00"))));
        System.out.println("a gzip trailer");
        say("CRC-32 wrong", () -> all(new GZIPInputStream(in(flip(GZIP, 17)))));
        say("size wrong", () -> all(new GZIPInputStream(in(flip(GZIP, 24)))));
        for (int n = 17; n < 25; n++) {
            int cut = n;
            say(n + " octets of 25", () -> all(new GZIPInputStream(in(Arrays.copyOf(GZIP, cut)))));
        }
        say("GZIP_MAGIC", () -> Integer.toHexString(GZIPInputStream.GZIP_MAGIC));
        System.out.println("a second member of three");
        say("all three", () -> all(new GZIPInputStream(in(join(GZIP, GZIP, GZIP)))));
        say("a buffer of 1", () -> all(new GZIPInputStream(in(join(GZIP, GZIP, GZIP)), 1)));
        say("the second's CRC-32 wrong", () -> all(new GZIPInputStream(in(join(GZIP, flip(GZIP, 17), GZIP)))));
        say("skip over a boundary", () -> new GZIPInputStream(in(join(GZIP, GZIP))).skip(8));
    }

    static String state(Inflater inf) {
        StringBuilder s = new StringBuilder();
        s.append("rem=").append(inf.getRemaining()).append(" needs=").append(inf.needsInput()).append(" dict=")
            .append(inf.needsDictionary()).append(" fin=").append(inf.finished());
        return s.append(" in=").append(inf.getBytesRead()).append(" out=").append(inf.getBytesWritten()).toString();
    }

    static void inflaters() throws Exception {
        System.out.println("Inflater's arguments");
        byte[] three = new byte[3];
        say("setInput(null)", () -> call(() -> new Inflater().setInput((byte[]) null)));
        say("setInput(null, 0, 0)", () -> call(() -> new Inflater().setInput(null, 0, 0)));
        say("setInput -1, 1 of 3", () -> call(() -> new Inflater().setInput(three, -1, 1)));
        say("setInput 0, -1 of 3", () -> call(() -> new Inflater().setInput(three, 0, -1)));
        say("setInput 2, 2 of 3", () -> call(() -> new Inflater().setInput(three, 2, 2)));
        say("setInput 4, 0 of 3", () -> call(() -> new Inflater().setInput(three, 4, 0)));
        say("setInput(null buffer)", () -> call(() -> new Inflater().setInput((ByteBuffer) null)));
        say("inflate(null)", () -> new Inflater().inflate((byte[]) null));
        say("inflate 2, 2 of 3", () -> new Inflater().inflate(three, 2, 2));
        say("inflate 4, 0 of 3", () -> new Inflater().inflate(three, 4, 0));
        say("inflate(null buffer)", () -> new Inflater().inflate((ByteBuffer) null));
        say("inflate(read-only buffer)", () -> new Inflater().inflate(ByteBuffer.allocate(4).asReadOnlyBuffer()));
        say("setDictionary(null)", () -> call(() -> new Inflater(true).setDictionary((byte[]) null)));
        say("setDictionary 2, 2 of 3", () -> call(() -> new Inflater(true).setDictionary(three, 2, 2)));
        say("setDictionary(null buffer)", () -> call(() -> new Inflater(true).setDictionary((ByteBuffer) null)));
        say("no input", () -> new Inflater().inflate(three));
        System.out.println("setDictionary");
        byte[] dictionary = "hello hello hello world".getBytes();
        say("zlib, before the header", () -> call(() -> new Inflater().setDictionary(dictionary)));
        Inflater inf = new Inflater();
        inf.setInput(ZLIB);
        inf.inflate(new byte[5]);
        say("zlib, none needed", () -> call(() -> inf.setDictionary(dictionary)));
        inf.inflate(new byte[50]);
        say("zlib, at the end", () -> call(() -> inf.setDictionary(dictionary)));
        Inflater needs = new Inflater();
        byte[] stream = withDictionary(dictionary, "hello world hello world".getBytes());
        needs.setInput(stream);
        say("needed", () -> needs.inflate(new byte[50]) + " " + state(needs) + " adler=" + needs.getAdler());
        say("another one", () -> call(() -> needs.setDictionary("another".getBytes())));
        say("a part of it", () -> call(() -> needs.setDictionary(dictionary, 1, 5)));
        say("none of it", () -> call(() -> needs.setDictionary(dictionary, 0, 0)));
        ByteBuffer wrong = ByteBuffer.wrap("another".getBytes());
        say("another buffer", () -> call(() -> needs.setDictionary(wrong)));
        System.out.println("  its position " + wrong.position() + ", " + state(needs));
        ByteBuffer right = ByteBuffer.wrap(("..hello hello hello world..").getBytes());
        right.position(2).limit(2 + dictionary.length);
        say("the buffer", () -> call(() -> needs.setDictionary(right)));
        System.out.println("  its position " + right.position() + " limit " + right.limit() + ", " + state(needs));
        byte[] out = new byte[50];
        say("then", () -> new String(out, 0, needs.inflate(out)) + " " + state(needs) + " adler=" + needs.getAdler());
        System.out.println("closed");
        Inflater closed = new Inflater();
        closed.end();
        say("getRemaining", closed::getRemaining);
        say("needsInput", closed::needsInput);
        say("needsDictionary", closed::needsDictionary);
        say("finished", closed::finished);
        say("inflate", () -> closed.inflate(three));
        say("inflate of nothing", () -> closed.inflate(three, 0, 0));
        say("inflate(null)", () -> closed.inflate((byte[]) null));
        say("inflate 2, 2 of 3", () -> closed.inflate(three, 2, 2));
        say("setDictionary", () -> call(() -> closed.setDictionary(three)));
        say("setDictionary(null)", () -> call(() -> closed.setDictionary((byte[]) null)));
        say("setDictionary 2, 2 of 3", () -> call(() -> closed.setDictionary(three, 2, 2)));
        say("setInput 2, 2 of 3", () -> call(() -> closed.setInput(three, 2, 2)));
        say("getAdler", closed::getAdler);
        say("getBytesRead", closed::getBytesRead);
        say("getBytesWritten", closed::getBytesWritten);
        say("getTotalIn", closed::getTotalIn);
        say("getTotalOut", closed::getTotalOut);
        say("reset", () -> call(closed::reset));
        say("end", () -> call(closed::end));
        say("close", () -> call(closed::close));
        say("close() calls an overridden end()", () -> {
            int[] ends = { 0 };
            new Inflater() {
                @Override
                public void end() {
                    ends[0]++;
                    super.end();
                }
            }.close();
            return ends[0];
        });
        say("input given before end()", () -> {
            Inflater held = new Inflater();
            held.setInput(ZLIB);
            held.end();
            return held.getRemaining() + " " + held.needsInput();
        });
    }

    interface Run {
        void run() throws Exception;
    }

    static Object call(Run run) throws Exception {
        run.run();
        return "ok";
    }

    static byte[] withDictionary(byte[] dictionary, byte[] data) {
        java.util.zip.Deflater d = new java.util.zip.Deflater();
        d.setDictionary(dictionary);
        d.setInput(data);
        d.finish();
        byte[] b = new byte[200];
        int n = d.deflate(b);
        return Arrays.copyOf(b, n);
    }

    static void checksums() {
        for (Checksum sum : new Checksum[] { new CRC32(), new Adler32() }) {
            System.out.println(sum.getClass().getSimpleName());
            byte[] five = { 1, 2, 3, 4, 5 };
            say("fresh", sum::getValue);
            say("abc", () -> value(sum, () -> sum.update("abc".getBytes(), 0, 3)));
            say("one more, 0xff", () -> value(sum, () -> sum.update(0xff)));
            say("reset", () -> value(sum, sum::reset));
            say("256", () -> value(sum, () -> sum.update(256)));
            say("-1", () -> value(sum, () -> sum.update(-1)));
            say("1, 3 of 5", () -> value(sum, () -> sum.update(five, 1, 3)));
            say("the array", () -> value(sum, () -> sum.update(five)));
            ByteBuffer b = ByteBuffer.wrap(new byte[] { 9, 1, 2, 3, 4, 5 }, 1, 5).slice();
            b.position(1).limit(4);
            say("a buffer", () -> value(sum, () -> sum.update(b)) + " " + b.position() + " " + b.limit());
            ByteBuffer ro = ByteBuffer.wrap(five).asReadOnlyBuffer();
            say("a read-only buffer", () -> value(sum, () -> sum.update(ro)) + " " + ro.position());
            say("an empty buffer", () -> value(sum, () -> sum.update(ro)));
            say("null", () -> value(sum, () -> sum.update((byte[]) null)));
            say("null, 0, 0", () -> value(sum, () -> sum.update(null, 0, 0)));
            say("null buffer", () -> value(sum, () -> sum.update((ByteBuffer) null)));
            say("2, 2 of 3", () -> value(sum, () -> sum.update(new byte[3], 2, 2)));
            say("-1, 1 of 3", () -> value(sum, () -> sum.update(new byte[3], -1, 1)));
            say("0, -1 of 3", () -> value(sum, () -> sum.update(new byte[3], 0, -1)));
            say("4, 0 of 3", () -> value(sum, () -> sum.update(new byte[3], 4, 0)));
            byte[] large = new byte[100000];
            Arrays.fill(large, (byte) 0xff);
            say("100,000 of ff", () -> value(sum, () -> sum.update(large, 0, large.length)));
        }
        say("an implementor's update(ByteBuffer)", () -> asks(ByteBuffer.wrap(new byte[8], 2, 5)));
        say("of a buffer without an array", () -> asks(ByteBuffer.allocateDirect(5000)));
        say("an implementor's update(byte[])", () -> {
            Recorder r = new Recorder();
            r.update(new byte[4]);
            return r.asked;
        });
    }

    static Object asks(ByteBuffer buffer) {
        Recorder r = new Recorder();
        r.update(buffer);
        return r.asked + "at " + buffer.position() + " of " + buffer.limit();
    }

    static final class Recorder implements Checksum {

        String asked = "";

        @Override
        public void update(int b) {
            asked += "octet ";
        }

        @Override
        public void update(byte[] b, int off, int len) {
            asked += "(" + off + "," + len + ") ";
        }

        @Override
        public long getValue() {
            return 0;
        }

        @Override
        public void reset() {
        }

    }

    static Object value(Checksum sum, Run run) throws Exception {
        run.run();
        return sum.getValue();
    }

    static void exceptions() {
        System.out.println("exceptions");
        say("DataFormatException", () -> new DataFormatException() + " | " + new DataFormatException("text") + " | "
                + new DataFormatException().getClass().getSuperclass().getName());
        say("ZipException", () -> new ZipException() + " | " + new ZipException("text") + " | "
                + new ZipException().getClass().getSuperclass().getName());
    }

    public static void main(String[] args) throws Exception {
        streams();
        inflaters();
        checksums();
        exceptions();
    }
}
