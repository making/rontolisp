// Written here: what a JDK answers for names looked up, the local host and the
// reverse lookups, under a hosts file the probe names (-Djdk.net.hosts.file) and
// under the host's own resolver. The machine's name and addresses are left out.
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.concurrent.Callable;

public class Lookup {

    static String machine;

    static String attempt(Callable<Object> body) {
        try {
            Object value = body.call();
            String text = value instanceof Object[] array ? Arrays.toString(array) : String.valueOf(value);
            return hide(text);
        }
        catch (Throwable thrown) {
            return hide(thrown.toString());
        }
    }

    // the machine's addresses, left out of the output too
    static java.util.List<String> addresses = new java.util.ArrayList<>();

    static String hide(String text) {
        for (String address : addresses) {
            text = text.replace(address, "<address>");
        }
        return machine == null ? text : text.replace(machine, "<machine>");
    }

    public static void main(String[] args) throws Exception {
        try {
            machine = java.nio.file.Files.readString(java.nio.file.Path.of("/proc/sys/kernel/hostname")).strip();
        }
        catch (Exception e) {
            machine = null;
        }
        try {
            for (InetAddress a : InetAddress.getAllByName(machine)) {
                addresses.add(a.getHostAddress());
            }
            addresses.add(InetAddress.getLocalHost().getHostAddress());
        }
        catch (Exception e) {
            // a name of no address: nothing to leave out
        }
        String[] names = args.length > 0 ? args : new String[] { "localhost", "LocalHost", "alpha", "ALPHA", "six-only", "both-six-first",
                "no-such-host.invalid", "alpha.", "a b", "", "-", "..", "x..y" };
        for (String name : names) {
            System.out.println("getByName(" + name + ") -> " + attempt(() -> InetAddress.getByName(name)));
            System.out.println("getAllByName(" + name + ") -> " + attempt(() -> InetAddress.getAllByName(name)));
        }
        System.out.println("socket address of alpha: " + attempt(() -> new InetSocketAddress("alpha", 80)));
        System.out.println("socket address of no-such-host.invalid: " + attempt(() -> new InetSocketAddress("no-such-host.invalid", 80))
                + " unresolved " + attempt(() -> new InetSocketAddress("no-such-host.invalid", 80).isUnresolved()));
        System.out.println("socket address of six-only: " + attempt(() -> new InetSocketAddress("six-only", 80)));
        for (byte[] octets : new byte[][] { { 10, 1, 2, 3 }, { 10, 1, 2, 4 }, { 10, 9, 9, 9 }, { 127, 0, 0, 1 }, { 10, 7, 7, 7 },
                { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1 }, { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2 } }) {
            System.out.println("reverse " + Arrays.toString(octets) + ": " + attempt(() -> {
                InetAddress a = InetAddress.getByAddress(octets);
                String before = a.toString();
                String name = a.getHostName();
                String after = a.toString();
                String canonical = a.getCanonicalHostName();
                return "before " + before + " name " + name + " after " + after + " canonical " + canonical + " last " + a;
            }));
        }
        System.out.println("named alpha's canonical: " + attempt(() -> {
            InetAddress a = InetAddress.getByName("alpha");
            return a.getCanonicalHostName() + " then " + a;
        }));
        System.out.println("given name: " + attempt(() -> {
            InetAddress a = InetAddress.getByAddress("given", new byte[] { 10, 1, 2, 3 });
            return a.getHostName() + " canonical " + a.getCanonicalHostName() + " then " + a;
        }));
        System.out.println("literal 10.1.2.3: " + attempt(() -> {
            InetAddress a = InetAddress.getByName("10.1.2.3");
            return a + " name " + a.getHostName() + " then " + a;
        }));
        System.out.println("local host: " + attempt(() -> {
            InetAddress a = InetAddress.getLocalHost();
            return a.getClass().getSimpleName() + " " + a + " loopback " + a.isLoopbackAddress() + " canonical " + a.getCanonicalHostName();
        }));
        System.out.println("local host twice the same object: " + attempt(() -> InetAddress.getLocalHost() == InetAddress.getLocalHost()));
        System.out.println("loopback: " + attempt(() -> InetAddress.getLoopbackAddress() + " " + InetAddress.getLoopbackAddress().getClass().getSimpleName()));
        System.out.println("null: " + attempt(() -> InetAddress.getByName(null)) + " all " + attempt(() -> InetAddress.getAllByName(null)));
    }
}
