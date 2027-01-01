import java.util.*;

public class Cal {

	static final String EVERY = "HIklMSLNpzZsQBbhAaCYyjmdeRTrDFc";

	static String at(Locale l, char letter, Object c) {
		try {
			return String.format(l, "%t" + letter, c);
		}
		catch (Exception e) {
			return e.toString();
		}
	}

	static void every(String name, Object c) {
		StringBuilder line = new StringBuilder(name).append(':');
		for (char letter : EVERY.toCharArray()) {
			line.append(' ').append(letter).append('=').append(at(Locale.US, letter, c));
		}
		System.out.println(line);
		System.out.println("  upper: " + String.format(Locale.US, "%TB|%Tb|%TA|%Ta|%Tp|%TZ|%Tc|%Tr", c, c, c, c, c, c, c, c));
		for (Locale l : List.of(Locale.ROOT, Locale.UK, Locale.CANADA)) {
			StringBuilder words = new StringBuilder("  " + l + ":");
			for (char letter : "BbAapZrc".toCharArray()) {
				words.append(' ').append(at(l, letter, c));
			}
			System.out.println(words);
		}
	}

	static Calendar of(String zone, long millis) {
		Calendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
		c.setTimeInMillis(millis);
		return c;
	}

	public static void main(String[] args) {
		Calendar tokyo = new GregorianCalendar(TimeZone.getTimeZone("GMT+09:00"));
		tokyo.setTimeInMillis(1_798_761_599_999L);
		System.out.println(String.format(Locale.US, "%tF %<tT.%<tL %<tz %<tZ|%<tc|%<ts", tokyo));
		every("tokyo", tokyo);
		every("new york winter", of("America/New_York", 1_798_761_599_999L));
		every("new york summer", of("America/New_York", 1_783_000_000_123L));
		every("london summer", of("Europe/London", 1_783_000_000_123L));
		every("kolkata", of("Asia/Kolkata", 1_783_000_000_123L));
		every("utc", of("UTC", 0L));
		every("gmt", of("GMT", 1L));
		every("unknown", of("Nowhere/None", 1L));
		every("before 1970", of("America/New_York", -1L));
		every("before 1900", of("America/New_York", -3_000_000_000_123L));
		every("before 1582", of("GMT-03:30", -12_219_292_800_001L));
		every("day of change", of("GMT", -12_219_292_800_000L));
		every("year 1", of("GMT", -62_135_769_600_000L));
		every("bc", of("GMT", -62_135_769_600_001L));
		every("bc 500", of("GMT", -78_000_000_000_001L));
		every("year 12345", of("GMT", 327_400_000_000_000L));
		every("simple zone", new GregorianCalendar(new SimpleTimeZone(3_600_000, "MY")));
		Calendar set = new GregorianCalendar(TimeZone.getTimeZone("GMT"), Locale.US);
		set.clear();
		set.set(2026, Calendar.FEBRUARY, 31, 25, 61, 61);
		every("carried", set);
		System.out.println(set.isSet(Calendar.DAY_OF_WEEK) + " " + set.get(Calendar.MONTH));
		Calendar strict = new GregorianCalendar(TimeZone.getTimeZone("GMT"), Locale.US);
		strict.setLenient(false);
		strict.set(Calendar.MONTH, 14);
		System.out.println("strict: " + at(Locale.US, 'F', strict));
		Calendar none = null;
		System.out.println(String.format("%tF|%<tc|%<10tY|%<-10tY|%<Tc", none));
		System.out.println(String.format(Locale.US, "[%20tc][%-30tF][%12TB]", tokyo, tokyo, tokyo));
		Object held = tokyo;
		System.out.println(String.format(Locale.US, "%tF %1$tT %s", held, 7L));
		for (char letter : "DwWxGuvnE".toCharArray()) {
			System.out.println(letter + " " + at(Locale.US, letter, tokyo));
		}
	}
}
