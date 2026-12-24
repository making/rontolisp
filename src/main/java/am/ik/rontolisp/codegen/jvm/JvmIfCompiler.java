package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.Opcode;
import java.util.List;

import am.ik.jvm.MethodCode;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.LispMacroExpander;
import org.jspecify.annotations.Nullable;

/**
 * Compiles the {@code if} special form.
 */
final class JvmIfCompiler {

	private JvmIfCompiler() {
	}

	static void compile(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		am.ik.rontolisp.compiler.NameDispatch dispatch = JvmNameDispatchCompiler.match(cons);
		if (dispatch != null) {
			// A name dispatch: a search over the names' hashes instead of an equals per
			// level.
			JvmNameDispatchCompiler.compile(cons, dispatch, ctx, className);
			return;
		}
		List<LispVal> parts = cons.toList();
		if (JvmExprCompiler.isSuppliedP(parts.get(1))) {
			// A physical optional's prologue, (if (%supplied-p p) p default): one
			// reference comparison against the UNSUPPLIED marker, no boxed t/nil.
			compileSuppliedPTest((LispCons) parts.get(1), parts, ctx, className);
			return;
		}
		MethodCode.Label elseStart = ctx.body.newLabel();
		branchUnless(parts.get(1), elseStart, ctx, className);
		MethodCode.Label end = ctx.body.newLabel();
		// The trampoline's tail mark: whichever arm this if's value comes from carries
		// the mark when the if itself does, so a value tail in the arm still bounces
		// (JvmTailBounce); restored afterwards for the enclosing walk.
		LispVal savedMark = ctx.tailMark;
		LispVal savedExit = ctx.exitMark;
		boolean tail = savedMark == cons;
		boolean exits = JvmReturnCompiler.onExitChain(cons, ctx);
		ctx.tailMark = tail ? parts.get(2) : null;
		ctx.exitMark = exits ? parts.get(2) : null;
		JvmExprCompiler.compileExpr(parts.get(2), ctx, className);
		ctx.body.goto_(end);
		ctx.body.labelBinding(elseStart);
		if (parts.size() > 3) {
			ctx.tailMark = tail ? parts.get(3) : null;
			ctx.exitMark = exits ? parts.get(3) : null;
			JvmExprCompiler.compileExpr(parts.get(3), ctx, className);
		}
		else {
			ctx.body.aconst_null();
		}
		ctx.tailMark = savedMark;
		ctx.exitMark = savedExit;
		ctx.body.labelBinding(end);
	}

	/**
	 * Compiles {@code test} as a branch: control falls through when it is true and goes
	 * to {@code whenFalse} when it is nil. A {@code null}/{@code not}, an {@code and}, an
	 * {@code or} or an {@code if} in this position branches on its operands' own tests,
	 * so no t/nil is pushed only to be tested again (.kb/jvm-method-size-limits.md, "The
	 * start-up's idioms").
	 * @param test the test form
	 * @param whenFalse where control goes when the test is nil
	 * @param ctx the compilation context
	 * @param className the class being generated
	 */
	static void branchUnless(LispVal test, MethodCode.Label whenFalse, JvmLispCompiler.Ctx ctx, String className) {
		branch(test, false, whenFalse, ctx, className);
	}

	// Control goes to TARGET when the test's truth is JUMP_WHEN and falls through
	// otherwise.
	private static void branch(LispVal test, boolean jumpWhen, MethodCode.Label target, JvmLispCompiler.Ctx ctx,
			String className) {
		if (test instanceof LispCons typeTest && typeTest.car() instanceof LispSymbol head
				&& LispNames.ARRAY_TYPE_P_INTERNAL.equals(head.name())) {
			branch(LispMacroExpander.expandArrayTypeP(typeTest), jumpWhen, target, ctx, className);
			return;
		}
		String logical = logicalHead(test, ctx);
		if (logical == null) {
			branchOnValue(test, jumpWhen, target, ctx, className);
			return;
		}
		LispCons cons = (LispCons) test;
		List<LispVal> parts = cons.toList();
		// What compileCons enters for a form it compiles: its operator, its source site
		// and its provenance.
		@Nullable String outerOperator = ctx.operator;
		ctx.operator = logical;
		int site = ctx.enterSite(cons);
		LispCons enclosing = SourceProvenance.enterForm(cons);
		// No operand here is in tail position or on an exit chain.
		LispVal savedMark = ctx.tailMark;
		LispVal savedExit = ctx.exitMark;
		ctx.tailMark = null;
		ctx.exitMark = null;
		try {
			switch (logical) {
				case LispNames.NULL, LispNames.NOT -> branch(parts.get(1), !jumpWhen, target, ctx, className);
				case LispNames.AND ->
					branchAll(parts.subList(1, parts.size()), false, jumpWhen, target, ctx, className);
				case LispNames.OR -> branchAll(parts.subList(1, parts.size()), true, jumpWhen, target, ctx, className);
				default -> {
					LispVal otherwise = parts.size() > 3 ? parts.get(3) : LispNil.INSTANCE;
					if (otherwise instanceof LispNil) {
						// (if c a) is (and c a).
						branchAll(parts.subList(1, 3), false, jumpWhen, target, ctx, className);
					}
					else {
						MethodCode.Label elseStart = ctx.body.newLabel();
						MethodCode.Label end = ctx.body.newLabel();
						branch(parts.get(1), false, elseStart, ctx, className);
						branch(parts.get(2), jumpWhen, target, ctx, className);
						ctx.body.goto_(end);
						ctx.body.labelBinding(elseStart);
						branch(otherwise, jumpWhen, target, ctx, className);
						ctx.body.labelBinding(end);
					}
				}
			}
		}
		catch (RuntimeException ex) {
			throw SourceProvenance.noteFailure(cons, ex);
		}
		finally {
			ctx.tailMark = savedMark;
			ctx.exitMark = savedExit;
			SourceProvenance.leaveForm(enclosing);
			ctx.leaveSite(site);
			ctx.operator = outerOperator;
		}
	}

	// The operands of an AND (DECIDES_ON false: the first nil one decides) or an OR
	// (DECIDES_ON true): each but the last branches past the rest when it decides, the
	// last as the whole form.
	private static void branchAll(List<LispVal> operands, boolean decidesOn, boolean jumpWhen, MethodCode.Label target,
			JvmLispCompiler.Ctx ctx, String className) {
		int last = operands.size() - 1;
		MethodCode.Label decided = decidesOn == jumpWhen || last == 0 ? target : ctx.body.newLabel();
		for (int i = 0; i < last; i++) {
			branch(operands.get(i), decidesOn, decided, ctx, className);
		}
		branch(operands.get(last), jumpWhen, target, ctx, className);
		if (decided != target) {
			ctx.body.labelBinding(decided);
		}
	}

	/**
	 * {@return the head of a form {@link #branch} walks into} {@code null} or {@code not}
	 * of one operand, {@code and} or {@code or} of one or more, an {@code if} of two or
	 * three; else null, for a form whose value is tested. A program's own definition of
	 * {@code null} or {@code not} keeps the operator's compilation, whose warning it
	 * reports (ClRedefinitionWarnings).
	 */
	private static @Nullable String logicalHead(LispVal test, JvmLispCompiler.Ctx ctx) {
		if (!(test instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head) || !cons.isProperList()) {
			return null;
		}
		int size = cons.toList().size();
		return switch (head.name()) {
			case LispNames.NULL, LispNames.NOT ->
				size == 2 && !ctx.userDefunNames.contains(head.name()) ? head.name() : null;
			case LispNames.AND, LispNames.OR -> size >= 2 ? head.name() : null;
			case LispNames.IF -> (size == 3 || size == 4) && JvmNameDispatchCompiler.match(cons) == null
					&& !JvmExprCompiler.isSuppliedP(cons.toList().get(1)) ? head.name() : null;
			default -> null;
		};
	}

	// A test whose value is tested: a name dispatch's symbol test and a fusable
	// comparison as a raw int (.kb/jvm-int-fusion.md), anything else boxed.
	private static void branchOnValue(LispVal test, boolean jumpWhen, MethodCode.Label target, JvmLispCompiler.Ctx ctx,
			String className) {
		boolean raw;
		if (JvmSymbolApiCompiler.isSymbolIs(test)) {
			JvmSymbolApiCompiler.emitSymbolIsTest((LispCons) test, ctx, className);
			raw = true;
		}
		else if (JvmExprCompiler.tryCompileFusedCondition(test, ctx, className)) {
			raw = true;
		}
		else {
			JvmExprCompiler.compileExpr(test, ctx, className);
			raw = false;
		}
		Opcode opcode = raw ? (jumpWhen ? Opcode.IFNE : Opcode.IFEQ) : (jumpWhen ? Opcode.IFNONNULL : Opcode.IFNULL);
		ctx.body.branch(opcode, target);
	}

	// (if (%supplied-p p) then else): the comparison branches to THEN when the parameter
	// holds an argument and falls through to ELSE on the marker.
	private static void compileSuppliedPTest(LispCons test, List<LispVal> parts, JvmLispCompiler.Ctx ctx,
			String className) {
		MethodCode.Label supplied = ctx.body.newLabel();
		JvmExprCompiler.compileSuppliedPTest(test, ctx, className, supplied);
		if (parts.size() > 3) {
			JvmExprCompiler.compileExpr(parts.get(3), ctx, className);
		}
		else {
			ctx.body.aconst_null();
		}
		MethodCode.Label gotoEndPos = ctx.body.newLabel();
		ctx.body.goto_(gotoEndPos);
		ctx.body.labelBinding(supplied);
		JvmExprCompiler.compileExpr(parts.get(2), ctx, className);
		ctx.body.labelBinding(gotoEndPos);
	}

}
