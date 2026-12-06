// Written here (.kb/java-frontend-provenance.md): what a JDK's HttpServer does with an
// unresolved address, and what its getAddress() answers for each kind of address given.
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;

public class Bound {
    static void create(String what, InetSocketAddress at) {
        try {
            HttpServer server = HttpServer.create(at, 0);
            System.out.println(what + " create: " + shown(server.getAddress(), at.getPort()));
            server.stop(0);
            System.out.println(what + " after stop: " + shown(server.getAddress(), at.getPort()));
        }
        catch (Throwable thrown) {
            System.out.println(what + " create threw " + thrown);
        }
    }

    // the address with an ephemeral port written as p
    static String shown(InetSocketAddress a, int given) {
        if (a == null) {
            return "null";
        }
        String text = a.toString();
        if (given == 0) {
            text = text.substring(0, text.lastIndexOf(':')) + ":p" + (a.getPort() > 0 ? "" : "?");
        }
        return text + " name=" + a.getHostString() + " unresolved=" + a.isUnresolved()
                + " any=" + (a.getAddress() != null && a.getAddress().isAnyLocalAddress())
                + " class=" + (a.getAddress() == null ? "-" : a.getAddress().getClass().getSimpleName());
    }

    public static void main(String[] args) throws Exception {
        System.out.println("given new InetSocketAddress(0): " + new InetSocketAddress(0) + " "
                + new InetSocketAddress(0).getAddress().getClass().getSimpleName());
        create("unresolved localhost", InetSocketAddress.createUnresolved("localhost", 0));
        create("unresolved 127.0.0.1", InetSocketAddress.createUnresolved("127.0.0.1", 0));
        create("name of no address", new InetSocketAddress("no-such-host.invalid", 0));
        create("name localhost", new InetSocketAddress("localhost", 0));
        create("numbers 127.0.0.1", new InetSocketAddress("127.0.0.1", 0));
        create("loopback", new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        create("127.0.0.1 named files.invalid",
                new InetSocketAddress(InetAddress.getByAddress("files.invalid", new byte[] {127, 0, 0, 1}), 0));
        create("numbers ::1", new InetSocketAddress("::1", 0));
        create("wildcard port", new InetSocketAddress(0));
        create("wildcard null address", new InetSocketAddress((InetAddress) null, 0));
        create("numbers 0.0.0.0", new InetSocketAddress("0.0.0.0", 0));
        create("getByName 0.0.0.0", new InetSocketAddress(InetAddress.getByName("0.0.0.0"), 0));
        create("numbers ::", new InetSocketAddress("::", 0));
        // a fixed port: the first free one found by a probe server
        java.net.ServerSocket finder = new java.net.ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        int port = finder.getLocalPort();
        finder.close();
        InetSocketAddress fixed = new InetSocketAddress("localhost", port);
        HttpServer server = HttpServer.create(fixed, 0);
        System.out.println("fixed port localhost: " + server.getAddress().toString().replace(":" + port, ":P")
                + " same object=" + (server.getAddress() == fixed));
        server.stop(0);
        // bind after create()
        HttpServer later = HttpServer.create();
        System.out.println("unbound getAddress: " + later.getAddress());
        try {
            later.bind(InetSocketAddress.createUnresolved("localhost", 0), 0);
            System.out.println("bind unresolved: bound " + later.getAddress());
        }
        catch (Throwable thrown) {
            System.out.println("bind unresolved threw " + thrown);
        }
        System.out.println("after the refused bind getAddress: " + later.getAddress());
        try {
            later.bind(new InetSocketAddress("localhost", 0), 0);
            System.out.println("bind again: " + shown(later.getAddress(), 0));
        }
        catch (Throwable thrown) {
            System.out.println("bind again threw " + thrown);
        }
        try {
            later.start();
            later.stop(0);
            System.out.println("start and stop: fine");
        }
        catch (Throwable thrown) {
            System.out.println("start threw " + thrown);
        }
        HttpServer twice = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            twice.bind(InetSocketAddress.createUnresolved("localhost", 0), 0);
        }
        catch (Throwable thrown) {
            System.out.println("bound, then bind unresolved threw " + thrown);
        }
        twice.stop(0);
        HttpServer noName = HttpServer.create();
        try {
            noName.bind(new InetSocketAddress("no-such-host.invalid", 0), 0);
        }
        catch (Throwable thrown) {
            System.out.println("bind a name of no address threw " + thrown);
        }
        // a second address: create(null) then bind(null)
        HttpServer none = HttpServer.create(null, 0);
        try {
            none.bind(null, 0);
        }
        catch (Throwable thrown) {
            System.out.println("bind null threw " + thrown);
        }
    }
}
