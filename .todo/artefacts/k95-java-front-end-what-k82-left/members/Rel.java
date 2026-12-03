import java.util.Formatter;
import java.util.Locale;

// The relative index of a format specifier (the flag '<'): which argument it takes after
// each kind of specifier, and what a format with none before it throws.
public class Rel {
	static void t(String control, Object... arguments) {
		String made;
		try {
			made = "[" + String.format(Locale.ROOT, control, arguments) + "]";
		}
		catch (RuntimeException e) {
			made = e.toString();
		}
		System.out.println(control.replace("\n", "\\n") + " -> " + made);
	}

	public static void main(String[] args) {
		t("%s %<s", "a", "b");
		t("%s %<s %s", "a", "b");
		t("%s %s %<s %s", "a", "b", "c");
		t("%2$s %<s %s", "a", "b");
		t("%2$s %<s %<s %s %s", "a", "b");
		t("%<s", "a");
		t("%<s %s", "a");
		t("%s %<d", "a");
		t("%d %<x %<o %<5d|%<-5d|%<05d", 255);
		t("%s%n%<s", "a");
		t("%s%%%<s", "a");
		t("%n%<s", "a");
		t("%%%<s", "a");
		t("%1$<s", "a", "b");
		t("%s %2$<s", "a", "b");
		t("%s %<2$s", "a", "b");
		t("%<<s", "a");
		t("%s %<<s", "a");
		t("%s %-<5s|", "a");
		t("%s %<-5s|", "a");
		t("%s %<S %<10.2s|", "abc");
		t("%3$s %<s %1$s %<s %s %<s", "a", "b", "c");
		t("%s %<s %<s", (Object[]) null);
		t("%<s %s", (Object[]) null);
		t("%s %<s");
		t("%b %<s %<h", true);
		t("%c %<d %<s", 'x');
		t("%c %<d", 120);
		t("%e %<f %<g %<a %<s", 1.5);
		t("%tY-%<tm-%<td %<tH", java.time.LocalDateTime.of(2026, 12, 3, 4, 5, 6));
		t("%s %<tY", "a");
		t("%s %s %<s", "a");
		t("%2$s %<s %3$s", "a", "b");
		t("%<5s|", "a");
		t("%<-5.1S|", "a");
		t("%1$<5s|", "a");
		t("%s %2$<-5.1s|", "a", "b");
		t("%<tY", "a");
		t("%<n", "a");
		t("%s %<n|", "a");
		t("%<%", "a");
		t("%s %<%|", "a");
		t("%s %<5%|", "a");
		t("%--5s", "a");
		t("%s %<,d", "a");
		t("%d %<,d %<+d %<(d", -1234567);
		// the argument a formatter took last does not outlive its format call
		Formatter f = new Formatter(new StringBuilder(), Locale.ROOT);
		try {
			f.format("%s|", "p").format("%<s", "q");
		}
		catch (RuntimeException e) {
			System.out.println(f + " " + e);
		}
		try {
			new Formatter(new StringBuilder(), Locale.ROOT).format("%s|", "p").format("%<s");
		}
		catch (RuntimeException e) {
			System.out.println(e);
		}
		System.out.println("%s and %<s again".formatted("x"));
		System.out.printf("%d is %<x in hexadecimal%n", 255);
	}
}
