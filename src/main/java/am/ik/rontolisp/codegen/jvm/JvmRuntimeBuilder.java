package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.function.Consumer;

import am.ik.jvm.ConstantPool;
import am.ik.jvm.MethodCode;
import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.DeclaredArityReport;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.RenderCycleGuard;
import am.ik.rontolisp.compiler.OperandTypes;
import org.jspecify.annotations.Nullable;

/**
 * Builds JVM bytecode for runtime helper methods: dispatch, _lispToString, and
 * _consToString.
 */
final class JvmRuntimeBuilder {

	private JvmRuntimeBuilder() {
	}

	/**
	 * The renderers' depth cap, shared with the interpreter so the truncated rendering is
	 * byte-identical on every backend.
	 */
	private static final int RENDER_DEPTH_CAP = RenderCycleGuard.MAX_RENDER_DEPTH;

	/**
	 * The byte budget of one {@code _invoke_<arity>} dispatch segment. The case bodies
	 * grow linearly with the number of callables of that arity (every variadic function
	 * matches every arity above its required count), so one method holding them all
	 * crossed the JVM's 64 KB method-code limit at cl-postgres scale (66 KB of arity-9
	 * cases).
	 * <p>
	 * The value is set below HotSpot's {@code HugeMethodLimit} (8000 bytecodes), NOT just
	 * below the class-file limit: {@code -XX:+DontCompileHugeMethods} is on by default,
	 * so a dispatcher past that size is never JIT-compiled and every indirect call
	 * through it runs in the bytecode interpreter. That cliff -- not the branch count --
	 * is what made a hot loop several times slower merely because the program also loaded
	 * a class-defining library: one more library pushed the shared dispatcher past 8000
	 * bytecodes. Measured on PBKDF2-SHA256 inside the cl-postgres stack, crossing it cost
	 * 2.8x (`-XX:-DontCompileHugeMethods` recovered exactly that).
	 * <p>
	 * The branch offset is no reason for it: a branch past the signed 16 bits is written
	 * in its {@code goto_w} form ({@link MethodCode}).
	 */
	private static final int DISPATCH_SEGMENT_BUDGET = 6_000;

	/**
	 * Bytes reserved per case on top of its body for the search tree that reaches it: one
	 * leaf comparison plus the amortized share of the internal nodes above it.
	 */
	private static final int DISPATCH_CASE_OVERHEAD = 24;

	static final String FUN_NAME_NAME = "_funName";

	static final String FUN_NAME_DESC = "(I)Ljava/lang/String;";

	/**
	 * The function ids a class linked to others makes ({@code JvmLinkage}): a dispatcher
	 * of such a class hands a function value whose id is outside them -- one another
	 * class made -- to the host's router, with its arguments as a list.
	 *
	 * @param start the class's first id
	 * @param end one past its last
	 * @param apply the host's {@code _foreignApply(fn, argList, depth)}
	 */
	record Foreign(int start, int end, MethodRefEntry apply) {
	}

	/**
	 * The eval runtime's function namespace a dispatcher probes a SYMBOL designator in
	 * before the compiled-function registry: the {@code _fenv} binding list
	 * ({@code (setf (symbol-function ...))}, {@code eval}'s {@code defun},
	 * {@code fmakunbound}'s tombstone) and {@code _envLookup}, which finds a name's
	 * binding in it. Handed over only for a program that can write the namespace, so a
	 * program that cannot is unchanged.
	 *
	 * @param fenv the {@code _fenv} field
	 * @param envLookup {@code _envLookup(name, env)}
	 */
	record FunctionNamespace(FieldRefEntry fenv, MethodRefEntry envLookup) {
	}

	/**
	 * The methodrefs a dispatcher signals a wrong argument COUNT through, or
	 * {@link #NONE} for a build that does not report one.
	 *
	 * <p>
	 * A dispatcher's no-match arm used to answer nil, which made
	 * {@code (funcall #'f 1 2)} on a one-parameter {@code f} the quietest of failures:
	 * the interpreter signals a {@code program-error} there, so an ANSI
	 * {@code signals-error} test passed interpreted and returned a WRONG VALUE compiled.
	 * The arm now throws instead, spelled by {@link ClosRegistry#arityMessage} exactly as
	 * the interpreter spells it, and {@code JvmHandlerCaseCompiler} recovers the class
	 * from that text (the unbound-variable precedent -- a bytecode-emitted throw site has
	 * no channel for a condition).
	 *
	 * <p>
	 * The SPREAD dispatcher has no such arm: it carries a case for every callable and
	 * reads the parameters out of a LIST, so a wrong count there is no dispatch miss at
	 * all. Its cases -- and the physical direct call a literal {@code (apply #'f list)}
	 * compiles to, which does not reach a dispatcher either -- carry a
	 * {@code _arityChk(argList, shape)} call instead, which measures the list against the
	 * callee shape baked at the site and throws the same message. One shared helper for
	 * both, because both sites are the same question asked of the same two values.
	 *
	 * @param errRef {@code _arityErr(funcId, got)}, the per-arity dispatchers' no-match
	 * arm: it maps the funcId back to the callee's shape and throws
	 * @param chkRef {@code _arityChk(argList, shape)}, the spread cases' and the literal
	 * {@code apply} call sites' count guard
	 * @param operators the program's arity-operator registry, which a spread case bakes
	 * its callee's shape through; null exactly when {@code chkRef} is
	 */
	record ArityReporting(@org.jspecify.annotations.Nullable MethodRefEntry errRef,
			@org.jspecify.annotations.Nullable MethodRefEntry chkRef,
			@org.jspecify.annotations.Nullable JvmArityOperators operators) {

		static final ArityReporting NONE = new ArityReporting(null, null, null);

	}

	/**
	 * The class every arity reporter throws: {@code _arityErr} and {@code _arityChk}. A
	 * bytecode-emitted throw site has no channel for a condition, so the landing pad
	 * recovers {@code program-error} from the exception's CLASS
	 * ({@code JvmHandlerCaseCompiler}). It used to recover it from the
	 * {@code Function expects } prefix of the text, which a named report does not start
	 * with and which a user's {@code (error "Function expects ...")} -- a plain
	 * {@code RuntimeException} -- matched too. The JDK class is the one whose meaning is
	 * a call made with the wrong signature, and nothing else a compiled program runs
	 * raises it.
	 */
	static final String ARITY_EXCEPTION_CLASS = "java/lang/invoke/WrongMethodTypeException";

	/**
	 * {@code _notFn(Object value)}: the exception applying a value that names no function
	 * raises ({@link #buildNotFnBody}).
	 */
	static final String NOT_FN_NAME = "_notFn";

	static final String NOT_FN_DESC = "(Ljava/lang/Object;)Ljava/lang/RuntimeException;";

	/** {@code _arityMsg(int shape, int got)}: the message, built at the throw. */
	static final String ARITY_MSG_NAME = "_arityMsg";

	static final String ARITY_MSG_DESC = "(II)Ljava/lang/String;";

	/**
	 * {@code _arityErr(int funcId, int got)}: the per-arity dispatchers' no-match arm.
	 */
	static final String ARITY_ERR_NAME = "_arityErr";

	static final String ARITY_ERR_DESC = "(II)Ljava/lang/Object;";

	/**
	 * {@code _arityChk(Object argList, int shape)}: the count guard a SPREAD case and a
	 * literal {@code apply}'s direct call share. It counts the list and throws
	 * {@code _arityMsg(shape, got)} when the shape cannot take that many.
	 */
	static final String ARITY_CHK_NAME = "_arityChk";

	static final String ARITY_CHK_DESC = "(Ljava/lang/Object;I)V";

	/**
	 * The dispatcher of one arity, {@code _invoke_<arity>}, or with {@code spread} the
	 * SPREAD dispatcher {@code _invoke_v}: one method over EVERY callable, taking the
	 * argument list as a single cons list instead of one parameter per argument.
	 *
	 * <p>
	 * It exists because {@code _apply} cannot be expressed with the per-arity
	 * dispatchers. Those take one JVM parameter per Lisp argument, and the class holds
	 * one for each count the program's calls have, where an {@code apply} whose
	 * designator is COMPUTED hands on a list of any length:
	 * {@code (apply (scheme-constructor s) :scheme s :userinfo u ... )} (quri's
	 * {@code uri}: fourteen arguments into a {@code &key} constructor) silently answered
	 * nil. A spread dispatcher has no ceiling: each case car/cdr-walks its required
	 * parameters out of the list and hands a variadic target the remaining TAIL verbatim,
	 * which is the callee's physical rest parameter. It is also cheaper than raising the
	 * per-arity ceiling would be -- one case per function, not one per (function, arity)
	 * pair, since a variadic function matches every arity at or above its required count.
	 * @param arity ignored when {@code spread} is true
	 * @param namespace the function namespace a symbol designator is probed in before
	 * {@code lookupRef}'s registry, or null where nothing can write one
	 * @param spread whether to build the spread dispatcher instead of an arity one
	 * @param name the dispatcher's name, and its segments' prefix:
	 * {@link #dispatcherName}, or the copy only value tails call
	 * ({@link JvmTailBounce#valueTailDispatcherName})
	 * @param checksDepth whether the dispatcher answers a depth past the value-tail limit
	 * with the call's bounce: the copy only value tails call, which receives the calling
	 * value tail's depth plus one ({@link JvmTailBounce#emitCopyEntryCheck})
	 * @param foreign the class's own function ids, outside which a function value goes to
	 * the host's router, or null for a class linked to none
	 * @param funcallableTags the funcallable layout tags, whose instances the
	 * classification replaces by the function installed in them
	 * ({@link JvmFuncallableInstances}); empty for a program defining no funcallable
	 * class
	 * @return the dispatcher method(s): one, or a router plus segments
	 */
	static List<JvmLispCompiler.DispatchMethod> buildDispatchMethods(int arity,
			Map<String, JvmLispCompiler.FunctionInfo> functions, List<JvmLispCompiler.LambdaInfo> lambdaDecls,
			List<JvmLispCompiler.FunctionInfo> lambdaFuncInfos, ConstantPool cp, ClassEntry thisClass,
			ClassEntry objectArrayClass, ClassEntry integerClass, MethodRefEntry integerValue, ClassEntry objectClass,
			ClassEntry stringClass, @org.jspecify.annotations.Nullable MethodRefEntry applyRef,
			@org.jspecify.annotations.Nullable MethodRefEntry lookupRef,
			@org.jspecify.annotations.Nullable FunctionNamespace namespace, boolean spread, String name,
			boolean checksDepth, @org.jspecify.annotations.Nullable Set<Integer> dispatchable,
			ArityReporting arityReporting, JvmUnsupplied unsupplied, @org.jspecify.annotations.Nullable Foreign foreign,
			List<String> funcallableTags) {
		// Descriptor: (Object funcval, Object a0, ..., Object aN-1, int depth) -> Object,
		// or (Object funcval, Object argList, int depth) -> Object for the spread
		// dispatcher (dispatcherDesc).
		int dispatchArgs = spread ? 1 : arity;
		Utf8Entry descUtf8 = cp.utf8Entry(dispatcherDesc(arity, spread));
		// Params: slot 0=funcval, slot 1..arity=args, depthSlot=arity+1 (the value-tail
		// depth, which every case whose target may bounce passes on)
		// Extra locals: fvSlot=0 (Object[] fv: the funcval cast, over the parameter),
		// idSlot=arity+2 (int id), restSlot=arity+3 (arg list for the _apply fallback).
		// The id is read at every node of the search tree and the fv by every closure's
		// case, so both keep the one-byte load an arity-1 dispatcher had before the depth
		// took its slot: a dispatcher near the C2 hot-inlining size (FreqInlineSize, 325
		// bytes) stays as far under it.
		int depthSlot = dispatchArgs + 1;
		int fvSlot = 0;
		int idSlot = dispatchArgs + 2;
		int restSlot = dispatchArgs + 3;
		// The matching callables: named functions plus lambdas (whose closure env is
		// passed as the first argument). A variadic function (physical params =
		// required + physical optionals + rest list) matches every dispatch arity >=
		// required; its case passes the UNSUPPLIED marker for each optional the arity
		// does not reach and links the args past the optionals into a cons list. Each
		// case body is rendered ONCE,
		// branch-free and ending in areturn, so it can be spliced anywhere; funcIds
		// are globally unique (one shared counter over defuns and lambdas), so
		// sorting by id gives the search tree below a total order to bisect.
		List<Case> cases = new ArrayList<>();
		for (Map.Entry<String, JvmLispCompiler.FunctionInfo> entry : functions.entrySet()) {
			JvmLispCompiler.FunctionInfo fi = entry.getValue();
			if (fi.isClosure()) {
				continue;
			}
			// A funcId the program never turns into a function VALUE is only ever
			// called directly, so a case for it would do nothing except keep the
			// method reachable for the shake (JvmLispCompiler.registryFuncIds).
			if (dispatchable != null && !dispatchable.contains(fi.funcId())) {
				continue;
			}
			// The spread dispatcher takes EVERY callable: its case reads the parameters
			// out of the list, so no arity has to match and no ceiling applies.
			if (spread) {
				cases.add(renderSpreadCase(fi, entry.getKey(), null, -1, depthSlot, cp, thisClass, arityReporting,
						unsupplied));
			}
			else if (dispatchMatches(fi.required(), fi.variadic(), arity)) {
				cases.add(renderCase(fi, arity, restSlot, -1, depthSlot, objectClass, cp, thisClass, unsupplied));
			}
		}
		for (int i = 0; i < lambdaDecls.size(); i++) {
			JvmLispCompiler.LambdaInfo lambda = lambdaDecls.get(i);
			if (dispatchable != null && !dispatchable.contains(lambda.funcId())) {
				continue;
			}
			if (spread) {
				cases.add(renderSpreadCase(lambdaFuncInfos.get(i), null,
						arityReporting.chkRef() != null ? DeclaredArityReport.of(lambda.bodyExprs()) : null, fvSlot,
						depthSlot, cp, thisClass, arityReporting, unsupplied));
			}
			else if (dispatchMatches(lambdaFuncInfos.get(i).required(), lambda.variadic(), arity)) {
				cases.add(renderCase(lambdaFuncInfos.get(i), arity, restSlot, fvSlot, depthSlot, objectClass, cp,
						thisClass, unsupplied));
			}
		}
		cases.sort(Comparator.comparingInt(Case::funcId));
		// Split the id-sorted cases into segments small enough to stay JIT-compilable
		// (see DISPATCH_SEGMENT_BUDGET). With more than one segment, _invoke_<arity>
		// becomes a router that binary-searches the segment boundaries and tail-calls
		// the one segment that can hold the id.
		List<int[]> ranges = partitionCases(cases);
		boolean routed = ranges.size() > 1;
		List<MethodRefEntry> segmentRefs = new ArrayList<>();
		if (routed) {
			for (int k = 0; k < ranges.size(); k++) {
				segmentRefs.add(cp.methodRef(thisClass, cp.utf8Entry(name + "$" + k), descUtf8));
			}
		}
		List<JvmLispCompiler.DispatchMethod> segments = new ArrayList<>();
		for (int segment = 0; segment <= (routed ? ranges.size() : 0); segment++) {
			Utf8Entry nameUtf8 = cp.utf8Entry(segment == 0 ? name : name + "$" + (segment - 1));
			MethodCode code = new MethodCode();
			// The copy only value tails call keeps the fast path alone: a function
			// value. Anything else -- a symbol, a value that names no function, an
			// interpreted closure, a count no case takes -- goes to the shared
			// dispatcher, which treats it as an ordinary call does; the copy stays
			// smaller than the dispatcher it copies by more than its entry check costs.
			MethodCode.@org.jspecify.annotations.Nullable Label slow = segment == 0 && checksDepth ? code.newLabel()
					: null;
			if (slow != null) {
				JvmTailBounce.emitCopyEntryCheck(code, arity, cp, thisClass);
				code.aload(0);
				code.instanceOf(objectArrayClass);
				code.ifeq(slow);
				code.aload(0);
				code.checkcast(objectArrayClass);
				code.astore(fvSlot);
				code.aload(fvSlot);
				code.arraylength();
				code.ifeq(slow);
				code.aload(fvSlot);
				code.iconst_0();
				code.aaload();
				code.instanceOf(integerClass);
				code.ifeq(slow);
			}
			else if (segment == 0) {
				// The callee's representation decides, on the path every indirect call
				// already takes: a function value is an Object[] whose slot 0 is its
				// Integer funcId. The two instanceof tests fold into the casts that
				// follow them, so a function value pays nothing it did not pay before.
				MethodRefEntry notFnRef = cp.methodRef(thisClass, NOT_FN_NAME, NOT_FN_DESC);
				// Where a function-namespace binding re-enters with the function it
				// holds.
				MethodCode.Label classify = code.newLabel();
				code.labelBinding(classify);
				code.aload(0);
				code.instanceOf(objectArrayClass);
				MethodCode.Label ifNotArray = code.newLabel();
				code.ifeq(ifNotArray);
				// Object[] fv = (Object[]) funcval;
				code.aload(0);
				code.checkcast(objectArrayClass);
				code.astore(fvSlot);
				// A cons, an instance, an empty vector: no funcId in slot 0.
				code.aload(fvSlot);
				code.arraylength();
				MethodCode.Label ifEmpty = code.newLabel();
				code.ifeq(ifEmpty);
				code.aload(fvSlot);
				code.iconst_0();
				code.aaload();
				code.instanceOf(integerClass);
				MethodCode.Label ifNoId = code.newLabel();
				code.ifeq(ifNoId);
				MethodCode.Label toResolved = code.newLabel();
				code.goto_(toResolved);
				code.labelBinding(ifNotArray);
				// A funcallable instance re-enters the classification as the function
				// installed in it: the Object[] whose slot 0 is no funcId takes the test
				// on
				// its way to the throw, every other path jumps past it. Without one the
				// throw sits at ifNoId, as it always did.
				MethodCode.Label throwNotFn = funcallableTags.isEmpty() ? ifNoId : code.newLabel();
				if (lookupRef != null) {
					// A String funcval is a SYMBOL used as a function designator (the
					// interpreter's late binding): resolve it through _lookup, whose
					// Object[]{funcId, arity} result carries the id in slot 0 exactly
					// like a function value. A chained segment receives the
					// already-resolved fv.
					code.aload(0);
					code.instanceOf(stringClass);
					MethodCode.Label ifNotString = code.newLabel();
					code.ifeq(ifNotString);
					if (namespace != null) {
						emitNamespaceProbe(code, namespace, restSlot, classify, objectArrayClass, notFnRef);
					}
					code.aload(0);
					code.invokestatic(lookupRef);
					// Checked before it replaces the funcval, which the report of a name
					// nothing answers spells.
					code.dup();
					MethodCode.Label ifResolved = code.newLabel();
					code.ifnonnull(ifResolved);
					code.pop();
					emitFuncallableArm(code, cp, objectClass, objectArrayClass, funcallableTags, ifNoId, throwNotFn,
							fvSlot, restSlot, classify);
					notFnThrowAt(code, notFnRef, ifNotString, ifEmpty, throwNotFn);
					code.labelBinding(ifResolved);
					code.astore(fvSlot);
				}
				else {
					emitFuncallableArm(code, cp, objectClass, objectArrayClass, funcallableTags, ifNoId, throwNotFn,
							fvSlot, restSlot, classify);
					notFnThrowAt(code, notFnRef, ifEmpty, throwNotFn);
				}
				code.labelBinding(toResolved);
			}
			else {
				// Object[] fv = (Object[]) funcval;
				code.aload(0);
				code.checkcast(objectArrayClass);
				code.astore(fvSlot);
			}
			// int id = ((Integer) fv[0]).intValue();
			code.aload(fvSlot);
			code.iconst_0();
			code.aaload();
			code.checkcast(integerClass);
			code.invokevirtual(integerValue);
			code.istore(idSlot);
			if (segment == 0 && foreign != null) {
				// A function value another class made: its id is outside this class's,
				// and the host's router hands it to the class that made it.
				MethodCode.Label own = code.newLabel();
				MethodCode.Label away = code.newLabel();
				code.iload(idSlot);
				code.loadConstant(cp, foreign.start());
				code.if_icmplt(away);
				code.iload(idSlot);
				code.loadConstant(cp, foreign.end());
				code.if_icmplt(own);
				code.labelBinding(away);
				if (spread) {
					code.aload(0);
					code.aload(1);
				}
				else {
					code.aconst_null();
					code.astore(restSlot);
					for (int j = arity - 1; j >= 0; j--) {
						code.iconst_2();
						code.anewarray(objectClass);
						code.dup();
						code.iconst_0();
						code.aload(j + 1);
						code.aastore();
						code.dup();
						code.iconst_1();
						code.aload(restSlot);
						code.aastore();
						code.astore(restSlot);
					}
					code.aload(0);
					code.aload(restSlot);
				}
				code.iload(depthSlot);
				code.invokestatic(foreign.apply());
				code.areturn();
				code.labelBinding(own);
			}
			// Interpreted closure (funcId == -1, created by the eval runtime's
			// lambda): delegate to _apply with the arguments collected into a cons
			// list. Segment 0 only: a chained segment sees the same id. The copy's miss
			// reaches the shared dispatcher, which does it.
			if (segment == 0 && applyRef != null && !spread && slow == null) {
				code.iload(idSlot);
				code.iconst_m1();
				MethodCode.Label compiled = code.newLabel();
				code.if_icmpne(compiled);
				code.aconst_null();
				code.astore(restSlot);
				for (int j = arity - 1; j >= 0; j--) {
					code.iconst_2();
					code.anewarray(objectClass);
					code.dup();
					code.iconst_0();
					code.aload(j + 1);
					code.aastore();
					code.dup();
					code.iconst_1();
					code.aload(restSlot);
					code.aastore();
					code.astore(restSlot);
				}
				code.aload(0);
				code.aload(restSlot);
				code.invokestatic(applyRef);
				code.areturn();
				code.labelBinding(compiled);
			}
			if (routed && segment == 0) {
				// The router: bisect the segment boundaries and pass the RESOLVED fv on
				// (so a String-designator lookup happens once) with the arguments
				// unchanged. An id below the first segment's range, or above the last
				// one's, lands in a real segment whose tree answers null for it.
				emitSegmentRouter(code, cp, cases, ranges, 0, ranges.size() - 1, idSlot, args -> {
					args.aload(fvSlot);
					for (int i = 0; i < dispatchArgs; i++) {
						args.aload(i + 1);
					}
					args.iload(depthSlot);
				}, segmentRefs);
			}
			else {
				int[] range = routed ? ranges.get(segment - 1) : new int[] { 0, cases.size() - 1 };
				MethodCode.Label miss = code.newLabel();
				emitDispatchTree(code, cp, cases, range[0], range[1], idSlot, miss);
				// Default: an id no case of this arity claims. For a per-arity
				// dispatcher that is a CALL with the wrong number of arguments -- the
				// callee exists, it just has another shape -- so the arm reports it
				// (ArityReporting). The spread dispatcher carries a case for every
				// callable, so its default really is an id nothing claims and answers
				// nil as before.
				code.labelBinding(miss);
				if (slow != null) {
					code.labelBinding(slow);
					code.aload(0);
					for (int i = 0; i < dispatchArgs; i++) {
						code.aload(i + 1);
					}
					code.iload(depthSlot);
					code.invokestatic(cp.methodRef(thisClass, cp.utf8Entry(dispatcherName(arity, false)), descUtf8));
				}
				else if (!spread && arityReporting.errRef() != null) {
					code.iload(idSlot);
					code.loadConstant(arity);
					code.invokestatic(arityReporting.errRef());
				}
				else {
					code.aconst_null();
				}
				code.areturn();
			}
			segments.add(new JvmLispCompiler.DispatchMethod(nameUtf8, descUtf8, code));
		}
		return segments;
	}

	/**
	 * Splits the id-sorted cases into contiguous runs whose emitted code stays inside
	 * {@link #DISPATCH_SEGMENT_BUDGET}. Returns {@code {firstIndex, lastIndex}} pairs; an
	 * empty case list yields a single empty-but-valid range.
	 */
	private static List<int[]> partitionCases(List<Case> cases) {
		List<int[]> ranges = new ArrayList<>();
		if (cases.isEmpty()) {
			return List.of(new int[] { 0, -1 });
		}
		int first = 0;
		int used = 0;
		for (int i = 0; i < cases.size(); i++) {
			int cost = cases.get(i).body().size() + DISPATCH_CASE_OVERHEAD;
			if (i > first && used + cost > DISPATCH_SEGMENT_BUDGET) {
				ranges.add(new int[] { first, i - 1 });
				first = i;
				used = 0;
			}
			used += cost;
		}
		ranges.add(new int[] { first, cases.size() - 1 });
		return ranges;
	}

	/**
	 * Emits the router's search tree over {@code ranges[lo..hi]}: each internal node
	 * compares the id against the largest id its left half holds, each leaf loads the
	 * segment's arguments ({@code segmentArgs}) and tail-calls that segment.
	 */
	private static void emitSegmentRouter(MethodCode code, ConstantPool cp, List<Case> cases, List<int[]> ranges,
			int lo, int hi, int idSlot, Consumer<MethodCode> segmentArgs, List<MethodRefEntry> segmentRefs) {
		if (lo == hi) {
			segmentArgs.accept(code);
			code.invokestatic(segmentRefs.get(lo));
			code.areturn();
			return;
		}
		int mid = (lo + hi) >>> 1;
		code.iload(idSlot);
		code.loadConstant(cp, cases.get(ranges.get(mid)[1]).funcId());
		MethodCode.Label ifRight = code.newLabel();
		code.if_icmpgt(ifRight);
		emitSegmentRouter(code, cp, cases, ranges, lo, mid, idSlot, segmentArgs, segmentRefs);
		code.labelBinding(ifRight);
		emitSegmentRouter(code, cp, cases, ranges, mid + 1, hi, idSlot, segmentArgs, segmentRefs);
	}

	/**
	 * {@code _notFn(Object value) -> RuntimeException}: what applying a value that names
	 * no function raises, returned for the caller to throw. The text is the
	 * interpreter's, so {@code JvmHandlerCaseCompiler} recovers the class (and an
	 * {@code undefined-function}'s name) from it: {@code The function NAME is undefined}
	 * ({@code undefined-function}) for a symbol -- NIL, which is {@code null} here,
	 * included -- and {@link ClosRegistry#NOT_A_FUNCTION_MESSAGE_PREFIX} plus the value
	 * printed ({@code type-error}) for anything else, a quote-framed string among them.
	 * @param cp the constant pool
	 * @param stringClass the {@code String} class constant
	 * @param lispToString the generated class's {@code _lispToString(Object)}
	 * @param record records the exception of local 1 as the {@code type-error} of the
	 * value, or null for a program without a landing pad, which reads no record
	 * @return the method body
	 */
	static MethodCode buildNotFnBody(ConstantPool cp, ClassEntry stringClass, MethodRefEntry lispToString,
			java.util.function.@Nullable Consumer<MethodCode> record) {
		ClassEntry runtimeEx = cp.classEntry("java/lang/RuntimeException");
		MethodRefEntry exCtor = cp.methodRef(runtimeEx, "<init>", "(Ljava/lang/String;)V");
		MethodRefEntry concat = cp.methodRef(stringClass, "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		MethodRefEntry startsWith = cp.methodRef(stringClass, "startsWith", "(Ljava/lang/String;)Z");
		MethodCode a = new MethodCode();
		MethodCode.Label notNull = a.newLabel();
		MethodCode.Label notSymbol = a.newLabel();
		a.aload(0);
		a.ifnonnull(notNull);
		a.new_(runtimeEx);
		a.dup();
		a.ldc(cp.stringEntry(ClosRegistry.UNDEFINED_FUNCTION_MESSAGE_PREFIX + "NIL"
				+ ClosRegistry.UNDEFINED_FUNCTION_MESSAGE_SUFFIX));
		a.invokespecial(exCtor);
		a.areturn();
		a.labelBinding(notNull);
		// a symbol is its bare name; a string keeps its framing quote
		a.aload(0);
		a.instanceOf(stringClass);
		a.ifeq(notSymbol);
		a.aload(0);
		a.checkcast(stringClass);
		a.ldc(cp.stringEntry("\""));
		a.invokevirtual(startsWith);
		a.ifne(notSymbol);
		a.new_(runtimeEx);
		a.dup();
		a.ldc(cp.stringEntry(ClosRegistry.UNDEFINED_FUNCTION_MESSAGE_PREFIX));
		a.aload(0);
		a.checkcast(stringClass);
		a.invokevirtual(concat);
		a.ldc(cp.stringEntry(ClosRegistry.UNDEFINED_FUNCTION_MESSAGE_SUFFIX));
		a.invokevirtual(concat);
		a.invokespecial(exCtor);
		a.areturn();
		a.labelBinding(notSymbol);
		a.new_(runtimeEx);
		a.dup();
		a.ldc(cp.stringEntry(ClosRegistry.NOT_A_FUNCTION_MESSAGE_PREFIX));
		a.aload(0);
		a.invokestatic(lispToString);
		a.invokevirtual(concat);
		a.invokespecial(exCtor);
		if (record != null) {
			a.astore(1);
			record.accept(a);
			a.aload(1);
		}
		a.areturn();
		return a;
	}

	/**
	 * Probes the function namespace for the SYMBOL in local 0, ahead of the registry --
	 * the order {@code symbol-function}, {@code fboundp} and {@code _apply} resolve a
	 * name in: a binding decides on its own. Its function replaces the symbol and
	 * re-enters the classification at {@code classify} (an interpreted closure then
	 * reaches the {@code _apply} arm like any other); {@code fmakunbound}'s tombstone (a
	 * nil cell) reports the symbol as undefined although the registry may still answer
	 * it, and a cell holding no function value reports that value. No binding falls
	 * through to the registry. Clobbers {@code scratchSlot}.
	 */
	private static void emitNamespaceProbe(MethodCode code, FunctionNamespace namespace, int scratchSlot,
			MethodCode.Label classify, ClassEntry objectArrayClass, MethodRefEntry notFnRef) {
		MethodCode.Label unbound = code.newLabel();
		code.aload(0);
		code.getstatic(namespace.fenv());
		code.invokestatic(namespace.envLookup());
		code.astore(scratchSlot);
		code.aload(scratchSlot);
		code.ifnull(unbound);
		code.aload(scratchSlot);
		code.checkcast(objectArrayClass);
		code.iconst_1();
		code.aaload();
		code.astore(scratchSlot);
		MethodCode.Label bound = code.newLabel();
		code.aload(scratchSlot);
		code.ifnonnull(bound);
		notFnThrowAt(code, notFnRef);
		code.labelBinding(bound);
		code.aload(scratchSlot);
		code.instanceOf(objectArrayClass);
		MethodCode.Label notArray = code.newLabel();
		code.ifeq(notArray);
		code.aload(scratchSlot);
		code.astore(0);
		code.goto_(classify);
		code.labelBinding(notArray);
		code.aload(scratchSlot);
		code.invokestatic(notFnRef);
		code.athrow();
		code.labelBinding(unbound);
	}

	/**
	 * The classification's funcallable-instance arm, ahead of the not-a-function throw:
	 * the code falling through here jumps to {@code throwNotFn}, and {@code noId} -- an
	 * {@code Object[]} whose slot 0 is no funcId -- re-enters at {@code classify} as the
	 * function a funcallable instance has installed ({@link JvmFuncallableInstances}),
	 * else falls through to the throw. Emits nothing for a program defining no
	 * funcallable class, where {@code throwNotFn} IS {@code noId}.
	 */
	private static void emitFuncallableArm(MethodCode code, ConstantPool cp, ClassEntry objectClass,
			ClassEntry objectArrayClass, List<String> funcallableTags, MethodCode.Label noId,
			MethodCode.Label throwNotFn, int fvSlot, int scratchSlot, MethodCode.Label classify) {
		if (funcallableTags.isEmpty()) {
			return;
		}
		code.goto_(throwNotFn);
		code.labelBinding(noId);
		JvmFuncallableInstances.emitUnwrap(code, cp, objectArrayClass,
				cp.methodRef(objectClass, "equals", "(Ljava/lang/Object;)Z"), funcallableTags, fvSlot, fvSlot,
				scratchSlot, classify);
	}

	/**
	 * Binds the given forward branches here and emits {@code throw _notFn(funcval)}.
	 */
	private static void notFnThrowAt(MethodCode code, MethodRefEntry notFnRef, MethodCode.Label... branches) {
		for (MethodCode.Label branch : branches) {
			code.labelBinding(branch);
		}
		code.aload(0);
		code.invokestatic(notFnRef);
		code.athrow();
	}

	private static boolean dispatchMatches(int required, boolean variadic, int arity) {
		return variadic ? arity >= required : required == arity;
	}

	/**
	 * The callee shape a wrong-count report is spelled from: the required parameter count
	 * doubled, plus one for a {@code &rest} tail. One int, so it rides a string table
	 * cell and an {@code _arityChk} argument alike.
	 */
	static int arityShape(int required, boolean variadic) {
		return JvmArityOperators.plainShape(required, variadic);
	}

	/**
	 * Where a callee shape carries the operator a report names
	 * ({@link JvmArityOperators#OPERATOR_SHIFT}).
	 */
	static final int ARITY_OPERATOR_SHIFT = JvmArityOperators.OPERATOR_SHIFT;

	/**
	 * Where an {@code _arityErr} table cell carries the operator index: above the seven
	 * bits of {@code shape + 1}, so a cell that names nothing keeps its one-byte
	 * encoding. Nine bits are left in a {@code char}.
	 */
	private static final int ARITY_TABLE_OPERATOR_SHIFT = 7;

	private static final int ARITY_TABLE_MAX_OPERATOR = (1 << (Character.SIZE - ARITY_TABLE_OPERATOR_SHIFT)) - 1;

	/**
	 * The {@code _arityErr} table cell for a funcId no dispatchable callable claims --
	 * and for a shape too wide to fit one: such an id answers nil, exactly as the arm did
	 * before it reported anything. Chosen inside the one-byte range of the class file's
	 * modified UTF-8 so the table costs one byte per funcId whatever it holds.
	 */
	private static final int ARITY_TABLE_NONE = 0x7F;

	/**
	 * The widest funcId span one {@code _arityErr} table covers. Past it the span is
	 * tabled in chunks of at most {@link #ARITY_TABLE_CHUNK_SPAN}, each chunk its own
	 * string constants, so every constant stays under one {@code CONSTANT_Utf8} by
	 * construction whatever the program's size.
	 */
	private static final int ARITY_TABLE_MAX_SPAN = 30_000;

	/**
	 * The most funcIds one {@code _arityErr} table chunk covers: a chunk's table takes at
	 * most three bytes per cell and its operator table at most three bytes per char, so
	 * both constants stay under one {@code CONSTANT_Utf8} (65,535 bytes) with headroom to
	 * spare.
	 */
	private static final int ARITY_TABLE_CHUNK_SPAN = 20_000;

	/**
	 * Builds the arity-reporting helpers a program shares: {@code _arityMsg} (the
	 * message), {@code _arityErr} (the per-arity dispatchers' no-match arm) and
	 * {@code _arityChk} (the count guard a SPREAD case and a literal {@code apply}'s
	 * direct call carry). The last two are emitted only for a program that has such a
	 * site, so a program with only one kind pays only for that kind.
	 *
	 * <p>
	 * {@code _arityErr} maps the funcId back to the callee's shape through a STRING
	 * indexed by funcId, not a search tree over the dispatchable ids. A tree is what the
	 * dispatchers themselves use, and it is the wrong shape here: it costs ~15 bytes per
	 * callable in ONE method, and the cl-postgres corpus (thousands of first-class
	 * functions) blew past the signed 16-bit branch offset, which no branch could cross
	 * then. The table is one byte per funcId in the constant pool and a constant three
	 * instructions of code, whatever the program's size.
	 * @param functions the program's named functions
	 * @param lambdaDecls the program's lambda declarations
	 * @param cp the constant pool
	 * @param thisClass the class being emitted
	 * @param objectArrayClass the {@code Object[]} class constant (a cons cell)
	 * @param stringClass the {@code String} class constant
	 * @param dispatchable the funcIds reachable as a function value, or null for all
	 * @param withErr whether the program has a per-arity dispatcher, whose no-match arm
	 * {@code _arityErr} serves
	 * @param withChk whether the program has a spread case or a literal {@code apply}
	 * call site, which {@code _arityChk} serves
	 * @param operators the program's arity-operator registry: every dispatchable callee
	 * registers here -- which covers every spread case, built after this -- and
	 * {@code _arityMsg} is built from it, frozen
	 * @param consShape what tells a cons from the other {@code Object[]}-shaped values
	 * @return the helper methods
	 */
	static List<JvmLispCompiler.DispatchMethod> buildArityMethods(Map<String, JvmLispCompiler.FunctionInfo> functions,
			List<JvmLispCompiler.LambdaInfo> lambdaDecls, ConstantPool cp, ClassEntry thisClass,
			ClassEntry objectArrayClass, ClassEntry stringClass,
			@org.jspecify.annotations.Nullable Set<Integer> dispatchable, boolean withErr, boolean withChk,
			JvmArityOperators operators, JvmOperandTypeRuntime.ConsShape consShape) {
		SortedMap<Integer, Integer> shapes = new java.util.TreeMap<>();
		for (Map.Entry<String, JvmLispCompiler.FunctionInfo> entry : functions.entrySet()) {
			JvmLispCompiler.FunctionInfo fi = entry.getValue();
			if (fi.isClosure() || (dispatchable != null && !dispatchable.contains(fi.funcId()))) {
				continue;
			}
			shapes.put(fi.funcId(), operators.shape(fi.required(), fi.variadic(), entry.getKey()));
		}
		for (JvmLispCompiler.LambdaInfo lambda : lambdaDecls) {
			if (dispatchable != null && !dispatchable.contains(lambda.funcId())) {
				continue;
			}
			int required = lambda.paramNames().size() - (lambda.variadic() ? 1 : 0) - lambda.optionals();
			DeclaredArityReport declared = DeclaredArityReport.of(lambda.bodyExprs());
			shapes.put(lambda.funcId(), declared != null ? operators.shape(required, lambda.variadic(), null, declared)
					: arityShape(required, lambda.variadic()));
		}
		ClassEntry runtimeEx = cp.classEntry(ARITY_EXCEPTION_CLASS);
		MethodRefEntry exCtor = cp.methodRef(runtimeEx, "<init>", "(Ljava/lang/String;)V");
		MethodRefEntry msgRef = cp.methodRef(thisClass, ARITY_MSG_NAME, ARITY_MSG_DESC);
		List<String> operatorNames = operators.freeze();
		ArityNameChunks nameData = arityNameChunkData(operatorNames);
		List<String> nameChunks = nameData.chunks();
		List<String> nameSeparators = nameData.separators();
		boolean declared = operatorNames.stream().anyMatch(JvmArityOperators::isDeclared);
		MethodRefEntry opRef = nameChunks.size() > 1 ? cp.methodRef(thisClass, ARITY_OP_NAME, ARITY_OP_DESC) : null;
		List<JvmLispCompiler.DispatchMethod> methods = new ArrayList<>();
		methods.add(new JvmLispCompiler.DispatchMethod(cp.utf8Entry(ARITY_MSG_NAME), cp.utf8Entry(ARITY_MSG_DESC),
				buildArityMsgBody(cp, stringClass, nameChunks, nameSeparators, declared, opRef)));
		if (opRef != null) {
			methods.add(new JvmLispCompiler.DispatchMethod(cp.utf8Entry(ARITY_OP_NAME), cp.utf8Entry(ARITY_OP_DESC),
					buildArityOpBody(nameChunks, nameSeparators, cp, stringClass)));
		}
		if (withErr) {
			methods.add(new JvmLispCompiler.DispatchMethod(cp.utf8Entry(ARITY_ERR_NAME), cp.utf8Entry(ARITY_ERR_DESC),
					buildArityErrBody(shapes, cp, stringClass, runtimeEx, exCtor, msgRef)));
		}
		if (withChk) {
			methods.add(new JvmLispCompiler.DispatchMethod(cp.utf8Entry(ARITY_CHK_NAME), cp.utf8Entry(ARITY_CHK_DESC),
					buildArityChkBody(cp, consShape, runtimeEx, exCtor, msgRef, !operatorNames.isEmpty())));
		}
		return methods;
	}

	/**
	 * {@code _arityChk(argList, shape)}: throw unless the list is a count the shape can
	 * take. The two sites that carry it -- a SPREAD dispatcher case and the physical
	 * direct call a literal {@code (apply #'f list)} compiles to -- both hold the callee
	 * shape as a compile-time constant and the count only as the LENGTH of a list, which
	 * is why neither is a dispatch miss and why one shared helper serves both.
	 *
	 * <p>
	 * The walk is the whole list, not the first {@code required + 1} cells: the count it
	 * reports has to be the real one ({@code Function expects 1 argument, got 3}, as the
	 * interpreter says it), and an {@code apply} argument list is the arguments of ONE
	 * call. Nothing here allocates, and the common case returns after the walk.
	 *
	 * <p>
	 * A list that ends in anything but nil came from an {@code apply} whose last argument
	 * is no proper list -- every other list reaching a spread case is built by the
	 * compiler -- so the walk's end signals the interpreter's {@code simple-error}
	 * ({@link ClosRegistry#APPLY_IMPROPER_LIST_MESSAGE}, a plain {@code RuntimeException}
	 * as a compiled {@code (error "...")} is) before the count is judged, as the
	 * interpreter's spread does. The aligned literal {@code apply} passes its rest tail
	 * here with the shape {@code (0, variadic)} for that check alone.
	 */
	private static MethodCode buildArityChkBody(ConstantPool cp, JvmOperandTypeRuntime.ConsShape consShape,
			ClassEntry runtimeEx, MethodRefEntry exCtor, MethodRefEntry msgRef, boolean named) {
		// Params: 0 = argList, 1 = shape. Locals: 2 = got, 3 = cursor, 4 = required,
		// 5 = the cursor as a cons, 6 = its car.
		int argList = 0, shape = 1, got = 2, cursor = 3, required = 4, cell = 5, head = 6;
		MethodCode a = new MethodCode();
		MethodCode.Label loop = a.newLabel();
		MethodCode.Label counted = a.newLabel();
		MethodCode.Label variadic = a.newLabel();
		MethodCode.Label bad = a.newLabel();
		MethodCode.Label ok = a.newLabel();
		a.loadConstant(0);
		a.istore(got);
		a.aload(argList);
		a.astore(cursor);
		a.labelBinding(loop);
		consShape.emitTest(a, cursor, cell, head, counted);
		a.iinc(got, 1);
		a.aload(cell);
		a.loadConstant(1);
		a.aaload();
		a.astore(cursor);
		a.goto_(loop);
		a.labelBinding(counted);
		MethodCode.Label proper = a.newLabel();
		a.aload(cursor);
		a.ifnull(proper);
		ClassEntry simpleError = cp.classEntry("java/lang/RuntimeException");
		a.new_(simpleError);
		a.dup();
		a.ldc(cp.stringEntry(ClosRegistry.APPLY_IMPROPER_LIST_MESSAGE));
		a.invokespecial(cp.methodRef(simpleError, "<init>", "(Ljava/lang/String;)V"));
		a.athrow();
		a.labelBinding(proper);
		a.iload(shape);
		if (named) {
			// the operator bits above ARITY_OPERATOR_SHIFT shifted out first
			a.loadConstant(Integer.SIZE - ARITY_OPERATOR_SHIFT);
			a.ishl();
			a.loadConstant(Integer.SIZE - ARITY_OPERATOR_SHIFT + 1);
		}
		else {
			a.loadConstant(1);
		}
		a.iushr();
		a.istore(required);
		// a &rest tail makes the required count a lower bound
		a.iload(shape);
		a.loadConstant(1);
		a.iand();
		a.ifne(variadic);
		a.iload(got);
		a.iload(required);
		a.if_icmpeq(ok);
		a.goto_(bad);
		a.labelBinding(variadic);
		a.iload(got);
		a.iload(required);
		a.if_icmpge(ok);
		a.labelBinding(bad);
		a.new_(runtimeEx);
		a.dup();
		a.iload(shape);
		a.iload(got);
		a.invokestatic(msgRef);
		a.invokespecial(exCtor);
		a.athrow();
		a.labelBinding(ok);
		a.return_();
		return a;
	}

	/**
	 * {@code _arityMsg(shape, got)}: the text, assembled out of the very constants
	 * {@link ClosRegistry#arityMessage} composes, so the compiled wording cannot drift
	 * from the interpreter's. With {@code nameChunks} the shape may carry an operator
	 * ({@link JvmArityOperators}), whose name is read out of the newline-joined names and
	 * stands where {@code Function} would; without, the body is the one a build that
	 * named nothing emitted, byte for byte. One chunk reads its joined constant as
	 * before, on its chunk's separator (the newline it always was unless an entry holds
	 * one); past one chunk the names ride a constant each and {@code _arityOp} answers
	 * the entry, so the single-chunk emission stays byte for byte.
	 */
	private static MethodCode buildArityMsgBody(ConstantPool cp, ClassEntry stringClass, List<String> nameChunks,
			List<String> nameSeparators, boolean declared, @org.jspecify.annotations.Nullable MethodRefEntry opRef) {
		ClassEntry sb = cp.classEntry("java/lang/StringBuilder");
		MethodRefEntry sbInit = cp.methodRef(sb, "<init>", "()V");
		MethodRefEntry appendStr = cp.methodRef(sb, "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;");
		MethodRefEntry appendInt = cp.methodRef(sb, "append", "(I)Ljava/lang/StringBuilder;");
		MethodRefEntry toString = cp.methodRef(sb, "toString", "()Ljava/lang/String;");
		MethodCode code = new MethodCode();
		boolean named = !nameChunks.isEmpty();
		// required = shape >>> 1, the operator bits shifted out first when there are any
		code.iload(0);
		if (named) {
			code.loadConstant(Integer.SIZE - ARITY_OPERATOR_SHIFT);
			code.ishl();
			code.loadConstant(Integer.SIZE - ARITY_OPERATOR_SHIFT + 1);
		}
		else {
			code.iconst_1();
		}
		code.iushr();
		code.istore(3);
		code.new_(sb);
		code.dup();
		code.invokespecial(sbInit);
		code.astore(2);
		if (named) {
			// operator = shape >>> ARITY_OPERATOR_SHIFT; 0 reports as "Function"
			int operator = 4;
			code.iload(0);
			code.loadConstant(ARITY_OPERATOR_SHIFT);
			code.iushr();
			code.dup();
			code.istore(operator);
			MethodCode.Label ifNamed = code.newLabel();
			code.ifne(ifNamed);
			emitArityAppend(code, cp, appendStr, ClosRegistry.ARITY_MESSAGE_PREFIX);
			MethodCode.Label toJoin = code.newLabel();
			code.goto_(toJoin);
			code.labelBinding(ifNamed);
			if (opRef != null) {
				emitChunkedArityName(code, cp, stringClass, appendStr, appendInt, toString, operator, declared, opRef);
			}
			else if (declared) {
				emitDeclaredArityMessage(code, cp, stringClass, appendStr, appendInt, toString, nameChunks.get(0),
						nameSeparators.get(0), operator);
			}
			else {
				// sb.append(NAMES.split(sep)[operator - 1]).append(" expects ")
				code.aload(2);
				code.ldc(cp.stringEntry(nameChunks.get(0)));
				code.ldc(cp.stringEntry(nameSeparators.get(0)));
				code.invokevirtual(cp.methodRef(stringClass, "split", "(Ljava/lang/String;)[Ljava/lang/String;"));
				code.iload(operator);
				code.iconst_1();
				code.isub();
				code.aaload();
				code.invokevirtual(appendStr);
				code.pop();
			}
			emitArityAppend(code, cp, appendStr, ClosRegistry.ARITY_VERB);
			code.labelBinding(toJoin);
		}
		else {
			emitArityAppend(code, cp, appendStr, ClosRegistry.ARITY_MESSAGE_PREFIX);
		}
		// a &rest tail makes the count a lower bound
		code.iload(0);
		code.iconst_1();
		code.iand();
		MethodCode.Label notVariadic = code.newLabel();
		code.ifeq(notVariadic);
		emitArityAppend(code, cp, appendStr, ClosRegistry.ARITY_AT_LEAST);
		code.labelBinding(notVariadic);
		code.aload(2);
		code.iload(3);
		code.invokevirtual(appendInt);
		code.pop();
		emitArityAppend(code, cp, appendStr, ClosRegistry.ARITY_ARGUMENT);
		code.iload(3);
		code.iconst_1();
		MethodCode.Label singular = code.newLabel();
		code.if_icmpeq(singular);
		emitArityAppend(code, cp, appendStr, ClosRegistry.ARITY_PLURAL);
		code.labelBinding(singular);
		emitArityAppend(code, cp, appendStr, ClosRegistry.ARITY_MESSAGE_INFIX);
		code.aload(2);
		code.iload(1);
		code.invokevirtual(appendInt);
		code.pop();
		code.aload(2);
		code.invokevirtual(toString);
		code.areturn();
		return code;
	}

	/**
	 * The named arm of {@code _arityMsg} for a registry holding declared reports
	 * ({@link JvmArityOperators}): a declared entry returns
	 * {@code names[prefix - 1] + got + suffix} from here; an operator name is appended,
	 * as the arm without any declared entry does, for the {@code " expects "} tail.
	 * Locals: 5 = the split names, 6 = the entry.
	 */
	private static void emitDeclaredArityMessage(MethodCode code, ConstantPool cp, ClassEntry stringClass,
			MethodRefEntry appendStr, MethodRefEntry appendInt, MethodRefEntry toString, String joined,
			String separator, int operator) {
		int names = 5, entry = 6;
		MethodRefEntry charAt = cp.methodRef(stringClass, "charAt", "(I)C");
		code.ldc(cp.stringEntry(joined));
		code.ldc(cp.stringEntry(separator));
		code.invokevirtual(cp.methodRef(stringClass, "split", "(Ljava/lang/String;)[Ljava/lang/String;"));
		code.astore(names);
		code.aload(names);
		code.iload(operator);
		code.iconst_1();
		code.isub();
		code.aaload();
		code.astore(entry);
		// if (entry.charAt(0) == DECLARED_MARK)
		// return sb.append(names[entry.charAt(1) -
		// 1]).append(got).append(entry.substring(2))
		MethodCode.Label operatorName = code.newLabel();
		code.aload(entry);
		code.loadConstant(0);
		code.invokevirtual(charAt);
		code.loadConstant(JvmArityOperators.DECLARED_MARK);
		code.if_icmpne(operatorName);
		code.aload(2);
		code.aload(names);
		code.aload(entry);
		code.iconst_1();
		code.invokevirtual(charAt);
		code.iconst_1();
		code.isub();
		code.aaload();
		code.invokevirtual(appendStr);
		code.iload(1);
		code.invokevirtual(appendInt);
		code.aload(entry);
		code.loadConstant(2);
		code.invokevirtual(cp.methodRef(stringClass, "substring", "(I)Ljava/lang/String;"));
		code.invokevirtual(appendStr);
		code.invokevirtual(toString);
		code.areturn();
		code.labelBinding(operatorName);
		code.aload(2);
		code.aload(entry);
		code.invokevirtual(appendStr);
		code.pop();
	}

	/**
	 * What joins the operator names {@code _arityMsg} splits: no operator name holds a
	 * newline, and a one-character non-metacharacter pattern is {@code String.split}'s
	 * regex-free path. A chunk with an entry holding one joins on the separator
	 * {@link #chooseAritySeparator} picks instead (g53: a declared entry embeds its
	 * prefix's index as one {@code char}, so the 10th distinct string to register puts a
	 * raw newline in the entry).
	 */
	private static final String ARITY_OPERATOR_SEPARATOR = "\n";

	/** {@code sb.append(<literal>)} inside {@code _arityMsg}, discarding the builder. */
	private static void emitArityAppend(MethodCode code, ConstantPool cp, MethodRefEntry appendStr, String text) {
		code.aload(2);
		code.ldc(cp.stringEntry(text));
		code.invokevirtual(appendStr);
		code.pop();
	}

	/**
	 * The named arm of {@code _arityMsg} for a registry past one joined constant: the
	 * entry is {@code _arityOp(operator)} however many constants the names ride. Shaped
	 * exactly like the single-chunk arm, so the operand-stack discipline matches it: the
	 * entry load leaves nothing behind, and an operator name is appended for the
	 * {@code " expects "} tail the caller emits. Locals: 6 = the entry.
	 */
	private static void emitChunkedArityName(MethodCode code, ConstantPool cp, ClassEntry stringClass,
			MethodRefEntry appendStr, MethodRefEntry appendInt, MethodRefEntry toString, int operator, boolean declared,
			MethodRefEntry opRef) {
		int entry = 6;
		MethodRefEntry charAt = cp.methodRef(stringClass, "charAt", "(I)C");
		// entry = _arityOp(operator)
		code.iload(operator);
		code.invokestatic(opRef);
		code.astore(entry);
		if (!declared) {
			code.aload(2);
			code.aload(entry);
			code.invokevirtual(appendStr);
			code.pop();
			return;
		}
		// if (entry.charAt(0) == DECLARED_MARK)
		// return
		// sb.append(_arityOp(entry.charAt(1))).append(got).append(entry.substring(2))
		MethodCode.Label operatorName = code.newLabel();
		code.aload(entry);
		code.loadConstant(0);
		code.invokevirtual(charAt);
		code.loadConstant(JvmArityOperators.DECLARED_MARK);
		code.if_icmpne(operatorName);
		code.aload(2);
		code.aload(entry);
		code.iconst_1();
		code.invokevirtual(charAt);
		code.invokestatic(opRef);
		code.invokevirtual(appendStr);
		code.iload(1);
		code.invokevirtual(appendInt);
		code.aload(entry);
		code.loadConstant(2);
		code.invokevirtual(cp.methodRef(stringClass, "substring", "(I)Ljava/lang/String;"));
		code.invokevirtual(appendStr);
		code.invokevirtual(toString);
		code.areturn();
		code.labelBinding(operatorName);
		code.aload(2);
		code.aload(entry);
		code.invokevirtual(appendStr);
		code.pop();
	}

	/** {@code _arityOp(int index)}: the 1-based operator name the index names. */
	static final String ARITY_OP_NAME = "_arityOp";

	static final String ARITY_OP_DESC = "(I)Ljava/lang/String;";

	/**
	 * The most modified UTF-8 bytes one newline-joined operator-names chunk holds: one
	 * {@code CONSTANT_Utf8} holds 65,535, so every chunk stays under it with headroom to
	 * spare, whatever the program's size (the {@code _arityErr} tables chunk the same
	 * way).
	 */
	static final int ARITY_NAMES_CHUNK_UTF8 = 60_000;

	/**
	 * One chunk of joined operator names with the separator it joins on: a chunk whose
	 * entries hold no newline joins on {@link #ARITY_OPERATOR_SEPARATOR}, a chunk with an
	 * entry holding one (g53: a declared entry embeds its prefix's index as one
	 * {@code char}) on a separator no entry of it holds, so the split still recovers
	 * every entry exactly.
	 *
	 * @param chunks the joined chunk constants, covering the names contiguously in order
	 * @param separators the separator each chunk joins on, parallel to {@code chunks}
	 */
	static record ArityNameChunks(List<String> chunks, List<String> separators) {
	}

	/**
	 * The operator names split into chunks of at most {@link #ARITY_NAMES_CHUNK_UTF8}
	 * joined bytes each: every chunk's constant stays under one {@code CONSTANT_Utf8} by
	 * construction, and the single chunk of a registry one joined constant holds is that
	 * join on {@link #ARITY_OPERATOR_SEPARATOR} (no entry holds one), so the single-chunk
	 * {@code _arityMsg} emission stays byte for byte.
	 * @param operatorNames the registry's names in index order
	 * @return the chunks, covering the names contiguously in order
	 */
	static List<String> arityNameChunks(List<String> operatorNames) {
		return arityNameChunkData(operatorNames).chunks();
	}

	/**
	 * {@link #arityNameChunks} with the separator each chunk joins on. The split points
	 * are budgeted on a one-byte gap, which every separator chosen here takes unless a
	 * chunk holds every one-byte candidate: a wider separator re-splits its chunk's
	 * entries on its true width, so its constants still fit.
	 * @param operatorNames the registry's names in index order
	 * @return the chunks with their separators
	 */
	static ArityNameChunks arityNameChunkData(List<String> operatorNames) {
		List<List<String>> entryChunks = new ArrayList<>();
		List<String> current = new ArrayList<>();
		int length = 0;
		for (String entry : operatorNames) {
			int grown = current.isEmpty() ? modifiedUtf8Length(entry) : length + 1 + modifiedUtf8Length(entry);
			if (!current.isEmpty() && grown > ARITY_NAMES_CHUNK_UTF8) {
				entryChunks.add(current);
				current = new ArrayList<>();
				length = 0;
				grown = modifiedUtf8Length(entry);
			}
			current.add(entry);
			length = grown;
		}
		if (!current.isEmpty()) {
			entryChunks.add(current);
		}
		List<String> chunks = new ArrayList<>();
		List<String> separators = new ArrayList<>();
		for (List<String> entries : entryChunks) {
			String separator = chooseAritySeparator(entries);
			int width = modifiedUtf8Length(separator);
			if (width == 1) {
				chunks.add(String.join(separator, entries));
				separators.add(separator);
				continue;
			}
			for (List<String> sub : splitArityEntries(entries, width)) {
				chunks.add(String.join(separator, sub));
				separators.add(separator);
			}
		}
		return new ArityNameChunks(List.copyOf(chunks), List.copyOf(separators));
	}

	/**
	 * The entries split into chunks of at most {@link #ARITY_NAMES_CHUNK_UTF8} joined
	 * bytes each.
	 */
	private static List<List<String>> splitArityEntries(List<String> entries, int separatorWidth) {
		List<List<String>> chunks = new ArrayList<>();
		List<String> current = new ArrayList<>();
		int length = 0;
		for (String entry : entries) {
			int grown = current.isEmpty() ? modifiedUtf8Length(entry)
					: length + separatorWidth + modifiedUtf8Length(entry);
			if (!current.isEmpty() && grown > ARITY_NAMES_CHUNK_UTF8) {
				chunks.add(current);
				current = new ArrayList<>();
				length = 0;
				grown = modifiedUtf8Length(entry);
			}
			current.add(entry);
			length = grown;
		}
		if (!current.isEmpty()) {
			chunks.add(current);
		}
		return chunks;
	}

	/**
	 * The separator a names chunk joins on: {@link #ARITY_OPERATOR_SEPARATOR} when no
	 * entry holds one, so every registry that always split back joins exactly as before;
	 * else the first single-character {@code String.split} pattern no entry holds,
	 * control characters first so the refusal path keeps a regex-free split. Never NUL (a
	 * leading one splits off an empty head and shifts every index), never a regex
	 * metacharacter, never a surrogate half. A chunk holds
	 * {@link #ARITY_NAMES_CHUNK_UTF8} bytes at most, fewer characters than the candidate
	 * pool, so one is always absent.
	 * @param entries the chunk's entries in order
	 * @return the separator joining them
	 */
	private static String chooseAritySeparator(List<String> entries) {
		if (entries.stream().noneMatch(entry -> entry.indexOf('\n') >= 0)) {
			return ARITY_OPERATOR_SEPARATOR;
		}
		for (int c = 1; c < 0x80; c++) {
			if (".$|()[{^?*+\\".indexOf(c) >= 0) {
				continue;
			}
			char candidate = (char) c;
			if (entries.stream().noneMatch(entry -> entry.indexOf(candidate) >= 0)) {
				return String.valueOf(candidate);
			}
		}
		for (int c = 0x80; c <= 0xFFFF; c++) {
			if (c >= 0xD800 && c <= 0xDFFF) {
				continue;
			}
			char candidate = (char) c;
			if (entries.stream().noneMatch(entry -> entry.indexOf(candidate) >= 0)) {
				return String.valueOf(candidate);
			}
		}
		throw new IllegalStateException("arity names chunk holds every separator candidate");
	}

	/**
	 * {@code _arityOp(index)}: the name the 1-based operator index names, reading it out
	 * of whichever chunk's range holds it, each chunk split on its own separator. Emitted
	 * only past one chunk; the refusal path alone calls it, so a call with the right
	 * count costs nothing.
	 * @param chunks the {@link #arityNameChunks} chunks
	 * @param separators the separator each chunk joins on, parallel to {@code chunks}
	 * @param cp the constant pool
	 * @param stringClass the {@code String} class constant
	 * @return the helper body
	 */
	private static MethodCode buildArityOpBody(List<String> chunks, List<String> separators, ConstantPool cp,
			ClassEntry stringClass) {
		MethodRefEntry split = cp.methodRef(stringClass, "split", "(Ljava/lang/String;)[Ljava/lang/String;");
		// The 1-based global index each chunk starts at.
		List<Integer> starts = new ArrayList<>();
		int start = 1;
		for (int k = 0; k < chunks.size(); k++) {
			starts.add(start);
			start += countChunkEntries(chunks.get(k), separators.get(k));
		}
		MethodCode code = new MethodCode();
		for (int k = 0; k + 1 < chunks.size(); k++) {
			MethodCode.Label next = code.newLabel();
			code.iload(0);
			emitArityInt(code, cp, starts.get(k + 1) - 1);
			code.if_icmpgt(next);
			emitArityOpLookup(code, chunks.get(k), separators.get(k), starts.get(k), cp, stringClass, split);
			code.labelBinding(next);
		}
		emitArityOpLookup(code, chunks.get(chunks.size() - 1), separators.get(chunks.size() - 1),
				starts.get(chunks.size() - 1), cp, stringClass, split);
		return code;
	}

	/**
	 * One {@code _arityOp} lookup: the chunk's split names indexed by the global 1-based
	 * index in local 0 less the chunk's start, and a return of the entry.
	 * @param code the body under construction
	 * @param chunk the joined chunk
	 * @param separator the separator the chunk joins on
	 * @param start the chunk's 1-based global first index
	 * @param cp the constant pool
	 * @param stringClass the {@code String} class constant
	 * @param split the {@code String.split} reference
	 */
	private static void emitArityOpLookup(MethodCode code, String chunk, String separator, int start, ConstantPool cp,
			ClassEntry stringClass, MethodRefEntry split) {
		code.ldc(cp.stringEntry(chunk));
		code.ldc(cp.stringEntry(separator));
		code.invokevirtual(split);
		code.iload(0);
		if (start != 1) {
			emitArityInt(code, cp, start - 1);
			code.isub();
		}
		code.iconst_1();
		code.isub();
		code.aaload();
		code.areturn();
	}

	/** The entries one joined chunk holds: its separators plus one. */
	private static int countChunkEntries(String chunk, String separator) {
		char sep = separator.charAt(0);
		int count = 1;
		for (int i = 0; i < chunk.length(); i++) {
			if (chunk.charAt(i) == sep) {
				count++;
			}
		}
		return count;
	}

	/**
	 * {@code _arityErr(funcId, got)}: read the callee's shape out of the table and throw.
	 * A funcId the table does not cover answers nil, which is what the no-match arm did
	 * before it reported anything -- such an id can only come from a corrupted function
	 * value, and a report is not worth turning that into a throw.
	 */
	private static MethodCode buildArityErrBody(SortedMap<Integer, Integer> shapes, ConstantPool cp,
			ClassEntry stringClass, ClassEntry runtimeEx, MethodRefEntry exCtor, MethodRefEntry msgRef) {
		MethodCode code = new MethodCode();
		MethodCode.Label answerNil = code.newLabel();
		int base = shapes.isEmpty() ? 0 : shapes.firstKey();
		int span = shapes.isEmpty() ? 0 : shapes.lastKey() - base + 1;
		if (span > 0) {
			List<ArityErrChunk> chunks = arityErrChunks(shapes, base, span);
			code.iload(0);
			if (base != 0) {
				emitArityInt(code, cp, base);
				code.isub();
			}
			code.istore(2);
			code.iload(2);
			code.iflt(answerNil);
			if (chunks.size() == 1 && span <= ARITY_TABLE_MAX_SPAN) {
				// The span one table covers: the emission is what it always was,
				// byte for byte.
				code.iload(2);
				emitArityInt(code, cp, span);
				code.if_icmpge(answerNil);
				emitArityErrLookup(code, chunks.get(0), 2, 2, 0, base, answerNil, cp, stringClass, runtimeEx, exCtor,
						msgRef);
			}
			else {
				// A span past one table: each chunk answers its own funcId range, so
				// every value-path arity miss still reports in its words.
				for (int k = 0; k < chunks.size(); k++) {
					ArityErrChunk chunk = chunks.get(k);
					MethodCode.Label next = k + 1 < chunks.size() ? code.newLabel() : answerNil;
					code.iload(2);
					emitArityInt(code, cp, chunk.offset() + chunk.length());
					code.if_icmpge(next);
					emitArityErrLookup(code, chunk, 2, 3, 2, chunk.offset(), answerNil, cp, stringClass, runtimeEx,
							exCtor, msgRef);
					if (k + 1 < chunks.size()) {
						code.labelBinding(next);
					}
				}
			}
		}
		code.labelBinding(answerNil);
		code.aconst_null();
		code.areturn();
		return code;
	}

	/**
	 * One {@code _arityErr} table chunk: the funcIds {@code [offset, offset + length)}
	 * (relative to the table's base) with their table and operator constants.
	 */
	static record ArityErrChunk(int offset, int length, String table,
			@org.jspecify.annotations.Nullable String operators, boolean named) {
	}

	/**
	 * The funcId span tabled in chunks of at most {@link #ARITY_TABLE_CHUNK_SPAN}: each
	 * chunk's table and operator constants stay under one {@code CONSTANT_Utf8} by
	 * construction (a cell takes at most three bytes, an operator char at most three),
	 * whatever the program's size. One chunk for a span one table covers; the single
	 * table's emission stays byte for byte.
	 * @param shapes the dispatchable callee shapes by funcId
	 * @param base the lowest funcId the table covers
	 * @param span the funcId count it covers
	 * @return the chunks, covering {@code [0, span)} contiguously from the base
	 */
	static List<ArityErrChunk> arityErrChunks(SortedMap<Integer, Integer> shapes, int base, int span) {
		List<ArityErrChunk> chunks = new ArrayList<>();
		for (int start = 0; start < span; start += ARITY_TABLE_CHUNK_SPAN) {
			int end = Math.min(span, start + ARITY_TABLE_CHUNK_SPAN);
			// More operators than a cell's nine bits hold (a program whose functions
			// declare their own reports names one per function): the indices move to a
			// table of their own, one char per funcId, while it fits one constant.
			boolean wide = false;
			for (int i = start; i < end; i++) {
				Integer shape = shapes.get(base + i);
				if (shape != null && (shape >>> ARITY_OPERATOR_SHIFT) > ARITY_TABLE_MAX_OPERATOR) {
					wide = true;
					break;
				}
			}
			String operators = null;
			if (wide) {
				StringBuilder names = new StringBuilder(end - start);
				for (int i = start; i < end; i++) {
					Integer shape = shapes.get(base + i);
					names.append((char) (shape == null || arityTableCell(shape) == ARITY_TABLE_NONE ? 0
							: shape >>> ARITY_OPERATOR_SHIFT));
				}
				if (modifiedUtf8Length(names) <= MAX_CONSTANT_UTF8) {
					operators = names.toString();
				}
			}
			StringBuilder table = new StringBuilder(end - start);
			boolean named = false;
			for (int i = start; i < end; i++) {
				Integer shape = shapes.get(base + i);
				int cell = shape == null ? ARITY_TABLE_NONE
						: arityTableCell(operators != null ? shape & ((1 << ARITY_OPERATOR_SHIFT) - 1) : shape);
				named |= cell > ARITY_TABLE_NONE;
				table.append((char) cell);
			}
			chunks.add(new ArityErrChunk(start, end - start, table.toString(), operators, named));
		}
		return chunks;
	}

	/**
	 * One {@code _arityErr} table lookup: the cell of the funcId in {@code indexSlot}
	 * (relative to the table's base) read out of the chunk's table into {@code charSlot},
	 * and a throw of the shape it names -- a miss answered nil by the caller.
	 * @param code the body under construction
	 * @param chunk the chunk tabled
	 * @param indexSlot the local holding the funcId relative to the table's base
	 * @param charSlot the local taking the cell
	 * @param operatorsSlot the local holding the funcId the operators table reads (the
	 * raw parameter where the cell clobbered the index, the index itself otherwise)
	 * @param operatorsSub what to subtract from it (the base, or the chunk's offset)
	 * @param answerNil the miss arm
	 * @param cp the constant pool
	 * @param stringClass the {@code String} class constant
	 * @param runtimeEx the exception class thrown
	 * @param exCtor its message constructor
	 * @param msgRef the message builder
	 */
	private static void emitArityErrLookup(MethodCode code, ArityErrChunk chunk, int indexSlot, int charSlot,
			int operatorsSlot, int operatorsSub, MethodCode.Label answerNil, ConstantPool cp, ClassEntry stringClass,
			ClassEntry runtimeEx, MethodRefEntry exCtor, MethodRefEntry msgRef) {
		MethodRefEntry charAt = cp.methodRef(stringClass, "charAt", "(I)C");
		code.ldc(cp.stringEntry(chunk.table()));
		code.iload(indexSlot);
		if (chunk.offset() != 0) {
			emitArityInt(code, cp, chunk.offset());
			code.isub();
		}
		code.invokevirtual(charAt);
		code.istore(charSlot);
		code.iload(charSlot);
		code.loadConstant(ARITY_TABLE_NONE);
		code.if_icmpeq(answerNil);
		code.new_(runtimeEx);
		code.dup();
		if (chunk.operators() != null) {
			// shape = OPERATORS.charAt(funcId - base - offset) << 16 | (cell - 1): the
			// id the table lookup clobbered reloaded, like the single table always did
			code.ldc(cp.stringEntry(chunk.operators()));
			code.iload(operatorsSlot);
			if (operatorsSub != 0) {
				emitArityInt(code, cp, operatorsSub);
				code.isub();
			}
			code.invokevirtual(charAt);
			code.loadConstant(ARITY_OPERATOR_SHIFT);
			code.ishl();
			code.iload(charSlot);
			code.iconst_1();
			code.isub();
			code.ior();
		}
		else if (chunk.named()) {
			// shape = (cell >>> 7) << 16 | ((cell & 0x7F) - 1)
			code.iload(charSlot);
			code.loadConstant(ARITY_TABLE_OPERATOR_SHIFT);
			code.iushr();
			code.loadConstant(ARITY_OPERATOR_SHIFT);
			code.ishl();
			code.iload(charSlot);
			code.loadConstant((1 << ARITY_TABLE_OPERATOR_SHIFT) - 1);
			code.iand();
			code.iconst_1();
			code.isub();
			code.ior();
		}
		else {
			code.iload(charSlot);
			code.iconst_1();
			code.isub();
		}
		code.iload(1);
		code.invokestatic(msgRef);
		code.invokespecial(exCtor);
		code.athrow();
	}

	/**
	 * An int on the stack in its shortest form: {@code iconst} / {@code bipush} /
	 * {@code sipush} in the short range (what {@link MethodCode#loadConstant(int)}
	 * takes), an {@code ldc} of an {@code Integer} entry past it -- a chunk boundary or
	 * base past the short range still loads.
	 */
	private static void emitArityInt(MethodCode code, ConstantPool cp, int value) {
		if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
			code.loadConstant(value);
		}
		else {
			code.ldc(cp.entries().intEntry(value));
		}
	}

	/**
	 * The {@code _arityErr} table cell of a callee shape
	 * ({@link JvmArityOperators#shape}): {@code shape + 1} in the low seven bits and the
	 * operator index above them, or {@link #ARITY_TABLE_NONE} for a shape too wide to fit
	 * -- such a callee answers nil rather than a report. An operator index past the nine
	 * bits left drops the name, not the report.
	 */
	private static int arityTableCell(int shape) {
		int plain = (shape & ((1 << ARITY_OPERATOR_SHIFT) - 1)) + 1;
		if (plain >= ARITY_TABLE_NONE) {
			return ARITY_TABLE_NONE;
		}
		int operator = shape >>> ARITY_OPERATOR_SHIFT;
		return operator <= ARITY_TABLE_MAX_OPERATOR ? operator << ARITY_TABLE_OPERATOR_SHIFT | plain : plain;
	}

	/** The most bytes one {@code CONSTANT_Utf8} entry holds. */
	private static final int MAX_CONSTANT_UTF8 = 65_535;

	/** The class file's modified UTF-8 length of the text. */
	private static int modifiedUtf8Length(CharSequence text) {
		int length = 0;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			length += c != 0 && c < 0x80 ? 1 : c < 0x800 ? 2 : 3;
		}
		return length;
	}

	/**
	 * One dispatch target: the funcId to match and the body that calls it, ending in
	 * {@code areturn}. The body is a block of its own whose branches (a spread case's
	 * nil-passing car/cdr steps) land inside it, so it can be spliced at any position in
	 * the search tree ({@link MethodCode#append}).
	 */
	private record Case(int funcId, MethodCode body) {
	}

	/**
	 * Emits the search tree over {@code cases[lo..hi]} (sorted by funcId): each internal
	 * node compares the id against the midpoint and jumps to the right half, each leaf
	 * compares for equality and splices the case body; a leaf's mismatch jumps to
	 * {@code miss}, the caller's default arm. This is what keeps an indirect call's cost
	 * logarithmic in the number of callables of that arity rather than linear in it: the
	 * previous if-else chain walked an average of half the callables per call, so merely
	 * loading another class-defining library taxed every hot indirect call in the
	 * program.
	 */
	private static void emitDispatchTree(MethodCode code, ConstantPool cp, List<Case> cases, int lo, int hi, int idSlot,
			MethodCode.Label miss) {
		if (lo > hi) {
			return;
		}
		if (lo == hi) {
			code.iload(idSlot);
			code.loadConstant(cp, cases.get(lo).funcId());
			code.if_icmpne(miss);
			code.append(cases.get(lo).body());
			return;
		}
		int mid = (lo + hi) >>> 1;
		code.iload(idSlot);
		code.loadConstant(cp, cases.get(mid).funcId());
		MethodCode.Label ifRight = code.newLabel();
		code.if_icmpgt(ifRight);
		emitDispatchTree(code, cp, cases, lo, mid, idSlot, miss);
		code.labelBinding(ifRight);
		emitDispatchTree(code, cp, cases, mid + 1, hi, idSlot, miss);
	}

	/** The dispatcher method name: per-arity, or the single spread one. */
	static String dispatcherName(int arity, boolean spread) {
		return spread ? "_invoke_v" : "_invoke_" + arity;
	}

	/**
	 * {@return the dispatcher method descriptor} The designator, then the {@code arity}
	 * arguments -- or, for the spread one, the argument list -- then the value-tail depth
	 * every case whose target may bounce passes on ({@link JvmTailBounce}): 0 from an
	 * ordinary call, the calling value tail's plus one from a value tail, the limit from
	 * the trampoline. The raw apply and the spread value tail share the spread one's.
	 * @param arity the argument count, ignored when {@code spread}
	 * @param spread whether the dispatcher takes the argument list
	 */
	static String dispatcherDesc(int arity, boolean spread) {
		return "(" + "Ljava/lang/Object;".repeat((spread ? 1 : arity) + 1) + "I)Ljava/lang/Object;";
	}

	/**
	 * One case of the spread dispatcher {@code _invoke_v(funcval, argList)}: reads the
	 * target's required parameters out of the argument list (slot 1), each physical
	 * optional its element or -- past the end of the list -- the UNSUPPLIED marker, and
	 * hands a variadic target the tail past them, which IS its physical rest parameter
	 * ({@link JvmPhysicalArgs#emitWalk}). Needs no scratch local -- the list walks down
	 * the stack -- so the case body is self-contained and can be spliced into any
	 * segment.
	 */
	private static Case renderSpreadCase(JvmLispCompiler.FunctionInfo fi,
			@org.jspecify.annotations.Nullable String name,
			@org.jspecify.annotations.Nullable DeclaredArityReport declared, int fvSlot, int depthSlot, ConstantPool cp,
			ClassEntry thisClass, ArityReporting arityReporting, JvmUnsupplied unsupplied) {
		MethodCode code = new MethodCode();
		int required = fi.required();
		int positional = fi.positional();
		// The count guard. A short list would otherwise BIND nil for the parameters it
		// does not reach and a long one would drop its tail, because the walk below is
		// car/cdr and both answer nil past the end -- neither of which is a dispatch
		// miss, so the shared no-match arm never sees it (ArityReporting). A built-in's
		// shape carries its operator index, past sipush range: that one constant is
		// pooled.
		if (arityReporting.chkRef() != null) {
			code.aload(1);
			int shape = java.util.Objects.requireNonNull(arityReporting.operators())
				.shape(required, fi.variadic(), name, declared);
			if (shape > Short.MAX_VALUE) {
				code.ldc(cp.entries().intEntry(shape));
			}
			else {
				code.loadConstant(shape);
			}
			code.invokestatic(arityReporting.chkRef());
		}
		if (fvSlot >= 0) {
			code.aload(fvSlot);
		}
		if (positional > 0 || fi.variadic()) {
			code.aload(1);
		}
		JvmPhysicalArgs.emitWalk(code, fi,
				JvmOperandTypeRuntime.self(cp, thisClass, JvmOperandTypeRuntime.CAR, JvmOperandTypeRuntime.FIELD_DESC),
				JvmOperandTypeRuntime.self(cp, thisClass, JvmOperandTypeRuntime.CDR, JvmOperandTypeRuntime.FIELD_DESC),
				positional > required ? unsupplied.optArgRef(cp, thisClass) : null);
		if (fi.bounceVisible()) {
			code.iload(depthSlot);
		}
		// A case runs only for a value some body made: the shake keeps the target for it
		// only while such a body is kept.
		code.invokestaticThroughValue(fi.methodref());
		code.areturn();
		return new Case(fi.funcId(), code);
	}

	// Renders one per-arity dispatch case body: "...; return f(...)". The arguments a
	// parameter takes are passed as they are, each physical optional the arity does not
	// reach as the UNSUPPLIED marker, and -- for a variadic target -- the args past the
	// optionals linked into a cons list (built in restSlot) as the trailing rest
	// parameter; fvSlot >= 0 marks a closure whose env array is passed first. A target
	// that may bounce takes the dispatcher's depth last.
	private static Case renderCase(JvmLispCompiler.FunctionInfo fi, int arity, int restSlot, int fvSlot, int depthSlot,
			ClassEntry objectClass, ConstantPool cp, ClassEntry thisClass, JvmUnsupplied unsupplied) {
		MethodCode code = new MethodCode();
		int positional = fi.positional();
		boolean surplus = fi.variadic() && arity > positional;
		if (surplus) {
			// rest = null; for (j = arity-1 .. positional) rest = new Object[]{a_j, rest}
			code.aconst_null();
			code.astore(restSlot);
			for (int j = arity - 1; j >= positional; j--) {
				code.iconst_2();
				code.anewarray(objectClass);
				code.dup();
				code.iconst_0();
				code.aload(j + 1);
				code.aastore();
				code.dup();
				code.iconst_1();
				code.aload(restSlot);
				code.aastore();
				code.astore(restSlot);
			}
		}
		if (fvSlot >= 0) {
			code.aload(fvSlot);
		}
		for (int i = 0; i < positional; i++) {
			if (i < arity) {
				code.aload(i + 1);
			}
			else {
				code.invokestatic(unsupplied.ref(cp, thisClass));
			}
		}
		if (surplus) {
			code.aload(restSlot);
		}
		else if (fi.variadic()) {
			// nothing past the optionals: the empty rest list
			code.aconst_null();
		}
		if (fi.bounceVisible()) {
			code.iload(depthSlot);
		}
		// A case runs only for a value some body made: the shake keeps the target for it
		// only while such a body is kept.
		code.invokestaticThroughValue(fi.methodref());
		code.areturn();
		return new Case(fi.funcId(), code);
	}

	/**
	 * Builds bytecode for _lispToString. Handles Long, Double, String, BigInteger[]
	 * (ratio), Object[] (cons or function), and fallback toString.
	 */
	static MethodCode buildLispToStringBody(ClassEntry longClass, ClassEntry doubleClass, ClassEntry stringClass,
			ClassEntry objectArrayClass, ClassEntry integerClass, MethodRefEntry longToString,
			MethodRefEntry doubleToString, FloatPrint floatPrint, MethodRefEntry objectToString,
			MethodRefEntry consToStringMethod, StringEntry nilStr, FuncPrint funcPrint, ClassEntry ratioArrayClass,
			MethodRefEntry stringConcat, StringEntry slashStr, ClassEntry charBoxClass, MethodRefEntry charPrin1Method,
			@org.jspecify.annotations.Nullable ClassEntry arrayListClass,
			@org.jspecify.annotations.Nullable MethodRefEntry arrayToStringMethod,
			@org.jspecify.annotations.Nullable MethodRefEntry strvMethod,
			@org.jspecify.annotations.Nullable JavaPrint javaPrint,
			@org.jspecify.annotations.Nullable BridgePrint ffiPrint,
			@org.jspecify.annotations.Nullable FuturePrint futurePrint,
			@org.jspecify.annotations.Nullable PackedPrint packedPrint,
			@org.jspecify.annotations.Nullable PackedIntPrint packedIntPrint,
			@org.jspecify.annotations.Nullable InstPrint instPrint, MethodRefEntry strEscMethod,
			@org.jspecify.annotations.Nullable HashPrint hashPrint,
			@org.jspecify.annotations.Nullable ComplexPrintRefs cplx) {
		MethodCode code = new MethodCode();
		// if (val == null) return "nil";
		code.aload(0);
		MethodCode.Label ifNonnull = code.newLabel();
		code.ifnonnull(ifNonnull);
		code.ldc(nilStr);
		code.areturn();

		// if (val instanceof Long) return ((Long)val).toString();
		code.labelBinding(ifNonnull);
		// if (val instanceof CompletableFuture) return "#<FUTURE>"; (only when the
		// program can create futures)
		emitFutureBranch(code, futurePrint);
		// if (val instanceof double[]) return
		// _arrayToString(_fvToGeneral(val)).replaceFirst(...#d...); and
		// if (val instanceof long[]) return _arrayToString(_ivToGeneral(val)); and
		// if (val instanceof ArrayList) return _arrayToString(val); (only when arrays
		// used; a mutable character vector instead renders via _strv, quote-framed like
		// the String branch)
		emitArrayBranch(code, arrayListClass, arrayToStringMethod, packedPrint, packedIntPrint, strvMethod, stringClass,
				null, null, strEscMethod, javaPrint);
		code.aload(0);
		code.instanceOf(longClass);
		MethodCode.Label ifNotLong = code.newLabel();
		code.ifeq(ifNotLong);
		code.aload(0);
		code.checkcast(longClass);
		code.invokevirtual(longToString);
		code.areturn();

		// if (val instanceof Double) return ((Double)val).toString().replace("E", "e");
		// (the FloatText lowercase-marker spelling, identical on every backend)
		code.labelBinding(ifNotLong);
		code.aload(0);
		code.instanceOf(doubleClass);
		MethodCode.Label ifNotDouble = code.newLabel();
		code.ifeq(ifNotDouble);
		code.aload(0);
		code.checkcast(doubleClass);
		code.invokevirtual(doubleToString);
		code.ldc(floatPrint.upperE());
		code.ldc(floatPrint.lowerE());
		code.invokevirtual(floatPrint.stringReplace());
		code.areturn();

		// if (val instanceof Float) return ((Float)val).toString().replace("E", "e");
		// A Float box exists only transiently while a packed single-float array prints
		// its elements at their f32 width (_fvToGeneralPrint); no Lisp value holds one.
		code.labelBinding(ifNotDouble);
		code.aload(0);
		code.instanceOf(floatPrint.floatClass());
		MethodCode.Label ifNotFloat = code.newLabel();
		code.ifeq(ifNotFloat);
		code.aload(0);
		code.checkcast(floatPrint.floatClass());
		code.invokevirtual(floatPrint.floatToString());
		code.ldc(floatPrint.upperE());
		code.ldc(floatPrint.lowerE());
		code.invokevirtual(floatPrint.stringReplace());
		code.areturn();

		// if (val instanceof String) return _strEsc((String)val);
		//
		// The quote-framed content still needs its embedded " and \ escaped before it can
		// be read back; _strEsc passes a bare symbol name through untouched.
		code.labelBinding(ifNotFloat);
		code.aload(0);
		code.instanceOf(stringClass);
		MethodCode.Label ifNotString = code.newLabel();
		code.ifeq(ifNotString);
		code.aload(0);
		code.checkcast(stringClass);
		code.invokestatic(strEscMethod);
		code.areturn();

		// if (val instanceof int[]) return _charPrin1(((int[])val)[0]);
		//
		// A CHARACTER on the JVM compile path is a length-1 int[] whose sole element is
		// the Unicode code point (see JvmEmitHelper.boxCodePoint/unboxCodePoint). The
		// discriminator is INSTANCEOF [I -- disjoint from Object[] (functions/cons),
		// BigInteger[] (ratios) and the packed double[]/float[] arrays -- so no earlier
		// branch consumes it.
		code.labelBinding(ifNotString);
		code.aload(0);
		code.instanceOf(charBoxClass);
		MethodCode.Label ifNotChar = code.newLabel();
		code.ifeq(ifNotChar);
		code.aload(0);
		code.checkcast(charBoxClass);
		code.iconst_0();
		code.iaload();
		code.invokestatic(charPrin1Method);
		code.areturn();

		// if (val instanceof BigInteger[]) -> "num/den" (must precede the Object[]
		// check: a ratio is also an Object[])
		code.labelBinding(ifNotChar);
		MethodCode.Label ifNotRatio = emitRatioToString(code, ratioArrayClass, objectToString, stringConcat, slashStr);

		// if (val instanceof RontoComplex) -> "#C(re im)" (complex-capable
		// programs only, so the travelling class stays out of every other
		// constant pool)
		code.labelBinding(ifNotRatio);
		if (cplx != null) {
			code.labelBinding(emitComplexToString(code, cplx, stringConcat));
		}

		// if (val instanceof Object[])
		code.aload(0);
		code.instanceOf(objectArrayClass);
		MethodCode.Label ifNotArray = code.newLabel();
		code.ifeq(ifNotArray);
		// Cast to Object[] and store in slot 1
		code.aload(0);
		code.checkcast(objectArrayClass);
		code.astore(1);
		// Check if arr.length > 0 && arr[0] instanceof Integer -> function value
		code.aload(1);
		code.arraylength();
		MethodCode.Label ifEmpty = code.newLabel();
		code.ifeq(ifEmpty);
		code.aload(1);
		code.iconst_0();
		code.aaload();
		code.instanceOf(integerClass);
		MethodCode.Label ifNotFunc = code.newLabel();
		code.ifeq(ifNotFunc);
		// It's a function value: #<function NAME> under a name, #<lambda> without one
		emitFuncValPrint(code, funcPrint);
		// Not a function: an instance (arr[0] is its String[] layout), else a cons list.
		// The empty-array escape jumps PAST the instance test, which probes arr[0].
		code.labelBinding(ifNotFunc);
		MethodCode.Label ifNotInst = emitInstanceBranch(code, instPrint, false);
		if (ifNotInst != null) {
			code.labelBinding(ifNotInst);
		}
		code.labelBinding(ifEmpty);
		code.aload(1);
		code.invokestatic(consToStringMethod);
		code.areturn();

		// "#<HASH-TABLE>" for a hash table, "#<java class>" for a wrapped host object
		// (java: interop), then val.toString()
		code.labelBinding(ifNotArray);
		emitHashTableBranch(code, hashPrint);
		emitDefaultTail(code, objectToString, javaPrint, ffiPrint);

		return code;
	}

	/**
	 * Builds {@code _strEsc(String s) -> String}: the {@code *print-escape*} = {@code t}
	 * rendering of one quote-framed string value.
	 *
	 * <p>
	 * The JVM compile path stores a string as its content framed in {@code "} characters
	 * and a symbol as its bare name, so the leading {@code "} is the discriminator: a
	 * value that does not start with one is a symbol and is routed to {@code _symEsc}
	 * ({@link #buildSymEscBody}) rather than returned verbatim. For a real string every
	 * {@code "} and {@code \} of the CONTENT is preceded by a {@code \} (CLHS 22.1.3.4 --
	 * the two syntax types the reader would otherwise choke on; a newline stays literal),
	 * so {@code (read-from-string (prin1-to-string s))} is {@code s} again. The escape
	 * set is the one {@code LispString.escape} applies on the interpreter.
	 *
	 * <p>
	 * The scan that decides whether anything needs escaping returns the argument
	 * unchanged in the common case; that fast path matters because {@code _lispToString}
	 * is also the JVM hash-table runtime's key function, not just the printer.
	 */
	static MethodCode buildStrEscBody(ConstantPool cp, MethodRefEntry stringLength, MethodRefEntry stringCharAt,
			MethodRefEntry stringIndexOf, MethodRefEntry stringIndexOfFrom, MethodRefEntry stringSubstring,
			MethodRefEntry stringReplace, MethodRefEntry stringConcat, MethodRefEntry symEscMethod) {
		MethodCode a = new MethodCode();
		int slotS = 0, slotN = 1;
		MethodCode.Label framed = a.newLabel();
		MethodCode.Label symbol = a.newLabel();
		MethodCode.Label returnAsIs = a.newLabel();
		MethodCode.Label escape = a.newLabel();
		// int n = s.length(); if (n < 2) goto symbol;
		a.aload(slotS);
		a.invokevirtual(stringLength);
		a.istore(slotN);
		a.iload(slotN);
		a.loadConstant(2);
		a.if_icmpge(framed);
		a.goto_(symbol);
		// if (s.charAt(0) != '"') goto symbol -- a symbol name, escaped by _symEsc
		a.labelBinding(framed);
		a.aload(slotS);
		a.loadConstant(0);
		a.invokevirtual(stringCharAt);
		a.loadConstant('"');
		a.if_icmpne(symbol);
		// Nothing to escape when the content holds no '\' and the only '"' at or after
		// index 1 is the closing frame: if (s.indexOf('\\') >= 0) goto escape;
		a.aload(slotS);
		a.loadConstant('\\');
		a.invokevirtual(stringIndexOf);
		a.ifge(escape);
		// if (s.indexOf('"', 1) != n - 1) goto escape;
		a.aload(slotS);
		a.loadConstant('"');
		a.loadConstant(1);
		a.invokevirtual(stringIndexOfFrom);
		a.iload(slotN);
		a.loadConstant(1);
		a.isub();
		a.if_icmpne(escape);
		a.labelBinding(returnAsIs);
		a.aload(slotS);
		a.areturn();
		// return "\"" + s.substring(1, n - 1).replace("\\", "\\\\").replace("\"", "\\\"")
		// + "\"" -- the backslash first, or the backslashes this very step introduces
		// would be escaped again.
		a.labelBinding(escape);
		a.ldc(cp.stringEntry("\""));
		a.aload(slotS);
		a.loadConstant(1);
		a.iload(slotN);
		a.loadConstant(1);
		a.isub();
		a.invokevirtual(stringSubstring);
		a.ldc(cp.stringEntry("\\"));
		a.ldc(cp.stringEntry("\\\\"));
		a.invokevirtual(stringReplace);
		a.ldc(cp.stringEntry("\""));
		a.ldc(cp.stringEntry("\\\""));
		a.invokevirtual(stringReplace);
		a.invokevirtual(stringConcat);
		a.ldc(cp.stringEntry("\""));
		a.invokevirtual(stringConcat);
		a.areturn();
		a.labelBinding(symbol);
		a.aload(slotS);
		a.invokestatic(symEscMethod);
		a.areturn();
		return a;
	}

	/**
	 * Builds {@code _slotKey(String name)}: a layout slot's bare name spelled as the
	 * keyword key an instance prints after {@code " :"}, {@code _symEsc(":" + name)}
	 * minus its leading colon -- the {@code :} makes the whole name a keyword's, so a
	 * colon inside it is no package marker (SBCL 2.2.9 writes {@code #S(KS :|a:b| 2)}
	 * under both escape modes).
	 * @param cp the constant pool
	 * @param stringConcat {@code String.concat(String)}
	 * @param symEsc {@code _symEsc(String)String}
	 * @return the method body
	 */
	static MethodCode buildSlotKeyBody(ConstantPool cp, MethodRefEntry stringConcat, MethodRefEntry symEsc) {
		MethodCode code = new MethodCode();
		code.ldc(cp.stringEntry(":"));
		code.aload(0);
		code.invokevirtual(stringConcat);
		code.invokestatic(symEsc);
		code.loadConstant(1);
		code.invokevirtual(cp.methodRef(cp.classEntry("java/lang/String"), "substring", "(I)Ljava/lang/String;"));
		code.areturn();
		return code;
	}

	/**
	 * Builds {@code _namedKeys(String[] layout)}: whether the layout's slot keys print as
	 * the type's name does ({@code LispLayout.Keys.NAME}) in a program where others' are
	 * keywords.
	 * @param named the fields of the layouts whose are
	 * @return the method body
	 */
	static MethodCode buildNamedKeysBody(List<FieldRefEntry> named) {
		MethodCode code = new MethodCode();
		MethodCode.Label yes = code.newLabel();
		for (FieldRefEntry layout : named) {
			code.aload(0);
			code.getstatic(layout);
			code.if_acmpeq(yes);
		}
		code.iconst_0();
		code.ireturn();
		if (!named.isEmpty()) {
			code.labelBinding(yes);
			code.iconst_1();
			code.ireturn();
		}
		return code;
	}

	/**
	 * What the raw {@code prin1} asks of a symbol's qualifier in a program that has the
	 * answers ({@code compiler.PackagePrinter}).
	 *
	 * @param bareP the program's {@code %pc-bare-p}, which says whether a qualifier is
	 * dropped, or null
	 * @param current the program's {@code %pc-current}: the package it is asked under,
	 * whose own symbols lose their qualifier. Null where {@code bareP} knows
	 */
	record QualifierAnswers(JvmTailBounce.@Nullable Callee bareP, JvmTailBounce.@Nullable Callee current) {

		/** Whether {@code bareP} takes the qualifier of an external symbol. */
		private boolean asksQualifier() {
			return this.bareP != null && this.bareP.parameters() == (this.current == null ? 2 : 3);
		}

	}

	/**
	 * Builds {@code _symEsc(String s) -> String} for a program that puts something in
	 * front of a symbol spelled bare: the text {@link #buildSymEscBody} answers, after
	 * what the program's {@code %pc-prefix} does.
	 */
	static MethodCode buildPrefixedSymEscBody(ConstantPool cp, MethodRefEntry text, JvmTailBounce.Callee prefix,
			MethodRefEntry stringLength, MethodRefEntry stringSubstring, MethodRefEntry stringConcat,
			ClassEntry stringClass, ClassEntry thisClass) {
		MethodCode a = new MethodCode();
		MethodCode.Label bare = a.newLabel();
		a.aload(0);
		prefix.call(a, cp, thisClass);
		a.astore(1);
		a.aload(1);
		a.ifnull(bare);
		// the characters between the quotes
		a.aload(1);
		a.checkcast(stringClass);
		a.astore(2);
		a.aload(2);
		a.loadConstant(1);
		a.aload(2);
		a.invokevirtual(stringLength);
		a.loadConstant(1);
		a.isub();
		a.invokevirtual(stringSubstring);
		a.aload(0);
		a.invokestatic(text);
		a.invokevirtual(stringConcat);
		a.areturn();
		a.labelBinding(bare);
		a.aload(0);
		a.invokestatic(text);
		a.areturn();
		return a;
	}

	/**
	 * Builds {@code _symEsc(String s) -> String}: the {@code *print-escape*} = {@code t}
	 * rendering of one bare symbol name (no package qualifier, no keyword/gensym marker
	 * -- {@code _lispToDisplayString}'s princ arm strips those before this method would
	 * ever see them, and prin1's callers hand it the whole name, marker included, but the
	 * marker characters ({@code :}, {@code #}) are constituent and upcase-invariant so
	 * they never trigger escaping here on their own). Wraps the name in {@code |...|},
	 * doubling every embedded {@code |} and {@code \}, when CLHS 22.1.3.3 says the bare
	 * spelling would not read back as itself: the empty name, a name holding a character
	 * the reader would not accept inside a bare symbol token, a name holding an ASCII
	 * lowercase letter, or a name a bare token would not read as a symbol
	 * ({@code LispSymbol.readsAsNoSymbol}'s mirror).
	 *
	 * <p>
	 * The lowercase check is scoped to ASCII {@code a}-{@code z} rather than the
	 * interpreter's exact-Unicode {@code Character.toUpperCase(char)} fold
	 * ({@code LispSymbol.needsEscape}'s Javadoc): the general fold's range table
	 * ({@code WasmCaseFoldRuntimeBuilder}'s JVM-side counterpart does not exist) would
	 * otherwise have to be reachable from every program that prints any symbol at all. A
	 * name whose only non-constituent characters are non-ASCII lowercase letters
	 * therefore prints unescaped here -- the same known, narrow gap as the interpreter's,
	 * kept identical on purpose. {@code quoteNames}: the program can hold a
	 * {@code cl-user} name starting with a double quote
	 * ({@code LispSymbol.clUserSpelling}), which prints bare too. {@code answers}: what
	 * the program answers of a qualifier, or null.
	 */
	static MethodCode buildSymEscBody(ConstantPool cp, MethodRefEntry stringLength, MethodRefEntry stringCharAt,
			MethodRefEntry stringIndexOf, MethodRefEntry stringIndexOfFrom, MethodRefEntry stringSubstring,
			MethodRefEntry stringReplace, MethodRefEntry stringConcat, MethodRefEntry stringEquals, boolean quoteNames,
			@Nullable QualifierAnswers answers, ClassEntry thisClass) {
		MethodCode a = new MethodCode();
		// locals: s = 0 (param), n = 1, prefixEnd = 2, i = 3, c = 4, idx = 5 (int),
		// tmp = 6 (String, the substring/concat scratch), and the shape of the member:
		// letterBefore = 7, digit = 8, dots = 9, potential = 10 (int); prefix = 11
		// (String, the qualifier text).
		int slotS = 0, slotN = 1, slotPrefixEnd = 2, slotI = 3, slotC = 4, slotIdx = 5, slotTmp = 6,
				slotLetterBefore = 7, slotDigit = 8, slotDots = 9, slotPotential = 10, slotPrefix = 11;
		MethodCode.Label checkSharpColon = a.newLabel();
		MethodCode.Label scanQualifier = a.newLabel();
		MethodCode.Label havePrefix = a.newLabel();
		MethodCode.Label loopTop = a.newLabel();
		MethodCode.Label doEscape = a.newLabel();
		MethodCode.Label returnAsIs = a.newLabel();
		MethodCode.Label notLower = a.newLabel();
		MethodCode.Label external = a.newLabel();
		MethodCode.Label internal = a.newLabel();
		// n = s.length();
		a.aload(slotS);
		a.invokevirtual(stringLength);
		a.istore(slotN);
		// prefixEnd: a keyword's ':' (LispSymbol.isKeyword), else an uninterned
		// symbol's "#:" marker, else a package qualifier's colon(s)
		// (LispSymbol.qualifierEnd) -- all printed verbatim, never escaped, exactly
		// like the interpreter's LispSymbol.print(). 0 when none apply.
		a.iload(slotN);
		a.ifeq(checkSharpColon);
		a.aload(slotS);
		a.loadConstant(0);
		a.invokevirtual(stringCharAt);
		a.loadConstant(':');
		a.if_icmpne(checkSharpColon);
		a.loadConstant(1);
		a.istore(slotPrefixEnd);
		a.goto_(havePrefix);
		a.labelBinding(checkSharpColon);
		a.iload(slotN);
		a.loadConstant(2);
		a.if_icmplt(scanQualifier);
		a.aload(slotS);
		a.loadConstant(0);
		a.invokevirtual(stringCharAt);
		a.loadConstant('#');
		a.if_icmpne(scanQualifier);
		a.aload(slotS);
		a.loadConstant(1);
		a.invokevirtual(stringCharAt);
		a.loadConstant(':');
		a.if_icmpne(scanQualifier);
		a.loadConstant(2);
		a.istore(slotPrefixEnd);
		a.goto_(havePrefix);
		a.labelBinding(scanQualifier);
		// idx = s.indexOf(':'); prefixEnd = (idx <= 0) ? 0
		// : (idx+1<n && s.charAt(idx+1)==':') ? idx+2 : idx+1
		a.aload(slotS);
		a.loadConstant(':');
		a.invokevirtual(stringIndexOf);
		a.istore(slotIdx);
		a.iload(slotIdx);
		MethodCode.Label idxLe = a.newLabel();
		a.ifle(idxLe);
		a.iload(slotIdx);
		a.loadConstant(1);
		a.iadd();
		a.iload(slotN);
		MethodCode.Label notDoubleColon = a.newLabel();
		a.if_icmpge(notDoubleColon);
		a.aload(slotS);
		a.iload(slotIdx);
		a.loadConstant(1);
		a.iadd();
		a.invokevirtual(stringCharAt);
		a.loadConstant(':');
		a.if_icmpne(notDoubleColon);
		a.iload(slotIdx);
		a.loadConstant(2);
		a.iadd();
		a.istore(slotPrefixEnd);
		a.goto_(answers == null ? havePrefix : internal);
		a.labelBinding(notDoubleColon);
		a.iload(slotIdx);
		a.loadConstant(1);
		a.iadd();
		a.istore(slotPrefixEnd);
		a.goto_(answers == null ? havePrefix : external);
		if (answers != null) {
			// if (<it prints bare>)
			// { s = s.substring(prefixEnd); n = s.length(); prefixEnd = 0; }
			a.labelBinding(external);
			if (answers.asksQualifier()) {
				// tmp = the qualifier as a string of the program's
				a.ldc(cp.stringEntry("\""));
				a.aload(slotS);
				a.loadConstant(0);
				a.iload(slotIdx);
				a.invokevirtual(stringSubstring);
				a.invokevirtual(stringConcat);
				a.ldc(cp.stringEntry("\""));
				a.invokevirtual(stringConcat);
				a.astore(slotTmp);
				MethodCode.Label ask = a.newLabel();
				a.goto_(ask);
				a.labelBinding(internal);
				a.aconst_null();
				a.astore(slotTmp);
				a.labelBinding(ask);
			}
			else {
				a.labelBinding(internal);
			}
			JvmTailBounce.Callee current = answers.current();
			if (current != null) {
				// own = (":" + s.substring(0, idx)).equals(<the package, if asked>) ? s
				// : null
				MethodCode.Label other = a.newLabel();
				current.call(a, cp, thisClass);
				a.astore(slotPrefix);
				a.aload(slotPrefix);
				a.ifnull(havePrefix);
				a.ldc(cp.stringEntry(":"));
				a.aload(slotS);
				a.loadConstant(0);
				a.iload(slotIdx);
				a.invokevirtual(stringSubstring);
				a.invokevirtual(stringConcat);
				a.aload(slotPrefix);
				a.invokevirtual(stringEquals);
				a.aconst_null();
				a.astore(slotPrefix);
				a.ifeq(other);
				a.aload(slotS);
				a.astore(slotPrefix);
				a.labelBinding(other);
			}
			JvmTailBounce.Callee bareP = answers.bareP();
			if (bareP != null) {
				a.aload(slotS);
			}
			if (current != null) {
				a.aload(slotPrefix);
			}
			if (answers.asksQualifier()) {
				a.aload(slotTmp);
			}
			if (bareP != null) {
				bareP.call(a, cp, thisClass);
			}
			a.ifnull(havePrefix);
			a.aload(slotS);
			a.iload(slotPrefixEnd);
			a.iload(slotN);
			a.invokevirtual(stringSubstring);
			a.astore(slotS);
			a.aload(slotS);
			a.invokevirtual(stringLength);
			a.istore(slotN);
		}
		a.labelBinding(idxLe);
		a.loadConstant(0);
		a.istore(slotPrefixEnd);
		a.labelBinding(havePrefix);
		// needsPipes: the empty member (prefixEnd == n), a member byte that is ASCII
		// lowercase or non-constituent (LispSymbol.needsEscape's mirror), or the member's
		// shape once the scan has seen all of it (LispSymbol.readsAsNoSymbol's).
		a.iload(slotPrefixEnd);
		a.iload(slotN);
		a.if_icmpeq(doEscape);
		a.loadConstant(0);
		a.istore(slotLetterBefore);
		a.loadConstant(0);
		a.istore(slotDigit);
		a.loadConstant(1);
		a.istore(slotDots);
		a.loadConstant(1);
		a.istore(slotPotential);
		MethodCode.Label scanned = a.newLabel();
		a.iload(slotPrefixEnd);
		a.istore(slotI);
		a.labelBinding(loopTop);
		a.iload(slotI);
		a.iload(slotN);
		a.if_icmpge(scanned);
		a.aload(slotS);
		a.iload(slotI);
		a.invokevirtual(stringCharAt);
		a.istore(slotC);
		a.iload(slotC);
		a.loadConstant('a');
		a.if_icmplt(notLower);
		a.iload(slotC);
		a.loadConstant('z');
		a.if_icmple(doEscape);
		a.labelBinding(notLower);
		// Non-constituent characters (LispSymbol.isBareConstituent's mirror): ASCII
		// whitespace, the reader's list/string/quote/comment/backquote/comma
		// terminators, '|' / '\' themselves (reader-special even though the
		// lexer's own isSymbolChar does not exclude them), '#', Backspace and Rubout.
		// A colon in the member is a package marker to a bare re-read.
		for (char forbidden : new char[] { ' ', '\t', '\n', '\r', '\f', '(', ')', '\'', '"', ';', ',', '`', '|', '\\',
				':', '#', '\b', 0x7f }) {
			a.iload(slotC);
			a.loadConstant(forbidden);
			a.if_icmpeq(doEscape);
		}
		MethodCode.Label next = a.newLabel();
		MethodCode.Label notLetter = a.newLabel();
		MethodCode.Label notDigit = a.newLabel();
		MethodCode.Label noNumber = a.newLabel();
		a.iload(slotC);
		a.loadConstant('A');
		a.if_icmplt(notLetter);
		a.iload(slotC);
		a.loadConstant('Z');
		a.if_icmpgt(notLetter);
		a.loadConstant(0);
		a.istore(slotDots);
		a.iload(slotLetterBefore);
		a.ifne(noNumber);
		a.loadConstant(1);
		a.istore(slotLetterBefore);
		a.goto_(next);
		a.labelBinding(notLetter);
		a.loadConstant(0);
		a.istore(slotLetterBefore);
		a.iload(slotC);
		a.loadConstant('.');
		a.if_icmpeq(next);
		a.loadConstant(0);
		a.istore(slotDots);
		a.iload(slotC);
		a.loadConstant('0');
		a.if_icmplt(notDigit);
		a.iload(slotC);
		a.loadConstant('9');
		a.if_icmpgt(notDigit);
		a.loadConstant(1);
		a.istore(slotDigit);
		a.goto_(next);
		a.labelBinding(notDigit);
		for (char marker : new char[] { '+', '-', '/', '^', '_' }) {
			a.iload(slotC);
			a.loadConstant(marker);
			a.if_icmpeq(next);
		}
		a.labelBinding(noNumber);
		a.loadConstant(0);
		a.istore(slotPotential);
		a.labelBinding(next);
		a.iinc(slotI, 1);
		a.goto_(loopTop);
		a.labelBinding(scanned);
		a.iload(slotDots);
		a.ifne(doEscape);
		a.iload(slotPotential);
		a.ifeq(returnAsIs);
		a.iload(slotDigit);
		a.ifeq(returnAsIs);
		// Begins with neither a letter nor a ratio marker, and does not end in a sign.
		a.aload(slotS);
		a.iload(slotPrefixEnd);
		a.invokevirtual(stringCharAt);
		a.istore(slotC);
		a.iload(slotC);
		a.loadConstant('/');
		a.if_icmpeq(returnAsIs);
		MethodCode.Label firstNotLetter = a.newLabel();
		a.iload(slotC);
		a.loadConstant('A');
		a.if_icmplt(firstNotLetter);
		a.iload(slotC);
		a.loadConstant('Z');
		a.if_icmple(returnAsIs);
		a.labelBinding(firstNotLetter);
		a.aload(slotS);
		a.iload(slotN);
		a.loadConstant(1);
		a.isub();
		a.invokevirtual(stringCharAt);
		a.istore(slotC);
		a.iload(slotC);
		a.loadConstant('+');
		a.if_icmpeq(returnAsIs);
		a.iload(slotC);
		a.loadConstant('-');
		a.if_icmpne(doEscape);
		a.labelBinding(returnAsIs);
		a.aload(slotS);
		a.areturn();
		// return (prefixEnd == 0 ? "" : s.substring(0, prefixEnd)) + "|"
		// + member.replace("\\", "\\\\").replace("|", "\\|") + "|", where member is
		// s.substring(prefixEnd). A cl-user name LispSymbol.clUserSpelling qualified --
		// the empty one, one starting with a double quote, one holding a colon -- prints
		// as bare (framedClUserMember).
		a.labelBinding(doEscape);
		a.aload(slotS);
		a.iload(slotPrefixEnd);
		a.iload(slotN);
		a.invokevirtual(stringSubstring);
		a.ldc(cp.stringEntry("\\"));
		a.ldc(cp.stringEntry("\\\\"));
		a.invokevirtual(stringReplace);
		a.ldc(cp.stringEntry("|"));
		a.ldc(cp.stringEntry("\\|"));
		a.invokevirtual(stringReplace);
		a.astore(slotTmp);
		a.ldc(cp.stringEntry("|"));
		a.aload(slotTmp);
		a.invokevirtual(stringConcat);
		a.ldc(cp.stringEntry("|"));
		a.invokevirtual(stringConcat);
		a.astore(slotTmp);
		a.iload(slotPrefixEnd);
		MethodCode.Label noPrefix = a.newLabel();
		MethodCode.Label prefixed = a.newLabel();
		a.ifeq(noPrefix);
		a.aload(slotS);
		a.loadConstant(0);
		a.iload(slotPrefixEnd);
		a.invokevirtual(stringSubstring);
		a.astore(slotPrefix);
		a.ldc(cp.stringEntry(LispSymbol.CL_USER_EMPTY_NAME));
		a.aload(slotPrefix);
		a.invokevirtual(stringEquals);
		a.ifeq(prefixed);
		a.iload(slotPrefixEnd);
		a.iload(slotN);
		a.if_icmpeq(noPrefix);
		if (quoteNames) {
			a.aload(slotS);
			a.iload(slotPrefixEnd);
			a.invokevirtual(stringCharAt);
			a.loadConstant('"');
			a.if_icmpeq(noPrefix);
		}
		a.aload(slotS);
		a.loadConstant(':');
		a.iload(slotPrefixEnd);
		a.invokevirtual(stringIndexOfFrom);
		a.ifge(noPrefix);
		a.labelBinding(prefixed);
		a.aload(slotPrefix);
		a.aload(slotTmp);
		a.invokevirtual(stringConcat);
		a.areturn();
		a.labelBinding(noPrefix);
		a.aload(slotTmp);
		a.areturn();
		return a;
	}

	/**
	 * Builds {@code _charPrin1(int codePoint) -> String}: the readable {@code #\name}
	 * form of a character (a standard name for the common non-graphic characters,
	 * otherwise the bare glyph). Used by {@code _lispToString} (prin1) to print a
	 * CHARACTER ({@code int[]}). Takes an {@code int} code point (not a {@code char}) so
	 * a supplementary code point survives — the glyph fallback calls
	 * {@link Character#toString(int)} which handles surrogate expansion.
	 */
	static MethodCode buildCharPrin1Body(ConstantPool cp, MethodRefEntry stringConcat,
			MethodRefEntry characterToString) {
		MethodCode a = new MethodCode();
		emitCharNameCase(a, cp, ' ', "#\\Space");
		emitCharNameCase(a, cp, '\n', "#\\Newline");
		emitCharNameCase(a, cp, '\t', "#\\Tab");
		emitCharNameCase(a, cp, '\r', "#\\Return");
		emitCharNameCase(a, cp, '\f', "#\\Page");
		emitCharNameCase(a, cp, '\b', "#\\Backspace");
		emitCharNameCase(a, cp, 0, "#\\Nul");
		emitCharNameCase(a, cp, 127, "#\\Rubout");
		// default: "#\".concat(Character.toString(codePoint))
		a.ldc(cp.stringEntry("#\\"));
		a.iload(0);
		a.invokestatic(characterToString);
		a.invokevirtual(stringConcat);
		a.areturn();
		return a;
	}

	private static void emitCharNameCase(MethodCode a, ConstantPool cp, int ch, String result) {
		MethodCode.Label next = a.newLabel();
		a.iload(0);
		a.loadConstant(ch);
		a.if_icmpne(next);
		a.ldc(cp.stringEntry(result));
		a.areturn();
		a.labelBinding(next);
	}

	// Emits the ratio branch of _lispToString/_lispToDisplayString: if the value in
	// slot 0 is a BigInteger[], returns numerator + "/" + denominator. Returns the
	// label to bind at the next type check.
	private static MethodCode.Label emitRatioToString(MethodCode code, ClassEntry ratioArrayClass,
			MethodRefEntry objectToString, MethodRefEntry stringConcat, StringEntry slashStr) {
		code.aload(0);
		code.instanceOf(ratioArrayClass);
		MethodCode.Label ifNotRatio = code.newLabel();
		code.ifeq(ifNotRatio);
		code.aload(0);
		code.checkcast(ratioArrayClass);
		code.astore(1);
		code.aload(1);
		code.iconst_0();
		code.aaload();
		code.invokevirtual(objectToString);
		code.ldc(slashStr);
		code.invokevirtual(stringConcat);
		code.aload(1);
		code.iconst_1();
		code.aaload();
		code.invokevirtual(objectToString);
		code.invokevirtual(stringConcat);
		code.areturn();
		return ifNotRatio;
	}

	// Emits the complex branch of _lispToString/_lispToDisplayString: if the value
	// in slot 0 is a RontoComplex, returns "#C(" + str(real) + " " + str(imag) +
	// ")", each part through the same renderer (so a ratio part prints as 1/2).
	// Returns the label to bind at the next type check.
	private static MethodCode.Label emitComplexToString(MethodCode code, ComplexPrintRefs cplx,
			MethodRefEntry stringConcat) {
		ClassEntry rcClass = java.util.Objects.requireNonNull(cplx.rcClass());
		FieldRefEntry rcReal = java.util.Objects.requireNonNull(cplx.rcReal());
		FieldRefEntry rcImag = java.util.Objects.requireNonNull(cplx.rcImag());
		// The presence probe first: a lone class run without the travelling file
		// falls through to the checks below without resolving the holder class --
		// exact, since no holder can exist then.
		code.getstatic(java.util.Objects.requireNonNull(cplx.hasComplex()));
		MethodCode.Label ifNoHolder = code.newLabel();
		code.ifeq(ifNoHolder);
		code.aload(0);
		code.instanceOf(rcClass);
		MethodCode.Label ifNotComplex = code.newLabel();
		code.ifeq(ifNotComplex);
		code.aload(0);
		code.checkcast(rcClass);
		code.astore(1);
		code.ldc(cplx.openStr());
		code.aload(1);
		code.getfield(rcReal);
		code.invokestatic(cplx.selfStr());
		code.invokevirtual(stringConcat);
		code.ldc(cplx.spaceStr());
		code.invokevirtual(stringConcat);
		code.aload(1);
		code.getfield(rcImag);
		code.invokestatic(cplx.selfStr());
		code.invokevirtual(stringConcat);
		code.ldc(cplx.closeStr());
		code.invokevirtual(stringConcat);
		code.areturn();
		code.labelBinding(ifNoHolder);
		return ifNotComplex;
	}

	static MethodCode buildConsToStringBody(ClassEntry objectArrayClass, ClassEntry stringBuilderClass,
			MethodRefEntry sbInitStr, MethodRefEntry sbAppendStr, MethodRefEntry sbToString,
			MethodRefEntry lispToStringMethod, StringEntry openParenStr, StringEntry closeParenStr,
			StringEntry spaceStr, StringEntry dotStr, ClassEntry ratioArrayClass, RenderGuardRefs guard,
			QuoteAbbrevRefs abbrev) {
		MethodCode code = new MethodCode();
		// The cycle guard (the shared RenderGuardRefs discipline, kept in step by
		// JvmLispCompilerTest.compileAndRunPrintOfACyclicConsIsFinite): a chain whose
		// HEAD is already on the current rendering path -- a car reaching back to a
		// list still being rendered -- or the frame past the 256-frame depth cap
		// returns "#", the *print-level* cutoff marker. Locals here: 0 = arg, 1 = sb,
		// 2 = current (Floyd's slow first), 3 = first flag (guard scratch first),
		// 4 = cell, 5 = the chain's cycle-start cell or null, 6 = its seen flag,
		// 7 = Floyd's fast cursor, 8/9 = the quote/function abbreviation check's car/cdr
		// scratch.
		emitRenderGuardEnter(code, guard);
		// A 2-element (QUOTE x) / (FUNCTION x) cell abbreviates to 'x / #'x (CLHS
		// 22.1.3.7 permits this unconditionally; the reader already reads the
		// abbreviation back into exactly this shape) -- checked, and rendered, INSIDE
		// the guarded section already opened above, so a self-referential (QUOTE x)
		// with x reaching back to this very cell still hits the guard on the recursive
		// render of x rather than looping forever. This runs before the general list
		// loop below and shares its exit through emitRenderGuardExitAndReturn; a value
		// of any other shape falls through to that loop unchanged.
		MethodCode.Label notAbbrev = code.newLabel();
		emitQuoteAbbrevCheck(code, objectArrayClass, ratioArrayClass, lispToStringMethod, guard, abbrev, notAbbrev);
		code.labelBinding(notAbbrev);
		// The cdr chain is walked ITERATIVELY below, so the path guard alone cannot see
		// a chain that cycles into itself: Floyd's cycle detection finds the cell where
		// the cycle begins (into local 5; null for a terminating chain) before anything
		// is rendered, and the loop prints the SECOND arrival at that cell as the
		// improper tail " . #" -- every element exactly once, then the marker. The
		// chain-cell test mirrors the loop's own (an Object[] that is not a ratio), so
		// the two walks agree on where the chain ends.
		code.aconst_null();
		code.astore(5);
		code.iconst_0();
		code.istore(6);
		code.aload(0);
		code.astore(2);
		code.aload(0);
		code.astore(7);
		MethodCode.Label floydLoop = code.newBoundLabel();
		MethodCode.Label floydDone = code.newLabel();
		emitConsCellCheck(code, objectArrayClass, ratioArrayClass, 7, floydDone);
		emitCdrStep(code, objectArrayClass, 7);
		emitConsCellCheck(code, objectArrayClass, ratioArrayClass, 7, floydDone);
		emitCdrStep(code, objectArrayClass, 7);
		emitCdrStep(code, objectArrayClass, 2);
		code.aload(2);
		code.aload(7);
		code.if_acmpne(floydLoop);
		// A cycle: walk head and the meeting point in step to the cycle-start cell.
		code.aload(0);
		code.astore(2);
		MethodCode.Label startLoop = code.newBoundLabel();
		code.aload(2);
		code.aload(7);
		MethodCode.Label startFound = code.newLabel();
		code.if_acmpeq(startFound);
		emitCdrStep(code, objectArrayClass, 2);
		emitCdrStep(code, objectArrayClass, 7);
		code.goto_(startLoop);
		code.labelBinding(startFound);
		code.aload(2);
		code.astore(5);
		code.labelBinding(floydDone);
		code.new_(stringBuilderClass);
		code.dup();
		code.ldc(openParenStr);
		code.invokespecial(sbInitStr);
		code.astore(1);
		code.aload(0);
		code.astore(2);
		code.iconst_1();
		code.istore(3);
		MethodCode.Label loopStart = code.newBoundLabel();
		code.aload(2);
		code.instanceOf(objectArrayClass);
		MethodCode.Label ifNotArray = code.newLabel();
		code.ifeq(ifNotArray);
		// A ratio (BigInteger[]) is also an Object[]; treat it as an improper tail
		// (e.g. (1 . 1/2)) rather than walking into it as a cons cell.
		code.aload(2);
		code.instanceOf(ratioArrayClass);
		MethodCode.Label ifRatioTail = code.newLabel();
		code.ifne(ifRatioTail);
		// if (current == stop) { if (seen) { sb.append(" . ").append("#"); close; }
		// seen = 1; } -- the chain's cycle-start cell renders once, and its second
		// arrival becomes the improper tail marker.
		code.aload(2);
		code.aload(5);
		MethodCode.Label notStop = code.newLabel();
		code.if_acmpne(notStop);
		code.iload(6);
		MethodCode.Label stopUnseen = code.newLabel();
		code.ifeq(stopUnseen);
		code.aload(1);
		code.ldc(dotStr);
		code.invokevirtual(sbAppendStr);
		code.pop();
		code.aload(1);
		code.ldc(guard.depthMarkerStr());
		code.invokevirtual(sbAppendStr);
		code.pop();
		MethodCode.Label stopClose = code.newLabel();
		code.goto_(stopClose);
		code.labelBinding(stopUnseen);
		code.iconst_1();
		code.istore(6);
		code.labelBinding(notStop);
		code.aload(2);
		code.checkcast(objectArrayClass);
		code.astore(4);
		code.iload(3);
		MethodCode.Label ifFirst = code.newLabel();
		code.ifne(ifFirst);
		code.aload(1);
		code.ldc(spaceStr);
		code.invokevirtual(sbAppendStr);
		code.pop();
		code.labelBinding(ifFirst);
		code.aload(1);
		code.aload(4);
		code.iconst_0();
		code.aaload();
		code.invokestatic(lispToStringMethod);
		code.invokevirtual(sbAppendStr);
		code.pop();
		code.aload(4);
		code.iconst_1();
		code.aaload();
		code.astore(2);
		code.iconst_0();
		code.istore(3);
		code.goto_(loopStart);
		code.labelBinding(ifNotArray);
		code.labelBinding(ifRatioTail);
		code.aload(2);
		MethodCode.Label ifNull = code.newLabel();
		code.ifnull(ifNull);
		code.aload(1);
		code.ldc(dotStr);
		code.invokevirtual(sbAppendStr);
		code.pop();
		code.aload(1);
		code.aload(2);
		code.invokestatic(lispToStringMethod);
		code.invokevirtual(sbAppendStr);
		code.pop();
		code.labelBinding(ifNull);
		code.labelBinding(stopClose);
		code.aload(1);
		code.ldc(closeParenStr);
		code.invokevirtual(sbAppendStr);
		code.pop();
		code.aload(1);
		code.invokevirtual(sbToString);
		emitRenderGuardExitAndReturn(code, guard);
		return code;
	}

	// Emits "if (local is not a cons cell) goto notCons": an Object[] that is not a
	// ratio (BigInteger[]) -- the same test the render loop's chain walk applies, so
	// Floyd's walk and the render walk agree on where a chain ends.
	private static void emitConsCellCheck(MethodCode code, ClassEntry objectArrayClass, ClassEntry ratioArrayClass,
			int local, MethodCode.Label notCons) {
		code.aload(local);
		code.instanceOf(objectArrayClass);
		code.ifeq(notCons);
		code.aload(local);
		code.instanceOf(ratioArrayClass);
		code.ifne(notCons);
	}

	// Emits "local = ((Object[]) local)[1]" -- one cdr step of a chain walk. The cast
	// cannot fail: every cell stepped through has passed emitConsCellCheck (Floyd's
	// slow cursor and the cycle-start walk only revisit cells the fast cursor checked).
	private static void emitCdrStep(MethodCode code, ClassEntry objectArrayClass, int local) {
		code.aload(local);
		code.checkcast(objectArrayClass);
		code.iconst_1();
		code.aaload();
		code.astore(local);
	}

	/**
	 * Builds bytecode for _lispToDisplayString. Same as _lispToString but strips quotes
	 * from strings (charAt(0)=='"' -> substring(1, length-1)) and renders a symbol as its
	 * NAME alone -- no package qualifier, no keyword/gensym marker.
	 */
	static MethodCode buildLispToDisplayStringBody(ClassEntry longClass, ClassEntry doubleClass, ClassEntry stringClass,
			ClassEntry objectArrayClass, ClassEntry integerClass, MethodRefEntry longToString,
			MethodRefEntry doubleToString, FloatPrint floatPrint, MethodRefEntry objectToString,
			MethodRefEntry consToDisplayStringMethod, StringEntry nilStr, FuncPrint funcPrint,
			MethodRefEntry stringCharAt, MethodRefEntry stringLength, MethodRefEntry stringSubstring,
			MethodRefEntry stringIndexOf, ClassEntry ratioArrayClass, MethodRefEntry stringConcat, StringEntry slashStr,
			ClassEntry charBoxClass, MethodRefEntry characterToString,
			@org.jspecify.annotations.Nullable ClassEntry arrayListClass,
			@org.jspecify.annotations.Nullable MethodRefEntry arrayToDisplayStringMethod,
			@org.jspecify.annotations.Nullable MethodRefEntry strvMethod,
			@org.jspecify.annotations.Nullable JavaPrint javaPrint,
			@org.jspecify.annotations.Nullable BridgePrint ffiPrint,
			@org.jspecify.annotations.Nullable FuturePrint futurePrint,
			@org.jspecify.annotations.Nullable PackedPrint packedPrint,
			@org.jspecify.annotations.Nullable PackedIntPrint packedIntPrint,
			@org.jspecify.annotations.Nullable InstPrint instPrint,
			@org.jspecify.annotations.Nullable HashPrint hashPrint,
			@org.jspecify.annotations.Nullable ComplexPrintRefs cplx, boolean markerColonNames) {
		MethodCode code = new MethodCode();
		// if (val == null) return "nil";
		code.aload(0);
		MethodCode.Label ifNonnull = code.newLabel();
		code.ifnonnull(ifNonnull);
		code.ldc(nilStr);
		code.areturn();

		// if (val instanceof Long) return ((Long)val).toString();
		code.labelBinding(ifNonnull);
		// if (val instanceof CompletableFuture) return "#<FUTURE>"; (futures only)
		emitFutureBranch(code, futurePrint);
		// if (val instanceof double[]) return
		// _arrayToDisplayString(_fvToGeneral(val)).replaceFirst(...#d...); and
		// if (val instanceof long[]) return _arrayToDisplayString(_ivToGeneral(val)); and
		// if (val instanceof ArrayList) return _arrayToDisplayString(val); (arrays only;
		// a mutable character vector instead renders via _strv with the surrounding
		// quotes stripped, like the String branch)
		emitArrayBranch(code, arrayListClass, arrayToDisplayStringMethod, packedPrint, packedIntPrint, strvMethod,
				stringClass, stringLength, stringSubstring, null, javaPrint);
		code.aload(0);
		code.instanceOf(longClass);
		MethodCode.Label ifNotLong = code.newLabel();
		code.ifeq(ifNotLong);
		code.aload(0);
		code.checkcast(longClass);
		code.invokevirtual(longToString);
		code.areturn();

		// if (val instanceof Double) return ((Double)val).toString().replace("E", "e");
		// (the FloatText lowercase-marker spelling, identical on every backend)
		code.labelBinding(ifNotLong);
		code.aload(0);
		code.instanceOf(doubleClass);
		MethodCode.Label ifNotDouble = code.newLabel();
		code.ifeq(ifNotDouble);
		code.aload(0);
		code.checkcast(doubleClass);
		code.invokevirtual(doubleToString);
		code.ldc(floatPrint.upperE());
		code.ldc(floatPrint.lowerE());
		code.invokevirtual(floatPrint.stringReplace());
		code.areturn();

		// if (val instanceof Float) return ((Float)val).toString().replace("E", "e");
		// A Float box exists only transiently while a packed single-float array prints
		// its elements at their f32 width (_fvToGeneralPrint); no Lisp value holds one.
		code.labelBinding(ifNotDouble);
		code.aload(0);
		code.instanceOf(floatPrint.floatClass());
		MethodCode.Label ifNotFloat = code.newLabel();
		code.ifeq(ifNotFloat);
		code.aload(0);
		code.checkcast(floatPrint.floatClass());
		code.invokevirtual(floatPrint.floatToString());
		code.ldc(floatPrint.upperE());
		code.ldc(floatPrint.lowerE());
		code.invokevirtual(floatPrint.stringReplace());
		code.areturn();

		// if (val instanceof String) -> strip quotes if leading '"'
		code.labelBinding(ifNotFloat);
		code.aload(0);
		code.instanceOf(stringClass);
		MethodCode.Label ifNotString = code.newLabel();
		code.ifeq(ifNotString);
		code.aload(0);
		code.checkcast(stringClass);
		code.astore(1); // store string in slot 1
		// check charAt(0) == '"'
		code.aload(1);
		code.iconst_0();
		code.invokevirtual(stringCharAt);
		code.loadConstant(34); // '"' = 34
		MethodCode.Label ifNotQuote = code.newLabel();
		code.if_icmpne(ifNotQuote);
		// It's a quoted string: return substring(1, length-1)
		code.aload(1);
		code.iconst_1();
		code.aload(1);
		code.invokevirtual(stringLength);
		code.iconst_1();
		code.isub();
		code.invokevirtual(stringSubstring);
		code.areturn();
		// Not a quoted string: a symbol. Its display spelling is the symbol NAME with
		// no package qualifier and no marker (CLHS 22.1.3.3: with *print-escape* false
		// only the characters of the name are output) -- so QURI:URI princes as URI, a
		// keyword :KW as KW and a gensym #:G1 as G1. All three are "everything after the
		// first colon, and a second one right behind it" (LispSymbol.memberName), which
		// leaves a member's own colons: P::|a:b| princes as a:b. prin1 keeps the
		// spelling verbatim (_lispToString).
		code.labelBinding(ifNotQuote);
		MethodCode.Label memberStart = code.newLabel();
		code.aload(1);
		code.loadConstant(':');
		code.invokevirtual(stringIndexOf);
		code.iconst_1();
		code.iadd();
		code.istore(2);
		if (markerColonNames) {
			// A keyword's ':' or an uninterned "#:" is a marker the whole name follows,
			// a colon it starts with included (MarkerColonNames): only a qualifier's
			// colon takes a second one.
			MethodCode.Label qualifier = code.newLabel();
			code.iload(2);
			code.iconst_2();
			code.if_icmpgt(qualifier);
			code.iload(2);
			code.iconst_1();
			code.if_icmpeq(memberStart);
			code.aload(1);
			code.iconst_0();
			code.invokevirtual(stringCharAt);
			code.loadConstant('#');
			code.if_icmpeq(memberStart);
			code.labelBinding(qualifier);
		}
		code.iload(2);
		code.aload(1);
		code.invokevirtual(stringLength);
		code.if_icmpge(memberStart);
		code.aload(1);
		code.iload(2);
		code.invokevirtual(stringCharAt);
		code.loadConstant(':');
		code.if_icmpne(memberStart);
		code.iinc(2, 1);
		code.labelBinding(memberStart);
		code.aload(1);
		code.iload(2);
		code.aload(1);
		code.invokevirtual(stringLength);
		code.invokevirtual(stringSubstring);
		code.areturn();

		// if (val instanceof int[]) return Character.toString(((int[])val)[0]);
		//
		// A CHARACTER is a length-1 int[]{codePoint}. Character.toString(int) expands a
		// supplementary code point to its surrogate pair so a #\U+1F600 princes as its
		// glyph, not as a lone surrogate.
		code.labelBinding(ifNotString);
		code.aload(0);
		code.instanceOf(charBoxClass);
		MethodCode.Label ifNotChar = code.newLabel();
		code.ifeq(ifNotChar);
		code.aload(0);
		code.checkcast(charBoxClass);
		code.iconst_0();
		code.iaload();
		code.invokestatic(characterToString);
		code.areturn();

		// if (val instanceof BigInteger[]) -> "num/den" (must precede the Object[]
		// check: a ratio is also an Object[])
		code.labelBinding(ifNotChar);
		MethodCode.Label ifNotRatio = emitRatioToString(code, ratioArrayClass, objectToString, stringConcat, slashStr);

		// if (val instanceof RontoComplex) -> "#C(re im)" (complex-capable
		// programs only)
		code.labelBinding(ifNotRatio);
		if (cplx != null) {
			code.labelBinding(emitComplexToString(code, cplx, stringConcat));
		}

		// if (val instanceof Object[])
		code.aload(0);
		code.instanceOf(objectArrayClass);
		MethodCode.Label ifNotArray = code.newLabel();
		code.ifeq(ifNotArray);
		code.aload(0);
		code.checkcast(objectArrayClass);
		code.astore(1);
		// Check if arr.length > 0 && arr[0] instanceof Integer -> function value
		code.aload(1);
		code.arraylength();
		MethodCode.Label ifEmpty = code.newLabel();
		code.ifeq(ifEmpty);
		code.aload(1);
		code.iconst_0();
		code.aaload();
		code.instanceOf(integerClass);
		MethodCode.Label ifNotFunc = code.newLabel();
		code.ifeq(ifNotFunc);
		// Function value: the same naming the readable renderer gives
		emitFuncValPrint(code, funcPrint);
		code.labelBinding(ifNotFunc);
		MethodCode.Label ifNotInst = emitInstanceBranch(code, instPrint, true);
		if (ifNotInst != null) {
			code.labelBinding(ifNotInst);
		}
		code.labelBinding(ifEmpty);
		code.aload(1);
		code.invokestatic(consToDisplayStringMethod);
		code.areturn();

		// "#<HASH-TABLE>" for a hash table, "#<java class>" for a wrapped host object
		// (java: interop), then val.toString()
		code.labelBinding(ifNotArray);
		emitHashTableBranch(code, hashPrint);
		emitDefaultTail(code, objectToString, javaPrint, ffiPrint);

		return code;
	}

	/**
	 * Builds bytecode for _consToDisplayString. Same as _consToString but calls
	 * _lispToDisplayString recursively.
	 */
	static MethodCode buildConsToDisplayStringBody(ClassEntry objectArrayClass, ClassEntry stringBuilderClass,
			MethodRefEntry sbInitStr, MethodRefEntry sbAppendStr, MethodRefEntry sbToString,
			MethodRefEntry lispToDisplayStringMethod, StringEntry openParenStr, StringEntry closeParenStr,
			StringEntry spaceStr, StringEntry dotStr, ClassEntry ratioArrayClass, RenderGuardRefs guard,
			QuoteAbbrevRefs abbrev) {
		return buildConsToStringBody(objectArrayClass, stringBuilderClass, sbInitStr, sbAppendStr, sbToString,
				lispToDisplayStringMethod, openParenStr, closeParenStr, spaceStr, dotStr, ratioArrayClass, guard,
				abbrev);
	}

	/**
	 * Builds bytecode for _append(Object a, Object b). If a is null, returns b.
	 * Otherwise, copies a's spine iteratively and patches the last cdr to b.
	 *
	 * <p>
	 * The recursive spelling allocated its result by recursing once per element, so a
	 * long first argument was a StackOverflowError rather than a slow call. The result is
	 * unchanged (a fresh spine, the tail shared). A first argument that is no list, or
	 * ends dotted, is {@code APPEND}'s {@code LIST} type-error over the atom the walk met
	 * ({@link JvmOperandTypeRuntime}).
	 */
	static MethodCode buildAppendBody(ConstantPool cp, ClassEntry thisClass, ClassEntry objectArrayClass,
			ClassEntry objectClass, JvmOperandTypeRuntime.ConsShape consShape) {
		MethodCode code = new MethodCode();
		// cursor = a; head = null; tail = null
		code.aload(0);
		code.astore(4);
		code.aconst_null();
		code.astore(2);
		code.aconst_null();
		code.astore(3);
		MethodCode.Label loop = code.newBoundLabel();
		// if (cursor == null) goto end; if cursor is no cons goto notList (locals 6, 7 =
		// it as a cons, its car)
		code.aload(4);
		MethodCode.Label end = code.newLabel();
		code.ifnull(end);
		MethodCode.Label notList = code.newLabel();
		consShape.emitTest(code, 4, 6, 7, notList);
		// fresh = new Object[]{car, null}
		code.iconst_2();
		code.anewarray(objectClass);
		code.dup();
		code.iconst_0();
		code.aload(7);
		code.aastore();
		code.astore(5);
		// if (head == null) head = fresh; else ((Object[]) tail)[1] = fresh
		code.aload(2);
		MethodCode.Label headNull = code.newLabel();
		code.ifnull(headNull);
		code.aload(3);
		code.checkcast(objectArrayClass);
		code.iconst_1();
		code.aload(5);
		code.aastore();
		MethodCode.Label tailSet = code.newLabel();
		code.goto_(tailSet);
		code.labelBinding(headNull);
		code.aload(5);
		code.astore(2);
		code.labelBinding(tailSet);
		// tail = fresh; cursor = ((Object[]) cursor)[1]; goto loop
		code.aload(5);
		code.astore(3);
		code.aload(4);
		code.checkcast(objectArrayClass);
		code.iconst_1();
		code.aaload();
		code.astore(4);
		code.goto_(loop);
		code.labelBinding(end);
		// if (head == null) return b
		code.aload(2);
		MethodCode.Label nullHead = code.newLabel();
		code.ifnull(nullHead);
		// ((Object[]) tail)[1] = b; return head
		code.aload(3);
		code.checkcast(objectArrayClass);
		code.iconst_1();
		code.aload(1);
		code.aastore();
		code.aload(2);
		code.areturn();
		code.labelBinding(nullHead);
		code.aload(1);
		code.areturn();
		// notList: throw _opTypeErr(_teRaw(cursor, "LIST"), "APPEND", "LIST")
		code.labelBinding(notList);
		StringEntry list = cp.stringEntry(OperandTypes.Kind.LIST.name());
		code.aload(4);
		code.ldc(list);
		code.invokestatic(JvmOperandTypeRuntime.self(cp, thisClass, JvmOperandTypeRuntime.TE_RAW,
				JvmOperandTypeRuntime.TE_RAW_DESC));
		code.ldc(cp.stringEntry(LispNames.APPEND));
		code.ldc(list);
		code.invokestatic(JvmOperandTypeRuntime.self(cp, thisClass, JvmOperandTypeRuntime.OP_TYPE_ERR,
				JvmOperandTypeRuntime.OP_TYPE_ERR_DESC));
		code.athrow();
		return code;
	}

	/**
	 * The name of {@code _lfLine}, the one line reader every plain {@code BufferedReader}
	 * shares.
	 */
	static final String LF_LINE_METHOD = "_lfLine";

	/** The descriptor of {@code _lfLine}. */
	static final String LF_LINE_DESC = "(Ljava/io/BufferedReader;)Ljava/lang/String;";

	/**
	 * Builds bytecode for {@code _lfLine(BufferedReader) -> String}: one line, ended by
	 * {@code \n} alone, with one trailing {@code \r} dropped -- the WASM backends' rule,
	 * which {@code BufferedReader.readLine} (a lone {@code \r} also ends a line) is not.
	 * Returns null at end of input.
	 */
	static MethodCode buildLfLineBody(ConstantPool cp) {
		// Slots: 0=r, 1=c (int), 2=sb, 3=n (int)
		ClassEntry readerClass = cp.classEntry("java/io/BufferedReader");
		ClassEntry builderClass = cp.classEntry("java/lang/StringBuilder");
		MethodRefEntry read = cp.methodRef(readerClass, "read", "()I");
		MethodRefEntry builderInit = cp.methodRef(builderClass, "<init>", "()V");
		MethodRefEntry append = cp.methodRef(builderClass, "append", "(C)Ljava/lang/StringBuilder;");
		MethodRefEntry toString = cp.methodRef(builderClass, "toString", "()Ljava/lang/String;");
		MethodCode code = new MethodCode();
		// c = r.read(); if (c < 0) return null;
		code.aload(0);
		code.invokevirtual(read);
		code.istore(1);
		code.iload(1);
		MethodCode.Label haveChar = code.newLabel();
		code.ifge(haveChar);
		code.aconst_null();
		code.areturn();
		code.labelBinding(haveChar);
		// sb = new StringBuilder();
		code.new_(builderClass);
		code.dup();
		code.invokespecial(builderInit);
		code.astore(2);
		// while (c >= 0 && c != '\n') { sb.append((char) c); c = r.read(); }
		MethodCode.Label loop = code.newBoundLabel();
		MethodCode.Label ended = code.newLabel();
		code.iload(1);
		code.iflt(ended);
		code.iload(1);
		code.loadConstant('\n');
		code.if_icmpeq(ended);
		code.aload(2);
		code.iload(1);
		code.i2c();
		code.invokevirtual(append);
		code.pop();
		code.aload(0);
		code.invokevirtual(read);
		code.istore(1);
		code.goto_(loop);
		code.labelBinding(ended);
		emitStripTrailingCr(code, cp, 2, 3);
		// return sb.toString();
		code.aload(2);
		code.invokevirtual(toString);
		code.areturn();
		return code;
	}

	/**
	 * Emits {@code if (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\r')
	 * sb.setLength(sb.length() - 1);} over the {@code StringBuilder} in a local.
	 * @param code the method being built
	 * @param cp its constant pool
	 * @param builderSlot the local holding the builder
	 * @param scratchSlot a free int local
	 */
	static void emitStripTrailingCr(MethodCode code, ConstantPool cp, int builderSlot, int scratchSlot) {
		ClassEntry builderClass = cp.classEntry("java/lang/StringBuilder");
		MethodCode.Label done = code.newLabel();
		// n = sb.length(); if (n <= 0) skip;
		code.aload(builderSlot);
		code.invokevirtual(cp.methodRef(builderClass, "length", "()I"));
		code.istore(scratchSlot);
		code.iload(scratchSlot);
		code.ifle(done);
		// if (sb.charAt(n - 1) != '\r') skip;
		code.aload(builderSlot);
		code.iload(scratchSlot);
		code.iconst_1();
		code.isub();
		code.invokevirtual(cp.methodRef(builderClass, "charAt", "(I)C"));
		code.loadConstant('\r');
		code.if_icmpne(done);
		// sb.setLength(n - 1);
		code.aload(builderSlot);
		code.iload(scratchSlot);
		code.iconst_1();
		code.isub();
		code.invokevirtual(cp.methodRef(builderClass, "setLength", "(I)V"));
		code.labelBinding(done);
	}

	/**
	 * Builds bytecode for _readLine helper. Lazily initializes static _stdinReader field,
	 * reads a line, and wraps it with '"' prefix/suffix for the internal string format.
	 * Returns null for EOF.
	 */
	static MethodCode buildReadLineBody(ClassEntry bufferedReaderClass, ClassEntry inputStreamReaderClass,
			MethodRefEntry brInit, MethodRefEntry lfLine, MethodRefEntry isrInit, FieldRefEntry systemIn,
			FieldRefEntry stdinReaderField, StringEntry quoteStr, MethodRefEntry stringConcat) {
		MethodCode code = new MethodCode();
		// if (_stdinReader == null)
		code.getstatic(stdinReaderField);
		MethodCode.Label ifNonnull = code.newLabel();
		code.ifnonnull(ifNonnull);
		// _stdinReader = new BufferedReader(new InputStreamReader(System.in))
		code.new_(bufferedReaderClass);
		code.dup();
		code.new_(inputStreamReaderClass);
		code.dup();
		code.getstatic(systemIn);
		code.invokespecial(isrInit);
		code.invokespecial(brInit);
		code.putstatic(stdinReaderField);
		// end if
		code.labelBinding(ifNonnull);
		// String line = _lfLine(_stdinReader);
		code.getstatic(stdinReaderField);
		code.invokestatic(lfLine);
		code.astore(0);
		// if (line == null) return null;
		code.aload(0);
		MethodCode.Label ifNotNull = code.newLabel();
		code.ifnonnull(ifNotNull);
		code.aconst_null();
		code.areturn();
		// return "\"" + line + "\""
		code.labelBinding(ifNotNull);
		code.ldc(quoteStr);
		code.aload(0);
		code.invokevirtual(stringConcat);
		code.ldc(quoteStr);
		code.invokevirtual(stringConcat);
		code.areturn();
		return code;
	}

	/**
	 * Constant-pool references for printing a wrapped {@code java:} host object as
	 * {@code #<java class.Name>} (interpreter parity), threaded into the two
	 * lisp-to-string builders only when the program uses {@code java:} interop -- which
	 * is also when an {@code ArrayList} may be a host object rather than a Lisp array, so
	 * the array branch asks the program's shared test ({@code lispArray} =
	 * {@code _jlarr}) first. A hash table needs no such test: its class is the program's
	 * own runtime's, which no host value has.
	 */
	record JavaPrint(ClassEntry bigIntegerClass, MethodRefEntry objectGetClass, MethodRefEntry classGetName,
			MethodRefEntry stringConcat, StringEntry prefix, StringEntry suffix,
			@org.jspecify.annotations.Nullable MemberRefEntry lispArray) {
	}

	/**
	 * Constant-pool references for printing a foreign value (an {@code ffi:} pointer as
	 * {@code #<pointer #x...>}, interpreter parity) through an embedded bridge's print
	 * hook, threaded into the two lisp-to-string builders only when the program uses the
	 * bridge. {@code initedField} is its init guard: the hook is called only once the
	 * init has defined the bridge class, so a print before the first bridge call never
	 * resolves a class that does not exist yet.
	 */
	record BridgePrint(FieldRefEntry initedField, MethodRefEntry print) {
	}

	/**
	 * Constant-pool references for printing a hash table as the unreadable
	 * {@code #<HASH-TABLE :TEST EQUAL :COUNT n>} tag the interpreter's
	 * {@code LispHashTable.print()} answers. Threaded into the two lisp-to-string
	 * builders only when the program uses hash tables.
	 *
	 * <p>
	 * {@code mapClass} is {@link JvmHashRuntimeBuilder#MAP_CLASS}, the runtime class a
	 * COMPILED table has and no host value has: without a branch of its own a table used
	 * to fall through to {@code toString()} and print an IDENTITY HASH, which made the
	 * same program print different text on two runs
	 * ({@code .kb/emitted-output-determinism.md}). The count comes from {@code mapSize},
	 * the {@code _hashSize} helper {@code _hashCount} reads too, so the printed number
	 * and {@code hash-table-count} cannot disagree.
	 */
	record HashPrint(ClassEntry mapClass, StringEntry tag, MethodRefEntry mapSize, MethodRefEntry intToString,
			MethodRefEntry stringConcat, StringEntry suffix, @org.jspecify.annotations.Nullable StringEntry equalpTag,
			@org.jspecify.annotations.Nullable MethodRefEntry equalpTest,
			@org.jspecify.annotations.Nullable StringEntry eqlTag, @org.jspecify.annotations.Nullable StringEntry eqTag,
			@org.jspecify.annotations.Nullable MethodRefEntry testCode) {
	}

	/**
	 * Constant-pool references for printing the opaque asynchronous values: a
	 * {@code CompletableFuture} (and a pending stream-read token, when the async
	 * machinery is present) prints as {@code futureStr}; a stream as {@code streamStr}.
	 * The marker/label/array entries are null in programs that never touch streams,
	 * keeping those branches out.
	 */
	record FuturePrint(ClassEntry futureClass, StringEntry futureStr,
			@org.jspecify.annotations.Nullable ClassEntry objectArrayClass,
			@org.jspecify.annotations.Nullable StringEntry streamMarker,
			@org.jspecify.annotations.Nullable StringEntry readMarker,
			@org.jspecify.annotations.Nullable StringEntry streamStr) {
	}

	/**
	 * Constant-pool references for printing a closure value as the interpreter's
	 * {@code #<function NAME>} (named function) or {@code #<lambda>} (anonymous): the
	 * name comes from the {@code _funName(funcId)} table, which is empty — and the whole
	 * lookup degenerates to the constant {@code lambdaStr} — in a program that never
	 * turns a named function into a value. {@code integerClass}/{@code integerValue}
	 * unbox the closure's funcId slot; {@code stringConcat} assembles the tag around the
	 * name.
	 *
	 * @param funNameMethod the {@code _funName(int)String} lookup, null when no function
	 * can reach printing under a name
	 * @param prefix {@code "#<function "}
	 * @param suffix {@code ">"}
	 * @param lambdaStr {@code "#<lambda>"}
	 */
	record FuncPrint(@org.jspecify.annotations.Nullable MethodRefEntry funNameMethod, ClassEntry integerClass,
			MethodRefEntry integerValue, MethodRefEntry stringConcat, StringEntry prefix, StringEntry suffix,
			StringEntry lambdaStr) {
	}

	/**
	 * Constant-pool references for printing a packed float array through the
	 * {@code #d(...)} / {@code #f(...)} reader syntax, so its printed form round-trips to
	 * a packed array. A double-float array is a {@code double[]} at runtime, a
	 * single-float array a {@code float[]}. The element data is rendered by boxing to a
	 * general array ({@code fvToGeneralMethod}, which handles both widths -- single
	 * widens f32-&gt;f64) and reusing the ordinary array renderer, then the leading
	 * {@code #}/{@code #nA} prefix is rewritten with
	 * {@code String.replaceFirst(prefixRegex, ...)} (regex {@code ^#\d*A?\(}) to
	 * {@code #d(} for a {@code double[]}, {@code #f(} for a {@code float[]} or
	 * {@code #bf16(} for a {@code short[]}. Threaded into the two lisp-to-string builders
	 * only when the program uses packed float arrays.
	 */
	/**
	 * Constants for the float text of _lispToString/_lispToDisplayString: the lowercase
	 * exponent-marker rewrite every float spelling gets (the FloatText contract), and the
	 * transient Float box a packed single-float array element prints through.
	 */
	record FloatPrint(ClassEntry floatClass, MethodRefEntry floatToString, MethodRefEntry stringReplace,
			StringEntry upperE, StringEntry lowerE) {
	}

	/**
	 * Constant-pool references for printing a complex value as {@code #C(re im)}, each
	 * part rendered through the same renderer (so a ratio part prints as {@code 1/2},
	 * like the interpreter). Created only for a complex-capable program; every component
	 * is null together with the bundle itself.
	 */
	record ComplexPrintRefs(@org.jspecify.annotations.Nullable ClassEntry rcClass,
			@org.jspecify.annotations.Nullable FieldRefEntry rcReal,
			@org.jspecify.annotations.Nullable FieldRefEntry rcImag, MethodRefEntry selfStr, StringEntry openStr,
			StringEntry spaceStr, StringEntry closeStr, @org.jspecify.annotations.Nullable FieldRefEntry hasComplex) {
	}

	record PackedPrint(ClassEntry doubleArrayClass, ClassEntry floatArrayClass, ClassEntry shortArrayClass,
			MethodRefEntry fvToGeneralMethod, MethodRefEntry stringReplaceFirst, StringEntry prefixRegex,
			StringEntry prefixRepl, StringEntry prefixReplSingle, StringEntry prefixReplBFloat16,
			@org.jspecify.annotations.Nullable ClassEntry quantizedClass,
			@org.jspecify.annotations.Nullable MethodRefEntry qmToString) {
	}

	/**
	 * Constant-pool references for printing a packed integer vector (a {@code byte[]} at
	 * width 8, a {@code long[]} at 16/32, each with a width header at runtime) as a plain
	 * {@code #(...)} vector -- CL prints specialized vectors this way, so unlike the
	 * {@code #d}/{@code #f} float syntax there is no prefix rewrite: the value is boxed
	 * to a general array ({@code ivToGeneralMethod}) and rendered by the ordinary array
	 * renderer. Threaded into the two lisp-to-string builders only when the program uses
	 * packed integer vectors.
	 *
	 * @param longArrayClass the {@code [J} class constant
	 * @param byteArrayClass the {@code [B} class constant
	 * @param ivToGeneralMethod {@code _ivToGeneral}
	 */
	record PackedIntPrint(ClassEntry longArrayClass, ClassEntry byteArrayClass, MethodRefEntry ivToGeneralMethod) {
	}

	/**
	 * Constant-pool references for printing an instance -- {@code #S(NAME :SLOT v ...)}
	 * for a struct layout, {@code #&lt;NAME :SLOT v ...&gt;} for a class one. Threaded
	 * into the two lisp-to-string builders only when the program can build an instance,
	 * so an instance-free program keeps the branch out entirely.
	 *
	 * @param stringArrayClass the {@code [Ljava/lang/String;} discriminator: an instance
	 * is an {@code Object[]} with its layout there
	 * @param instToString the {@code _instToString} helper (prin1 slot values)
	 * @param instToDisplayString the {@code _instToDisplayString} helper (princ slot
	 * values)
	 */
	record InstPrint(ClassEntry stringArrayClass, MethodRefEntry instToString, MethodRefEntry instToDisplayString) {
	}

	/**
	 * Constant-pool references for the renderers' shared cycle guard -- the emitted twin
	 * of {@code RenderCycleGuard}: a value already on the current rendering path, or the
	 * frame past {@code RenderCycleGuard.MAX_RENDER_DEPTH}, renders as {@code "#"} (CL's
	 * {@code *print-level*} cutoff marker) instead of recursing without end. The two
	 * static fields are shared by both escape modes of the instance, cons and array
	 * renderers: whichever arm a nested render runs in, the path is one path.
	 *
	 * @param pathField the {@code _renderPath} static ({@code Object[]}, lazily
	 * allocated)
	 * @param depthField the {@code _renderDepth} static ({@code int})
	 * @param objectClass the {@code java/lang/Object} class constant (for the lazy
	 * {@code anewarray})
	 * @param depthMarkerStr the {@code "#"} marker
	 */
	record RenderGuardRefs(FieldRefEntry pathField, FieldRefEntry depthField, ClassEntry objectClass,
			StringEntry depthMarkerStr) {
	}

	/**
	 * Constants {@link #emitQuoteAbbrevCheck} needs to recognize and spell a
	 * {@code (QUOTE x)} / {@code (FUNCTION x)} cell: the {@code String} class and its
	 * {@code equals(Object)} / (reused from {@code Object.equals}) and
	 * {@code concat(String)} methods, the two head-symbol spellings to match, and the two
	 * abbreviation marks to emit.
	 */
	record QuoteAbbrevRefs(ClassEntry stringClass, MethodRefEntry stringEquals, MethodRefEntry stringConcat,
			StringEntry quoteName, StringEntry functionName, StringEntry quoteMark, StringEntry functionMark) {
	}

	/**
	 * Emits the quote/function abbreviation check ahead of the general list-printing loop
	 * in {@link #buildConsToStringBody}: a cons cell {@code {car, cdr}} whose {@code car}
	 * is the String {@code "QUOTE"} / {@code "FUNCTION"} and whose {@code cdr} is itself
	 * a cons cell {@code {x, null}} (a proper 2-element list -- {@code (QUOTE A B)} still
	 * prints in full) leaves {@code "'"}/{@code "#'"} concatenated with {@code x}'s
	 * rendering on the stack, ready for {@code emitRenderGuardExitAndReturn}. Anything
	 * else jumps with an EMPTY stack to {@code notAbbrev}, which the caller binds at the
	 * general loop's start -- the {@link #emitConsCellCheck} idiom. Locals 8 and 9 are
	 * scratch (the car and cdr/rest candidates in turn).
	 */
	private static void emitQuoteAbbrevCheck(MethodCode code, ClassEntry objectArrayClass, ClassEntry ratioArrayClass,
			MethodRefEntry lispToStringMethod, RenderGuardRefs guard, QuoteAbbrevRefs abbrev,
			MethodCode.Label notAbbrev) {
		// car = ((Object[]) arg)[0]; if (!(car instanceof String)) goto notAbbrev
		code.aload(0);
		code.checkcast(objectArrayClass);
		code.iconst_0();
		code.aaload();
		code.astore(8);
		code.aload(8);
		code.instanceOf(abbrev.stringClass());
		code.ifeq(notAbbrev);
		// cdr = ((Object[]) arg)[1]; must be a cons cell (a non-ratio Object[])
		code.aload(0);
		code.checkcast(objectArrayClass);
		code.iconst_1();
		code.aaload();
		code.astore(9);
		code.aload(9);
		code.instanceOf(objectArrayClass);
		code.ifeq(notAbbrev);
		code.aload(9);
		code.instanceOf(ratioArrayClass);
		code.ifne(notAbbrev);
		// rest = (Object[]) cdr; if (rest[1] != null) goto notAbbrev -- exactly one
		// element, so (QUOTE A B) is excluded and falls through to the general loop.
		code.aload(9);
		code.checkcast(objectArrayClass);
		code.astore(9);
		code.aload(9);
		code.iconst_1();
		code.aaload();
		code.ifnonnull(notAbbrev);
		// carStr = (String) car; tag = carStr.equals("QUOTE") ? "'"
		// : carStr.equals("FUNCTION") ? "#'" : goto notAbbrev
		code.aload(8);
		code.checkcast(abbrev.stringClass());
		code.astore(8);
		code.aload(8);
		code.ldc(abbrev.quoteName());
		code.invokevirtual(abbrev.stringEquals());
		MethodCode.Label isQuote = code.newLabel();
		code.ifne(isQuote);
		code.aload(8);
		code.ldc(abbrev.functionName());
		code.invokevirtual(abbrev.stringEquals());
		code.ifeq(notAbbrev);
		code.ldc(abbrev.functionMark());
		MethodCode.Label gotoHaveTag = code.newLabel();
		code.goto_(gotoHaveTag);
		code.labelBinding(isQuote);
		code.ldc(abbrev.quoteMark());
		code.labelBinding(gotoHaveTag);
		// return tag.concat(lispToString(rest[0]))
		code.aload(9);
		code.iconst_0();
		code.aaload();
		code.invokestatic(lispToStringMethod);
		code.invokevirtual(abbrev.stringConcat());
		emitRenderGuardExitAndReturn(code, guard);
	}

	/**
	 * Builds {@code _instToString}/{@code _instToDisplayString}: renders an instance
	 * {@code Object[]{String[] layout, v1, ..., vn}} as {@code #S(NAME :SLOT v ...)} or
	 * {@code #&lt;NAME :SLOT v ...&gt;}, where the layout is
	 * <code>{tag, printName, "S"|"C", slot0, ...}</code>.
	 *
	 * <p>
	 * The {@code #S}/{@code #&lt;} frame and the colon on each slot key are literal
	 * syntax, so they are emitted in BOTH escape modes (CLHS 22.1.3.12); the type's name
	 * and the slot VALUES go through {@code elementFormatter}, which is the caller's
	 * choice of {@code _lispToString} (prin1) or {@code _lispToDisplayString} (princ).
	 * One body builder, two calls -- the {@code buildConsToDisplayStringBody} idiom -- so
	 * the two renderings cannot drift.
	 * @param objectArrayClass the {@code [Ljava/lang/Object;} class constant
	 * @param stringArrayClass the {@code [Ljava/lang/String;} class constant
	 * @param stringBuilderClass the {@code StringBuilder} class constant
	 * @param sbInitStr the {@code StringBuilder(String)} constructor
	 * @param sbAppendStr the {@code StringBuilder.append(String)} method
	 * @param sbToString the {@code StringBuilder.toString()} method
	 * @param objectEquals the {@code Object.equals(Object)} method
	 * @param elementFormatter the renderer of the type's symbol and each slot value
	 * @param structKindStr the {@code "S"} kind marker
	 * @param openStructStr the {@code "#S("} opener
	 * @param openClassStr the {@code "#&lt;"} opener
	 * @param closeStructStr the {@code ")"} closer
	 * @param closeClassStr the {@code "&gt;"} closer
	 * @param keySepStr the {@code " :"} separator preceding a slot name
	 * @param spaceStr the {@code " "} separator between a slot name and its value
	 * @param pathnameKindStr the {@code "P"} kind marker of the pathname layout
	 * @param pathnamePrefixStr the {@code "#P"} prefix a pathname prints under prin1, or
	 * null for the princ variant (CLHS 22.1.3.11: princ writes the bare namestring)
	 * @param opaqueTest the method of the kind marker that tells an OPAQUE layout's by
	 * {@code opaqueKindStr}: {@code objectEquals}, or {@code String.endsWith} where a
	 * bare structure's ({@code LispLayout.bare}) is told too
	 * @param opaqueKindStr the {@code "O"} kind marker of an OPAQUE layout (the
	 * {@code %STREAM} value): it prints {@code #<NAME>} with NO slots in either escape
	 * mode -- its HANDLE slot is backend-local and must never reach the output
	 * ({@code .kb/emitted-output-determinism.md})
	 * @param slotKeyEscaper a {@code (String)String} that spells a slot name as the
	 * keyword key it prints as ({@code _slotKey}), handed the layout's bare name; null
	 * where no key has bars, which writes the bare name
	 * @param namedKeys a {@code (String[])Z} that tells the layouts whose keys have none
	 * all the same ({@code _namedKeys}), or null where every layout's go through the
	 * escaper
	 * @return the method body
	 */
	static MethodCode buildInstToStringBody(ClassEntry objectArrayClass, ClassEntry stringArrayClass,
			ClassEntry stringBuilderClass, MethodRefEntry sbInitStr, MethodRefEntry sbAppendStr,
			MethodRefEntry sbToString, MethodRefEntry objectEquals, MethodRefEntry elementFormatter,
			StringEntry structKindStr, StringEntry openStructStr, StringEntry openClassStr, StringEntry closeStructStr,
			StringEntry closeClassStr, StringEntry keySepStr, StringEntry spaceStr, StringEntry pathnameKindStr,
			@org.jspecify.annotations.Nullable StringEntry pathnamePrefixStr, MethodRefEntry opaqueTest,
			StringEntry opaqueKindStr, @org.jspecify.annotations.Nullable MethodRefEntry slotKeyEscaper,
			@org.jspecify.annotations.Nullable MethodRefEntry namedKeys, RenderGuardRefs guard) {
		MethodCode code = new MethodCode();
		// layout = (String[]) arr[0]
		code.aload(0);
		code.iconst_0();
		code.aaload();
		code.checkcast(stringArrayClass);
		code.astore(2);
		// A PATHNAME layout short-circuits the slot-name loop entirely (CLHS
		// 22.1.3.11): prin1 is "#P" + the escaped namestring, princ the bare
		// namestring -- the element formatter already renders a string both ways.
		code.aload(2);
		code.iconst_2();
		code.aaload();
		code.ldc(pathnameKindStr);
		code.invokevirtual(objectEquals);
		MethodCode.Label ifNotPathname = code.newLabel();
		code.ifeq(ifNotPathname);
		if (pathnamePrefixStr == null) {
			// princ: return format(arr[1])
			code.aload(0);
			code.iconst_1();
			code.aaload();
			code.invokestatic(elementFormatter);
			code.areturn();
		}
		else {
			// prin1: return new StringBuilder("#P").append(format(arr[1])).toString()
			code.new_(stringBuilderClass);
			code.dup();
			code.ldc(pathnamePrefixStr);
			code.invokespecial(sbInitStr);
			code.aload(0);
			code.iconst_1();
			code.aaload();
			code.invokestatic(elementFormatter);
			code.invokevirtual(sbAppendStr);
			code.invokevirtual(sbToString);
			code.areturn();
		}
		code.labelBinding(ifNotPathname);
		// An OPAQUE layout (the %STREAM value) short-circuits to "#<NAME>" with no slots
		// in EITHER escape mode: the HANDLE slot is backend-local (a table index here, a
		// WASI fd there, a wasm linear-memory address) and must never reach the output
		// (.kb/emitted-output-determinism.md). Same text as the async #<STREAM> tag and
		// the other two backends; placed before the cycle guard, which its slot-free
		// rendering cannot need.
		code.aload(2);
		code.iconst_2();
		code.aaload();
		code.ldc(opaqueKindStr);
		code.invokevirtual(opaqueTest);
		MethodCode.Label ifNotOpaque = code.newLabel();
		code.ifeq(ifNotOpaque);
		// return new StringBuilder("#<").append(layout[1]).append(">").toString()
		code.new_(stringBuilderClass);
		code.dup();
		code.ldc(openClassStr);
		code.invokespecial(sbInitStr);
		code.aload(2);
		code.iconst_1();
		code.aaload();
		code.invokevirtual(sbAppendStr);
		code.ldc(closeClassStr);
		code.invokevirtual(sbAppendStr);
		code.invokevirtual(sbToString);
		code.areturn();
		code.labelBinding(ifNotOpaque);
		// The cycle guard (the shared RenderGuardRefs discipline, kept in step by
		// JvmLispCompilerTest.compileAndRunPrintOfACyclicInstanceGraphIsFinite): an
		// instance already on the current rendering path -- a scene graph's
		// parent/children pair is the everyday case -- or the frame past the 256-frame
		// depth cap returns "#", the *print-level* cutoff marker, instead of
		// overflowing the stack. Placed AFTER the pathname arm, whose one slot is a
		// string and cannot recurse, so only the one return below needs the pop.
		emitRenderGuardEnter(code, guard);
		// The opener is chosen into a local BEFORE the StringBuilder is allocated: a
		// branch merge with an uninitialized NEW on the operand stack is exactly what
		// the offline StackMapTable computation should never have to model.
		emitKindChoice(code, objectEquals, structKindStr, openStructStr, openClassStr);
		code.new_(stringBuilderClass);
		code.dup();
		code.aload(4);
		code.invokespecial(sbInitStr);
		code.astore(1);
		// sb.append(format(layout[1])) -- the type's name, a symbol
		code.aload(1);
		code.aload(2);
		code.iconst_1();
		code.aaload();
		code.invokestatic(elementFormatter);
		code.invokevirtual(sbAppendStr);
		code.pop();
		// for (i = 3; i < layout.length; i++) sb.append(" :").append(layout[i])
		// .append(' ').append(format(arr[i - 2]))
		code.iconst_3();
		code.istore(3);
		MethodCode.Label loopStart = code.newBoundLabel();
		code.iload(3);
		code.aload(2);
		code.arraylength();
		MethodCode.Label ifDone = code.newLabel();
		code.if_icmpge(ifDone);
		emitAppendConst(code, sbAppendStr, keySepStr);
		code.aload(1);
		code.aload(2);
		code.iload(3);
		code.aaload();
		if (slotKeyEscaper != null && namedKeys != null) {
			MethodCode.Label named = code.newLabel();
			code.aload(2);
			code.invokestatic(namedKeys);
			code.ifne(named);
			code.invokestatic(slotKeyEscaper);
			code.labelBinding(named);
		}
		else if (slotKeyEscaper != null) {
			code.invokestatic(slotKeyEscaper);
		}
		code.invokevirtual(sbAppendStr);
		code.pop();
		emitAppendConst(code, sbAppendStr, spaceStr);
		code.aload(1);
		code.aload(0);
		code.iload(3);
		code.iconst_2();
		code.isub();
		code.aaload();
		code.invokestatic(elementFormatter);
		code.invokevirtual(sbAppendStr);
		code.pop();
		code.iinc(3, 1);
		code.goto_(loopStart);
		code.labelBinding(ifDone);
		emitKindChoice(code, objectEquals, structKindStr, closeStructStr, closeClassStr);
		code.aload(1);
		code.aload(4);
		code.invokevirtual(sbAppendStr);
		code.pop();
		code.aload(1);
		code.invokevirtual(sbToString);
		emitRenderGuardExitAndReturn(code, guard);
		return code;
	}

	/**
	 * Emits the shared cycle guard's ENTER: lazily allocates the {@code _renderPath}
	 * array, scans it for the value in local 0 (identity, {@code if_acmpne} -- the same
	 * value REACHABLE twice on a finite path still renders twice), and pushes the value
	 * over ONE read of {@code _renderDepth} -- a served program's request threads may
	 * print concurrently over these shared statics, so every array index is
	 * bounds-checked against the SAME read that stores it: a race can at worst misplace a
	 * {@code "#"} marker, never index out of the path array. A value already on the path,
	 * or the frame past the depth cap, RETURNS {@code "#"} instead of entering. Local 3
	 * is scratch (an int); callers run this before local 3's own use begins.
	 */
	private static void emitRenderGuardEnter(MethodCode code, RenderGuardRefs guard) {
		// if (_renderPath == null) _renderPath = new Object[256];
		code.getstatic(guard.pathField());
		MethodCode.Label ifPathInited = code.newLabel();
		code.ifnonnull(ifPathInited);
		code.loadConstant(RENDER_DEPTH_CAP);
		code.anewarray(guard.objectClass());
		code.putstatic(guard.pathField());
		code.labelBinding(ifPathInited);
		// for (i = 0; i < _renderDepth; i++) if (_renderPath[i] == arg) return "#";
		code.iconst_0();
		code.istore(3);
		MethodCode.Label scanStart = code.newBoundLabel();
		code.iload(3);
		code.getstatic(guard.depthField());
		MethodCode.Label scanDone = code.newLabel();
		code.if_icmpge(scanDone);
		code.getstatic(guard.pathField());
		code.iload(3);
		code.aaload();
		code.aload(0);
		MethodCode.Label scanMiss = code.newLabel();
		code.if_acmpne(scanMiss);
		code.ldc(guard.depthMarkerStr());
		code.areturn();
		code.labelBinding(scanMiss);
		code.iinc(3, 1);
		code.goto_(scanStart);
		code.labelBinding(scanDone);
		// i = _renderDepth; if (i >= 256) return "#"; _renderPath[i] = arg;
		// _renderDepth = i + 1;
		code.getstatic(guard.depthField());
		code.istore(3);
		code.iload(3);
		code.loadConstant(RENDER_DEPTH_CAP);
		MethodCode.Label underCap = code.newLabel();
		code.if_icmplt(underCap);
		code.ldc(guard.depthMarkerStr());
		code.areturn();
		code.labelBinding(underCap);
		code.getstatic(guard.pathField());
		code.iload(3);
		code.aload(0);
		code.aastore();
		code.iload(3);
		code.iconst_1();
		code.iadd();
		code.putstatic(guard.depthField());
	}

	/**
	 * Emits the shared cycle guard's EXIT under the rendered string already on the
	 * operand stack, then the {@code areturn}: over one read like the push
	 * ({@code i = _renderDepth - 1; if (i < 0) _renderDepth = 0 else { _renderPath[i] =
	 * null; _renderDepth = i; }}). No finally is needed -- the render helpers the guarded
	 * bodies call do not throw; the clamp is for a rendering RACE (concurrent request
	 * threads), which may misplace a marker but never index out of the array. Local 3 is
	 * scratch.
	 */
	private static void emitRenderGuardExitAndReturn(MethodCode code, RenderGuardRefs guard) {
		code.getstatic(guard.depthField());
		code.iconst_1();
		code.isub();
		code.istore(3);
		code.iload(3);
		MethodCode.Label popClamp = code.newLabel();
		code.iflt(popClamp);
		code.getstatic(guard.pathField());
		code.iload(3);
		code.aconst_null();
		code.aastore();
		code.iload(3);
		code.putstatic(guard.depthField());
		code.areturn();
		code.labelBinding(popClamp);
		code.iconst_0();
		code.putstatic(guard.depthField());
		code.areturn();
	}

	// Stores structText or classText into local 4, depending on layout[2].equals("S").
	private static void emitKindChoice(MethodCode code, MethodRefEntry objectEquals, StringEntry structKindStr,
			StringEntry structText, StringEntry classText) {
		code.aload(2);
		code.iconst_2();
		code.aaload();
		code.ldc(structKindStr);
		code.invokevirtual(objectEquals);
		MethodCode.Label ifClass = code.newLabel();
		code.ifeq(ifClass);
		code.ldc(structText);
		code.astore(4);
		MethodCode.Label gotoDone = code.newLabel();
		code.goto_(gotoDone);
		code.labelBinding(ifClass);
		code.ldc(classText);
		code.astore(4);
		code.labelBinding(gotoDone);
	}

	// sb.append(<constant>); pop
	private static void emitAppendConst(MethodCode code, MethodRefEntry sbAppendStr, StringEntry text) {
		code.aload(1);
		code.ldc(text);
		code.invokevirtual(sbAppendStr);
		code.pop();
	}

	// Emits, inside the Object[] branch of a lisp-to-string body, the instance test:
	// "if (arr[0] instanceof String[]) return _instToString(arr);". A no-op when the
	// program can build no instance, so its bytes stay out entirely.
	private static MethodCode.@org.jspecify.annotations.Nullable Label emitInstanceBranch(MethodCode code,
			@org.jspecify.annotations.Nullable InstPrint instPrint, boolean display) {
		if (instPrint == null) {
			return null;
		}
		code.aload(1);
		code.iconst_0();
		code.aaload();
		code.instanceOf(instPrint.stringArrayClass());
		MethodCode.Label ifNotInst = code.newLabel();
		code.ifeq(ifNotInst);
		code.aload(1);
		code.invokestatic(display ? instPrint.instToDisplayString() : instPrint.instToString());
		code.areturn();
		return ifNotInst;
	}

	// Emits the function-value arm of the two renderers, at the position where the
	// value is known to be an Object[] whose slot 1 holds an Integer funcId (arr is in
	// local slot 1). Reads as: String name = _funName(((Integer)arr[0]).intValue());
	// return name == null ? "#<lambda>" : "#<function " + name + ">"; -- the
	// interpreter's LispLambda.print() answer, where the funcId not in the table is the
	// runtime sentinel for interpreted lambdas and prints anonymous. A funcId the table
	// answers null for is the ONLY route to "#<lambda>" beyond an empty table, so the
	// two renderers cannot drift on which closures are named. Uses local slot 2.
	private static void emitFuncValPrint(MethodCode code, FuncPrint fp) {
		if (fp.funNameMethod() == null) {
			// No named function can reach printing: every closure value is anonymous.
			code.ldc(fp.lambdaStr());
			code.areturn();
			return;
		}
		code.aload(1);
		code.iconst_0();
		code.aaload();
		code.checkcast(fp.integerClass());
		code.invokevirtual(fp.integerValue());
		code.invokestatic(fp.funNameMethod());
		code.astore(2);
		code.aload(2);
		MethodCode.Label ifNamed = code.newLabel();
		code.ifnonnull(ifNamed);
		code.ldc(fp.lambdaStr());
		code.areturn();
		code.labelBinding(ifNamed);
		code.ldc(fp.prefix());
		code.aload(2);
		code.invokevirtual(fp.stringConcat());
		code.ldc(fp.suffix());
		code.invokevirtual(fp.stringConcat());
		code.areturn();
	}

	/**
	 * Builds {@code _funName}: a static {@code (I)Ljava/lang/String;} table from funcId
	 * to the name it was defined under, or null for a funcId with no name (the runtime
	 * sentinel, and any funcId the gate dropped). The reverse direction of the
	 * {@code _lookup} registry, gated on the same funcId set so the two agree on which
	 * functions carry names at run time.
	 * <p>
	 * The rows go through the dispatch tables' machinery: cut into segments under
	 * {@link #DISPATCH_SEGMENT_BUDGET} (one linear chain of 2,138 rows was 23 KB, past
	 * HotSpot's HugeMethodLimit), each searched by {@link #emitDispatchTree}; past one
	 * segment {@code _funName} is a router ({@link #emitSegmentRouter}) tail-calling
	 * {@code _funName$k}. Cutting the rows also bounds the pool references any one method
	 * holds, which the class splitter cannot divide.
	 * @param entries funcId to name string constant, in ascending funcId order
	 * @param cp the constant pool
	 * @param thisClass the generated class
	 * @return the methods, {@code _funName} first
	 */
	static List<JvmLispCompiler.DispatchMethod> buildFunNameMethods(SortedMap<Integer, StringEntry> entries,
			ConstantPool cp, ClassEntry thisClass) {
		List<Case> cases = new ArrayList<>();
		for (Map.Entry<Integer, StringEntry> entry : entries.entrySet()) {
			MethodCode body = new MethodCode();
			body.ldc(entry.getValue());
			body.areturn();
			cases.add(new Case(entry.getKey(), body));
		}
		List<int[]> ranges = partitionCases(cases);
		boolean routed = ranges.size() > 1;
		Utf8Entry descUtf8 = cp.utf8Entry(FUN_NAME_DESC);
		List<MethodRefEntry> segmentRefs = new ArrayList<>();
		if (routed) {
			for (int k = 0; k < ranges.size(); k++) {
				segmentRefs.add(cp.methodRef(thisClass, cp.utf8Entry(FUN_NAME_NAME + "$" + k), descUtf8));
			}
		}
		List<JvmLispCompiler.DispatchMethod> methods = new ArrayList<>();
		for (int segment = 0; segment <= (routed ? ranges.size() : 0); segment++) {
			String name = segment == 0 ? FUN_NAME_NAME : FUN_NAME_NAME + "$" + (segment - 1);
			MethodCode code = new MethodCode();
			if (routed && segment == 0) {
				emitSegmentRouter(code, cp, cases, ranges, 0, ranges.size() - 1, 0, args -> args.iload(0), segmentRefs);
			}
			else {
				int[] range = routed ? ranges.get(segment - 1) : new int[] { 0, cases.size() - 1 };
				MethodCode.Label miss = code.newLabel();
				emitDispatchTree(code, cp, cases, range[0], range[1], 0, miss);
				code.labelBinding(miss);
				code.aconst_null();
				code.areturn();
			}
			methods.add(new JvmLispCompiler.DispatchMethod(cp.utf8Entry(name), descUtf8, code));
		}
		return methods;
	}

	// Emits "if (val instanceof CompletableFuture) return "#<FUTURE>";" at the current
	// position. A no-op when the program cannot create futures, keeping the branch out
	// of future-free programs.
	private static void emitFutureBranch(MethodCode code, @org.jspecify.annotations.Nullable FuturePrint futurePrint) {
		if (futurePrint == null) {
			return;
		}
		code.aload(0);
		code.instanceOf(futurePrint.futureClass());
		MethodCode.Label skip = code.newLabel();
		code.ifeq(skip);
		code.ldc(futurePrint.futureStr());
		code.areturn();
		code.labelBinding(skip);
		emitMarkerPrintBranch(code, futurePrint, true);
		emitMarkerPrintBranch(code, futurePrint, false);
	}

	// Emits "if (val is Object[3] headed by the stream/read-token marker) return the
	// opaque label" -- streams print as #<STREAM>, pending stream-read tokens as the
	// future label. A no-op when the async value machinery is absent.
	private static void emitMarkerPrintBranch(MethodCode code, FuturePrint futurePrint, boolean stream) {
		StringEntry marker = stream ? futurePrint.streamMarker() : futurePrint.readMarker();
		StringEntry label = stream ? futurePrint.streamStr() : futurePrint.futureStr();
		if (marker == null || label == null || futurePrint.objectArrayClass() == null) {
			return;
		}
		MethodCode.Label skips = code.newLabel();
		code.aload(0);
		code.instanceOf(futurePrint.objectArrayClass());
		code.ifeq(skips);
		code.aload(0);
		code.checkcast(futurePrint.objectArrayClass());
		code.arraylength();
		code.iconst_3();
		code.if_icmpne(skips);
		code.aload(0);
		code.checkcast(futurePrint.objectArrayClass());
		code.iconst_0();
		code.aaload();
		code.ldc(marker);
		code.if_acmpne(skips);
		code.ldc(label);
		code.areturn();
		code.labelBinding(skips);
	}

	// Emits "if (val is the compiled hash-table class) return "#<HASH-TABLE :TEST EQUAL
	// :COUNT ".concat(Integer.toString(count)).concat(">")" -- the interpreter's
	// LispHashTable.print() answer, so all four backends print one table identically. A
	// no-op in a program that never makes a table.
	private static void emitHashTableBranch(MethodCode code, @org.jspecify.annotations.Nullable HashPrint hashPrint) {
		if (hashPrint == null) {
			return;
		}
		code.aload(0);
		code.instanceOf(hashPrint.mapClass());
		MethodCode.Label skip = code.newLabel();
		code.ifeq(skip);
		if (hashPrint.equalpTag() != null && hashPrint.equalpTest() != null && hashPrint.testCode() == null) {
			// The table says which test it implements: equalp when it folds its keys,
			// equal otherwise. Only a program that can build one carries the branch.
			code.aload(0);
			code.invokestatic(hashPrint.equalpTest());
			MethodCode.Label notEqualp = code.newLabel();
			code.ifnull(notEqualp);
			code.ldc(hashPrint.equalpTag());
			MethodCode.Label haveTag = code.newLabel();
			code.goto_(haveTag);
			code.labelBinding(notEqualp);
			code.ldc(hashPrint.tag());
			code.labelBinding(haveTag);
		}
		else if (hashPrint.testCode() != null && hashPrint.eqlTag() != null && hashPrint.eqTag() != null) {
			// The table says which of the four tests it implements, read off its test
			// code. Only a program that can build an identity table carries the
			// branch; an equalp-only program keeps the two-way shape above.
			code.aload(0);
			code.invokestatic(hashPrint.testCode());
			code.iconst_2();
			MethodCode.Label isEql = code.newLabel();
			code.if_icmpeq(isEql);
			code.aload(0);
			code.invokestatic(hashPrint.testCode());
			code.iconst_3();
			MethodCode.Label isEq = code.newLabel();
			code.if_icmpeq(isEq);
			code.aload(0);
			code.invokestatic(hashPrint.testCode());
			code.iconst_1();
			MethodCode.Label isEqualp = code.newLabel();
			code.if_icmpeq(isEqualp);
			code.ldc(hashPrint.tag());
			MethodCode.Label haveTag = code.newLabel();
			code.goto_(haveTag);
			code.labelBinding(isEql);
			code.ldc(hashPrint.eqlTag());
			MethodCode.Label haveEql = code.newLabel();
			code.goto_(haveEql);
			code.labelBinding(isEq);
			code.ldc(hashPrint.eqTag());
			MethodCode.Label haveEq = code.newLabel();
			code.goto_(haveEq);
			code.labelBinding(isEqualp);
			if (hashPrint.equalpTag() != null) {
				code.ldc(hashPrint.equalpTag());
			}
			else {
				code.ldc(hashPrint.tag());
			}
			code.labelBinding(haveTag);
			code.labelBinding(haveEql);
			code.labelBinding(haveEq);
		}
		else {
			code.ldc(hashPrint.tag());
		}
		code.aload(0);
		code.invokestatic(hashPrint.mapSize());
		code.invokestatic(hashPrint.intToString());
		code.invokevirtual(hashPrint.stringConcat());
		code.ldc(hashPrint.suffix());
		code.invokevirtual(hashPrint.stringConcat());
		code.areturn();
		code.labelBinding(skip);
	}

	/**
	 * Emits the final fallback of {@code _lispToString}/{@code _lispToDisplayString}:
	 * plain {@code val.toString()}, preceded -- when {@code java:} interop is in use --
	 * by a {@code #<java class.Name>} branch for wrapped host objects. {@code BigInteger}
	 * (a promoted Lisp integer) still falls through to {@code toString()}, which is its
	 * decimal digits.
	 */
	/** One guarded bridge print branch of {@link #emitDefaultTail}. */
	private static void emitBridgePrintHook(MethodCode code, @org.jspecify.annotations.Nullable BridgePrint hook) {
		if (hook == null) {
			return;
		}
		code.getstatic(hook.initedField());
		MethodCode.Label notInited = code.newLabel();
		code.ifeq(notInited);
		code.aload(0);
		code.invokestatic(hook.print());
		code.dup();
		MethodCode.Label notHandled = code.newLabel();
		code.ifnull(notHandled);
		code.areturn();
		code.labelBinding(notHandled);
		code.pop();
		code.labelBinding(notInited);
	}

	private static void emitDefaultTail(MethodCode code, MethodRefEntry objectToString,
			@org.jspecify.annotations.Nullable JavaPrint javaPrint,
			@org.jspecify.annotations.Nullable BridgePrint ffiPrint) {
		// The ffi: print hook: if (_ffiInited != 0)
		// { String s = Bridge.print(val); if (s != null) return s; } -- ahead of the
		// java: branch, which would otherwise claim the pointer as a host object.
		emitBridgePrintHook(code, ffiPrint);
		if (javaPrint != null) {
			MethodCode.Label toStringBranches = code.newLabel();
			code.aload(0);
			code.instanceOf(javaPrint.bigIntegerClass());
			code.ifne(toStringBranches);
			// return "#<java ".concat(val.getClass().getName()).concat(">");
			code.ldc(javaPrint.prefix());
			code.aload(0);
			code.invokevirtual(javaPrint.objectGetClass());
			code.invokevirtual(javaPrint.classGetName());
			code.invokevirtual(javaPrint.stringConcat());
			code.ldc(javaPrint.suffix());
			code.invokevirtual(javaPrint.stringConcat());
			code.areturn();
			code.labelBinding(toStringBranches);
		}
		code.aload(0);
		code.invokevirtual(objectToString);
		code.areturn();
	}

	// Emits one packed-array print branch: "if (val instanceof <arrayClass>) return
	// arrayToString(_fvToGeneral(val)).replaceFirst("^#\\d*A?\\(", <prefixRepl>);". The
	// element data is rendered exactly as the general array counterpart (single-float
	// widens
	// f32->f64 inside _fvToGeneral), then the leading #/#nA prefix is rewritten to #d( /
	// #f(
	// so the printed form round-trips to a packed array.
	private static void emitPackedPrintBranch(MethodCode code, ClassEntry arrayClass,
			MethodRefEntry arrayToStringMethod, PackedPrint packedPrint, StringEntry prefixRepl) {
		code.aload(0);
		code.instanceOf(arrayClass);
		MethodCode.Label ifNotPacked = code.newLabel();
		code.ifeq(ifNotPacked);
		code.aload(0);
		code.invokestatic(packedPrint.fvToGeneralMethod());
		code.invokestatic(arrayToStringMethod);
		code.ldc(packedPrint.prefixRegex());
		code.ldc(prefixRepl);
		code.invokevirtual(packedPrint.stringReplaceFirst());
		code.areturn();
		code.labelBinding(ifNotPacked);
	}

	// Emits "if (val instanceof ArrayList) return arrayToString(val);" at the current
	// position, used by both the prin1 and princ string builders. A no-op when arrays are
	// not used (both args null), keeping the branch out of array-free programs. When the
	// program uses packed float arrays a preceding "if (val instanceof double[]) return
	// arrayToString(_fvToGeneral(val)).replaceFirst("^#\\d*A?\\(", "#d(");" branch
	// renders a
	// packed double[] through the #d(...) syntax (so it round-trips to a packed array):
	// the
	// element data is rendered exactly as the general counterpart, then the leading
	// #/#nA prefix is rewritten to #d. A mutable CHARACTER VECTOR (an ArrayList that
	// _strv normalizes to a String) renders like a string instead of #(...): the prin1
	// body (stringLength/stringSubstring null) returns the quote-framed _strv result
	// verbatim, the princ body strips the surrounding quotes with substring like its
	// String branch.
	private static void emitArrayBranch(MethodCode code, @org.jspecify.annotations.Nullable ClassEntry arrayListClass,
			@org.jspecify.annotations.Nullable MethodRefEntry arrayToStringMethod,
			@org.jspecify.annotations.Nullable PackedPrint packedPrint,
			@org.jspecify.annotations.Nullable PackedIntPrint packedIntPrint,
			@org.jspecify.annotations.Nullable MethodRefEntry strvMethod, ClassEntry stringClass,
			@org.jspecify.annotations.Nullable MethodRefEntry stringLength,
			@org.jspecify.annotations.Nullable MethodRefEntry stringSubstring,
			@org.jspecify.annotations.Nullable MethodRefEntry strEscMethod,
			@org.jspecify.annotations.Nullable JavaPrint javaPrint) {
		if (arrayListClass == null || arrayToStringMethod == null) {
			return;
		}
		if (packedIntPrint != null) {
			// if (val is a packed integer vector) return
			// arrayToString(_ivToGeneral(val));
			// -- a plain #(...) vector, no prefix rewrite.
			code.aload(0);
			code.instanceOf(packedIntPrint.byteArrayClass());
			MethodCode.Label notOctets = code.newLabel();
			code.ifeq(notOctets);
			MethodCode.Label isPackedInt = code.newLabel();
			code.goto_(isPackedInt);
			code.labelBinding(notOctets);
			code.aload(0);
			code.instanceOf(packedIntPrint.longArrayClass());
			MethodCode.Label ifNotPackedInt = code.newLabel();
			code.ifeq(ifNotPackedInt);
			code.labelBinding(isPackedInt);
			code.aload(0);
			code.invokestatic(packedIntPrint.ivToGeneralMethod());
			code.invokestatic(arrayToStringMethod);
			code.areturn();
			code.labelBinding(ifNotPackedInt);
		}
		if (packedPrint != null) {
			// if (val instanceof double[]) -> #d(...); if (val instanceof float[]) ->
			// #f(...)
			emitPackedPrintBranch(code, packedPrint.doubleArrayClass(), arrayToStringMethod, packedPrint,
					packedPrint.prefixRepl());
			emitPackedPrintBranch(code, packedPrint.floatArrayClass(), arrayToStringMethod, packedPrint,
					packedPrint.prefixReplSingle());
			// if (val instanceof short[]) -> #bf16(...)
			emitPackedPrintBranch(code, packedPrint.shortArrayClass(), arrayToStringMethod, packedPrint,
					packedPrint.prefixReplBFloat16());
			if (packedPrint.quantizedClass() != null && packedPrint.qmToString() != null) {
				// if (val instanceof RontoQuantizedMatrix) return _qmToString(val); --
				// the
				// quantized matrix's #<quantized-matrix q8-0 (rows cols)>, the same for
				// prin1 and princ (.kb/quantized-matrix.md).
				code.aload(0);
				code.instanceOf(packedPrint.quantizedClass());
				MethodCode.Label ifNotQuantized = code.newLabel();
				code.ifeq(ifNotQuantized);
				code.aload(0);
				code.invokestatic(packedPrint.qmToString());
				code.areturn();
				code.labelBinding(ifNotQuantized);
			}
		}
		code.aload(0);
		code.instanceOf(arrayListClass);
		MethodCode.Label notArray = code.newLabel();
		code.ifeq(notArray);
		if (javaPrint != null) {
			// A java: call can answer an ArrayList of its own, which is a host object and
			// falls through to the #<java ...> tail.
			code.aload(0);
			code.invokestatic(java.util.Objects.requireNonNull(javaPrint.lispArray()));
			code.ifeq(notArray);
		}
		if (strvMethod != null) {
			// Object s = _strv(val); if (s instanceof String) -> character vector
			code.aload(0);
			code.invokestatic(strvMethod);
			code.astore(1);
			code.aload(1);
			code.instanceOf(stringClass);
			MethodCode.Label ifPlainArray = code.newLabel();
			code.ifeq(ifPlainArray);
			code.aload(1);
			code.checkcast(stringClass);
			if (stringLength == null || stringSubstring == null) {
				// prin1: the quote-framed string, escaped exactly like the String branch
				code.invokestatic(java.util.Objects.requireNonNull(strEscMethod));
				code.areturn();
			}
			else {
				// princ: return s.substring(1, s.length() - 1)
				code.astore(1);
				code.aload(1);
				code.iconst_1();
				code.aload(1);
				code.invokevirtual(stringLength);
				code.iconst_1();
				code.isub();
				code.invokevirtual(stringSubstring);
				code.areturn();
			}
			code.labelBinding(ifPlainArray);
		}
		code.aload(0);
		code.invokestatic(arrayToStringMethod);
		code.areturn();
		code.labelBinding(notArray);
	}

}
