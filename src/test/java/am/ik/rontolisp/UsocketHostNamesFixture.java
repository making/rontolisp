package am.ik.rontolisp;

/**
 * What {@code usocket:host-to-hostname} and {@code usocket:get-host-by-name} answer, as
 * upstream usocket answers on SBCL ({@code .kb/tcp-sockets.md}, "The usocket shim"):
 * every host designator rendered, sixteen octets in upstream's text; an address in
 * numbers and {@code localhost} read without the resolver; a text with a colon that is no
 * address refused before it. {@link #NUMBERS} asks no resolver, so it answers on Preview
 * 1 too; {@link #RESOLVED} asks it for a name of no address, an
 * {@code ns-host-not-found-error} naming it on every target with a resolver -- a
 * component without lookup permission included.
 */
public final class UsocketHostNamesFixture {

	private UsocketHostNamesFixture() {
	}

	/** The designators and the texts answered without the resolver. */
	public static final String NUMBERS = """
			(print (list (usocket:host-to-hostname nil)
			             (usocket:host-to-hostname "example.com")
			             (usocket:host-to-hostname #(192 168 0 1))
			             (usocket:host-to-hostname 2130706433)
			             (usocket:host-to-hostname #(32 1 13 184 0 0 0 0 0 0 0 0 0 0 0 1))
			             (usocket:host-to-hostname #(0 1 0 0 0 0 0 3 0 0 0 0 0 0 0 8))
			             (usocket:vector-quad-to-dotted-quad #(10 20 30 255))))
			(print (mapcar #'usocket:get-host-by-name
			               '("127.0.0.1" "LocalHost" "0x7f.1" "1.2.3" "::ffff:1.2.3.4" "fe80::1%1")))
			(print (list (usocket:host-to-hostname (usocket:get-host-by-name "::1"))
			             (handler-case (usocket:get-host-by-name "[::1]")
			               (usocket:ns-host-not-found-error (c) (usocket:host-or-ip c)))))
			""";

	/** What {@link #NUMBERS} prints. */
	public static final String NUMBERS_EXPECTED = """
			("0.0.0.0" "example.com" "192.168.0.1" "127.0.0.1" "2001:DB8::1" "1::3:0:0:0:8" \
			"10.20.30.255")
			(#(127 0 0 1) #(127 0 0 1) #(127 0 0 1) #(1 2 0 3) #(0 0 0 0 0 0 0 0 0 0 255 255 1 2 3 4) \
			#(254 128 0 0 0 0 0 0 0 0 0 0 0 0 0 1))
			("::1" "[::1]")""";

	/** A name of no address, asked of the resolver. */
	public static final String RESOLVED = """
			(print (handler-case (usocket:get-host-by-name "no-such-host.invalid")
			         (usocket:ns-host-not-found-error (c)
			           (list (usocket:host-or-ip c) (typep c 'usocket:ns-error)
			                 (typep c 'usocket:socket-condition)))))
			""";

	/** What {@link #RESOLVED} prints. */
	public static final String RESOLVED_EXPECTED = "(\"no-such-host.invalid\" T NIL)";

}
