package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.ShadowedBuiltins.BuiltinAlias;
import am.ik.rontolisp.macro.NativeCallShapes;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * The {@code (setq name (lambda ...))} forms a compile path injects so built-ins work as
 * function values: the catalog's
 * ({@link BuiltinFunctionWrappers#generate(Set, Set, boolean)}) and those of the native
 * built-ins the compilers lower only in call position
 * ({@link BuiltinFunctionWrappers#NATIVE_VALUE_FUNCTIONS}), derived from each one's call
 * shape. The second half lives here, above the catalog, because a native body is built by
 * {@link BuiltinCallArity} and {@link ShadowedBuiltins}, which read the catalog.
 */
public final class FunctionValueWrappers {

	private static final String IF_DOES_NOT_EXIST_KEYWORD = ":IF-DOES-NOT-EXIST";

	/** The native built-ins' wrapper forms, in injection order. */
	private static final List<Native> NATIVES = BuiltinFunctionWrappers.NATIVE_VALUE_FUNCTIONS.stream()
		.map(name -> new Native(name, nativeValue(name, null), grayTwin(name)))
		.toList();

	private FunctionValueWrappers() {
	}

	/**
	 * One native built-in's wrapper.
	 *
	 * @param name the operator
	 * @param form its {@code (setq name (lambda ...))}
	 * @param gray the form in a program carrying the Gray dispatch helper of the
	 * operator, null for one without
	 */
	private record Native(String name, LispVal form, @Nullable LispVal gray) {

		LispVal formFor(Set<String> defined) {
			return this.gray != null && defined.containsAll(BuiltinFunctionWrappers.grayDispatchHelpers(this.name))
					? this.gray : this.form;
		}

	}

	/**
	 * The wrapper forms to splice: the catalog's, then the native built-ins', each for a
	 * name the program does not define itself and the caller has not excluded, then a
	 * named {@code (lambda (x) (cadr x))} for each {@code car}/{@code cdr} composition
	 * the program can call only through a symbol in quoted data
	 * ({@link FunctionDesignators#dataCalledNames}). A composition compiles inline in
	 * call position and as an anonymous lambda under {@code #'}, so without the wrapper
	 * no function of its name exists for the registry to answer.
	 * @param userDefinedNames names the program defines (its own definition wins)
	 * @param excludedNames names the caller's gates keep out
	 * @param dataCalledNames the program's {@link FunctionDesignators#dataCalledNames}
	 * @param standardOutputBound {@link StreamDesignators#standardOutputBound} of the
	 * program
	 * @return the wrapper forms
	 */
	public static List<LispVal> generate(Set<String> userDefinedNames, Set<String> excludedNames,
			Set<String> dataCalledNames, boolean standardOutputBound) {
		return generate(userDefinedNames, excludedNames, dataCalledNames, standardOutputBound, false);
	}

	/**
	 * {@link #generate(Set, Set, Set, boolean)}, with the front end's answer whether the
	 * program can run under a package other than {@code cl-user}.
	 * @param userDefinedNames names the program defines (its own definition wins)
	 * @param excludedNames names the caller's gates keep out
	 * @param dataCalledNames the program's {@link FunctionDesignators#dataCalledNames}
	 * @param standardOutputBound {@link StreamDesignators#standardOutputBound} of the
	 * program
	 * @param leavesClUser whether the program can run with a package other than
	 * {@code cl-user}
	 * @return the wrapper forms
	 */
	public static List<LispVal> generate(Set<String> userDefinedNames, Set<String> excludedNames,
			Set<String> dataCalledNames, boolean standardOutputBound, boolean leavesClUser) {
		List<LispVal> wrappers = new ArrayList<>(
				BuiltinFunctionWrappers.generate(userDefinedNames, excludedNames, standardOutputBound, leavesClUser));
		for (Native wrapper : NATIVES) {
			if (!userDefinedNames.contains(wrapper.name()) && !excludedNames.contains(wrapper.name())) {
				wrappers.add(wrapper.formFor(userDefinedNames));
			}
		}
		dataCalledNames.stream()
			.filter(name -> LispNames.isCarCdrComposition(name) && !userDefinedNames.contains(name))
			.sorted()
			.forEach(name -> wrappers.add(BuiltinFunctionWrappers.setqLambda(name, List.of("x"),
					List.of(BuiltinFunctionWrappers.call(name, "x")))));
		wrappers.replaceAll(wrapper -> TerminalDesignators.resolveWrapper(wrapper, userDefinedNames));
		SymbolCensus census = SymbolCensus.apart(wrappers);
		List<LispVal> checked = new ArrayList<>(StreamOperandChecks.process(wrappers, census, Set.of()));
		// One that checks its stream itself writes to what it checked: format's, once and
		// ahead of the rendering, as a call does.
		census.placesHolding(LispNames.CHECK_STREAM_INTERNAL).stream().forEach(i -> checked.set(i, wrappers.get(i)));
		return checked;
	}

	/**
	 * The function value handed a Gray stream instance: the same dispatch on the tail,
	 * its one-argument call the {@code gray.lisp} helper's.
	 */
	private static @Nullable LispVal grayTwin(String name) {
		List<String> helpers = BuiltinFunctionWrappers.grayDispatchHelpers(name);
		return helpers.isEmpty() ? null : nativeValue(name, Map.entry(helpers.get(0), new BuiltinAlias(name, 1, 1)));
	}

	/**
	 * A native built-in's function value, derived from its call shape
	 * ({@link NativeCallShapes}): the required parameters, and -- where the shape takes
	 * more -- a tail dispatched by its length onto a direct call per count the shape
	 * admits, and onto the wrong-count {@code program-error} the interpreter reports for
	 * any other ({@link ShadowedBuiltins#tailDispatch}, which also judges the keyword
	 * tail of {@code close}). Two take their tail as the catalog wrappers do, whose check
	 * ({@link BuiltinFunctionWrappers#withKeywordTailChecks}) judges it: {@code load}
	 * forwards {@code :if-does-not-exist}, the one option that changes what happens, and
	 * {@code make-string-output-stream} reads none, as in call position.
	 * @param alias the defun called in place of the operator for a count it takes, or
	 * null
	 */
	private static LispVal nativeValue(String name, Map.@Nullable Entry<String, BuiltinAlias> alias) {
		if (LispNames.LOAD.equals(name)) {
			return BuiltinFunctionWrappers.setqLambda(name, List.of("f", LispNames.LAMBDA_REST, "kw"),
					List.of(BuiltinFunctionWrappers.callV(name, new LispSymbol("f"),
							new LispSymbol(IF_DOES_NOT_EXIST_KEYWORD),
							BuiltinFunctionWrappers.getfKwDefault(IF_DOES_NOT_EXIST_KEYWORD, LispTrue.INSTANCE))));
		}
		if (LispNames.MAKE_STRING_OUTPUT_STREAM.equals(name)) {
			return BuiltinFunctionWrappers.setqLambda(name, List.of(LispNames.LAMBDA_REST, "kw"),
					List.of(BuiltinFunctionWrappers.call(name)));
		}
		BuiltinCallArity.Shape shape = Objects.requireNonNull(BuiltinCallArity.of(name), name);
		List<String> params = new ArrayList<>();
		for (int i = 0; i < shape.min(); i++) {
			params.add("a" + i);
		}
		if (!shape.paired() && shape.max() == shape.min()) {
			return BuiltinFunctionWrappers.setqLambda(name, params,
					List.of(BuiltinFunctionWrappers.call(name, params.toArray(String[]::new))));
		}
		List<LispVal> required = params.stream().<LispVal>map(LispSymbol::new).toList();
		LispVal body = ShadowedBuiltins.tailDispatch(name, required, new LispSymbol("r"), alias);
		List<String> lambdaList = new ArrayList<>(params);
		lambdaList.add(LispNames.LAMBDA_REST);
		lambdaList.add("r");
		return BuiltinFunctionWrappers.setqLambda(name, lambdaList, List.of(body));
	}

}
