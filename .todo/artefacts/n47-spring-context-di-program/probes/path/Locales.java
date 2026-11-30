import java.util.Arrays;
import java.util.List;
import java.util.Locale;

// What Locale.getAvailableLocales() answers of the locales the subset writes.
public class Locales {

	public static void main(String[] args) {
		List<Locale> all = Arrays.asList(Locale.getAvailableLocales());
		System.out.println(all.size() > 5);
		for (Locale locale : new Locale[] { Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA }) {
			System.out.println("[" + locale + "] " + all.contains(locale));
		}
		System.out.println(Locale.getAvailableLocales() != Locale.getAvailableLocales());
	}

}
