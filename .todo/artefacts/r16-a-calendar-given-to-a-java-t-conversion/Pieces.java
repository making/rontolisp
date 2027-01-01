import java.util.*;

public class Pieces {

	static void show(Calendar c, GregorianCalendar g) {
		System.out.println(String.format("H [%tH] [%12tH] [%-12tH]", c, g, c));
		System.out.println(String.format("I [%tI] [%12tI] [%-12tI]", c, g, c));
		System.out.println(String.format("k [%tk] [%12tk] [%-12tk]", c, g, c));
		System.out.println(String.format("l [%tl] [%12tl] [%-12tl]", c, g, c));
		System.out.println(String.format("M [%tM] [%12tM] [%-12tM]", c, g, c));
		System.out.println(String.format("S [%tS] [%12tS] [%-12tS]", c, g, c));
		System.out.println(String.format("L [%tL] [%12tL] [%-12tL]", c, g, c));
		System.out.println(String.format("N [%tN] [%12tN] [%-12tN]", c, g, c));
		System.out.println(String.format("p [%tp] [%12tp] [%-12tp]", c, g, c));
		System.out.println(String.format("z [%tz] [%12tz] [%-12tz]", c, g, c));
		System.out.println(String.format("Z [%tZ] [%12tZ] [%-12tZ]", c, g, c));
		System.out.println(String.format("s [%ts] [%12ts] [%-12ts]", c, g, c));
		System.out.println(String.format("Q [%tQ] [%12tQ] [%-12tQ]", c, g, c));
		System.out.println(String.format("B [%tB] [%12tB] [%-12tB]", c, g, c));
		System.out.println(String.format("b [%tb] [%12tb] [%-12tb]", c, g, c));
		System.out.println(String.format("h [%th] [%12th] [%-12th]", c, g, c));
		System.out.println(String.format("A [%tA] [%12tA] [%-12tA]", c, g, c));
		System.out.println(String.format("a [%ta] [%12ta] [%-12ta]", c, g, c));
		System.out.println(String.format("C [%tC] [%12tC] [%-12tC]", c, g, c));
		System.out.println(String.format("Y [%tY] [%12tY] [%-12tY]", c, g, c));
		System.out.println(String.format("y [%ty] [%12ty] [%-12ty]", c, g, c));
		System.out.println(String.format("j [%tj] [%12tj] [%-12tj]", c, g, c));
		System.out.println(String.format("m [%tm] [%12tm] [%-12tm]", c, g, c));
		System.out.println(String.format("d [%td] [%12td] [%-12td]", c, g, c));
		System.out.println(String.format("e [%te] [%12te] [%-12te]", c, g, c));
		System.out.println(String.format("R [%tR] [%12tR] [%-12tR]", c, g, c));
		System.out.println(String.format("T [%tT] [%12tT] [%-12tT]", c, g, c));
		System.out.println(String.format("r [%tr] [%12tr] [%-12tr]", c, g, c));
		System.out.println(String.format("D [%tD] [%12tD] [%-12tD]", c, g, c));
		System.out.println(String.format("F [%tF] [%12tF] [%-12tF]", c, g, c));
		System.out.println(String.format("c [%tc] [%12tc] [%-12tc]", c, g, c));
		System.out.println(String.format(Locale.US, "B [%TB] [%<12TB]", g));
		System.out.println(String.format(Locale.US, "b [%Tb] [%<12Tb]", g));
		System.out.println(String.format(Locale.US, "h [%Th] [%<12Th]", g));
		System.out.println(String.format(Locale.US, "A [%TA] [%<12TA]", g));
		System.out.println(String.format(Locale.US, "a [%Ta] [%<12Ta]", g));
		System.out.println(String.format(Locale.US, "p [%Tp] [%<12Tp]", g));
		System.out.println(String.format(Locale.US, "Z [%TZ] [%<12TZ]", g));
		System.out.println(String.format(Locale.US, "c [%Tc] [%<12Tc]", g));
		System.out.println(String.format(Locale.US, "r [%Tr] [%<12Tr]", g));
		System.out.println(String.format(Locale.UK, "%tH %<tH", c));
		System.out.println(String.format(Locale.UK, "%tY %<tY", c));
		System.out.println(String.format(Locale.UK, "%tF %<tF", c));
		System.out.println(String.format(Locale.UK, "%tT %<tT", c));
		System.out.println(String.format(Locale.UK, "%tD %<tD", c));
		System.out.println(String.format(Locale.UK, "%tj %<tj", c));
		System.out.println(String.format(Locale.UK, "%tz %<tz", c));
		System.out.println(String.format(Locale.UK, "%ts %<ts", c));
		System.out.println(String.format(Locale.UK, "%tQ %<tQ", c));
		System.out.printf("%tF %<tT.%<tL %<tz %<tZ|%<tc|%<ts%n", c);
	}

	static class Own extends GregorianCalendar {
		Own() {
			super(TimeZone.getTimeZone("GMT"), Locale.US);
		}

		@Override
		public int get(int field) {
			return field == YEAR ? super.get(field) + 543 : super.get(field);
		}
	}

	static GregorianCalendar of(String zone, long millis) {
		GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
		c.setTimeInMillis(millis);
		return c;
	}

	static Calendar made() {
		System.out.print("made ");
		return of("GMT+09:00", 1_798_761_599_999L);
	}

	public static void main(String[] args) {
		GregorianCalendar tokyo = of("GMT+09:00", 1_798_761_599_999L);
		show(tokyo, tokyo);
		for (long at : new long[] { 1_798_761_599_999L, 1_783_000_000_123L, -1L, -12_219_292_800_001L, -62_135_769_600_001L, 327_400_000_000_000L }) {
			GregorianCalendar york = of("America/New_York", at);
			show(york, york);
		}
		show(null, null);
		Own own = new Own();
		own.setTimeInMillis(1_798_761_599_999L);
		show(own, own);
		GregorianCalendar pending = new GregorianCalendar(TimeZone.getTimeZone("GMT"), Locale.US);
		pending.clear();
		pending.set(2026, Calendar.FEBRUARY, 31);
		System.out.println(String.format("%tF", pending));
		pending.set(Calendar.MONTH, Calendar.MARCH);
		System.out.println(String.format("%tF", pending));
		System.out.println(String.format("%tF %<tT", made()));
		System.out.println(String.format("%1$tF %2$s %1$tT", made(), "x"));
		System.out.println(String.format("%tF %tT", made(), made()));
	}
}
