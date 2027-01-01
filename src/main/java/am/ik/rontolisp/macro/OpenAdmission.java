package am.ik.rontolisp.macro;

import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;

/**
 * Which {@code open} option values a COMPUTED option admits beyond the six-leaf dispatch
 * every program gets ({@code LispMacroExpander.lowerRuntimeOpenOptions}): a computed
 * {@code :direction :io} / {@code :if-exists :overwrite} ({@link #bidirectional}), a
 * computed {@code :direction :probe} ({@link #probe}) and a computed integer
 * {@code :element-type} wider or narrower than the octet ({@link #wide}).
 *
 * <p>
 * A computed keyword is one the program spells -- in code or in data, a quoted form
 * handed to {@code eval} included -- unless it is made at run time ({@code read},
 * {@code intern}), so a compile path admits it where the program spells it anywhere
 * ({@link #of}). A wide element type spells no width when it is built at run time
 * ({@code `(unsigned-byte ,i)}), so its gate is the prelude's selection of the run-time
 * classifier ({@code LispMacroExpander.opensComputedWideElementStream}), which
 * {@link #of} reads off the spliced defun, as it does the merge of a path
 * ({@link #mergesPath}). A program admitting nothing keeps the six-leaf dispatch and its
 * bytes. The interpreter opens through its own {@code open}, which takes every value and
 * merges the path ({@link #NATIVE}).
 *
 * @param bidirectional whether {@code :io} and {@code :overwrite} are admitted; also the
 * gate of the backends' bidirectional stream runtime
 * @param probe whether {@code :probe} is admitted
 * @param wide whether an integer element type of any width is admitted
 * @param computedKey whether an {@code open} / {@code with-open-file} computes an option
 * KEY, which the call hands to the function {@code open}
 * @param nativeOpen whether a computed option is handed to the interpreter's {@code open}
 * as written instead of dispatched
 * @param mergesPath whether the program defines {@link LispNames#DEFAULTED_PATH_INTERNAL}
 * and a backend hands it the path of every {@code open}
 */
public record OpenAdmission(boolean bidirectional, boolean probe, boolean wide, boolean computedKey, boolean nativeOpen,
		boolean mergesPath) {

	/** The six-leaf dispatch: no value beyond {@code :input} / {@code :output}. */
	public static final OpenAdmission LITERAL_ONLY = new OpenAdmission(false, false, false, false, false, false);

	/** The interpreter's reading: every value, through its own {@code open}. */
	public static final OpenAdmission NATIVE = new OpenAdmission(true, true, true, true, true, false);

	private static final Set<String> BIDIRECTIONAL_SPELLINGS = Set.of(LispNames.IO_KEYWORD, LispNames.OVERWRITE_KEYWORD,
			LispNames.IO_APPEND_KEYWORD, LispNames.IO_OVERWRITE_KEYWORD);

	/**
	 * What a compiled program's computed options can be. A keyword is admitted where the
	 * program spells it anywhere AND opens with a computed option (an {@code open} /
	 * {@code with-open-file} whose {@code :direction} / {@code :if-exists} value or a key
	 * is computed, or {@code open} as a function designator: {@code #'open} hands its
	 * options down computed); {@code :io} / {@code :overwrite} also where a literal open
	 * asks for one, which is what the backends' bidirectional runtime keys on. A wide
	 * element type is admitted where the run-time classifier was spliced. A dispatch an
	 * earlier pass expanded spells its own leaves ({@code (open p :io)}), so the gate
	 * read after it still holds the runtime those leaves need.
	 * @param program the top-level forms, BEFORE expansion
	 * @return the admission
	 */
	public static OpenAdmission of(List<LispVal> program) {
		Scan scan = new Scan();
		boolean wide = false;
		boolean mergesPath = false;
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.DEFUN.equals(head.name()) && cons.cdr() instanceof LispCons named
					&& named.car() instanceof LispSymbol name) {
				wide |= LispNames.OPEN_ELEMENT_ENTRY_INTERNAL.equals(name.name());
				mergesPath |= LispNames.DEFAULTED_PATH_INTERNAL.equals(name.name());
			}
			scan.walk(form, false);
		}
		boolean bidirectional = scan.literalBidirectional || (scan.spellsBidirectional && scan.computedSite);
		boolean probe = scan.spellsProbe && scan.computedSite;
		return (bidirectional || probe || wide || scan.computedKey || mergesPath)
				? new OpenAdmission(bidirectional, probe, wide, scan.computedKey, false, mergesPath) : LITERAL_ONLY;
	}

	private static final class Scan {

		boolean spellsBidirectional;

		boolean spellsProbe;

		boolean computedSite;

		boolean computedKey;

		boolean literalBidirectional;

		void walk(LispVal val, boolean quoted) {
			if (val instanceof LispSymbol sym) {
				if (BIDIRECTIONAL_SPELLINGS.contains(sym.name())) {
					this.spellsBidirectional = true;
				}
				else if (LispNames.PROBE_KEYWORD.equals(sym.name())) {
					this.spellsProbe = true;
				}
				else if (quoted && isOperator(sym, LispNames.OPEN)) {
					// 'open / #'open: a designator whose caller passes the options down.
					this.computedSite = true;
				}
				return;
			}
			if (!(val instanceof LispCons cons)) {
				return;
			}
			if (cons.car() instanceof LispSymbol head && cons.isProperList()) {
				List<LispVal> parts = cons.toList();
				if (!quoted && (LispNames.isQuote(head.name()) || LispNames.FUNCTION.equals(head.name()))) {
					for (LispVal part : parts.subList(1, parts.size())) {
						walk(part, true);
					}
					return;
				}
				// An open form in data counts too: eval hands it to #'open.
				if (isOperator(head, LispNames.OPEN) && parts.size() > 2) {
					if (parts.get(2) instanceof LispSymbol first && BIDIRECTIONAL_SPELLINGS.contains(first.name())
							&& parts.size() <= 4) {
						// The positional leaf a dispatch expands to.
						this.literalBidirectional = true;
					}
					else {
						options(parts.subList(2, parts.size()), quoted);
					}
				}
				else if (isOperator(head, LispNames.WITH_OPEN_FILE) && parts.size() > 1
						&& parts.get(1) instanceof LispCons spec && spec.isProperList()) {
					List<LispVal> specParts = spec.toList();
					if (specParts.size() > 2) {
						options(specParts.subList(2, specParts.size()), quoted);
					}
				}
			}
			LispVal cur = cons;
			while (cur instanceof LispCons cell) {
				walk(cell.car(), quoted);
				cur = cell.cdr();
			}
			walk(cur, quoted);
		}

		private void options(List<LispVal> options, boolean quoted) {
			for (int i = 0; i < options.size(); i += 2) {
				if (!(options.get(i) instanceof LispSymbol key) || !key.name().startsWith(":")) {
					this.computedSite = true;
					this.computedKey |= !quoted;
					continue;
				}
				if (i + 1 >= options.size()
						|| !(LispNames.DIRECTION_KEYWORD.equals(key.name()) || IF_EXISTS_KEYWORD.equals(key.name()))) {
					continue;
				}
				LispVal value = options.get(i + 1);
				if (!isLiteralOpenOptionValue(key.name(), value)) {
					this.computedSite = true;
				}
				else if (value instanceof LispSymbol sym && BIDIRECTIONAL_SPELLINGS.contains(sym.name())) {
					this.literalBidirectional = true;
				}
			}
		}

	}

	/**
	 * Whether an {@code open} / {@code with-open-file} option value is a LITERAL the
	 * expansion folds, rather than an expression only the run time can answer. An
	 * {@code :element-type} is literal when it is a {@code (quote ...)} form, every other
	 * option when it is a keyword; a variable, a call and an unquoted list
	 * ({@code (list 'unsigned-byte 8)}) are computed.
	 * @param option the option keyword name
	 * @param value the option value form as written
	 * @return true when the value is known at expansion time
	 */
	public static boolean isLiteralOpenOptionValue(String option, LispVal value) {
		if (LispNames.ELEMENT_TYPE_KEYWORD.equals(option)) {
			return (value instanceof LispCons cons && cons.car() instanceof LispSymbol quote
					&& LispNames.QUOTE.equals(quote.name())) || (value instanceof LispSymbol sym && sym.isKeyword());
		}
		// A literal nil is a real :if-exists / :if-does-not-exist value ("answer nil
		// instead of opening"), so it folds like a keyword rather than counting as a
		// computed expression.
		return value instanceof LispNil || (value instanceof LispSymbol sym && sym.name().startsWith(":"));
	}

	private static final String IF_EXISTS_KEYWORD = ":IF-EXISTS";

	private static boolean isOperator(LispSymbol sym, String name) {
		String spelled = sym.name();
		return spelled.equals(name) || spelled.equals("CL:" + name) || spelled.equals("COMMON-LISP:" + name);
	}

}
