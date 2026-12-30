// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The streaming DEFLATE decoder's primitives for java.util.zip: the decoder itself is
// eval/inflate.lisp on wasm and runtime/RontoInflate on the interpreter and the JVM
// (.kb/fetch-http.md, "Decompression").
package rontolisp.internal;

public final class Inflate {

    // the formats of a stream: raw DEFLATE, zlib's and gzip's
    public static final int RAW = 0;

    public static final int ZLIB = 1;

    public static final int GZIP = 2;

    // the phases a stream of the class tells apart; 1 to 3 are inside the data
    public static final int HEADER = 0;

    public static final int CHECK = 4;

    public static final int NEXT = 5;

    public static final int END = 6;

    public static final int DICTIONARY = 7;

    private Inflate() {
    }

    public static native Object create(int format);

    // Takes octets[start..end) as the input, in place of what is unread.
    public static native void input(Object decoder, byte[] octets, int start, int end);

    // Decodes into octets[start..end): how many that made, or for a malformed stream -1
    // less how many came before the fault.
    public static native int into(Object decoder, byte[] octets, int start, int end);

    // What is wrong with a malformed stream.
    public static native String message(Object decoder);

    // The octets of the input that are unread.
    public static native int remaining(Object decoder);

    public static native int phase(Object decoder);

    // The checksum of the octets decoded, or the id of the dictionary waited for.
    public static native long check(Object decoder);

    // Puts octets[start..end) behind what is decoded next.
    public static native void dictionary(Object decoder, byte[] octets, int start, int end);

    // The range of an array a method is given, refused as a JDK 25 answers a probe: an
    // ArrayIndexOutOfBoundsException of this text, a null array refused first.
    public static void range(byte[] b, int off, int len) {
        int n = b.length;
        if (off < 0 || len < 0 || off > n - len) {
            throw new ArrayIndexOutOfBoundsException(
                    "Range [" + off + ", " + off + " + " + len + ") out of bounds for length " + n);
        }
    }
}
