package am.ik.rontolisp.maven;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

import org.jspecify.annotations.Nullable;

/**
 * The build's clock as Maven's reproducible builds name it:
 * {@code project.build.outputTimestamp}, an ISO 8601 date and time with an offset
 * ({@code 2026-12-15T00:00:00Z}) or a count of seconds since the epoch, as the archivers
 * read it.
 */
final class OutputTimestamp {

	private OutputTimestamp() {
	}

	/**
	 * The timestamp as {@code SOURCE_DATE_EPOCH} writes a time, seconds since the epoch.
	 * @param value the property's value, {@code null} or a single character where the
	 * build is not reproducible (Maven's convention)
	 * @return the seconds, or {@code null} where there is no timestamp
	 * @throws IllegalArgumentException where the value is neither a count of seconds nor
	 * a date and time with an offset
	 */
	static @Nullable String epochSeconds(@Nullable String value) {
		if (value == null || value.strip().length() < 2) {
			return null;
		}
		String text = value.strip();
		if (text.chars().allMatch(c -> c >= '0' && c <= '9')) {
			return text;
		}
		try {
			return Long.toString(OffsetDateTime.parse(text).toEpochSecond());
		}
		catch (DateTimeParseException ex) {
			throw new IllegalArgumentException("project.build.outputTimestamp is neither a count of seconds since"
					+ " the epoch nor an ISO 8601 date and time with an offset: " + text, ex);
		}
	}

}
