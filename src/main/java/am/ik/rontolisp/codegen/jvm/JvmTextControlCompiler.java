package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MethodRefEntry;

import am.ik.jvm.ConstantPool;
import am.ik.jvm.MethodCode;
import am.ik.rontolisp.LispCons;

/**
 * Compiles {@code (%text-control text)} and its inverse {@code (%control-text control)}:
 * a string with every {@code ~} doubled (undoubled), anything else unchanged -- the
 * interpreter's {@code ClosRegistry.textControl}/{@code controlText} -- and
 * {@code (%datum-text datum)}, its {@code datumText}. Each lives in one per-class helper
 * ({@link JvmEmitHelper#emitSharedCall}), since every condition a landing pad synthesizes
 * stores its message through the first.
 */
final class JvmTextControlCompiler {

	private JvmTextControlCompiler() {
	}

	static void compile(LispCons cons, JvmLispCompiler.Ctx ctx, String className, boolean undo) {
		JvmExprCompiler.compileExpr(cons.toList().get(1), ctx, className);
		JvmEmitHelper.emitSharedCall(ctx, className, undo ? "_ctlText" : "_textCtl", 1,
				helper -> emitBody(helper, className, undo));
	}

	static void compileDatumText(LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		JvmExprCompiler.compileExpr(cons.toList().get(1), ctx, className);
		JvmEmitHelper.emitSharedCall(ctx, className, "_datumText", 1, helper -> emitDatumText(helper, className));
	}

	/**
	 * The helper's body over its parameter (slot 0): a mutable character vector is
	 * normalized first, a {@code String} answers its {@code replace}, anything else
	 * itself. A quote-framed string's framing quotes are not tildes, so the replace
	 * leaves them alone.
	 */
	private static void emitBody(JvmLispCompiler.Ctx ctx, String className, boolean undo) {
		ctx.body.aload(0);
		JvmArrayCompiler.emitStrvNormalize(ctx, className);
		ctx.body.astore(0).aload(0).instanceOf(ctx.stringClass);
		MethodCode.Label notString = ctx.body.newLabel();
		ctx.body.ifeq(notString);
		ctx.body.aload(0).checkcast(ctx.stringClass);
		JvmEmitHelper.compileUnspelledLiteral(undo ? "~~" : "~", ctx);
		JvmEmitHelper.compileUnspelledLiteral(undo ? "~" : "~~", ctx);
		ctx.body.invokevirtual(JvmEmitHelper.stringMethod(ctx, "replace",
				"(Ljava/lang/CharSequence;Ljava/lang/CharSequence;)Ljava/lang/String;"));
		ctx.body.areturn();
		ctx.body.labelBinding(notString);
		ctx.body.aload(0);
	}

	/**
	 * {@code ClosRegistry.datumText} over the parameter's framed string: the opening
	 * quote is the first character written, and the closing one ends the scan of a
	 * directive, so no index is checked.
	 */
	private static void emitDatumText(JvmLispCompiler.Ctx ctx, String className) {
		ConstantPool cp = ctx.cp;
		MethodCode c = ctx.body;
		ClassEntry builder = cp.classEntry("java/lang/StringBuilder");
		MethodRefEntry charAt = JvmEmitHelper.stringMethod(ctx, "charAt", "(I)C");
		MethodRefEntry written = cp.methodRef(builder, "length", "()I");
		int string = 1, text = 2, i = 3, ch = 4, count = 5, indent = 6;
		ctx.maxLocals = Math.max(ctx.maxLocals, indent + 1);
		MethodCode.Label next = c.newLabel();
		MethodCode.Label notBlank = c.newLabel();
		MethodCode.Label blank = c.newLabel();
		MethodCode.Label prefix = c.newLabel();
		MethodCode.Label directive = c.newLabel();
		MethodCode.Label inLine = c.newLabel();
		MethodCode.Label keepsNewline = c.newLabel();
		MethodCode.Label freshLine = c.newLabel();
		MethodCode.Label atLineStart = c.newLabel();
		MethodCode.Label newline = c.newLabel();
		MethodCode.Label page = c.newLabel();
		MethodCode.Label emit = c.newLabel();
		MethodCode.Label written1 = c.newLabel();
		MethodCode.Label counted = c.newLabel();
		MethodCode.Label itself = c.newLabel();
		c.aload(0);
		JvmArrayCompiler.emitStrvNormalize(ctx, className);
		c.astore(0).aload(0).instanceOf(ctx.stringClass).ifeq(itself);
		c.aload(0).checkcast(ctx.stringClass).astore(string);
		c.aload(string);
		JvmEmitHelper.compileUnspelledLiteral("\"", ctx);
		c.invokevirtual(JvmEmitHelper.stringMethod(ctx, "startsWith", "(Ljava/lang/String;)Z")).ifeq(itself);
		c.new_(builder).dup().invokespecial(cp.methodRef(builder, "<init>", "()V")).astore(text);
		c.iconst_0().istore(i).iconst_0().istore(indent);
		// a character, and none of it where a ~ that ended the line before swallows it
		c.labelBinding(next);
		c.aload(string).iload(i).invokevirtual(charAt).istore(ch).iinc(i, 1);
		c.iconst_1().istore(count);
		c.iload(indent).ifeq(notBlank);
		c.iload(ch).loadConstant(' ').if_icmpeq(blank);
		c.iload(ch).loadConstant('\t').if_icmpeq(blank);
		c.iconst_0().istore(indent).goto_(notBlank);
		c.labelBinding(blank);
		c.iconst_0().istore(count);
		c.labelBinding(notBlank);
		c.iload(ch).loadConstant('~').if_icmpne(emit);
		// the count or the modifier, as its distance from 0
		c.aload(string).iload(i).invokevirtual(charAt).istore(ch).iinc(i, 1);
		c.iload(ch).loadConstant('1').if_icmplt(directive);
		c.iload(ch).loadConstant(':').if_icmple(prefix);
		c.iload(ch).loadConstant('@').if_icmpne(directive);
		c.labelBinding(prefix);
		c.iload(ch).loadConstant('0').isub().istore(count);
		c.aload(string).iload(i).invokevirtual(charAt).istore(ch).iinc(i, 1);
		c.labelBinding(directive);
		c.iload(ch).loadConstant('\n').if_icmpne(inLine);
		c.iload(count).loadConstant(':' - '0').isub().istore(indent);
		c.iload(count).loadConstant('@' - '0').if_icmpeq(keepsNewline);
		c.iconst_0().istore(count).goto_(emit);
		c.labelBinding(keepsNewline);
		c.iconst_1().istore(count).goto_(emit);
		c.labelBinding(inLine);
		c.iload(count).loadConstant(9).if_icmpgt(itself);
		c.iload(ch).loadConstant('%').if_icmpeq(newline);
		c.iload(ch).loadConstant('&').if_icmpeq(freshLine);
		c.iload(ch).loadConstant('|').if_icmpeq(page);
		c.iload(ch).loadConstant('~').if_icmpeq(emit);
		c.goto_(itself);
		c.labelBinding(freshLine);
		c.aload(text).invokevirtual(written).iconst_1().if_icmpeq(atLineStart);
		c.aload(text).aload(text).invokevirtual(written).iconst_1().isub();
		c.invokevirtual(cp.methodRef(builder, "charAt", "(I)C")).loadConstant('\n').if_icmpne(newline);
		c.labelBinding(atLineStart);
		c.iinc(count, -1);
		c.labelBinding(newline);
		c.loadConstant('\n').istore(ch).goto_(emit);
		c.labelBinding(page);
		c.loadConstant('\f').istore(ch);
		c.labelBinding(emit);
		c.goto_(counted);
		c.labelBinding(written1);
		c.aload(text).iload(ch).invokevirtual(cp.methodRef(builder, "append", "(C)Ljava/lang/StringBuilder;")).pop();
		c.iinc(count, -1);
		c.labelBinding(counted);
		c.iload(count).ifgt(written1);
		c.iload(i).aload(string).invokevirtual(JvmEmitHelper.stringMethod(ctx, "length", "()I")).if_icmplt(next);
		c.aload(text).invokevirtual(cp.methodRef(builder, "toString", "()Ljava/lang/String;")).areturn();
		c.labelBinding(itself);
		c.aload(0);
	}

}
