package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

import static am.ik.rontolisp.java.JavaForms.NIL;
import static am.ik.rontolisp.java.JavaForms.cl;

/**
 * The records {@code Class.made} makes the class objects of a program making many from,
 * each where the program first asks for it ({@code JavaLowering.lazyObjects}): one text
 * of a record a place, read by the place, and the names, the tests of an instance and the
 * constants the records leave to vectors.
 */
final class JavaClassRecords {

	/**
	 * What the objects are made of: the records' text, the names by places from 1, the
	 * tests of an instance by slices of {@code slice} places from place 0 (whose element
	 * is none), none of the tests where no object has one, and the constants of each enum
	 * that has them in the order of the places.
	 */
	record Made(String text, List<String> names, List<List<LispVal>> tests, List<LispVal> constants) {
	}

	private JavaClassRecords() {
	}

	/**
	 * The records of the class objects made by the forms given, by their places from 1:
	 * each
	 * {@code (creator name simple canonical kind superclass interfaces component test
	 * constants)}, its kind holding its place above the eight bits, the objects it names
	 * (variables by {@code places}) among them. Each lists its interfaces, or none does;
	 * an array has a component, and nothing else does.
	 * <p>
	 * The text begins with the count of digits a place is written with and the count an
	 * offset is, each from {@code 0}, whether each object lists its interfaces
	 * ({@code 1}) or none does ({@code 0}) and the place of the class most of them are
	 * under; then, for each place, where its record ends among the records, then the
	 * records, every number in digits of a base of 64 from {@code 0}. A record is a head
	 * of three digits -- the kind's eight bits; the class above (bits 8 and 9: none, a
	 * place written after the head, the most common); the constants (bit 10: their index
	 * written after the simple name's length); the simple name (bits 11 and 12: the
	 * name's last characters, as many as a digit says, the component's and "[]",
	 * written); the canonical name (bits 13 and 14: none, "", the name before the simple
	 * name and its '$' with a '.' and the simple name, written) --, then that place, the
	 * count of the interfaces (a digit) and their places, an array's component's place,
	 * the digit, the index, and what is written of the names: the simple name, a space,
	 * the canonical name.
	 */
	static Made made(List<List<LispVal>> creations, Map<String, Long> places, int slice) {
		int count = creations.size();
		int width = width(count);
		Map<Long, Integer> aboveCounts = new HashMap<>();
		for (List<LispVal> creation : creations) {
			if (creation.get(5) instanceof LispSymbol above) {
				aboveCounts.merge(place(above, places), 1, Integer::sum);
			}
		}
		long common = 0;
		for (Map.Entry<Long, Integer> each : aboveCounts.entrySet()) {
			int most = aboveCounts.getOrDefault(common, 0);
			if (each.getValue() > most || each.getValue() == most && each.getKey() < common) {
				common = each.getKey();
			}
		}
		boolean listed = count > 0 && !creations.get(0).get(6).equals(NIL);
		boolean tested = false;
		for (List<LispVal> creation : creations) {
			tested |= !creation.get(8).equals(NIL);
		}
		List<String> records = new ArrayList<>();
		List<String> names = new ArrayList<>();
		List<List<LispVal>> tests = new ArrayList<>();
		List<LispVal> constants = new ArrayList<>();
		// an array's simple name is its component's and "[]", which may come after it
		String[] simples = new String[count + 1];
		for (int place = 1; place <= count; place++) {
			simples[place] = ((LispString) creations.get(place - 1).get(2)).value();
		}
		for (int place = 0; place <= count; place++) {
			if (place % slice == 0) {
				tests.add(new ArrayList<>());
			}
			if (place == 0) {
				tests.get(0).add(NIL);
				continue;
			}
			List<LispVal> creation = creations.get(place - 1);
			String name = ((LispString) creation.get(1)).value();
			String simple = ((LispString) creation.get(2)).value();
			long kind = ((LispInteger) creation.get(4)).value();
			if (kind >> 8 != place) {
				throw new IllegalStateException(
						"the class object " + name + " of the kind " + kind + " is not at " + place);
			}
			long head = kind & 255;
			StringBuilder record = new StringBuilder();
			if (creation.get(5) instanceof LispSymbol above) {
				long at = place(above, places);
				head |= (at == common ? 2L : 1L) << 8;
				if (at != common) {
					digits(record, at, width);
				}
			}
			if (creation.get(6) instanceof LispCons vector) {
				List<LispVal> implemented = vector.toList().subList(1, vector.toList().size());
				if (!listed || !vector.car().equals(cl("vector")) || implemented.size() >= 64) {
					throw new IllegalStateException("the interfaces of " + name + " are " + vector.print());
				}
				record.append((char) ('0' + implemented.size()));
				for (LispVal each : implemented) {
					digits(record, place((LispSymbol) each, places), width);
				}
			}
			else if (listed) {
				throw new IllegalStateException("the class object " + name + " lists no interfaces");
			}
			String componentSimple = null;
			if (creation.get(7) instanceof LispSymbol component) {
				long at = place(component, places);
				digits(record, at, width);
				componentSimple = simples[(int) at];
			}
			if ((componentSimple != null) != ((kind & 2) != 0)) {
				throw new IllegalStateException("the class object " + name + " of the kind " + kind + " has "
						+ (componentSimple == null ? "no component" : "a component"));
			}
			int simpleRule = simpleRule(name, simple, componentSimple);
			if (simpleRule == 0) {
				record.append((char) ('0' + simple.codePointCount(0, simple.length())));
			}
			if (!creation.get(9).equals(NIL)) {
				head |= 1L << 10;
				digits(record, constants.size(), width);
				constants.add(creation.get(9));
			}
			int canonicalRule = canonicalRule(name, simple, creation.get(3));
			if (simpleRule == 2) {
				record.append(simple);
			}
			if (canonicalRule == 3) {
				record.append(simpleRule == 2 ? " " : "").append(((LispString) creation.get(3)).value());
			}
			head |= (long) simpleRule << 11 | (long) canonicalRule << 13;
			StringBuilder headed = new StringBuilder();
			digits(headed, head, 3);
			records.add(headed.append(record).toString());
			names.add(name);
			tests.get(tests.size() - 1).add(creation.get(8));
		}
		List<Integer> ends = new ArrayList<>();
		int end = 0;
		StringBuilder joined = new StringBuilder();
		for (String record : records) {
			joined.append(record);
			end += record.codePointCount(0, record.length());
			ends.add(end);
		}
		int offsets = width(end);
		StringBuilder text = new StringBuilder().append((char) ('0' + width))
			.append((char) ('0' + offsets))
			.append(listed ? '1' : '0');
		digits(text, common, width);
		for (int each : ends) {
			digits(text, each, offsets);
		}
		return new Made(text.append(joined).toString(), names, tested ? tests : List.of(), constants);
	}

	/**
	 * The binary names of the objects by their places from 1, as one text
	 * ({@code %java-class-names} makes the vector of them where the program starts): the
	 * count of digits a package's number is written with, from {@code 0}, and the count
	 * of the packages; the packages, each with its dot; the number of each name's package
	 * from 1 (0 for none: an array's, a primitive type's); then each name's rest after
	 * its package. A space before each package, the numbers and each rest; every number
	 * in digits of a base of 64 from {@code 0}. A literal a name was some 10 B of wasm
	 * besides its text, and the names of a package repeat it; the pieces between the
	 * spaces are one split of the text.
	 */
	static String namesText(List<String> names) {
		Map<String, Integer> packages = new java.util.LinkedHashMap<>();
		for (String name : names) {
			int dot = name.lastIndexOf('.');
			if (dot > 0 && name.charAt(0) != '[') {
				packages.putIfAbsent(name.substring(0, dot + 1), packages.size() + 1);
			}
		}
		int width = width(packages.size());
		StringBuilder text = new StringBuilder().append((char) ('0' + width));
		digits(text, packages.size(), width);
		for (String each : packages.keySet()) {
			text.append(' ').append(each);
		}
		text.append(' ');
		StringBuilder rests = new StringBuilder();
		for (String name : names) {
			int dot = name.lastIndexOf('.');
			Integer number = dot > 0 && name.charAt(0) != '[' ? packages.get(name.substring(0, dot + 1)) : null;
			digits(text, number == null ? 0 : number, width);
			rests.append(' ').append(number == null ? name : name.substring(dot + 1));
		}
		return text.append(rests).toString();
	}

	/**
	 * The count of digits of a base of 64 a number up to {@code largest} is written with.
	 */
	private static int width(int largest) {
		int width = 1;
		while (largest >= 1 << (6 * width)) {
			width++;
		}
		return width;
	}

	/**
	 * How a simple name is made: the name's last characters, fewer than 64 (0: a class's,
	 * of any kind), the component's and "[]" (1: an array type's), or written (2).
	 */
	private static int simpleRule(String name, String simple, @Nullable String component) {
		if (component != null) {
			return simple.equals(component + "[]") ? 1 : 2;
		}
		return name.endsWith(simple) && simple.codePointCount(0, simple.length()) < 64 ? 0 : 2;
	}

	/**
	 * How a canonical name is made of the name and the simple name: none (0), "" (1: a
	 * local or an anonymous class), the name before the simple name and its '$' with a
	 * '.' and the simple name (2: a member class), or written (3).
	 */
	private static int canonicalRule(String name, String simple, LispVal canonical) {
		if (canonical.equals(NIL)) {
			return 0;
		}
		String value = ((LispString) canonical).value();
		if (value.isEmpty()) {
			return 1;
		}
		int boundary = name.length() - simple.length() - 1;
		return boundary > 0 && name.charAt(boundary) == '$' && value.equals(name.substring(0, boundary) + "." + simple)
				? 2 : 3;
	}

	/** The place of a class object an object names. */
	private static long place(LispSymbol object, Map<String, Long> places) {
		Long place = places.get(object.name());
		if (place == null) {
			throw new IllegalStateException("the class object " + object.name() + " has no place");
		}
		return place;
	}

	private static void digits(StringBuilder text, long number, int width) {
		for (int digit = width - 1; digit >= 0; digit--) {
			text.append((char) ('0' + ((number >> (6 * digit)) & 63)));
		}
	}

}
