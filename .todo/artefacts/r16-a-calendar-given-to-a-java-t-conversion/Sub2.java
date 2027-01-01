import java.util.*;

public class Sub2 {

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
			System.out.println(letter + " " + text + ":");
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
	}
}
