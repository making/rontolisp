// Written for rontolisp's experimental Java subset: the reader of a zone table a program
// carries packed (.kb/java-frontend.md, "java.time: the regions").
package rontolisp.internal;

import java.nio.charset.StandardCharsets;

/**
 * A zone table's text as a program carries it where packing it is smaller: its UTF-8
 * bytes as LZ77 sequences, their bits seven to a char of 0 to 127, the byte count
 * first in three chars of seven bits (the compiler's ZoneTables writes it). Whether a
 * table is packed is answered where the program is compiled, so a program that carries
 * its tables as they are reads them as they are.
 */
public final class ZoneText {

    private ZoneText() {
    }

    /** Whether the rules table is packed. */
    public static native boolean rulesPacked();

    /** Whether the names a region writes are packed. */
    public static native boolean writtenPacked();

    /** Whether the names a region reads are packed. */
    public static native boolean readPacked();

    /** The rules table read once, where it is asked more than once. */
    private static String rules;

    /** The rules table a packed table holds, read the first time. */
    public static String rules(String packed) {
        if (rules == null) {
            rules = decode(packed);
        }
        return rules;
    }

    /** The text a packed table holds. */
    public static String decode(String packed) {
        int length = (packed.charAt(0) & 127) | (packed.charAt(1) & 127) << 7 | (packed.charAt(2) & 127) << 14;
        int count = (packed.length() - 3) * 7 / 8 + 1;
        byte[] input = new byte[count];
        int bits = 0;
        int value = 0;
        int n = 0;
        for (int i = 3; i < packed.length(); i++) {
            value = value << 7 | (packed.charAt(i) & 127);
            bits += 7;
            if (bits >= 8) {
                bits -= 8;
                input[n++] = (byte) (value >>> bits);
            }
        }
        byte[] out = new byte[length];
        int o = 0;
        int i = 0;
        while (i < n) {
            int token = input[i++] & 255;
            int literals = token >>> 4;
            if (literals == 15) {
                int more;
                do {
                    more = input[i++] & 255;
                    literals += more;
                } while (more == 255);
            }
            for (int k = 0; k < literals; k++) {
                out[o++] = input[i++];
            }
            if (i >= n) {
                break;
            }
            int distance = (input[i] & 255) | (input[i + 1] & 255) << 8;
            i += 2;
            int match = (token & 15) + 4;
            if ((token & 15) == 15) {
                int more;
                do {
                    more = input[i++] & 255;
                    match += more;
                } while (more == 255);
            }
            for (int k = 0; k < match; k++) {
                out[o] = out[o - distance];
                o++;
            }
        }
        return new String(out, 0, length, StandardCharsets.UTF_8);
    }
}
