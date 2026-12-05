// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// An address of four octets (Inet4Address) or of sixteen (Inet6Address), with the name
// it was given, looked up or found under. A text in numbers is read here and asks
// nothing of the host; a name is asked of the host's resolver, where the target has
// one (rontolisp.internal.Names). What a JDK 25 reads as numbers -- the forms of four
// octets, the forms of RFC 4291 section 2.2, a scope by number -- which texts it asks
// the resolver for and which it refuses before asking, the words of each refusal, the
// order of a name's addresses, the predicates' ranges and the hash code of sixteen
// octets are its answers to probes (.todo/artefacts/n79-*/README.md).
package java.net;

import java.io.Serializable;
import rontolisp.internal.Names;

public class InetAddress implements Serializable {

    // The name: given, the one looked up, or the one a reverse lookup found (the
    // address's text where it found none); null while none is known.
    String name;

    // Four octets, or sixteen.
    final byte[] octets;

    InetAddress(String name, byte[] octets) {
        this.name = name;
        this.octets = octets;
    }

    // The address a host's transport wrote (four numbers with dots, or sixteen octets in
    // any form RFC 4291 allows) under NAME; every interface's (0.0.0.0) for no text or
    // another.
    static InetAddress of(String name, String text) {
        byte[] four = text == null ? null : four(text, false);
        if (four != null) {
            return new Inet4Address(name, four);
        }
        byte[] sixteen = text == null ? null : sixteen(text);
        if (sixteen != null) {
            return mapped(sixteen) ? new Inet4Address(name, last4(sixteen)) : new Inet6Address(name, sixteen, -1);
        }
        return new Inet4Address(name, new byte[4]);
    }

    // The address a text spells in numbers -- localhost, any case, and an empty text are
    // the loopback address -- or null for a name. What a JDK refuses to read as one
    // throws.
    static InetAddress spelled(String host) throws UnknownHostException {
        if (host.isEmpty() || host.equalsIgnoreCase("localhost")) {
            return new Inet4Address(host.isEmpty() ? "localhost" : host, new byte[] { 127, 0, 0, 1 });
        }
        return literal(host);
    }

    // A text in numbers -- four octets, sixteen (in brackets or not, with a scope by
    // number) -- or null for any other text, a name. A text that tries sixteen octets
    // and is none throws.
    static InetAddress literal(String host) throws UnknownHostException {
        if (host.startsWith("[")) {
            if (host.length() < 2 || !host.endsWith("]")) {
                throw invalid(host);
            }
            InetAddress found = scoped(host.substring(1, host.length() - 1), true);
            if (found == null) {
                throw invalid(host);
            }
            return found;
        }
        if (host.isEmpty() || (hex(host.charAt(0)) < 0 && host.charAt(0) != ':')) {
            return null;
        }
        byte[] four = four(host, false);
        if (four != null) {
            return new Inet4Address(null, four);
        }
        if (host.indexOf(':') < 0) {
            return null;
        }
        InetAddress found = scoped(host, true);
        if (found == null) {
            throw invalid(host);
        }
        return found;
    }

    private static UnknownHostException invalid(String host) {
        return new UnknownHostException(host + ": invalid IPv6 address literal");
    }

    // Sixteen octets in TEXT with a scope after a % -- a number that fits an int, or
    // for a text that NAMES none an interface -- or null for no such text. An address
    // of four octets written in sixteen is one of four, and has no scope.
    static InetAddress scoped(String text, boolean names) throws UnknownHostException {
        int percent = text.indexOf('%');
        byte[] sixteen = sixteen(percent < 0 ? text : text.substring(0, percent));
        if (sixteen == null) {
            return null;
        }
        if (percent < 0) {
            return mapped(sixteen) ? new Inet4Address(null, last4(sixteen)) : new Inet6Address(null, sixteen, -1);
        }
        String scope = text.substring(percent + 1);
        if (scope.isEmpty()) {
            return null;
        }
        int id = 0;
        for (int i = 0; i < scope.length() && id >= 0; i++) {
            char c = scope.charAt(i);
            id = c >= '0' && c <= '9' && id <= (Integer.MAX_VALUE - (c - '0')) / 10 ? id * 10 + (c - '0') : -1;
        }
        if (id < 0) {
            // no interface is looked up: the subset knows none by its name
            if (!names) {
                return null;
            }
            throw new UnknownHostException("no such interface " + scope);
        }
        if (mapped(sixteen)) {
            if (!names) {
                return null;
            }
            throw new UnknownHostException(text + ": invalid IPv4-mapped address");
        }
        return new Inet6Address(null, sixteen, id);
    }

    // The value of a hexadecimal digit, or -1.
    static int hex(char c) {
        return c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
    }

    // The four octets of one to four numbers with dots between, each but the last an
    // octet and the last filling the octets left: decimal in a text of fifteen
    // characters at most, or with POSIX the forms of C's inet_aton -- a part octal after
    // a 0, hexadecimal after 0x -- of any length. Null for any other text.
    static byte[] four(String text, boolean posix) {
        if (text.isEmpty() || (!posix && text.length() > 15)) {
            return null;
        }
        long[] parts = new long[4];
        int count = 0;
        int i = 0;
        while (true) {
            if (count == 4 || i == text.length()) {
                return null;
            }
            int radix = 10;
            if (posix && text.charAt(i) == '0' && i + 1 < text.length() && (text.charAt(i + 1) == 'x' || text.charAt(i + 1) == 'X')) {
                radix = 16;
                i += 2;
            }
            else if (posix && text.charAt(i) == '0') {
                radix = 8;
            }
            long value = 0;
            int digits = 0;
            while (i < text.length() && text.charAt(i) != '.') {
                int digit = hex(text.charAt(i));
                if (digit < 0 || digit >= radix) {
                    return null;
                }
                value = value * radix + digit;
                if (value > 0xFFFFFFFFL) {
                    return null;
                }
                digits++;
                i++;
            }
            if (digits == 0) {
                return null;
            }
            parts[count++] = value;
            if (i == text.length()) {
                break;
            }
            i++;
        }
        for (int p = 0; p < count - 1; p++) {
            if (parts[p] > 255) {
                return null;
            }
        }
        if (parts[count - 1] >= 1L << (8 * (5 - count))) {
            return null;
        }
        byte[] octets = new byte[4];
        for (int p = 0; p < count - 1; p++) {
            octets[p] = (byte) parts[p];
        }
        long rest = parts[count - 1];
        for (int p = 3; p >= count - 1; p--) {
            octets[p] = (byte) rest;
            rest >>= 8;
        }
        return octets;
    }

    // The sixteen octets of the text forms of RFC 4291 section 2.2 -- eight groups of
    // hexadecimal digits, a :: for one or more groups of zeros, the last two groups
    // perhaps four decimal octets -- or null for any other text. A group may have any
    // number of digits up to the value 0xffff.
    static byte[] sixteen(String text) {
        int[] groups = new int[8];
        int count = 0;
        int gap = -1;
        int i = 0;
        int n = text.length();
        if (n >= 2 && text.charAt(0) == ':' && text.charAt(1) == ':') {
            gap = 0;
            i = 2;
        }
        else if (n == 0 || text.charAt(0) == ':') {
            return null;
        }
        while (i < n) {
            int start = i;
            int value = 0;
            while (i < n && hex(text.charAt(i)) >= 0) {
                value = value * 16 + hex(text.charAt(i));
                if (value > 0xFFFF) {
                    value = 0x10000;
                }
                i++;
            }
            if (i < n && text.charAt(i) == '.') {
                // the last two groups as four decimal octets
                byte[] four = count <= 6 ? fourOfSix(text.substring(start)) : null;
                if (four == null) {
                    return null;
                }
                groups[count++] = ((four[0] & 0xff) << 8) | (four[1] & 0xff);
                groups[count++] = ((four[2] & 0xff) << 8) | (four[3] & 0xff);
                i = n;
                break;
            }
            if (i == start || value > 0xFFFF || count == 8) {
                return null;
            }
            groups[count++] = value;
            if (i == n) {
                break;
            }
            if (text.charAt(i) != ':' || i + 1 == n) {
                return null;
            }
            i++;
            if (text.charAt(i) == ':') {
                if (gap >= 0) {
                    return null;
                }
                gap = count;
                i++;
            }
        }
        if (gap < 0 ? count != 8 : count > 7) {
            return null;
        }
        int[] full = new int[8];
        if (gap < 0) {
            full = groups;
        }
        else {
            for (int g = 0; g < gap; g++) {
                full[g] = groups[g];
            }
            int after = count - gap;
            for (int g = 0; g < after; g++) {
                full[8 - after + g] = groups[gap + g];
            }
        }
        byte[] octets = new byte[16];
        for (int g = 0; g < 8; g++) {
            octets[2 * g] = (byte) (full[g] >> 8);
            octets[2 * g + 1] = (byte) full[g];
        }
        return octets;
    }

    // Four decimal octets, all four written: the tail of a text of sixteen octets.
    private static byte[] fourOfSix(String text) {
        int dots = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '.') {
                dots++;
            }
        }
        return dots == 3 ? four(text, false) : null;
    }

    // Whether sixteen octets are an address of four octets mapped into sixteen
    // (::ffff:a.b.c.d).
    static boolean mapped(byte[] sixteen) {
        for (int i = 0; i < 10; i++) {
            if (sixteen[i] != 0) {
                return false;
            }
        }
        return sixteen[10] == (byte) 0xff && sixteen[11] == (byte) 0xff;
    }

    static byte[] last4(byte[] sixteen) {
        byte[] four = new byte[4];
        for (int i = 0; i < 4; i++) {
            four[i] = sixteen[12 + i];
        }
        return four;
    }

    public static InetAddress getByName(String host) throws UnknownHostException {
        return found(host, false)[0];
    }

    public static InetAddress[] getAllByName(String host) throws UnknownHostException {
        return found(host, true);
    }

    // The addresses of HOST: the loopback address for none, the one its numbers spell,
    // or those its name has, every address of four octets first. A text C's inet_aton
    // reads and a JDK does not is refused before the resolver is asked.
    private static InetAddress[] found(String host, boolean all) throws UnknownHostException {
        if (host == null || host.isEmpty()) {
            return new InetAddress[] { getLoopbackAddress() };
        }
        InetAddress literal = literal(host);
        if (literal != null) {
            return new InetAddress[] { literal };
        }
        if (four(host, true) != null) {
            throw new UnknownHostException(host);
        }
        Object answer = Names.lookup(host);
        if (Names.failed(answer)) {
            // localhost is the loopback address where the resolver does not know it
            if (host.equalsIgnoreCase("localhost")) {
                return new InetAddress[] { getLoopbackAddress() };
            }
            String why = Names.text(answer);
            throw new UnknownHostException(all || why.isEmpty() ? host : host + ": " + why);
        }
        return named(host, answer);
    }

    // The addresses a lookup answered, under NAME: those of four octets first, each
    // family in the resolver's order.
    static InetAddress[] named(String name, Object answer) {
        int count = 0;
        for (Object at = answer; at != null; at = Names.rest(at)) {
            count++;
        }
        InetAddress[] made = new InetAddress[count];
        int next = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (Object at = answer; at != null; at = Names.rest(at)) {
                byte[] octets = Names.octets(at);
                if ((octets.length == 4) == (pass == 0)) {
                    made[next++] = octets.length == 4 ? new Inet4Address(name, octets) : new Inet6Address(name, octets, -1);
                }
            }
        }
        return made;
    }

    // An address of four octets, or of sixteen (one of four octets mapped into sixteen
    // is one of four), under HOST: the name in brackets is the name.
    public static InetAddress getByAddress(String host, byte[] addr) throws UnknownHostException {
        if (host != null && host.length() > 1 && host.charAt(0) == '[' && host.charAt(host.length() - 1) == ']') {
            host = host.substring(1, host.length() - 1);
        }
        if (addr != null && addr.length == 4) {
            return new Inet4Address(host, addr.clone());
        }
        if (addr != null && addr.length == 16) {
            return mapped(addr) ? new Inet4Address(host, last4(addr)) : new Inet6Address(host, addr.clone(), -1);
        }
        throw new UnknownHostException("addr is of illegal length");
    }

    public static InetAddress getByAddress(byte[] addr) throws UnknownHostException {
        return getByAddress(null, addr);
    }

    // The host's own name and the first of its addresses, as getByName answers for it.
    public static InetAddress getLocalHost() throws UnknownHostException {
        Object answer = Names.local();
        if (Names.failed(answer)) {
            throw new UnknownHostException(Names.text(answer));
        }
        String host = Names.text(Names.first(answer));
        return named(host, Names.rest(answer))[0];
    }

    public static InetAddress getLoopbackAddress() {
        return new Inet4Address("localhost", new byte[] { 127, 0, 0, 1 });
    }

    public static InetAddress ofLiteral(String ipAddressLiteral) {
        InetAddress found = parsed(ipAddressLiteral, true, true);
        if (found == null) {
            throw refused(ipAddressLiteral);
        }
        return found;
    }

    // The address a literal spells -- of four octets, of sixteen, or either -- or null.
    static InetAddress parsed(String text, boolean fours, boolean sixteens) {
        if (text == null) {
            throw new NullPointerException();
        }
        if (fours) {
            byte[] four = four(text, false);
            if (four != null) {
                return new Inet4Address(null, four);
            }
        }
        if (!sixteens) {
            return null;
        }
        String inner = text.length() > 1 && text.charAt(0) == '[' && text.charAt(text.length() - 1) == ']'
                ? text.substring(1, text.length() - 1) : text;
        try {
            return scoped(inner, false);
        }
        catch (UnknownHostException never) {
            return null;
        }
    }

    static IllegalArgumentException refused(String text) {
        return new IllegalArgumentException("Invalid IP address literal: " + text);
    }

    public byte[] getAddress() {
        return octets.clone();
    }

    public String getHostAddress() {
        return (octets[0] & 0xff) + "." + (octets[1] & 0xff) + "." + (octets[2] & 0xff) + "." + (octets[3] & 0xff);
    }

    // The name, else the one the host's resolver gives the address, else the address
    // itself: kept for every later answer.
    public String getHostName() {
        if (name == null) {
            String found = Names.nameOf(octets);
            name = found == null ? getHostAddress() : found;
        }
        return name;
    }

    // The name the host's resolver gives the address, whatever name it was given, else
    // the address itself.
    public String getCanonicalHostName() {
        String found = Names.nameOf(octets);
        return found == null ? getHostAddress() : found;
    }

    public boolean isLoopbackAddress() {
        return (octets[0] & 0xff) == 127;
    }

    public boolean isAnyLocalAddress() {
        return octets[0] == 0 && octets[1] == 0 && octets[2] == 0 && octets[3] == 0;
    }

    public boolean isLinkLocalAddress() {
        return (octets[0] & 0xff) == 169 && (octets[1] & 0xff) == 254;
    }

    public boolean isSiteLocalAddress() {
        int a = octets[0] & 0xff;
        int b = octets[1] & 0xff;
        return a == 10 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168);
    }

    public boolean isMulticastAddress() {
        return (octets[0] & 0xf0) == 0xe0;
    }

    public boolean isMCGlobal() {
        int a = octets[0] & 0xff;
        return a >= 224 && a <= 238 && !(a == 224 && octets[1] == 0 && octets[2] == 0);
    }

    public boolean isMCNodeLocal() {
        return false;
    }

    public boolean isMCLinkLocal() {
        return (octets[0] & 0xff) == 224 && octets[1] == 0 && octets[2] == 0;
    }

    public boolean isMCSiteLocal() {
        return (octets[0] & 0xff) == 239 && (octets[1] & 0xff) == 255;
    }

    public boolean isMCOrgLocal() {
        return (octets[0] & 0xff) == 239 && (octets[1] & 0xfc) == 192;
    }

    public boolean equals(Object o) {
        if (!(o instanceof InetAddress) || ((InetAddress) o).octets.length != octets.length) {
            return false;
        }
        byte[] other = ((InetAddress) o).octets;
        for (int i = 0; i < octets.length; i++) {
            if (octets[i] != other[i]) {
                return false;
            }
        }
        return true;
    }

    public int hashCode() {
        return ((octets[0] & 0xff) << 24) | ((octets[1] & 0xff) << 16) | ((octets[2] & 0xff) << 8) | (octets[3] & 0xff);
    }

    public String toString() {
        return (name == null ? "" : name) + "/" + getHostAddress();
    }
}
