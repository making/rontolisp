package am.ik.rontolisp.macro;

import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import org.jspecify.annotations.Nullable;

/**
 * What a failed {@code check-type} calls its place and a failed {@code assert} its test:
 * the form the program wrote, whatever was made of it since.
 *
 * <p>
 * Both are expanded behind the walks that rewrite what they hold. By then a macro call is
 * its expansion, a symbol macro its place, a call of a local function a {@code funcall}
 * of a variable, and an operand stands inside its type check. So a walk that changes how
 * the place or the test prints leaves the text of the one it met in the form
 * ({@link #keeping}), and the expansion reads it there: the message of an {@code assert}
 * without a datum is its datum, and {@code (%report-subject "The value of place"
 * [string])} the string operand of a {@code check-type}. The first text stays, and a form
 * that prints as it was written has none.
 */
public final class WrittenReports {

	private WrittenReports() {
	}

	/**
	 * A form a walk rewrote, reporting what the one it met reports.
	 * @param written the form the walk met
	 * @param walked what the walk made of it
	 * @return {@code walked}, with the text in it where it is a {@code check-type} or an
	 * {@code assert} that would report another
	 */
	public static LispVal keeping(LispCons written, LispVal walked) {
		if (walked == written || !(walked instanceof LispCons form)) {
			return walked;
		}
		String text = text(written);
		return text == null || text.equals(text(form)) ? walked : carrying(form, text);
	}

	/**
	 * A form with the text of its report in it, for what rewrites it from here on.
	 * @param form a form of a program
	 * @return the form, itself where it is neither a {@code check-type} nor an
	 * {@code assert} without a datum or holds the text already
	 */
	public static LispVal recording(LispCons form) {
		String text = text(form);
		return text == null || kept(form.toList()) != null ? form : carrying(form, text);
	}

	/**
	 * A form that reports a text.
	 * @param form a {@code check-type}, or an {@code assert} without a datum
	 * @param text the text
	 * @return the form, itself where it reports the text already
	 */
	static LispVal reporting(LispCons form, String text) {
		return text.equals(text(form)) ? form : carrying(form, text);
	}

	/**
	 * The message of an {@code assert} without a datum. It is the error's format control,
	 * so a tilde the printed test holds (a string literal, a macro expansion's own format
	 * string) is doubled: it reads back as itself, not as a directive with no argument.
	 * @param test the test
	 * @return the format control
	 */
	static String message(LispVal test) {
		return "The assertion " + test.print().replace("~", "~~") + " failed.";
	}

	/**
	 * What the report of a {@code check-type} is about.
	 * @param checkType the form's elements
	 * @return the text in front of the value
	 */
	static String subject(List<LispVal> checkType) {
		List<LispVal> kept = kept(checkType);
		return kept != null && kept.get(1) instanceof LispString text ? text.value()
				: "The value of " + StoredPlaces.place(checkType.get(1)).print();
	}

	/**
	 * The string operand a {@code check-type} was written with.
	 * @param checkType the form's elements
	 * @return the operand, or null when it has none; {@code nil} is none
	 */
	static @Nullable LispVal string(List<LispVal> checkType) {
		List<LispVal> kept = kept(checkType);
		List<LispVal> operands = kept != null ? kept.subList(2, kept.size()) : checkType.subList(3, checkType.size());
		return operands.isEmpty() || operands.get(0) instanceof LispNil ? null : operands.get(0);
	}

	/** The elements of the operand that holds a kept subject, or null. */
	private static @Nullable List<LispVal> kept(List<LispVal> checkType) {
		return checkType.size() > 3 && checkType.get(3) instanceof LispCons operand && operand.isProperList()
				&& operand.car() instanceof LispSymbol head && LispNames.REPORT_SUBJECT_INTERNAL.equals(head.name())
						? operand.toList() : null;
	}

	/**
	 * The text a form reports, or null for one that names neither a place nor a test: an
	 * {@code assert} with a datum too.
	 */
	private static @Nullable String text(LispCons form) {
		if (!(form.car() instanceof LispSymbol head) || !form.isProperList()) {
			return null;
		}
		List<LispVal> parts = form.toList();
		return switch (head.standardTypeName()) {
			case LispNames.CHECK_TYPE -> parts.size() < 3 ? null : subject(parts);
			case LispNames.ASSERT -> parts.size() < 2 || parts.size() > 3 ? null : message(parts.get(1));
			default -> null;
		};
	}

	/** The form with the text it reports in it. */
	private static LispVal carrying(LispCons form, String text) {
		List<LispVal> parts = form.toList();
		if (form.car() instanceof LispSymbol head && LispNames.ASSERT.equals(head.standardTypeName())) {
			if (parts.size() == 2) {
				parts.add(LispNil.INSTANCE);
			}
			parts.add(new LispString(text));
		}
		else {
			LispVal string = string(parts);
			LispVal subject = new LispCons(new LispSymbol(LispNames.REPORT_SUBJECT_INTERNAL), new LispCons(
					new LispString(text), string == null ? LispNil.INSTANCE : new LispCons(string, LispNil.INSTANCE)));
			if (parts.size() == 3) {
				parts.add(subject);
			}
			else {
				parts.set(3, subject);
			}
		}
		return SourceProvenance.inherit(form, LispCons.rebuiltList(form, parts));
	}

}
