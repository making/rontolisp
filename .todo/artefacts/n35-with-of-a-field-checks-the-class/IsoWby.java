import java.time.*;
import java.time.chrono.*;
import java.time.temporal.*;
public class IsoWby {
    public static void main(String[] a) {
        LocalDateTime t = LocalDateTime.of(2026, 3, 7, 12, 0);
        for (WeekFields w : new WeekFields[] {WeekFields.ISO, WeekFields.SUNDAY_START}) {
            try { System.out.println(t.with(w.weekBasedYear(), 2028)); } catch (RuntimeException e) { System.out.println(e); }
            try { System.out.println(t.atZone(ZoneOffset.UTC).with(w.weekBasedYear(), 2028)); } catch (RuntimeException e) { System.out.println(e); }
            try { System.out.println(t.atOffset(ZoneOffset.UTC).with(w.weekBasedYear(), 2028)); } catch (RuntimeException e) { System.out.println(e); }
            try { System.out.println(w.weekBasedYear().adjustInto(t, 2028)); } catch (RuntimeException e) { System.out.println(e); }
            try { System.out.println(w.weekOfYear().adjustInto(t, 2)); } catch (RuntimeException e) { System.out.println(e); }
        }
    }
}
