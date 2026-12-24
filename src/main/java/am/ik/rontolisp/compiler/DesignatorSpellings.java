package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.PackageRegistry;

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
		// A run-time intern of an internal name spelled with ONE colon answers the
		// function's own name (internalName), so that spelling reaches the function just
		// as its canonical name does.
		int q = name.indexOf("::");
		String oneColon = q > 0 ? name.substring(0, q) + name.substring(q + 1) : null;
		if (oneColon != null) {
			spellings.add(oneColon);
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
			if (oneColon != null) {
				spellings.add("\"" + oneColon + "\"");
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
	 * Whether a run-time {@code intern} has to answer {@code name} for its one-colon
	 * spelling: {@code name} is an internal function's, {@code PKG::NAME}, which a
	 * builder that does not know what the package exports spells {@code PKG:NAME}. The
	 * symbol API and the function registry then hold the one spelling. A {@code %} name
	 * of a pre-seeded package is the implementation's own, which only a program spelling
	 * it asks for.
	 * @param name the canonical name of a function the registry answers
	 * @param spelledLiterals the spellings Pass 2 emitted as runtime values
	 * @param symbolBuilders whether the program contains a symbol builder
	 * @param setfNamesBuilt whether the program maps a {@code (setf place)} list built at
	 * run time onto its function
	 * @return whether the module's {@code intern} looks past the one colon for it
	 */
	public static boolean internalName(String name, Set<String> spelledLiterals, boolean symbolBuilders,
			boolean setfNamesBuilt) {
		String place = ClosRegistry.setfPlaceOfFunctionName(name);
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(place != null ? place : name);
		return qn != null && qn.internal()
				&& (!qn.member().startsWith("%") || !PackageRegistry.isBuiltinPackageName(qn.pkg())
						|| anySpelled(name, spelledLiterals, symbolBuilders, setfNamesBuilt));
	}

	/**
	 * Whether {@code name} is the function of a {@code (setf place)} whose place is an
	 * internal name: a list built at run time may hold that place with one colon.
	 * @param name the canonical name of a function
	 * @return whether the name the list maps to is asked for as {@link #internalName}'s
	 * are
	 */
	public static boolean internalPlaceName(String name) {
		String place = ClosRegistry.setfPlaceOfFunctionName(name);
		PackageRegistry.QualifiedName qn = place == null ? null : PackageRegistry.splitQualified(place);
		return qn != null && qn.internal();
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
