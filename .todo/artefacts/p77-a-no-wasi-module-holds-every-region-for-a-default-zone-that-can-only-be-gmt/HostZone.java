import java.time.*;
import java.util.*;

/** What a JDK answers for the default zone, by what its host names. */
public class HostZone {

	public static void main(String[] args) {
		TimeZone zone = TimeZone.getDefault();
		ZoneId id = ZoneId.systemDefault();
		System.out.println("TimeZone " + zone.getID() + " " + zone.getRawOffset() + " " + zone.useDaylightTime()
				+ " | ZoneId " + id + " " + id.getId() + " " + id.normalized() + " " + (id instanceof ZoneOffset)
				+ " | toZoneId " + zone.toZoneId() + " | same " + zone.toZoneId().equals(id) + " | ZonedDateTime "
				+ ZonedDateTime.ofInstant(Instant.EPOCH, id) + " | Clock " + Clock.systemDefaultZone() + " | Date "
				+ new Date(0) + " | Calendar " + Calendar.getInstance().getTimeZone().getID());
	}

}
