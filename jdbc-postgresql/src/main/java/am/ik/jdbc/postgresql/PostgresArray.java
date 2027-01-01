package am.ik.jdbc.postgresql;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * An array by the text the server writes and reads for it (PostgreSQL documentation,
 * "Array Input and Output Syntax"): braces around each dimension, a delimiter between two
 * elements, an element in double quotes where it could be misread. The elements are read
 * from the text when they are asked for; nothing of the array is in the server.
 */
final class PostgresArray implements Array {

	private final PostgresConnection connection;

	// The array's type, not its elements'.
	private final int type;

	// Null once freed.
	private @Nullable String text;

	PostgresArray(PostgresConnection connection, int type, String text) {
		this.connection = connection;
		this.type = type;
		this.text = text;
	}

	/** The array's type. */
	int type() {
		return this.type;
	}

	/** The server's text of the array. */
	String text() throws SQLException {
		String held = this.text;
		if (held == null) {
			throw new SQLException("The array was freed", "HY010");
		}
		return held;
	}

	// Writing.

	/**
	 * The text of an array of the program's: of objects, or of a primitive type.
	 * @param delimiter what the elements' type has between two of them
	 */
	static String text(Object array, char delimiter) {
		StringBuilder text = new StringBuilder().append('{');
		int length = java.lang.reflect.Array.getLength(array);
		for (int i = 0; i < length; i++) {
			Object element = java.lang.reflect.Array.get(array, i);
			if (i > 0) {
				text.append(delimiter);
			}
			if (element == null) {
				text.append("NULL");
			}
			else if (isArray(element)) {
				text.append(text(element, delimiter));
			}
			else {
				text.append('"').append(Values.text(element).replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
			}
		}
		return text.append('}').toString();
	}

	/**
	 * The type an array of the program's is sent as, by the class of its elements: the
	 * array of what one of them is sent as. An empty array of another class is left to
	 * the server.
	 * @return -1 for elements of a class the driver does not send
	 */
	static int type(Object array) {
		int length = java.lang.reflect.Array.getLength(array);
		if (array instanceof Object[] items && length > 0 && items[0] != null && isArray(items[0])) {
			return type(items[0]);
		}
		int element;
		if (array instanceof Integer[] || array instanceof int[]) {
			element = TypeId.INT4;
		}
		else if (array instanceof Long[] || array instanceof long[]) {
			element = TypeId.INT8;
		}
		else if (array instanceof String[] || array instanceof Character[] || array instanceof char[]) {
			element = TypeId.VARCHAR;
		}
		else if (array instanceof Short[] || array instanceof short[] || array instanceof Byte[]) {
			element = TypeId.INT2;
		}
		else if (array instanceof Boolean[] || array instanceof boolean[]) {
			element = TypeId.BOOL;
		}
		else if (array instanceof Double[] || array instanceof double[]) {
			element = TypeId.FLOAT8;
		}
		else if (array instanceof Float[] || array instanceof float[]) {
			element = TypeId.FLOAT4;
		}
		else if (array instanceof BigDecimal[] || array instanceof BigInteger[]) {
			element = TypeId.NUMERIC;
		}
		else if (array instanceof UUID[]) {
			element = TypeId.UUID;
		}
		else if (array instanceof byte[][]) {
			element = TypeId.BYTEA;
		}
		else if (array instanceof Date[] || array instanceof LocalDate[]) {
			element = TypeId.DATE;
		}
		else if (array instanceof Time[] || array instanceof LocalTime[]) {
			element = TypeId.TIME;
		}
		else if (array instanceof OffsetTime[]) {
			element = TypeId.TIMETZ;
		}
		else if (array instanceof LocalDateTime[]) {
			element = TypeId.TIMESTAMP;
		}
		else if (array instanceof OffsetDateTime[] || array instanceof ZonedDateTime[] || array instanceof Instant[]) {
			element = TypeId.TIMESTAMPTZ;
		}
		else {
			return length == 0 || array instanceof java.util.Date[] ? TypeId.UNSPECIFIED : -1;
		}
		return TypeId.array(element);
	}

	/** Whether a value is an array, which octets are not. */
	static boolean isArray(Object value) {
		return value.getClass().isArray() && !(value instanceof byte[]);
	}

	// Reading.

	/**
	 * What is between the outermost braces of an array's text: each element's text, null
	 * for NULL, or each inner array's with its braces.
	 */
	private List<@Nullable String> items(String text) throws SQLException {
		char delimiter = this.connection.delimiter(this.type);
		List<@Nullable String> items = new ArrayList<>();
		// The bounds of the dimensions, where one does not start at 1, are before the
		// first brace.
		int at = text.indexOf('{') + 1;
		int end = text.length() - 1;
		while (at < end) {
			StringBuilder item = new StringBuilder();
			boolean quotes = false;
			boolean quoted = false;
			int depth = 0;
			for (; at < end; at++) {
				char c = text.charAt(at);
				if (c == delimiter && !quoted && depth == 0) {
					break;
				}
				if (c == '"') {
					quotes = true;
					quoted = !quoted;
				}
				else if (!quoted && c == '{') {
					depth++;
				}
				else if (!quoted && c == '}') {
					depth--;
				}
				// An inner array keeps its quotes and its backslashes.
				if (depth > 0 || c != '"' && c != '\\') {
					item.append(c);
				}
				if (c == '\\') {
					item.append(text.charAt(++at));
				}
			}
			at++;
			items.add(quotes || !item.toString().equals("NULL") ? item.toString() : null);
		}
		return items;
	}

	// The type of its elements. What the program alone called an array, by the class it
	// asked for, is found to be one here.
	private int element() throws SQLException {
		int element = this.connection.element(this.type);
		if (element == 0) {
			throw Failures.data("The value is no array: " + text());
		}
		return element;
	}

	// Whether an array's elements are arrays: an element's own brace is in quotes.
	private static boolean isNested(String text) {
		return text.startsWith("{{", text.indexOf('{'));
	}

	// The elements of an array's text, of the class each is read as: count of them at
	// most, from the one at an index counted from 1.
	private Object[] read(String text, long index, int count) throws SQLException {
		int element = element();
		Class<?> read = element == TypeId.BYTEA ? byte[].class
				: element == TypeId.INT2 ? Short.class : Values.natural(element);
		List<@Nullable String> items = items(text);
		int from = from(items, index, count);
		int length = Math.min(count, items.size() - from);
		if (isNested(text)) {
			Object[] inner = read(String.valueOf(items.get(0)), 1, Integer.MAX_VALUE);
			Object[] arrays = (Object[]) java.lang.reflect.Array.newInstance(inner.getClass(), length);
			for (int i = 0; i < length; i++) {
				arrays[i] = read(String.valueOf(items.get(from + i)), 1, Integer.MAX_VALUE);
			}
			return arrays;
		}
		Object[] elements = (Object[]) java.lang.reflect.Array.newInstance(read, length);
		for (int i = 0; i < length; i++) {
			String item = items.get(from + i);
			if (item != null) {
				elements[i] = element == TypeId.BYTEA
						? Values.octets(item.getBytes(StandardCharsets.US_ASCII), 0, item.length())
						: Values.as(read, item, element);
			}
		}
		return elements;
	}

	// An index counted from 1 as one from 0.
	private static int from(List<@Nullable String> items, long index, int count) throws SQLException {
		if (index < 1 || index > items.size() + 1L || count < 0) {
			throw new SQLException(
					"The array of " + items.size() + " elements has none from " + index + " (" + count + ")", "2202E");
		}
		return (int) index - 1;
	}

	@Override
	public String getBaseTypeName() throws SQLException {
		text();
		return this.connection.typeName(element());
	}

	@Override
	public int getBaseType() throws SQLException {
		text();
		return this.connection.jdbc(element());
	}

	@Override
	public Object getArray() throws SQLException {
		return read(text(), 1, Integer.MAX_VALUE);
	}

	@Override
	public Object getArray(@Nullable Map<String, Class<?>> map) throws SQLException {
		mapped(map);
		return getArray();
	}

	/**
	 * The elements from the one at {@code index}, counted from 1 whatever the bounds of
	 * the server's array, at most {@code count}.
	 */
	@Override
	public Object getArray(long index, int count) throws SQLException {
		return read(text(), index, count);
	}

	@Override
	public Object getArray(long index, int count, @Nullable Map<String, Class<?>> map) throws SQLException {
		mapped(map);
		return getArray(index, count);
	}

	/**
	 * A row an element: its index, counted from 1, then its value, an array where there
	 * are more dimensions.
	 */
	@Override
	public ResultSet getResultSet() throws SQLException {
		return getResultSet(1, Integer.MAX_VALUE);
	}

	@Override
	public ResultSet getResultSet(@Nullable Map<String, Class<?>> map) throws SQLException {
		mapped(map);
		return getResultSet();
	}

	@Override
	public ResultSet getResultSet(long index, int count) throws SQLException {
		String text = text();
		List<@Nullable String> items = items(text);
		int from = from(items, index, count);
		Rows rows = new Rows(new String[] { "INDEX", "VALUE" },
				new int[] { TypeId.INT4, isNested(text) ? this.type : element() });
		for (int i = from; i < items.size() && i - from < count; i++) {
			rows.add(i + 1, items.get(i));
		}
		return new PostgresResultSet(null, this.connection, rows.result(), ResultSet.TYPE_SCROLL_INSENSITIVE);
	}

	@Override
	public ResultSet getResultSet(long index, int count, @Nullable Map<String, Class<?>> map) throws SQLException {
		mapped(map);
		return getResultSet(index, count);
	}

	private static void mapped(@Nullable Map<String, Class<?>> map) throws SQLException {
		if (map != null && !map.isEmpty()) {
			throw Failures.unsupported("An array read through a type map");
		}
	}

	@Override
	public void free() {
		this.text = null;
	}

	/** The server's text of the array. */
	@Override
	public String toString() {
		return String.valueOf(this.text);
	}

}
