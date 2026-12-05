// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The host's resolver as java.net's InetAddress reaches it: a name's addresses, the
// name of an address, and the host's own name with its addresses -- the target's own
// lookups (rontolisp::%host-lookup, %host-name-of, %host-local), where it has any. A
// call that finds nothing answers the text of why, in the host's words.
package rontolisp.internal;

public final class Names {

    private Names() {
    }

    // The addresses NAME has, in the order the host's resolver gives them: a list of
    // arrays of four or sixteen octets, or the text of why there are none.
    public static native Object lookup(String name);

    // The name the host's resolver gives an address of four or sixteen octets, or null
    // for none.
    public static native String nameOf(byte[] address);

    // The host's own name, then the addresses it has, as a list; or the text of why
    // there is none.
    public static native Object local();

    // Whether a call answered the text of why it found nothing.
    public static native boolean failed(Object answer);

    public static native String text(Object answer);

    // The first of a list, its rest, and the octets of its first.
    public static native Object first(Object list);

    public static native Object rest(Object list);

    public static native byte[] octets(Object list);
}
