package am.ik.jdbc.postgresql;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.jspecify.annotations.Nullable;

/**
 * Reads the escapes of JDBC in a statement's text into the server's SQL: a date, a time,
 * a timestamp, an outer join, the escape character of a LIKE, a limit and the scalar
 * functions. Made by {@code setEscapeProcessing} and {@code nativeSQL} alone, so a
 * program that calls neither holds nothing of it.
 */
final class Escapes {

	static final String NUMERIC = "abs,acos,asin,atan,atan2,ceiling,cos,cot,degrees,exp,floor,log,log10,mod,pi,power,"
			+ "radians,rand,round,sign,sin,sqrt,tan,truncate";

	static final String STRING = "ascii,char,char_length,character_length,concat,insert,lcase,left,length,locate,ltrim,"
			+ "octet_length,position,repeat,replace,right,rtrim,space,substring,ucase";

	static final String SYSTEM = "database,ifnull,user";

	static final String TIME_DATE = "curdate,current_date,current_time,current_timestamp,curtime,dayname,dayofmonth,"
			+ "dayofweek,dayofyear,extract,hour,minute,month,monthname,now,quarter,second,timestampadd,timestampdiff,"
			+ "week,year";

	private String sql = "";

	private int at;

	/**
	 * The text with each escape as the server's SQL. What is none goes as it is, for the
	 * server to refuse: it knows no brace outside a string.
	 */
	String read(String text) throws SQLException {
		this.sql = text;
		this.at = 0;
		StringBuilder read = new StringBuilder(text.length());
		while (this.at < text.length()) {
			part(read);
		}
		return read.toString();
	}

	// A token of the text, or an escape.
	private void part(StringBuilder read) throws SQLException {
		if (next() != '{') {
			read.append(token());
			return;
		}
		this.at++;
		space();
		String word = token();
		switch (word.toLowerCase(Locale.ROOT)) {
			case "d" -> read.append("DATE");
			case "t" -> read.append("TIME");
			case "ts" -> read.append("TIMESTAMP");
			case "escape" -> read.append("ESCAPE");
			case "limit" -> read.append("LIMIT");
			case "fn" -> function(read);
			case "oj" -> {
			}
			default -> {
				read.append('{').append(word);
				return;
			}
		}
		while (next() != '}') {
			part(read);
		}
		this.at++;
	}

	// A function, with the arguments in parentheses it may have.
	private void function(StringBuilder read) throws SQLException {
		space();
		String name = token();
		List<String> arguments = new ArrayList<>();
		space();
		if (next() == '(') {
			do {
				this.at++;
				StringBuilder argument = new StringBuilder();
				int depth = 0;
				for (char c = next(); depth > 0 || c != ',' && c != ')'; c = next()) {
					depth += c == '(' || c == '[' ? 1 : c == ')' || c == ']' ? -1 : 0;
					part(argument);
				}
				arguments.add(argument.toString());
			}
			while (next() == ',');
			this.at++;
		}
		String form = form(name.toLowerCase(Locale.ROOT), arguments);
		if (form == null) {
			read.append(name).append(arguments.isEmpty() ? "" : "(" + String.join(",", arguments) + ")");
			return;
		}
		for (int i = 0; i < form.length(); i++) {
			char c = form.charAt(i);
			if (c == '#') {
				read.append(argument(arguments, form.charAt(++i) - '1'));
			}
			else {
				read.append(c);
			}
		}
	}

	// A function as the server's SQL, #1 its first argument; null for one that is the
	// server's by the same name.
	private static @Nullable String form(String name, List<String> arguments) {
		return switch (name) {
			case "log" -> "ln(#1)";
			case "rand" -> "random(#1)";
			case "round" -> "round((#1)::numeric, #2)";
			case "truncate" -> "trunc((#1)::numeric, #2)";
			case "char" -> "chr(#1)";
			case "concat" -> "((#1) || (#2))";
			case "insert" -> "overlay(#1 placing #4 from #2 for #3)";
			case "lcase" -> "lower(#1)";
			case "length" -> "char_length(rtrim(#1))";
			case "locate" -> arguments.size() < 3 ? "position((#1) in (#2))"
					: "(select coalesce(nullif(position(a in substr(b, n)), 0) + n - 1, 0) from (select #1, #2, #3) t(a, b, n))";
			case "space" -> "repeat(' ', #1)";
			case "ucase" -> "upper(#1)";
			case "database" -> "current_database()";
			case "ifnull" -> "coalesce(#1, #2)";
			case "user", "current_date", "current_time", "current_timestamp" -> name;
			case "curdate" -> "current_date";
			case "curtime" -> "current_time";
			case "dayname" -> "to_char(#1, 'FMDay')";
			case "monthname" -> "to_char(#1, 'FMMonth')";
			case "dayofmonth" -> field("day");
			case "dayofweek" -> "(" + field("dow") + " + 1)";
			case "dayofyear" -> field("doy");
			case "hour", "minute", "month", "quarter", "second", "week", "year" -> field(name);
			case "timestampadd" -> "((#2) * interval '" + interval(unit(arguments)) + "' + (#3))";
			case "timestampdiff" -> difference(unit(arguments));
			default -> null;
		};
	}

	// A field of a date or a time, a whole number.
	private static String field(String field) {
		return "trunc(extract(" + field + " from #1))::int";
	}

	// The unit of an interval: SQL_TSI_DAY is a day.
	private static String unit(List<String> arguments) {
		String name = argument(arguments, 0).trim().toLowerCase(Locale.ROOT);
		return name.startsWith("sql_tsi_") ? name.substring(8) : name;
	}

	private static String interval(String unit) {
		return unit.equals("quarter") ? "3 month" : "1 " + unit;
	}

	// How many whole intervals the third argument is behind the second, on the wall.
	private static String difference(String unit) {
		int months = switch (unit) {
			case "month" -> 1;
			case "quarter" -> 3;
			case "year" -> 12;
			default -> 0;
		};
		return months > 0
				? "(select trunc((extract(year from i) * 12 + extract(month from i)) / " + months
						+ ")::bigint from (select age((#3)::timestamp, (#2)::timestamp)) t(i))"
				: "trunc(extract(epoch from (#3)::timestamp - (#2)::timestamp) / extract(epoch from interval '"
						+ interval(unit) + "'))::bigint";
	}

	private static String argument(List<String> arguments, int i) {
		return i < arguments.size() ? arguments.get(i) : "";
	}

	private String token() {
		int start = this.at;
		this.at = start < this.sql.length() ? Sql.end(this.sql, start) : start;
		return this.sql.substring(start, this.at);
	}

	private void space() {
		while (this.at < this.sql.length() && Character.isWhitespace(this.sql.charAt(this.at))) {
			this.at++;
		}
	}

	// The next character, which an escape has until its end.
	private char next() throws SQLException {
		if (this.at >= this.sql.length()) {
			throw new SQLException("An escape in braces has no end: " + this.sql, "42601");
		}
		return this.sql.charAt(this.at);
	}

}
