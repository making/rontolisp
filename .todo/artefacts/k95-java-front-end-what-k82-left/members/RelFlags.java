import java.util.Locale;

// The specifier a MissingFormatArgumentException names: the order it writes the flags in,
// asked of every pair of flags written both ways, and of an index beside the flag '<'.
public class RelFlags {
	static String t(String control, Object... arguments) {
		try {
			return "[" + String.format(Locale.ROOT, control, arguments) + "]";
		}
		catch (RuntimeException e) {
			return e.toString();
		}
	}

	public static void main(String[] args) {
		String flags = "-#+ 0,(<";
		for (int i = 0; i < flags.length(); i++) {
			for (int j = 0; j < flags.length(); j++) {
				if (i != j) {
					String control = "%" + flags.charAt(i) + flags.charAt(j) + "9d";
					System.out.println(control + " -> " + t(control));
				}
			}
		}
		for (String control : new String[] { "%-9s", "%#x", "%+d", "% d", "%09d", "%,d", "%(d", "%<d", "%-#9x", "%2$-9s",
				"%2$<-9s", "%9.3s", "%<9.3s", "%-<#9.3s", "%<tY", "%<TY", "%<S", "%<-#+9.3e", "%<(,+09.3f" }) {
			System.out.println(control + " -> " + t(control));
		}
	}
}
