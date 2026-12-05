package am.ik.rontolisp.runtime;

import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * The host's resolver as the interpreter and the JVM backend ask it: the JDK's own
 * lookups of a name ({@code rontolisp::%host-lookup}), of the name of an address
 * ({@code rontolisp::%host-name-of}) and of the host's own name and address
 * ({@code rontolisp::%host-local}). The interpreter calls the forms over Java values, the
 * JVM backend the forms over rontolisp values (a cons an {@code Object[2]}, a string its
 * quote-wrapped text, an octet vector a {@code byte[]}). Nothing here throws: a lookup
 * that finds nothing answers the text of why, the JDK's words after the name -- empty
 * where the JDK says the name alone.
 *
 * <p>
 * The class imports nothing of rontolisp, so it travels beside a compiled program that
 * asks ({@code .kb/jvm-export.md}, "What travels").
 */
public final class RontoNames {

	private RontoNames() {
	}

	/**
	 * The addresses a name has: those of four octets first, then those of sixteen, each
	 * family in the order the resolver gives it, as the JDK's {@code getAllByName}
	 * answers.
	 * @param name the name, or an address in numbers
	 * @return the addresses' octets, or the text of why there are none
	 */
	public static Object addresses(String name) {
		try {
			// getByName says why after the name where it finds nothing, where
			// getAllByName's message is the name alone; found, the name is in the JDK's
			// cache for getAllByName
			InetAddress.getByName(name);
			InetAddress[] found = InetAddress.getAllByName(name);
			byte[][] octets = new byte[found.length][];
			for (int i = 0; i < found.length; i++) {
				octets[i] = found[i].getAddress();
			}
			return octets;
		}
		catch (UnknownHostException why) {
			return reason(name, why);
		}
	}

	/**
	 * The name the resolver gives an address.
	 * @param octets four or sixteen octets
	 * @return the name, or {@code null} for none
	 */
	@SuppressWarnings("NullAway")
	public static String nameOf(byte[] octets) {
		try {
			InetAddress address = InetAddress.getByAddress(octets);
			String name = address.getHostName();
			return name.equals(address.getHostAddress()) ? null : name;
		}
		catch (UnknownHostException ex) {
			return null;
		}
	}

	/**
	 * The host's own name and the address the JDK's {@code getLocalHost} answers for it.
	 * @return the name and the octets, or the text of why there are none
	 */
	public static Object local() {
		try {
			InetAddress local = InetAddress.getLocalHost();
			return new Object[] { local.getHostName(), local.getAddress() };
		}
		catch (UnknownHostException ex) {
			return String.valueOf(ex.getMessage());
		}
	}

	/**
	 * The JDK's words for why a lookup of NAME found nothing, the name left out: none
	 * where it says the name alone, as it does for a name its cache holds no address of.
	 */
	private static String reason(String name, UnknownHostException why) {
		String message = String.valueOf(why.getMessage());
		return message.equals(name) ? ""
				: message.startsWith(name + ": ") ? message.substring(name.length() + 2) : message;
	}

	/**
	 * The JVM backend's {@code %host-lookup}.
	 * @param name the name, a quoted string
	 * @return a list of {@code byte[]}, or the reason, a quoted string
	 */
	@SuppressWarnings("NullAway")
	public static Object lookup(Object name) {
		Object found = addresses(text(name));
		if (found instanceof String why) {
			return "\"" + why + "\"";
		}
		byte[][] octets = (byte[][]) found;
		Object list = null;
		for (int i = octets.length - 1; i >= 0; i--) {
			list = new Object[] { octets[i], list };
		}
		return list;
	}

	/**
	 * The JVM backend's {@code %host-name-of}.
	 * @param octets a {@code byte[]}
	 * @return the name, a quoted string, or {@code null}: for anything but an address too
	 */
	@SuppressWarnings("NullAway")
	public static Object nameOfValue(Object octets) {
		String name = octets instanceof byte[] address ? nameOf(address) : null;
		return name == null ? null : "\"" + name + "\"";
	}

	/**
	 * The JVM backend's {@code %host-local}.
	 * @return a list of the name, a quoted string, then the address, a {@code byte[]}; or
	 * the reason, a quoted string
	 */
	public static Object localValue() {
		Object found = local();
		if (found instanceof Object[] pair) {
			return new Object[] { "\"" + pair[0] + "\"", new Object[] { pair[1], null } };
		}
		return "\"" + found + "\"";
	}

	private static String text(Object value) {
		String quoted = (String) value;
		return quoted.substring(1, quoted.length() - 1);
	}

}
