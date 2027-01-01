import java.util.*;

public class Edge {

	static String z(TimeZone zone, long at, int dst) {
		Calendar c = new GregorianCalendar(zone);
		c.setTimeInMillis(at);
		if (dst >= 0) {
			c.set(Calendar.DST_OFFSET, dst);
		}
		return String.format(Locale.US, "%tz %<tZ", c) + " (" + c.get(Calendar.DST_OFFSET) + ")";
	}

	public static void main(String[] args) {
		long winter = 1_798_761_599_999L, summer = 1_783_000_000_123L;
		for (long at : new long[] { winter, summer }) {
			System.out.println(z(new SimpleTimeZone(3_600_000, "GMT+05:00"), at, -1));
			SimpleTimeZone two = new SimpleTimeZone(3_600_000, "MY", Calendar.MARCH, -1, Calendar.SUNDAY, 3_600_000, Calendar.OCTOBER, -1, Calendar.SUNDAY, 3_600_000, 7_200_000);
			System.out.println(z(two, at, -1));
			System.out.println(z(two, at, 1_800_000));
			System.out.println(z(two, at, 0));
			TimeZone moved = TimeZone.getTimeZone("GMT+09:00");
			moved.setRawOffset(3_600_000);
			System.out.println(z(moved, at, -1));
			System.out.println(z(moved, at, 1_800_000));
			TimeZone utc = TimeZone.getTimeZone("UTC");
			utc.setRawOffset(3_600_000);
			System.out.println(z(utc, at, -1));
			System.out.println(z(TimeZone.getTimeZone("GMT+09:00"), at, 3_600_000));
			System.out.println(z(TimeZone.getTimeZone("UTC"), at, 3_600_000));
			TimeZone renamed = TimeZone.getTimeZone("America/New_York");
			renamed.setID("Here");
			System.out.println(z(renamed, at, -1));
			TimeZone odd = new SimpleTimeZone(3_600_500, "ms");
			System.out.println(z(odd, at, -1));
			TimeZone far = new SimpleTimeZone(360_000_000, "far");
			System.out.println(z(far, at, -1));
			TimeZone back = new SimpleTimeZone(-1_800_000, "back");
			System.out.println(z(back, at, -1));
			SimpleTimeZone dutch = new SimpleTimeZone(-1_800_000, "up", Calendar.MARCH, -1, Calendar.SUNDAY, 3_600_000, Calendar.OCTOBER, -1, Calendar.SUNDAY, 3_600_000);
			System.out.println(z(dutch, at, -1));
			TimeZone blank = new SimpleTimeZone(3_600_000, "");
			System.out.println(z(blank, at, -1));
		}
	}
}
