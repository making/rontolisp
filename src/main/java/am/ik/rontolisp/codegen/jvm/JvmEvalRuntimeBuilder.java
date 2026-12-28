package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.jvm.MethodCode;
import am.ik.rontolisp.ClConstants;
import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.macro.EvalMacroRows;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.jvm.ConstantPool;
import org.jspecify.annotations.Nullable;

/**
 * Builds the JVM bytecode for the runtime {@code eval} interpreter and its supporting
 * helpers ({@code _lookup}, {@code _envLookup}, {@code _apply}, {@code _store}).
 *
 * <p>
 * The interpreter is a small tree walker that runs at runtime inside the generated class.
 * It implements a lexical environment plus a persistent global environment. An
 * environment is an association list of bindings, each binding a
 * {@code Object[2]{nameSymbol, value}} cell, with the empty environment being
 * {@code null}. Variable references walk the environment comparing the symbol's string
 * content via {@link String#equals}; if no lexical binding is found the global
 * environment (the static {@code _genv} field) is consulted, then the function registry.
 *
 * <p>
 * Runtime value representation (shared with the compiled output): {@code null} is nil,
 * {@code Long} an integer, {@code Double} a float, a {@code String} a symbol (or a string
 * literal when it starts with {@code "}), an {@code Object[2]} a cons cell, and an
 * {@code Object[]} whose first element is an {@code Integer} a function value. Compiled
 * functions use {@code Object[]{Integer funcId, captures...}}; interpreted closures
 * created by {@code lambda} use the sentinel {@code Object[]{Integer(-1), lambdaTail,
 * capturedEnv}} where {@code lambdaTail = ((params) body...)}.
 */
final class JvmEvalRuntimeBuilder {

	/** A char constant for the {@code "} byte that marks a string literal. */
	private static final int QUOTE_CHAR = '"';

	/**
	 * Holds the constant-pool entries and function table needed to emit the eval runtime.
	 * Built with {@link #builder()} so that each entry is named at the call site rather
	 * than positional. Accessors mirror the names of the fields they expose.
	 */
	static final class EvalConstants {

		private final ConstantPool cp;

		private final ClassEntry objectClass;

		private final ClassEntry objectArrayClass;

		private final ClassEntry integerClass;

		private final ClassEntry longClass;

		private final ClassEntry doubleClass;

		private final ClassEntry stringClass;

		private final MethodRefEntry integerValueOf;

		private final MethodRefEntry integerValue;

		private final MethodRefEntry longValueOf;

		private final MethodRefEntry longValue;

		private final MethodRefEntry stringCharAt;

		private final MethodRefEntry stringLength;

		private final MethodRefEntry objectEquals;

		private final MethodRefEntry evalRef;

		private final MethodRefEntry applyRef;

		private final @Nullable MethodRefEntry applyRawRef;

		private final MethodRefEntry storeRef;

		private final MethodRefEntry envLookupRef;

		private final MethodRefEntry lookupRef;

		private final @Nullable MethodRefEntry funcrefRef;

		private final MethodRefEntry notFnRef;

		private final FieldRefEntry genvField;

		private final FieldRefEntry fenvField;

		private final MethodRefEntry[] invoke;

		private final MethodRefEntry invokeSpread;

		private final Map<String, JvmLispCompiler.FunctionInfo> functions;

		private final @Nullable MethodRefEntry arityChkRef;

		private final @Nullable MethodRefEntry globalAccessRef;

		private final @Nullable JvmMvChannel valueChannel;

		private final JvmArityOperators arityOperators;

		private final Set<String> fenvForwarders;

		private final ClassEntry thisClass;

		private final List<String> funcallableTags;

		private EvalConstants(Builder b) {
			this.cp = Objects.requireNonNull(b.cp);
			this.objectClass = Objects.requireNonNull(b.objectClass);
			this.objectArrayClass = Objects.requireNonNull(b.objectArrayClass);
			this.integerClass = Objects.requireNonNull(b.integerClass);
			this.longClass = Objects.requireNonNull(b.longClass);
			this.doubleClass = Objects.requireNonNull(b.doubleClass);
			this.stringClass = Objects.requireNonNull(b.stringClass);
			this.integerValueOf = Objects.requireNonNull(b.integerValueOf);
			this.integerValue = Objects.requireNonNull(b.integerValue);
			this.longValueOf = Objects.requireNonNull(b.longValueOf);
			this.longValue = Objects.requireNonNull(b.longValue);
			this.stringCharAt = Objects.requireNonNull(b.stringCharAt);
			this.stringLength = Objects.requireNonNull(b.stringLength);
			this.objectEquals = Objects.requireNonNull(b.objectEquals);
			this.evalRef = Objects.requireNonNull(b.evalRef);
			this.applyRef = Objects.requireNonNull(b.applyRef);
			this.applyRawRef = b.applyRawRef;
			this.storeRef = Objects.requireNonNull(b.storeRef);
			this.envLookupRef = Objects.requireNonNull(b.envLookupRef);
			this.lookupRef = Objects.requireNonNull(b.lookupRef);
			this.funcrefRef = b.funcrefRef;
			this.notFnRef = Objects.requireNonNull(b.notFnRef);
			this.genvField = Objects.requireNonNull(b.genvField);
			this.fenvField = Objects.requireNonNull(b.fenvField);
			this.invoke = Objects.requireNonNull(b.invoke);
			this.invokeSpread = Objects.requireNonNull(b.invokeSpread);
			this.functions = Objects.requireNonNull(b.functions);
			this.arityChkRef = b.arityChkRef;
			this.globalAccessRef = b.globalAccessRef;
			this.valueChannel = b.valueChannel;
			this.arityOperators = Objects.requireNonNull(b.arityOperators);
			this.fenvForwarders = b.fenvForwarders;
			this.thisClass = Objects.requireNonNull(b.thisClass);
			this.funcallableTags = b.funcallableTags;
		}

		ConstantPool cp() {
			return this.cp;
		}

		ClassEntry objectClass() {
			return this.objectClass;
		}

		ClassEntry objectArrayClass() {
			return this.objectArrayClass;
		}

		ClassEntry integerClass() {
			return this.integerClass;
		}

		ClassEntry longClass() {
			return this.longClass;
		}

		ClassEntry doubleClass() {
			return this.doubleClass;
		}

		ClassEntry stringClass() {
			return this.stringClass;
		}

		MethodRefEntry integerValueOf() {
			return this.integerValueOf;
		}

		MethodRefEntry integerValue() {
			return this.integerValue;
		}

		MethodRefEntry longValueOf() {
			return this.longValueOf;
		}

		MethodRefEntry longValue() {
			return this.longValue;
		}

		MethodRefEntry stringCharAt() {
			return this.stringCharAt;
		}

		MethodRefEntry stringLength() {
			return this.stringLength;
		}

		MethodRefEntry objectEquals() {
			return this.objectEquals;
		}

		MethodRefEntry evalRef() {
			return this.evalRef;
		}

		MethodRefEntry applyRef() {
			return this.applyRef;
		}

		MethodRefEntry storeRef() {
			return this.storeRef;
		}

		MethodRefEntry envLookupRef() {
			return this.envLookupRef;
		}

		MethodRefEntry lookupRef() {
			return this.lookupRef;
		}

		/**
		 * {@code _funcref(int)}: the canonical function-value box of a funcId, or null
		 * when this class carries no {@code _funcrefs} table -- then a registry hit boxes
		 * fresh per resolution, as it always did.
		 */
		@Nullable MethodRefEntry funcrefRef() {
			return this.funcrefRef;
		}

		/** {@code _notFn(Object)}: the exception applying a non-function raises. */
		MethodRefEntry notFnRef() {
			return this.notFnRef;
		}

		FieldRefEntry genvField() {
			return this.genvField;
		}

		FieldRefEntry fenvField() {
			return this.fenvField;
		}

		MethodRefEntry[] invoke() {
			return this.invoke;
		}

		MethodRefEntry invokeSpread() {
			return this.invokeSpread;
		}

		ClassEntry thisClass() {
			return this.thisClass;
		}

		Map<String, JvmLispCompiler.FunctionInfo> functions() {
			return this.functions;
		}

		/**
		 * {@code _arityChk(argList, shape)}: the count guard the spread cases carry,
		 * which the runtime's own count checks throw through too. Present wherever
		 * {@code _apply} is built.
		 */
		MethodRefEntry arityChkRef() {
			return Objects.requireNonNull(this.arityChkRef, "_arityChk is built only with _apply");
		}

		/**
		 * The shared accessor ({@code (%global-access name default store value)}) the
		 * runtime reads a special and assigns a global through, or null when the program
		 * runs no form through eval or does not carry it: a variable then lives in the
		 * {@code _genv} mirror alone, as it always did.
		 */
		@Nullable MethodRefEntry globalAccessRef() {
			return this.globalAccessRef;
		}

		/**
		 * The {@code %mv-spill} channel, or null when the program runs no form through
		 * eval or nothing can read it: what an arm leaves in it is what a consumer reads
		 * of the form it evaluated.
		 */
		@Nullable JvmMvChannel valueChannel() {
			return this.valueChannel;
		}

		/**
		 * The compile's arity-operator registry, still open while the runtime is built.
		 */
		JvmArityOperators arityOperators() {
			return this.arityOperators;
		}

		/**
		 * The names only a {@code (setf (symbol-function 'n) ...)} binds: their forwarder
		 * defun is in no registry, so {@code _eval} reports a call of one with no
		 * {@code _fenv} binding as undefined instead of answering nil.
		 */
		Set<String> fenvForwarders() {
			return this.fenvForwarders;
		}

		/**
		 * The funcallable layout tags {@code _apply} replaces an instance of by the
		 * function installed in it ({@link JvmFuncallableInstances}); empty for a program
		 * defining no funcallable class.
		 */
		List<String> funcallableTags() {
			return this.funcallableTags;
		}

		static Builder builder() {
			return new Builder();
		}

		static final class Builder {

			private @Nullable ConstantPool cp;

			private @Nullable ClassEntry objectClass;

			private @Nullable ClassEntry objectArrayClass;

			private @Nullable ClassEntry integerClass;

			private @Nullable ClassEntry longClass;

			private @Nullable ClassEntry doubleClass;

			private @Nullable ClassEntry stringClass;

			private @Nullable MethodRefEntry integerValueOf;

			private @Nullable MethodRefEntry integerValue;

			private @Nullable MethodRefEntry longValueOf;

			private @Nullable MethodRefEntry longValue;

			private @Nullable MethodRefEntry stringCharAt;

			private @Nullable MethodRefEntry stringLength;

			private @Nullable MethodRefEntry objectEquals;

			private @Nullable MethodRefEntry evalRef;

			private @Nullable MethodRefEntry applyRef;

			private @Nullable MethodRefEntry applyRawRef;

			private @Nullable MethodRefEntry storeRef;

			private @Nullable MethodRefEntry envLookupRef;

			private @Nullable MethodRefEntry lookupRef;

			private @Nullable MethodRefEntry funcrefRef;

			private @Nullable MethodRefEntry notFnRef;

			private @Nullable FieldRefEntry genvField;

			private @Nullable FieldRefEntry fenvField;

			private MethodRefEntry @Nullable [] invoke;

			private @Nullable MethodRefEntry invokeSpread;

			private @Nullable Map<String, JvmLispCompiler.FunctionInfo> functions;

			private @Nullable ClassEntry thisClass;

			Builder thisClass(ClassEntry thisClass) {
				this.thisClass = thisClass;
				return this;
			}

			private @Nullable MethodRefEntry arityChkRef;

			private @Nullable MethodRefEntry globalAccessRef;

			private @Nullable JvmMvChannel valueChannel;

			private @Nullable JvmArityOperators arityOperators;

			private Set<String> fenvForwarders = Set.of();

			private List<String> funcallableTags = List.of();

			Builder funcallableTags(List<String> tags) {
				this.funcallableTags = tags;
				return this;
			}

			Builder cp(ConstantPool cp) {
				this.cp = cp;
				return this;
			}

			Builder objectClass(ClassEntry c) {
				this.objectClass = c;
				return this;
			}

			Builder objectArrayClass(ClassEntry c) {
				this.objectArrayClass = c;
				return this;
			}

			Builder integerClass(ClassEntry c) {
				this.integerClass = c;
				return this;
			}

			Builder longClass(ClassEntry c) {
				this.longClass = c;
				return this;
			}

			Builder doubleClass(ClassEntry c) {
				this.doubleClass = c;
				return this;
			}

			Builder stringClass(ClassEntry c) {
				this.stringClass = c;
				return this;
			}

			Builder integerValueOf(MethodRefEntry m) {
				this.integerValueOf = m;
				return this;
			}

			Builder integerValue(MethodRefEntry m) {
				this.integerValue = m;
				return this;
			}

			Builder longValueOf(MethodRefEntry m) {
				this.longValueOf = m;
				return this;
			}

			Builder longValue(MethodRefEntry m) {
				this.longValue = m;
				return this;
			}

			Builder stringCharAt(MethodRefEntry m) {
				this.stringCharAt = m;
				return this;
			}

			Builder stringLength(MethodRefEntry m) {
				this.stringLength = m;
				return this;
			}

			Builder objectEquals(MethodRefEntry m) {
				this.objectEquals = m;
				return this;
			}

			Builder evalRef(MethodRefEntry m) {
				this.evalRef = m;
				return this;
			}

			Builder applyRawRef(MethodRefEntry m) {
				this.applyRawRef = m;
				return this;
			}

			Builder applyRef(MethodRefEntry m) {
				this.applyRef = m;
				return this;
			}

			Builder storeRef(MethodRefEntry m) {
				this.storeRef = m;
				return this;
			}

			Builder envLookupRef(MethodRefEntry m) {
				this.envLookupRef = m;
				return this;
			}

			Builder lookupRef(MethodRefEntry m) {
				this.lookupRef = m;
				return this;
			}

			Builder funcrefRef(@Nullable MethodRefEntry m) {
				this.funcrefRef = m;
				return this;
			}

			Builder notFnRef(MethodRefEntry m) {
				this.notFnRef = m;
				return this;
			}

			Builder genvField(FieldRefEntry f) {
				this.genvField = f;
				return this;
			}

			Builder fenvField(FieldRefEntry f) {
				this.fenvField = f;
				return this;
			}

			Builder invoke(MethodRefEntry[] invoke) {
				this.invoke = invoke;
				return this;
			}

			Builder invokeSpread(MethodRefEntry invokeSpread) {
				this.invokeSpread = invokeSpread;
				return this;
			}

			Builder functions(Map<String, JvmLispCompiler.FunctionInfo> functions) {
				this.functions = functions;
				return this;
			}

			Builder arityChkRef(@Nullable MethodRefEntry arityChkRef) {
				this.arityChkRef = arityChkRef;
				return this;
			}

			Builder valueChannel(@Nullable JvmMvChannel valueChannel) {
				this.valueChannel = valueChannel;
				return this;
			}

			Builder globalAccessRef(@Nullable MethodRefEntry globalAccessRef) {
				this.globalAccessRef = globalAccessRef;
				return this;
			}

			Builder arityOperators(JvmArityOperators arityOperators) {
				this.arityOperators = arityOperators;
				return this;
			}

			Builder fenvForwarders(Set<String> fenvForwarders) {
				this.fenvForwarders = fenvForwarders;
				return this;
			}

			EvalConstants build() {
				return new EvalConstants(this);
			}

		}

	}

	/** Maximum callable arity, matching the WASM backend. */
	static final int MAX_CALLABLE_ARITY = 7;

	private final Map<String, StringEntry> stringCache = new HashMap<>();

	private final EvalConstants k;

	private JvmEvalRuntimeBuilder(EvalConstants constants) {
		this.k = constants;
	}

	/**
	 * Emits {@code result = %global-access(name, sentinel, nil, nil); if (result !=
	 * sentinel) return result;} -- a special's value comes from its variable (the active
	 * dynamic binding, else the global), never from the {@code _genv} mirror, which no
	 * binding's restore touches. {@code sentinelSlot} holds an object nothing else can
	 * hold.
	 */
	private void specialValueReturn(MethodCode a, MethodRefEntry access, int nameSlot, int sentinelSlot,
			int resultSlot) {
		MethodCode.Label miss = a.newLabel();
		a.aload(nameSlot);
		a.aload(sentinelSlot);
		a.aconst_null();
		a.aconst_null();
		a.invokestatic(access);
		a.astore(resultSlot);
		a.aload(resultSlot);
		a.aload(sentinelSlot);
		a.if_acmpeq(miss);
		a.aload(resultSlot);
		a.areturn();
		a.labelBinding(miss);
	}

	/**
	 * {@link #globalVariableStore} for the place and value on the operand stack, which it
	 * leaves there: they pass through {@code placeSlot} and {@code valueSlot}. Nothing
	 * when the program carries no accessor.
	 */
	private void globalVariableStoreOfPair(MethodCode a, int placeSlot, int valueSlot, int envSlot) {
		if (this.k.globalAccessRef() == null) {
			return;
		}
		a.astore(valueSlot);
		a.astore(placeSlot);
		globalVariableStore(a, placeSlot, valueSlot, envSlot);
		a.aload(placeSlot);
		a.aload(valueSlot);
	}

	/**
	 * Emits {@code if (place instanceof String && _envLookup(place, env) == null)
	 * %global-access(place, nil, place, value);} -- the assignment of a variable no
	 * binding of the eval'd code holds reaches the compiled global the name names, as a
	 * compiled {@code setq} does (the active dynamic binding of a special, else the
	 * global); the {@code _store} that follows keeps the mirror. The place itself is the
	 * non-nil store flag. Nothing when the program carries no accessor.
	 */
	private void globalVariableStore(MethodCode a, int placeSlot, int valueSlot, int envSlot) {
		MethodRefEntry access = this.k.globalAccessRef();
		if (access == null) {
			return;
		}
		MethodCode.Label skip = a.newLabel();
		a.aload(placeSlot);
		a.instanceOf(this.k.stringClass());
		a.ifeq(skip);
		a.aload(placeSlot);
		a.aload(envSlot);
		a.invokestatic(this.k.envLookupRef());
		a.ifnonnull(skip);
		a.aload(placeSlot);
		a.aconst_null();
		a.aload(placeSlot);
		a.aload(valueSlot);
		a.invokestatic(access);
		a.pop();
		a.labelBinding(skip);
	}

	/**
	 * Emits {@code throw new RuntimeException("The variable NAME is unbound")} for the
	 * symbol in {@code slot}: the text the landing pad recovers the class and the name
	 * from, as {@code symbol-value}'s miss does ({@code JvmSymbolApiCompiler}).
	 */
	private void emitUnboundThrow(MethodCode a, int slot) {
		ClassEntry runtimeException = this.k.cp().classEntry("java/lang/RuntimeException");
		MethodRefEntry concat = this.k.cp()
			.methodRef(this.k.stringClass(), "concat", "(Ljava/lang/String;)Ljava/lang/String;");
		a.new_(runtimeException);
		a.dup();
		ldcStr(a, ClosRegistry.UNBOUND_VARIABLE_MESSAGE_PREFIX);
		aloadStr(a, slot);
		a.invokevirtual(concat);
		ldcStr(a, ClosRegistry.UNBOUND_VARIABLE_MESSAGE_SUFFIX);
		a.invokevirtual(concat);
		a.invokespecial(this.k.cp().methodRef(runtimeException, "<init>", "(Ljava/lang/String;)V"));
		a.athrow();
	}

	private void ldcStr(MethodCode a, String value) {
		a.ldc(this.stringCache.computeIfAbsent(value, this.k.cp()::stringEntry));
	}

	/** Pushes an int constant, pooled when it is past {@code sipush} range. */
	private void ldcInt(MethodCode a, int value) {
		a.loadConstant(this.k.cp(), value);
	}

	// === shared high-level emit helpers ===

	/**
	 * Pushes the slot value cast to {@code String}. The version-50 verifier does not
	 * narrow a slot's type across an {@code instanceof} check, so a {@code checkcast} is
	 * required before invoking {@code String} methods on a value held in an
	 * {@code Object} slot.
	 */
	private void aloadStr(MethodCode a, int slot) {
		a.aload(slot);
		a.checkcast(this.k.stringClass());
	}

	/** Pushes {@code ((Object[]) slot)[index]}. */
	private void idx(MethodCode a, int slot, int index) {
		a.aload(slot);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(index);
		a.aaload();
	}

	/** Pushes {@code ((Object[]) slot).length}. */
	private void arrLen(MethodCode a, int slot) {
		a.aload(slot);
		a.checkcast(this.k.objectArrayClass());
		a.arraylength();
	}

	/** Pushes {@code car} of the cons in {@code slot}. */
	private void car(MethodCode a, int slot) {
		a.aload(slot);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(0);
		a.aaload();
	}

	/** Pushes {@code cdr} of the cons in {@code slot}. */
	private void cdr(MethodCode a, int slot) {
		a.aload(slot);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(1);
		a.aaload();
	}

	/** Pushes {@code _eval(car(slot), env)}. */
	private void evalCar(MethodCode a, int slot, int envSlot) {
		car(a, slot);
		a.aload(envSlot);
		a.invokestatic(this.k.evalRef());
	}

	/** Pushes a fresh {@code Object[2]{ aload(carSlot), aload(cdrSlot) }}. */
	private void consFromSlots(MethodCode a, int carSlot, int cdrSlot) {
		a.loadConstant(2);
		a.anewarray(this.k.objectClass());
		a.dup();
		a.loadConstant(0);
		a.aload(carSlot);
		a.aastore();
		a.dup();
		a.loadConstant(1);
		a.aload(cdrSlot);
		a.aastore();
	}

	/**
	 * Emits code that installs a function binding into the {@code _fenv} function
	 * namespace ({@link JvmFunctionNamespace#SET_NAME}). Reads the name from
	 * {@code nameSlot} and the value from {@code valueSlot}. Leaves nothing on the stack.
	 */
	private void storeFunctionBinding(MethodCode a, int nameSlot, int valueSlot) {
		a.aload(nameSlot);
		a.aload(valueSlot);
		a.invokestatic(JvmFunctionNamespace.setRef(this.k.cp(), this.k.thisClass()));
	}

	/**
	 * Emits code that resolves the symbol in {@code nameSlot} against the function
	 * namespace and returns the function value: a runtime {@code defun} binding in
	 * {@code _fenv} first, then the compiled function registry (wrapped as a closure
	 * {@code Object[]{Integer funcId}}); {@code _apply}'s symbol probe reports an
	 * undefined name, or a retired one, under its original spelling. Every path ends in
	 * {@code areturn} or a throw; clobbers {@code tmpSlot} and {@code spellingSlot}.
	 */
	private void emitFunctionLookupReturn(MethodCode a, int nameSlot, int tmpSlot, int spellingSlot) {
		MethodRefEntry toLowerCase = stringCaseRef("toLowerCase");
		MethodRefEntry toUpperCase = stringCaseRef("toUpperCase");
		MethodCode.Label realMiss = a.newLabel();
		a.aload(nameSlot);
		a.astore(spellingSlot);
		// Probe the exact spelling first.
		emitFunctionProbeReturn(a, nameSlot, tmpSlot, realMiss);
		// One case-flip retry: compiled references read upcased (the reader premise)
		// while runtime-read definitions are case-preserved -- and vice versa for a
		// runtime-read reference to a compiled definition. Flip to the lowercase
		// spelling (or, when already lowercase, the uppercase one) and probe again.
		MethodCode.Label flipped = a.newLabel();
		a.aload(nameSlot);
		a.checkcast(this.k.stringClass());
		a.invokevirtual(toLowerCase);
		a.astore(tmpSlot);
		a.aload(tmpSlot);
		a.aload(nameSlot);
		a.invokevirtual(this.k.objectEquals());
		a.ifeq(flipped);
		a.aload(nameSlot);
		a.checkcast(this.k.stringClass());
		a.invokevirtual(toUpperCase);
		a.astore(tmpSlot);
		a.aload(tmpSlot);
		a.aload(nameSlot);
		a.invokevirtual(this.k.objectEquals());
		a.ifne(realMiss);
		a.labelBinding(flipped);
		a.aload(tmpSlot);
		a.astore(nameSlot);
		emitFunctionProbeReturn(a, nameSlot, tmpSlot, realMiss);
		a.labelBinding(realMiss);
		a.aload(spellingSlot);
		a.aconst_null();
		a.invokestatic(this.k.applyRef());
		a.areturn();
	}

	// One probe pass of the function namespace: a runtime defun binding in _fenv, then
	// the compiled function registry; every hit returns, a miss falls through, and
	// fmakunbound's tombstone (a nil cell) goes to retired.
	private void emitFunctionProbeReturn(MethodCode a, int nameSlot, int tmpSlot, MethodCode.Label retired) {
		MethodCode.Label reg = a.newLabel();
		a.aload(nameSlot);
		a.getstatic(this.k.fenvField());
		a.invokestatic(this.k.envLookupRef());
		a.astore(tmpSlot);
		a.aload(tmpSlot);
		a.ifnull(reg);
		a.aload(tmpSlot);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(1);
		a.aaload();
		a.astore(tmpSlot);
		a.aload(tmpSlot);
		a.ifnull(retired);
		a.aload(tmpSlot);
		a.areturn();
		a.labelBinding(reg);
		MethodCode.Label miss = a.newLabel();
		a.aload(nameSlot);
		a.invokestatic(this.k.lookupRef());
		a.astore(tmpSlot);
		a.aload(tmpSlot);
		a.ifnull(miss);
		if (this.k.funcrefRef() != null) {
			// The canonical box for the resolved funcId (_funcref): what eval'd
			// code resolves shares with every compiled site, so an eval'd
			// (eq (symbol-function s) #'f) is t like on the interpreter. The table
			// covers the registry whenever eval runs (JvmLispCompiler), so the
			// cell is never null here.
			a.aload(tmpSlot);
			a.checkcast(this.k.objectArrayClass());
			a.loadConstant(0);
			a.aaload();
			a.checkcast(this.k.integerClass());
			a.invokevirtual(this.k.integerValue());
			a.invokestatic(this.k.funcrefRef());
			a.areturn();
		}
		else {
			a.loadConstant(1);
			a.anewarray(this.k.objectClass());
			a.dup();
			a.loadConstant(0);
			a.aload(tmpSlot);
			a.checkcast(this.k.objectArrayClass());
			a.loadConstant(0);
			a.aaload();
			a.aastore();
			a.areturn();
		}
		a.labelBinding(miss);
	}

	// A java/lang/String zero-argument case-conversion methodref.
	private MethodRefEntry stringCaseRef(String method) {
		return this.k.cp().methodRef(this.k.stringClass(), method, "()Ljava/lang/String;");
	}

	/**
	 * Emits {@code aload(opSlot); ldc name; equals; ifeq next} and returns the
	 * {@code next} label. The caller emits the special-form body (which must end in a
	 * return) and then binds {@code next}.
	 */
	private MethodCode.Label special(MethodCode a, int opSlot, String name) {
		MethodCode.Label next = a.newLabel();
		aloadStr(a, opSlot);
		ldcStr(a, name);
		a.invokevirtual(this.k.objectEquals());
		a.ifeq(next);
		return next;
	}

	/**
	 * Empties the {@code %mv-spill} channel: an arm answers one value after a form it
	 * evaluated for something else published more.
	 */
	private void clearValues(MethodCode a) {
		JvmMvChannel channel = this.k.valueChannel();
		if (channel != null) {
			a.aconst_null();
			channel.emitStore(a);
		}
	}

	/** Whether the program carries the run-time expansion function {@code name}. */
	private boolean carries(String name) {
		return this.k.functions().containsKey(name);
	}

	/** Whether a form the program evaluates can bind a local function or macro. */
	private boolean carriesLocalOperators() {
		return carries(LispNames.EVAL_ROW_FLET) || carries(LispNames.EVAL_ROW_LABELS)
				|| carries(LispNames.EVAL_ROW_MACROLET);
	}

	/**
	 * Calls the compiled function {@code name} through the registry, as a form of the
	 * program would, with the values of {@code args}; its answer is left on the stack.
	 */
	private void callRegistered(MethodCode a, String name, int tmpSlot, int... args) {
		ldcStr(a, name);
		a.invokestatic(this.k.lookupRef());
		a.astore(tmpSlot);
		a.loadConstant(1);
		a.anewarray(this.k.objectClass());
		a.dup();
		a.loadConstant(0);
		a.aload(tmpSlot);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(0);
		a.aaload();
		a.aastore();
		listOfSlots(a, args, 0);
		a.invokestatic(this.k.applyRef());
	}

	/**
	 * Returns the value of what the run-time expansion function {@code name} answers for
	 * the form in {@code formSlot}, evaluated in its environment; falls through where the
	 * program does not carry it or it answers the form itself.
	 */
	private void expansionReturn(MethodCode a, String name, int opSlot, int formSlot, int envSlot, int tmpSlot,
			int expansionSlot) {
		if (!carries(name)) {
			return;
		}
		MethodCode.Label none = a.newLabel();
		callRegistered(a, name, tmpSlot, opSlot, formSlot, envSlot);
		a.astore(expansionSlot);
		a.aload(expansionSlot);
		a.aload(formSlot);
		a.if_acmpeq(none);
		a.aload(expansionSlot);
		a.aload(envSlot);
		a.invokestatic(this.k.evalRef());
		a.areturn();
		a.labelBinding(none);
	}

	/** Leaves in the slot the atom that ends the list it holds. */
	private void listEnd(MethodCode a, int slot) {
		MethodCode.Label loop = a.newLabel();
		MethodCode.Label end = a.newLabel();
		a.labelBinding(loop);
		a.aload(slot);
		a.instanceOf(this.k.objectArrayClass());
		a.ifeq(end);
		cdr(a, slot);
		a.astore(slot);
		a.goto_(loop);
		a.labelBinding(end);
	}

	/**
	 * Returns the value of what {@link LispNames#EVAL_DOTTED} answers for a form whose
	 * tail is an atom; falls through for any other and in a program whose forms are never
	 * one.
	 */
	private void dottedReturn(MethodCode a, int formSlot, int envSlot, int restSlot, int endSlot) {
		if (!carries(LispNames.EVAL_DOTTED)) {
			return;
		}
		MethodCode.Label proper = a.newLabel();
		a.aload(restSlot);
		a.astore(endSlot);
		listEnd(a, endSlot);
		a.aload(endSlot);
		a.ifnull(proper);
		callRegistered(a, LispNames.EVAL_DOTTED, endSlot, formSlot, envSlot);
		a.aload(envSlot);
		a.invokestatic(this.k.evalRef());
		a.areturn();
		a.labelBinding(proper);
	}

	/**
	 * Returns what {@link LispNames#EVAL_MALFORMED} answers for a form too short for the
	 * arm of its operator, or a {@code function} with a second argument; falls through
	 * for any other and in a program whose forms are never one.
	 */
	private void malformedReturn(MethodCode a, int formSlot, int opSlot, int restSlot, int tmpSlot) {
		if (!carries(LispNames.EVAL_MALFORMED)) {
			return;
		}
		MethodCode.Label some = a.newLabel();
		MethodCode.Label several = a.newLabel();
		MethodCode.Label malformed = a.newLabel();
		MethodCode.Label fits = a.newLabel();
		a.aload(restSlot);
		a.ifnonnull(some);
		jumpIfOperator(a, opSlot, EvalMacroRows.ARMS_READING_ONE, malformed);
		a.goto_(fits);
		a.labelBinding(some);
		cdr(a, restSlot);
		a.ifnonnull(several);
		jumpIfOperator(a, opSlot, EvalMacroRows.ARMS_READING_TWO, malformed);
		a.goto_(fits);
		a.labelBinding(several);
		jumpIfOperator(a, opSlot, List.of(LispNames.FUNCTION), malformed);
		a.goto_(fits);
		a.labelBinding(malformed);
		callRegistered(a, LispNames.EVAL_MALFORMED, tmpSlot, formSlot);
		a.areturn();
		a.labelBinding(fits);
	}

	/**
	 * Returns what {@link LispNames#EVAL_MALFORMED} answers for a form that binds or
	 * assigns what a slot holds, where that is no variable; falls through in a program
	 * whose forms never do.
	 */
	private void noVariableReturn(MethodCode a, int formSlot, int nameSlot, int tmpSlot) {
		if (!carries(LispNames.EVAL_MALFORMED)) {
			return;
		}
		MethodCode.Label none = a.newLabel();
		MethodCode.Label variable = a.newLabel();
		ldcStr(a, "T");
		a.aload(nameSlot);
		a.invokevirtual(this.k.objectEquals());
		a.ifne(none);
		a.aload(nameSlot);
		a.instanceOf(this.k.stringClass());
		a.ifne(variable);
		a.labelBinding(none);
		callRegistered(a, LispNames.EVAL_MALFORMED, tmpSlot, formSlot);
		a.areturn();
		a.labelBinding(variable);
	}

	/**
	 * Returns what {@link LispNames#EVAL_MALFORMED} answers for a form where a slot that
	 * has to hold a cons does not; falls through in a program whose forms never are one.
	 */
	private void noConsReturn(MethodCode a, int formSlot, int slot, int tmpSlot) {
		if (!carries(LispNames.EVAL_MALFORMED)) {
			return;
		}
		MethodCode.Label cons = a.newLabel();
		a.aload(slot);
		a.instanceOf(this.k.objectArrayClass());
		a.ifne(cons);
		callRegistered(a, LispNames.EVAL_MALFORMED, tmpSlot, formSlot);
		a.areturn();
		a.labelBinding(cons);
	}

	/**
	 * {@link #noConsReturn} for a slot that has to hold a proper list that is not empty:
	 * a clause, or what follows a name in its binding.
	 */
	private void noClauseReturn(MethodCode a, int formSlot, int slot, int tmpSlot) {
		if (!carries(LispNames.EVAL_MALFORMED)) {
			return;
		}
		MethodCode.Label none = a.newLabel();
		MethodCode.Label clause = a.newLabel();
		a.aload(slot);
		a.ifnull(none);
		a.aload(slot);
		a.astore(tmpSlot);
		listEnd(a, tmpSlot);
		a.aload(tmpSlot);
		a.ifnull(clause);
		a.labelBinding(none);
		callRegistered(a, LispNames.EVAL_MALFORMED, tmpSlot, formSlot);
		a.areturn();
		a.labelBinding(clause);
	}

	private void jumpIfOperator(MethodCode a, int opSlot, List<String> operators, MethodCode.Label target) {
		for (String operator : operators) {
			a.aload(opSlot);
			ldcStr(a, operator);
			a.invokevirtual(this.k.objectEquals());
			a.ifne(target);
		}
	}

	/** Returns the value stored nowhere, or signals where the program reports it. */
	private void noPlaceReturn(MethodCode a, int placeSlot, int valueSlot, int tmpSlot) {
		if (carries(LispNames.EVAL_MALFORMED)) {
			callRegistered(a, LispNames.EVAL_MALFORMED, tmpSlot, placeSlot);
		}
		else {
			a.aload(valueSlot);
		}
		a.areturn();
	}

	private void listOfSlots(MethodCode a, int[] slots, int from) {
		if (from == slots.length) {
			a.aconst_null();
			return;
		}
		a.loadConstant(2);
		a.anewarray(this.k.objectClass());
		a.dup();
		a.loadConstant(0);
		a.aload(slots[from]);
		a.aastore();
		a.dup();
		a.loadConstant(1);
		listOfSlots(a, slots, from + 1);
		a.aastore();
	}

	/**
	 * Jumps to {@code none} unless the slot holds what a binding of a symbol macro holds,
	 * {@code (mark . expansion)}.
	 */
	private void symbolMacroTest(MethodCode a, int valueSlot, MethodCode.Label none) {
		a.aload(valueSlot);
		a.instanceOf(this.k.objectArrayClass());
		a.ifeq(none);
		arrLen(a, valueSlot);
		a.loadConstant(2);
		a.if_icmpne(none);
		ldcStr(a, LispNames.EVAL_SYMBOL_MACRO);
		car(a, valueSlot);
		a.invokevirtual(this.k.objectEquals());
		a.ifeq(none);
	}

	/**
	 * Leaves in {@code tmpSlot} the binding of {@code nameSlot} in the alist of the
	 * global symbol macros, jumping to {@code none} when it has none. The alist is read
	 * through the mirror: a global's first mirrored store comes here, before the alist's
	 * defvar has run.
	 */
	private void globalSymbolMacro(MethodCode a, int nameSlot, int tmpSlot, MethodCode.Label none) {
		ldcStr(a, LispNames.EVAL_GLOBAL_SYMBOL_MACROS);
		a.getstatic(this.k.genvField());
		a.invokestatic(this.k.envLookupRef());
		a.astore(tmpSlot);
		a.aload(tmpSlot);
		a.ifnull(none);
		a.aload(nameSlot);
		cdr(a, tmpSlot);
		a.invokestatic(this.k.envLookupRef());
		a.astore(tmpSlot);
		a.aload(tmpSlot);
		a.ifnull(none);
	}

	/**
	 * Leaves in {@code fnSlot} the function the alist {@code alistName} of the
	 * environment binds {@code nameSlot} to -- a local function of {@code flet} or
	 * {@code labels}, or an expander of {@code macrolet} -- jumping to {@code none} when
	 * none did.
	 */
	private void localFunction(MethodCode a, String alistName, int nameSlot, int envSlot, int tmpSlot, int fnSlot,
			MethodCode.Label none) {
		ldcStr(a, alistName);
		a.aload(envSlot);
		a.invokestatic(this.k.envLookupRef());
		a.astore(tmpSlot);
		a.aload(tmpSlot);
		a.ifnull(none);
		a.aload(nameSlot);
		cdr(a, tmpSlot);
		a.invokestatic(this.k.envLookupRef());
		a.astore(tmpSlot);
		a.aload(tmpSlot);
		a.ifnull(none);
		cdr(a, tmpSlot);
		a.astore(fnSlot);
	}

	/**
	 * Emits a {@code progn} loop over the list at {@code restSlot}, leaving the last
	 * value (nil for an empty list) in {@code accSlot}. Consumes {@code restSlot}.
	 */
	private void prognInto(MethodCode a, int restSlot, int envSlot, int accSlot) {
		a.aconst_null();
		a.astore(accSlot);
		MethodCode.Label loop = a.newLabel();
		MethodCode.Label end = a.newLabel();
		a.labelBinding(loop);
		a.aload(restSlot);
		a.ifnull(end);
		evalCar(a, restSlot, envSlot);
		a.astore(accSlot);
		cdr(a, restSlot);
		a.astore(restSlot);
		a.goto_(loop);
		a.labelBinding(end);
	}

	/**
	 * Emits a loop evaluating each form in the list at {@code restSlot} and linking the
	 * results into a fresh proper list whose head is left in {@code headSlot}. Consumes
	 * {@code restSlot} and clobbers {@code tailSlot}, {@code cellSlot}, {@code tmpSlot}.
	 */
	private void buildArgList(MethodCode a, int restSlot, int envSlot, int headSlot, int tailSlot, int cellSlot,
			int tmpSlot) {
		a.aconst_null();
		a.astore(headSlot);
		a.aconst_null();
		a.astore(tailSlot);
		MethodCode.Label loop = a.newLabel();
		MethodCode.Label end = a.newLabel();
		a.labelBinding(loop);
		a.aload(restSlot);
		a.ifnull(end);
		evalCar(a, restSlot, envSlot);
		a.astore(tmpSlot);
		// cell = cons(tmp, null)
		a.loadConstant(2);
		a.anewarray(this.k.objectClass());
		a.dup();
		a.loadConstant(0);
		a.aload(tmpSlot);
		a.aastore();
		a.dup();
		a.loadConstant(1);
		a.aconst_null();
		a.aastore();
		a.astore(cellSlot);
		appendCell(a, cellSlot, headSlot, tailSlot);
		cdr(a, restSlot);
		a.astore(restSlot);
		a.goto_(loop);
		a.labelBinding(end);
		// What an argument published is no value of the call.
		clearValues(a);
	}

	/**
	 * Appends the cons in {@code cellSlot} to the list tracked by {@code headSlot}/
	 * {@code tailSlot}.
	 */
	private void appendCell(MethodCode a, int cellSlot, int headSlot, int tailSlot) {
		MethodCode.Label app = a.newLabel();
		MethodCode.Label after = a.newLabel();
		a.aload(headSlot);
		a.ifnonnull(app);
		a.aload(cellSlot);
		a.astore(headSlot);
		a.aload(cellSlot);
		a.astore(tailSlot);
		a.goto_(after);
		a.labelBinding(app);
		a.aload(tailSlot);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(1);
		a.aload(cellSlot);
		a.aastore();
		a.aload(cellSlot);
		a.astore(tailSlot);
		a.labelBinding(after);
	}

	// === entry points ===

	/**
	 * Builds the {@code _lookup} method body, split into chained segments
	 * ({@code _lookup}, {@code _lookup$1}, ...) so the name-equals chain -- linear in the
	 * number of named functions -- never grows one method past the JVM's 64 KB
	 * method-code limit (60 KB at cl-postgres scale). Each segment falls through to the
	 * next; the last answers null.
	 * @param k the shared constants
	 * @param thisClass the class being emitted
	 * @param dispatchable the funcIds the dispatchers kept a case for, or null for all
	 * @param runTimeDispatchers the names answering a dispatcher instead of a function of
	 * their own ({@code ShadowedBuiltins.runTimeNames})
	 * @param foreignLookup what a class linked to others asks on a miss
	 * ({@code JvmLinkage.FOREIGN_LOOKUP}), or null for every other class
	 * @return the segment bodies
	 */
	static List<MethodCode> buildLookupSegments(EvalConstants k, ClassEntry thisClass,
			java.util.@org.jspecify.annotations.Nullable Set<Integer> dispatchable,
			Map<String, JvmLispCompiler.FunctionInfo> runTimeDispatchers,
			@org.jspecify.annotations.Nullable MethodRefEntry foreignLookup) {
		return new JvmEvalRuntimeBuilder(k).lookupSegments(thisClass, dispatchable, runTimeDispatchers, foreignLookup);
	}

	/**
	 * The method a symbol's spelling goes through where the program holds a qualified
	 * name ({@code compiler.DesignatorSpellings.symbolTakesOther}): {@code PKG:NAME} is
	 * {@code PKG::NAME}, and the other way round, where that is one of the program's, and
	 * any other spelling is itself.
	 */
	static final String OWN_SPELLING_NAME = "_ownSpelling";

	/** {@link #OWN_SPELLING_NAME}'s descriptor. */
	static final String OWN_SPELLING_DESC = "(Ljava/lang/String;)Ljava/lang/String;";

	/** Whether a name is one of the program's that no {@code _lookup} answers. */
	private static final String HOLDS_NAME = "_holdsName";

	private static final String HOLDS_DESC = "(Ljava/lang/Object;)Z";

	/**
	 * Builds the {@link #OWN_SPELLING_NAME} method and the chained segments of the
	 * question it asks ({@link #HOLDS_NAME}), as {@link #buildLookupSegments}' are.
	 * @param cp the class's constant pool
	 * @param thisClass the class being emitted
	 * @param stringClass {@code java.lang.String}
	 * @param objectEquals {@code Object.equals}
	 * @param lookup the class's {@code _lookup}, which answers for the functions a name
	 * reaches, or null in a class without one
	 * @param names the other qualified names of the program
	 * @return the bodies by method name, in emission order
	 */
	static java.util.SequencedMap<String, MethodCode> buildOwnSpelling(ConstantPool cp, ClassEntry thisClass,
			ClassEntry stringClass, MethodRefEntry objectEquals,
			@org.jspecify.annotations.Nullable MethodRefEntry lookup, List<String> names) {
		java.util.SequencedMap<String, MethodCode> methods = new java.util.LinkedHashMap<>();
		methods.put(OWN_SPELLING_NAME, ownSpellingBody(cp, stringClass, lookup,
				names.isEmpty() ? null : cp.methodRef(thisClass, HOLDS_NAME, HOLDS_DESC)));
		int index = 0;
		while (index < names.size()) {
			MethodCode a = new MethodCode();
			MethodCode.Label held = a.newLabel();
			while (index < names.size() && a.size() < LOOKUP_SEGMENT_BUDGET) {
				a.aload(0);
				a.ldc(cp.stringEntry(names.get(index++)));
				a.invokevirtual(objectEquals);
				a.ifne(held);
			}
			if (index < names.size()) {
				a.aload(0);
				a.invokestatic(cp.methodRef(thisClass, HOLDS_NAME + "$" + methods.size(), HOLDS_DESC));
			}
			else {
				a.iconst_0();
			}
			a.ireturn();
			a.labelBinding(held);
			a.iconst_1();
			a.ireturn();
			methods.put(methods.size() == 1 ? HOLDS_NAME : HOLDS_NAME + "$" + (methods.size() - 1), a);
		}
		return methods;
	}

	/** The descriptor of a method {@link #buildOwnSpelling} made. */
	static String ownSpellingDesc(String method) {
		return OWN_SPELLING_NAME.equals(method) ? OWN_SPELLING_DESC : HOLDS_DESC;
	}

	/** Builds the {@code _envLookup} method body. */
	static MethodCode buildEnvLookup(EvalConstants k) {
		return new JvmEvalRuntimeBuilder(k).envLookupBody();
	}

	/**
	 * Builds the RAW apply's body ({@link JvmTailBounce#APPLY_RAW_NAME}): {@code fn}
	 * applied to {@code argList} at the value-tail depth its third parameter carries, its
	 * answer a trampoline bounce when a compiled target's own tail went through a value
	 * -- {@code _apply} checks it ({@link #buildApplyEntry}).
	 * @param k the constants
	 * @param withEval whether the eval runtime is emitted beside it. Without it -- the
	 * APPLY TIER a program with a runtime apply but no eval gets -- no interpreted
	 * closure and no {@code _fenv} binding can exist, so the body has neither arm and
	 * references neither {@code _eval} nor {@code _envLookup}.
	 * @return the body
	 */
	static MethodCode buildApply(EvalConstants k, boolean withEval) {
		return new JvmEvalRuntimeBuilder(k).applyBody(withEval);
	}

	/**
	 * Builds the body of {@code _apply(fn, argList)}, the entry every caller of a runtime
	 * apply calls: the raw apply ({@link #buildApply},
	 * {@link JvmTailBounce#APPLY_RAW_NAME}) at depth 0, an ordinary call, with its answer
	 * checked for a trampoline bounce, so the caller sees a real value. The trampoline
	 * re-enters the raw body instead, so a chain of tail applies through values keeps no
	 * frame per hop.
	 * @param k the constants, whose {@code applyRawRef} names the raw body
	 * @return the method body
	 */
	static MethodCode buildApplyEntry(EvalConstants k) {
		MethodCode a = new MethodCode();
		a.aload(0);
		a.aload(1);
		a.iconst_0();
		a.invokestatic(Objects.requireNonNull(k.applyRawRef));
		JvmTailBounce.unwrapRaw(a, k.cp(), k.thisClass());
		a.areturn();
		return a;
	}

	/** Builds the {@code _store} method body. */
	static MethodCode buildStore(EvalConstants k) {
		return new JvmEvalRuntimeBuilder(k).storeBody();
	}

	/** Builds the {@code _eval} method body. */
	static MethodCode buildEval(EvalConstants k) {
		return new JvmEvalRuntimeBuilder(k).evalBody();
	}

	// === _lookup(String name) -> Object[]{Integer funcId, Integer arity} or null ===

	/**
	 * Segment budget in code bytes; see {@link #buildLookupSegments}. Below HotSpot's
	 * 8000-bytecode {@code HugeMethodLimit}, the same margin the {@code _invoke_<arity>}
	 * dispatch segments keep -- this registry answers every late-bound function
	 * designator, so a segment over the cliff runs interpreted for the life of the
	 * process ({@code .kb/hot-path-method-size.md}). It used to be 24000, chosen only
	 * against the 64 KB method-code limit, which at clack/ningle scale left four segments
	 * of 24 KB each.
	 */
	private static final int LOOKUP_SEGMENT_BUDGET = 6_000;

	private List<MethodCode> lookupSegments(ClassEntry thisClass,
			java.util.@org.jspecify.annotations.Nullable Set<Integer> dispatchable,
			Map<String, JvmLispCompiler.FunctionInfo> runTimeDispatchers,
			@org.jspecify.annotations.Nullable MethodRefEntry foreignLookup) {
		// Only the names a runtime designator can carry (registryFuncIds), each of
		// which the dispatchers keep a case for -- a name whose funcId had no case
		// would resolve here and then fall through the dispatcher's search tree, so
		// JvmLispCompiler decides the two sets together. Every parameter
		// count answers: a designator's call reaches the SPREAD dispatcher when it is
		// wider than the per-arity ones, and a function of eight or more parameters left
		// out here answered (eval '(f a1 ... a8)) and (funcall 'f ...) with nil or an
		// undefined function.
		List<Map.Entry<String, JvmLispCompiler.FunctionInfo>> entries = new ArrayList<>(this.k.functions()
			.entrySet()
			.stream()
			.filter(e -> dispatchable == null || dispatchable.contains(e.getValue().funcId()))
			.filter(e -> !runTimeDispatchers.containsKey(e.getKey()))
			// A dispatcher standing in for a built-in answers the built-in's name, and
			// its own only for a class linked to this one.
			.filter(e -> foreignLookup != null || !runTimeDispatchers.containsValue(e.getValue()))
			.toList());
		// A built-in's name a program defines a method on answers the dispatcher
		// (ShadowedBuiltins.runTimeNames).
		for (Map.Entry<String, JvmLispCompiler.FunctionInfo> row : runTimeDispatchers.entrySet()) {
			if (dispatchable == null || dispatchable.contains(row.getValue().funcId())) {
				entries.add(row);
			}
		}
		List<MethodCode> segments = new ArrayList<>();
		int index = 0;
		while (true) {
			MethodCode a = new MethodCode();
			while (index < entries.size() && a.size() < LOOKUP_SEGMENT_BUDGET) {
				Map.Entry<String, JvmLispCompiler.FunctionInfo> e = entries.get(index++);
				JvmLispCompiler.FunctionInfo fi = e.getValue();
				MethodCode.Label next = a.newLabel();
				a.aload(0);
				ldcStr(a, e.getKey());
				a.invokevirtual(this.k.objectEquals());
				a.ifeq(next);
				// return new Object[]{ Integer.valueOf(funcId), Integer.valueOf(arity)
				// }; a variadic function is encoded as a negative arity
				// (-physicalParamCount) so the eval call path evaluates every argument
				// instead of exactly arity
				// The row makes a value of the function: what a name can reach keeps its
				// dispatcher case while the registry is kept (JvmClassSplitter).
				a.makesValueOf(fi.nameUtf8().stringValue(), fi.descUtf8().stringValue());
				a.loadConstant(2);
				a.anewarray(this.k.objectClass());
				a.dup();
				a.loadConstant(0);
				ldcInt(a, fi.funcId());
				a.invokestatic(this.k.integerValueOf());
				a.aastore();
				a.dup();
				a.loadConstant(1);
				a.loadConstant(fi.variadic() ? -fi.paramCount() : fi.paramCount());
				a.invokestatic(this.k.integerValueOf());
				a.aastore();
				a.areturn();
				a.labelBinding(next);
			}
			if (index < entries.size()) {
				// Continue the chain in the next segment.
				ConstantPool cp = this.k.cp();
				MethodRefEntry nextRef = cp.methodRef(thisClass, "_lookup$" + (segments.size() + 1),
						"(Ljava/lang/Object;)[Ljava/lang/Object;");
				a.aload(0);
				a.invokestatic(nextRef);
				a.areturn();
				segments.add(a);
				continue;
			}
			if (foreignLookup != null) {
				// A name no row of this class answers may be a function another class
				// of the run defines: the run-time half answers its row.
				a.aload(0);
				a.invokestatic(foreignLookup);
			}
			else {
				a.aconst_null();
			}
			a.areturn();
			segments.add(a);
			return segments;
		}
	}

	// === _ownSpelling(String name) -> String ===

	private static MethodCode ownSpellingBody(ConstantPool cp, ClassEntry string,
			@org.jspecify.annotations.Nullable MethodRefEntry lookup,
			@org.jspecify.annotations.Nullable MethodRefEntry holds) {
		MethodCode a = new MethodCode();
		final int NAME = 0, COLON = 1, OTHER = 2;
		MethodCode.Label keep = a.newLabel();
		MethodCode.Label own = a.newLabel();
		a.aload(NAME);
		a.loadConstant((int) ':');
		a.invokevirtual(cp.methodRef(string, "indexOf", "(I)I"));
		a.istore(COLON);
		// a bare name or a keyword
		a.iload(COLON);
		a.ifle(keep);
		// "PKG:" and the name from its colon on, or from past the second one
		a.aload(NAME);
		a.loadConstant(0);
		a.iload(COLON);
		a.loadConstant(1);
		a.iadd();
		a.invokevirtual(cp.methodRef(string, "substring", "(II)Ljava/lang/String;"));
		a.aload(NAME);
		a.iload(COLON);
		a.aload(NAME);
		a.ldc(cp.stringEntry("::"));
		a.iload(COLON);
		a.invokevirtual(cp.methodRef(string, "startsWith", "(Ljava/lang/String;I)Z"));
		a.loadConstant(1);
		a.ishl();
		a.iadd();
		a.invokevirtual(cp.methodRef(string, "substring", "(I)Ljava/lang/String;"));
		a.invokevirtual(cp.methodRef(string, "concat", "(Ljava/lang/String;)Ljava/lang/String;"));
		a.astore(OTHER);
		if (lookup != null) {
			a.aload(OTHER);
			a.invokestatic(lookup);
			a.ifnonnull(own);
		}
		if (holds != null) {
			a.aload(OTHER);
			a.invokestatic(holds);
			a.ifeq(keep);
		}
		else {
			a.goto_(keep);
		}
		a.labelBinding(own);
		a.aload(OTHER);
		a.areturn();
		a.labelBinding(keep);
		a.aload(NAME);
		a.areturn();
		return a;
	}

	// === _envLookup(String name, Object env) -> binding cons or null ===

	private MethodCode envLookupBody() {
		MethodCode a = new MethodCode();
		final int NAME = 0, ENV = 1, PAIR = 2, NAMEFIELD = 3;
		MethodCode.Label loop = a.newLabel();
		MethodCode.Label retNull = a.newLabel();
		a.labelBinding(loop);
		a.aload(ENV);
		a.ifnull(retNull);
		car(a, ENV);
		a.astore(PAIR);
		car(a, PAIR);
		a.astore(NAMEFIELD);
		MethodCode.Label skip = a.newLabel();
		a.aload(NAMEFIELD);
		a.instanceOf(this.k.stringClass());
		a.ifeq(skip);
		a.aload(NAMEFIELD);
		a.aload(NAME);
		a.invokevirtual(this.k.objectEquals());
		a.ifeq(skip);
		if (carries(LispNames.EVAL_SPECIAL_LET)) {
			// The name is special here: no lexical binding of it further out is seen.
			ldcStr(a, LispNames.EVAL_SPECIAL_MARK);
			cdr(a, PAIR);
			a.invokevirtual(this.k.objectEquals());
			a.ifne(retNull);
		}
		a.aload(PAIR);
		a.areturn();
		a.labelBinding(skip);
		cdr(a, ENV);
		a.astore(ENV);
		a.goto_(loop);
		a.labelBinding(retNull);
		a.aconst_null();
		a.areturn();
		return a;
	}

	// === _applyRaw(Object fn, Object argList, int depth) -> value, or a trampoline
	// bounce
	// (_apply is this answer checked at depth 0: buildApplyEntry.)

	private MethodCode applyBody(boolean withEval) {
		MethodCode a = new MethodCode();
		final int FN = 0, ARGLIST = 1, DEPTH = 2, ARR = 3, PARAMS = 4, NEWENV = 5, BODY = 6, PAIR = 7, TMP = 8,
				ARGCUR = 9;
		final int FUNCID = 18, LEN = 19;

		// Where a funcallable instance re-enters as the function installed in it.
		MethodCode.Label classify = a.newLabel();
		if (!this.k.funcallableTags().isEmpty()) {
			a.labelBinding(classify);
		}
		// fn == null: NIL names no function -- an undefined-function, never a silent nil
		MethodCode.Label notNull = a.newLabel();
		a.aload(FN);
		a.ifnonnull(notNull);
		emitNotFunctionThrow(a, FN);
		a.labelBinding(notNull);

		// symbol designator (CL-style): a String resolves in the function namespace
		// (_fenv then the compiled registry) and the result replaces fn
		MethodCode.Label notSym = a.newLabel();
		MethodCode.Label resolved = a.newLabel();
		a.aload(FN);
		a.instanceOf(this.k.stringClass());
		a.ifeq(notSym);
		MethodCode.Label desReg = a.newLabel();
		if (withEval) {
			a.aload(FN);
			a.getstatic(this.k.fenvField());
			a.invokestatic(this.k.envLookupRef());
			a.astore(TMP);
			a.aload(TMP);
			a.ifnull(desReg);
			a.aload(TMP);
			a.checkcast(this.k.objectArrayClass());
			a.loadConstant(1);
			a.aaload();
			a.astore(TMP);
			// fmakunbound's tombstone (a nil cell) shadows the registry: the name is
			// undefined, and the report spells it rather than the nil it holds.
			MethodCode.Label bound = a.newLabel();
			a.aload(TMP);
			a.ifnonnull(bound);
			emitNotFunctionThrow(a, FN);
			a.labelBinding(bound);
			a.aload(TMP);
			a.astore(FN);
			a.goto_(resolved);
		}
		a.labelBinding(desReg);
		MethodCode.Label desMiss = a.newLabel();
		a.aload(FN);
		a.invokestatic(this.k.lookupRef());
		a.astore(TMP);
		a.aload(TMP);
		a.ifnull(desMiss);
		a.loadConstant(1);
		a.anewarray(this.k.objectClass());
		a.dup();
		a.loadConstant(0);
		a.aload(TMP);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(0);
		a.aaload();
		a.aastore();
		a.astore(FN);
		a.goto_(resolved);
		a.labelBinding(desMiss);
		// A symbol that resolves in neither _fenv nor the registry is an undefined
		// function: fail LOUDLY like the funcall dispatcher (returning nil here
		// silently swallowed (apply (intern "NOSUCH") ...)). A quote-framed STRING
		// lands here too, and _notFn reports it as the non-function it is.
		emitNotFunctionThrow(a, FN);
		a.labelBinding(resolved);
		a.labelBinding(notSym);

		// fn instanceof Object[] ?
		MethodCode.Label notArr = a.newLabel();
		a.aload(FN);
		a.instanceOf(this.k.objectArrayClass());
		a.ifeq(notArr);
		a.aload(FN);
		a.checkcast(this.k.objectArrayClass());
		a.astore(ARR);
		// A cons, an instance, an empty vector: an Object[] whose slot 0 is no funcId
		MethodCode.Label isFunction = a.newLabel();
		MethodCode.Label notFunction = a.newLabel();
		a.aload(ARR);
		a.arraylength();
		a.ifeq(notFunction);
		idx(a, ARR, 0);
		a.instanceOf(this.k.integerClass());
		a.ifne(isFunction);
		if (!this.k.funcallableTags().isEmpty()) {
			JvmFuncallableInstances.emitUnwrap(a, this.k.cp(), this.k.objectArrayClass(), this.k.objectEquals(),
					this.k.funcallableTags(), ARR, FN, TMP, classify);
		}
		a.labelBinding(notFunction);
		emitNotFunctionThrow(a, FN);
		a.labelBinding(isFunction);
		idx(a, ARR, 0);
		a.checkcast(this.k.integerClass());
		a.invokevirtual(this.k.integerValue());
		a.istore(FUNCID);

		// interpreted closure? funcId == -1
		MethodCode.Label compiled = a.newLabel();
		// Only the eval runtime builds one.
		if (withEval) {
			a.iload(FUNCID);
			a.loadConstant(-1);
			a.if_icmpne(compiled);
			// arr = {Integer(-1), lambdaTail, capturedEnv}
			idx(a, ARR, 1);
			a.astore(PAIR); // lambdaTail = ((params) body...)
			idx(a, ARR, 2);
			a.astore(NEWENV); // capturedEnv
			car(a, PAIR);
			a.astore(PARAMS);
			cdr(a, PAIR);
			a.astore(BODY);
			emitClosureArityCheck(a, PARAMS, ARGLIST, TMP, LEN);
			// bind params to args
			a.aload(ARGLIST);
			a.astore(ARGCUR);
			MethodCode.Label bloop = a.newLabel();
			MethodCode.Label bend = a.newLabel();
			a.labelBinding(bloop);
			a.aload(PARAMS);
			a.ifnull(bend);
			// pval = argcur == null ? null : car(argcur)
			MethodCode.Label pnull = a.newLabel();
			MethodCode.Label pset = a.newLabel();
			a.aload(ARGCUR);
			a.ifnull(pnull);
			car(a, ARGCUR);
			a.goto_(pset);
			a.labelBinding(pnull);
			a.aconst_null();
			a.labelBinding(pset);
			a.astore(TMP);
			// binding = cons(car(params), pval)
			a.loadConstant(2);
			a.anewarray(this.k.objectClass());
			a.dup();
			a.loadConstant(0);
			car(a, PARAMS);
			a.aastore();
			a.dup();
			a.loadConstant(1);
			a.aload(TMP);
			a.aastore();
			a.astore(PAIR);
			// newenv = cons(binding, newenv)
			consFromSlots(a, PAIR, NEWENV);
			a.astore(NEWENV);
			cdr(a, PARAMS);
			a.astore(PARAMS);
			// argcur = argcur == null ? null : cdr(argcur)
			MethodCode.Label anull = a.newLabel();
			MethodCode.Label aset = a.newLabel();
			a.aload(ARGCUR);
			a.ifnull(anull);
			cdr(a, ARGCUR);
			a.goto_(aset);
			a.labelBinding(anull);
			a.aconst_null();
			a.labelBinding(aset);
			a.astore(ARGCUR);
			a.goto_(bloop);
			a.labelBinding(bend);
			clearValues(a);
			prognInto(a, BODY, NEWENV, TMP);
			a.aload(TMP);
			a.areturn();
		}

		// compiled closure: one call, any argument count. The SPREAD dispatcher takes
		// the list whole and each case reads its target's required parameters out of it,
		// handing a variadic target the remaining tail; its _arityChk judges the count
		// and the list's properness. The per-arity dispatchers cannot serve apply -- they
		// take one JVM parameter per Lisp argument, so they stop at MAX_CALLABLE_ARITY,
		// and an apply past it used to fall off the ladder and answer nil. (A length walk
		// here, left over from that ladder, cast every cell and raised a type-error on
		// an improper list before the dispatcher could report it.)
		a.labelBinding(compiled);
		a.aload(FN);
		a.aload(ARGLIST);
		// The value-tail depth this apply was made at: 0 from _apply, the spread value
		// tail's plus one, the limit from the trampoline (JvmTailBounce).
		a.iload(DEPTH);
		a.invokestatic(this.k.invokeSpread());
		// The case answered the target's result, a trampoline bounce when the target's
		// own tail was through a value: this raw body answers it as it is, for the
		// trampoline that re-enters here (JvmTailBounce); _apply checks it for every
		// other caller (buildApplyEntry).
		a.areturn();

		a.labelBinding(notArr);
		emitNotFunctionThrow(a, FN);
		return a;
	}

	/**
	 * Emits the wrong-count check of an interpreted closure: {@code _arityChk(argList,
	 * 2 * params)}, reported as {@code Function expects N argument(s), got M} like any
	 * anonymous callee. A lambda list with a lambda-list keyword has no count checked:
	 * the runtime {@code lambda} binds such a list positionally (a documented
	 * limitation), so its parameter count is no count the call has to match. Its list is
	 * still walked with the shape {@code (0, variadic)}, which only an {@code apply}'s
	 * improper last argument can fail.
	 */
	private void emitClosureArityCheck(MethodCode a, int paramsSlot, int argListSlot, int cursorSlot, int countSlot) {
		MethodCode.Label loop = a.newLabel();
		MethodCode.Label counted = a.newLabel();
		MethodCode.Label nextParam = a.newLabel();
		MethodCode.Label unchecked = a.newLabel();
		a.loadConstant(0);
		a.istore(countSlot);
		a.aload(paramsSlot);
		a.astore(cursorSlot);
		a.labelBinding(loop);
		a.aload(cursorSlot);
		a.ifnull(counted);
		car(a, cursorSlot);
		a.instanceOf(this.k.stringClass());
		a.ifeq(nextParam);
		car(a, cursorSlot);
		a.checkcast(this.k.stringClass());
		a.invokevirtual(this.k.stringLength());
		a.ifeq(nextParam);
		car(a, cursorSlot);
		a.checkcast(this.k.stringClass());
		a.loadConstant(0);
		a.invokevirtual(this.k.stringCharAt());
		a.loadConstant('&');
		a.if_icmpne(nextParam);
		for (String keyword : ClConstants.LAMBDA_LIST_KEYWORD_NAMES) {
			car(a, cursorSlot);
			ldcStr(a, keyword);
			a.invokevirtual(this.k.objectEquals());
			a.ifne(unchecked);
		}
		a.labelBinding(nextParam);
		a.iinc(countSlot, 1);
		cdr(a, cursorSlot);
		a.astore(cursorSlot);
		a.goto_(loop);
		a.labelBinding(counted);
		MethodCode.Label check = a.newLabel();
		a.iload(countSlot);
		a.loadConstant(1);
		a.ishl();
		a.istore(countSlot);
		a.goto_(check);
		a.labelBinding(unchecked);
		a.loadConstant(1);
		a.istore(countSlot);
		a.labelBinding(check);
		a.aload(argListSlot);
		a.iload(countSlot);
		a.invokestatic(this.k.arityChkRef());
	}

	/**
	 * Emits {@code throw _notFn(value)} for the value in {@code slot}: the same text (and
	 * catchability) as the funcall dispatchers' non-function arm
	 * ({@link JvmRuntimeBuilder#buildNotFnBody}).
	 */
	private void emitNotFunctionThrow(MethodCode a, int slot) {
		a.aload(slot);
		a.invokestatic(this.k.notFnRef());
		a.athrow();
	}

	// === _store(place, value, env) -> value ===

	private MethodCode storeBody() {
		MethodCode a = new MethodCode();
		final int PLACE = 0, VALUE = 1, ENV = 2, OP = 3, TMP = 4, TARGET = 5, ARGS = 6;
		final int IDX = 8, FIELD = 9, CH = 10, LEN = 11, VALID = 12;

		// Initialize TARGET so the slot has a reference type on every path (the inference
		// verifier is flow-insensitive about the FIELD guard before the store).
		a.aconst_null();
		a.astore(TARGET);

		// --- symbol place: variable assignment ---
		MethodCode.Label notSym = a.newLabel();
		a.aload(PLACE);
		a.instanceOf(this.k.stringClass());
		a.ifeq(notSym);
		if (carries(LispNames.EVAL_MALFORMED)) {
			MethodCode.Label place = a.newLabel();
			ldcStr(a, "T");
			a.aload(PLACE);
			a.invokevirtual(this.k.objectEquals());
			a.ifeq(place);
			noPlaceReturn(a, PLACE, VALUE, TMP);
			a.labelBinding(place);
		}
		// A symbol macro's binding assigns its expansion, a place like any other.
		if (carries(LispNames.EVAL_ROW_SYMBOL_MACROLET)) {
			MethodCode.Label noMacro = a.newLabel();
			a.aload(PLACE);
			a.aload(ENV);
			a.invokestatic(this.k.envLookupRef());
			a.astore(TMP);
			a.aload(TMP);
			a.ifnull(noMacro);
			cdr(a, TMP);
			a.astore(TARGET);
			symbolMacroTest(a, TARGET, noMacro);
			cdr(a, TARGET);
			a.aload(VALUE);
			a.aload(ENV);
			a.invokestatic(this.k.storeRef());
			a.areturn();
			a.labelBinding(noMacro);
		}
		storeSymbolBinding(a, PLACE, ENV, VALUE, TMP, false);
		storeSymbolBinding(a, PLACE, ENV, VALUE, TMP, true);
		// A global symbol macro: what no variable holds.
		if (carries(LispNames.EVAL_ROW_DEFINE_SYMBOL_MACRO)) {
			MethodCode.Label noMacro = a.newLabel();
			globalSymbolMacro(a, PLACE, TMP, noMacro);
			cdr(a, TMP);
			a.aload(VALUE);
			a.aload(ENV);
			a.invokestatic(this.k.storeRef());
			a.areturn();
			a.labelBinding(noMacro);
		}
		// not bound anywhere: prepend a new binding to the global environment
		consFromSlots(a, PLACE, VALUE);
		a.astore(TMP);
		a.loadConstant(2);
		a.anewarray(this.k.objectClass());
		a.dup();
		a.loadConstant(0);
		a.aload(TMP);
		a.aastore();
		a.dup();
		a.loadConstant(1);
		a.getstatic(this.k.genvField());
		a.aastore();
		a.putstatic(this.k.genvField());
		a.aload(VALUE);
		a.areturn();
		a.labelBinding(notSym);

		// --- accessor place: (op arg...) ---
		MethodCode.Label isArr = a.newLabel();
		a.aload(PLACE);
		a.instanceOf(this.k.objectArrayClass());
		a.ifne(isArr);
		noPlaceReturn(a, PLACE, VALUE, TMP);
		a.labelBinding(isArr);
		car(a, PLACE);
		a.astore(OP);
		MethodCode.Label opStr = a.newLabel();
		a.aload(OP);
		a.instanceOf(this.k.stringClass());
		a.ifne(opStr);
		noPlaceReturn(a, PLACE, VALUE, TMP);
		a.labelBinding(opStr);
		cdr(a, PLACE);
		a.astore(ARGS);
		// FIELD = -1 (no target resolved)
		a.loadConstant(-1);
		a.istore(FIELD);

		// nth: walk n cdrs, set car
		MethodCode.Label afterNth = special(a, OP, LispNames.NTH);
		evalCar(a, ARGS, ENV);
		a.checkcast(this.k.longClass());
		a.invokevirtual(this.k.longValue());
		a.l2i();
		a.istore(IDX);
		cdr(a, ARGS);
		a.astore(ARGS);
		evalCar(a, ARGS, ENV);
		a.astore(TARGET);
		walkCdrs(a, TARGET, IDX);
		a.loadConstant(0);
		a.istore(FIELD);
		a.labelBinding(afterNth);

		// first/second/third/fourth/fifth/sixth/seventh/eighth/ninth/tenth: k cdrs, set
		// car
		fixedAccessorTarget(a, OP, LispNames.FIRST, ARGS, ENV, TARGET, FIELD, 0);
		fixedAccessorTarget(a, OP, LispNames.SECOND, ARGS, ENV, TARGET, FIELD, 1);
		fixedAccessorTarget(a, OP, LispNames.THIRD, ARGS, ENV, TARGET, FIELD, 2);
		fixedAccessorTarget(a, OP, LispNames.FOURTH, ARGS, ENV, TARGET, FIELD, 3);
		fixedAccessorTarget(a, OP, LispNames.FIFTH, ARGS, ENV, TARGET, FIELD, 4);
		fixedAccessorTarget(a, OP, LispNames.SIXTH, ARGS, ENV, TARGET, FIELD, 5);
		fixedAccessorTarget(a, OP, LispNames.SEVENTH, ARGS, ENV, TARGET, FIELD, 6);
		fixedAccessorTarget(a, OP, LispNames.EIGHTH, ARGS, ENV, TARGET, FIELD, 7);
		fixedAccessorTarget(a, OP, LispNames.NINTH, ARGS, ENV, TARGET, FIELD, 8);
		fixedAccessorTarget(a, OP, LispNames.TENTH, ARGS, ENV, TARGET, FIELD, 9);

		// car/cdr and c[ad]+r compositions (only if no named accessor matched)
		MethodCode.Label skipCarCdr = a.newLabel();
		a.iload(FIELD);
		a.loadConstant(-1);
		a.if_icmpne(skipCarCdr);
		carCdrStoreTarget(a, OP, ARGS, ENV, TARGET, FIELD, IDX, CH, LEN, VALID);
		a.labelBinding(skipCarCdr);

		// A place with no arm above: the run-time expansion, when the program spelled one
		// a form can reach, answers the form that stores it; then the expansion of a
		// macro call, and the place's (setf name) function, when the program defines one.
		storeFormReturn(a, LispNames.EVAL_PLACE_EXPANSION, FIELD, ENV, TMP, OP, ARGS, VALUE);
		storeFormReturn(a, LispNames.EVAL_MACRO_PLACE, FIELD, ENV, TMP, PLACE, VALUE, ENV);
		if (carries(LispNames.EVAL_LOCAL_SETF_FORM)) {
			storeFormReturn(a, LispNames.EVAL_LOCAL_SETF_FORM, FIELD, ENV, TMP, OP, ARGS, VALUE, ENV);
		}
		else {
			storeFormReturn(a, LispNames.EVAL_SETF_FORM, FIELD, ENV, TMP, OP, ARGS, VALUE);
		}

		// store: if a target was resolved and is a cons, set car (FIELD 0) or cdr (FIELD
		// 1)
		MethodCode.Label doneStore = a.newLabel();
		a.iload(FIELD);
		a.loadConstant(-1);
		a.if_icmpeq(doneStore);
		a.aload(TARGET);
		a.instanceOf(this.k.objectArrayClass());
		a.ifeq(doneStore);
		MethodCode.Label setCdr = a.newLabel();
		MethodCode.Label afterSet = a.newLabel();
		a.iload(FIELD);
		a.ifne(setCdr);
		a.aload(TARGET);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(0);
		a.aload(VALUE);
		a.aastore();
		a.goto_(afterSet);
		a.labelBinding(setCdr);
		a.aload(TARGET);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(1);
		a.aload(VALUE);
		a.aastore();
		a.labelBinding(afterSet);
		a.labelBinding(doneStore);
		a.aload(VALUE);
		a.areturn();
		return a;
	}

	/**
	 * Returns the value of the storing form the run-time function {@code name} answers
	 * for a place {@code _store} resolved no target of; falls through where the program
	 * does not carry it or it answers nil.
	 */
	private void storeFormReturn(MethodCode a, String name, int fieldSlot, int envSlot, int tmpSlot, int... argSlots) {
		if (!carries(name)) {
			return;
		}
		MethodCode.Label knownPlace = a.newLabel();
		a.iload(fieldSlot);
		a.loadConstant(-1);
		a.if_icmpne(knownPlace);
		callRegistered(a, name, tmpSlot, argSlots);
		a.astore(tmpSlot);
		a.aload(tmpSlot);
		a.ifnull(knownPlace);
		a.aload(tmpSlot);
		a.aload(envSlot);
		a.invokestatic(this.k.evalRef());
		a.areturn();
		a.labelBinding(knownPlace);
	}

	/**
	 * Emits {@code binding = _envLookup(name, env-or-global); if (binding != null) {
	 * binding.cdr = value; return value; }}, for the lexical ({@code global == false}) or
	 * global ({@code global == true}) environment.
	 */
	private void storeSymbolBinding(MethodCode a, int nameSlot, int envSlot, int valueSlot, int tmpSlot,
			boolean global) {
		a.aload(nameSlot);
		if (global) {
			a.getstatic(this.k.genvField());
		}
		else {
			a.aload(envSlot);
		}
		a.invokestatic(this.k.envLookupRef());
		a.astore(tmpSlot);
		MethodCode.Label skip = a.newLabel();
		a.aload(tmpSlot);
		a.ifnull(skip);
		a.aload(tmpSlot);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(1);
		a.aload(valueSlot);
		a.aastore();
		a.aload(valueSlot);
		a.areturn();
		a.labelBinding(skip);
	}

	/**
	 * Emits {@code _store} handling of a fixed numbered accessor (e.g. {@code second}):
	 * if the operator equals {@code name}, evaluates the single argument, walks
	 * {@code cdrCount} cdrs into {@code targetSlot} and sets {@code fieldSlot} to 0
	 * (car).
	 */
	private void fixedAccessorTarget(MethodCode a, int opSlot, String name, int argsSlot, int envSlot, int targetSlot,
			int fieldSlot, int cdrCount) {
		MethodCode.Label next = special(a, opSlot, name);
		evalCar(a, argsSlot, envSlot);
		a.astore(targetSlot);
		for (int i = 0; i < cdrCount; i++) {
			cdr(a, targetSlot);
			a.astore(targetSlot);
		}
		a.loadConstant(0);
		a.istore(fieldSlot);
		a.labelBinding(next);
	}

	/** Emits a loop replacing {@code targetSlot} with its cdr {@code idxSlot} times. */
	private void walkCdrs(MethodCode a, int targetSlot, int idxSlot) {
		MethodCode.Label loop = a.newLabel();
		MethodCode.Label end = a.newLabel();
		a.labelBinding(loop);
		a.iload(idxSlot);
		a.ifle(end);
		a.aload(targetSlot);
		a.ifnull(end);
		cdr(a, targetSlot);
		a.astore(targetSlot);
		a.iinc(idxSlot, -1);
		a.goto_(loop);
		a.labelBinding(end);
	}

	/**
	 * Emits {@code _store} handling of {@code car}/{@code cdr} and the {@code c[ad]+r}
	 * compositions. When the operator matches the pattern, evaluates the single argument,
	 * applies the inner operations into {@code targetSlot}, and sets {@code fieldSlot} to
	 * 0 (outer op {@code a}) or 1 (outer op {@code d}); otherwise leaves
	 * {@code fieldSlot} unchanged.
	 */
	private void carCdrStoreTarget(MethodCode a, int opSlot, int argsSlot, int envSlot, int targetSlot, int fieldSlot,
			int idxSlot, int chSlot, int lenSlot, int validSlot) {
		aloadStr(a, opSlot);
		a.invokevirtual(this.k.stringLength());
		a.istore(lenSlot);
		MethodCode.Label noMatch = a.newLabel();
		a.iload(lenSlot);
		a.loadConstant(3);
		a.if_icmplt(noMatch);
		aloadStr(a, opSlot);
		a.loadConstant(0);
		a.invokevirtual(this.k.stringCharAt());
		a.loadConstant('C');
		a.if_icmpne(noMatch);
		aloadStr(a, opSlot);
		a.iload(lenSlot);
		a.loadConstant(1);
		a.isub();
		a.invokevirtual(this.k.stringCharAt());
		a.loadConstant('R');
		a.if_icmpne(noMatch);
		// scan middle bytes: valid = all in {'a','d'}
		a.loadConstant(1);
		a.istore(validSlot);
		a.loadConstant(1);
		a.istore(idxSlot);
		MethodCode.Label sloop = a.newLabel();
		MethodCode.Label send = a.newLabel();
		a.labelBinding(sloop);
		a.iload(idxSlot);
		a.iload(lenSlot);
		a.loadConstant(1);
		a.isub();
		a.if_icmpge(send);
		aloadStr(a, opSlot);
		a.iload(idxSlot);
		a.invokevirtual(this.k.stringCharAt());
		a.istore(chSlot);
		MethodCode.Label okch = a.newLabel();
		a.iload(chSlot);
		a.loadConstant('A');
		a.if_icmpeq(okch);
		a.iload(chSlot);
		a.loadConstant('D');
		a.if_icmpeq(okch);
		a.loadConstant(0);
		a.istore(validSlot);
		a.goto_(send);
		a.labelBinding(okch);
		a.iinc(idxSlot, 1);
		a.goto_(sloop);
		a.labelBinding(send);
		MethodCode.Label notValid = a.newLabel();
		a.iload(validSlot);
		a.ifeq(notValid);
		evalCar(a, argsSlot, envSlot);
		a.astore(targetSlot);
		// apply inner ops (indices len-2 down to 2)
		a.iload(lenSlot);
		a.loadConstant(2);
		a.isub();
		a.istore(idxSlot);
		MethodCode.Label iloop = a.newLabel();
		MethodCode.Label iend = a.newLabel();
		a.labelBinding(iloop);
		a.iload(idxSlot);
		a.loadConstant(2);
		a.if_icmplt(iend);
		MethodCode.Label isCdr = a.newLabel();
		MethodCode.Label afterc = a.newLabel();
		aloadStr(a, opSlot);
		a.iload(idxSlot);
		a.invokevirtual(this.k.stringCharAt());
		a.loadConstant('A');
		a.if_icmpne(isCdr);
		car(a, targetSlot);
		a.astore(targetSlot);
		a.goto_(afterc);
		a.labelBinding(isCdr);
		cdr(a, targetSlot);
		a.astore(targetSlot);
		a.labelBinding(afterc);
		a.iinc(idxSlot, -1);
		a.goto_(iloop);
		a.labelBinding(iend);
		// field = (op.charAt(1) == 'd') ? 1 : 0
		a.loadConstant(0);
		a.istore(fieldSlot);
		MethodCode.Label notD = a.newLabel();
		aloadStr(a, opSlot);
		a.loadConstant(1);
		a.invokevirtual(this.k.stringCharAt());
		a.loadConstant('D');
		a.if_icmpne(notD);
		a.loadConstant(1);
		a.istore(fieldSlot);
		a.labelBinding(notD);
		a.labelBinding(notValid);
		a.labelBinding(noMatch);
	}

	// === _eval(form, env) -> value ===

	private MethodCode evalBody() {
		MethodCode a = new MethodCode();
		final int VAL = 0, ENV = 1, REST = 2, TMP = 3, OP = 4, ARGHEAD = 5, ARGTAIL = 6, NEWCELL = 7, ACC = 8, FN = 9,
				BODY = 10, BINDCUR = 11, ELEM = 12;
		final int IDX = 15, LEN = 16, CH = 17, ARITY = 18, VALID = 19;

		// A form answers its own values and no older ones: every evaluation starts with
		// the channel empty, the arms that answer one value after evaluating something
		// else empty it again, and a tail form or a call publishes for itself.
		clearValues(a);

		// --- nil is self-evaluating ---
		MethodCode.Label notNil = a.newLabel();
		a.aload(VAL);
		a.ifnonnull(notNil);
		a.aload(VAL);
		a.areturn();
		a.labelBinding(notNil);

		// --- strings: string literal (self-eval) or symbol (variable reference) ---
		MethodCode.Label notStr = a.newLabel();
		a.aload(VAL);
		a.instanceOf(this.k.stringClass());
		a.ifeq(notStr);
		MethodCode.Label sym = a.newLabel();
		aloadStr(a, VAL);
		a.loadConstant(0);
		a.invokevirtual(this.k.stringCharAt());
		a.loadConstant(QUOTE_CHAR);
		a.if_icmpne(sym);
		a.aload(VAL);
		a.areturn();
		a.labelBinding(sym);
		// lexical lookup
		MethodCode.Label global = a.newLabel();
		a.aload(VAL);
		a.aload(ENV);
		a.invokestatic(this.k.envLookupRef());
		a.astore(TMP);
		a.aload(TMP);
		a.ifnull(global);
		// A symbol macro's binding answers its expansion, evaluated here.
		if (carries(LispNames.EVAL_ROW_SYMBOL_MACROLET)) {
			MethodCode.Label plainBinding = a.newLabel();
			cdr(a, TMP);
			a.astore(ACC);
			symbolMacroTest(a, ACC, plainBinding);
			cdr(a, ACC);
			a.aload(ENV);
			a.invokestatic(this.k.evalRef());
			a.areturn();
			a.labelBinding(plainBinding);
		}
		a.aload(TMP);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(1);
		a.aaload();
		a.areturn();
		a.labelBinding(global);
		// global lookup; Lisp-2: a bare symbol resolves the variable namespace only,
		// never the function registry. A special answers its variable first, the
		// mirror after (OP holds the miss sentinel). t and a keyword are their own value.
		// Any other unbound symbol retries the case-flipped spelling once (compiled
		// references read upcased while runtime-read definitions are case-preserved, and
		// vice versa), then signals the unbound-variable under its original spelling.
		MethodRefEntry access = this.k.globalAccessRef();
		if (access != null) {
			a.loadConstant(0);
			a.anewarray(this.k.objectClass());
			a.astore(OP);
			specialValueReturn(a, access, VAL, OP, TMP);
		}
		MethodRefEntry varToLowerCase = stringCaseRef("toLowerCase");
		MethodRefEntry varToUpperCase = stringCaseRef("toUpperCase");
		MethodCode.Label unbound = a.newLabel();
		MethodCode.Label varFlipped = a.newLabel();
		MethodCode.Label retry = a.newLabel();
		a.aload(VAL);
		a.getstatic(this.k.genvField());
		a.invokestatic(this.k.envLookupRef());
		a.astore(TMP);
		a.aload(TMP);
		a.ifnull(retry);
		a.aload(TMP);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(1);
		a.aaload();
		a.areturn();
		a.labelBinding(retry);
		MethodCode.Label selfBound = a.newLabel();
		MethodCode.Label notSelfBound = a.newLabel();
		ldcStr(a, "T");
		a.aload(VAL);
		a.invokevirtual(this.k.objectEquals());
		a.ifne(selfBound);
		aloadStr(a, VAL);
		a.loadConstant(0);
		a.invokevirtual(this.k.stringCharAt());
		a.loadConstant(':');
		a.if_icmpne(notSelfBound);
		a.labelBinding(selfBound);
		a.aload(VAL);
		a.areturn();
		a.labelBinding(notSelfBound);
		a.aload(VAL);
		a.checkcast(this.k.stringClass());
		a.invokevirtual(varToLowerCase);
		a.astore(TMP);
		a.aload(TMP);
		a.aload(VAL);
		a.invokevirtual(this.k.objectEquals());
		a.ifeq(varFlipped);
		a.aload(VAL);
		a.checkcast(this.k.stringClass());
		a.invokevirtual(varToUpperCase);
		a.astore(TMP);
		a.aload(TMP);
		a.aload(VAL);
		a.invokevirtual(this.k.objectEquals());
		a.ifne(unbound);
		a.labelBinding(varFlipped);
		if (access != null) {
			specialValueReturn(a, access, TMP, OP, REST);
		}
		a.aload(TMP);
		a.getstatic(this.k.genvField());
		a.invokestatic(this.k.envLookupRef());
		a.astore(TMP);
		a.aload(TMP);
		a.ifnull(unbound);
		a.aload(TMP);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(1);
		a.aaload();
		a.areturn();
		a.labelBinding(unbound);
		// A global symbol macro: what no variable holds.
		if (carries(LispNames.EVAL_ROW_DEFINE_SYMBOL_MACRO)) {
			MethodCode.Label noMacro = a.newLabel();
			globalSymbolMacro(a, VAL, TMP, noMacro);
			cdr(a, TMP);
			a.aload(ENV);
			a.invokestatic(this.k.evalRef());
			a.areturn();
			a.labelBinding(noMacro);
		}
		emitUnboundThrow(a, VAL);
		a.labelBinding(notStr);

		// --- a cons: special form or application. Anything else is its own value: a
		// number, a character, an array, a hash table, a stream, a function, an instance
		// (the test is consp's, JvmOperandTypeRuntime.ConsShape) ---
		ClassEntry ratioArrayClass = this.k.cp().classEntry("[Ljava/math/BigInteger;");
		ClassEntry instanceHeadClass = this.k.cp().classEntry("[Ljava/lang/String;");
		MethodCode.Label selfEvaluating = a.newLabel();
		MethodCode.Label cons = a.newLabel();
		a.aload(VAL);
		a.instanceOf(this.k.objectArrayClass());
		a.ifeq(selfEvaluating);
		a.aload(VAL);
		a.instanceOf(ratioArrayClass);
		a.ifne(selfEvaluating);
		arrLen(a, VAL);
		a.loadConstant(2);
		a.if_icmpne(selfEvaluating);
		car(a, VAL);
		a.instanceOf(this.k.integerClass());
		a.ifne(selfEvaluating);
		car(a, VAL);
		a.instanceOf(instanceHeadClass);
		a.ifeq(cons);
		a.labelBinding(selfEvaluating);
		a.aload(VAL);
		a.areturn();
		a.labelBinding(cons);
		car(a, VAL);
		a.astore(OP);
		cdr(a, VAL);
		a.astore(REST);
		dottedReturn(a, VAL, ENV, REST, TMP);

		// non-symbol operator (inline lambda): evaluate it, then apply
		MethodCode.Label symOp = a.newLabel();
		a.aload(OP);
		a.instanceOf(this.k.stringClass());
		a.ifne(symOp);
		if (carriesLocalOperators()) {
			// (nil ...) calls what a form around it named nil, under the key its alist
			// holds it by; no arm and no global function answers to the key.
			MethodCode.Label inline = a.newLabel();
			a.aload(OP);
			a.ifnonnull(inline);
			ldcStr(a, LispNames.EVAL_LOCAL_NIL);
			a.astore(OP);
			a.goto_(symOp);
			a.labelBinding(inline);
		}
		a.aload(OP);
		a.aload(ENV);
		a.invokestatic(this.k.evalRef());
		a.astore(FN);
		buildArgList(a, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP);
		a.aload(FN);
		a.aload(ARGHEAD);
		a.invokestatic(this.k.applyRef());
		a.areturn();
		a.labelBinding(symOp);

		malformedReturn(a, VAL, OP, REST, TMP);

		// The inline arms below take only the call shape they are written for; any other
		// argument count branches here, to the generic application, whose registered
		// wrapper judges the count and names the operator (FUNCALL expects at least 1
		// argument, got 0) or serves the shape the arm does not ((+) is 0).
		MethodCode.Label registryApply = a.newLabel();

		// ---- quote ----
		MethodCode.Label n = special(a, OP, LispNames.QUOTE);
		car(a, REST);
		a.areturn();
		a.labelBinding(n);

		// ---- if ----
		n = special(a, OP, LispNames.IF);
		evalCar(a, REST, ENV);
		MethodCode.Label testTrue = a.newLabel();
		a.ifnonnull(testTrue);
		// false branch: rest = cddr; if null nil else eval(car)
		cdr(a, REST);
		a.astore(REST);
		cdr(a, REST);
		a.astore(REST);
		MethodCode.Label hasElse = a.newLabel();
		a.aload(REST);
		a.ifnonnull(hasElse);
		clearValues(a);
		a.aconst_null();
		a.areturn();
		a.labelBinding(hasElse);
		evalCar(a, REST, ENV);
		a.areturn();
		a.labelBinding(testTrue);
		cdr(a, REST);
		a.astore(REST);
		evalCar(a, REST, ENV);
		a.areturn();
		a.labelBinding(n);

		// ---- progn ----
		n = special(a, OP, LispNames.PROGN);
		prognInto(a, REST, ENV, TMP);
		a.aload(TMP);
		a.areturn();
		a.labelBinding(n);

		// ---- let ----
		n = special(a, OP, LispNames.LET);
		// A name bound or declared special here binds by name: its expansion answers the
		// form that does, nil for any other let.
		if (carries(LispNames.EVAL_SPECIAL_LET)) {
			MethodCode.Label noSpecial = a.newLabel();
			callRegistered(a, LispNames.EVAL_SPECIAL_LET, TMP, REST);
			a.astore(ACC);
			a.aload(ACC);
			a.ifnull(noSpecial);
			a.aload(ACC);
			a.aload(ENV);
			a.invokestatic(this.k.evalRef());
			a.areturn();
			a.labelBinding(noSpecial);
		}
		cdr(a, REST);
		a.astore(BODY);
		car(a, REST);
		a.astore(BINDCUR);
		a.aload(ENV);
		a.astore(ELEM); // newEnv accumulator
		MethodCode.Label letLoop = a.newLabel();
		MethodCode.Label letEnd = a.newLabel();
		a.labelBinding(letLoop);
		a.aload(BINDCUR);
		a.ifnull(letEnd);
		noConsReturn(a, VAL, BINDCUR, TMP);
		car(a, BINDCUR);
		a.astore(TMP); // name, (name) or (name value)
		MethodCode.Label named = a.newLabel();
		MethodCode.Label bound = a.newLabel();
		a.aload(TMP);
		a.instanceOf(this.k.objectArrayClass());
		a.ifne(named);
		// a bare name: nil
		a.aload(TMP);
		a.astore(ARGHEAD);
		a.aconst_null();
		a.astore(NEWCELL);
		a.goto_(bound);
		a.labelBinding(named);
		car(a, TMP);
		a.astore(ARGHEAD);
		cdr(a, TMP);
		a.astore(NEWCELL); // (value), or nil for (name)
		a.aload(NEWCELL);
		a.ifnull(bound);
		noClauseReturn(a, VAL, NEWCELL, TMP);
		evalCar(a, NEWCELL, ENV);
		a.astore(NEWCELL); // value evaluated in the outer env
		a.labelBinding(bound);
		noVariableReturn(a, VAL, ARGHEAD, TMP);
		// binding = cons(name, value)
		a.loadConstant(2);
		a.anewarray(this.k.objectClass());
		a.dup();
		a.loadConstant(0);
		a.aload(ARGHEAD);
		a.aastore();
		a.dup();
		a.loadConstant(1);
		a.aload(NEWCELL);
		a.aastore();
		a.astore(TMP);
		consFromSlots(a, TMP, ELEM);
		a.astore(ELEM);
		cdr(a, BINDCUR);
		a.astore(BINDCUR);
		a.goto_(letLoop);
		a.labelBinding(letEnd);
		a.aload(BODY);
		a.astore(REST);
		clearValues(a);
		prognInto(a, REST, ELEM, TMP);
		a.aload(TMP);
		a.areturn();
		a.labelBinding(n);

		// ---- lambda ----
		n = special(a, OP, LispNames.LAMBDA);
		if (carries(LispNames.EVAL_SPECIAL_LAMBDA)) {
			callRegistered(a, LispNames.EVAL_SPECIAL_LAMBDA, TMP, REST);
			a.astore(REST);
		}
		a.loadConstant(3);
		a.anewarray(this.k.objectClass());
		a.dup();
		a.loadConstant(0);
		a.loadConstant(-1);
		a.invokestatic(this.k.integerValueOf());
		a.aastore();
		a.dup();
		a.loadConstant(1);
		a.aload(REST);
		a.aastore();
		a.dup();
		a.loadConstant(2);
		a.aload(ENV);
		a.aastore();
		a.areturn();
		a.labelBinding(n);

		// ---- defun: (defun name (params) body...) builds a closure and installs it
		// into the _fenv function namespace so loaded files can define functions ----
		n = special(a, OP, LispNames.DEFUN);
		car(a, REST);
		a.astore(ACC); // name symbol
		// The binding's name: a (setf place) function is stored under its writer's
		// symbol, "%setf-" + place, as every other lookup of such a name spells it.
		a.aload(ACC);
		a.astore(OP);
		MethodCode.Label symbolName = a.newLabel();
		a.aload(ACC);
		a.instanceOf(this.k.stringClass());
		a.ifne(symbolName);
		ldcStr(a, ClosRegistry.SETF_FUNCTION_PREFIX);
		cdr(a, ACC);
		a.astore(TMP);
		car(a, TMP);
		a.checkcast(this.k.stringClass());
		a.invokevirtual(
				this.k.cp().methodRef(this.k.stringClass(), "concat", "(Ljava/lang/String;)Ljava/lang/String;"));
		a.astore(OP);
		a.labelBinding(symbolName);
		if (carries(LispNames.EVAL_DEFUN_LAMBDA)) {
			callRegistered(a, LispNames.EVAL_DEFUN_LAMBDA, TMP, REST);
		}
		else {
			// lambdaForm = cons("lambda", cdr(REST))
			a.loadConstant(2);
			a.anewarray(this.k.objectClass());
			a.dup();
			a.loadConstant(0);
			ldcStr(a, LispNames.LAMBDA);
			a.aastore();
			a.dup();
			a.loadConstant(1);
			cdr(a, REST);
			a.aastore();
		}
		a.astore(TMP); // lambdaForm
		// value = _eval(lambdaForm, ENV)
		a.aload(TMP);
		a.aload(ENV);
		a.invokestatic(this.k.evalRef());
		a.astore(NEWCELL); // closure value
		// install into the function namespace (Lisp-2): _fenv, not _genv
		storeFunctionBinding(a, OP, NEWCELL);
		a.aload(ACC);
		a.areturn();
		a.labelBinding(n);

		// ---- function: (function name) / #'name resolves the function namespace;
		// (function (lambda ...)) evaluates to a closure ----
		n = special(a, OP, LispNames.FUNCTION);
		car(a, REST);
		a.astore(ACC); // designator (unevaluated)
		MethodCode.Label fnSym = a.newLabel();
		a.aload(ACC);
		a.instanceOf(this.k.stringClass());
		a.ifne(fnSym);
		if (carries(LispNames.EVAL_ROW_FLET) || carries(LispNames.EVAL_ROW_LABELS)) {
			// #'nil of a local function named nil.
			MethodCode.Label noNilFunction = a.newLabel();
			a.aload(ACC);
			a.ifnonnull(noNilFunction);
			ldcStr(a, LispNames.EVAL_LOCAL_NIL);
			a.astore(BINDCUR);
			localFunction(a, LispNames.EVAL_LOCAL_FUNCTIONS, BINDCUR, ENV, TMP, FN, noNilFunction);
			a.aload(FN);
			a.areturn();
			a.labelBinding(noNilFunction);
		}
		// non-symbol designator (a lambda form): evaluate it, or the form of the function
		// it names
		if (carries(LispNames.EVAL_LOCAL_SETF)) {
			callRegistered(a, LispNames.EVAL_FUNCTION_NAMED_IN, TMP, ACC, ENV);
		}
		else if (carries(LispNames.EVAL_FUNCTION_NAMED)) {
			callRegistered(a, LispNames.EVAL_FUNCTION_NAMED, TMP, ACC);
		}
		else {
			a.aload(ACC);
		}
		a.aload(ENV);
		a.invokestatic(this.k.evalRef());
		a.areturn();
		a.labelBinding(fnSym);
		if (carries(LispNames.EVAL_ROW_FLET) || carries(LispNames.EVAL_ROW_LABELS)) {
			MethodCode.Label notLocal = a.newLabel();
			localFunction(a, LispNames.EVAL_LOCAL_FUNCTIONS, ACC, ENV, TMP, FN, notLocal);
			a.aload(FN);
			a.areturn();
			a.labelBinding(notLocal);
		}
		emitFunctionLookupReturn(a, ACC, TMP, BINDCUR);
		a.labelBinding(n);

		// ---- cond ----
		n = special(a, OP, LispNames.COND);
		a.aload(REST);
		a.astore(BINDCUR);
		MethodCode.Label condLoop = a.newLabel();
		MethodCode.Label condEnd = a.newLabel();
		a.labelBinding(condLoop);
		a.aload(BINDCUR);
		a.ifnull(condEnd);
		car(a, BINDCUR);
		a.astore(TMP); // clause
		noClauseReturn(a, VAL, TMP, ACC);
		evalCar(a, TMP, ENV);
		a.astore(ACC); // test value
		MethodCode.Label nextClause = a.newLabel();
		a.aload(ACC);
		a.ifnull(nextClause);
		cdr(a, TMP);
		a.astore(BODY);
		MethodCode.Label hasBody = a.newLabel();
		a.aload(BODY);
		a.ifnonnull(hasBody);
		clearValues(a);
		a.aload(ACC);
		a.areturn();
		a.labelBinding(hasBody);
		a.aload(BODY);
		a.astore(REST);
		prognInto(a, REST, ENV, TMP);
		a.aload(TMP);
		a.areturn();
		a.labelBinding(nextClause);
		cdr(a, BINDCUR);
		a.astore(BINDCUR);
		a.goto_(condLoop);
		a.labelBinding(condEnd);
		clearValues(a);
		a.aconst_null();
		a.areturn();
		a.labelBinding(n);

		// ---- and ----
		n = special(a, OP, LispNames.AND);
		MethodCode.Label andNotEmpty = a.newLabel();
		a.aload(REST);
		a.ifnonnull(andNotEmpty);
		ldcStr(a, "T");
		a.areturn();
		a.labelBinding(andNotEmpty);
		a.aload(REST);
		a.astore(BINDCUR);
		a.aconst_null();
		a.astore(ACC);
		MethodCode.Label andLoop = a.newLabel();
		MethodCode.Label andEnd = a.newLabel();
		a.labelBinding(andLoop);
		a.aload(BINDCUR);
		a.ifnull(andEnd);
		evalCar(a, BINDCUR, ENV);
		a.astore(ACC);
		MethodCode.Label andOk = a.newLabel();
		a.aload(ACC);
		a.ifnonnull(andOk);
		cdr(a, BINDCUR);
		a.astore(BINDCUR);
		MethodCode.Label andLast = a.newLabel();
		a.aload(BINDCUR);
		a.ifnull(andLast);
		clearValues(a);
		a.labelBinding(andLast);
		a.aconst_null();
		a.areturn();
		a.labelBinding(andOk);
		cdr(a, BINDCUR);
		a.astore(BINDCUR);
		a.goto_(andLoop);
		a.labelBinding(andEnd);
		a.aload(ACC);
		a.areturn();
		a.labelBinding(n);

		// ---- or ----
		n = special(a, OP, LispNames.OR);
		a.aload(REST);
		a.astore(BINDCUR);
		MethodCode.Label orLoop = a.newLabel();
		MethodCode.Label orEnd = a.newLabel();
		a.labelBinding(orLoop);
		a.aload(BINDCUR);
		a.ifnull(orEnd);
		evalCar(a, BINDCUR, ENV);
		a.astore(ACC);
		MethodCode.Label orNot = a.newLabel();
		a.aload(ACC);
		a.ifnull(orNot);
		cdr(a, BINDCUR);
		a.astore(BINDCUR);
		MethodCode.Label orLast = a.newLabel();
		a.aload(BINDCUR);
		a.ifnull(orLast);
		clearValues(a);
		a.labelBinding(orLast);
		a.aload(ACC);
		a.areturn();
		a.labelBinding(orNot);
		cdr(a, BINDCUR);
		a.astore(BINDCUR);
		a.goto_(orLoop);
		a.labelBinding(orEnd);
		a.aconst_null();
		a.areturn();
		a.labelBinding(n);

		// ---- when ----
		n = special(a, OP, LispNames.WHEN);
		evalCar(a, REST, ENV);
		// The nil of a false test and of an empty body.
		clearValues(a);
		MethodCode.Label whenProceed = a.newLabel();
		a.ifnonnull(whenProceed);
		a.aconst_null();
		a.areturn();
		a.labelBinding(whenProceed);
		cdr(a, REST);
		a.astore(REST);
		prognInto(a, REST, ENV, TMP);
		a.aload(TMP);
		a.areturn();
		a.labelBinding(n);

		// ---- unless ----
		n = special(a, OP, LispNames.UNLESS);
		evalCar(a, REST, ENV);
		clearValues(a);
		MethodCode.Label unlessProceed = a.newLabel();
		a.ifnull(unlessProceed);
		a.aconst_null();
		a.areturn();
		a.labelBinding(unlessProceed);
		cdr(a, REST);
		a.astore(REST);
		prognInto(a, REST, ENV, TMP);
		a.aload(TMP);
		a.areturn();
		a.labelBinding(n);

		// ---- while: (while test body...) -> evaluate body while test is non-nil ----
		n = special(a, OP, LispNames.WHILE);
		car(a, REST);
		a.astore(FN); // test form
		cdr(a, REST);
		a.astore(BODY); // body list
		MethodCode.Label whileLoop = a.newLabel();
		MethodCode.Label whileEnd = a.newLabel();
		a.labelBinding(whileLoop);
		a.aload(FN);
		a.aload(ENV);
		a.invokestatic(this.k.evalRef());
		a.ifnull(whileEnd);
		a.aload(BODY);
		a.astore(REST);
		prognInto(a, REST, ENV, TMP);
		a.goto_(whileLoop);
		a.labelBinding(whileEnd);
		clearValues(a);
		a.aconst_null();
		a.areturn();
		a.labelBinding(n);

		// ---- setq, setf: assign each pair in order ----
		MethodCode.Label assignment = a.newLabel();
		a.aload(OP);
		ldcStr(a, LispNames.SETF);
		a.invokevirtual(this.k.objectEquals());
		a.ifne(assignment);
		n = special(a, OP, LispNames.SETQ);
		a.labelBinding(assignment);
		if (carries(LispNames.EVAL_MALFORMED)) {
			MethodCode.Label pair = a.newLabel();
			MethodCode.Label value = a.newLabel();
			MethodCode.Label paired = a.newLabel();
			a.aload(REST);
			a.astore(BINDCUR);
			a.labelBinding(pair);
			a.aload(BINDCUR);
			a.ifnull(paired);
			MethodCode.Label place = a.newLabel();
			a.aload(OP);
			ldcStr(a, LispNames.SETQ);
			a.invokevirtual(this.k.objectEquals());
			a.ifeq(place);
			car(a, BINDCUR);
			a.astore(NEWCELL);
			noVariableReturn(a, VAL, NEWCELL, TMP);
			a.labelBinding(place);
			cdr(a, BINDCUR);
			a.astore(BINDCUR);
			a.aload(BINDCUR);
			a.ifnonnull(value);
			callRegistered(a, LispNames.EVAL_MALFORMED, TMP, VAL);
			a.areturn();
			a.labelBinding(value);
			cdr(a, BINDCUR);
			a.astore(BINDCUR);
			a.goto_(pair);
			a.labelBinding(paired);
		}
		if (carries(LispNames.EVAL_ORDERED_STORE)) {
			MethodCode.Label inOrder = a.newLabel();
			callRegistered(a, LispNames.EVAL_ORDERED_STORE, TMP, VAL, ENV);
			a.astore(TMP);
			a.aload(TMP);
			a.ifnull(inOrder);
			a.aload(TMP);
			a.aload(ENV);
			a.invokestatic(this.k.evalRef());
			a.areturn();
			a.labelBinding(inOrder);
		}
		a.aload(REST);
		a.astore(BINDCUR);
		a.aconst_null();
		a.astore(ACC);
		MethodCode.Label setqLoop = a.newLabel();
		MethodCode.Label setqEnd = a.newLabel();
		a.labelBinding(setqLoop);
		a.aload(BINDCUR);
		a.ifnull(setqEnd);
		car(a, BINDCUR); // place
		cdr(a, BINDCUR);
		a.astore(NEWCELL); // (value ...)
		evalCar(a, NEWCELL, ENV); // value
		globalVariableStoreOfPair(a, BODY, ELEM, ENV);
		a.aload(ENV);
		a.invokestatic(this.k.storeRef());
		a.astore(ACC);
		cdr(a, BINDCUR);
		a.astore(BINDCUR);
		cdr(a, BINDCUR);
		a.astore(BINDCUR);
		a.goto_(setqLoop);
		a.labelBinding(setqEnd);
		clearValues(a);
		a.aload(ACC);
		a.areturn();
		a.labelBinding(n);

		// ---- eval (nested) ----
		// No wrapper backs eval, so the arm reports a wrong count itself.
		n = special(a, OP, LispNames.EVAL);
		a.aload(REST);
		ldcInt(a, this.k.arityOperators().namedShape(1, false, LispNames.EVAL));
		a.invokestatic(this.k.arityChkRef());
		evalCar(a, REST, ENV);
		a.aconst_null();
		a.invokestatic(this.k.evalRef());
		a.areturn();
		a.labelBinding(n);

		// ---- funcall ----
		n = special(a, OP, LispNames.FUNCALL);
		a.aload(REST);
		a.ifnull(registryApply);
		evalCar(a, REST, ENV);
		a.astore(FN);
		cdr(a, REST);
		a.astore(REST);
		buildArgList(a, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP);
		a.aload(FN);
		a.aload(ARGHEAD);
		a.invokestatic(this.k.applyRef());
		a.areturn();
		a.labelBinding(n);

		// mapcar, mapc, reduce, first ... tenth, rest and nth have no arm: their
		// registered wrappers take every shape (mapcar over several lists, reduce with
		// :from-end), report a wrong count naming the operator and signal the
		// interpreter's type-error on a non-list, where the arms this replaced answered
		// one list only, took a :from-end for the initial value, dropped a surplus
		// argument and threw a NullPointerException on (first nil).

		// The two arms below answer the built-in without asking the registry: a name the
		// program defines a method on goes to its dispatcher instead, every argument with
		// it.
		for (String armed : List.of(LispNames.LIST, LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.DIV)) {
			if (carries(LispMacroExpander.shadowedDispatcherName(armed))) {
				n = special(a, OP, armed);
				a.goto_(registryApply);
				a.labelBinding(n);
			}
		}

		// ---- list (variadic) ----
		n = special(a, OP, LispNames.LIST);
		buildArgList(a, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP);
		a.aload(ARGHEAD);
		a.areturn();
		a.labelBinding(n);

		// ---- variadic + - * / : left-fold through the wrapper's two-argument call ----
		MethodCode.Label arith = a.newLabel();
		MethodCode.Label notArith = a.newLabel();
		for (String opName : new String[] { LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.DIV }) {
			a.aload(OP);
			ldcStr(a, opName);
			a.invokevirtual(this.k.objectEquals());
			a.ifne(arith);
		}
		a.goto_(notArith);
		a.labelBinding(arith);
		// no argument: the wrapper answers the identity ((+) is 0) or reports the count
		// ((-) expects at least 1 argument)
		a.aload(REST);
		a.ifnull(registryApply);
		a.aload(OP);
		a.invokestatic(this.k.lookupRef());
		a.astore(TMP);
		a.loadConstant(1);
		a.anewarray(this.k.objectClass());
		a.dup();
		a.loadConstant(0);
		a.aload(TMP);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(0);
		a.aaload();
		a.aastore();
		a.astore(FN);
		evalCar(a, REST, ENV);
		a.astore(ACC);
		cdr(a, REST);
		a.astore(REST);
		// single argument: (- x) negates and (/ x) takes the reciprocal, by seeding
		// the fold with the identity element (0 - x, 1 / x)
		MethodCode.Label notUnary = a.newLabel();
		MethodCode.Label unaryDiv = a.newLabel();
		a.aload(REST);
		a.ifnonnull(notUnary);
		a.aload(OP);
		ldcStr(a, LispNames.SUB);
		a.invokevirtual(this.k.objectEquals());
		a.ifeq(unaryDiv);
		a.aload(FN);
		a.lconst_0();
		a.invokestatic(this.k.longValueOf());
		a.aload(ACC);
		a.iconst_0();
		a.invokestatic(this.k.invoke()[2]);
		a.astore(ACC);
		a.goto_(notUnary);
		a.labelBinding(unaryDiv);
		a.aload(OP);
		ldcStr(a, LispNames.DIV);
		a.invokevirtual(this.k.objectEquals());
		a.ifeq(notUnary);
		a.aload(FN);
		a.lconst_1();
		a.invokestatic(this.k.longValueOf());
		a.aload(ACC);
		a.iconst_0();
		a.invokestatic(this.k.invoke()[2]);
		a.astore(ACC);
		a.labelBinding(notUnary);
		MethodCode.Label foldLoop = a.newLabel();
		MethodCode.Label foldEnd = a.newLabel();
		a.labelBinding(foldLoop);
		a.aload(REST);
		a.ifnull(foldEnd);
		a.aload(FN);
		a.aload(ACC);
		evalCar(a, REST, ENV);
		a.iconst_0();
		a.invokestatic(this.k.invoke()[2]);
		a.astore(ACC);
		cdr(a, REST);
		a.astore(REST);
		a.goto_(foldLoop);
		a.labelBinding(foldEnd);
		clearValues(a);
		a.aload(ACC);
		a.areturn();
		a.labelBinding(notArith);

		// `= < > <= >= /=` have no arm of their own: the wrappers take any count
		// ((a &optional b &rest r)), so the registry path below reports their count
		// naming the operator, the same as any other registered function.

		// ---- generic named application ----
		// Lisp-2: the operator resolves in the function namespace only. Variable
		// bindings (lexical or global) never shadow a function. The ARITY slot is the
		// one-shot case-flip guard here: an unknown operator retries once with the
		// case-flipped spelling (compiled
		// definitions are upcased, runtime-read references case-preserved, and vice
		// versa) after the carcdr check falls through.
		MethodRefEntry applyToLowerCase = stringCaseRef("toLowerCase");
		MethodRefEntry applyToUpperCase = stringCaseRef("toUpperCase");
		a.labelBinding(registryApply);
		// A local function of flet or labels comes before every global one, and a local
		// macro before those: flet and labels take a name they bind out of the macros'
		// alist.
		if (carries(LispNames.EVAL_ROW_MACROLET)) {
			MethodCode.Label noMacro = a.newLabel();
			localFunction(a, LispNames.EVAL_LOCAL_MACROS, OP, ENV, TMP, FN, noMacro);
			a.aload(FN);
			listOfSlots(a, new int[] { VAL }, 0);
			a.invokestatic(this.k.applyRef());
			a.aload(ENV);
			a.invokestatic(this.k.evalRef());
			a.areturn();
			a.labelBinding(noMacro);
		}
		if (carries(LispNames.EVAL_ROW_FLET) || carries(LispNames.EVAL_ROW_LABELS)) {
			MethodCode.Label noLocal = a.newLabel();
			localFunction(a, LispNames.EVAL_LOCAL_FUNCTIONS, OP, ENV, TMP, FN, noLocal);
			buildArgList(a, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP);
			a.aload(FN);
			a.aload(ARGHEAD);
			a.invokestatic(this.k.applyRef());
			a.areturn();
			a.labelBinding(noLocal);
		}
		// A macro written when the program ran, ahead of every global function: what the
		// form expands to, or the form itself.
		expansionReturn(a, LispNames.EVAL_RUN_TIME_MACRO, OP, VAL, ENV, TMP, ACC);
		a.loadConstant(0);
		a.istore(ARITY);
		MethodCode.Label genericApply = a.newLabel();
		a.labelBinding(genericApply);
		// (a) operator defined at runtime via defun (the _fenv function namespace)
		a.aload(OP);
		a.getstatic(this.k.fenvField());
		a.invokestatic(this.k.envLookupRef());
		a.astore(TMP);
		MethodCode.Label notFenv = a.newLabel();
		a.aload(TMP);
		a.ifnull(notFenv);
		a.aload(TMP);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(1);
		a.aaload();
		a.astore(FN);
		// fmakunbound's tombstone (a nil cell): the name is undefined, reported by
		// _apply's probe of the SYMBOL -- the nil would be reported instead of it.
		MethodCode.Label undefinedOperator = a.newLabel();
		a.aload(FN);
		a.ifnull(undefinedOperator);
		buildArgList(a, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP);
		a.aload(FN);
		a.aload(ARGHEAD);
		a.invokestatic(this.k.applyRef());
		a.areturn();
		a.labelBinding(notFenv);
		// A name only (setf (symbol-function 'n) ...) binds, before the setf ran: its
		// forwarder defun is in no registry, and it is undefined until then.
		for (String forwarded : new java.util.TreeSet<>(this.k.fenvForwarders())) {
			MethodCode.Label other = special(a, OP, forwarded);
			a.goto_(undefinedOperator);
			a.labelBinding(other);
		}
		MethodCode.Label notReg = a.newLabel();
		// (b) registered function: evaluate every argument form, then apply. The count is
		// the spread dispatcher's to judge -- its case measures the list against the
		// callee's lambda list and reports a wrong count naming the operator -- so no
		// argument is dropped or padded here (evaluating exactly the registered arity
		// answered (car 1 2) with a type-error on 1 and (cons 1) with (1)).
		a.aload(OP);
		a.invokestatic(this.k.lookupRef());
		a.astore(TMP);
		a.aload(TMP);
		a.ifnull(notReg);
		a.loadConstant(1);
		a.anewarray(this.k.objectClass());
		a.dup();
		a.loadConstant(0);
		a.aload(TMP);
		a.checkcast(this.k.objectArrayClass());
		a.loadConstant(0);
		a.aaload();
		a.aastore();
		a.astore(FN);
		buildArgList(a, REST, ENV, ARGHEAD, ARGTAIL, NEWCELL, TMP);
		a.aload(FN);
		a.aload(ARGHEAD);
		a.invokestatic(this.k.applyRef());
		a.areturn();
		a.labelBinding(notReg);
		// (c) car/cdr composition such as cadr -- BEFORE the case-flip retry, so the
		// composition sees the original spelling (a returning match ends the eval).
		carCdrComposition(a, OP, REST, ENV, ACC, IDX, CH, LEN, VALID);
		// One case-flip retry of (a)+(b), guarded by ARITY's sign (a hit in either
		// returns; a second pass runs the composition again with the flipped spelling,
		// harmlessly).
		MethodCode.Label noRetry = a.newLabel();
		MethodCode.Label applyFlipped = a.newLabel();
		a.iload(ARITY);
		a.iflt(noRetry);
		a.loadConstant(-1);
		a.istore(ARITY);
		a.aload(OP);
		a.checkcast(this.k.stringClass());
		a.invokevirtual(applyToLowerCase);
		a.astore(TMP);
		a.aload(TMP);
		a.aload(OP);
		a.invokevirtual(this.k.objectEquals());
		a.ifeq(applyFlipped);
		a.aload(OP);
		a.checkcast(this.k.stringClass());
		a.invokevirtual(applyToUpperCase);
		a.astore(TMP);
		a.aload(TMP);
		a.aload(OP);
		a.invokevirtual(this.k.objectEquals());
		a.ifne(noRetry);
		a.labelBinding(applyFlipped);
		a.aload(TMP);
		a.astore(OP);
		a.goto_(genericApply);
		a.labelBinding(noRetry);
		// (d) A built-in macro the run-time table holds: what it expands to, evaluated
		// where the form stands. The table answers the form itself for any other name.
		if (carries(LispNames.EVAL_EXPANSION)) {
			car(a, VAL);
			a.astore(OP);
			expansionReturn(a, LispNames.EVAL_EXPANSION, OP, VAL, ENV, TMP, ACC);
		}
		// (e) An operator no namespace answers, or one the function namespace knows to be
		// undefined: _apply's symbol probe reports it by name, before any argument is
		// evaluated. The form holds the spelling the retry above may have flipped.
		a.labelBinding(undefinedOperator);
		car(a, VAL);
		a.aconst_null();
		a.invokestatic(this.k.applyRef());
		a.areturn();
		return a;
	}

	/**
	 * Emits {@code _eval} handling for {@code car}/{@code cdr} composition operators
	 * ({@code c[ad]+r}, e.g. {@code cadr}). When the operator name matches, evaluates the
	 * single argument and applies the car/cdr operations from right to left, then
	 * returns; otherwise falls through.
	 */
	private void carCdrComposition(MethodCode a, int opSlot, int restSlot, int envSlot, int accSlot, int idxSlot,
			int chSlot, int lenSlot, int validSlot) {
		aloadStr(a, opSlot);
		a.invokevirtual(this.k.stringLength());
		a.istore(lenSlot);
		MethodCode.Label noMatch = a.newLabel();
		a.iload(lenSlot);
		a.loadConstant(3);
		a.if_icmplt(noMatch);
		aloadStr(a, opSlot);
		a.loadConstant(0);
		a.invokevirtual(this.k.stringCharAt());
		a.loadConstant('C');
		a.if_icmpne(noMatch);
		aloadStr(a, opSlot);
		a.iload(lenSlot);
		a.loadConstant(1);
		a.isub();
		a.invokevirtual(this.k.stringCharAt());
		a.loadConstant('R');
		a.if_icmpne(noMatch);
		// scan middle bytes: valid = all in {'a','d'}
		a.loadConstant(1);
		a.istore(validSlot);
		a.loadConstant(1);
		a.istore(idxSlot);
		MethodCode.Label sloop = a.newLabel();
		MethodCode.Label send = a.newLabel();
		a.labelBinding(sloop);
		a.iload(idxSlot);
		a.iload(lenSlot);
		a.loadConstant(1);
		a.isub();
		a.if_icmpge(send);
		aloadStr(a, opSlot);
		a.iload(idxSlot);
		a.invokevirtual(this.k.stringCharAt());
		a.istore(chSlot);
		MethodCode.Label okch = a.newLabel();
		a.iload(chSlot);
		a.loadConstant('A');
		a.if_icmpeq(okch);
		a.iload(chSlot);
		a.loadConstant('D');
		a.if_icmpeq(okch);
		a.loadConstant(0);
		a.istore(validSlot);
		a.goto_(send);
		a.labelBinding(okch);
		a.iinc(idxSlot, 1);
		a.goto_(sloop);
		a.labelBinding(send);
		MethodCode.Label notValid = a.newLabel();
		a.iload(validSlot);
		a.ifeq(notValid);
		evalCar(a, restSlot, envSlot);
		a.astore(accSlot);
		a.iload(lenSlot);
		a.loadConstant(2);
		a.isub();
		a.istore(idxSlot);
		MethodCode.Label iloop = a.newLabel();
		MethodCode.Label iend = a.newLabel();
		a.labelBinding(iloop);
		a.iload(idxSlot);
		a.loadConstant(1);
		a.if_icmplt(iend);
		MethodCode.Label isCdr = a.newLabel();
		MethodCode.Label afterc = a.newLabel();
		aloadStr(a, opSlot);
		a.iload(idxSlot);
		a.invokevirtual(this.k.stringCharAt());
		a.loadConstant('A');
		a.if_icmpne(isCdr);
		car(a, accSlot);
		a.astore(accSlot);
		a.goto_(afterc);
		a.labelBinding(isCdr);
		cdr(a, accSlot);
		a.astore(accSlot);
		a.labelBinding(afterc);
		a.iinc(idxSlot, -1);
		a.goto_(iloop);
		a.labelBinding(iend);
		clearValues(a);
		a.aload(accSlot);
		a.areturn();
		a.labelBinding(notValid);
		a.labelBinding(noMatch);
	}

}
