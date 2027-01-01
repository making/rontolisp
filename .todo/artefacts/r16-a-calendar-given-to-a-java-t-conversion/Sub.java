import java.util.*;

public class Sub {

	static final StringBuilder LOG = new StringBuilder();

	static class Own extends GregorianCalendar {

		Own() {
			super(TimeZone.getTimeZone("GMT"), Locale.US);
		}

		@Override
		public int get(int field) {
			LOG.append(" get").append(field);
			return field == YEAR ? super.get(field) + 543 : super.get(field);
		}

		@Override
		public long getTimeInMillis() {
			LOG.append(" millis");
			return super.getTimeInMillis();
		}

		@Override
		public TimeZone getTimeZone() {
			LOG.append(" zone");
			return super.getTimeZone();
		}

		@Override
		public Object clone() {
			LOG.append(" clone");
			return super.clone();
		}

		@Override
		public void setLenient(boolean lenient) {
			LOG.append(" lenient").append(lenient);
			super.setLenient(lenient);
		}
	}

	public static void main(String[] args) {
		Own c = new Own();
		c.setTimeInMillis(1_798_761_599_999L);
		for (char letter : "HIklMSLNpzZsQBbhAaCYyjmdeRTrDFc".toCharArray()) {
			LOG.setLength(0);
			String text = String.format(Locale.US, "%t" + letter, c);
			System.out.println(letter + " " + text + ":" + LOG);
		}
		Calendar pending = new GregorianCalendar(TimeZone.getTimeZone("GMT"), Locale.US);
		pending.clear();
		pending.set(2026, Calendar.FEBRUARY, 31);
		System.out.println(String.format("%tF", pending));
		pending.set(Calendar.MONTH, Calendar.MARCH);
		System.out.println(String.format("%tF", pending));
		Calendar strict = new GregorianCalendar(TimeZone.getTimeZone("GMT"), Locale.US);
		strict.setLenient(false);
		strict.set(2026, Calendar.FEBRUARY, 31);
		System.out.println(String.format("%tF", strict) + " " + strict.isLenient());
		try {
			System.out.println(strict.get(Calendar.MONTH));
		}
		catch (IllegalArgumentException e) {
			System.out.println(e.getMessage());
		}
		for (String zone : List.of("America/New_York", "Europe/London", "Asia/Tokyo", "GMT+09:00", "UTC", "Etc/GMT+5", "Asia/Kathmandu")) {
			for (Locale l : List.of(Locale.US, Locale.ROOT, Locale.UK, Locale.CANADA)) {
				System.out.print(TimeZone.getTimeZone(zone).getDisplayName(false, TimeZone.SHORT, l) + "/"
						+ TimeZone.getTimeZone(zone).getDisplayName(true, TimeZone.SHORT, l) + " ");
			}
			System.out.println(zone);
		}
		System.out.println(new SimpleTimeZone(3_600_000, "MY").getDisplayName(false, TimeZone.SHORT, Locale.US));
	}
}
