import java.util.*;
import java.util.zip.*;

// When a malformed stream is refused by an Inflater whose output array is full before the
// fault: each fault put right behind three octets, the array of 3 or of more.
public class Faults {

    // bits, the first the lowest of the first octet (RFC 1951, 3.1.1)
    static final class Bits {

        final List<Integer> bits = new ArrayList<>();

        Bits low(int value, int count) {
            for (int i = 0; i < count; i++) {
                this.bits.add((value >> i) & 1);
            }
            return this;
        }

        // a Huffman code: its highest bit first
        Bits code(int value, int count) {
            for (int i = count - 1; i >= 0; i--) {
                this.bits.add((value >> i) & 1);
            }
            return this;
        }

        // the fixed code of a literal under 144
        Bits literal(char c) {
            return code(0x30 + c, 8);
        }

        byte[] octets(int more) {
            byte[] b = new byte[(this.bits.size() + 7) / 8 + more];
            for (int i = 0; i < this.bits.size(); i++) {
                b[i / 8] |= (byte) (this.bits.get(i) << (i % 8));
            }
            return b;
        }

    }

    // a last block of fixed codes with a, b and c
    static Bits abc() {
        return new Bits().low(1, 1).low(1, 2).literal('a').literal('b').literal('c');
    }

    static void go(String name, byte[] stream) {
        for (int size : new int[] {2, 3, 4, 100, 700}) {
            Inflater inf = new Inflater(true);
            inf.setInput(stream);
            StringBuilder line = new StringBuilder("  " + name + ", by " + size + ":");
            for (int call = 0; call < 3; call++) {
                byte[] out = new byte[size];
                try {
                    int n = inf.inflate(out);
                    line.append(" ").append(n);
                }
                catch (DataFormatException e) {
                    line.append(" THREW ").append(e.getMessage()).append(" with ").append(new String(out).trim());
                }
                line.append(" (in ").append(inf.getBytesRead()).append(" out ").append(inf.getBytesWritten()).append(")");
            }
            System.out.println(line);
        }
    }

    public static void main(String[] args) {
        // length 3 is code 257 (7 bits, 0000001), distance 4 is code 3 (5 bits)
        go("a distance too far back", abc().code(1, 7).code(3, 5).octets(20));
        go("a distance that is there", abc().code(1, 7).code(2, 5).code(0, 7).octets(0));
        go("a distance code there is not", abc().code(1, 7).code(30, 5).octets(20));
        go("a length code there is not", abc().code(0xc0 + 286 - 280, 8).octets(20));
        go("a block of type 3", new Bits().low(0, 1).low(1, 2).literal('a').literal('b').literal('c').code(0, 7).low(1, 1).low(3, 2).octets(20));
        go("no stream", HexFormat.of().parseHex("8b8fa0d977785b61dd1a0f6dd3cb6d98ba3c2f8195dba3c3e2"));
        go("stored lengths that differ", new Bits().low(0, 1).low(1, 2).literal('a').literal('b').literal('c').code(0, 7).low(1, 1).low(0, 2).octets(1 + 20));
    }

}
