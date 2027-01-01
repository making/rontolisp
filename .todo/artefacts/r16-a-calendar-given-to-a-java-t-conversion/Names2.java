import java.time.*;
import java.time.format.*;
import java.util.*;

/** A calendar's %tZ beside java.time's z and beside what a rule of the id says. */
public class Names2 {

	static class Own extends TimeZone {
		public int getOffset(int era, int year, int month, int day, int dayOfWeek, int milliseconds) {
			return 5_400_000;
		}

		public void setRawOffset(int offsetMillis) {
		}

		public int getRawOffset() {
			return 5_400_000;
		}

		public boolean useDaylightTime() {
			return false;
		}

		public boolean inDaylightTime(Date date) {
			return false;
		}
	}

	static String z(Calendar c, Locale l) {
		return String.format(l, "%tZ", c);
	}

	public static void main(String[] args) {
		int all = 0, differ = 0;
		long hash = 7;
		StringBuilder texts = new StringBuilder();
		StringBuilder first = new StringBuilder();
		for (long at : new long[] { 1_798_761_599_999L, 1_783_000_000_123L, 0L, -1_500_000_000_000L, -3_000_000_000_000L,
				4_200_000_000_000L, 4_215_000_000_000L }) {
			for (String id : new TreeSet<>(ZoneId.getAvailableZoneIds())) {
				Calendar c = new GregorianCalendar(TimeZone.getTimeZone(id));
				c.setTimeInMillis(at);
				for (Locale l : List.of(Locale.US, Locale.ROOT, Locale.UK, Locale.CANADA)) {
					all++;
					String text = z(c, l);
					hash = hash * 31 + (id + at + l + text).hashCode();
					if (l == Locale.US) {
						texts.append(id).append(' ').append(text).append(' ');
					}
					String time = DateTimeFormatter.ofPattern("z", l).format(ZonedDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.of(id)));
					if (!text.equals(time)) {
						differ++;
						if (first.length() < 6000) {
							first.append(id).append(' ').append(at).append(' ').append(l).append(": ").append(text).append(" / ").append(time).append('\n');
						}
					}
				}
			}
		}
		System.out.println(all + " asked, " + differ + " differ from java.time's");
		System.out.print(first);
		System.out.println(hash);
		System.out.println(texts);
		TimeZone own = new Own();
		own.setID("Mine");
		for (TimeZone zone : List.of(own, new SimpleTimeZone(3_600_000, "MY"), new SimpleTimeZone(-12_600_000, "America/New_York"),
				new SimpleTimeZone(3_600_000, "Europe/Paris", Calendar.MARCH, -1, Calendar.SUNDAY, 3_600_000, Calendar.OCTOBER, -1, Calendar.SUNDAY, 3_600_000),
				new SimpleTimeZone(3_600_000, "MY", Calendar.MARCH, -1, Calendar.SUNDAY, 3_600_000, Calendar.OCTOBER, -1, Calendar.SUNDAY, 3_600_000),
				new SimpleTimeZone(0, "Z"), new SimpleTimeZone(0, "UTC"), new SimpleTimeZone(0, "GMT"), TimeZone.getTimeZone("GMT-00:00"), TimeZone.getTimeZone("GMT+5"),
				TimeZone.getTimeZone("GMT+05:30:15"), new SimpleTimeZone(3_661_000, "odd"), new SimpleTimeZone(-3_661_000, "odd"))) {
			for (long at : new long[] { 1_798_761_599_999L, 1_783_000_000_123L }) {
				Calendar c = new GregorianCalendar(zone);
				c.setTimeInMillis(at);
				System.out.println(zone.getClass().getSimpleName() + " " + zone.getID() + " " + String.format(Locale.US, "%tz", c) + " " + z(c, Locale.US) + " " + z(c, Locale.ROOT) + " "
						+ z(c, Locale.UK) + " " + z(c, Locale.CANADA));
			}
		}
		for (String id : List.of("UTC", "UCT", "Zulu", "Universal", "Etc/UTC", "Etc/UCT", "Etc/Universal", "Etc/Zulu", "GMT", "GMT0", "Greenwich", "Etc/GMT", "Etc/GMT0", "Etc/GMT+0", "Etc/GMT-0",
				"Etc/Greenwich", "Etc/GMT+5", "Etc/GMT-14", "UT", "JST", "PST", "EST", "MST", "HST", "ECT", "EST5EDT", "CET")) {
			Calendar c = new GregorianCalendar(TimeZone.getTimeZone(id));
			c.setTimeInMillis(1_798_761_599_999L);
			System.out.println(id + " " + z(c, Locale.US) + " " + z(c, Locale.ROOT) + " " + z(c, Locale.UK) + " " + z(c, Locale.CANADA));
		}
		// a daylight offset set by hand
		Calendar c = new GregorianCalendar(TimeZone.getTimeZone("America/New_York"), Locale.US);
		c.setTimeInMillis(1_798_761_599_999L);
		c.set(Calendar.DST_OFFSET, 3_600_000);
		System.out.println(String.format(Locale.US, "%tF %<tT %<tz %<tZ %<tQ", c) + " " + c.get(Calendar.DST_OFFSET));
		c.set(Calendar.ZONE_OFFSET, 0);
		System.out.println(String.format(Locale.US, "%tF %<tT %<tz %<tZ %<tQ", c) + " " + c.get(Calendar.ZONE_OFFSET));
	}
}
