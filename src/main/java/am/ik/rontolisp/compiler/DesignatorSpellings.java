package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.ImplementationNames;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.MintedName;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.macro.EvalMacroRows;

/**
 * The literal spellings a compiled program can hold that still RESOLVE a function name at
 * run time -- the probe list behind both backends' funcall-dispatch gate
 * ({@code Jvm/WasmLispCompiler.registryFuncIds},
 * {@code .kb/optimize-dead-code-elimination.md}).
 *
 * <p>
 * The gate arms a function's dispatcher case and registry row only when the program
 * already emits one of these spellings as a runtime VALUE ({@code Ctx.spelledLiterals}),
 * because {@code _lookup} matches interned offsets (WASM) / string constants (JVM) and a
 * name nothing spells can never be compared equal to a row. The list lives here, in
 * {@code compiler}, for the reason {@link RuntimeNameProducers} does: a spelling that
 * resolves on one backend and not the other is exactly the divergence one shared answer
 * exists to prevent, and the two gates used to carry the same nested ternary twice.
 *
 * <p>
 * The widened spellings -- everything a symbol BUILDER has to be present to reach -- are
 * the ones that are not symbol syntax for the name itself: a framed string literal
 * ({@code "RUN"}, quotes included, how {@code LispString.literal()} interns), and the two
 * package-less symbol spellings whose NAME is the member, {@code :member} and
 * {@code #:member}. Both of the latter reach a function only through
 * {@code (string designator)} + {@code intern}, which is precisely what a builder is, so
 * without one in the program a defun whose member name merely collides with an unrelated
 * literal stays call-only.
 */
public final class DesignatorSpellings {

	private DesignatorSpellings() {
	}

	/**
	 * The spellings that resolve {@code name}, in probe order (most specific first, so
	 * the {@code -Drontolisp.debug.dispatchgate} report names the narrowest match).
	 * @param name the function's canonical name, package-qualified as the backend records
	 * it
	 * @param symbolBuilders whether the program contains a symbol BUILDER
	 * ({@link RuntimeNameProducers#anySymbolBuilder}) -- only then are the widened
	 * spellings included
	 * @return the spellings to probe against the program's spelled literals
	 */
	public static List<String> of(String name, boolean symbolBuilders) {
		List<String> spellings = new ArrayList<>();
		spellings.add(name);
		// A run-time intern answers the function's own name for the one with the other
		// number of colons (functionTakesOther), so that spelling reaches the function
		// just as its canonical name does.
		String other = otherSpelling(name);
		if (other != null) {
			spellings.add(other);
		}
		// (intern "EX-FN" :pkg) spells only the MEMBER name at compile time; the run
		// time assembles the qualified one.
		int colon = name.lastIndexOf(':');
		String member = name.substring(colon + 1);
		if (colon >= 0) {
			spellings.add(member);
		}
		if (symbolBuilders) {
			// (intern "RUN" pkg) -- clack's handler discovery -- spells "RUN" framed.
			spellings.add("\"" + name + "\"");
			if (other != null) {
				spellings.add("\"" + other + "\"");
			}
			spellings.add("\"" + member + "\"");
			// (uiop:symbol-call :pkg :member) spells both halves as keywords; the
			// uninterned #:member is the same designator in the spelling a .asd-style
			// caller writes it, (uiop:symbol-call '#:pkg '#:member).
			spellings.add(":" + member);
			spellings.add("#:" + member);
		}
		return spellings;
	}

	/**
	 * Every spelling that resolves {@code name}, those of its {@code (setf place)} too.
	 * @param name the function's canonical name
	 * @param symbolBuilders whether the program contains a symbol builder
	 * @param setfNamesBuilt whether the program maps a {@code (setf place)} list built at
	 * run time onto its function ({@link RuntimeFunctionNames})
	 * @return the spellings
	 */
	public static List<String> all(String name, boolean symbolBuilders, boolean setfNamesBuilt) {
		List<String> spellings = new ArrayList<>(of(name, symbolBuilders));
		String place = setfNamesBuilt ? ClosRegistry.setfPlaceOfFunctionName(name) : null;
		if (place != null) {
			spellings.addAll(of(place, symbolBuilders));
		}
		return spellings;
	}

	/**
	 * A package-qualified name with the other number of colons, which names the same
	 * symbol: a builder that does not know what the package exports spells one, and a
	 * program may write two whether the name is exported or not.
	 * @param name a canonical name, a function's of a {@code (setf place)} included
	 * @return {@code PKG:NAME} of {@code PKG::NAME} and the other way round, or null of a
	 * name without a package
	 */
	private static @Nullable String otherSpelling(String name) {
		int colon = name.startsWith("#:") ? -1 : name.indexOf(':');
		if (colon <= 0) {
			return null;
		}
		return name.substring(0, colon + 1) + name.substring(name.startsWith("::", colon) ? colon + 2 : colon);
	}

	/**
	 * Whether a run-time {@code intern} has to answer {@code name}, a function's, for its
	 * other spelling, so that the symbol API and the function registry hold the canonical
	 * one alone. A pre-seeded package's is spelled with one colon wherever its designator
	 * is computed, any other name only as given. A {@code %} name of such a package is
	 * the implementation's own, which only a program spelling it asks for, or the
	 * program's, whose source writes it.
	 * @param name the canonical name of a function the registry answers
	 * @param spelledLiterals the spellings Pass 2 emitted as runtime values
	 * @param symbolBuilders whether the program contains a symbol builder
	 * @param setfNamesBuilt whether the program maps a {@code (setf place)} list built at
	 * run time onto its function
	 * @param asGiven {@link RuntimeNameProducers#anyNameAsGiven}
	 * @param writtenInternals {@link RuntimeNameProducers#writtenInternals}
	 * @return whether the module's {@code intern} tries the other colons for it
	 */
	public static boolean functionTakesOther(String name, Set<String> spelledLiterals, boolean symbolBuilders,
			boolean setfNamesBuilt, boolean asGiven, Set<String> writtenInternals) {
		String place = ClosRegistry.setfPlaceOfFunctionName(name);
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(place != null ? place : name);
		if (qn == null || !PackageRegistry.isBuiltinPackageName(qn.pkg())) {
			return qn != null && asGiven;
		}
		return builtWithOneColon(qn)
				? !qn.member().startsWith("%") || writtenInternals.contains(qn.member())
						|| anySpelled(name, spelledLiterals, symbolBuilders, setfNamesBuilt)
				: spelledLiterals.contains("\"" + otherSpelling(name) + "\"");
	}

	/**
	 * Whether a computed designator of a pre-seeded package spells the name with one
	 * colon: an internal one, but for {@code cl-user}'s, which a lowering qualifies
	 * itself.
	 */
	private static boolean builtWithOneColon(PackageRegistry.QualifiedName qn) {
		return qn.internal() && !LispNames.CL_USER_PKG.equalsIgnoreCase(qn.pkg());
	}

	/**
	 * Whether a literal is a symbol a run-time {@code intern} has to answer for its other
	 * spelling, as {@link #functionTakesOther} asks of a function's name: a variable's, a
	 * class's, a datum's. A symbol of a pre-seeded package is the implementation's own,
	 * unless a string of the program holds its other spelling or, for an internal one, a
	 * string or a package-less designator its name.
	 * @param literal a spelling Pass 2 emitted
	 * @param spelledLiterals every spelling Pass 2 emitted as a runtime value
	 * @param asGiven {@link RuntimeNameProducers#anyNameAsGiven}
	 * @return whether the module's {@code intern} tries the other colons for it
	 */
	public static boolean symbolTakesOther(String literal, Set<String> spelledLiterals, boolean asGiven) {
		if (literal.startsWith("\"") || literal.startsWith(LispLayout.CLASS_TAG_PREFIX)
				|| literal.startsWith(LispLayout.STRUCT_TAG_PREFIX)
				|| literal.startsWith(ClosRegistry.SETF_FUNCTION_PREFIX)) {
			return false;
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(literal);
		if (qn == null || !PackageRegistry.isBuiltinPackageName(qn.pkg())) {
			return qn != null && asGiven;
		}
		return spelledLiterals.contains("\"" + otherSpelling(literal) + "\"")
				|| builtWithOneColon(qn) && (spelledLiterals.contains("\"" + qn.member() + "\"")
						|| spelledLiterals.contains(":" + qn.member()) || spelledLiterals.contains("#:" + qn.member()));
	}

	/**
	 * Whether {@code name} is the function of a {@code (setf place)} whose place a list
	 * built at run time may hold in its other spelling: {@code intern} answers it for the
	 * one it is given where the program holds the place's symbol nowhere.
	 * @param name the canonical name of a function
	 * @param asGiven {@link RuntimeNameProducers#anyNameAsGiven}
	 * @return whether the name the list maps to is asked for as
	 * {@link #functionTakesOther}'s are
	 */
	public static boolean placeTakesOther(String name, boolean asGiven) {
		String place = ClosRegistry.setfPlaceOfFunctionName(name);
		PackageRegistry.QualifiedName qn = place == null ? null : PackageRegistry.splitQualified(place);
		return qn != null && (PackageRegistry.isBuiltinPackageName(qn.pkg()) ? qn.internal() : asGiven);
	}

	/**
	 * Whether a program that reads names ({@link RuntimeNameProducers#anyNameResolvable})
	 * can ask for a function whose name none of its constants spells. No program is told
	 * of a function the bundled Lisp keeps to itself
	 * ({@link ImplementationNames#isInternal}) or of one the compiler made
	 * ({@link MintedName}), so such a name arrives where a constant holds it, or where
	 * the eval runtime asks for it ({@link EvalMacroRows#ENTRIES}) -- unless it is a
	 * function of the program's own, whose source writes the name: one in a built-in
	 * package, or one a language keeping the case of names spells as the compiler does.
	 * (A bare internal name is never the program's, which may not define one in
	 * {@code cl-user}.)
	 * @param name the function's canonical name
	 * @param writtenInternals {@link RuntimeNameProducers#writtenInternals}
	 * @return whether the registry answers the name without a spelling of it
	 */
	public static boolean arrivesUnspelled(String name, Set<String> writtenInternals) {
		if (MintedName.isMinted(name)) {
			return writtenInternals.contains(LispSymbol.memberName(name));
		}
		if (!ImplementationNames.isInternal(name) || EvalMacroRows.ENTRIES.contains(name)) {
			return true;
		}
		PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(name);
		return qualified != null && writtenInternals.contains(qualified.member());
	}

	/**
	 * Whether any spelling of {@code name} occurs among the program's spelled literals.
	 * @param name the function's canonical name
	 * @param spelledLiterals the spellings Pass 2 emitted as runtime values
	 * @param symbolBuilders whether the program contains a symbol builder
	 * @param setfNamesBuilt whether the program maps a {@code (setf place)} list built at
	 * run time onto its function ({@link RuntimeFunctionNames}) -- then a
	 * {@code (setf place)} function resolves wherever its PLACE is spelled
	 * @return true when a runtime designator can resolve the name
	 */
	public static boolean anySpelled(String name, Set<String> spelledLiterals, boolean symbolBuilders,
			boolean setfNamesBuilt) {
		return matched(name, spelledLiterals, symbolBuilders, setfNamesBuilt) != null;
	}

	/**
	 * The first spelling of {@code name} the program actually holds, for the
	 * {@code -Drontolisp.debug.dispatchgate} report.
	 * @param name the function's canonical name
	 * @param spelledLiterals the spellings Pass 2 emitted as runtime values
	 * @param symbolBuilders whether the program contains a symbol builder
	 * @param setfNamesBuilt whether the program maps a {@code (setf place)} list built at
	 * run time onto its function
	 * @return the matching spelling, or null when none is held
	 */
	public static @Nullable String matched(String name, Set<String> spelledLiterals, boolean symbolBuilders,
			boolean setfNamesBuilt) {
		for (String spelling : all(name, symbolBuilders, setfNamesBuilt)) {
			if (spelledLiterals.contains(spelling)) {
				return spelling;
			}
		}
		return null;
	}

}
