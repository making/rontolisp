package am.ik.rontolisp.cli;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.CallSiteWalk;
import am.ik.rontolisp.macro.LispMacroExpander;
import org.jspecify.annotations.Nullable;

/**
 * Lowers a {@code require} or {@code provide} the inline pass did not consume -- one
 * below the top level, whose module name may be computed -- to what it can do in a
 * compiled program, which loads nothing at run time.
 *
 * <p>
 * A {@code provide} adds the name to {@code *modules*} (its current binding) unless a
 * {@code string=} name is there, and answers {@code t}. A {@code require} of a module the
 * build provided, of {@code asdf}/{@code uiop}, or of a name in {@code *modules*} answers
 * {@code nil}; any other one signals when the call runs. queues' {@code make-queue}
 * autoloads an unloaded queue system that way, in a branch a program that loaded the
 * system never takes. A {@code require} or {@code provide} a macro expands to is not seen
 * here and stays the compilers' refusal.
 */
final class NestedModuleCalls {

	/** The module name's variable in the lowered form. */
	private static final String MODULE_VAR = "%REQUIRE-MODULE";

	private NestedModuleCalls() {
	}

	/**
	 * Lowers every {@code require} and {@code provide} call in a code position of the
	 * program.
	 * @param program the inlined top-level forms
	 * @param provided the module names the inline pass provided
	 * @return the program, itself when it has no such call
	 */
	static List<LispVal> lower(List<LispVal> program, Set<String> provided) {
		List<LispVal> out = null;
		for (int i = 0; i < program.size(); i++) {
			LispVal form = program.get(i);
			LispVal lowered = lowerForm(form, provided);
			if (lowered != form && out == null) {
				out = new ArrayList<>(program.subList(0, i));
			}
			if (out != null) {
				out.add(lowered);
			}
		}
		return out == null ? program : out;
	}

	private static LispVal lowerForm(LispVal form, Set<String> provided) {
		return CallSiteWalk.walk(form, (cons, head) -> {
			String operator = LispMacroExpander.clOperatorSpelling(head.name());
			List<LispVal> parts = cons.toList();
			if (LispNames.REQUIRE.equals(operator) && (parts.size() == 2 || parts.size() == 3)) {
				LispVal pathname = parts.size() == 3 ? lowerForm(parts.get(2), provided) : null;
				return SourceProvenance.inherit(cons,
						loweredRequire(lowerForm(parts.get(1), provided), pathname, provided));
			}
			if (LispNames.PROVIDE.equals(operator) && parts.size() == 2) {
				return SourceProvenance.inherit(cons, loweredProvide(lowerForm(parts.get(1), provided)));
			}
			return null;
		});
	}

	// (let ((%require-module (string MODULE))) [PATHNAME]
	// (cond ((or (string= %require-module "M") ... (string-equal %require-module "ASDF")
	// ... (member %require-module *modules* :test #'string=)) nil)
	// (t (error ...))))
	private static LispVal loweredRequire(LispVal module, @Nullable LispVal pathname, Set<String> provided) {
		LispSymbol var = new LispSymbol(MODULE_VAR);
		List<LispVal> present = new ArrayList<>();
		// Sorted: the emitted program is deterministic.
		for (String name : new java.util.TreeSet<>(provided)) {
			present.add(list(sym(LispNames.STRING_EQ), var, new LispString(name)));
		}
		// The modules AsdfSystems.isImplementationModule answers, case-insensitively.
		for (String implementation : List.of("ASDF", "UIOP")) {
			present.add(list(sym(LispNames.STRING_EQUAL), var, new LispString(implementation)));
		}
		present.add(modulesMember(var));
		List<LispVal> clauses = List.of(list(cons(sym(LispNames.OR), present), LispNil.INSTANCE),
				list(sym("T"), list(sym(LispNames.ERROR), new LispString(LispNames.REQUIRE
						+ " cannot load module ~A at run time on the compiled backends (modules are spliced at compile time)"),
						var)));
		List<LispVal> let = new ArrayList<>();
		let.add(sym(LispNames.LET));
		let.add(list(list(var, list(sym(LispNames.STRING_RAW), module))));
		if (pathname != null) {
			let.add(pathname);
		}
		let.add(cons(sym(LispNames.COND), clauses));
		return list(let.toArray(LispVal[]::new));
	}

	// (let ((%require-module (string MODULE)))
	// (unless (member %require-module *modules* :test #'string=)
	// (setq *modules* (cons %require-module *modules*)))
	// t)
	private static LispVal loweredProvide(LispVal module) {
		LispSymbol var = new LispSymbol(MODULE_VAR);
		LispSymbol modules = sym(LispNames.MODULES_VAR);
		LispVal push = list(sym(LispNames.SETQ), modules, list(sym(LispNames.CONS), var, modules));
		return list(sym(LispNames.LET), list(list(var, list(sym(LispNames.STRING_RAW), module))),
				list(sym(LispNames.UNLESS), modulesMember(var), push), sym("T"));
	}

	private static LispVal modulesMember(LispSymbol var) {
		return list(sym(LispNames.MEMBER), var, sym(LispNames.MODULES_VAR), sym(LispNames.TEST_KEYWORD),
				list(sym(LispNames.FUNCTION), sym(LispNames.STRING_EQ)));
	}

	private static LispSymbol sym(String name) {
		return new LispSymbol(name);
	}

	private static LispVal cons(LispVal head, List<LispVal> tail) {
		LispVal list = LispNil.INSTANCE;
		for (int i = tail.size() - 1; i >= 0; i--) {
			list = new LispCons(tail.get(i), list);
		}
		return new LispCons(head, list);
	}

	private static LispVal list(LispVal... items) {
		return cons(items[0], List.of(items).subList(1, items.length));
	}

}
