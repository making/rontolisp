package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * Keeps the docstrings of a program's definitions when the program reads
 * {@code documentation}: the forms {@code (defun ... "doc" ...)}, {@code defmacro},
 * {@code defgeneric}, {@code defvar}/{@code defparameter}/{@code defconstant},
 * {@code defclass}, {@code defstruct}, {@code define-condition} and {@code deftype} are
 * collected before macro expansion drops them into one runtime table installed by
 * {@code (%documentation-init '(...))}. A program that does not read documentation keeps
 * its bytes: the pass does nothing, and the prelude entries are selected only when the
 * program names documentation (or can build that name at run time).
 */
public final class DocumentationPass {

	private DocumentationPass() {
	}

	/** One collected docstring: the defined name, the doc-type symbol, the text. */
	public record Entry(LispVal name, String type, String documentation) {
	}

	/**
	 * The docstrings of the definitions in {@code form} (a top-level form or one inside a
	 * top-level {@code progn}).
	 * @param form a top-level form
	 * @return its entries, in order
	 */
	public static List<Entry> entriesOf(LispVal form) {
		List<Entry> out = new ArrayList<>();
		collect(form, out);
		return out;
	}

	/**
	 * Prepends the documentation-table initializer to a program that reads documentation
	 * and defines something with a docstring.
	 * @param loaded the top-level forms
	 * @param programHead the program's own first form, or null
	 * @return the program, or the same list when nothing changes
	 */
	public static List<LispVal> expand(List<LispVal> loaded, @Nullable LispVal programHead) {
		int start = indexOfIdentity(loaded, programHead);
		if (start < 0) {
			start = 0;
		}
		List<LispVal> user = loaded.subList(start, loaded.size());
		if (!usesDocumentation(user)) {
			return loaded;
		}
		List<LispVal> entries = new ArrayList<>();
		for (LispVal form : user) {
			for (Entry entry : entriesOf(form)) {
				entries.add(list(entry.name(), new LispSymbol(entry.type()), new LispString(entry.documentation())));
			}
		}
		if (entries.isEmpty()) {
			return loaded;
		}
		List<LispVal> out = new ArrayList<>(loaded.size() + 1);
		out.addAll(loaded.subList(0, start));
		out.add(list(new LispSymbol(LispNames.DOCUMENTATION_INIT_INTERNAL), call(LispNames.QUOTE, listOf(entries))));
		out.addAll(loaded.subList(start, loaded.size()));
		return out;
	}

	/**
	 * Whether the forms name {@code documentation} or can turn a string spelling it into
	 * a name at run time.
	 * @param forms the program's forms
	 * @return true when docstrings are to be kept
	 */
	public static boolean usesDocumentation(List<LispVal> forms) {
		if (SymbolCensus.of(forms).holds(LispNames.DOCUMENTATION)) {
			return true;
		}
		return RuntimeNameProducers.anyNameResolvable(forms) && mentionsString(forms, "DOCUMENTATION");
	}

	/** Whether some string in the data equals {@code text}, ignoring case. */
	public static boolean mentionsString(List<LispVal> forms, String text) {
		for (LispVal form : forms) {
			if (mentionsString(form, text)) {
				return true;
			}
		}
		return false;
	}

	private static boolean mentionsString(LispVal node, String text) {
		while (node instanceof LispCons cons) {
			if (cons.car() instanceof LispString s && s.value().equalsIgnoreCase(text)) {
				return true;
			}
			if (mentionsString(cons.car(), text)) {
				return true;
			}
			node = cons.cdr();
		}
		return node instanceof LispString s && s.value().equalsIgnoreCase(text);
	}

	private static void collect(LispVal form, List<Entry> out) {
		if (!(form instanceof LispCons cons) || !cons.isProperList()) {
			return;
		}
		List<LispVal> parts = cons.toList();
		if (parts.isEmpty() || !(parts.get(0) instanceof LispSymbol head)) {
			return;
		}
		String op = LispSymbol.memberName(head.name());
		if (LispNames.PROGN.equals(op)) {
			for (int i = 1; i < parts.size(); i++) {
				collect(parts.get(i), out);
			}
			return;
		}
		if (LispNames.EVAL_WHEN.equals(op)) {
			for (int i = 2; i < parts.size(); i++) {
				collect(parts.get(i), out);
			}
			return;
		}
		if (parts.size() < 2) {
			return;
		}
		LispVal name = parts.get(1);
		switch (op) {
			case LispNames.DEFUN, LispNames.DEFMACRO -> addFunction(parts, 3, name, "FUNCTION", out);
			case LispNames.DEFGENERIC -> addOption(parts, 3, name, "FUNCTION", out);
			case LispNames.DEFINE_CONDITION, LispNames.DEFCLASS -> addOption(parts, 3, name, "TYPE", out);
			case LispNames.DEFVAR, LispNames.DEFPARAMETER, LispNames.DEFCONSTANT -> {
				if (parts.size() >= 4 && parts.get(parts.size() - 1) instanceof LispString doc
						&& name instanceof LispSymbol) {
					out.add(new Entry(name, "VARIABLE", doc.value()));
				}
			}
			case LispNames.DEFSTRUCT -> addStruct(parts, out);
			case LispNames.DEFTYPE -> addFunction(parts, 3, name, "TYPE", out);
			default -> {
			}
		}
	}

	// (defun name lambda-list "doc" body...) -- a docstring is one only when a form
	// follows it (CLHS 3.4.11).
	private static void addFunction(List<LispVal> parts, int bodyStart, LispVal name, String type, List<Entry> out) {
		boolean nameOk = "FUNCTION".equals(type) ? isFunctionName(name) : name instanceof LispSymbol;
		if (nameOk && parts.size() > bodyStart + 1 && parts.get(bodyStart) instanceof LispString doc) {
			out.add(new Entry(name, type, doc.value()));
		}
	}

	private static boolean isFunctionName(LispVal name) {
		return name instanceof LispSymbol || LambdaLists.setfFunctionPlaceName(name) != null;
	}

	// An option (:documentation "doc") among the trailing options, and for deftype or
	// define-condition a docstring only; defgeneric's is the option too.
	private static void addOption(List<LispVal> parts, int from, LispVal name, String type, List<Entry> out) {
		if (!(name instanceof LispSymbol)) {
			return;
		}
		for (int i = from; i < parts.size(); i++) {
			LispVal option = parts.get(i);
			if (option instanceof LispCons pair && pair.isProperList() && pair.toList().size() == 2
					&& pair.car() instanceof LispSymbol key && isDocumentationKey(key)
					&& pair.toList().get(1) instanceof LispString doc) {
				out.add(new Entry(name, type, doc.value()));
				return;
			}
		}
	}

	private static boolean isDocumentationKey(LispSymbol key) {
		String name = key.name();
		return ":DOCUMENTATION".equals(name) || "DOCUMENTATION".equals(name)
				|| ":DOCUMENTATION".equals(key.unqualifiedName());
	}

	// (defstruct name-or-list ["doc"] slot...) -- the docstring sits after the name or
	// its options list; a structure's docs answer both TYPE and STRUCTURE.
	private static void addStruct(List<LispVal> parts, List<Entry> out) {
		LispVal name = parts.get(1);
		int next = 2;
		if (name instanceof LispCons header && header.car() instanceof LispSymbol struct) {
			name = struct;
		}
		else if (name instanceof LispCons) {
			return;
		}
		LispVal docForm = next < parts.size() ? parts.get(next) : null;
		if (docForm instanceof LispCons && next + 1 < parts.size()) {
			docForm = parts.get(next + 1);
		}
		if (docForm instanceof LispString doc && name instanceof LispSymbol) {
			out.add(new Entry(name, "TYPE", doc.value()));
			out.add(new Entry(name, "STRUCTURE", doc.value()));
		}
	}

	private static int indexOfIdentity(List<LispVal> forms, @Nullable LispVal head) {
		if (head == null) {
			return -1;
		}
		for (int i = 0; i < forms.size(); i++) {
			if (forms.get(i) == head) {
				return i;
			}
		}
		return -1;
	}

	private static LispVal call(String op, LispVal arg) {
		return list(new LispSymbol(op), arg);
	}

	private static LispVal listOf(List<LispVal> elements) {
		LispVal result = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			result = new LispCons(elements.get(i), result);
		}
		return result;
	}

	private static LispVal list(LispVal... elements) {
		return listOf(List.of(elements));
	}

}
