package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.util.List;

import am.ik.jvm.MethodCode;
import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.compiler.DesignatorSpellings;
import am.ik.rontolisp.compiler.OperandTypes;
import am.ik.rontolisp.compiler.OperatorFunctions;
import am.ik.rontolisp.compiler.RedefinedDefuns;
import am.ik.rontolisp.compiler.RuntimeFunctionNames;
import org.jspecify.annotations.Nullable;
import am.ik.jvm.ConstantPool;

/**
 * Compiles the runtime symbol API: {@code symbol-name}, {@code intern},
 * {@code find-symbol}, {@code make-symbol}, {@code boundp}, {@code fboundp} and
 * {@code symbol-value}.
 *
 * <p>
 * The pure converters are plain string operations on the shared value representation (a
 * symbol is a bare String, a string carries surrounding quotes): {@code symbol-name}
 * wraps the display text in quotes exactly like {@code princ-to-string}, {@code intern}
 * strips the quotes, {@code make-symbol} prepends the {@code #:} uninterned marker.
 * {@code find-symbol} folds at compile time (literal-only, like {@code symbol-function}).
 * {@code boundp}/{@code symbol-value} resolve against the eval runtime's global
 * environment mirror {@code _genv} (so they see top-level globals only, like CL's
 * dynamic-only {@code symbol-value}), and a computed {@code fboundp} probes {@code _fenv}
 * then the compiled-function registry {@code _lookup}; all three force {@code usesEval}
 * in {@link JvmLispCompiler}.
 */
final class JvmSymbolApiCompiler {

	private JvmSymbolApiCompiler() {
	}

	/**
	 * symbol-name: the display text wrapped in quotes (same emission as princ), interned,
	 * so a name is one object -- the one an equal literal is ({@code ldc} interns every
	 * literal) -- as it is on the interpreter: an eql table keyed by names finds them. A
	 * literal symbol's site is that literal; a computed one calls
	 * {@link #SYMBOL_NAME_METHOD}, which the class then carries
	 * ({@link #symbolNameBody}).
	 */
	static void compileSymbolName(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = requireArgs(cons, 1, LispNames.SYMBOL_NAME);
		String literal = LispMacroExpander.literalSymbolName(parts.get(1));
		if (literal != null) {
			JvmEmitHelper.compileStringLiteral(new LispString(literal).literal(), ctx);
			return;
		}
		JvmExprCompiler.compileExpr(parts.get(1), ctx, className);
		emitSymbolNameCall(ctx, className);
	}

	// Calls SYMBOL_NAME_METHOD on the symbol on the stack, which makes the class carry
	// it.
	private static void emitSymbolNameCall(JvmLispCompiler.Ctx ctx, String className) {
		ctx.body.invokestatic(ctx.cp.methodRef(ctx.cp.classEntry(className), SYMBOL_NAME_METHOD, SYMBOL_NAME_DESC));
		ctx.symbolNameCompiled[0] = true;
	}

	/** The helper a computed {@code symbol-name} calls. */
	static final String SYMBOL_NAME_METHOD = "_symname";

	/** {@link #SYMBOL_NAME_METHOD}'s descriptor. */
	static final String SYMBOL_NAME_DESC = "(Ljava/lang/Object;)Ljava/lang/String;";

	/** The static field holding {@link #SYMBOL_NAME_METHOD}'s cache of names. */
	static final String SYMBOL_NAME_CACHE_FIELD = "_symnames";

	/** {@link #SYMBOL_NAME_CACHE_FIELD}'s descriptor. */
	static final String SYMBOL_NAME_CACHE_DESC = "[[Ljava/lang/String;";

	/** The (symbol, name) pairs the cache holds: a power of two. */
	static final int SYMBOL_NAME_CACHE_SLOTS = 1024;

	/**
	 * {@code _symname(Object) -> String}: the symbol's name, interned, remembered by the
	 * symbol. The cache is {@link #SYMBOL_NAME_CACHE_SLOTS} pairs {@code String[]{symbol,
	 * name}}, direct-mapped by the symbol's hash and made on the first call, so a symbol
	 * asked again answers with no rendering and no {@code String.intern}. A symbol is its
	 * spelling, so a pair matches by {@code equals}. A pair is never written after it is
	 * stored, so a thread reading another's store sees the pair whole or a null element
	 * (a miss), and a lost store is a later miss.
	 *
	 * <pre>
	 * if (v instanceof String s) {
	 *   String[][] c = _symnames; if (c == null) { c = new String[SLOTS][]; _symnames = c; }
	 *   int i = (s.hashCode() * 0x9E3779B1) >>> (32 - log2(SLOTS));
	 *   String[] e = c[i];
	 *   if (e != null && s.equals(e[0]) && e[1] != null) return e[1];
	 *   String n = name(v); c[i] = new String[] { s, n }; return n;
	 * }
	 * return name(v);   // nil
	 * </pre>
	 * @param cp the class's constant pool
	 * @param thisClass the class being emitted
	 * @param lispToDisplayString its {@code _lispToDisplayString}
	 * @return the body
	 */
	static MethodCode symbolNameBody(ConstantPool cp, ClassEntry thisClass, MethodRefEntry lispToDisplayString) {
		final int value = 0, sym = 1, cache = 2, slot = 3, pair = 4, name = 5;
		ClassEntry stringClass = cp.classEntry("java/lang/String");
		FieldRefEntry cacheField = cp.fieldRef(thisClass, SYMBOL_NAME_CACHE_FIELD, SYMBOL_NAME_CACHE_DESC);
		MethodCode code = new MethodCode();
		MethodCode.Label notString = code.newLabel();
		MethodCode.Label made = code.newLabel();
		MethodCode.Label miss = code.newLabel();
		code.aload(value).instanceOf(stringClass).ifeq(notString);
		code.aload(value).checkcast(stringClass).astore(sym);
		code.getstatic(cacheField).astore(cache);
		code.aload(cache).ifnonnull(made);
		code.loadConstant(cp, SYMBOL_NAME_CACHE_SLOTS)
			.anewarray(cp.classEntry("[Ljava/lang/String;"))
			.astore(cache)
			.aload(cache)
			.putstatic(cacheField);
		code.labelBinding(made);
		code.aload(sym)
			.invokevirtual(cp.methodRef(stringClass, "hashCode", "()I"))
			.loadConstant(cp, 0x9E3779B1)
			.imul()
			.loadConstant(cp, 32 - Integer.numberOfTrailingZeros(SYMBOL_NAME_CACHE_SLOTS))
			.iushr()
			.istore(slot);
		code.aload(cache).iload(slot).aaload().astore(pair);
		code.aload(pair).ifnull(miss);
		code.aload(sym)
			.aload(pair)
			.iconst_0()
			.aaload()
			.invokevirtual(cp.methodRef(stringClass, "equals", "(Ljava/lang/Object;)Z"))
			.ifeq(miss);
		code.aload(pair).iconst_1().aaload().astore(name);
		code.aload(name).ifnull(miss);
		code.aload(name).areturn();
		code.labelBinding(miss);
		emitInternedName(code, cp, stringClass, value, lispToDisplayString);
		code.astore(name);
		code.aload(cache).iload(slot);
		code.iconst_2().anewarray(stringClass);
		code.dup().iconst_0().aload(sym).aastore();
		code.dup().iconst_1().aload(name).aastore();
		code.aastore();
		code.aload(name).areturn();
		code.labelBinding(notString);
		emitInternedName(code, cp, stringClass, value, lispToDisplayString);
		code.areturn();
		return code;
	}

	// Pushes the display text of the value in local `value`, wrapped in quotes and
	// interned.
	private static void emitInternedName(MethodCode code, ConstantPool cp, ClassEntry stringClass, int value,
			MethodRefEntry lispToDisplayString) {
		MethodRefEntry concat = cp.methodRef(stringClass, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		code.ldc(cp.stringEntry("\""))
			.aload(value)
			.invokestatic(lispToDisplayString)
			.invokevirtual(concat)
			.ldc(cp.stringEntry("\""))
			.invokevirtual(concat)
			.invokevirtual(cp.methodRef(stringClass, "intern", "()Ljava/lang/String;"));
	}

	/** %symbol-name: the display text wrapped in quotes, a fresh string. */
	static void compileSymbolNameRaw(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = requireArgs(cons, 1, LispNames.SYMBOL_NAME_RAW);
		JvmPrincToStringCompiler.emitToString(parts.get(1), ctx.lispToDisplayString, ctx, className);
	}

	/**
	 * string and %string: the CL string-designator coercion. {@code %string} is the one
	 * every designator POSITION routes through (the {@code string=} operands, the
	 * {@code %string-compare} walk behind the {@code string<} family, the
	 * {@code string-trim} / case-fold arguments) and the run-time library, which read
	 * only the characters: a symbol's name is a fresh string. {@code string} answers a
	 * symbol's name as {@code symbol-name} does, one object per name
	 * ({@link #SYMBOL_NAME_METHOD}). A compile-time-known designator folds to its
	 * constant; a computed one is type-checked like the interpreter's coercion instead of
	 * stringifying anything handed to it: a value of no designator type is the
	 * {@code type-error} of the operator the coercion names
	 * ({@link LispMacroExpander#designatorOperator}, {@code STRING} when none).
	 * @param canonical whether a symbol's name is the one object per name
	 * ({@code string}) rather than a fresh string ({@code %string})
	 */
	static void compileString(LispCons cons, JvmLispCompiler.Ctx ctx, String className, boolean canonical) {
		String operator = LispMacroExpander.designatorOperator(cons);
		List<LispVal> parts = operator != null || LispMacroExpander.namesNoDesignatorOperator(cons)
				? cons.toList().subList(0, 2) : requireArgs(cons, 1, LispNames.STRING);
		// A keyword's package colon is a marker, not part of its name: (string :html) is
		// "HTML" (matches CL; cl-who relies on it to emit <html>, not <:html>).
		String literal = LispMacroExpander.literalStringDesignator(parts.get(1));
		if (literal != null) {
			JvmEmitHelper.compileStringLiteral(new LispString(literal).literal(), ctx);
			return;
		}
		// Computed: a string answers ITSELF -- a quote-framed literal and a mutable
		// character vector alike (CLHS string of a string, and what the interpreter
		// does); anything else takes the guarded coercion below. One evaluation --
		// the value parks in a temp both arms read back.
		boolean oneName = canonical && !LispMacroExpander.designatesNoSymbol(parts.get(1));
		JvmExprCompiler.compileExpr(parts.get(1), ctx, className);
		int tempSlot = ctx.allocTemp();
		ctx.body.astore(tempSlot);
		// stringp (proper or charvec)?
		ctx.body.aload(tempSlot);
		JvmEmitHelper.emitSharedCall(ctx, className, "_pStringp", 1, helper -> {
			// The helper Ctx shares the constant pool; the check is stringp's own.
			JvmStringpCompiler.emitStringpCheck(helper, 0);
		});
		MethodCode.Label notStringp = ctx.body.newLabel();
		ctx.body.ifnull(notStringp);
		ctx.body.aload(tempSlot);
		MethodCode.Label done = ctx.body.newLabel();
		ctx.body.goto_(done);
		ctx.body.labelBinding(notStringp);
		// Slow: the guarded coercion. A symbol (nil and every bare String --
		// quoted ones stringp above) or a character renders through display and
		// reframes; anything else signals exactly like the strict designator form
		// this replaces.
		// nil is a symbol, like every bare String.
		ctx.body.aload(tempSlot);
		MethodCode.Label isNil = ctx.body.newLabel();
		ctx.body.ifnull(isNil);
		ctx.body.aload(tempSlot).instanceOf(ctx.stringClass);
		MethodCode.Label notSymbol = ctx.body.newLabel();
		ctx.body.ifeq(notSymbol);
		MethodCode.Label coerceStr = ctx.body.newLabel();
		ctx.body.goto_(coerceStr);
		ctx.body.labelBinding(isNil);
		MethodCode.Label coerceNil = ctx.body.newLabel();
		ctx.body.goto_(coerceNil);
		ctx.body.labelBinding(notSymbol);
		// character?
		ctx.body.aload(tempSlot).instanceOf(JvmEmitHelper.charArrayClass(ctx));
		MethodCode.Label notChar = ctx.body.newLabel();
		ctx.body.ifeq(notChar);
		MethodCode.Label done2 = ctx.body.newLabel();
		if (oneName) {
			// a character renders fresh; a symbol is its one name object
			ctx.body.aload(tempSlot).invokestatic(ctx.lispToDisplayString);
			emitRequote(ctx);
			ctx.body.goto_(done2);
			ctx.body.labelBinding(coerceStr);
			ctx.body.labelBinding(coerceNil);
			ctx.body.aload(tempSlot);
			emitSymbolNameCall(ctx, className);
			ctx.body.goto_(done2);
		}
		else {
			ctx.body.labelBinding(coerceStr);
			ctx.body.labelBinding(coerceNil);
			// render and reframe: "\"" + display + "\""
			ctx.body.aload(tempSlot).invokestatic(ctx.lispToDisplayString);
			emitRequote(ctx);
			ctx.body.goto_(done2);
		}
		ctx.body.labelBinding(notChar);
		JvmCharCompiler.emitCompoundTypeError(ctx, className, tempSlot, operator != null ? operator : LispNames.STRING,
				OperandTypes.typeForm(OperandTypes.STRING_DESIGNATOR_TYPE), "_strDesErr");
		ctx.body.labelBinding(done);
		ctx.body.labelBinding(done2);
	}

	// "\"" + content + "\"", the quote frame a string VALUE carries. Display answers
	// a String already, so this is two concats.
	private static void emitRequote(JvmLispCompiler.Ctx ctx) {
		MethodRefEntry concat = JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		JvmEmitHelper.compileStringLiteral("\"", ctx);
		ctx.body.swap().invokevirtual(concat);
		JvmEmitHelper.compileStringLiteral("\"", ctx);
		ctx.body.invokevirtual(concat);
	}

	/** intern: strip the surrounding quotes from the runtime string. */
	static void compileIntern(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> full = cons.toList();
		if (full.size() == 3) {
			// (intern name pkg): the canonical-spelling lowering shared with the 2-arg
			// find-symbol (an unknown package is a call-time signal, or -- when the
			// program can create packages -- a runtime-table lookup first).
			JvmExprCompiler.compileExpr(LispMacroExpander.expandInternInPackage(cons, ctx.packageTable,
					ctx.usesRuntimePackages, ctx.functions::containsKey, ctx.bakedSymbolAccess), ctx, className);
			return;
		}
		List<LispVal> parts = requireArgs(cons, 1, LispNames.INTERN);
		// A computed name in a program whose cl-user is known whole joins its row.
		LispVal noted = LispMacroExpander.clUserIntern(parts.get(1), ctx.functions::containsKey, ctx.bakedSymbolAccess);
		if (noted != null) {
			JvmExprCompiler.compileExpr(noted, ctx, className);
			return;
		}
		JvmExprCompiler.compileExpr(parts.get(1), ctx, className);
		// A mutable character vector is a string here ((intern (make-string n)) after
		// the buffer is filled), so normalize before the quote strip casts to String.
		JvmArrayCompiler.emitStrvNormalize(ctx, className);
		JvmEmitHelper.emitSharedCall(ctx, className, INTERN_NAME, 1, helper -> emitInternName(helper, null));
	}

	/** The helper holding what {@code intern} makes of a string's name. */
	private static final String INTERN_NAME = "_internName";

	private static void emitInternName(JvmLispCompiler.Ctx helper, @Nullable MethodRefEntry ownSpelling) {
		helper.body.aload(0);
		emitStripQuotes(helper);
		emitEmptyNameSpelling(helper);
		if (ownSpelling != null) {
			helper.body.invokestatic(ownSpelling);
		}
		emitNilSpellingToNil(helper);
	}

	/**
	 * Has the class's {@code intern} pass every name through {@code ownSpelling}
	 * ({@link JvmEvalRuntimeBuilder#OWN_SPELLING_NAME}). Which names the program holds is
	 * known once every body has been emitted, the helper among them.
	 * @param ctx a context of the class
	 * @param ownSpelling the method
	 */
	static void internOwnSpellings(JvmLispCompiler.Ctx ctx, MethodRefEntry ownSpelling) {
		ctx.outlinedBodies.replaceAll(outlined -> {
			if (!INTERN_NAME.equals(outlined.name())) {
				return outlined;
			}
			JvmLispCompiler.Ctx helper = JvmEmitHelper.sharedBody(ctx, 1, body -> emitInternName(body, ownSpelling));
			return new JvmBodyOutliner.OutlinedBody(outlined.name(), outlined.nameUtf8(), outlined.descUtf8(), helper);
		});
	}

	/**
	 * Maps the stripped name on the stack to the symbol it names: the spelling
	 * {@code NIL} is the {@code nil} singleton ({@code null}), not a symbol of that name.
	 * {@code T} needs no arm -- {@code t} IS the string {@code "T"} on this backend, and
	 * {@code eq} compares strings by content.
	 */
	private static void emitNilSpellingToNil(JvmLispCompiler.Ctx ctx) {
		ctx.body.dup();
		// The literal is compared, never produced, so it is no designator the
		// dispatch gate's name probes must see.
		JvmEmitHelper.compileUnspelledLiteral("NIL", ctx);
		ctx.body.swap().invokevirtual(ctx.objectEquals);
		MethodCode.Label keep = ctx.body.newLabel();
		ctx.body.ifeq(keep);
		ctx.body.pop().aconst_null();
		ctx.body.labelBinding(keep);
	}

	/**
	 * Maps the stripped name on the stack to its spelling: the empty name is
	 * {@link LispSymbol#CL_USER_EMPTY_NAME}, so that no symbol is the empty string, which
	 * every first-character test on a value would fail on, and a name starting with a
	 * double quote is framed by it, so that no symbol is a string
	 * ({@link LispSymbol#clUserSpelling}).
	 */
	private static void emitEmptyNameSpelling(JvmLispCompiler.Ctx ctx) {
		ctx.body.dup().invokevirtual(JvmEmitHelper.stringMethod(ctx, "isEmpty", "()Z"));
		MethodCode.Label notEmpty = ctx.body.newLabel();
		MethodCode.Label keep = ctx.body.newLabel();
		ctx.body.ifeq(notEmpty);
		ctx.body.pop();
		JvmEmitHelper.compileUnspelledLiteral(LispSymbol.CL_USER_EMPTY_NAME, ctx);
		ctx.body.goto_(keep);
		ctx.body.labelBinding(notEmpty);
		ctx.body.dup().loadConstant(0).invokevirtual(JvmEmitHelper.stringMethod(ctx, "charAt", "(I)C"));
		ctx.body.loadConstant('"');
		ctx.body.if_icmpne(keep);
		JvmEmitHelper.compileUnspelledLiteral(LispSymbol.CL_USER_EMPTY_NAME, ctx);
		ctx.body.swap()
			.invokevirtual(JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;"));
		ctx.body.labelBinding(keep);
	}

	/** make-symbol: {@code "#:".concat(content)} -- the gensym uninterned convention. */
	static void compileMakeSymbol(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = requireArgs(cons, 1, LispNames.MAKE_SYMBOL);
		MethodRefEntry concat = JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		JvmEmitHelper.compileStringLiteral("#:", ctx);
		JvmExprCompiler.compileExpr(parts.get(1), ctx, className);
		JvmArrayCompiler.emitStrvNormalize(ctx, className);
		emitStripQuotes(ctx);
		ctx.body.invokevirtual(concat);
	}

	/**
	 * find-symbol: a LITERAL name folds at compile time against the compile-time view of
	 * the image (cl symbols, keywords, Pass-1 user defuns); a computed one lowers to
	 * {@code intern}, which is the lookup under the name-based symbol model.
	 */
	static void compileFindSymbol(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		if (cons.toList().size() == 3) {
			LispVal inPackage = LispMacroExpander.expandFindSymbolInPackage(cons, ctx.packageTable,
					ctx.usesRuntimePackages, ctx.functions::containsKey, ctx.bakedSymbolAccess, ctx.userDefunNames);
			if (inPackage == null) {
				throw new UnsupportedOperationException(LispNames.FIND_SYMBOL
						+ " needs a literal package designator in compiled mode: " + cons.print());
			}
			JvmExprCompiler.compileExpr(inPackage, ctx, className);
			return;
		}
		List<LispVal> parts = requireArgs(cons, 1, LispNames.FIND_SYMBOL);
		if (!(parts.get(1) instanceof LispString str)) {
			JvmExprCompiler.compileExpr(LispMacroExpander.computedFindSymbol(parts.get(1), ctx.functions::containsKey,
					ctx.bakedSymbolAccess), ctx, className);
			return;
		}
		LispVal found = LispMacroExpander.foldLiteralFindSymbol(str.value(), ctx.userDefunNames, ctx.bakedSymbolAccess);
		// A name the image does not answer may be one an intern added to cl-user's row.
		LispVal row = found instanceof am.ik.rontolisp.LispNil ? LispMacroExpander.unansweredInClUser(str,
				LispNames.CAR, ctx.functions::containsKey, ctx.bakedSymbolAccess) : null;
		if (row != null) {
			JvmExprCompiler.compileExpr(row, ctx, className);
			return;
		}
		if (found instanceof LispSymbol sym) {
			JvmEmitHelper.compileStringLiteral(sym.name(), ctx);
		}
		else {
			JvmExprCompiler.compileExpr(found, ctx, className);
		}
	}

	/**
	 * {@code %find-symbol-status}: a compile-time constant, decided by the shared fold so
	 * both backends answer the same keyword (see
	 * {@link LispMacroExpander#expandFindSymbolStatus}).
	 */
	static void compileFindSymbolStatus(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		// The answer is a keyword or nil, both self-evaluating: no quote needed.
		JvmExprCompiler.compileExpr(LispMacroExpander.expandFindSymbolStatus(cons, ctx.packageTable, ctx.userDefunNames,
				ctx.usesRuntimePackages, ctx.functions::containsKey, ctx.bakedSymbolAccess), ctx, className);
	}

	/**
	 * boundp. A probed global whose variable carries its bound-ness
	 * ({@link JvmDynVarRuntimeBuilder.UnboundMarker#probed}) is answered by it
	 * ({@link LispMacroExpander#dynamicFirstBoundp}): a literal one by
	 * {@code %global-boundp}, a computed name through the shared dispatch over them.
	 * Every other name, and every name in a program without such a global, takes the raw
	 * probe.
	 */
	static void compileBoundp(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		JvmDynVarRuntimeBuilder.UnboundMarker marker = ctx.unboundMarker;
		if (marker != null) {
			LispVal tracked = LispMacroExpander.dynamicFirstBoundp(cons, marker.probed(), ctx.specialVars,
					ctx.functions.containsKey(LispNames.BOUNDP_DYNAMIC));
			if (tracked != null) {
				JvmExprCompiler.compileExpr(tracked, ctx, className);
				return;
			}
		}
		compileBoundpRaw(cons, ctx, className);
	}

	/**
	 * {@code (%global-boundp 'G)}: whether the global's variable holds a value. A special
	 * whose dynamic binding is thread-scoped asks {@code _dbound} over its ThreadLocal
	 * and global -- this thread's binding, else a global that is not the UNBOUND marker;
	 * any other global, a shallow binding's included, compares its field with the marker.
	 */
	static void compileGlobalBoundp(LispCons cons, JvmLispCompiler.Ctx ctx) {
		String name = ((LispSymbol) ((LispCons) cons.toList().get(1)).toList().get(1)).name();
		JvmDynVarRuntimeBuilder.UnboundMarker marker = ctx.unboundMarker;
		FieldRefEntry global = ctx.globalFields.get(name);
		if (marker == null || global == null || !marker.globals().contains(name)) {
			throw new IllegalStateException("global " + name + " does not carry its bound-ness in its variable ("
					+ LispNames.BOUNDP + " of it was lowered to " + LispNames.GLOBAL_BOUNDP + ")");
		}
		JvmDynVarRuntimeBuilder.DynVarRuntime dyn = ctx.dynVars;
		FieldRefEntry tlField = dyn == null ? null : dyn.fields().get(name);
		if (tlField != null) {
			ctx.body.getstatic(tlField);
			ctx.body.getstatic(global);
			ctx.body.invokestatic(java.util.Objects.requireNonNull(java.util.Objects.requireNonNull(dyn).dbound()));
			return;
		}
		ctx.body.getstatic(global);
		ctx.body.getstatic(marker.field());
		MethodCode.Label unbound = ctx.body.newLabel();
		ctx.body.if_acmpeq(unbound);
		JvmEmitHelper.compileTrue(ctx);
		MethodCode.Label end = ctx.body.newLabel();
		ctx.body.goto_(end);
		ctx.body.labelBinding(unbound);
		ctx.body.aconst_null();
		ctx.body.labelBinding(end);
	}

	/**
	 * The raw {@code boundp} emission: nil/t/keyword are self-bound, otherwise probe the
	 * {@code _genv} mirror -- also reachable as {@code %boundp-raw}, the fallback arm of
	 * the dispatch above.
	 */
	static void compileBoundpRaw(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = requireArgs(cons, 1, LispNames.BOUNDP);
		int tempSlot = compileArgToTemp(parts.get(1), ctx, className);
		// nil -> t
		ctx.body.aload(tempSlot);
		MethodCode.Label ifNotNil = ctx.body.newLabel();
		ctx.body.ifnonnull(ifNotNil);
		JvmEmitHelper.compileTrue(ctx);
		MethodCode.Label gotoEnd1 = ctx.body.newLabel();
		ctx.body.goto_(gotoEnd1);
		ctx.body.labelBinding(ifNotNil);
		// t / keyword -> t
		MethodCode.Label notSelfBound = emitSelfBoundCheck(tempSlot, ctx);
		JvmEmitHelper.compileTrue(ctx);
		MethodCode.Label gotoEnd2 = ctx.body.newLabel();
		ctx.body.goto_(gotoEnd2);
		ctx.body.labelBinding(notSelfBound);
		// _envLookup(name, _genv) != null -> t
		emitGenvLookup(tempSlot, ctx, className);
		MethodCode.Label ifUnbound = ctx.body.newLabel();
		ctx.body.ifnull(ifUnbound);
		JvmEmitHelper.compileTrue(ctx);
		MethodCode.Label gotoEnd3 = ctx.body.newLabel();
		ctx.body.goto_(gotoEnd3);
		ctx.body.labelBinding(ifUnbound);
		ctx.body.aconst_null();
		ctx.body.labelBinding(gotoEnd1);
		ctx.body.labelBinding(gotoEnd2);
		ctx.body.labelBinding(gotoEnd3);
	}

	/**
	 * symbol-value: nil/t/keyword evaluate to themselves, otherwise read {@code _genv} --
	 * except a special, which is read through its variable
	 * ({@link LispMacroExpander#dynamicFirstSymbolValue}): a literal special reads the
	 * variable (the {@code _dget} read), a computed name calls the shared dispatch over
	 * the special set, so an active {@code progv}/{@code let} binding -- and a
	 * {@code setq} or {@code set} inside its extent -- is answered, never the mirror,
	 * which no binding's restore touches. A program without specials keeps the raw
	 * emission.
	 */
	static void compileSymbolValue(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		if (!ctx.specialVars.isEmpty() && cons.toList().size() == 2) {
			JvmExprCompiler.compileExpr(LispMacroExpander.dynamicFirstSymbolValue(cons, ctx.specialVars,
					ctx.functions.containsKey(LispNames.SYMBOL_VALUE_DYNAMIC)), ctx, className);
			return;
		}
		compileSymbolValueRaw(cons, ctx, className);
	}

	/**
	 * The raw {@code symbol-value} emission (the {@code _genv} probe) -- also reachable
	 * as {@code %symbol-value-raw}, the fallback arm of the dynamic-first dispatch above.
	 */
	static void compileSymbolValueRaw(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = requireArgs(cons, 1, LispNames.SYMBOL_VALUE);
		int tempSlot = compileArgToTemp(parts.get(1), ctx, className);
		// nil -> nil
		ctx.body.aload(tempSlot);
		MethodCode.Label ifNotNil = ctx.body.newLabel();
		ctx.body.ifnonnull(ifNotNil);
		ctx.body.aconst_null();
		MethodCode.Label gotoEnd1 = ctx.body.newLabel();
		ctx.body.goto_(gotoEnd1);
		ctx.body.labelBinding(ifNotNil);
		// t / keyword -> the symbol itself
		MethodCode.Label notSelfBound = emitSelfBoundCheck(tempSlot, ctx);
		ctx.body.aload(tempSlot);
		MethodCode.Label gotoEnd2 = ctx.body.newLabel();
		ctx.body.goto_(gotoEnd2);
		ctx.body.labelBinding(notSelfBound);
		// binding = _envLookup(name, _genv); null -> throw, else binding cdr
		emitGenvLookup(tempSlot, ctx, className);
		ctx.body.dup();
		MethodCode.Label ifUnbound = ctx.body.newLabel();
		ctx.body.ifnull(ifUnbound);
		ctx.body.checkcast(ctx.objectArrayClass).iconst_1().aaload();
		MethodCode.Label gotoEnd3 = ctx.body.newLabel();
		ctx.body.goto_(gotoEnd3);
		ctx.body.labelBinding(ifUnbound);
		ctx.body.pop();
		emitUnboundThrow(tempSlot, ctx);
		ctx.body.labelBinding(gotoEnd1);
		ctx.body.labelBinding(gotoEnd2);
		ctx.body.labelBinding(gotoEnd3);
	}

	/**
	 * fboundp: a literal quoted symbol folds at compile time (functions, macros, special
	 * forms, car/cdr compositions, user defuns) -- a function a defun below the top level
	 * defines reads its global instead; a computed argument probes the runtime
	 * {@code _fenv}, the compiled-function registry {@code _lookup}, then -- for a
	 * special operator or a macro -- {@code %operator-function}
	 * ({@code compiler.OperatorFunctions}).
	 *
	 * <p>
	 * When the program calls {@code fmakunbound} the fold is emitted BEHIND a tombstone
	 * probe of {@code _fenv}: a retired name must answer nil even at a literal call site,
	 * and only the runtime knows which names were retired. Programs without
	 * {@code fmakunbound} keep the bare constant.
	 */
	static void compileFboundp(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = requireArgs(cons, 1, LispNames.FBOUNDP);
		if (parts.get(1) instanceof LispCons quoteForm && quoteForm.car() instanceof LispSymbol op
				&& LispNames.QUOTE.equals(op.name()) && ((LispCons) quoteForm.cdr()).car() instanceof LispSymbol sym) {
			String name = sym.name();
			if (ctx.fenvForwarders.contains(name)) {
				// Bound once the setf ran: the forwarder defun is no definition, so the
				// run-time probe below answers (it misses the registry).
				compileComputedFboundp(parts.get(1), ctx, className);
				return;
			}
			if (JvmFunctionFormCompiler.nestedDefun(name, ctx)) {
				// Bound once the definition below the top level ran: its global holds
				// the function from then on, nil before.
				MethodCode.Label foldEnd = ctx.usesFmakunbound ? emitTombstoneGuard(name, ctx, className) : null;
				JvmExprCompiler.compileSpecialRead(name, ctx);
				MethodCode.Label unbound = ctx.body.newLabel();
				MethodCode.Label end = ctx.body.newLabel();
				ctx.body.ifnull(unbound);
				JvmEmitHelper.compileTrue(ctx);
				ctx.body.goto_(end);
				ctx.body.labelBinding(unbound);
				ctx.body.aconst_null();
				ctx.body.labelBinding(end);
				if (foldEnd != null) {
					ctx.body.labelBinding(foldEnd);
				}
				return;
			}
			boolean bound = PackageRegistry.isFboundOperator(name) || PackageRegistry.clFunctionNames().contains(name)
					|| LispNames.isCarCdrComposition(name) || ctx.userDefunNames.contains(name)
					|| ctx.functions.containsKey(name);
			LispVal writtenMacro = bound ? null : RuntimeFunctionNames.writtenMacro(parts.get(1),
					ctx.functions.containsKey(LispNames.SET_MACRO_FUNCTION));
			if (writtenMacro != null) {
				JvmExprCompiler.compileExpr(writtenMacro, ctx, className);
				MethodCode.Label noMacro = ctx.body.newLabel();
				MethodCode.Label end = ctx.body.newLabel();
				ctx.body.ifnull(noMacro);
				JvmEmitHelper.compileTrue(ctx);
				ctx.body.goto_(end);
				ctx.body.labelBinding(noMacro);
				compileLiteralFboundp(parts.get(1), name, false, ctx, className);
				ctx.body.labelBinding(end);
				return;
			}
			compileLiteralFboundp(parts.get(1), name, bound, ctx, className);
			return;
		}
		// A special operator or a macro answers t too: the miss arm asks
		// %operator-function about the operand, a variable it reads again.
		boolean operators = ctx.functions.containsKey(LispNames.OPERATOR_FUNCTION_INTERNAL);
		LispVal throughVariable = OperatorFunctions.throughVariable(cons, operators);
		if (throughVariable != null) {
			JvmExprCompiler.compileExpr(throughVariable, ctx, className);
			return;
		}
		// A (setf place) list built at run time probes the name its writer is stored
		// under.
		compileComputedFboundp(
				RuntimeFunctionNames.functionNameArgument(parts.get(1),
						ctx.functions.containsKey(LispNames.FUNCTION_NAME_INTERNAL)),
				OperatorFunctions.askedOperand(parts.get(1), operators), ctx, className);
	}

	/**
	 * {@code fboundp} of a literal name, from what defines it when the program compiles.
	 */
	private static void compileLiteralFboundp(LispVal quotedName, String name, boolean bound, JvmLispCompiler.Ctx ctx,
			String className) {
		if (!bound && (ctx.bindsRuntimeFunctionNames || ctx.linked)) {
			// No definition, but the run time can bind the name (or a fragment
			// defined later, whose name _lookup's miss finds): the probe answers.
			compileComputedFboundp(quotedName, ctx, className);
			return;
		}
		// A name with a cell answers from its binding: a write of it can come from a
		// form eval runs, whose fmakunbound no scan of the program sees.
		MethodCode.Label foldEnd = ctx.usesFmakunbound || ctx.namespaceCells.containsKey(name)
				? emitTombstoneGuard(name, ctx, className) : null;
		if (bound) {
			JvmEmitHelper.compileTrue(ctx);
		}
		else {
			ctx.body.aconst_null();
		}
		if (foldEnd != null) {
			ctx.body.labelBinding(foldEnd);
		}
	}

	private static void compileComputedFboundp(LispVal arg, JvmLispCompiler.Ctx ctx, String className) {
		compileComputedFboundp(arg, null, ctx, className);
	}

	/**
	 * The run-time probe of a computed {@code fboundp}: the function namespace, the
	 * compiled-function registry, then -- where {@code operand} is not null -- whether
	 * {@code %operator-function} answers for it.
	 */
	private static void compileComputedFboundp(LispVal arg, @Nullable LispSymbol operand, JvmLispCompiler.Ctx ctx,
			String className) {
		int tempSlot = compileArgToTemp(arg, ctx, className);
		// nil -> nil
		ctx.body.aload(tempSlot);
		MethodCode.Label ifNotNil = ctx.body.newLabel();
		ctx.body.ifnonnull(ifNotNil);
		ctx.body.aconst_null();
		MethodCode.Label gotoEnd1 = ctx.body.newLabel();
		ctx.body.goto_(gotoEnd1);
		ctx.body.labelBinding(ifNotNil);
		// binding = _envLookup(name, _fenv). A binding decides the answer on its own --
		// fmakunbound leaves a TOMBSTONE here (value cell null) that must SHADOW the
		// compiled registry probed below, or a retired name would answer t again. Only a
		// macro written since makes such a name fbound (%unbind-macro forgot the one it
		// had), so a program that writes them asks %operator-function there too.
		ctx.body.aload(tempSlot).getstatic(evalField(ctx, className, "_fenv"));
		ctx.body.invokestatic(envLookupRef(ctx, className)).dup();
		MethodCode.Label fenvMiss = ctx.body.newLabel();
		ctx.body.ifnull(fenvMiss);
		ctx.body.checkcast(ctx.objectArrayClass).iconst_1().aaload();
		MethodCode.Label tombstone = ctx.body.newLabel();
		ctx.body.ifnull(tombstone);
		JvmEmitHelper.compileTrue(ctx);
		MethodCode.Label gotoEnd2 = ctx.body.newLabel();
		ctx.body.goto_(gotoEnd2);
		ctx.body.labelBinding(tombstone);
		MethodCode.Label registryMiss = ctx.body.newLabel();
		MethodCode.Label gotoEnd4 = ctx.body.newLabel();
		if (operand != null && ctx.functions.containsKey(LispNames.UNBIND_MACRO_INTERNAL)) {
			ctx.body.goto_(registryMiss);
		}
		else {
			ctx.body.aconst_null();
			ctx.body.goto_(gotoEnd4);
		}
		ctx.body.labelBinding(fenvMiss);
		ctx.body.pop();
		// _lookup(name) != null -> t
		ctx.body.aload(tempSlot);
		MethodRefEntry lookupRef = ctx.cp.methodRef(ctx.cp.classEntry(className), "_lookup",
				"(Ljava/lang/Object;)[Ljava/lang/Object;");
		ctx.body.invokestatic(lookupRef);
		ctx.body.ifnull(registryMiss);
		JvmEmitHelper.compileTrue(ctx);
		MethodCode.Label gotoEnd3 = ctx.body.newLabel();
		ctx.body.goto_(gotoEnd3);
		ctx.body.labelBinding(registryMiss);
		if (operand != null) {
			JvmExprCompiler.compileExpr(OperatorFunctions.call(operand), ctx, className);
			MethodCode.Label noOperator = ctx.body.newLabel();
			ctx.body.ifnull(noOperator);
			JvmEmitHelper.compileTrue(ctx);
			ctx.body.goto_(gotoEnd3);
			ctx.body.labelBinding(noOperator);
		}
		ctx.body.aconst_null();
		ctx.body.labelBinding(gotoEnd1);
		ctx.body.labelBinding(gotoEnd2);
		ctx.body.labelBinding(gotoEnd3);
		ctx.body.labelBinding(gotoEnd4);
	}

	/**
	 * Emits the tombstone half of {@code fboundp} for a literal name: when {@code _fenv}
	 * holds a binding for it, the answer is decided here (t when the value cell is set,
	 * nil when {@code fmakunbound} cleared it) and the caller's folded constant is
	 * skipped. Returns the label the caller binds at the end of the fold.
	 */
	private static MethodCode.Label emitTombstoneGuard(String name, JvmLispCompiler.Ctx ctx, String className) {
		emitBinding(name, ctx, className);
		ctx.body.dup();
		MethodCode.Label noBinding = ctx.body.newLabel();
		ctx.body.ifnull(noBinding);
		ctx.body.checkcast(ctx.objectArrayClass).iconst_1().aaload();
		MethodCode.Label cleared = ctx.body.newLabel();
		ctx.body.ifnull(cleared);
		JvmEmitHelper.compileTrue(ctx);
		MethodCode.Label end = ctx.body.newLabel();
		ctx.body.goto_(end);
		ctx.body.labelBinding(cleared);
		ctx.body.aconst_null().goto_(end);
		ctx.body.labelBinding(noBinding);
		ctx.body.pop();
		// The caller's folded constant follows; both tombstone answers jump past it.
		return end;
	}

	/**
	 * fmakunbound: installs a TOMBSTONE binding (value cell {@code null}) for the name in
	 * the eval runtime's function namespace {@code _fenv}. That namespace is probed
	 * before the compiled-function registry, so every LATE-bound reference -- a computed
	 * {@code fboundp}, {@code #'name} through {@code eval}, {@code funcall} on the symbol
	 * -- sees the name undefined again, while a call site the compiler already bound
	 * directly (an {@code invokestatic} to the defun) keeps working: eager compilation
	 * cannot be undone. Returns the name, like CL.
	 */
	static void compileFmakunbound(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = requireArgs(cons, 1, LispNames.FMAKUNBOUND);
		LispCons computed = RuntimeFunctionNames.fmakunboundCall(cons,
				ctx.functions.containsKey(LispNames.FMAKUNBOUND_INTERNAL));
		if (computed != null) {
			// A name built at run time may be a (setf place) list.
			JvmExprCompiler.compileExpr(computed, ctx, className);
			return;
		}
		int nameSlot = compileArgToTemp(RuntimeFunctionNames.unboundMacroArgument(parts.get(1),
				ctx.functions.containsKey(LispNames.UNBIND_MACRO_INTERNAL)), ctx, className);
		ctx.body.aload(nameSlot).aconst_null();
		ctx.body.invokestatic(JvmFunctionNamespace.setRef(ctx.cp, ctx.cp.classEntry(className)));
		ctx.body.aload(nameSlot);
	}

	/**
	 * {@code (%set-symbol-function name value)} -- the write-side twin of
	 * {@code fmakunbound}'s tombstone: stores {@code value} into the name's {@code _fenv}
	 * binding (mutating an existing cell, else prepending a fresh binding), so every
	 * LATE-bound reference resolves to it -- and, for a name only ever defined this way,
	 * the injected forwarder defun's {@code %fenv-function} body. Leaves the value on the
	 * stack, the setf result.
	 */
	static void compileSetSymbolFunction(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = requireArgs(cons, 2, LispNames.SET_SYMBOL_FUNCTION_INTERNAL);
		// A name built at run time may be a (setf place) list: its writer's name.
		int nameSlot = compileArgToTemp(RuntimeFunctionNames.unboundMacroArgument(
				RuntimeFunctionNames.functionNameArgument(parts.get(1),
						ctx.functions.containsKey(LispNames.FUNCTION_NAME_INTERNAL)),
				ctx.functions.containsKey(LispNames.UNBIND_MACRO_INTERNAL)), ctx, className);
		int valueSlot = compileArgToTemp(parts.get(2), ctx, className);
		ctx.body.aload(nameSlot).aload(valueSlot);
		ctx.body.invokestatic(JvmFunctionNamespace.setRef(ctx.cp, ctx.cp.classEntry(className)));
		ctx.body.aload(valueSlot);
	}

	/**
	 * {@code (%restore-compiled-definition 'name...)}: what the top-level {@code defun}s
	 * of names with a cell leave behind them: the bindings writes made of them go, so the
	 * compiled definitions answer from here on. One read of {@code _fenv} while the
	 * program has written no name. Answers nil.
	 */
	static void compileRestoreCompiledDefinition(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		MethodCode.Label unwritten = ctx.body.newLabel();
		ctx.body.getstatic(evalField(ctx, className, "_fenv"));
		ctx.body.ifnull(unwritten);
		for (String name : RedefinedDefuns.restoredNames(cons)) {
			JvmEmitHelper.compileUnspelledLiteral(name, ctx);
			ctx.body.invokestatic(JvmFunctionNamespace.restoreRef(ctx.cp, ctx.cp.classEntry(className)));
		}
		ctx.body.labelBinding(unwritten);
		ctx.body.aconst_null();
	}

	/**
	 * {@code (%setf-function-symbol place)}: the symbol the {@code (setf place)} function
	 * is stored under, {@code "%setf-".concat(place)} -- a symbol is its spelling, a
	 * {@code String}, and the namespace and registry lookups compare spellings.
	 */
	static void compileSetfFunctionSymbol(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = requireArgs(cons, 1, LispNames.SETF_FUNCTION_SYMBOL_INTERNAL);
		JvmEmitHelper.compileStringLiteral(ClosRegistry.SETF_FUNCTION_PREFIX, ctx);
		JvmExprCompiler.compileExpr(parts.get(1), ctx, className);
		ctx.body.checkcast(ctx.stringClass);
		ctx.body.invokevirtual(JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;"));
		// A place built at run time may hold the other number of colons.
		if (ctx.linked || ctx.functions.keySet()
			.stream()
			.anyMatch(name -> DesignatorSpellings.placeTakesOther(name, ctx.nameAsGiven))) {
			ctx.body
				.invokestatic(ctx.sharedHelpers.computeIfAbsent(JvmEvalRuntimeBuilder.OWN_SPELLING_NAME, name -> ctx.cp
					.methodRef(ctx.cp.classEntry(className), name, JvmEvalRuntimeBuilder.OWN_SPELLING_DESC)));
		}
	}

	/**
	 * {@code (%undefined-setf-function place)}: throws what a call of the undefined
	 * {@code (setf place)} function throws -- the {@code (SETF place)} text, from which
	 * the landing pad reads the list back as the condition's name
	 * ({@link JvmFunctionFormCompiler#emitUndefinedFunctionThrow(String, JvmLispCompiler.Ctx)}).
	 */
	static void compileUndefinedSetfFunction(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = requireArgs(cons, 1, LispNames.UNDEFINED_SETF_FUNCTION_INTERNAL);
		int placeSlot = compileArgToTemp(parts.get(1), ctx, className);
		ClassEntry runtimeEx = ctx.cp.classEntry("java/lang/RuntimeException");
		MethodRefEntry concat = JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		ctx.body.new_(runtimeEx).dup();
		JvmEmitHelper.compileStringLiteral(
				ClosRegistry.UNDEFINED_FUNCTION_MESSAGE_PREFIX + ClosRegistry.SETF_FUNCTION_NAME_OPEN, ctx);
		MethodCode.Label named = ctx.body.newLabel();
		ctx.body.aload(placeSlot).ifnonnull(named);
		JvmEmitHelper.compileStringLiteral("NIL", ctx);
		ctx.body.astore(placeSlot);
		ctx.body.labelBinding(named);
		ctx.body.aload(placeSlot).checkcast(ctx.stringClass).invokevirtual(concat);
		JvmEmitHelper.compileStringLiteral(")" + ClosRegistry.UNDEFINED_FUNCTION_MESSAGE_SUFFIX, ctx);
		ctx.body.invokevirtual(concat);
		ctx.body.invokespecial(ctx.cp.methodRef(runtimeEx, "<init>", "(Ljava/lang/String;)V")).athrow();
	}

	/**
	 * {@code (set name value)} -- store {@code value} into the global variable
	 * {@code name} names, creating the binding when the name is unbound: the
	 * computed-name counterpart of {@code setq}, and what a run-time evaluator defines
	 * and assigns program globals through. Lowered by
	 * {@link LispMacroExpander#expandSetForCompile}: {@link #compileSetMirror} checks the
	 * name and writes the eval mirror, and a name with a compiled backing store writes
	 * that static field ({@link #compileGlobalStoreSet}, so compiled reads see the store)
	 * through the shared {@code %set-global} dispatch over the globals, or the same
	 * dispatch inline when the program lacks it. Like {@code setq}, the store assigns an
	 * already-active dynamic binding of a special. Forces {@code usesEval} in
	 * {@link JvmLispCompiler} like the rest of the symbol API.
	 */
	static void compileSet(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = cons.toList();
		if (parts.size() != 3) {
			throw new IllegalArgumentException(LispNames.SET + " expects 2 arguments, got " + (parts.size() - 1));
		}
		JvmExprCompiler.compileExpr(LispMacroExpander.expandSetForCompile(cons, ctx.globals, ctx.specialVars,
				ctx.functions.containsKey(LispNames.SET_GLOBAL_RUNTIME)), ctx, className);
	}

	/**
	 * {@code (makunbound name)}: the marker stored into a read-checked global, the name
	 * taken out of the eval mirror
	 * ({@link LispMacroExpander#expandMakunboundForCompile}).
	 */
	static void compileMakunbound(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<String> targets = new java.util.ArrayList<>();
		if (ctx.unboundMarker != null) {
			for (String name : ctx.unboundMarker.globals()) {
				if (ctx.globalFields.containsKey(name)) {
					targets.add(name);
				}
			}
		}
		JvmExprCompiler.compileExpr(
				LispMacroExpander.expandMakunboundForCompile(cons, targets, ctx.specialVars, ctx.evalStoreRef != null),
				ctx, className);
	}

	/**
	 * {@code (%set-mirror name value)} -- the checked half of {@code set}: constants
	 * (nil, t and keywords, by value or by computed name) and non-symbols signal;
	 * otherwise the eval mirror is written through {@code _store}, which creates the
	 * binding when the name has none -- so {@code symbol-value} and {@code eval} see the
	 * store wherever it lands. Answers the stored value.
	 */
	static void compileSetMirror(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = cons.toList();
		int nameSlot = compileArgToTemp(parts.get(1), ctx, className);
		int valueSlot = compileArgToTemp(parts.get(2), ctx, className);
		// null (nil) -> throw
		ctx.body.aload(nameSlot);
		MethodCode.Label notNil = ctx.body.newLabel();
		ctx.body.ifnonnull(notNil);
		emitSetConstantThrow("NIL", ctx);
		ctx.body.labelBinding(notNil);
		// not a String (symbols are bare Strings, strings carry their quotes) -> throw
		ctx.body.aload(nameSlot).instanceOf(ctx.stringClass);
		MethodCode.Label isString = ctx.body.newLabel();
		ctx.body.ifne(isString);
		emitSetTypeThrow(nameSlot, ctx);
		ctx.body.labelBinding(isString);
		// T, NIL by computed name and keywords are constants -> throw.
		emitSetConstantNameThrow(nameSlot, "T", ctx);
		emitSetConstantNameThrow(nameSlot, "NIL", ctx);
		ctx.body.aload(nameSlot).checkcast(ctx.stringClass).iconst_0();
		ctx.body.invokevirtual(ctx.stringCharAt);
		JvmEmitHelper.emitIntConst(ctx, ':');
		MethodCode.Label notKeyword = ctx.body.newLabel();
		ctx.body.if_icmpne(notKeyword);
		emitSetConstantNameThrowDynamic(nameSlot, ctx);
		ctx.body.labelBinding(notKeyword);
		if (ctx.functions.containsKey(LispNames.EVAL_DEFINE_SYMBOL_MACRO)) {
			emitBindGenv(nameSlot, ctx, className);
		}
		// the mirror: _store creates the binding when the name has none, and answers
		// the stored value
		ctx.body.aload(nameSlot).aload(valueSlot).aconst_null();
		ctx.body.invokestatic(java.util.Objects.requireNonNull(ctx.evalStoreRef));
	}

	/**
	 * {@code (%global-store-set NAME value)} -- the store of the literal global
	 * {@code NAME} that {@code setq} makes from a body where it is not lexical: a
	 * dynamically-bound special writes this thread's active {@code _d$} cell and falls to
	 * the {@code _g$} default only when none is active, any other global is a plain
	 * {@code putstatic} ({@link JvmSetqCompiler#emitGlobalStore}); answers the value.
	 */
	static void compileGlobalStoreSet(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = cons.toList();
		String name = ((LispSymbol) parts.get(1)).name();
		if (!ctx.globalFields.containsKey(name)) {
			throw new IllegalStateException("global " + name + " has no backing field for " + LispNames.SET);
		}
		JvmExprCompiler.compileExpr(parts.get(2), ctx, className);
		JvmSetqCompiler.emitGlobalStore(name, ctx);
	}

	/**
	 * {@code (%symbol-is x 'NAME)} as a raw int truth value: {@code "NAME".equals(x)} --
	 * a symbol is a bare String, so this is {@code equal} against the symbol without the
	 * structural walk. The name is not a designator the program spelled.
	 */
	static void emitSymbolIsTest(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = cons.toList();
		ctx.testedNames.add(symbolIsName(cons));
		JvmEmitHelper.compileUnspelledLiteral(symbolIsName(cons), ctx);
		JvmExprCompiler.compileExpr(parts.get(1), ctx, className);
		ctx.body.invokevirtual(ctx.objectEquals);
	}

	/** {@code (%symbol-is x 'NAME)} as a Lisp boolean. */
	static void compileSymbolIs(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		emitSymbolIsTest(cons, ctx, className);
		JvmEmitHelper.emitBoolFromInt(ctx);
	}

	/** Whether {@code test} is a {@code (%symbol-is x 'NAME)} form. */
	static boolean isSymbolIs(LispVal test) {
		return test instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.SYMBOL_IS.equals(head.name());
	}

	private static String symbolIsName(LispCons cons) {
		LispCons quoted = (LispCons) cons.toList().get(2);
		return ((LispSymbol) ((LispCons) quoted.cdr()).car()).name();
	}

	// throw new RuntimeException("SET cannot set " + constant)
	private static void emitSetConstantThrow(String constant, JvmLispCompiler.Ctx ctx) {
		ClassEntry runtimeEx = ctx.cp.classEntry("java/lang/RuntimeException");
		MethodRefEntry ctor = ctx.cp.methodRef(runtimeEx, "<init>", "(Ljava/lang/String;)V");
		ctx.body.new_(runtimeEx).dup();
		JvmEmitHelper.compileStringLiteral(LispNames.SET + " cannot set " + constant, ctx);
		ctx.body.invokespecial(ctor).athrow();
	}

	// throw new RuntimeException("SET cannot set " + name) for a computed constant name
	private static void emitSetConstantNameThrow(int nameSlot, String constant, JvmLispCompiler.Ctx ctx) {
		JvmEmitHelper.compileStringLiteral(constant, ctx);
		ctx.body.aload(nameSlot).invokevirtual(ctx.objectEquals);
		MethodCode.Label keep = ctx.body.newLabel();
		ctx.body.ifeq(keep);
		emitSetConstantThrow(constant, ctx);
		ctx.body.labelBinding(keep);
	}

	// throw new RuntimeException("SET cannot set " + name) for a keyword (the name is
	// on the stack as a String here)
	private static void emitSetConstantNameThrowDynamic(int nameSlot, JvmLispCompiler.Ctx ctx) {
		ClassEntry runtimeEx = ctx.cp.classEntry("java/lang/RuntimeException");
		MethodRefEntry ctor = ctx.cp.methodRef(runtimeEx, "<init>", "(Ljava/lang/String;)V");
		MethodRefEntry concat = ctx.cp.methodRef(ctx.stringClass, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		ctx.body.new_(runtimeEx).dup();
		JvmEmitHelper.compileStringLiteral(LispNames.SET + " cannot set ", ctx);
		ctx.body.aload(nameSlot).checkcast(ctx.stringClass).invokevirtual(concat);
		ctx.body.invokespecial(ctor).athrow();
	}

	// throw new RuntimeException("SET expects a symbol, got " + value)
	private static void emitSetTypeThrow(int nameSlot, JvmLispCompiler.Ctx ctx) {
		ClassEntry runtimeEx = ctx.cp.classEntry("java/lang/RuntimeException");
		MethodRefEntry ctor = ctx.cp.methodRef(runtimeEx, "<init>", "(Ljava/lang/String;)V");
		MethodRefEntry valueOf = ctx.cp.methodRef(ctx.stringClass, "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;");
		MethodRefEntry concat = ctx.cp.methodRef(ctx.stringClass, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		ctx.body.new_(runtimeEx).dup();
		JvmEmitHelper.compileStringLiteral(LispNames.SET + " expects a symbol, got ", ctx);
		ctx.body.aload(nameSlot).invokestatic(valueOf).invokevirtual(concat);
		ctx.body.invokespecial(ctor).athrow();
	}

	/**
	 * {@code (%fenv-function name)} -- the name's {@code _fenv} binding value, or
	 * {@code throw new RuntimeException("The function X is undefined")} when no binding
	 * exists or {@code fmakunbound} cleared it (same text and catchability as the funcall
	 * dispatchers' miss arm). The compiled-function registry is deliberately NOT probed:
	 * the caller is the forwarder defun registered under the very name.
	 */
	static void compileFenvFunction(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> parts = requireArgs(cons, 1, LispNames.FENV_FUNCTION_INTERNAL);
		if (!(parts.get(1) instanceof LispCons quoteForm && quoteForm.car() instanceof LispSymbol op
				&& LispNames.QUOTE.equals(op.name()) && ((LispCons) quoteForm.cdr()).car() instanceof LispSymbol sym)) {
			throw new UnsupportedOperationException(LispNames.FENV_FUNCTION_INTERNAL + " expects a quoted name");
		}
		compileFenvFunction(sym.name(), ctx, className);
	}

	/**
	 * The {@code _fenv} binding value of {@code name}, or the undefined-function the
	 * funcall dispatchers' miss arm throws: {@code (%fenv-function 'name)}, and
	 * {@code #'name} of a symbol-function forwarder's name.
	 */
	static void compileFenvFunction(String name, JvmLispCompiler.Ctx ctx, String className) {
		emitBinding(name, ctx, className);
		ctx.body.dup();
		MethodCode.Label noBinding = ctx.body.newLabel();
		ctx.body.ifnull(noBinding);
		ctx.body.checkcast(ctx.objectArrayClass).iconst_1().aaload().dup();
		MethodCode.Label cleared = ctx.body.newLabel();
		ctx.body.ifnull(cleared);
		MethodCode.Label end = ctx.body.newLabel();
		ctx.body.goto_(end);
		ctx.body.labelBinding(noBinding);
		ctx.body.labelBinding(cleared);
		ctx.body.pop();
		// The name is known here, so a (setf place) writer's is reported as the list.
		JvmFunctionFormCompiler.emitUndefinedFunctionThrow(name, ctx);
		ctx.body.labelBinding(end);
	}

	/**
	 * Pushes the name's {@code _fenv} binding, or null: its cell's read where it has one
	 * ({@code Ctx.namespaceCells}), else the alist's walk.
	 */
	private static void emitBinding(String name, JvmLispCompiler.Ctx ctx, String className) {
		FieldRefEntry cell = ctx.namespaceCells.get(name);
		if (cell != null) {
			ctx.body.getstatic(cell);
			return;
		}
		JvmExprCompiler.compileExpr(
				new LispCons(ReaderSymbols.QUOTE, new LispCons(new LispSymbol(name), am.ik.rontolisp.LispNil.INSTANCE)),
				ctx, className);
		ctx.body.getstatic(evalField(ctx, className, "_fenv"));
		ctx.body.invokestatic(envLookupRef(ctx, className));
	}

	private static List<LispVal> requireArgs(LispCons cons, int count, String name) {
		List<LispVal> parts = cons.toList();
		if (parts.size() != count + 1) {
			throw new UnsupportedOperationException(
					name + " expects " + count + " argument" + (count == 1 ? "" : "s") + ", got " + (parts.size() - 1));
		}
		return parts;
	}

	private static int compileArgToTemp(LispVal arg, JvmLispCompiler.Ctx ctx, String className) {
		JvmExprCompiler.compileExpr(arg, ctx, className);
		int tempSlot = ctx.allocTemp();
		ctx.body.astore(tempSlot);
		return tempSlot;
	}

	/**
	 * Emits a check for the self-bound symbols {@code t} and keywords. Control falls
	 * through into the caller's "self-bound" code when the value is {@code t} or a
	 * keyword; the caller binds the returned label at the "not self-bound" continuation.
	 */
	private static MethodCode.Label emitSelfBoundCheck(int tempSlot, JvmLispCompiler.Ctx ctx) {
		// "T".equals(value) -> self-bound
		JvmEmitHelper.compileStringLiteral("T", ctx);
		ctx.body.aload(tempSlot).invokevirtual(ctx.objectEquals);
		MethodCode.Label isT = ctx.body.newLabel();
		ctx.body.ifne(isT);
		// keyword: a String whose first char is ':'
		MethodCode.Label notSelfBound = ctx.body.newLabel();
		ctx.body.aload(tempSlot).instanceOf(ctx.stringClass).ifeq(notSelfBound);
		ctx.body.aload(tempSlot).checkcast(ctx.stringClass).iconst_0();
		ctx.body.invokevirtual(ctx.stringCharAt);
		JvmEmitHelper.emitIntConst(ctx, ':');
		ctx.body.if_icmpne(notSelfBound);
		// keyword falls through, t jumps here: both land in the self-bound code
		ctx.body.labelBinding(isT);
		return notSelfBound;
	}

	/**
	 * Binds a name the mirror has no binding of: {@code _store} takes such a name for the
	 * symbol macro it is, whose place may be the value cell {@code set} writes
	 * ({@code (define-symbol-macro name (symbol-value 'name))}).
	 */
	private static void emitBindGenv(int nameSlot, JvmLispCompiler.Ctx ctx, String className) {
		MethodCode.Label bound = ctx.body.newLabel();
		emitGenvLookup(nameSlot, ctx, className);
		ctx.body.ifnonnull(bound);
		ctx.body.iconst_2().anewarray(ctx.objectClass).dup().iconst_0();
		ctx.body.iconst_2().anewarray(ctx.objectClass).dup().iconst_0().aload(nameSlot).aastore();
		ctx.body.aastore().dup().iconst_1().getstatic(evalField(ctx, className, "_genv")).aastore();
		ctx.body.putstatic(evalField(ctx, className, "_genv"));
		ctx.body.labelBinding(bound);
	}

	private static void emitGenvLookup(int tempSlot, JvmLispCompiler.Ctx ctx, String className) {
		ctx.body.aload(tempSlot).getstatic(evalField(ctx, className, "_genv"));
		ctx.body.invokestatic(envLookupRef(ctx, className));
	}

	// throw new RuntimeException("The variable " + name + " is unbound"): the landing
	// pad recovers the class and the name from the text (JvmHandlerCaseCompiler).
	private static void emitUnboundThrow(int tempSlot, JvmLispCompiler.Ctx ctx) {
		ClassEntry runtimeEx = ctx.cp.classEntry("java/lang/RuntimeException");
		MethodRefEntry ctor = ctx.cp.methodRef(runtimeEx, "<init>", "(Ljava/lang/String;)V");
		MethodRefEntry valueOf = ctx.cp.methodRef(ctx.stringClass, "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;");
		MethodRefEntry concat = JvmEmitHelper.stringMethod(ctx, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		ctx.body.new_(runtimeEx).dup();
		JvmEmitHelper.compileStringLiteral(ClosRegistry.UNBOUND_VARIABLE_MESSAGE_PREFIX, ctx);
		ctx.body.aload(tempSlot).invokestatic(valueOf).invokevirtual(concat);
		JvmEmitHelper.compileStringLiteral(ClosRegistry.UNBOUND_VARIABLE_MESSAGE_SUFFIX, ctx);
		ctx.body.invokevirtual(concat).invokespecial(ctor).athrow();
	}

	/** Strips the surrounding quotes: {@code s.substring(1, s.length() - 1)}. */
	private static void emitStripQuotes(JvmLispCompiler.Ctx ctx) {
		MethodRefEntry length = JvmEmitHelper.stringMethod(ctx, "length", "()I");
		MethodRefEntry substring = JvmEmitHelper.stringMethod(ctx, "substring", "(II)Ljava/lang/String;");
		ctx.body.checkcast(ctx.stringClass).dup().invokevirtual(length);
		ctx.body.iconst_1().isub().iconst_1().swap().invokevirtual(substring);
	}

	private static FieldRefEntry evalField(JvmLispCompiler.Ctx ctx, String className, String name) {
		return ctx.cp.fieldRef(ctx.cp.classEntry(className), name, "Ljava/lang/Object;");
	}

	private static MethodRefEntry envLookupRef(JvmLispCompiler.Ctx ctx, String className) {
		return ctx.cp.methodRef(ctx.cp.classEntry(className), "_envLookup",
				"(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;");
	}

}
