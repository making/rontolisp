package am.ik.rontolisp;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * The {@code (declare (special ...))} declarations at the head of a body, read the way
 * CLHS 3.3.4 scopes them: a declaration naming a variable the form binds makes that
 * binding special, and every name it lists makes the references in the body special,
 * until an inner binding of the name shadows it -- an inner binding is lexical unless it
 * is declared special itself. A name proclaimed special ({@code defvar}, {@code declaim})
 * is special everywhere and needs none of this; a local declaration is how a name that is
 * not becomes special for one binding (cl-ppcre's convert phase, trivia's flags). The
 * interpreter reads the declarations of each binding form it evaluates, the compile paths
 * rename the lexical bindings of such a name apart before they compile
 * ({@code compiler.SpecialDeclarationScoping}), and the binding macros keep a special
 * declaration with the binding it names ({@link #hoisted}).
 *
 * <p>
 * The {@code declare} and {@code special} heads are matched by member name: under
 * {@code (in-package p)} the resolver spells a symbol that is not a registered {@code cl}
 * symbol {@code p::special}.
 */
public final class SpecialDeclarations {

	private static final String NOTINLINE_MARK = "notinline ";

	private SpecialDeclarations() {
	}

	/**
	 * Whether the form is a {@code (declare ...)} form.
	 * @param form the form
	 * @return whether its head is {@code declare}
	 */
	public static boolean isDeclaration(LispVal form) {
		// The suffix test first, its two ends before the rest: the interpreter asks this
		// of every let body it enters.
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)) {
			return false;
		}
		String name = head.name();
		int length = name.length();
		return length >= LispNames.DECLARE.length() && name.charAt(length - 1) == 'E'
				&& name.charAt(length - LispNames.DECLARE.length()) == 'D' && name.endsWith(LispNames.DECLARE)
				&& memberIs(name, LispNames.DECLARE);
	}

	/**
	 * The names the declarations at the head of a body declare special.
	 * @param body the body forms, a cons chain
	 * @param functionBody whether the body is a function's: a documentation string may
	 * sit among its declarations, and a body that is one {@code block} (or
	 * {@code %fn-block}) form -- what a {@code defun}, a {@code defmethod} and a local
	 * function wrap theirs in -- is read inside that form
	 * @return the names, in order; empty when there are none
	 */
	public static Set<String> leading(LispVal body, boolean functionBody) {
		return leading(body, functionBody, false);
	}

	/**
	 * What the scope the interpreter runs a body in holds of the declarations at its
	 * head: the names of {@link #leading(LispVal, boolean)} and, under its
	 * {@link #notinlineMark}, every function declared {@code notinline}.
	 * @param body the body forms, a cons chain
	 * @param functionBody whether the body is a function's
	 * @return the names, in order; empty when there are none
	 */
	public static Set<String> inScope(LispVal body, boolean functionBody) {
		return leading(body, functionBody, true);
	}

	/**
	 * The name the scope of a body holds a function declared {@code notinline} under: in
	 * lower case and with a space, which no variable a program spells is called.
	 * @param function the function's name
	 * @return the name in the scope
	 */
	public static String notinlineMark(String function) {
		return NOTINLINE_MARK + function;
	}

	private static Set<String> leading(LispVal body, boolean functionBody, boolean notinline) {
		LispVal cell = body;
		if (functionBody && cell instanceof LispCons only && only.cdr() instanceof LispNil) {
			LispVal inner = blockBody(only.car());
			if (inner != null) {
				cell = inner;
			}
		}
		@Nullable Set<String> names = null;
		while (cell instanceof LispCons c) {
			LispVal form = c.car();
			if (isDeclaration(form)) {
				names = addDeclared(form, names, notinline);
			}
			else if (!(functionBody && form instanceof LispString && c.cdr() instanceof LispCons)) {
				break;
			}
			cell = c.cdr();
		}
		return names == null ? Set.of() : names;
	}

	/**
	 * {@link #leading(LispVal, boolean)} over a body held as a list.
	 * @param body the body forms
	 * @param functionBody whether the body is a function's
	 * @return the names, in order; empty when there are none
	 */
	public static Set<String> leading(List<LispVal> body, boolean functionBody) {
		return leading(body, functionBody, false);
	}

	/**
	 * {@link #inScope(LispVal, boolean)} over a body held as a list.
	 * @param body the body forms
	 * @param functionBody whether the body is a function's
	 * @return the names, in order; empty when there are none
	 */
	public static Set<String> inScope(List<LispVal> body, boolean functionBody) {
		return leading(body, functionBody, true);
	}

	/**
	 * What the scope of a body at top level holds of the declarations at its head: the
	 * {@link #notinlineMark}s alone. A special one says nothing there, no lexical binding
	 * being around the body for it to hide.
	 * @param body the body forms
	 * @return the names, in order; empty when there are none
	 */
	public static Set<String> atTopLevel(List<LispVal> body) {
		Set<String> names = inScope(body, false);
		if (names.isEmpty()) {
			return names;
		}
		Set<String> marks = new LinkedHashSet<>(names);
		marks.removeIf(name -> !name.startsWith(NOTINLINE_MARK));
		return marks;
	}

	private static Set<String> leading(List<LispVal> body, boolean functionBody, boolean notinline) {
		if (body.isEmpty()) {
			return Set.of();
		}
		if (functionBody && body.size() == 1) {
			LispVal inner = blockBody(body.get(0));
			if (inner != null) {
				return leading(inner, true, notinline);
			}
		}
		@Nullable Set<String> names = null;
		for (int i = 0; i < body.size(); i++) {
			LispVal form = body.get(i);
			if (isDeclaration(form)) {
				names = addDeclared(form, names, notinline);
			}
			else if (!(functionBody && form instanceof LispString && i + 1 < body.size())) {
				break;
			}
		}
		return names == null ? Set.of() : names;
	}

	/**
	 * The declaration a binding macro puts at the head of the binding form it expands
	 * into, when the body it was given declares a name special or a function
	 * {@code notinline}: the expansion moves the body away from the binding (into a loop,
	 * a {@code tagbody}, a {@code block}), where the declaration would no longer be the
	 * binding's, nor in the scope the interpreter reads it from. Nothing -- so the
	 * expansion is the one it always was -- for a body that declares neither.
	 * @param body the macro's body forms
	 * @param functionBody whether the body is a function's
	 * @return {@code (declare (special ...) (notinline ...))}, without the clause there
	 * is nothing for, as a one-element list, or an empty list
	 */
	public static List<LispVal> hoisted(List<LispVal> body, boolean functionBody) {
		Set<String> names = inScope(body, functionBody);
		if (names.isEmpty()) {
			return List.of();
		}
		List<String> special = new ArrayList<>();
		List<String> notinline = new ArrayList<>();
		for (String name : names) {
			if (name.startsWith(NOTINLINE_MARK)) {
				notinline.add(name.substring(NOTINLINE_MARK.length()));
			}
			else {
				special.add(name);
			}
		}
		LispVal clauses = LispNil.INSTANCE;
		if (!notinline.isEmpty()) {
			clauses = new LispCons(clause(LispNames.NOTINLINE, notinline), clauses);
		}
		if (!special.isEmpty()) {
			clauses = new LispCons(clause(LispNames.SPECIAL, special), clauses);
		}
		return List.of(new LispCons(new LispSymbol(LispNames.DECLARE), clauses));
	}

	/**
	 * {@code (declare (special names...))}.
	 * @param names the names, in order
	 * @return the declaration form
	 */
	public static LispVal declaration(Collection<String> names) {
		return new LispCons(new LispSymbol(LispNames.DECLARE),
				new LispCons(clause(LispNames.SPECIAL, List.copyOf(names)), LispNil.INSTANCE));
	}

	private static LispVal clause(String identifier, List<String> names) {
		LispVal symbols = LispNil.INSTANCE;
		for (int i = names.size() - 1; i >= 0; i--) {
			symbols = new LispCons(new LispSymbol(names.get(i)), symbols);
		}
		return new LispCons(new LispSymbol(identifier), symbols);
	}

	/** The forms after {@code (block name} / {@code (%fn-block name}, or null. */
	private static @Nullable LispVal blockBody(LispVal form) {
		if (form instanceof LispCons block && block.car() instanceof LispSymbol head
				&& (LispNames.BLOCK.equals(head.name()) || LispNames.FN_BLOCK_INTERNAL.equals(head.name()))
				&& block.cdr() instanceof LispCons nameCell) {
			return nameCell.cdr();
		}
		return null;
	}

	private static @Nullable Set<String> addDeclared(LispVal declaration, @Nullable Set<String> names,
			boolean notinline) {
		for (LispVal spec = ((LispCons) declaration).cdr(); spec instanceof LispCons cell; spec = cell.cdr()) {
			if (!(cell.car() instanceof LispCons clause) || !(clause.car() instanceof LispSymbol op)) {
				continue;
			}
			boolean special = memberIs(op.name(), LispNames.SPECIAL);
			if (!special && !(notinline && LispNames.NOTINLINE.equals(op.name()))) {
				continue;
			}
			for (LispVal n = clause.cdr(); n instanceof LispCons nameCell; n = nameCell.cdr()) {
				if (nameCell.car() instanceof LispSymbol name && !name.isKeyword()) {
					if (names == null) {
						names = new LinkedHashSet<>();
					}
					names.add(special ? name.name() : notinlineMark(name.name()));
				}
			}
		}
		return names;
	}

	/**
	 * Whether a symbol name's member part ({@link PackageRegistry#splitQualified}) is
	 * {@code member}, without splitting it: the interpreter asks this of the declarations
	 * of every body it enters.
	 */
	private static boolean memberIs(String name, String member) {
		int colon = name.startsWith("#:") ? -1 : name.indexOf(':');
		if (colon <= 0) {
			return name.equals(member);
		}
		int start = colon + 1 < name.length() && name.charAt(colon + 1) == ':' ? colon + 2 : colon + 1;
		return name.length() - start == member.length() && name.startsWith(member, start);
	}

}
