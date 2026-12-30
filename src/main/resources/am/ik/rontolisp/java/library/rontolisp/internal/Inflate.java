// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The streaming DEFLATE decoder's primitives for java.util.zip: the decoder itself is
// eval/inflate.lisp on wasm and runtime/RontoInflate on the interpreter and the JVM
// (.kb/fetch-http.md, "Decompression"), fed and queried by hand the way Inflater is.
package rontolisp.internal;

public final class Inflate {

    private Inflate() {
    }

    public static native Object create(int kind);

    public static native void feed(Object state, byte[] octets);

    public static native void drop(Object state);

    public static native int remaining(Object state);

    public static native int adler(Object state);

    public static native boolean needsDictionary(Object state);

    public static native void setDictionary(Object state, byte[] dictionary);

    public static native Object continueDecoding(Object state, int limit);

    public static native boolean finished(Object state);

    // An array range as java.util.zip's native methods refuse it: a range message,
    // thrown as ArrayIndexOutOfBoundsException, and the array's length read first.
    public static void range(byte[] b, int off, int len) {
        int n = b.length;
        if (off < 0 || len < 0 || off > n - len) {
            throw new ArrayIndexOutOfBoundsException(
                    "Range [" + off + ", " + off + " + " + len + ") out of bounds for length " + n);
        }
    }
}
