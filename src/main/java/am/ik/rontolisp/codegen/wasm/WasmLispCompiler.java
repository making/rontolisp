package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SequencedSet;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import am.ik.rontolisp.ClConstants;
import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.DeclaredArityReport;
import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.macro.CompiledAheadSite;
import am.ik.rontolisp.macro.EvalMacroRows;
import am.ik.rontolisp.macro.FormatRenderer;
import am.ik.rontolisp.macro.JavaIdentitySlots;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.OpenAdmission;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.macro.SignalMessages;
import am.ik.rontolisp.macro.SpecialVarCollector;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.AstOutliner;
import am.ik.rontolisp.compiler.CorrectablePlaces;
import am.ik.rontolisp.compiler.OperandTypes;
import am.ik.rontolisp.compiler.UncaughtReport;
import am.ik.rontolisp.compiler.UndefinedVariableRefusal;
import am.ik.rontolisp.compiler.DeadTypeBranchPruner;
import am.ik.rontolisp.compiler.MarkerColonNames;
import am.ik.rontolisp.compiler.ToplevelStatements;
import am.ik.rontolisp.compiler.BoundaryType;
import am.ik.rontolisp.compiler.BuiltinCallArity;
import am.ik.rontolisp.compiler.BuiltinFunctionWrappers;
import am.ik.rontolisp.compiler.ClRedefinitionWarnings;
import am.ik.rontolisp.compiler.PackagePrinter;
import am.ik.rontolisp.compiler.CompileProgress;
import am.ik.rontolisp.compiler.CompileTimeBoundp;
import am.ik.rontolisp.compiler.DefvarGuards;
import am.ik.rontolisp.compiler.CompileWarnings;
import am.ik.rontolisp.compiler.ConcatenateForms;
import am.ik.rontolisp.compiler.MutableStringProducers;
import am.ik.rontolisp.compiler.CrossLambdaExitLowering;
import am.ik.rontolisp.compiler.DesignatorSpellings;
import am.ik.rontolisp.compiler.EvalReferences;
import am.ik.rontolisp.compiler.FetchResponseShape;
import am.ik.rontolisp.compiler.FileStreamPaths;
import am.ik.rontolisp.compiler.FreeVarAnalyzer;
import am.ik.rontolisp.compiler.FunctionNameUses;
import am.ik.rontolisp.compiler.GlobalVarCollector;
import am.ik.rontolisp.compiler.NestedDefunNamespace;
import am.ik.rontolisp.compiler.NestedDefunRedefinition;
import am.ik.rontolisp.compiler.RedefinedDefuns;
import am.ik.rontolisp.compiler.ReadBeforeStore;
import am.ik.rontolisp.compiler.HostGlueEmitter;
import am.ik.rontolisp.compiler.HostSockets;
import am.ik.rontolisp.compiler.HostTimer;
import am.ik.rontolisp.compiler.InstanceGateRefusal;
import am.ik.rontolisp.compiler.LispCompiler;
import am.ik.rontolisp.compiler.NoWasiFilesystemStubs;
import am.ik.rontolisp.compiler.NoWasiLoadPathRefusals;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.compiler.ParallelScans;
import am.ik.rontolisp.compiler.ParallelScans.Asked;
import am.ik.rontolisp.compiler.ReactorEnvelope;
import am.ik.rontolisp.compiler.RuntimeNameProducers;
import am.ik.rontolisp.compiler.ShadowedBuiltins;
import am.ik.rontolisp.compiler.SequenceIoNarrowing;
import am.ik.rontolisp.compiler.SplicedComponentGroups;
import am.ik.rontolisp.compiler.StreamDesignators;
import am.ik.rontolisp.compiler.HeldConditions;
import am.ik.rontolisp.compiler.ReportTexts;
import am.ik.rontolisp.compiler.StreamOperandChecks;
import am.ik.rontolisp.compiler.SuspendingImports;
import am.ik.rontolisp.compiler.WasmImportDirective;
import am.ik.wasm.ComponentCoreNames;
import am.ik.wasm.ExternalKind;
import am.ik.wasm.Instruction;
import am.ik.wasm.Section;
import am.ik.wasm.Type;
import am.ik.wasm.WasmImports;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * Compiles Lisp expressions to WASM binary with wasm-GC and WASI Preview 1. All Lisp
 * values are represented as (ref eq) on the stack: integers use i31ref, nil uses ref.null
 * eq, strings use a string struct, cons cells use a cons struct, and closures use a
 * closure struct. Supports first-class functions via dispatch functions and closure
 * structs.
 */
public final class WasmLispCompiler implements LispCompiler {

	private final boolean dynamic;

	/**
	 * Whether this compile gives every name the program reads that nothing defines a
	 * global holding the UNBOUND marker ({@code ReadBeforeStore.collectUndefined}): set
	 * by the attempt loop once an attempt refused such a read, so a program no attempt
	 * refuses never walks for them and compiles as before.
	 */
	private boolean readsUndefined;

	private final boolean component;

	private final boolean noWasi;

	// Whether nothing in this module can read a condition's report (Ctx.unreadReports).
	private boolean unreadReports;

	// Whether no landing asks what it caught (Ctx.handlersReadNoClass).
	private boolean handlersReadNoClass;

	private final OptimizeLevel optimize;

	private final boolean serve;

	/**
	 * Whether a plain {@code --component} is a reactor ({@code rontolisp:wit-export
	 * :reactor t}): it lifts no {@code run}, and its first export call runs the top level
	 * ({@link Builder#reactor}).
	 */
	private final boolean reactor;

	private final boolean simd;

	private final boolean hostRandom;

	private final boolean hostOutput;

	private final boolean hostFetch;

	private final boolean runnerFetch;

	private final boolean reentrant;

	private final @Nullable WasmReportLocations reportLocations;

	/**
	 * The names the compiled program's {@code *features*} starts out holding. The WASM
	 * backend's own set unless the frontend {@link Builder#runtimeFeatures(List) says
	 * otherwise} -- reading and running must agree on it, and only the frontend knows
	 * what it read with (a {@code --component} or {@code --no-wasi} build carries more).
	 */
	private final List<String> runtimeFeatures;

	/**
	 * The internal names the program's own source writes
	 * ({@link RuntimeNameProducers#writtenInternals}), which only the frontend can tell
	 * from those of the libraries it spliced.
	 */
	private final Set<String> writtenInternals;

	/**
	 * The front end's {@link FileStreamPaths#mayTakeStream} answer for the program's own
	 * source forms, before any bundled library is spliced in front of them; {@code null}
	 * to scan the program as given (a caller with no front end).
	 */
	private final @Nullable Boolean sourcePathMayTakeStream;

	/**
	 * The front end's {@code CurrentPackageIntern.leavesClUser} answer for the program's
	 * own source forms, before any bundled library is spliced in front of them;
	 * {@code null} to ask the program as given (a caller with no front end).
	 */
	private final @Nullable Boolean sourceLeavesClUser;

	/**
	 * Whether the compile is for what it says, not for its module
	 * ({@link Builder#checks}).
	 */
	private final boolean checks;

	/**
	 * The one import a {@code --host-random} module carries: preview1's
	 * {@code random_get(buf, len) -> errno} signature exactly (so a host can forward its
	 * own WASI implementation unchanged), under the conventional host module name rather
	 * than {@code wasi_snapshot_preview1} -- the module still imports no WASI function,
	 * it imports the one host function the flag asked for.
	 */
	static final String HOST_RANDOM_MODULE = "env";

	/** The import field name of the {@code --host-random} entropy source. */
	static final String HOST_RANDOM_FIELD = "random_get";

	/**
	 * The import field name of the {@code --host-output} standard output and error:
	 * preview1's {@code fd_write(fd, iovs, iovs_len, nwritten) -> errno}, under
	 * {@link #HOST_RANDOM_MODULE}'s module for the same reason.
	 */
	static final String HOST_OUTPUT_FIELD = "fd_write";

	/**
	 * The WASI Preview 1 module name, for the imports that are APPENDED rather than
	 * declared in the fifteen index-pinned fixed slots: the {@code args_sizes_get} /
	 * {@code args_get} pair {@code %host-argv} reads its vector from, bound the way
	 * {@code exit.lisp} binds {@code proc_exit} -- as an ordinary user import, so a
	 * program that never asks for them imports nothing new.
	 */
	static final String WASI_PREVIEW1_MODULE = "wasi_snapshot_preview1";

	/**
	 * Creates a new WASM compiler, every option at its default: a Preview 1 core module
	 * at {@link OptimizeLevel#DEFAULT}. {@link #builder()} sets the others.
	 */
	public WasmLispCompiler() {
		this(builder());
	}

	private WasmLispCompiler(Builder builder) {
		this.dynamic = builder.dynamic;
		this.component = builder.component;
		this.noWasi = builder.noWasi;
		this.optimize = builder.optimize;
		this.serve = builder.serve && builder.component;
		// --no-wasi's component is a reactor already, its top level run at
		// instantiation; a core module has no run to leave out.
		this.reactor = builder.reactor && builder.component && !builder.noWasi;
		this.simd = builder.simd;
		this.reportLocations = builder.reportLocations;
		this.hostRandom = builder.hostRandom;
		this.hostOutput = builder.hostOutput;
		this.hostFetch = builder.hostFetch;
		this.runnerFetch = builder.runnerFetch;
		this.reentrant = builder.reentrant;
		this.runtimeFeatures = builder.runtimeFeatures;
		this.writtenInternals = builder.writtenInternals;
		this.sourcePathMayTakeStream = builder.sourcePathMayTakeStream;
		this.sourceLeavesClUser = builder.sourceLeavesClUser;
		this.checks = builder.checks;
		// A component's calls are driven by the component-model scheduler, not by JSPI,
		// and its per-call machinery (cabi marks, task records) is its own; the flag is
		// a core-module (JSPI host) contract.
		if (this.reentrant && this.component) {
			throw new UnsupportedOperationException("--reentrant cannot be combined with --component: overlapped calls "
					+ "are a JSPI (core module) host contract; a component's concurrency is the component model's");
		}
		// Late binding reads specials through the eval mirror (GLOBAL_ENV), which is one
		// per instance, not one per call -- a --dynamic module would keep the very
		// corruption the per-task store exists to remove.
		if (this.reentrant && this.dynamic) {
			throw new UnsupportedOperationException(
					"--reentrant cannot be combined with --dynamic: late-bound variable "
							+ "reads go through the eval mirror, which is per-instance state the per-task store does not cover");
		}
		// A serve component's entire surface is wasi:http -- its imports AND its
		// handler export -- so a serve build cannot promise "no WASI imports".
		if (this.serve && this.noWasi) {
			throw new UnsupportedOperationException(
					"--no-wasi cannot be combined with rontolisp:http-handler: a serve component's entire surface is "
							+ "wasi:http (its imports and the wasi:http/handler export), which --no-wasi excludes; "
							+ "drop --no-wasi");
		}
		// --host-random routes ONE WASI slot at a host function, so it only means
		// anything where that slot is a module-local stub in the first place.
		if (this.hostRandom && !this.noWasi) {
			throw new UnsupportedOperationException("--host-random requires --no-wasi: every other WASM build already "
					+ "draws `random` from the host's wasi_snapshot_preview1 random_get");
		}
		// The reactor component's contract is that it imports NOTHING; a lifted
		// entropy import would be a WIT world-shape decision, not a core export one.
		// Plain --component already has the host's entropy (wasi:random), so the
		// answer there is to drop --no-wasi rather than to grow the world.
		if (this.hostRandom && this.component) {
			throw new UnsupportedOperationException(
					"--host-random cannot be combined with --component: a --no-wasi reactor component imports nothing "
							+ "at all, and a plain --component build already draws `random` from wasi:random; "
							+ "drop --component (core module) or drop --no-wasi (component)");
		}
		// --host-output routes the fd_write slot, the one that is a sink only here.
		if (this.hostOutput && !this.noWasi) {
			throw new UnsupportedOperationException("--host-output requires --no-wasi: every other WASM build already "
					+ "writes its standard output and error through the host's wasi_snapshot_preview1 fd_write");
		}
		if (this.hostOutput && this.component) {
			throw new UnsupportedOperationException(
					"--host-output cannot be combined with --component: a --no-wasi reactor component imports nothing "
							+ "at all, and a plain --component build already writes through wasi:cli/stdout and stderr; "
							+ "drop --component (core module) or drop --no-wasi (component)");
		}
		// --host-fetch lowers fetch at a host import, so it only means anything where
		// fetch has no transport of its own in the first place.
		if (this.hostFetch && !this.noWasi) {
			throw new UnsupportedOperationException("--host-fetch requires --no-wasi: rontolisp:fetch on a "
					+ "WASI build is the component's wasi:http surface (--component), not a host import");
		}
		// Same shape as --host-random: a reactor component's contract is that it
		// imports NOTHING, and lifting a fetch import into its WIT world is a
		// world-shape decision, not a core import one; a plain --component build
		// already fetches over wasi:http.
		if (this.hostFetch && this.component) {
			throw new UnsupportedOperationException(
					"--host-fetch cannot be combined with --component: a --no-wasi reactor component imports nothing "
							+ "at all, and a plain --component build already fetches over wasi:http; "
							+ "drop --component (core module) or drop --no-wasi (component)");
		}
		// The runner transport is the WASI command module's: a native executable's
		// runner answers its rlhttp imports, and it runs nothing else.
		if (this.runnerFetch && (this.noWasi || this.component || this.hostFetch)) {
			throw new IllegalStateException("the --native fetch transport is the Preview 1 command module's: it"
					+ " cannot be combined with --no-wasi, --component or --host-fetch");
		}
	}

	/**
	 * Creates a builder for a WASM compiler. Every option defaults to what the CLI
	 * selects when its flag is absent.
	 * @return a new builder
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * Builder for {@link WasmLispCompiler}.
	 */
	public static final class Builder {

		private boolean dynamic;

		private boolean component;

		private boolean noWasi;

		private OptimizeLevel optimize = OptimizeLevel.DEFAULT;

		private boolean serve;

		private boolean reactor;

		private boolean simd;

		private boolean hostRandom;

		private boolean hostOutput;

		private boolean hostFetch;

		private boolean runnerFetch;

		private boolean reentrant;

		private @Nullable WasmReportLocations reportLocations;

		private List<String> runtimeFeatures = LispMacroExpander.backendFeatures(true);

		private Set<String> writtenInternals = Set.of();

		private @Nullable Boolean sourcePathMayTakeStream;

		private @Nullable Boolean sourceLeavesClUser;

		private boolean checks;

		private Builder() {
		}

		/**
		 * Selects late binding ({@code --dynamic}). When {@code true}, unresolved
		 * function calls and variable references are not rejected at compile time but
		 * resolved at runtime against the embedded {@code eval} global environment, so a
		 * program that defines functions via {@code load} can compile without changes.
		 * This forces the {@code eval} runtime to be emitted.
		 * @param dynamic whether to resolve unresolved references at run time
		 * @return this builder
		 */
		public Builder dynamic(boolean dynamic) {
			this.dynamic = dynamic;
			return this;
		}

		/**
		 * Selects {@code --component}. When {@code true}, the output is a WASI 0.2
		 * (Preview 2) <strong>component</strong> instead of a Preview 1 core module: the
		 * core module imports its linear memory and exports a {@code run} entry, and is
		 * wrapped by {@link WasmComponentBuilder} so it prints through
		 * {@code wasi:cli/stdout} and runs with {@code wasmtime run}. Reading and file
		 * I/O are not yet available in component mode.
		 * @param component whether to emit a component
		 * @return this builder
		 */
		public Builder component(boolean component) {
			this.component = component;
			return this;
		}

		/**
		 * Selects {@code --no-wasi}. When {@code true}, the output imports
		 * <strong>no</strong> {@code wasi_snapshot_preview1} functions, so a host can
		 * instantiate it with no import object (a "reactor"/library module). The nine
		 * WASI import slots (function indices 0-8) are filled with internal stubs so
		 * every fixed {@code FUNC_*} index stays valid: {@code fd_write} is a sink
		 * (print/format-t output is discarded), the other eight are {@code unreachable}
		 * traps (read/open/getenv/time/random trap). Combined with {@link #component},
		 * the output is a <strong>reactor component</strong> that imports nothing at all:
		 * the core module keeps this exact Preview 1 no-WASI contract, declares its own
		 * memory, runs its top-level forms from the core start section at instantiation
		 * (there is no {@code wasi:cli/run} export), and only the
		 * {@code (rontolisp:wasm-export ...)} functions are lifted as typed
		 * component-model exports.
		 * @param noWasi whether to import no WASI functions
		 * @return this builder
		 */
		public Builder noWasi(boolean noWasi) {
			this.noWasi = noWasi;
			return this;
		}

		/**
		 * Sets what to optimize the module FOR (the CLI's {@code --optimize}). Every
		 * level but {@link OptimizeLevel#NONE} runs the emitted core module through
		 * {@link am.ik.wasm.WasmTreeShaker} -- functions unreachable from the module's
		 * roots (its exports and {@code _start}) are dropped and the survivors
		 * renumbered, in {@link #component} mode too; combined with {@link #noWasi} a
		 * pure-compute reactor module shrinks to a handful of functions.
		 * {@link OptimizeLevel#SIZE} additionally declines the two emissions that spend
		 * bytes on speed: integer expression-tree fusion ({@code .kb/wasm-int-fusion.md})
		 * and unboxed dual-representation locals ({@code .kb/wasm-unboxed-locals.md}).
		 * <p>
		 * Defaults to {@link OptimizeLevel#DEFAULT} -- the level an absent
		 * {@code --optimize} selects, so an embedder that names no level gets what this
		 * project's own frontend gives. Declining the optimizer is asked for by name:
		 * {@link OptimizeLevel#NONE}.
		 * @param optimize the optimization level
		 * @return this builder
		 */
		public Builder optimize(OptimizeLevel optimize) {
			this.optimize = optimize;
			return this;
		}

		/**
		 * Selects serve mode. When {@code true} (it takes effect only together with
		 * {@link #component}), the program serves HTTP via
		 * {@code rontolisp:http-handler}: the {@code HttpHandlerInliner} has spliced in a
		 * {@code %http-dispatch} {@code wasm-export} wrapper, so the wasm-export
		 * memory-ABI machinery is enabled even in component mode, and the core is wrapped
		 * by {@link WasmComponentBuilder#buildServe} into a
		 * {@code wasi:http/incoming-handler} component (runnable under
		 * {@code wasmtime serve} or any {@code wasi:http} 0.2 host with wasm-GC enabled,
		 * e.g. jco or wasmCloud) instead of the {@code wasi:cli/run} component.
		 * @param serve whether the program serves HTTP
		 * @return this builder
		 */
		public Builder serve(boolean serve) {
			this.serve = serve;
			return this;
		}

		/**
		 * Selects a REACTOR component ({@code rontolisp:wit-export :reactor t}): the
		 * program's entry points are its exports, so under a plain {@link #component} the
		 * component lifts no {@code wasi:cli/run}, and every export wrapper runs the top
		 * level once, under an init-once flag, before its own body -- what the
		 * {@code --no-wasi} reactor's start section does at instantiation, but in a call,
		 * where the WASI imports the top level may use can be called. It changes nothing
		 * under {@link #noWasi} (that component is a reactor already) or without
		 * {@link #component}.
		 * @param reactor whether the program is a reactor
		 * @return this builder
		 */
		public Builder reactor(boolean reactor) {
			this.reactor = reactor;
			return this;
		}

		/**
		 * Selects {@code --simd}. When {@code true}, the vectorizable {@code vec:}
		 * kernels are intercepted at their call sites and routed to emitted v128 runtime
		 * helpers ({@link WasmVecSimdRuntimeBuilder}) instead of the scalar
		 * {@code vec.lisp} defuns. This also switches the packed float-array
		 * representation: a {@code TYPE_FARRAY}'s data field then holds a
		 * {@code TYPE_VBLOCK} over an {@code (array (mut v128))} of lane groups instead
		 * of a {@code TYPE_F64ARR}/ {@code TYPE_F32ARR}. Both are ordinary GC objects the
		 * engine collects; the data field is {@code (ref null eq)} either way, and the
		 * representation is fixed at compile time, so one module only ever holds one of
		 * the two. Without {@code simd} the output is byte-identical to a build of this
		 * compiler that never knew about the flag.
		 * @param simd whether to lower the vectorizable kernels to v128
		 * @return this builder
		 */
		public Builder simd(boolean simd) {
			this.simd = simd;
			return this;
		}

		/**
		 * Selects {@code --report-locations}: the entry's uncaught report also says where
		 * the condition happened, at the given granularity. Takes effect in EH mode only
		 * -- the only mode with a report -- so outside it, and with {@code null} (the
		 * default), the module is byte-identical to a build that never knew about it.
		 * @param reportLocations the granularity, or {@code null} for none
		 * @return this builder
		 */
		public Builder reportLocations(@Nullable WasmReportLocations reportLocations) {
			this.reportLocations = reportLocations;
			return this;
		}

		/**
		 * Selects {@code --host-random}, which requires {@link #noWasi} and rejects
		 * {@link #component}. When {@code true}, the {@code random_get} slot forwards to
		 * a single host import {@code env.random_get(buf, len) -> errno} instead of
		 * running the module-local SplitMix64 stub. The module then imports exactly that
		 * one function -- the zero-import default is unchanged, this is the opt-in -- and
		 * in exchange {@code rontolisp:random-bytes} works instead of signalling, and the
		 * module-local generator behind {@code random} is SEEDED from the host on its
		 * first draw instead of starting fixed (so a quickloaded library's
		 * {@code (random ...)} draws from an unpredictable stream without the library
		 * knowing; {@code .kb/random.md}). No {@code __ronto_seed_random} is exported,
		 * because the flag already does automatically what that hook exists for.
		 * @param hostRandom whether to draw entropy from the host import
		 * @return this builder
		 */
		public Builder hostRandom(boolean hostRandom) {
			this.hostRandom = hostRandom;
			return this;
		}

		/**
		 * Selects {@code --host-output}, which requires {@link #noWasi} and rejects
		 * {@link #component}. When {@code true}, the {@code fd_write} slot forwards to a
		 * single host import {@code env.fd_write(fd, iovs, iovs_len, nwritten) -> errno}
		 * (preview1's signature) instead of discarding the bytes, and the module reports
		 * what escapes its top level as a Preview 1 module does, where it otherwise traps
		 * unreported. A module that never writes imports nothing still.
		 * @param hostOutput whether standard output and error go to the host import
		 * @return this builder
		 */
		public Builder hostOutput(boolean hostOutput) {
			this.hostOutput = hostOutput;
			return this;
		}

		/**
		 * Selects {@code --host-fetch}, which requires {@link #noWasi} and rejects
		 * {@link #component}. When {@code true}, {@code rontolisp:fetch} compiles on the
		 * reactor: the call falls through to the {@code HostFetchLibrary} splice, whose
		 * transport is one injected host import
		 * {@code env.fetch(request-json, body) -> response-json} riding the ordinary
		 * {@code wasm-import} machinery. The zero-import default is unchanged -- a
		 * program that never fetches gets no splice and no import.
		 * @param hostFetch whether {@code rontolisp:fetch} lowers to the host import
		 * @return this builder
		 */
		public Builder hostFetch(boolean hostFetch) {
			this.hostFetch = hostFetch;
			return this;
		}

		/**
		 * Selects the {@code --native} fetch transport, which is the Preview 1 command
		 * module's (it rejects {@link #noWasi}, {@link #component} and
		 * {@link #hostFetch}). When {@code true}, {@code rontolisp:fetch} compiles: the
		 * call falls through to the {@code HostFetchLibrary} runner splice, over the
		 * {@code rlhttp} imports a native executable's runner answers. A program that
		 * never fetches gets no splice and no import.
		 * @param runnerFetch whether {@code rontolisp:fetch} lowers to the runner's
		 * imports
		 * @return this builder
		 */
		public Builder runnerFetch(boolean runnerFetch) {
			this.runnerFetch = runnerFetch;
			return this;
		}

		/**
		 * Selects {@code --reentrant}, which rejects {@link #component} and
		 * {@link #dynamic}. When {@code true}, the module OWNS its per-call state and a
		 * JSPI host may OVERLAP calls into one instance instead of serialising them: the
		 * export wrappers drop the re-entry guard, every dynamically-bound special moves
		 * into a per-call task record swapped around the suspending host calls (the JVM
		 * {@code _d$} hybrid shape), and linear-memory staging that must survive a park
		 * moves off the {@code HEAP_PTR} scratch stack into recycled park blocks
		 * ({@code __ronto_park_alloc}/{@code __ronto_park_free}). What it buys is I/O
		 * overlap on one instance -- one stack still runs at a time. Requires a program
		 * that CAN suspend (an {@code :async t} import, or {@link #hostFetch} with
		 * {@code rontolisp:fetch} used) and changes the host ABI of the memory-typed
		 * boundaries (see the build's obligation lines); without the flag the output is
		 * byte-identical to a build that never knew about it.
		 * @param reentrant whether a host may overlap calls into one instance
		 * @return this builder
		 */
		public Builder reentrant(boolean reentrant) {
			this.reentrant = reentrant;
			return this;
		}

		/**
		 * Sets the feature names the compiled program's {@code *features*} starts out
		 * holding. The frontend passes the set it READ the program with, so a
		 * {@code (member :rontolisp-component *features*)} at run time answers what the
		 * {@code #+rontolisp-component} beside it answered at read time. Left alone, the
		 * backend's base set stands ({@link LispMacroExpander#backendFeatures}).
		 * @param features the feature names, without the leading colon
		 * @return this builder
		 */
		public Builder runtimeFeatures(List<String> features) {
			this.runtimeFeatures = List.copyOf(features);
			return this;
		}

		/**
		 * The internal names the program's own source writes
		 * ({@link RuntimeNameProducers#writtenInternals}): a program that reads names can
		 * ask for a function of one, as for every function of its own.
		 * @param names the names, without their packages
		 * @return this builder
		 */
		public Builder writtenInternals(Set<String> names) {
			this.writtenInternals = Set.copyOf(names);
			return this;
		}

		/**
		 * The front end's {@link FileStreamPaths#mayTakeStream} answer for the program's
		 * own source forms, before any bundled library is spliced in front of them:
		 * {@code null} to scan the program as given.
		 * @param sourcePathMayTakeStream whether a stream can reach an {@code open} of
		 * the program's own forms
		 * @return this builder
		 */
		public Builder sourcePathMayTakeStream(@Nullable Boolean sourcePathMayTakeStream) {
			this.sourcePathMayTakeStream = sourcePathMayTakeStream;
			return this;
		}

		/**
		 * The front end's {@code CurrentPackageIntern.leavesClUser} answer.
		 * @param sourceLeavesClUser whether the program can run under a package other
		 * than {@code cl-user}, or {@code null} to scan the program as given
		 * @return this builder
		 */
		public Builder leavesClUser(@Nullable Boolean sourceLeavesClUser) {
			this.sourceLeavesClUser = sourceLeavesClUser;
			return this;
		}

		/**
		 * Whether the compile is wanted for its errors and warnings alone: it ends with
		 * the module as its functions were emitted, before the tree shaker, which has
		 * nothing to say about the program and is most of a compile.
		 * @param checks whether nothing takes the module
		 * @return this builder
		 */
		public Builder checks(boolean checks) {
			this.checks = checks;
			return this;
		}

		/**
		 * Builds the compiler.
		 * @return a new WASM compiler
		 * @throws UnsupportedOperationException when the options combine into a build no
		 * host contract describes (for example {@link #hostRandom} without
		 * {@link #noWasi})
		 */
		public WasmLispCompiler build() {
			return new WasmLispCompiler(this);
		}

	}

	/**
	 * The WIT text describing the component compiled by the last {@link #compile} call
	 * (the CLI's {@code --emit-wit} output), or {@code null} before a component compile.
	 * Semantically identical to {@code wasm-tools component wit} on the emitted bytes;
	 * see {@link WitEmitter}.
	 * @return the WIT text, or {@code null} when not compiling a component
	 */
	public @Nullable String componentWit() {
		return this.componentWit;
	}

	/**
	 * The import modules a finished core module names, each once, in declaration order --
	 * after the tree shaker, so an import nothing reaches is not among them. What a
	 * {@code --native} output's runner must answer follows from it: a module naming
	 * {@code rlhttp} needs the network runner.
	 * @param module a core module {@link #compile} produced
	 * @return the import module names
	 */
	public static Set<String> importModules(byte[] module) {
		Set<String> names = new LinkedHashSet<>();
		for (WasmImports.Entry entry : WasmImports.of(module)) {
			names.add(entry.module());
		}
		return names;
	}

	private @Nullable String componentWit;

	/**
	 * The JavaScript host glue for the module compiled by the last {@link #compile} call
	 * (the CLI's {@code --emit-js-glue} output), or {@code null} when the last compile
	 * was not a {@code --no-wasi} core module -- the only shape a JS host instantiates
	 * itself (a component's host glue is jco's, and the boundary the glue writes does not
	 * exist there). The surface it is emitted from is the same set of derived facts the
	 * {@code :async t} obligation lines are printed from; see {@link HostGlueEmitter}.
	 * @param fileName the glue's own file name, so its usage sketch names the real import
	 * @return the ES module source, or {@code null} when there is no glue to write
	 */
	public @Nullable String hostGlueJs(String fileName) {
		HostGlueEmitter.Surface surface = this.hostGlue;
		return surface == null ? null : HostGlueEmitter.emit(fileName, surface);
	}

	/**
	 * The Worker entry over the glue {@link #hostGlueJs} writes (the CLI's
	 * {@code --emit-worker-entry} output); see {@link HostGlueEmitter#workerEntry}.
	 * @param fileName the glue's file name
	 * @return the ES module source, or {@code null} when there is no glue to write
	 * @throws UnsupportedOperationException when the glue has no complete
	 * {@code worker()}
	 */
	public @Nullable String workerEntryJs(String fileName) {
		HostGlueEmitter.Surface surface = this.hostGlue;
		return surface == null ? null : HostGlueEmitter.workerEntry(fileName, surface);
	}

	private HostGlueEmitter.@Nullable Surface hostGlue;

	// Whether the module imports env.<field>. The injected boundaries all live in the one
	// `env` module (compiler/ReactorEnvelope.HOST_MODULE), and their presence is what
	// says
	// which SHAPE of the boundary was built -- read here rather than threaded down from
	// the flag, because the imports are the answer and a flag is only a request.
	private static boolean imported(java.util.Map<String, WasmImportCompiler.Decl> importWrappers, String field) {
		return importWrappers.values()
			.stream()
			.anyMatch(decl -> ReactorEnvelope.HOST_MODULE.equals(decl.module()) && field.equals(decl.field()));
	}

	// The same question asked of the PROGRAM, for the obligation lines the build prints
	// before the directives have been parsed into decls.
	private static boolean declaresImport(List<LispVal> program, String field) {
		for (LispVal form : program) {
			if (WasmImportDirective.isImportForm(form) && form instanceof LispCons cons) {
				WasmImportDirective directive = WasmImportDirective.parse(cons);
				if (ReactorEnvelope.HOST_MODULE.equals(directive.module()) && field.equals(directive.field())) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The index of the first user defun: the fixed runtime helpers, plus -- under
	 * {@code --simd} only -- the {@link WasmVecSimdRuntimeBuilder} block and the
	 * {@link WasmLinalgSimdRuntimeBuilder} one after it, plus the extra per-arity
	 * dispatchers {@link #extraCallArity} asked for. Every fixed {@code FUNC_*} constant
	 * below {@link #FUNC_USER_BASE} keeps its value in every mode; only what follows
	 * shifts, and only when one of those conditional blocks is present.
	 */
	int userFuncBase() {
		return jsonSpanFuncBase() + (this.emitsJsonSpan ? WasmJsonSpanRuntimeBuilder.FUNC_COUNT : 0);
	}

	/**
	 * The index of the JSON span scan's function ({@link WasmJsonSpanRuntimeBuilder}),
	 * right after the codec's block, so adding it moves no fixed index -- only
	 * {@link #userFuncBase()}. Only meaningful when {@link #emitsJsonSpan} is set.
	 */
	private int jsonSpanFuncBase() {
		return jsonCodecFuncBase() + (this.emitsJsonCodec ? WasmJsonRuntimeBuilder.FUNC_COUNT : 0);
	}

	/**
	 * The module index of the JSON span scan's function, or {@code -1} when this module
	 * carries none ({@link #emitsJsonSpan}).
	 * @return the function index, or -1
	 */
	int jsonSpanFuncIndex() {
		return this.emitsJsonSpan ? jsonSpanFuncBase() : -1;
	}

	/**
	 * The index of the JSON codec's first function ({@link WasmJsonRuntimeBuilder}),
	 * right after the function cells' block, so adding it moves no fixed index -- only
	 * {@link #userFuncBase()}. Only meaningful when {@link #emitsJsonCodec} is set.
	 */
	private int jsonCodecFuncBase() {
		return functionCellsBase() + this.functionCells.functionCount();
	}

	/**
	 * The module index of the JSON codec's first function, or {@code -1} when this module
	 * carries none ({@link #emitsJsonCodec}).
	 * @return the function index, or -1
	 */
	int jsonCodecFuncIndex() {
		return this.emitsJsonCodec ? jsonCodecFuncBase() : -1;
	}

	/**
	 * The index of the first function of the block {@link WasmFunctionCells} holds, right
	 * after {@code _funcref}, so adding it moves no fixed index -- only
	 * {@link #userFuncBase()}. Only meaningful when {@link #functionCells} has cells.
	 */
	private int functionCellsBase() {
		return symfuncrefFuncBase() + (this.emitsFuncref ? 1 : 0);
	}

	/**
	 * The index of {@code _funcref}, the canonical function-value box of a funcId: right
	 * after the complex block, so adding it moves no fixed index -- only
	 * {@link #userFuncBase()}, which every consumer already reads dynamically. Only
	 * meaningful when {@link #emitsFuncref} is set.
	 */
	private int symfuncrefFuncBase() {
		return complexBlockFuncBase() + (this.complexCapable ? WasmComplexBlock.FUNC_COUNT : 0);
	}

	/**
	 * The module index of {@code _funcref}, or {@code -1} when this module carries none
	 * ({@link #emitsFuncref}): a computed {@code symbol-function} site with no index
	 * boxes fresh per resolution, as it always did.
	 * @return the function index, or -1
	 */
	int symfuncrefFuncIndex() {
		return this.emitsFuncref ? symfuncrefFuncBase() : -1;
	}

	/**
	 * The index of the complex block's first function ({@link WasmComplexBlock}), right
	 * after {@code _lit_stage}, so adding it moves no fixed index -- only
	 * {@link #userFuncBase()}. Only meaningful when {@link #complexCapable} is set.
	 */
	private int complexBlockFuncBase() {
		return litStageFuncBase() + (this.emitsLitStage ? 1 : 0);
	}

	/**
	 * The index of {@code _lit_stage}, right after {@code _unbound_variable}, so adding
	 * it moves no fixed index -- only {@link #userFuncBase()}, which every consumer
	 * already reads dynamically. Only meaningful when {@link #emitsLitStage} is set.
	 */
	private int litStageFuncBase() {
		return unboundVariableFuncBase() + (this.emitsUnboundVariable ? 1 : 0);
	}

	/**
	 * The index of {@code _unbound_variable}, right after {@code _undefined_function}, so
	 * adding it moves no fixed index -- only {@link #userFuncBase()}. Only meaningful
	 * when {@link #emitsUnboundVariable} is set.
	 */
	private int unboundVariableFuncBase() {
		return undefinedFunctionFuncBase() + (this.emitsUndefinedFunction ? 1 : 0);
	}

	/**
	 * The module index of {@code _unbound_variable}, the shared throw of the
	 * {@code unbound-variable} a read of a global holding the UNBOUND marker signals
	 * ({@code WasmRuntimeBuilder.buildUnboundVariableBody}), or {@code -1} when this
	 * module carries none.
	 * @return the function index, or -1
	 */
	int unboundVariableFuncIndex() {
		return this.emitsUnboundVariable ? unboundVariableFuncBase() : -1;
	}

	/**
	 * The index of {@code _undefined_function}, right after {@code _arity_message}, so
	 * adding it moves no fixed index -- only {@link #userFuncBase()}. Only meaningful
	 * when {@link #emitsUndefinedFunction} is set.
	 */
	private int undefinedFunctionFuncBase() {
		return arityMessageFuncBase() + (this.emitsArityMessage ? 1 : 0);
	}

	/**
	 * The module index of {@code _undefined_function}, the shared throw of the
	 * {@code undefined-function} a name in hand reports
	 * ({@code WasmRuntimeBuilder.buildUndefinedFunctionBody}), or {@code -1} when this
	 * module carries none.
	 * @return the function index, or -1
	 */
	int undefinedFunctionFuncIndex() {
		return this.emitsUndefinedFunction ? undefinedFunctionFuncBase() : -1;
	}

	/**
	 * The index of {@code _arity_message}, right after {@code _arity_chk}, so adding it
	 * moves no fixed index -- only {@link #userFuncBase()}. Only meaningful when
	 * {@link #emitsArityMessage} is set.
	 */
	private int arityMessageFuncBase() {
		return arityChkFuncBase() + (this.emitsArityChk ? 1 : 0);
	}

	/**
	 * The module index of {@code _arity_message}, the shared function a wrong-count
	 * report spells its message through when the callee may be a built-in operator or
	 * declare its own report ({@code WasmRuntimeBuilder.buildArityMessageBody}), or
	 * {@code -1} when this module carries none.
	 * @return the function index, or -1
	 */
	int arityMessageFuncIndex() {
		return this.emitsArityMessage ? arityMessageFuncBase() : -1;
	}

	/**
	 * The module index the literal {@code :string} import call-site lowering stages
	 * through ({@code WasmImportCompiler.compileLiteralImportCall}), or {@code -1} when
	 * this module carries no such helper.
	 * @return the function index, or -1
	 */
	int litStageFuncIndex() {
		return this.emitsLitStage ? litStageFuncBase() : -1;
	}

	/**
	 * The index of {@code _arity_chk}, right after the extra per-arity dispatchers, so
	 * adding it moves no fixed index -- only {@link #userFuncBase()}, which every
	 * consumer already reads dynamically. Only meaningful when {@link #emitsArityChk} is
	 * set.
	 */
	private int arityChkFuncBase() {
		return extraDispatchFuncBase() + this.extraCallArity;
	}

	/**
	 * The module index a SPREAD dispatcher case and a literal {@code apply}'s direct call
	 * guard their argument count through, or {@code -1} when this module carries no
	 * guard.
	 *
	 * <p>
	 * A wrong count through either site is NOT a dispatch miss -- the spread dispatcher
	 * has a case for every callable and the literal call reaches no dispatcher at all --
	 * so the {@code br_table}'s report arms cannot catch it and a shared function does
	 * ({@code WasmRuntimeBuilder.buildArityChkBody}). It throws the {@code program-error}
	 * where the report arms do (EH mode behind a handler landing pad) and traps
	 * elsewhere, as those arms do there.
	 * @return the function index, or -1
	 */
	int arityChkFuncIndex() {
		return this.emitsArityChk ? arityChkFuncBase() : -1;
	}

	/**
	 * The index of {@code _dispatch_11}, the first EXTRA per-arity dispatcher: right
	 * after the {@code --simd} block and whichever of the async / P1-stream blocks this
	 * module has, so adding one moves no fixed index -- only {@link #userFuncBase()},
	 * which every consumer already reads dynamically. Only meaningful when
	 * {@link #extraCallArity} is non-zero.
	 */
	private int extraDispatchFuncBase() {
		return p1StreamFuncBase() + (this.usesP1Streams ? WasmP1StreamRuntimeBuilder.FUNC_COUNT : 0);
	}

	/**
	 * The index of {@code _p1_stream_read}: right after the async block, which cannot be
	 * present at the same time ({@link #usesP1Streams} is a non-asyncMode gate), so the
	 * two blocks share the slot and neither moves a fixed index. Only meaningful when
	 * {@link #usesP1Streams} is set.
	 */
	private int p1StreamFuncBase() {
		return asyncFuncBase() + (this.asyncMode ? WasmFutureRuntimeBuilder.FUNC_COUNT : 0);
	}

	/**
	 * The index of the first async-runtime function ({@code _future_new}), right after
	 * the {@code --simd} block. The block itself is emitted only in {@code asyncMode}
	 * (the program uses async-defun/async-lambda/await under {@code --component}); every
	 * other module is byte-identical to a build that never knew about it.
	 */
	private int asyncFuncBase() {
		return FUNC_VEC_BASE
				+ (this.simd ? WasmVecSimdRuntimeBuilder.FUNC_COUNT + WasmLinalgSimdRuntimeBuilder.FUNC_COUNT : 0);
	}

	/**
	 * The index of {@code TYPE_FUTURE} ({@code TYPE_ASYNC_FRAME} follows it), appended
	 * after the fixed and {@code --simd} types in {@code asyncMode} only.
	 */
	private int asyncTypeBase() {
		return SCHUB_TYPE_LAST + 1 + (this.simd ? SIMD_TYPE_COUNT : 0);
	}

	/**
	 * The index of the first {@code linalg:} kernel: right after the {@code vec:} block.
	 * Only meaningful under {@code --simd}.
	 */
	static int linalgFuncBase() {
		return FUNC_VEC_BASE + WasmVecSimdRuntimeBuilder.FUNC_COUNT;
	}

	/**
	 * The number of type entries this module emits before the export/import wrapper
	 * signatures: the fixed types through {@code TYPE_F32ARR}, plus -- under
	 * {@code --simd} only -- the {@link WasmVecSimdRuntimeBuilder} block's four. The same
	 * conditional-index trick as {@link #userFuncBase()}: without {@code --simd} the
	 * output is byte-identical to a build that never knew about the flag.
	 * @return the index of the first export wrapper type
	 */
	private int fixedTypeCount() {
		return caughtTypeIndex() + (this.catches ? 1 : 0);
	}

	/**
	 * The index of {@code () -> ((ref null eq), (ref null exn))}, the block type of a
	 * protected region's landing pad ({@link WasmUnwindProtectCompiler}): the payload and
	 * the exception a {@code catch_ref} of either tag hands its label. Right after the
	 * host-reference box, so adding it moves no existing type index. Only meaningful in
	 * EH mode ({@link #catches}).
	 */
	private int caughtTypeIndex() {
		return hostRefTypeIndex() + (this.usesHostRefs ? 1 : 0);
	}

	/** Whether this compilation is in EH mode, so the module declares the type above. */
	private boolean catches;

	/**
	 * The index of the host-reference box, {@code (struct (field externref))}: right
	 * after the extra callable types, so adding it moves no existing type index. Only
	 * meaningful when a {@code rontolisp:wasm-import} names {@code :extern}
	 * ({@link #usesHostRefs}).
	 */
	private int hostRefTypeIndex() {
		return extraCallableTypeBase() + this.extraCallArity;
	}

	/**
	 * The index of the {@code callable_arity_11} signature, the first EXTRA callable
	 * type: right after the fixed, {@code --simd}, async / P1-stream and instance types,
	 * so adding one moves no existing type index. Only meaningful when
	 * {@link #extraCallArity} is non-zero.
	 */
	private int extraCallableTypeBase() {
		return instanceTypeBase() + (this.usesInstances ? INSTANCE_TYPE_COUNT : 0);
	}

	/**
	 * The index of {@code TYPE_INSTANCE}: right after the fixed types, the {@code --simd}
	 * block and the async block, so adding it moves no existing type index. Only
	 * meaningful when the program uses an instance primitive.
	 * @return the index the instance struct would occupy
	 */
	private int instanceTypeBase() {
		return p1StreamTypeBase() + (this.usesP1Streams ? 1 : 0);
	}

	/**
	 * The index of {@code TYPE_P1_STREAM}: right after the fixed types, the
	 * {@code --simd} block and the async block -- which cannot be present at the same
	 * time, so the two share the slot -- and before the instance type, so adding it moves
	 * no existing type index. Only meaningful when {@link #usesP1Streams} is set.
	 */
	private int p1StreamTypeBase() {
		return asyncTypeBase() + (this.asyncMode ? ASYNC_TYPE_COUNT : 0) + (this.writesStreamsBehind ? 1 : 0);
	}

	/**
	 * The index of {@code TYPE_STREAM_WRITES} ({@link WasmStreamWriteBuilder}), right
	 * after the async block's types, in a module that writes to a stream behind what is
	 * in flight only.
	 */
	private int streamWritesTypeIndex() {
		return asyncTypeBase() + ASYNC_TYPE_COUNT;
	}

	/**
	 * Whether this compilation runs the {@code --component} async state machines: the
	 * program uses {@code rontolisp:async-defun}/{@code async-lambda}/{@code await}.
	 * Forces EH mode (the entry's reject path and the rejected-await re-signal throw on
	 * the {@code $lisp-cond} tag), so an async component needs the host's
	 * exception-handling proposal (default-on since wasmtime 47).
	 */
	private boolean asyncMode;

	/**
	 * Whether the program calls one of the six {@code %obj-*} instance primitives. It
	 * adds ONE type entry and the layout blob and nothing else -- no function index moves
	 * -- so a program without them is byte-identical to a build that never knew about
	 * instances, the same conditional-index discipline {@code --simd} and async use.
	 */
	private boolean usesInstances;

	/**
	 * The baked layout address of {@link LispNames#OBJC_POINTER_TYPE} when the program
	 * carries it, whose instances compare and hash by their first (address) slot alone --
	 * none in every other module, which is byte-identical. Set once the layouts are
	 * baked, before any runtime body is built.
	 */
	private int[] addressKeyedLayout = new int[0];

	/**
	 * The shape of the module's layout records, which every reader of one emits: set once
	 * the layouts are baked, before any body is built.
	 */
	private WasmInstanceLayouts.Format layoutFormat = WasmInstanceLayouts.Format.WIDE;

	/** {@link WasmInstanceLayouts.Baked#barredKeys} of the compilation. */
	private boolean layoutBarredKeys;

	/** {@link WasmInstanceLayouts.Baked#keywordsBelow} of the compilation. */
	private int layoutKeywordsBelow;

	// Whether a mutable character vector can exist at run time (Ctx.charvecPossible).
	// A per-compile fact rather than an option, set once the injected runtime defuns
	// are known, and read both by the expression compiler (through Ctx) and by the
	// fixed runtime bodies emitted below.
	private boolean charvecPossible = true;

	// Whether the strings the runtime makes join the two halves of a surrogate pair
	// meeting where they are made (a seam of a concatenation, a character vector made a
	// string): the Java subset's rule, as a JVM string holds them, and so only where its
	// run time is in the program (.kb/characters-code-points.md).
	private boolean pairsJoined;

	// The package and prefix of the Java subset's run-time functions (eval/java.lisp),
	// which every program of the Java front end calls (its uncaught report at least).
	private static final String JAVA_RUN_TIME_PREFIX = "RONTOLISP::%JAVA-";

	// Whether a bit vector can exist at run time: the bit width of the element-type mask
	// (LispMacroExpander.makeArrayElementTypeCodes). _equal compares two bit vectors and
	// _hash folds one by the elements only then, so every other module keeps the bodies
	// it had.
	private boolean bitVectorsPossible = false;

	/**
	 * Whether the program writes {@code (make-hash-table :test 'equalp)} somewhere. It
	 * adds one {@code (mut i32)} global and one real body in the fixed function slot
	 * every module already carries, and tags the header count with the fold flag -- so a
	 * program without it is byte-identical to a build that never knew about the fold.
	 */
	private boolean usesEqualpHashTables;

	/**
	 * Which objects carry the identity-hash slot: every one where the program writes
	 * {@code (make-hash-table :test 'eq)}, {@code (make-hash-table :test 'eql)} or a
	 * {@code make-hash-table} with no {@code :test} somewhere, or asks
	 * {@code %identity-hash}. Beside {@link #usesEqualpHashTables}: a program with
	 * neither keeps its exact bytes -- the header count is the plain entry count and no
	 * site emits a test -- while a program with either tags the count with the two-bit
	 * test code every count read agrees on. One that only asks for an object's number
	 * ({@code %identity-slot}) has the slot on the objects it asks, and no such table.
	 */
	private IdentitySlots identitySlots = IdentitySlots.NONE;

	// Whether an async program binds a stream alias's -write-behind.
	private boolean writesStreamsBehind;

	/**
	 * Whether {@code _read_line} records missing-newline-p for {@code %read-line-pair}
	 * ({@link #READ_LINE_END_ADDR}): a program that can lower a {@code read-line}
	 * producer. Every other program keeps the core's bytes.
	 */
	private boolean usesReadLinePairs;

	/**
	 * Whether the degenerate (non-asyncMode) tier's first-class stream value can exist in
	 * this module: the program names {@code rontolisp::%stream-new}, its one producer.
	 * Adds ONE type entry ({@code TYPE_P1_STREAM}) and the two-function
	 * {@link WasmP1StreamRuntimeBuilder} block, both in the slots asyncMode would have
	 * used -- the two modes are mutually exclusive -- so a program without streams is
	 * byte-identical to a build that never knew about them.
	 */
	private boolean usesP1Streams;

	/**
	 * Whether a DEFERRED degenerate future can exist in this module: the program names
	 * {@code rontolisp::%future-deferred}, its one producer (a {@code --native} fetch).
	 * Adds the arm of {@code _p1_future_await} that runs the future's thunk; any other
	 * module's await runtime is byte-identical.
	 */
	private boolean usesDeferredFutures;

	/**
	 * Whether a deferred future can exist in a module running the async state machines
	 * ({@link WasmFutureRuntimeBuilder#STATE_DEFERRED}): the program names
	 * {@code %future-deferred} there.
	 */
	private boolean usesAsyncDeferredFutures;

	/**
	 * Whether a FAILED degenerate future can exist: an EH-mode module with a Preview 1
	 * future, whose {@code %async-run} settles one when its body signals
	 * ({@link WasmAsyncRunCompiler}), so the await runtime carries the arm re-signalling
	 * it.
	 */
	private boolean usesFailedFutures;

	/**
	 * How many per-arity dispatchers past {@link #MAX_CALLABLE_ARITY} this program asks
	 * for: {@code 0} unless a call site is wider than the fixed block, and never more
	 * than {@link #MAX_EXTRA_CALL_ARITY}. Derived in {@link #compile} from
	 * {@link WasmArityBundler#widestDispatchArity}, before the pass that would otherwise
	 * spread that site through {@code apply}. Each one appends a dispatcher after the
	 * async block and a callable type after the instance block -- the same
	 * conditional-index discipline as {@code --simd}, async and instances, so a program
	 * whose widest call fits the fixed block is byte-identical to a build that never knew
	 * about the extra tier.
	 */
	private int extraCallArity;

	/**
	 * Whether a {@code rontolisp:wasm-import} crosses a host reference ({@code :extern}),
	 * which appends the one-field box type at {@link #hostRefTypeIndex()}. Every other
	 * module is byte-identical.
	 */
	private boolean usesHostRefs;

	/**
	 * Whether this module reserves a slot for {@code _arity_chk}, the
	 * wrong-argument-count guard a SPREAD dispatcher case and a literal
	 * {@code (apply #'f list)} call site share. Set in the pre-pass, because
	 * {@link #userFuncBase()} shifts by it; a module without the slot whose bodies turn
	 * out to need the SPREAD dispatcher carries the guard in front of its dispatch pages.
	 */
	private boolean emitsArityChk;

	/**
	 * Whether this module carries {@code _arity_message}, the shared function a
	 * wrong-count report reads a built-in operator's name or a declared report through:
	 * gated like the report itself (EH mode behind a handler landing pad, with instances)
	 * and on the program having a defun under a built-in operator's name at all -- an
	 * injected wrapper, in practice -- or a function declaring its own report
	 * ({@link DeclaredArityReport}). Decided once the defuns are final and before any
	 * index is handed out, because it shifts {@link #userFuncBase()}; a module whose
	 * report turns out not to be built gets a stub.
	 */
	private boolean emitsArityMessage;

	/**
	 * Whether this module carries {@code _undefined_function}, the throw a computed
	 * {@code symbol-function} reaches for a name {@code fmakunbound} retired -- the
	 * arity-0 dispatcher every other unbound arm reports through cannot serve it, since
	 * the retired name may still be in the compiled-function registry and the dispatcher
	 * would call it -- and a direct call of a name no definition has
	 * ({@code WasmFunctionCallCompiler}'s call-time stub). Gated like the dispatchers'
	 * own report (EH mode) and on the program calling {@code fmakunbound}, the only
	 * writer of a tombstone, or baking the {@code undefined-function} layout, without
	 * which the stub's own signal reports the same; deliberately loose in the
	 * {@link #emitsArityChk} direction -- the sites live in bodies not yet compiled --
	 * and decided in the pre-pass, because it shifts {@link #userFuncBase()}.
	 */
	private boolean emitsUndefinedFunction;

	/**
	 * Whether this module carries {@code _unbound_variable}, the throw a read of a global
	 * holding the UNBOUND marker reaches ({@code WasmExprCompiler.compileSymbolRef}): EH
	 * mode, where a throw has a tag and a catcher, and a global whose read can find the
	 * marker ({@code Ctx.unboundGlobals}). Outside EH mode such a read traps in place.
	 * Decided once that set is known and before any index is handed out, because it
	 * shifts {@link #userFuncBase()}; a module whose every read sits inside a binding of
	 * its variable carries an unreferenced function the shaker drops.
	 */
	private boolean emitsUnboundVariable;

	/**
	 * Whether this module carries {@code _lit_stage}, the linear-to-linear staging helper
	 * a literal {@code :string} argument reaches a host import through. It shifts
	 * {@link #userFuncBase()}, so the decision is made in front of pass 2 -- before any
	 * call site is compiled -- from the DIRECTIVES alone: a module declaring a host
	 * import with a {@code :string} parameter may lower such a site, and one that
	 * declares none never can. Deliberately loose in the same direction
	 * {@link #emitsArityChk} is: a module whose every site turns out not to qualify pays
	 * one unreferenced function (which {@code --optimize} shakes), while the reverse -- a
	 * site emitted against an index the module never reserved -- cannot happen.
	 */
	private boolean emitsLitStage;

	/**
	 * Whether this module carries {@code _funcref}, the canonical function-value box of a
	 * funcId a computed {@code (symbol-function x)} / {@code (fdefinition x)} resolution
	 * and the eval runtime's own registry hit answer instead of boxing fresh. Set in the
	 * pre-pass, because it shifts {@link #userFuncBase()}. Deliberately loose like
	 * {@code emitsArityChk}: the sites live in bodies not yet compiled, so it asks only
	 * whether the program can resolve a name at run time (a runtime box) or runs the eval
	 * runtime (whose registry hit answers through it); a module that turns out to have no
	 * calling site pays one unreferenced function, while the reverse -- a site emitted
	 * against an index the module never reserved -- cannot happen. A computed site
	 * compiled while the slot is absent (a macro synthesized it behind the scan's back)
	 * keeps the old fresh box.
	 */
	private boolean emitsFuncref;

	/**
	 * Whether this module carries the JSON codec ({@link WasmJsonRuntimeBuilder}): the
	 * program names {@code rontolisp::%json-decode} or {@code rontolisp::%json-encode},
	 * which only {@code json.lisp}'s wasm-GC entry points call. Set in the pre-pass,
	 * because the block shifts {@link #userFuncBase()}; every other module is
	 * byte-identical to a build that never knew about it.
	 */
	private boolean emitsJsonCodec;

	/**
	 * Whether this module carries the JSON span scan
	 * ({@link WasmJsonSpanRuntimeBuilder}): the program names
	 * {@code rontolisp::%json-scan}, which only {@code json.lisp}'s wasm-GC
	 * {@code json-span} and {@code json-value} call. Set in the pre-pass beside
	 * {@link #emitsJsonCodec}, for the same reason.
	 */
	private boolean emitsJsonSpan;

	/**
	 * The module's function-namespace cells and the functions behind them. Set in front
	 * of pass 2, once the definitions are final, because the block shifts
	 * {@link #userFuncBase()}.
	 */
	private WasmFunctionCells functionCells = WasmFunctionCells.NONE;

	/**
	 * Whether the program may observe a complex value
	 * ({@link am.ik.rontolisp.compiler.ComplexCapability}): what gates the holder arms of
	 * the generic {@code _rat_*} helpers and the complex block a call site hands a
	 * complex arriving through a variable to ({@link WasmComplexBlock}). Decided in the
	 * pre-pass, because the block shifts {@link #userFuncBase()}; a program that cannot
	 * observe one compiles byte-identically to a build that never knew about either.
	 */
	private boolean complexCapable;

	/**
	 * The widest call this module can make through a per-arity dispatcher -- a
	 * {@code funcall}'s argument count or a {@code mapcar}/{@code mapc}/{@code mapcan}'s
	 * list count. A wider {@code funcall} is rewritten into {@code apply}, whose SPREAD
	 * dispatcher takes the arguments as one list
	 * ({@link WasmArityBundler#spreadOverArityFuncalls}); a wider map site is a compile
	 * error ({@link #mapDispatchFuncIndex}).
	 */
	int callArityCeiling() {
		return MAX_CALLABLE_ARITY + this.extraCallArity;
	}

	/**
	 * The dispatcher for a {@code funcall} of {@code arity} arguments: the fixed block's
	 * entry up to {@link #MAX_CALLABLE_ARITY}, else the appended one.
	 * @param arity the argument count, at most {@link #callArityCeiling()}
	 * @param extraBase the value of {@code extraDispatchFuncBase()} for this module
	 * @return the function index to call
	 */
	static int dispatchFuncIndex(int arity, int extraBase) {
		return arity <= MAX_CALLABLE_ARITY ? FUNC_DISPATCH_BASE + arity : extraBase + (arity - MAX_CALLABLE_ARITY - 1);
	}

	/**
	 * As {@link #dispatchFuncIndex}, for an operator that funcalls its argument once per
	 * element of each of {@code arity} lists (the {@code mapcar}/{@code mapc}/
	 * {@code mapcan} family). Past the ceiling there is no per-site fallback -- unlike
	 * {@code funcall}, which has the call-time signal -- and an out-of-range index would
	 * silently call the NEXT runtime helper and emit a module that does not validate, so
	 * the site is a compile error instead.
	 * @param operator the operator name, for the message
	 * @param arity the number of mapped lists
	 * @param ctx the compilation context, whose {@code indirectCallArities} the arity
	 * joins
	 * @return the function index to call
	 */
	static int mapDispatchFuncIndex(String operator, int arity, Ctx ctx) {
		if (arity > ctx.callArityCeiling) {
			throw new UnsupportedOperationException(
					operator + " over " + arity + " lists exceeds the WASM backend's dispatch limit of "
							+ ctx.callArityCeiling + " (bundle the extra lists, or map over a list of lists)");
		}
		ctx.indirectCallArities.add(arity);
		return dispatchFuncIndex(arity, ctx.extraDispatchFuncBase);
	}

	/**
	 * Test hook: export names (beyond serve's {@code handle}) given the CALLBACK-lift
	 * treatment -- the wrapper's core signature gains the trailing packed-code i32, a
	 * pending target future turns the call into a live callback task instead of driving
	 * the blocking event loop, and the module imports the {@code $sched} built-ins and
	 * core-exports {@code async_cb}. Lets the integration test hand-assemble a component
	 * that runs the doorbell/context machinery with plain scalar exports (no wasi:http
	 * host needed). Never set on a CLI path.
	 */
	Set<String> callbackExportsForTest = Set.of();

	/**
	 * Test hook: when {@code true}, {@link #compile} returns the raw (import-injected)
	 * core module instead of wrapping it into a component -- the caller assembles its own
	 * component around it (the callback-probe integration test).
	 */
	boolean rawCoreForTest = false;

	// Function indices (imports come first). Defined functions are indexed relative to
	// IMPORT_FUNC_COUNT so adding an imported function only requires adding its constant
	// and bumping the count -- every defined function shifts automatically.
	static final int FUNC_FD_WRITE = 0; // imported

	static final int FUNC_FD_READ = 1; // imported

	static final int FUNC_PATH_OPEN = 2; // imported (for load/open)

	static final int FUNC_FD_CLOSE = 3; // imported (for close)

	// WASI entropy source imported in both modes: Preview 1 mode binds the real
	// wasi_snapshot_preview1 random_get; component mode binds the adapter's random_get,
	// which draws from wasi:random. Importing it in both modes keeps the import count --
	// and the defined function indices below -- identical across modes. Two callers, both
	// in WasmRandomCompiler: rontolisp::%random-byte spends one call PER BYTE (it
	// promises cryptographic entropy; %random-long one per eight), and `random` spends
	// one per INSTANCE, to seed the generator it then draws from in-module
	// (.kb/random.md).
	static final int FUNC_RANDOM_GET = 4; // imported

	// WASI clock and environment imported in both modes: Preview 1 binds the real
	// wasi_snapshot_preview1 functions; component mode binds the adapter's
	// implementations on top of wasi:clocks / wasi:cli-environment.
	static final int FUNC_CLOCK_TIME_GET = 5; // imported

	static final int FUNC_ENVIRON_SIZES_GET = 6; // imported

	static final int FUNC_ENVIRON_GET = 7; // imported

	// The directory-LISTING import, in both modes like the four above: Preview 1 binds
	// the real wasi_snapshot_preview1 fd_readdir, component mode the adapter's
	// implementation over wasi:filesystem's read-directory. It is the ONE call rontolisp
	// cannot express with path_open/fd_read, and the ninth slot is what
	// %list-directory -- and therefore `directory` and the uiop: spellings -- run on.
	static final int FUNC_FD_READDIR = 8; // imported

	// The preopen TABLE, in both modes like the five above: without it fd 3 is the only
	// directory a path can be resolved against, which makes every ABSOLUTE runtime path
	// unopenable (a host that maps `/` still rejects "/tmp/x" relative to the fd, and
	// nothing here can learn that the fd IS "/"). fd_prestat_get answers a preopened
	// fd's name LENGTH (and EBADF for the first fd that is not preopened, which is what
	// ends the walk); fd_prestat_dir_name answers the name itself. _path_dirfd walks the
	// pair and picks the longest matching prefix -- see WasmIoRuntimeBuilder.
	static final int FUNC_FD_PRESTAT_GET = 9; // imported

	static final int FUNC_FD_PRESTAT_DIR_NAME = 10; // imported

	// The SIZE call, in both modes like the eleven above: preview1 binds the real
	// wasi_snapshot_preview1 fd_filestat_get, component mode the adapter's
	// implementation over wasi:filesystem's descriptor.stat. It is what file-length
	// answers from -- a file's length is a fact about the file that no sequence of
	// path_open / fd_read can establish without reading the whole thing.
	static final int FUNC_FD_FILESTAT_GET = 11; // imported

	// The filesystem-WRITE calls, in both modes like the twelve above: preview1 binds
	// the real wasi_snapshot_preview1 path_create_directory / path_unlink_file /
	// path_rename, component mode the adapter's implementations over
	// wasi:filesystem's create-directory-at / unlink-file-at / rename-at. They are
	// what %make-directories / %delete-file / %rename-file -- and therefore
	// ensure-directories-exist, delete-file, rename-file and the uiop/filesystem
	// mutating side -- run on.
	static final int FUNC_PATH_CREATE_DIRECTORY = 12; // imported

	static final int FUNC_PATH_UNLINK_FILE = 13; // imported

	static final int FUNC_PATH_RENAME = 14; // imported

	/** Number of preview1-style imported functions (fd_write..path_rename). */
	static final int IMPORT_FUNC_COUNT = 15;

	static final int FUNC_START = IMPORT_FUNC_COUNT; // 15

	static final int FUNC_PRINT_I32 = FUNC_START + 1;

	static final int FUNC_WRITE_STR = FUNC_PRINT_I32 + 1;

	static final int FUNC_PRINT_VAL = FUNC_WRITE_STR + 1;

	static final int FUNC_PRINT_I32_NO_NL = FUNC_PRINT_VAL + 1;

	static final int FUNC_PRINT_F64_NO_NL = FUNC_PRINT_I32_NO_NL + 1;

	// The shortest-decimal runtime behind the float printers: digit selection identical
	// to Double.toString/Float.toString, so all four backends print byte-identical float
	// text. Bodies in WasmSchubfachRuntimeBuilder. At the levels that prefer size
	// (--optimize=size, closed) _dec_scale and _dec select the digits in a 272-byte
	// window; elsewhere the same slots hold the table printer's _schub_umulhi and
	// _schub_rop, and FUNC_DEC_G holds _schub_g.
	static final int FUNC_DEC_SCALE = FUNC_PRINT_F64_NO_NL + 1;

	static final int FUNC_DEC = FUNC_DEC_SCALE + 1;

	static final int FUNC_F64_DEC = FUNC_DEC + 1;

	static final int FUNC_F32_DEC = FUNC_F64_DEC + 1;

	static final int FUNC_DEC_FMT = FUNC_F32_DEC + 1;

	// %double-text and %single-text: the string of a double or of a float, as Java
	// spells it.
	static final int FUNC_F64_TEXT = FUNC_DEC_FMT + 1;

	static final int FUNC_F32_TEXT = FUNC_F64_TEXT + 1;

	// Prints a single-float (a packed #f array element) at its f32 width.
	static final int FUNC_PRINT_F32_NO_NL = FUNC_F32_TEXT + 1;

	static final int FUNC_APPEND = FUNC_PRINT_F32_NO_NL + 1;

	static final int FUNC_READ_LINE = FUNC_APPEND + 1;

	static final int FUNC_PRINC_VAL = FUNC_READ_LINE + 1;

	static final int FUNC_LOOKUP = FUNC_PRINC_VAL + 1;

	static final int FUNC_ENV_LOOKUP = FUNC_LOOKUP + 1;

	static final int FUNC_EVAL = FUNC_ENV_LOOKUP + 1;

	static final int FUNC_APPLY = FUNC_EVAL + 1;

	static final int FUNC_STORE = FUNC_APPLY + 1;

	// Reader runtime (for read/load); always present (stubs when unused) to keep indices
	// stable.
	static final int FUNC_INTERN = FUNC_STORE + 1;

	static final int FUNC_READ_EXPR = FUNC_INTERN + 1;

	static final int FUNC_READ_LIST = FUNC_READ_EXPR + 1;

	static final int FUNC_READ_STR = FUNC_READ_LIST + 1;

	static final int FUNC_LOAD = FUNC_READ_STR + 1;

	// Rational (ratio) runtime: always present. _rat_new normalizes and constructs,
	// _rat_num/_rat_den read the components -- exact integers at any tier -- treating an
	// integer as itself over one, and the arithmetic helpers dispatch between the
	// exact-integer fast path and exact ratio arithmetic over the _big_* helpers.
	static final int FUNC_RAT_NEW = FUNC_LOAD + 1;

	static final int FUNC_RAT_NUM = FUNC_RAT_NEW + 1;

	static final int FUNC_RAT_DEN = FUNC_RAT_NUM + 1;

	static final int FUNC_RAT_ADD = FUNC_RAT_DEN + 1;

	static final int FUNC_RAT_SUB = FUNC_RAT_ADD + 1;

	static final int FUNC_RAT_MUL = FUNC_RAT_SUB + 1;

	static final int FUNC_RAT_DIV = FUNC_RAT_MUL + 1;

	static final int FUNC_RAT_CMP = FUNC_RAT_DIV + 1;

	// The comparison as a bitmask (1 = lt, 2 = eq, 4 = gt, 0 = unordered): the numeric
	// comparison operators AND the mask they accept, so a NaN operand fails every one
	// of = < > <= >= -- which _rat_cmp's -1/0/1 signum cannot express.
	static final int FUNC_RAT_CMP_BITS = FUNC_RAT_CMP + 1;

	static final int FUNC_RAT_TRUNC = FUNC_RAT_CMP_BITS + 1;

	static final int FUNC_RAT_FLOOR = FUNC_RAT_TRUNC + 1;

	static final int FUNC_RAT_CEIL = FUNC_RAT_FLOOR + 1;

	static final int FUNC_RAT_ROUND = FUNC_RAT_CEIL + 1;

	// String runtime: render a value into the heap via the capture mode of _write_str
	// and return a new string struct (princ-to-string / prin1-to-string), plus the
	// byte-copy concatenation of two strings (%string-concat).
	static final int FUNC_PRINC_TO_STR = FUNC_RAT_ROUND + 1;

	static final int FUNC_PRIN1_TO_STR = FUNC_PRINC_TO_STR + 1;

	static final int FUNC_STRING_CONCAT = FUNC_PRIN1_TO_STR + 1;

	// String runtime: produce/compare strings (string-upcase/downcase/capitalize, subseq,
	// string=/string-equal, string-trim family).
	static final int FUNC_STRING_UPCASE = FUNC_STRING_CONCAT + 1;

	static final int FUNC_STRING_DOWNCASE = FUNC_STRING_UPCASE + 1;

	static final int FUNC_STRING_CAPITALIZE = FUNC_STRING_DOWNCASE + 1;

	static final int FUNC_SUBSEQ = FUNC_STRING_CAPITALIZE + 1;

	static final int FUNC_STRING_EQ = FUNC_SUBSEQ + 1;

	static final int FUNC_STRING_EQUAL = FUNC_STRING_EQ + 1;

	static final int FUNC_STRING_TRIM = FUNC_STRING_EQUAL + 1;

	// File-stream runtime: open a file via path_open (the stream handle is the WASI
	// file descriptor boxed as an i31 integer), close it via fd_close, and write a
	// line to it via fd_write.
	static final int FUNC_OPEN = FUNC_STRING_TRIM + 1;

	static final int FUNC_CLOSE = FUNC_OPEN + 1;

	static final int FUNC_WRITE_LINE = FUNC_CLOSE + 1;

	// Structural equality (equal): recursively compares cons cells; always present.
	static final int FUNC_EQUAL = FUNC_WRITE_LINE + 1;

	// getenv: scans the host's environment for a variable; always present.
	static final int FUNC_GETENV = FUNC_EQUAL + 1;

	static final int FUNC_DISPATCH_BASE = FUNC_GETENV + 1;

	// The per-arity dispatchers the FIXED block carries (FUNC_DISPATCH_BASE + 0..10), and
	// with them the widest signature a defun/lambda may physically have. It is an index
	// ORIGIN, not merely a limit -- FUNC_DISPATCH_SPREAD and every FUNC_* after it, plus
	// every type index after TYPE_CALLABLE_BASE + 10, are defined off it -- so raising it
	// would move indices in EVERY module. A call site wider than this gets its dispatcher
	// APPENDED instead (extraCallArity), which moves nothing.
	static final int MAX_CALLABLE_ARITY = 10;

	static {
		// A lambda list the flet/labels expansion desugars before the backend is known
		// takes up to LambdaLists.MAX_PHYSICAL_PARAMS physical parameters, and this
		// backend compiles every one it is handed as it is.
		if (LambdaLists.MAX_PHYSICAL_PARAMS > MAX_CALLABLE_ARITY) {
			throw new ExceptionInInitializerError("LambdaLists.MAX_PHYSICAL_PARAMS (" + LambdaLists.MAX_PHYSICAL_PARAMS
					+ ") exceeds the WASM callable ceiling (" + MAX_CALLABLE_ARITY + ")");
		}
	}

	// How far past MAX_CALLABLE_ARITY a call site may pull its own per-arity dispatcher
	// in before the SPREAD dispatcher becomes the better answer. Evidence: across the 122
	// systems of a populated Quicklisp cache (1,886 files) the widest funcall is uiop's
	// 13-argument (funcall 'ensure-pathname p :namestring ... :on-error nil), and chipz's
	// inflate call is 11; every program measured needs ONE extra arity, so four is
	// headroom rather than a fit. Past it the ladders would outgrow the one function that
	// serves every arity, so the program keeps the old ceiling and spreads instead.
	static final int MAX_EXTRA_CALL_ARITY = 4;

	// The SPREAD dispatcher: one function over every callable, taking the argument list
	// as a single cons list (the arity-1 signature). _apply calls it, because the
	// per-arity dispatchers take one WASM parameter per Lisp argument and so stop at
	// MAX_CALLABLE_ARITY -- an apply through a computed designator past that used to
	// trap. Always declared (the body is unreachable without the eval runtime).
	static final int FUNC_DISPATCH_SPREAD = FUNC_DISPATCH_BASE + MAX_CALLABLE_ARITY + 1;

	// Plist runtime helper (always emitted, just after the dispatch functions): look up
	// a plist key by interned offset. The component import compiler uses it to lower a
	// record parameter written as a keyword plist.
	static final int FUNC_PLIST_GET = FUNC_DISPATCH_SPREAD + 1;

	// Structural hash (agrees with _equal): walks conses and folds i31 ints / interned
	// string offsets / char codes / float bits / ratio components into an i32. Always
	// present; only the hash-table compiler references it. Equal keys hash equal.
	static final int FUNC_HASH = FUNC_PLIST_GET + 1;

	// _ht_entries (header) -> array: a hash table's live entries in insertion order, the
	// snapshot maphash walks (WasmHashTableRuntimeBuilder.buildEntries), in the slot the
	// old bucket resize helper held; the rest of the table runtime is the block at
	// FUNC_HT_BASE.
	static final int FUNC_HT_ENTRIES = FUNC_HASH + 1;

	// Modulo / remainder runtime: dispatch on operand type (i31 fast path, exact ratio,
	// or f64 for a float operand) so mod/rem work on floats reaching them through a
	// variable. Appended here (after the hash helpers, before FUNC_USER_BASE) so no
	// import/FUNC_START index shifts and the component blobs are unaffected. Always
	// present; only the mod/rem compiler references them.
	static final int FUNC_RAT_REM = FUNC_HT_ENTRIES + 1;

	static final int FUNC_RAT_MOD = FUNC_RAT_REM + 1;

	// gensym runtime: bumps the counter at GENSYM_CTR_ADDR and builds the fresh symbol
	// name (prefix bytes + decimal digits) as a new heap string. Appended before
	// FUNC_USER_BASE like the mod/rem helpers, so no import/FUNC_START index shifts and
	// the component blobs are unaffected. Always present; only the gensym compiler
	// references it.
	static final int FUNC_GENSYM = FUNC_RAT_MOD + 1;

	// _p1_future_await ((ref null eq)) -> (ref null eq): the generic rontolisp:await
	// resolver (WasmP1FutureRuntimeBuilder). Recursive, so it is a real function rather
	// than inline code at each await site.
	static final int FUNC_P1_FUTURE_AWAIT = FUNC_GENSYM + 1;

	// Binary stream runtime: read-byte / write-byte move one raw byte through the
	// BYTE_SCRATCH_ADDR scratch cell via fd_read / fd_write (no quote framing, no
	// newline). Appended before FUNC_USER_BASE like the mod/rem helpers, so no
	// import/FUNC_START index shifts and the component blobs are unaffected.
	static final int FUNC_READ_BYTE = FUNC_P1_FUTURE_AWAIT + 1;

	static final int FUNC_WRITE_BYTE = FUNC_READ_BYTE + 1;

	// String-stream runtime (with-output-to-string / with-input-from-string): a string
	// stream's handle is a GC record, TYPE_STR_OSTREAM or TYPE_STR_ISTREAM, where a WASI
	// fd is an i31. Appended before FUNC_USER_BASE like the mod/rem helpers, so no
	// import/FUNC_START index shifts and the component blobs are unaffected. See
	// WasmStringStreamRuntimeBuilder.
	static final int FUNC_WRITE_STREAM_STR = FUNC_WRITE_BYTE + 1;

	static final int FUNC_MAKE_STR_OSTREAM = FUNC_WRITE_STREAM_STR + 1;

	static final int FUNC_MAKE_STR_ISTREAM = FUNC_MAKE_STR_OSTREAM + 1;

	static final int FUNC_STR_STREAM_CONTENTS = FUNC_MAKE_STR_ISTREAM + 1;

	// Symbol runtime API helpers (WasmSymbolApiRuntimeBuilder), all unary
	// ((ref null eq)) -> (ref null eq): _make_symbol copies "#:" + the string content to
	// a fresh heap symbol, _intern_sym canonicalizes the content range through _intern so
	// the result's offset matches literals in env lookups, _boundp/_symbol_value probe
	// the eval global env mirror (GLOBAL_ENV), _fboundp probes GLOBAL_FENV then the
	// compiled-function registry (_lookup). Appended before FUNC_USER_BASE like the
	// mod/rem helpers, so no import/FUNC_START index shifts and the component blobs are
	// unaffected. Always present; boundp/fboundp/symbol-value force usesEval so the
	// _env_lookup/_lookup bodies they call are real, and intern forces the real _intern
	// body.
	static final int FUNC_MAKE_SYMBOL = FUNC_STR_STREAM_CONTENTS + 1;

	static final int FUNC_INTERN_SYM = FUNC_MAKE_SYMBOL + 1;

	static final int FUNC_BOUNDP = FUNC_INTERN_SYM + 1;

	static final int FUNC_SYMBOL_VALUE = FUNC_BOUNDP + 1;

	static final int FUNC_FBOUNDP = FUNC_SYMBOL_VALUE + 1;

	static final int FUNC_FMAKUNBOUND = FUNC_FBOUNDP + 1;

	// _set_symbol_function(sym, value): the write-side twin of _fmakunbound behind
	// (setf (symbol-function ...)). Appended beside the other symbol-API helpers, before
	// FUNC_USER_BASE.
	static final int FUNC_SET_SYMBOL_FUNCTION = FUNC_FMAKUNBOUND + 1;

	// read-char runtime helper (WasmIoRuntimeBuilder.buildReadCharBody): one byte from
	// stdin, a WASI fd or a string input stream, boxed as a character struct. Appended
	// before FUNC_USER_BASE like the mod/rem helpers, so no import/FUNC_START index
	// shifts and the component blobs are unaffected.
	static final int FUNC_READ_CHAR = FUNC_SET_SYMBOL_FUNCTION + 1;

	// _str_build (off, len) -> (ref null eq): allocates a $str_bytes GC array of
	// length len, copies linear[off..off+len) into it, and returns a TYPE_STRING
	// {id=off, len, data=arr}. Every compiled string/symbol build calls this (it has
	// the same (i32,i32)->ref stack shape the old 2-field struct.new had), so string
	// bytes live on the GC heap. Fixed index just before FUNC_USER_BASE; the component
	// embeds the core opaquely and binds it by export name, so shifting the user/lambda
	// indices below is safe.
	static final int FUNC_STR_BUILD = FUNC_READ_CHAR + 1;

	// _str_lit (off, len) -> (ref null eq): _str_build's result with its characters
	// counted (WasmStringRuntimeBuilder.buildStrLitBody). What _lit_init calls for each
	// literal a function body names: evaluating one there reads the global it filled,
	// and its id, bytes and length never change, so nothing can tell two evaluations
	// apart.
	static final int FUNC_STR_LIT = FUNC_STR_BUILD + 1;

	// _str_fresh (off, len) -> (ref null eq): like _str_build, but stamps a fresh id
	// from the monotonic STRING_ID_CTR counter instead of id=off. Every RUNTIME string
	// build (concatenate/subseq/case/trim, read, gensym/make-symbol, getenv, the
	// capture path, string-stream contents, the host :string boundary) calls this. Its
	// scratch offset is reused across builds (HEAP_PTR is a stack pointer now), so a
	// counter id -- not the reused offset -- is what keeps distinct runtime strings and
	// uninterned symbols eq-distinct. Interned names (literals, _intern'd symbols, t)
	// keep calling _str_build (id=stable offset). Same (i32,i32)->ref shape.
	static final int FUNC_STR_FRESH = FUNC_STR_LIT + 1;

	// _str_to_mem (str, ptr) -> i32 (TYPE_STR_TO_MEM): copies a string's GC byte array
	// into linear[ptr..) and returns its length. See the type comment.
	static final int FUNC_STR_TO_MEM = FUNC_STR_FRESH + 1;

	// _write_str_gc (str, from, to, esc) -> () (TYPE_WRITE_STR_GC): prints bytes
	// [from, to) of a string value straight from its GC array; esc = 1 frames the range
	// in quotes and escapes the embedded " / \. See the type comment.
	static final int FUNC_WRITE_STR_GC = FUNC_STR_TO_MEM + 1;

	// _sym_esc_gc (str, from, to, _unused) -> (): prints bytes [from, to) of
	// a BARE SYMBOL NAME, |...|-framed with every embedded | / \ doubled when CLHS
	// 22.1.3.3 says the bare spelling would not read back as itself (the empty name, a
	// non-constituent byte, or an ASCII a-z byte -- see buildSymEscGcBody's Javadoc),
	// verbatim otherwise. Reuses TYPE_WRITE_STR_GC's ((ref null eq),i32,i32,i32)->()
	// shape (the fourth param is unused, kept only so no new type entry is needed);
	// called from _print_val's bare-symbol arm in place of the old unconditional
	// _write_str_gc(str, 0, len, esc=0) call. Never called from _princ_val -- princ
	// never escapes (CLHS 22.1.3.3, *print-escape* false).
	static final int FUNC_SYM_ESC_GC = FUNC_WRITE_STR_GC + 1;

	// _charvec_to_str (v) -> (ref null eq): normalizes a mutable character vector (the
	// general array shape holding TYPE_CHAR elements, marked by meta offset i31 == 1)
	// into the equivalent quote-framed runtime string (built via _str_fresh); any other
	// value passes through unchanged. Called by the string consumers (char, subseq,
	// string=/-equal, case/trim/concat, write-string, read-from-string, intern,
	// make-symbol) and at the entry of _equal/_hash/_print_val/_princ_val so a character
	// vector behaves as a string everywhere. Each TYPE_CHAR code point is written as its
	// UTF-8 encoding (1-4 bytes) so the WASM string byte model can carry the full Unicode
	// range without truncation; consumers that treat the byte array as an ASCII character
	// index (char/schar/length/subseq) walk the UTF-8 through _str_char_count /
	// _str_char_at. Reuses the unary TYPE_CALLABLE_BASE + 0 signature, so no new type
	// entry. The SHAPE half is _charvec_p's (below): this function renders, and asks that
	// one whether there is anything to render.
	static final int FUNC_CHARVEC_TO_STR = FUNC_SYM_ESC_GC + 1;

	// _charvec_p (v) -> i32: 1 when v is a mutable character vector, else 0 -- the shape
	// half of _charvec_to_str, split out so a PREDICATE need not render. Constant time:
	// the eight ref.tests down to the meta-offset marker (i31 == 1) and nothing else, no
	// allocation, no element walk. `stringp` is the whole reason it exists (its TYPE_CELL
	// arm used to answer by rendering the vector and throwing the string away, so
	// (stringp s) was O(length s) on every call), and _charvec_to_str calls it too, so
	// the marker invariant has exactly one owner. Reuses the ((ref null eq)) -> i32
	// signature (TYPE_RAT_GET), so no new type entry.
	static final int FUNC_CHARVEC_P = FUNC_CHARVEC_TO_STR + 1;

	// _str_char_count (str) -> i32: the number of Unicode characters in a
	// UTF-8-encoded string (its content walk minus the surrounding quotes, counting one
	// per lead byte -- byte with `(b & 0xC0) != 0x80`). The character-based length of
	// TYPE_STRING; every WasmLengthCompiler string arm reads through it. Reuses the
	// ((ref null eq)) -> i32 signature (TYPE_RAT_GET), so no new type entry.
	static final int FUNC_STR_CHAR_COUNT = FUNC_CHARVEC_P + 1;

	// _str_char_at (str, i) -> i32: the i-th character's Unicode code point in a
	// UTF-8-encoded string, from a byte walk that skips continuation bytes and decodes
	// the 1-4 byte sequence at the matched position. The character indexed accessor
	// every `char` / `schar` lowering calls (the caller boxes the returned i32 as a
	// TYPE_CHAR struct). Reuses the ((ref null eq), i32) -> i32 signature
	// (TYPE_STR_TO_MEM), so no new type entry.
	static final int FUNC_STR_CHAR_AT = FUNC_STR_CHAR_COUNT + 1;

	// _str_char_byte_offset (str, i) -> i32: the byte offset within the string's data
	// array where the i-th character's UTF-8 sequence starts. If i is greater than or
	// equal to the character count, returns len - 1 (the position of the closing quote)
	// so a subseq end walk lands on the string terminator. The compile-time subseq
	// helper reads it twice (for start and end) to translate character indices to byte
	// ranges. Reuses the ((ref null eq), i32) -> i32 signature (TYPE_STR_TO_MEM), so no
	// new type entry.
	static final int FUNC_STR_CHAR_BYTE_OFFSET = FUNC_STR_CHAR_AT + 1;

	// _char_upcase (cp) -> cp: binary-search a compressed (from, to, delta) range table
	// backed by Character.toUpperCase(int) and return the folded code point, or cp
	// unchanged when no range covers it. Every (char-upcase ch) call routes through it
	// (the caller boxes the returned i32 as a TYPE_CHAR struct). Reuses (i32) -> i32
	// (TYPE_LOOKUP), so no new type entry.
	static final int FUNC_CHAR_UPCASE = FUNC_STR_CHAR_BYTE_OFFSET + 1;

	// _char_downcase (cp) -> cp: the same shape as FUNC_CHAR_UPCASE but backed by
	// Character.toLowerCase(int). Every (char-downcase ch) call routes through it.
	static final int FUNC_CHAR_DOWNCASE = FUNC_CHAR_UPCASE + 1;

	// _char_alnum_p (cp) -> 0/1: _char_alpha_p(cp) or _char_digit(cp) >= 0.
	// _string_capitalize finds its word boundaries with it, so the WASM word constituents
	// are the full-Unicode letter-or-digit set the other backends use.
	static final int FUNC_CHAR_ALNUM_P = FUNC_CHAR_DOWNCASE + 1;

	// _char_canon (cp) -> cp: the same fold shape, backed by toLowerCase(toUpperCase(cp))
	// -- the normal form of String.equalsIgnoreCase, which _string_equal compares.
	static final int FUNC_CHAR_CANON = FUNC_CHAR_ALNUM_P + 1;

	// _char_alpha_p (cp) -> 0/1: binary search over a compact (from, len-1) PAIR table
	// backed by Character.isLetter(int); alpha-char-p calls it.
	static final int FUNC_CHAR_ALPHA_P = FUNC_CHAR_CANON + 1;

	// _char_digit (cp) -> weight or -1: the fold search returning -1 on a miss, backed by
	// Character.digit(cp, 36); digit-char-p compares the weight against its radix.
	static final int FUNC_CHAR_DIGIT = FUNC_CHAR_ALPHA_P + 1;

	// The reader's # dispatch helpers (WasmReadRuntimeBuilder): the frontend lexer's
	// dispatch set mirrored into the emitted runtime reader -- character literals,
	// radix integers, bit vectors, #(...)/#nA(...) arrays, #f(/#d( packed floats and
	// #S(...) structure literals, plus the shared token/list walkers they use. Appended
	// before FUNC_VEC_BASE/FUNC_USER_BASE like the mod/rem helpers, so no
	// import/FUNC_START index shifts and the component blobs are unaffected; stubs when
	// the program does not read.
	static final int FUNC_RD_CHARLIT = FUNC_CHAR_DIGIT + 1;

	static final int FUNC_RD_RADIX = FUNC_RD_CHARLIT + 1;

	static final int FUNC_RD_BITS = FUNC_RD_RADIX + 1;

	static final int FUNC_RD_ARRAYN = FUNC_RD_BITS + 1;

	static final int FUNC_RD_PACKED = FUNC_RD_ARRAYN + 1;

	static final int FUNC_RD_STRUCT = FUNC_RD_PACKED + 1;

	static final int FUNC_RD_TOKEN = FUNC_RD_STRUCT + 1;

	static final int FUNC_RD_LEN = FUNC_RD_TOKEN + 1;

	static final int FUNC_RD_LEVEL = FUNC_RD_LEN + 1;

	static final int FUNC_RD_DIMS = FUNC_RD_LEVEL + 1;

	static final int FUNC_RD_FLAT = FUNC_RD_DIMS + 1;

	static final int FUNC_RD_INFER = FUNC_RD_FLAT + 1;

	static final int FUNC_RD_MEMEQ = FUNC_RD_INFER + 1;

	// The boxed-integer (bignum) runtime helpers (always present, appended after the
	// reader block so every constant above keeps its value). An exact integer outside
	// the i31 fixnum range lives in a TYPE_BIGNUM struct {i64}; _int_new normalizes an
	// i64 back into an i31 when it fits (the invariant: an in-range integer is ALWAYS
	// an i31, so ref.eq/eql fast paths stay valid), _int_val widens either integer
	// representation to i64, and _print_i64_no_nl renders an i64's digits.

	// _int_new (i64) -> (ref null eq): i31 when in range, else a TYPE_BIGNUM box.
	static final int FUNC_INT_NEW = FUNC_RD_MEMEQ + 1;

	// _int_val ((ref null eq)) -> i64: i31 sign-extended, or a TYPE_BIGNUM's field.
	static final int FUNC_INT_VAL = FUNC_INT_NEW + 1;

	// _u32_val ((ref null eq)) -> i32: a :u32 argument of a host import, exact or a trap.
	static final int FUNC_U32_VAL = FUNC_INT_VAL + 1;

	// _print_i64_no_nl (i64) -> (): the i64 counterpart of _print_i32_no_nl.
	static final int FUNC_PRINT_I64_NO_NL = FUNC_U32_VAL + 1;

	// The limb (arbitrary-precision) integer runtime (WasmBigIntRuntimeBuilder, always
	// present, appended after the boxed-i64 helpers so every constant above keeps its
	// value). An exact integer outside the signed 64-bit range is a TYPE_BIGINT struct
	// holding a TYPE_LIMBS array (two's-complement little-endian 32-bit limbs). The
	// _limb_* helpers work on raw limb arrays; the _big_* helpers dispatch across all
	// three integer tiers (i31, TYPE_BIGNUM, TYPE_BIGINT) with an i64 fast path first,
	// promoting on overflow and normalizing every result to the narrowest tier.

	// _limb_of ((ref null eq)) -> (ref null eq): any exact integer's limb array.
	static final int FUNC_LIMB_OF = FUNC_PRINT_I64_NO_NL + 1;

	// _limb_new ((ref null eq) arr) -> (ref null eq): canonicalize to the narrowest tier.
	static final int FUNC_LIMB_NEW = FUNC_LIMB_OF + 1;

	// _limb_get ((ref null eq) arr, i32 i) -> i32: limb i, sign-extended past the top.
	static final int FUNC_LIMB_GET = FUNC_LIMB_NEW + 1;

	// _limb_addsub ((ref null eq) a, (ref null eq) b, i32 sub) -> (ref null eq) array.
	static final int FUNC_LIMB_ADDSUB = FUNC_LIMB_GET + 1;

	// _limb_neg ((ref null eq) arr) -> (ref null eq) array: two's-complement negate.
	static final int FUNC_LIMB_NEG = FUNC_LIMB_ADDSUB + 1;

	// _limb_copy ((ref null eq) arr) -> (ref null eq) array: fresh mutable copy.
	static final int FUNC_LIMB_COPY = FUNC_LIMB_NEG + 1;

	// _limb_mul ((ref null eq) a, (ref null eq) b) -> (ref null eq) array.
	static final int FUNC_LIMB_MUL = FUNC_LIMB_COPY + 1;

	// _limb_cmp ((ref null eq) a, (ref null eq) b) -> i32: signed -1/0/1.
	static final int FUNC_LIMB_CMP = FUNC_LIMB_MUL + 1;

	// _limb_shl / _limb_shr ((ref null eq) arr, i32 bits) -> (ref null eq) array.
	static final int FUNC_LIMB_SHL = FUNC_LIMB_CMP + 1;

	static final int FUNC_LIMB_SHR = FUNC_LIMB_SHL + 1;

	// _limb_divrem_mag ((ref null eq) u, (ref null eq) v, i32 which) -> (ref null eq)
	// array: long division on non-negative magnitudes (0 = quotient, 1 = rem).
	static final int FUNC_LIMB_DIVREM_MAG = FUNC_LIMB_SHR + 1;

	// _limb_divmod_small ((ref null eq) arr, i32 d) -> i32 rem: in-place magnitude
	// division by a small positive divisor (the decimal printer's 10^9 chunker).
	static final int FUNC_LIMB_DIVMOD_SMALL = FUNC_LIMB_DIVREM_MAG + 1;

	// _big_add/_big_sub/_big_mul ((ref null eq), (ref null eq)) -> (ref null eq):
	// exact-integer arithmetic across all three tiers; i64 fast path promotes on
	// overflow instead of wrapping.
	static final int FUNC_BIG_ADD = FUNC_LIMB_DIVMOD_SMALL + 1;

	static final int FUNC_BIG_SUB = FUNC_BIG_ADD + 1;

	static final int FUNC_BIG_MUL = FUNC_BIG_SUB + 1;

	// _big_neg ((ref null eq)) -> (ref null eq): exact negation (i64.min promotes).
	static final int FUNC_BIG_NEG = FUNC_BIG_MUL + 1;

	// _big_divrem ((ref null eq) a, (ref null eq) b, i32 which) -> (ref null eq):
	// truncating quotient (0) / remainder (1); traps on a zero divisor.
	static final int FUNC_BIG_DIVREM = FUNC_BIG_NEG + 1;

	// _big_mod ((ref null eq) a, (ref null eq) b) -> (ref null eq): CL mod semantics.
	static final int FUNC_BIG_MOD = FUNC_BIG_DIVREM + 1;

	// _big_cmp ((ref null eq), (ref null eq)) -> i32: -1/0/1 over exact integers.
	static final int FUNC_BIG_CMP = FUNC_BIG_MOD + 1;

	// _big_and/_big_or/_big_xor ((ref null eq), (ref null eq)) -> (ref null eq).
	static final int FUNC_BIG_AND = FUNC_BIG_CMP + 1;

	static final int FUNC_BIG_OR = FUNC_BIG_AND + 1;

	static final int FUNC_BIG_XOR = FUNC_BIG_OR + 1;

	// _big_not ((ref null eq)) -> (ref null eq): lognot.
	static final int FUNC_BIG_NOT = FUNC_BIG_XOR + 1;

	// _big_ash ((ref null eq) x, (ref null eq) count) -> (ref null eq).
	static final int FUNC_BIG_ASH = FUNC_BIG_NOT + 1;

	// _big_intlen ((ref null eq)) -> (ref null eq): integer-length.
	static final int FUNC_BIG_INTLEN = FUNC_BIG_ASH + 1;

	// _big_logbitp ((ref null eq) idx, (ref null eq) n) -> i32.
	static final int FUNC_BIG_LOGBITP = FUNC_BIG_INTLEN + 1;

	// _big_gcd ((ref null eq), (ref null eq)) -> (ref null eq): non-negative gcd.
	static final int FUNC_BIG_GCD = FUNC_BIG_LOGBITP + 1;

	// _big_grow ((ref null eq) acc, i32 radix, i32 digit) -> (ref null eq): the
	// reader's accumulator step acc*radix + digit at any tier.
	static final int FUNC_BIG_GROW = FUNC_BIG_GCD + 1;

	// _big_to_f64 ((ref null eq)) -> f64: float conversion of a limb integer.
	static final int FUNC_BIG_TO_F64 = FUNC_BIG_GROW + 1;

	// _big_print ((ref null eq)) -> (): decimal renderer for a TYPE_BIGINT.
	static final int FUNC_BIG_PRINT = FUNC_BIG_TO_F64 + 1;

	// _big_print_mag ((ref null eq) arr) -> (): recursive magnitude digit renderer.
	static final int FUNC_BIG_PRINT_MAG = FUNC_BIG_PRINT + 1;

	// _big_pad9 (i32) -> (): a zero-padded 9-digit chunk through _write_str.
	static final int FUNC_BIG_PAD9 = FUNC_BIG_PRINT_MAG + 1;

	// _big_eq ((ref null eq), (ref null eq)) -> i32: both-TYPE_BIGINT value equality.
	static final int FUNC_BIG_EQ = FUNC_BIG_PAD9 + 1;

	// _big_hash ((ref null eq)) -> i32: limb fold for _hash.
	static final int FUNC_BIG_HASH = FUNC_BIG_EQ + 1;

	// _big_fdiv ((ref null eq) a, (ref null eq) b, i32 mode) -> (ref null eq): exact
	// integer division -- mode 0 = truncate, 1 = floor, 2 = ceiling, 3 = round (ties
	// to even). The fused form of `(truncate (/ a b))` and friends for exact-integer
	// operands, which never allocates the ratio intermediate.
	static final int FUNC_BIG_FDIV = FUNC_BIG_HASH + 1;

	static final int BIGINT_FUNC_LAST = FUNC_BIG_FDIV;

	// The unboxed-fixnum fusion helpers (WasmFxRuntimeBuilder, always present, appended
	// after the limb runtime so every constant above keeps its value). Inside a fused
	// integer expression tree (WasmIntFusionCompiler) the intermediates stay raw i64;
	// these carry the guarded leaf unbox and the overflow checks, each answering an
	// (i64, i32 flag) pair -- a non-zero flag bails the fast path to its boxed fallback.

	// _fx_val ((ref null eq)) -> (i64, i32 ok): guarded unbox of an i31 / TYPE_BIGNUM.
	static final int FUNC_FX_VAL = FUNC_BIG_FDIV + 1;

	// _fx_add/_fx_sub/_fx_mul (i64, i64) -> (i64, i32 ovf): checked i64 arithmetic.
	static final int FUNC_FX_ADD = FUNC_FX_VAL + 1;

	static final int FUNC_FX_SUB = FUNC_FX_ADD + 1;

	static final int FUNC_FX_MUL = FUNC_FX_SUB + 1;

	// _fx_ash (i64 v, i64 s) -> (i64, i32 ovf): CL ash on the i64 range.
	static final int FUNC_FX_ASH = FUNC_FX_MUL + 1;

	// _fx_mod/_fx_rem (i64, i64) -> i64: CL mod / truncating rem (trap on 0 divisor).
	static final int FUNC_FX_MOD = FUNC_FX_ASH + 1;

	static final int FUNC_FX_REM = FUNC_FX_MOD + 1;

	// _iv_set ((ref null eq) arr, i32 idx, i64 val): the packed integer-vector raw
	// store -- width dispatch and the wrap-to-width truncation in one place, so a fused
	// aset value can stay a raw i64 on the stack.
	static final int FUNC_IV_SET = FUNC_FX_REM + 1;

	// _t_sym () -> eqref: the symbol t, built once (lazily) into a module global and
	// returned on every subsequent call. Every emitTrue site (comparisons, predicates)
	// used to rebuild it through _str_build, which ALLOCATED a fresh $str_bytes per
	// true result -- a loop's termination test allocated on every iteration.
	// The cached instance has the same id (the intern offset of "T") and the
	// same bytes as a per-site build, so eq/eql/print behavior is unchanged.
	static final int FUNC_T_SYM = FUNC_IV_SET + 1;

	/**
	 * The calls {@code WasmPeephole} may drop together with a null test of their value:
	 * {@code _t_sym} -- it lazily builds the {@code t} symbol into its global and answers
	 * it, so it cannot trap, stores nothing another function reads other than that memo
	 * (which every other consumer of the symbol calls for itself), and is never null --
	 * and the two that build a string; and the id tests, whose i32 it may only drop.
	 * Exposed so a test running the pass by hand runs the same pass.
	 * @param importShift how many host imports {@code WasmImportInjector} put in front of
	 * the fixed index space -- the pre-shake module names {@code _t_sym} that far past
	 * {@link #FUNC_T_SYM}, the same way the case-fold owner claims are shifted
	 * @return the predicate over pre-shake function indices
	 */
	public static java.util.function.IntPredicate peepholePureNonNullCalls(int importShift) {
		int[] idTests = WasmBulkRuntimeBuilder.idTests(importShift);
		return f -> f == FUNC_T_SYM + importShift || f == FUNC_STR_BUILD + importShift
				|| f == FUNC_STR_LIT + importShift || Arrays.stream(idTests).anyMatch(test -> test == f);
	}

	/**
	 * The host-import shift of a Preview 1 core module as {@code shakeCore} receives it,
	 * read back off the module for a test that drives the shake passes by hand: every
	 * import beyond the fixed WASI set is a host import, and {@code --no-wasi} keeps the
	 * fixed set's index slots as defined stubs while importing none of them.
	 * @param coreModule the core module with its host imports injected
	 * @param noWasi whether it was compiled with {@code --no-wasi}
	 * @return the number of host imports in front of the fixed index space
	 */
	public static int hostImportShift(byte[] coreModule, boolean noWasi) {
		return am.ik.wasm.WasmSections.importedFunctionCount(coreModule) - (noWasi ? 0 : IMPORT_FUNC_COUNT);
	}

	// _probe_file ((ref null eq) path) -> (ref null eq): the path when it names an
	// existing file, in directory form for a directory, null otherwise. Deliberately NOT
	// part of the _open block above:
	// _open TRAPS on a non-zero path_open errno, which no handler-case can catch, so
	// the probe needs its own body whose errno branch answers nil instead.
	static final int FUNC_PROBE_FILE = FUNC_T_SYM + 1;

	// _fresh_line_stream ((ref null eq) dest) -> (ref null eq): fresh-line for an
	// explicit or redirected (*standard-output*) destination -- nil/t = stdout via the
	// LINE_START tracking, a string stream's record its last byte, an i31 (WASI fd) the
	// descriptor's byte in the module's line table. Answers t when it wrote the newline,
	// nil when it did not. A stub in a module that never calls it.
	static final int FUNC_FRESH_LINE_STREAM = FUNC_PROBE_FILE + 1;

	// _line_mark (i32 fd, i32 mid) -> (): the line table's write, what a character write
	// to a descriptor owes _fresh_line_stream. A stub where nothing calls that.
	static final int FUNC_LINE_MARK = FUNC_FRESH_LINE_STREAM + 1;

	// _peek_char ((ref null eq) stream, eof-error-p, eof-value) -> (ref null eq): the
	// next character LEFT IN PLACE. A string input record is read and its cursor put
	// back; a WASI fd cannot un-read, so the bytes the character was decoded from go back
	// into the fd's byte pushback (PUSHBACK_KEY_ADDR / PUSHBACK_BYTES_ADDR) that every
	// character read takes its bytes from first.
	// Appended before FUNC_USER_BASE like the mod/rem helpers, so no import/FUNC_START
	// index shifts and the component adapter blobs are unaffected.
	static final int FUNC_PEEK_CHAR = FUNC_LINE_MARK + 1;

	// _list_directory ((ref null eq) path) -> (ref null eq): (t . names) for a readable
	// directory, null otherwise -- the ONE directory-listing primitive (everything
	// user-facing is Lisp source over it, LispPreludeLibrary). Opens the path as a
	// directory through path_open and drains fd_readdir's preview1 dirent stream,
	// skipping the "." / ".." entries a preview1 host yields but Files.list and
	// wasi:filesystem's read-directory both omit. The names come back in the host's
	// order; `directory` sorts, so every backend prints the same listing.
	static final int FUNC_LIST_DIRECTORY = FUNC_PEEK_CHAR + 1;

	// _ub_read ((ref null eq) shadow, i64 raw) -> (ref null eq): the boxed read of an
	// unboxed dual-representation local (.kb/wasm-unboxed-locals.md) -- the shadow when
	// it is not the sentinel, else the raw i64 boxed (i31 in range, _int_new outside).
	// It is the SAME code the read used to inline at every occurrence; moving it out of
	// line is what the file's "if call sites ever bloat, re-measure before
	// restructuring" trigger asked for, and the measurement that fired it was a
	// cl-postgres component: 19,392 sites x ~42 bytes = 9.5% of the module. The fused
	// fast path never comes here (it reads the pair raw through a RawLeaf), so the call
	// is paid only by a NON-fused reader, and the out-of-i31 arm was already a call.
	// Appended after the last fixed helper so no index above shifts.
	static final int FUNC_UB_READ = FUNC_LIST_DIRECTORY + 1;

	// _fixed_dec ((ref null eq) value, places, int-digits, plus) -> (ref null eq): the
	// %fixed-decimal primitive behind format's ~F / ~$ (WasmFixedDecimalRuntimeBuilder).
	// Appended after the last fixed helper so no index above shifts.
	static final int FUNC_FIXED_DEC = FUNC_UB_READ + 1;

	// _shortest_dec (f64, i32 places) -> (ref null eq): the
	// %shortest-decimal primitive and its two siblings of an exponent, the same
	// builder's.
	static final int FUNC_SHORTEST_DEC = FUNC_FIXED_DEC + 1;

	// _as_f64 ((ref null eq) value) -> f64: the shared numeric-to-f64 coercion ladder
	// (WasmEmitHelper.buildAsF64Body). It used to be inlined at every site that wants an
	// unboxed operand -- ~80 bytes each, 26 copies and 43% of the code section in a
	// five-line float program. Appended after the last fixed helper so no index above
	// shifts.
	static final int FUNC_AS_F64 = FUNC_SHORTEST_DEC + 1;

	// _arr_get ((ref null eq) header, i32 flat) -> (ref null eq) and
	// _arr_set ((ref null eq) header, i32 flat, (ref null eq) value) -> (ref null eq):
	// the GENERAL-array arm of every element access -- the displacement-chain walk
	// (WasmArrayRuntimeBuilder) plus the buckets array.get/array.set. It used to be
	// inlined by all five accessors (aref rank-1 and rank-n, row-major-aref, %aset,
	// %row-major-aset), ~45 instructions and two never-released temps at each site; the
	// packed float and packed integer arms stay inline on purpose
	// (.kb/packed-integer-vectors.md). Appended after the last fixed helper so no index
	// above shifts.
	static final int FUNC_ARR_GET = FUNC_AS_F64 + 1;

	static final int FUNC_ARR_SET = FUNC_ARR_GET + 1;

	// _seq_len ((ref null eq) value) -> (ref null eq): the generic length dispatch --
	// packed float/int vector, string, general array (fill pointer), hash table, cons
	// walk (WasmLengthCompiler.buildSeqLenBody). It used to be inlined at every length
	// site whose argument's representation is not pinned -- ~300 bytes each, 66 copies
	// and 13.6% of the zlib module. The JVM backend always had the shared form
	// (_length, JvmLengthRuntimeBuilder). Appended after the last fixed helper so no
	// index above shifts.
	static final int FUNC_SEQ_LEN = FUNC_ARR_SET + 1;

	// _ostream_room (stream, i32 n) -> bytes (TYPE_OSTREAM_ROOM): the string OUTPUT
	// stream's byte buffer, grown to hold n more content bytes, which the record's length
	// counts already. Every append -- _write_stream_str, _write_line, fresh-line's
	// newline -- routes through it. Appended after the last fixed helper so no index
	// above shifts.
	static final int FUNC_OSTREAM_ROOM = FUNC_SEQ_LEN + 1;

	// _iv_utf8_str ((ref null eq) v) -> (ref null eq): a packed (unsigned-byte 8) vector
	// decoded into a TYPE_STRING by the prelude's lenient %octets-to-string rule -- one
	// array.copy between the frame quotes when it is valid UTF-8, a native transcode
	// when it is not; anything else answers nil. The native half of that decoder, so no
	// packed vector reaches the per-byte loop. Reuses the
	// unary ((ref null eq)) -> (ref null eq) signature (TYPE_CALLABLE_BASE + 0), so no
	// new type entry; appended after the last fixed helper so no index above shifts.
	static final int FUNC_IV_UTF8_STR = FUNC_OSTREAM_ROOM + 1;

	// _path_dirfd (i32 ptr, i32 len) -> i32: the directory fd a path is opened relative
	// to, and the path that fd is to see (written to PATH_PTR_ADDR / PATH_LEN_ADDR).
	// Every path_* call site goes through it, which is what makes an ABSOLUTE runtime
	// path openable: it walks the preopen table (fd_prestat_get / fd_prestat_dir_name)
	// and picks the LONGEST matching prefix (the SHORTEST for a path with a ".."
	// component, which a relative path is first joined onto an absolutely-named fd 3
	// for). Any other relative path answers fd 3 and itself. Reuses the (i32,i32) -> i32
	// signature (TYPE_INTERN), so no new type
	// entry; appended after the last fixed helper so no index above shifts.
	static final int FUNC_PATH_DIRFD = FUNC_IV_UTF8_STR + 1;

	// _read_packed / _write_packed (seq, stream, start, end) -> value: the bulk binary
	// transfer behind read-sequence / write-sequence over a packed buffer
	// (WasmPackedIoRuntimeBuilder, .kb/binary-sequence-io.md). The 4-parameter callable
	// signature (TYPE_CALLABLE_BASE + 3), so no new type entry; appended after the last
	// fixed helper so no index above shifts.
	static final int FUNC_READ_PACKED = FUNC_PATH_DIRFD + 1;

	static final int FUNC_WRITE_PACKED = FUNC_READ_PACKED + 1;

	// _argv () -> (ref null eq): the program's argument vector as a list of strings,
	// argv0 first -- the host read behind %host-argv, and therefore behind the whole
	// uiop/image command-line family. It scans the buffer args_sizes_get / args_get
	// fill, the pair being APPENDED USER IMPORTS rather than fixed slots
	// (WasmArgvRuntimeBuilder), so the fifteen index-pinned preview1 imports do not
	// grow and no --component adapter export list changes. Reuses the () -> (ref null
	// eq) signature (TYPE_READ_LINE), so no new type entry; appended after the last
	// fixed helper so no index above shifts. A program that reads no arguments gets a
	// nil-answering stub body and imports nothing.
	static final int FUNC_ARGV = FUNC_WRITE_PACKED + 1;

	// _equalp_key (key) -> key: the fold an equalp hash table places its keys by
	// (WasmEqualpKeyRuntimeBuilder). Recursive over a cons, so it is a real function
	// rather than inline code at each gethash/puthash/remhash site. Reuses the
	// ((ref null eq)) -> (ref null eq) signature (TYPE_CALLABLE_BASE + 0), so no new type
	// entry; appended after the last fixed helper so no index above shifts. A program
	// that writes no :test 'equalp gets an identity stub body and calls it nowhere.
	static final int FUNC_EQUALP_KEY = FUNC_ARGV + 1;

	// _file_length (stream) -> integer | nil: the byte length of the file behind a file
	// stream, read from the fd_filestat_get import (WasmIoRuntimeBuilder). Everything
	// that genuinely has no length -- a string stream, a standard stream, a socket, a
	// closed or non-handle designator -- answers nil, which is what CL prescribes for
	// "cannot be determined". Reuses the ((ref null eq)) -> (ref null eq) signature
	// (TYPE_CALLABLE_BASE + 0), so no new type entry; appended after the last fixed
	// helper so no index above shifts.
	static final int FUNC_FILE_LENGTH = FUNC_EQUALP_KEY + 1;

	// _file_position (stream) -> integer | nil: a string stream's character position,
	// or the tracked byte position of a file stream, answered by the injected
	// file_position_get / fd_seek import (WasmIoRuntimeBuilder; none under --no-wasi,
	// where a file stream answers nil). A program that never asks file-position gets a
	// nil stub and the FILE_POSITION operator compiles to the constant
	// (WasmExprCompiler). Reuses the ((ref null eq)) ->
	// (ref null eq) signature (TYPE_CALLABLE_BASE + 0), so no new type entry; appended
	// after the last fixed helper so no index above shifts.
	static final int FUNC_FILE_POSITION = FUNC_FILE_LENGTH + 1;

	// _file_position_set (stream, position) -> t | nil: moves a string input stream's
	// cursor, or repositions a file stream through the injected file_position_set /
	// fd_seek import, answering t on success and nil when the position cannot be set (a
	// standard stream, a non-file, any file stream under --no-wasi). Stubbed like
	// _file_position. Reuses the binary
	// ((ref null eq), (ref null eq)) -> (ref null eq) signature (TYPE_CALLABLE_BASE + 1),
	// so no new type entry; appended after the last fixed helper so no index above
	// shifts.
	static final int FUNC_FILE_POSITION_SET = FUNC_FILE_POSITION + 1;

	// _type_err_int / _type_err_num ((ref null eq) culprit) -> (): the arithmetic
	// runtime's non-number landing (WasmOperandTypes.buildLandingBody). _int_val's
	// non-integer arm calls the first, _as_f64's non-number arm the second; both arms
	// used to be a bare ref.cast whose failure was an UNCATCHABLE host trap
	// (.kb/error-handling.md, "A non-number reaching arithmetic"). In EH mode the body
	// renders "OP: The value <prin1> is not of type T" (the operator from the operator
	// register) and throws it on $lisp-cond, so
	// handler-case catches it and the entry landing pad reports it; outside EH mode the
	// body is a bare `unreachable` -- no tag exists and nothing could catch it -- which
	// keeps the printer family unreachable there. Both reuse the ((ref null eq)) -> ()
	// signature (TYPE_PRINT_VAL), so no new type entry; appended after the last fixed
	// helper so no index above shifts.
	static final int FUNC_TYPE_ERR_INT = FUNC_FILE_POSITION_SET + 1;

	static final int FUNC_TYPE_ERR_NUM = FUNC_TYPE_ERR_INT + 1;

	// _str_char_ref ((ref null eq) s, i32 i) -> i32: the i-th character's code point of
	// a string in EITHER representation -- a mutable character vector reads its ELEMENT
	// (_charvec_p, then _arr_get through the displacement walk, an O(1) read that never
	// renders the vector into a string), anything else decodes through _str_char_at.
	// Every (char s i) / (schar s i) site calls this instead of the old
	// _charvec_to_str + _str_char_at pair, whose render made a scan of a make-string
	// buffer O(n^2) (.kb/string-index-cost.md). Reuses the ((ref null eq), i32) -> i32
	// signature (TYPE_STR_TO_MEM), so no new type entry; appended after the last fixed
	// helper so no index above shifts.
	static final int FUNC_STR_CHAR_REF = FUNC_TYPE_ERR_NUM + 1;

	// _str_to_cv ((ref null eq) str) -> (ref null eq): a fresh mutable string holding the
	// characters of an immutable TYPE_STRING, in STRING FORM -- a cell around the string
	// itself (WasmArrayRuntimeBuilder.emitNewStringFormCell), which the first store makes
	// a character vector of. _subseq_str finishes its immutable-input arm with it so a
	// subseq/copy-seq result carries a writable identity. Reuses the
	// ((ref null eq)) -> (ref null eq) signature (TYPE_CALLABLE_BASE + 0); appended
	// after the last fixed helper so no index above shifts.
	static final int FUNC_STR_TO_CV = FUNC_STR_CHAR_REF + 1;

	// _subseq_str ((ref null eq) seq, start, end) -> (ref null eq): the string/list
	// subseq lane, answering a MUTABLE string for a string input in either
	// representation. A character-vector input copies elements [start, end) directly
	// through _arr_get (never rendering the source, so chained slicing stays linear);
	// an immutable string, or the one a source in string form holds, goes through
	// _subseq and the slice is wrapped by _str_to_cv (a list result passes through).
	// Reuses the three-eq-param callable signature (TYPE_CALLABLE_BASE + 2); appended
	// after the last fixed helper so no index above shifts.
	static final int FUNC_SUBSEQ_STR = FUNC_STR_TO_CV + 1;

	// _to_mut_str ((ref null eq) v) -> (ref null eq): the mutable-result wrap the
	// flipped string PRODUCERS (concatenate 'string, the case family, format nil, the
	// string-stream capture, read-line) finish with -- a TYPE_STRING is wrapped by
	// _str_to_cv as a fresh mutable string in string form; anything else (a
	// character vector already, format t's nil, an eof value) passes through. Called
	// only when Ctx.mutableStringProducers says the program contains a flipped
	// producer (the same MutableStringProducers scan the JVM backend wraps under).
	// Reuses the ((ref null eq)) -> (ref null eq) signature (TYPE_CALLABLE_BASE + 0);
	// appended after the last fixed helper so no index above shifts.
	static final int FUNC_TO_MUT_STR = FUNC_SUBSEQ_STR + 1;

	// _arr_dims ((ref null eq) dims) -> (ref null eq) and
	// _arr_total ((ref null eq) buckets) -> (ref null eq): the make-array DIMENSION parse
	// -- the argument (an integer for the rank-1 shorthand, otherwise a list of sizes of
	// any rank) as a buckets array of i31 sizes, and the product of that array. Every
	// allocating shape parses its dimensions identically, so the two list walks used to
	// be spelled at each of them -- general, general with :fill-pointer/:adjustable,
	// packed float, packed integer and the :displaced-to view, ~200 bytes a site
	// (.kb/array-literals.md). The i31 shorthand stays INLINE at the site (a
	// three-instruction shape and the hot one); only the list arm calls. Both reuse the
	// ((ref null eq)) -> (ref null eq) signature (TYPE_CALLABLE_BASE + 0), so no new type
	// entry; appended after the last fixed helper so no index above shifts.
	static final int FUNC_ARR_DIMS = FUNC_TO_MUT_STR + 1;

	static final int FUNC_ARR_TOTAL = FUNC_ARR_DIMS + 1;

	// _arr_fp ((ref null eq) fp, (ref null eq) buckets) -> (ref null eq): the
	// :fill-pointer argument resolved against the shape -- nil answers null, an integer
	// itself (bounds-checked), anything else the vector size; a rank above 1 traps. The
	// most expensive keyword make-array carries, and the whole ladder used to be spelled
	// at every site that writes :fill-pointer. Reuses the binary
	// ((ref null eq), (ref null eq)) -> (ref null eq) signature (TYPE_CALLABLE_BASE + 1),
	// so no new type entry; appended after the last fixed helper so no index above
	// shifts.
	static final int FUNC_ARR_FP = FUNC_ARR_TOTAL + 1;

	// _arr_check_rank ((ref null eq) arr, i32 given) -> (ref null eq): traps unless
	// arr's actual rank equals given (the compile-time subscript count aref/%aset baked
	// in at the call site) -- 1 for a string or a packed integer vector, else the dims
	// buckets length. Reuses TYPE_BIG_SHIFT, the ((ref null eq), i32) -> (ref null eq)
	// signature _arr_get also reuses, so no new type entry. Called from aref/%aset once
	// the array is evaluated, right before any representation-specific arm reads it;
	// appended after the last fixed helper so no index above shifts.
	static final int FUNC_ARR_CHECK_RANK = FUNC_ARR_FP + 1;

	// _arr_undisplace ((ref null eq) header) -> (ref null eq): copies a DISPLACED view's
	// current contents into a buckets array of its own and drops the displacement,
	// keeping the dims, the fill pointer and the adjustable flag; an ordinary array is
	// returned untouched. vector-push-extend calls it when a full fill-pointered view has
	// to grow, so the growth extends storage of its own rather than the target's -- what
	// SBCL does. Reuses the ((ref null eq)) -> (ref null eq) signature
	// (TYPE_CALLABLE_BASE + 0), so no new type entry; appended after the last fixed
	// helper so no index above shifts.
	static final int FUNC_ARR_UNDISPLACE = FUNC_ARR_CHECK_RANK + 1;

	// _f64_fdiv ((ref null eq) a, (ref null eq) b, i32 mode) -> (ref null eq): the
	// floor/ceiling/round/truncate quotient of a division with a FLOAT operand, computed
	// exactly (a bignum past the i64 range, like every other numeric operator), or a null
	// to decline -- see WasmFloatFdivRuntimeBuilder. Reuses TYPE_BIG_TRIPLE, _big_fdiv's
	// own signature, so no new type entry; appended after the last fixed helper so no
	// index above shifts.
	static final int FUNC_F64_FDIV = FUNC_ARR_UNDISPLACE + 1;

	// _fun_name (i32 funcId) -> (): the closure-value name printer both escape modes
	// call -- find the number's name and write "#<function NAME>", or "#<lambda>" when
	// it has none (see WasmFunctionNames.funNameBody). Reuses the historical
	// TYPE_PRINT_I32
	// ((i32) -> ()), so no new type entry; appended after the last fixed helper so no
	// index above shifts.
	static final int FUNC_FUN_NAME = FUNC_F64_FDIV + 1;

	// Complex-number runtime (WasmComplexRuntimeBuilder, always present): _ccomplex
	// canonicalizes two real parts, _cadd/_csub/_cmul/_cdiv fold real-or-complex
	// operands pairwise through the exact _rat_* helpers (so funnels match real
	// arithmetic), _cneg negates part-wise (signed-zero exact, unlike _csub from
	// zero). All reuse the binary ((ref null eq), (ref null eq)) -> (ref null eq)
	// signature (TYPE_CALLABLE_BASE + 1), _cneg the unary one
	// (TYPE_CALLABLE_BASE + 0), so no new type entries; appended after the last
	// fixed helper so no index above shifts.
	static final int FUNC_C_COMPLEX = FUNC_FUN_NAME + 1;

	static final int FUNC_C_ADD = FUNC_C_COMPLEX + 1;

	static final int FUNC_C_SUB = FUNC_C_ADD + 1;

	static final int FUNC_C_MUL = FUNC_C_SUB + 1;

	static final int FUNC_C_DIV = FUNC_C_MUL + 1;

	static final int FUNC_C_NEG = FUNC_C_DIV + 1;

	// _type_err_real ((ref null eq)) -> (): the landing for a complex reaching an
	// ordering operator (or min/max) -- a REAL operand-type report, a catchable
	// $lisp-cond throw in EH mode (a type-error behind a handler landing pad,
	// WasmOperandTypes.buildLandingBody) and a bare `unreachable` outside it. Reuses
	// TYPE_PRINT_VAL; appended after the last fixed helper so no index above shifts.
	static final int FUNC_TYPE_ERR_REAL = FUNC_C_NEG + 1;

	// _csignum ((ref null eq)) -> (ref null eq): the unit vector of a complex
	// operand (WasmComplexRuntimeBuilder.buildCsignumBody). Reuses the unary
	// (TYPE_CALLABLE_BASE + 0) signature; appended after the last fixed helper so
	// no index above shifts.
	static final int FUNC_C_SIGNUM = FUNC_TYPE_ERR_REAL + 1;

	// _make_directories ((ref null eq) path) -> (ref null eq): the T symbol when the
	// directory exists afterwards, nil when it could not be created
	// (WasmIoRuntimeBuilder.buildMakeDirectoriesBody, over the path_create_directory
	// import). The call-site compiler turns nil into a Lisp error like _open does,
	// because ensure-directories-exist has no "cannot be determined" answer. Reuses
	// the unary (TYPE_CALLABLE_BASE + 0) signature; appended after the last fixed
	// helper so no index above shifts.
	static final int FUNC_MAKE_DIRECTORIES = FUNC_C_SIGNUM + 1;

	// _delete_file ((ref null eq) path) -> (ref null eq): the T symbol when the file
	// or empty directory was removed, nil when there was nothing to remove or the host
	// refused (WasmIoRuntimeBuilder.buildDeleteFileBody, over the path_unlink_file
	// import and the injected path_remove_directory).
	// The "a missing file is a file-error" decision lives in the Lisp delete-file
	// above it, as on the other backends. Same signature and position rule as
	// _make_directories.
	static final int FUNC_DELETE_FILE = FUNC_MAKE_DIRECTORIES + 1;

	// _rename_file ((ref null eq) from, (ref null eq) to) -> (ref null eq): the T
	// symbol when the file was renamed, nil when there was nothing to rename or the
	// host refused (WasmIoRuntimeBuilder.buildRenameFileBody, over the path_rename
	// import). Reuses the binary (TYPE_CALLABLE_BASE + 1) signature; appended after
	// the last fixed helper so no index above shifts.
	static final int FUNC_RENAME_FILE = FUNC_DELETE_FILE + 1;

	// _read_seq_chars (seq, stream, start, end) -> value: the bulk CHARACTER transfer
	// behind read-sequence over a character buffer (WasmCharIoRuntimeBuilder,
	// .kb/character-sequence-io.md). Reuses the 4-parameter callable signature
	// (TYPE_CALLABLE_BASE + 3), so no new type entry; appended after the last fixed
	// helper so no index above shifts. A program with no read-sequence gets a
	// declining stub body, which costs its call sites nothing because it has none.
	static final int FUNC_READ_SEQ_CHARS = FUNC_RENAME_FILE + 1;

	// _car / _cdr ((ref null eq) list) -> (ref null eq): the nil-passing cons field
	// readers (WasmConsRuntimeBuilder). Under --optimize=size every car/cdr site is a
	// call to one of these instead of its own 19-byte inline shape
	// (.kb/cons-access-runtime.md); at the other levels the bodies are unreferenced
	// and the shaker drops them. Reuse the unary callable signature
	// (TYPE_CALLABLE_BASE + 0); appended after the last fixed helper so no index above
	// shifts.
	static final int FUNC_CAR = FUNC_READ_SEQ_CHARS + 1;

	static final int FUNC_CDR = FUNC_CAR + 1;

	// The fdlibm transcendental runtime (WasmFdlibmRuntimeBuilder): one fixed slot per
	// WasmFdlibmRuntimeBuilder.Fn, in ordinal order, so (exp x) is a call to the same
	// algorithm the interpreter and the JVM run as StrictMath (.kb/transcendentals.md).
	// A slot the program never reaches (Ctx.fdlibmUsed, closed over the callees) holds
	// a trapping stub, so the space stays dense without carrying the bytes; the trig
	// reduction's tables ride in a reader-owned blob placed before Pass 2 when a trig
	// name
	// is spelled at all (fdlibmTablesBase). Appended after the last fixed helper so no
	// index above shifts.
	static final int FUNC_FD_BASE = FUNC_CDR + 1;

	static final int FX_FUNC_LAST = FUNC_FD_BASE + WasmFdlibmRuntimeBuilder.FUNC_COUNT - 1;

	// _ihash (key) -> i32: the identity hash an eq/eql table places an aggregate key
	// by, read off (and on first use assigned into) the identity-hash slot the module's
	// conses, cells and instances carry (WasmIdentityHashRuntimeBuilder,
	// .kb/hash-tables.md). Reuses _hash's ((ref null eq)) -> i32 signature
	// (TYPE_RAT_GET), so no new type entry; appended after the last fixed helper so no
	// index above shifts. A module with no identity table carries a constant-0 stub and
	// calls it nowhere.
	static final int FUNC_IHASH = FX_FUNC_LAST + 1;

	// _eql_tail ((ref null eq) a, (ref null eq) b) -> i32: eql -- and eq, the same
	// predicate (.kb/eq-numbers.md) -- for two values already known NOT to be ref.eq
	// (WasmRuntimeBuilder.buildEqlTailBody). Every eq/eql site tests ref.eq inline and
	// calls this on a miss, instead of inlining the value chain. Reuses _equal's
	// signature (TYPE_RAT_CMP), so no new type entry; appended after the last fixed
	// helper so no index above shifts.
	static final int FUNC_EQL_TAIL = FUNC_IHASH + 1;

	// _type_err_list ((ref null eq) culprit) -> (): the landing for a non-list reaching
	// car/cdr (WasmOperandTypes.buildLandingBody over the LIST kind), called by the
	// EH-mode _car/_cdr bodies (WasmConsRuntimeBuilder.buildFieldBody), where the bare
	// ref.cast used to trap. Reuses TYPE_PRINT_VAL; appended after the last fixed helper
	// so no index above shifts, and shaken when nothing checks a cons field.
	static final int FUNC_TYPE_ERR_LIST = FUNC_EQL_TAIL + 1;

	// _idx_chk ((ref null eq) index, (ref null eq) operator id as an i31) ->
	// (ref null eq): the EH-mode subscript check (WasmEmitHelper.buildIndexCheckBody):
	// a fixnum answers itself; anything else goes through _int_val under the operator
	// id, which throws the operator's INTEGER type-error for a non-integer and answers
	// for a wide integer, which is answered too (the access then fails as before).
	// Reuses the binary callable signature (TYPE_CALLABLE_BASE + 1); appended after the
	// last fixed helper so no index above shifts, and shaken when no site checks.
	static final int FUNC_IDX_CHK = FUNC_TYPE_ERR_LIST + 1;

	// _type_err ((ref null eq) culprit, i32 kind code) -> i32: the one landing body the
	// _type_err_* stubs hand their kind to (WasmOperandTypes.buildSharedLandingBody), so
	// a module reaching several landings carries the rendering once. Never returns.
	// Reuses TYPE_STR_TO_MEM; appended after the last fixed helper so no index above
	// shifts, and shaken with the last stub.
	static final int FUNC_TYPE_ERR = FUNC_IDX_CHK + 1;

	// _tilde ((ref null eq) string, i32 mode) -> (ref null eq):
	// mode 0 doubles every ~ -- the format-control a condition stores rendered text as
	// (%text-control, and every condition a dispatcher or operand landing throws) --
	// and mode 1 undoubles every ~~, the inverse (%control-text), what
	// %format-condition's renderer-free arm renders a control with, and in a module with
	// a %datum-text site also the other directives that render renders
	// (WasmStringRuntimeBuilder.buildTildeBody). Reuses TYPE_BIG_SHIFT; appended after
	// the last fixed helper so no index above shifts, and shaken when nothing calls it.
	static final int FUNC_TILDE = FUNC_TYPE_ERR + 1;

	// _idx_in ((ref null eq) subscript, i32 bound) -> i32: an element access's bound
	// check (WasmEmitHelper.buildIndexBoundBody): an i31 subscript in [0, bound)
	// answers itself unboxed; anything else -- a negative one, one at or past the
	// bound, a wide integer -- is out of range: in EH mode the operator's type-error
	// "The value S is not of type (INTEGER 0 (bound))" through _type_err's index arm
	// under the register the caller set, outside it a trap. Reuses TYPE_STR_TO_MEM;
	// appended after the last fixed helper so no index above shifts, and shaken when
	// no site checks a bound.
	static final int FUNC_IDX_IN = FUNC_TILDE + 1;

	// _idx_bound ((ref null eq) array, (ref null eq) subscript) -> (ref null eq): the
	// flat bound check every rank-1 and row-major access makes
	// (WasmArrayRuntimeBuilder.buildIndexBoundBody): the subscript checked against the
	// array's total size whatever its representation (packed float, packed integer,
	// general; a string passes unchecked) through _idx_in, and answered unchanged.
	// Reuses the binary callable signature (TYPE_CALLABLE_BASE + 1); appended after the
	// last fixed helper so no index above shifts, and shaken when no site checks.
	static final int FUNC_IDX_BOUND = FUNC_IDX_IN + 1;

	// _idx_ref ((ref null eq) array, (ref null eq) subscript, (ref null eq) operator id
	// as an i31) -> (ref null eq): an element read's whole subscript check in one call,
	// EH mode only (WasmArrayRuntimeBuilder.buildIndexRefBody): _idx_chk's integer check
	// and _idx_bound's flat bound, answering the subscript. Reuses the ternary callable
	// signature (TYPE_CALLABLE_BASE + 2); appended after the last fixed helper so no
	// index above shifts, and shaken when no site reads through it.
	static final int FUNC_IDX_REF = FUNC_IDX_BOUND + 1;

	// _chr_code ((ref null eq) value, i32 operator id) -> i32: a character comparison's
	// operand, EH mode only (WasmCharCompiler.buildCodeCheckBody): a character answers
	// its code point; anything else is the operator's CHARACTER type-error. One call per
	// operand keeps a site as small as the trapping cast it replaces. Reuses
	// TYPE_STR_TO_MEM; appended after the last fixed helper so no index above shifts,
	// and shaken when no site checks.
	static final int FUNC_CHR_CODE = FUNC_IDX_REF + 1;

	// _type_err_of ((ref null eq) culprit, (ref null eq) type) -> (ref null eq): the
	// landing of an operand that is not of a COMPOUND type the caller builds -- the
	// fill-pointer surface's (AND VECTOR (SATISFIES ARRAY-HAS-FILL-POINTER-P)), a fill
	// pointer's (INTEGER 0 dim) -- under the operator register, EH mode only
	// (WasmOperandTypes.buildCompoundLandingBody). Never returns. Reuses the binary
	// callable signature (TYPE_CALLABLE_BASE + 1); appended after the last fixed helper
	// so no index above shifts, and shaken when nothing lands through it.
	static final int FUNC_TYPE_ERR_OF = FUNC_CHR_CODE + 1;

	// _fp_hdr ((ref null eq) value, (ref null eq) operator id as an i31) -> (ref null
	// eq): the fill-pointer surface's operand check, EH mode only
	// (WasmOperandTypes.buildFillPointerCheckBody): a general vector with a fill pointer
	// answers its header; a non-array is the operator's ARRAY type-error, any other
	// array its (AND VECTOR (SATISFIES ARRAY-HAS-FILL-POINTER-P)) one. Reuses the binary
	// callable signature (TYPE_CALLABLE_BASE + 1); appended after the last fixed helper
	// so no index above shifts, and shaken when no site checks.
	static final int FUNC_FP_HDR = FUNC_TYPE_ERR_OF + 1;

	// _rat_to_f64 ((ref null eq) rational) -> f64: the double nearest an exact rational,
	// ties to even (WasmRatioRuntimeBuilder.buildRatToF64Body) -- _as_f64's ratio arm,
	// which a ratio with components past 2^53 needs: one f64 division rounds them
	// twice. Reuses _big_to_f64's signature (TYPE_BIG_TO_F64); appended after the last
	// fixed helper so no index above shifts, and shaken in a module with no ratio.
	static final int FUNC_RAT_TO_F64 = FUNC_FP_HDR + 1;

	// _div_zero () -> (): the landing of a division by an exact zero -- _rat_new's zero
	// denominator, _big_divrem's and _fx_mod/_fx_rem's zero divisor -- in EH mode with a
	// division operator reachable (divZeroLanding; WasmRuntimeBuilder.buildDivZeroBody):
	// it throws "Division by zero" as a division-by-zero instance (or the instance-less
	// payload where the class is not baked). Never returns; without the landing no site
	// calls it. Reuses _start's
	// signature (TYPE_START); appended after the last fixed helper so no index above
	// shifts, and shaken when nothing divides.
	static final int FUNC_DIV_ZERO = FUNC_RAT_TO_F64 + 1;

	// _subseq_bad (start, end, length, piece) -> value: the landing of every subseq
	// bounds refusal (_subseq, _subseq_str, %subseq-end) in EH mode
	// (WasmStringRuntimeBuilder.buildSubseqBadBody): it throws "SUBSEQ: invalid bounds
	// S, E for KIND of length N" as a type-error naming the refused bound (or the
	// instance-less payload where the class is not baked). Never returns; outside EH mode
	// no site calls it. Appended after the last fixed helper so no index above shifts,
	// and shaken when nothing refuses a range.
	static final int FUNC_SUBSEQ_BAD = FUNC_DIV_ZERO + 1;

	// _ck_bounds (seq, start, end) -> nil: %check-bounds, the one bounds check of every
	// bounded sequence operator (WasmStringRuntimeBuilder.buildCheckBoundsBody): a string
	// or vector against its _seq_len, a list walked as far as the larger bound, a range
	// outside refused through _subseq_bad in EH mode, a bare unreachable outside it.
	// Appended after the last fixed helper so no index above shifts, and shaken when
	// nothing spells a bound.
	static final int FUNC_CK_BOUNDS = FUNC_SUBSEQ_BAD + 1;

	// _rat_add_f64 .. _rat_div_f64 ((ref null eq) a, (ref null eq) b) -> f64: the f64 of
	// the _rat_add .. _rat_div step over two boxed operands -- the step that joins a
	// float site's exact prefix to its f64 fold (.kb/jvm-double-arithmetic.md, "The
	// exact prefix"; WasmRatioRuntimeBuilder.buildRatStepF64Body): a float operand makes
	// it the f64 step itself, two exact ones the conversion of the exact step. One
	// signature (TYPE_RAT_STEP_F64); appended after the last fixed helper so no index
	// above shifts, and shaken when no site has an exact prefix.
	static final int FUNC_RAT_ADD_F64 = FUNC_CK_BOUNDS + 1;

	static final int FUNC_RAT_SUB_F64 = FUNC_RAT_ADD_F64 + 1;

	static final int FUNC_RAT_MUL_F64 = FUNC_RAT_SUB_F64 + 1;

	static final int FUNC_RAT_DIV_F64 = FUNC_RAT_MUL_F64 + 1;

	// _rand_big ((ref null eq) limit) -> (ref null eq): random of a limb-tier limit,
	// drawn uniformly below it (WasmRandomCompiler.buildRandBigBody). Reuses the unary
	// callable signature; appended after the last fixed helper so no index above
	// shifts, and shaken when no random site can meet a limb-tier limit.
	static final int FUNC_RAND_BIG = FUNC_RAT_DIV_F64 + 1;

	// _file_write_date ((ref null eq) path) -> (ref null eq): the universal time the
	// named file was last written, nil when it cannot be told
	// (WasmIoRuntimeBuilder.buildFileWriteDateBody, over the injected path_filestat_get
	// import). Reuses the unary callable signature; appended after the last fixed
	// helper so no index above shifts. A nil stub unless a WASI program names
	// file-write-date, since the real body calls an import only such a program
	// declares.
	static final int FUNC_FILE_WRITE_DATE = FUNC_RAND_BIG + 1;

	// _read_link ((ref null eq) path) -> (ref null eq): the target the symbolic link at
	// the path holds, nil for anything that is no link
	// (WasmIoRuntimeBuilder.buildReadLinkBody, over the injected path_readlink import).
	// Same signature and position rule as _file_write_date, and a nil stub unless a WASI
	// program names %read-link.
	static final int FUNC_READ_LINK = FUNC_FILE_WRITE_DATE + 1;

	// _str_search (seq1, seq2, start1, end1, start2, end2) -> (ref null eq): the
	// %string-search primitive, search over two strings with nothing allocated
	// (WasmStringRuntimeBuilder.buildStrSearchBody, .kb/string-search-runtime.md).
	// Reuses the six-argument callable signature, so no new type entry; appended after
	// the last fixed helper so no index above shifts, and shaken from a program that
	// never searches.
	static final int FUNC_STR_SEARCH = FUNC_READ_LINK + 1;

	// _str_order (a, b) -> (ref null eq): the %string-order primitive, two immutable
	// strings ordered by their bytes with nothing allocated
	// (WasmStringRuntimeBuilder.buildStrOrderBody). Reuses the two-argument callable
	// signature; appended after the last fixed helper so no index above shifts, and
	// shaken from a program that never orders two strings.
	static final int FUNC_STR_ORDER = FUNC_STR_SEARCH + 1;

	// _str_code (string, index) -> (ref null eq): the %string-code primitive, the code
	// of an immutable string's character or -1 outside it, in one call
	// (WasmStringRuntimeBuilder.buildStrCodeBody). Reuses the two-argument callable
	// signature; appended after the last fixed helper so no index above shifts, and
	// shaken from a program with no site of it.
	static final int FUNC_STR_CODE = FUNC_STR_ORDER + 1;

	// The hash-table runtime (WasmHashTableRuntimeBuilder): gethash, puthash, remhash
	// and the structure-sharing copy over a chained table that becomes a trie of hash
	// chains once copied, each keeping the insertion order --
	// WasmHashTableRuntimeBuilder.FUNC_COUNT functions at FUNC_HT_BASE + the builder's
	// offsets. Each reuses a TYPE_CALLABLE_BASE signature, so no type is added; appended
	// after the last fixed helper so no index above shifts, and shaken from a module
	// that makes no table.
	static final int FUNC_HT_BASE = FUNC_STR_CODE + 1;

	// _host_getcwd () -> (ref null eq): the working directory, fd 3's preopen name when
	// the host spells it absolute, else nil (WasmIoRuntimeBuilder.buildHostGetcwdBody,
	// over the fixed fd_prestat_get / fd_prestat_dir_name imports). Reuses _argv's
	// () -> (ref null eq) signature (TYPE_READ_LINE); appended after the last fixed
	// helper so no index above shifts. A nil stub unless a WASI program names
	// %host-getcwd.
	static final int FUNC_HOST_GETCWD = FUNC_HT_BASE + WasmHashTableRuntimeBuilder.FUNC_COUNT;

	// _terminal_p ((ref null eq) fd) -> (ref null eq): T when the process standard stream
	// fd is a terminal (WasmIoRuntimeBuilder.buildTerminalPBody, over the injected
	// fd_fdstat_get import). Reuses the unary callable signature; appended after the last
	// fixed helper so no index above shifts. A nil stub unless a WASI program names
	// %terminal-p.
	static final int FUNC_TERMINAL_P = FUNC_HOST_GETCWD + 1;

	// _sleep_ms ((ref null eq) ms) -> (ref null eq): Preview 1's %sleep-ms, a wait in
	// the injected poll_oneoff on a monotonic-clock subscription
	// (WasmIoRuntimeBuilder.buildSleepMsBody). Reuses the unary callable signature;
	// appended after the last fixed helper so no index above shifts. A nil stub unless
	// a Preview 1 sleep was compiled.
	static final int FUNC_SLEEP_MS = FUNC_TERMINAL_P + 1;

	// _file_stat ((ref null eq) path, follow) -> (ref null eq): what the host's stat or
	// lstat says of a path, the list (type size modified accessed nil), or the fixnum of
	// why it cannot (WasmIoRuntimeBuilder.buildFileStatBody, over the injected
	// path_filestat_get file-write-date rides too). Reuses the two-argument callable
	// signature; appended after the last fixed helper so no index above shifts, and
	// shaken from a program that never names %file-stat. The fixnum 1 (nothing there)
	// on a --no-wasi module, which has no files.
	static final int FUNC_FILE_STAT = FUNC_SLEEP_MS + 1;

	// _file_set_times ((ref null eq) path, follow, accessed, modified) -> (ref null eq):
	// gives a path its times of last access and of last writing, the fixnum 0 or why
	// not (WasmIoRuntimeBuilder.buildFileSetTimesBody, over the injected
	// path_filestat_set_times). Reuses the four-argument callable signature; same
	// position and shaking rule as _file_stat.
	static final int FUNC_FILE_SET_TIMES = FUNC_FILE_STAT + 1;

	// _make_link ((ref null eq) target, path) -> (ref null eq): a symbolic link made at
	// the path holding the target as given, T or nil (WasmIoRuntimeBuilder.
	// buildMakeLinkBody, over the injected path_symlink). Reuses the two-argument
	// callable signature; same position and shaking rule as _file_stat. Nil on a
	// --no-wasi module, which has no files.
	static final int FUNC_MAKE_LINK = FUNC_FILE_SET_TIMES + 1;

	// _make_hard_link ((ref null eq) target, path) -> (ref null eq): a hard link made at
	// the path to what the target names, the fixnum 0 or the errno of why not
	// (WasmIoRuntimeBuilder.buildMakeHardLinkBody, over the injected path_link). Reuses
	// the two-argument callable signature; same position and shaking rule as _file_stat.
	// The fixnum 44 (nothing there) on a --no-wasi module, which has no files.
	static final int FUNC_MAKE_HARD_LINK = FUNC_MAKE_LINK + 1;

	// _fd_read (fd, iov, cnt, nread) -> errno: fd_read, but the standard input served out
	// of one buffer a host read fills (WasmStdinBufferRuntimeBuilder); every runtime
	// reader of a descriptor calls it. fd_read's own signature (TYPE_FD_WRITE); appended
	// after the last fixed helper so no index above shifts, and shaken from a program
	// that reads nothing.
	static final int FUNC_FD_READ_BUFFERED = FUNC_MAKE_HARD_LINK + 1;

	// The bulk primitives (WasmBulkRuntimeBuilder): _str_split, _str_join and _sort_keys,
	// the wasm halves of %string-split, %string-join and %sort-by-keys, and _str_cat,
	// what a chain of %string-concat compiles to (WasmStringConcatCompiler), and
	// _vec_of and _vec_put, what a vector call compiles to (WasmArrayCompiler), and
	// _list_to_vec, the wasm half of %seq-list-to-vector --
	// WasmBulkRuntimeBuilder.FUNC_COUNT functions at FUNC_BULK_BASE + the builder's
	// offsets. Each reuses a TYPE_CALLABLE_BASE signature, so no type is added; appended
	// after the last fixed helper so no index above shifts, and shaken from a module
	// with no site of them.
	static final int FUNC_BULK_BASE = FUNC_FD_READ_BUFFERED + 1;

	// _nthcdr_step ((ref null eq) list) -> (ref null eq): one step of an nthcdr whose
	// count is a literal, in EH mode (WasmNthcdrCompiler): _cdr's body, its type-error
	// NTHCDR's. Reuses the unary callable signature; appended after the last fixed
	// helper so no index above shifts, and shaken when no site steps.
	static final int FUNC_NTHCDR_STEP = FUNC_BULK_BASE + WasmBulkRuntimeBuilder.FUNC_COUNT;

	// _nthcdr ((ref null eq) count, (ref null eq) list) -> (ref null eq): the walk of an
	// nthcdr by any other count (WasmNthcdrCompiler), its check included. Reuses the
	// binary callable signature; appended after the last fixed helper so no index above
	// shifts, and shaken when no site calls it.
	static final int FUNC_NTHCDR = FUNC_NTHCDR_STEP + 1;

	// _schub_g of the table printer (FUNC_DEC_G): the one runtime slot the window
	// printer has no use for, appended after the last fixed helper so no index above
	// shifts; the window printer emits an unreachable body there and the tree shaker
	// drops it.
	static final int FUNC_DEC_G = FUNC_NTHCDR + 1;

	/**
	 * The fixed function index of an fdlibm function.
	 * @param fn the function
	 * @return its index
	 */
	static int fdlibmFunc(WasmFdlibmRuntimeBuilder.Fn fn) {
		return FUNC_FD_BASE + fn.ordinal();
	}

	/**
	 * The fixed type index of an fdlibm function's signature.
	 * @param fn the function
	 * @return its type index
	 */
	static int fdlibmType(WasmFdlibmRuntimeBuilder.Fn fn) {
		if (fn.result == WasmFdlibmRuntimeBuilder.Ty.I) {
			return fn.params.length == 1 ? TYPE_FD_REM : TYPE_INTERN;
		}
		return switch (fn.params.length) {
			case 1 -> TYPE_FD_UNARY;
			case 2 -> TYPE_FD_BINARY;
			default -> TYPE_FD_KERNEL;
		};
	}

	// The vec: SIMD block (_v_new/_v_get/_v_set + the twelve v128 kernels), emitted ONLY
	// under --simd. Fixed indices relative to FX_FUNC_LAST, so every constant
	// above keeps its value; the user defuns below shift by
	// WasmVecSimdRuntimeBuilder.FUNC_COUNT when the block is present. Read the base
	// through userFuncBase(), never FUNC_USER_BASE.
	static final int FUNC_VEC_BASE = FUNC_DEC_G + 1;

	// User defuns start after the dispatch functions, the plist helper, the two
	// hash-table runtime helpers, the two mod/rem helpers, the gensym helper, the
	// p1-future-await helper, the two binary stream helpers, the four string-stream
	// helpers, the five symbol-API helpers, the read-char helper, the four string
	// GC helpers (_str_build, _str_fresh, _str_to_mem, _write_str_gc), the
	// character-vector normalizer (_charvec_to_str), the three UTF-8 walking helpers
	// (_str_char_count, _str_char_at, _str_char_byte_offset), the six character-class
	// helpers (_char_upcase, _char_downcase, _char_alnum_p, _char_canon, _char_alpha_p,
	// _char_digit), the thirteen reader # dispatch
	// helpers, the three bignum helpers (_int_new, _int_val, _print_i64_no_nl), the
	// limb bigint runtime (_limb_* / _big_*, WasmBigIntRuntimeBuilder) and the
	// unboxed-fixnum fusion helpers (_fx_*, WasmFxRuntimeBuilder), the fdlibm
	// runtime, the identity-hash helper (_ihash), the eq/eql tail (_eql_tail) and the
	// non-list landing (_type_err_list), the subscript check (_idx_chk) and the shared
	// landing body (_type_err), the text-control helper (_tilde) and the bound check
	// (_idx_in, _idx_bound, _idx_ref), the character check (_chr_code), the compound
	// landing (_type_err_of), the fill-pointer check (_fp_hdr), the ratio-to-double
	// conversion (_rat_to_f64), the division-by-zero landing (_div_zero), the subseq
	// bounds landing (_subseq_bad), the bounds check (_ck_bounds), the four exact
	// prefix steps (_rat_add_f64 .. _rat_div_f64), the limb-tier random draw
	// (_rand_big), the path stat (_file_write_date), the link read (_read_link), the
	// hash-table runtime (_ht_*), the working directory (_host_getcwd), the terminal
	// probe (_terminal_p), the wait (_sleep_ms), a path's stat and its times' writer
	// (_file_stat, _file_set_times), the bulk primitives (_str_split, _str_join,
	// _sort_keys, _str_cat) and nthcdr's step and walk (_nthcdr_step, _nthcdr)
	// -- plus,
	// under --simd, the vec: SIMD block, and the conditional helpers (the _arity_* /
	// _undefined_function / _unbound_variable / _lit_stage / _funcref chain and the
	// complex block). Use userFuncBase(), which adds those offsets.
	static final int FUNC_USER_BASE = FUNC_DEC_G + 1;

	// Type indices
	static final int TYPE_FD_WRITE = 0;

	static final int TYPE_START = 1;

	static final int TYPE_PRINT_I32 = 2; // also for _print_i32_no_nl

	static final int TYPE_CONS = 3; // in rec group

	static final int TYPE_STRING = 4; // in rec group

	/**
	 * TYPE_STRING's field for the hash of its bytes: what {@code _hash} folded them to
	 * the first time the string keyed a table or was asked its {@code %string-hash}, 0
	 * until then (and for the rare string whose bytes fold to 0, which is folded again).
	 * One number for both: a module with a {@code %string-hash} site folds to
	 * {@code String.hashCode()}'s ({@link WasmStringRuntimeBuilder#emitStringHash}). The
	 * bytes of a TYPE_STRING never change, so the field cannot go stale; it costs no heap
	 * on an engine that rounds an object to 16 bytes
	 * ({@code .kb/wasm-gc-object-size.md}).
	 */
	static final int STRING_HASH_FIELD = 6;

	// in rec group - {(mut ref null eq) value, (mut (ref null TYPE_HASH_BUCKETS))
	// storage, (mut (ref null TYPE_CONS)) meta}: the two vector fields
	// (CELL_STORAGE_FIELD) behind the value.
	static final int TYPE_CELL = 5;

	/**
	 * {@code TYPE_CELL}'s field holding a vector's storage. It and
	 * {@link #CELL_META_FIELD} hold what the header of a general array of rank 1 with
	 * storage of its own holds -- the buckets array in its data slot, as long as its one
	 * dimension says, and its {@code (fillPointer . (adjustable . offset))} cons -- and
	 * null, both, in any other cell: a displaced view's, another rank's, a string's in
	 * string form, a hash table's, a closure's box. An element access at the speed levels
	 * reads the storage behind one cast of the array and takes the storage's own length
	 * as the bound ({@link WasmArrayCompiler#emitSimpleVectorAccess}), and a length reads
	 * the fill pointer off the meta cons ({@link WasmLengthCompiler}), so the fields must
	 * never name what the header no longer does: a site that makes an array gives its
	 * cell the fields ({@link WasmBulkRuntimeBuilder#VEC_OF},
	 * {@link WasmBulkRuntimeBuilder#ARRAY_OF}), and one that replaces an array's
	 * dimensions, its data slot or its header replaces them too. The meta cons itself is
	 * never replaced in a header that stays (a fill pointer is stored into it). Null
	 * fields are always sound: the access then runs as the size level emits it.
	 */
	static final int CELL_STORAGE_FIELD = 1;

	/**
	 * {@code TYPE_CELL}'s field holding a vector's meta cons
	 * ({@link #CELL_STORAGE_FIELD}).
	 */
	static final int CELL_META_FIELD = 2;

	static final int TYPE_CLOSURE = 6; // in rec group - {i32 funcId, (ref null eq) env}

	static final int TYPE_FLOAT = 7; // in rec group - {f64 value}

	// Hash-table bucket array: array (mut (ref null eq)), the storage of a general array
	// too. Each slot of a table holds a bucket alist (a cons chain of (key . value)
	// entries) or null. A subtype of eq, so a bucket array can be stored in a cons/cell
	// field and compared with ref.eq. The last member of the rec group, because the
	// cell's storage field names it and a type may only name one declared before it or
	// beside it.
	static final int TYPE_HASH_BUCKETS = 8;

	static final int TYPE_WRITE_STR = 9; // (i32, i32) -> ()

	static final int TYPE_PRINT_VAL = 10; // ((ref null eq)) -> ()

	static final int TYPE_PRINT_F64 = 11; // (f64) -> ()

	// Callable types: arity N = (ref null eq)^(N+1) -> (ref null eq), at index
	// TYPE_CALLABLE_BASE + N (12..22). Used by the dispatch functions, by user functions
	// (defuns/lambdas) and, as the generic "N+1 eq params -> eq" signature, by most of
	// the runtime helpers below. A dispatcher past MAX_CALLABLE_ARITY gets its signature
	// APPENDED after the last conditional type block instead (extraCallableTypeBase), so
	// no index here moves.
	static final int TYPE_CALLABLE_BASE = 12;

	// TYPE_READ_LINE: () -> (ref null eq)
	static final int TYPE_READ_LINE = TYPE_CALLABLE_BASE + MAX_CALLABLE_ARITY + 1; // 22

	// type index for _lookup: (i32) -> (i32); also used by the fd_close import
	static final int TYPE_LOOKUP = TYPE_READ_LINE + 1; // 23

	// type index for _env_lookup: (i32, (ref null eq)) -> (ref null eq)
	static final int TYPE_ENV_LOOKUP = TYPE_LOOKUP + 1; // 24

	// type index for _intern: (i32, i32) -> (i32)
	static final int TYPE_INTERN = TYPE_ENV_LOOKUP + 1; // 25

	// type index for path_open: (i32,i32,i32,i32,i32,i64,i64,i32,i32) -> (i32)
	static final int TYPE_PATH_OPEN = TYPE_ENV_LOOKUP + 2; // 26

	// Ratio struct {(ref null eq) numerator, (ref null eq) denominator, i32 tag}, always
	// normalized (coprime, denominator > 1, sign on the numerator); both components are
	// exact integers in their narrowest tier (i31, TYPE_BIGNUM or TYPE_BIGINT), so a
	// ratio is exact at any magnitude. A rational whose denominator reduces to one is
	// the integer itself instead. The tag is always 0 and carries nothing: it keeps the
	// shape apart from TYPE_FARRAY's {eqref, eqref}, which wasm-GC would otherwise
	// canonicalize into the same type (WasmRatioRuntimeBuilder.emitNewRatio).
	static final int TYPE_RATIO = TYPE_PATH_OPEN + 1; // 27

	// (i32, i32) -> (ref null eq): named for the i32-component _rat_new that first had
	// it; _gensym, the string builders and the other helpers listed at the function
	// section reuse it, and the ratio runtime no longer does.
	static final int TYPE_RAT_NEW = TYPE_RATIO + 1; // 28

	// ((ref null eq)) -> (i32): named for the i32-component _rat_num/_rat_den that first
	// had it; _hash, _ihash and the other helpers listed at the function section reuse
	// it, and the ratio runtime no longer does.
	static final int TYPE_RAT_GET = TYPE_RAT_NEW + 1; // 29

	// type index for _rat_cmp: ((ref null eq), (ref null eq)) -> (i32)
	static final int TYPE_RAT_CMP = TYPE_RAT_GET + 1; // 30

	// (i32) -> (ref null eq): the runtime reader's _rd_radix, _rd_arrayn and _rd_packed
	static final int TYPE_RD_RADIX = TYPE_RAT_CMP + 1; // 31

	// type index for _open: ((ref null eq) path, i32 mode) -> (ref null eq)
	static final int TYPE_OPEN = TYPE_RD_RADIX + 1; // 32

	// clock_time_get (i32 clock_id, i64 precision, i32 result_ptr) -> i32 errno
	static final int TYPE_CLOCK_TIME_GET = TYPE_OPEN + 1; // 33

	// Character struct {i32 code}: the runtime representation of a character, distinct
	// from
	// an i31 integer so characterp and the accessors can dispatch on it via ref.test.
	static final int TYPE_CHAR = TYPE_CLOCK_TIME_GET + 1; // 34

	// Degenerate-future struct {mut i32 kind, mut (ref null eq) value}: the
	// non-asyncMode runtime representation of a future, distinct from every other value
	// so futurep and _p1_future_await dispatch on it via ref.test. Its only producer,
	// %async-run, runs the body to completion and wraps the value as kind 2 (settled);
	// the kind field stays so the struct's shape cannot structurally canonicalize into
	// the one-field TYPE_CELL (ref.test could no longer tell them apart).
	static final int TYPE_P1_FUTURE = TYPE_CHAR + 1; // 36

	// String byte array: array (mut i8) -- the GC-managed byte storage for a
	// TYPE_STRING's `data` field (field 2). A bare array comptype (implicitly sub
	// final), so it is a subtype of eq and stores in the (ref null eq) data field;
	// readers ref.cast it before array.get_u / array.len. Appended right after
	// TYPE_P1_FUTURE so the export/import wrapper type indices shift by one (see
	// wrapperTypeIndex / importTypeIndex, both TYPE_WRITE_STR_GC + 1 based).
	static final int TYPE_STR_BYTES = TYPE_P1_FUTURE + 1; // 37

	// _str_to_mem ((ref null eq) str, i32 ptr) -> i32: copies a string's $str_bytes
	// array (with its surrounding quotes) into linear[ptr..) and returns the byte
	// count. The array->linear bridge for the paths that still need a linear pointer
	// (WASI iovecs for write-line/open, the reader input scratch, the host :string
	// boundary, runtime intern). Appended after TYPE_STR_BYTES.
	static final int TYPE_STR_TO_MEM = TYPE_STR_BYTES + 1; // 38

	// _write_str_gc ((ref null eq) str, i32 from, i32 to) -> (): writes bytes
	// [from, to) of a string's $str_bytes array to the current print sink -- appended
	// directly to the capture buffer when capture mode is on (no linear staging, so it
	// never aliases the capture buffer), else staged into heap scratch and handed to
	// _write_str for stdout. The print path for string values now that their bytes live
	// on the GC heap. Appended after TYPE_STR_TO_MEM.
	static final int TYPE_WRITE_STR_GC = TYPE_STR_TO_MEM + 1; // 39

	// Packed float-array data storage: array (mut f64). A bare array comptype (implicitly
	// sub final), so a subtype of eq -- it stores in TYPE_FARRAY's (ref null eq) data
	// field and readers ref.cast it before array.get / array.len. The unboxed f64 storage
	// of a packed float array. Appended after TYPE_WRITE_STR_GC.
	static final int TYPE_F64ARR = TYPE_WRITE_STR_GC + 1; // 40

	// Packed float array: struct {(ref null eq) dims, (ref null eq) data} -- a rank-n
	// packed float array as a distinct first-class type (disjoint from TYPE_CELL, so
	// arrayp/print/length discriminate it with a plain ref.test). `dims` is a
	// TYPE_HASH_BUCKETS of i31 dimension sizes (as for a general array), `data` a
	// TYPE_F64ARR (double-float) or TYPE_F32ARR (single-float) of the row-major elements
	// -- the SAME struct serves both widths, distinguished by ref.test-ing the data field
	// (see WasmArrayCompiler; mirrors the JVM `double[]`/`float[]` inline dispatch). No
	// fill pointer / adjustable / displacement (a packed array is a pure compute buffer).
	// Appended after TYPE_F64ARR; the export/import wrapper type indices below shift past
	// it and TYPE_F32ARR.
	static final int TYPE_FARRAY = TYPE_F64ARR + 1; // 41

	// Packed single-float array data storage: array (mut f32). A bare array comptype
	// (implicitly sub final), a subtype of eq -- it stores in TYPE_FARRAY's (ref null eq)
	// data field alongside TYPE_F64ARR and readers pick the width with ref.test $f32arr
	// before array.get / array.set. The unboxed f32 storage of a single-float packed
	// array (#f(...) / make-array :element-type 'single-float). Reads widen f32->f64,
	// writes narrow f64->f32; scalars stay f64 (no single-float scalar type). Appended
	// after TYPE_FARRAY (last type of the DEFAULT module).
	static final int TYPE_F32ARR = TYPE_FARRAY + 1; // 42

	// --- the reader # dispatch signatures (always present) ------------------------
	//
	// Three plain function signatures for the WasmReadRuntimeBuilder # dispatch
	// helpers, appended after TYPE_F32ARR (the conditional --simd/async/instance blocks
	// shift past them, like everything after the fixed types).

	// _rd_dims ((ref null eq) rows, i32 rank) -> (ref null eq) dims buckets
	static final int TYPE_RD_DIMS = TYPE_F32ARR + 1; // 43

	// _rd_flat ((ref null eq) items, i32 depth, (ref null eq) dims, (ref null eq) out,
	// i32 idx) -> i32 next idx
	static final int TYPE_RD_FLAT = TYPE_RD_DIMS + 1; // 44

	// _rd_token () -> i32 start offset (the token's end is the read cursor)
	static final int TYPE_RD_TOKEN = TYPE_RD_FLAT + 1; // 45

	// _rd_memeq (i32 a, i32 b, i32 len) -> i32 (byte-range equality)
	static final int TYPE_RD_MEMEQ = TYPE_RD_TOKEN + 1; // 46

	// How many type entries the reader block appends.
	static final int READER_TYPE_COUNT = 4;

	static final int READER_TYPE_LAST = TYPE_RD_MEMEQ;

	// --- the bignum block (always present) ----------------------------------------
	//
	// The boxed exact-integer type and its helper signatures, appended after the
	// reader signatures (the conditional --simd/async/instance blocks shift past
	// them). See the FUNC_INT_NEW comment for the representation invariant.

	// TYPE_BIGNUM: struct {i64 value} -- an exact integer OUTSIDE the i31 fixnum
	// range. The only {i64} struct in the module, so ref.test can discriminate it.
	// _int_new never boxes an in-range value, so two equal integers are only ever
	// both-i31 (ref.eq works) or both-boxed (compared by field).
	static final int TYPE_BIGNUM = TYPE_RD_MEMEQ + 1; // 47

	// _int_new (i64) -> (ref null eq)
	static final int TYPE_INT_NEW = TYPE_BIGNUM + 1; // 48

	// _int_val ((ref null eq)) -> i64
	static final int TYPE_INT_VAL = TYPE_INT_NEW + 1; // 49

	// _print_i64_no_nl (i64) -> ()
	static final int TYPE_PRINT_I64 = TYPE_INT_VAL + 1; // 50

	static final int BIGNUM_TYPE_LAST = TYPE_PRINT_I64;

	// --- the limb bigint block (always present) -----------------------------------
	//
	// The third exact-integer tier: an integer outside the signed 64-bit range is a
	// TYPE_BIGINT struct holding a TYPE_LIMBS array of two's-complement little-endian
	// 32-bit limbs, canonicalized to the minimal length (>= 3 limbs; anything shorter
	// normalizes down through _int_new). The two types share one rec group -- the
	// struct's field is typed (ref null $limbs), a recursive intra-group reference no
	// other type in the module can structurally canonicalize with, so ref.test
	// discriminates TYPE_BIGINT from every other value.

	// TYPE_LIMBS: array (mut i32) -- limb storage.
	static final int TYPE_LIMBS = BIGNUM_TYPE_LAST + 1; // 51

	// TYPE_BIGINT: struct {(ref null $limbs) limbs}.
	static final int TYPE_BIGINT = TYPE_LIMBS + 1; // 52

	// _limb_shl/_limb_shr ((ref null eq), i32) -> (ref null eq)
	static final int TYPE_BIG_SHIFT = TYPE_BIGINT + 1; // 53

	// _limb_addsub/_limb_divrem_mag/_big_divrem ((ref null eq), (ref null eq), i32) ->
	// (ref null eq)
	static final int TYPE_BIG_TRIPLE = TYPE_BIG_SHIFT + 1; // 54

	// _big_grow ((ref null eq), i32, i32) -> (ref null eq)
	static final int TYPE_BIG_GROW = TYPE_BIG_TRIPLE + 1; // 55

	// _big_to_f64 ((ref null eq)) -> f64
	static final int TYPE_BIG_TO_F64 = TYPE_BIG_GROW + 1; // 56

	static final int BIGINT_TYPE_LAST = TYPE_BIG_TO_F64;

	// TYPE_COMPLEX: struct {i32 tag, (ref null eq) re, (ref null eq) im} -- a
	// complex number with two real-part fields (an integer, ratio or float each,
	// never a nested complex; see WasmComplexRuntimeBuilder). The tag (always 0)
	// is structural ballast, not data: the bare two-eqref shape is TYPE_FARRAY's
	// twin, and wasmtime canonicalizes structurally identical types together, so
	// ref.test could not tell a complex from a packed array without it. Own rec
	// group on top, following the ratio/bignum precedent.
	static final int TYPE_COMPLEX = BIGINT_TYPE_LAST + 1; // 57

	static final int COMPLEX_TYPE_LAST = TYPE_COMPLEX;

	// --- the unboxed-fixnum fusion helper signatures (always present) --------------
	//
	// The _fx_* helpers of WasmFxRuntimeBuilder (integer expression-tree fusion). The
	// checked shapes return an (i64, i32 flag) pair -- multi-value results, so they
	// need their own entries.

	// _fx_val ((ref null eq)) -> (i64, i32)
	static final int TYPE_FX_VAL = COMPLEX_TYPE_LAST + 1; // 58

	// _fx_add/_fx_sub/_fx_mul/_fx_ash (i64, i64) -> (i64, i32)
	static final int TYPE_FX_BIN = TYPE_FX_VAL + 1; // 59

	// _fx_mod/_fx_rem (i64, i64) -> i64
	static final int TYPE_FX_DIV = TYPE_FX_BIN + 1; // 60

	static final int FX_TYPE_LAST = TYPE_FX_DIV;

	// --- the packed integer-vector types (always present) -------------------------
	//
	// A rank-1 (unsigned-byte 8|16|32) vector is the BARE
	// (array (mut i8|i16|i32)) value itself -- no struct wrapper and no dims (rank-1
	// only; array.len is the length). Elements store masked to the width and read back
	// unsigned (array.get_u; the i32 width widens with i64.extend_i32_u), which is what
	// keeps the SHA-256 working buffers unboxed. The three share ONE rec group, which
	// keeps them structurally distinct from TYPE_LIMBS (also an array (mut i32)) and
	// from every other bare array under wasm-GC's structural canonicalization, so
	// ref.test discriminates the width directly.

	// array (mut i8) -- an (unsigned-byte 8) vector.
	static final int TYPE_I8ARR = FX_TYPE_LAST + 1; // 61

	// array (mut i16) -- an (unsigned-byte 16) vector.
	static final int TYPE_I16ARR = TYPE_I8ARR + 1; // 62

	// array (mut i32) -- an (unsigned-byte 32) vector.
	static final int TYPE_I32ARR = TYPE_I16ARR + 1; // 63

	// _iv_set ((ref null eq), i32, i64) -> (): the packed integer-vector raw store.
	static final int TYPE_IV_SET = TYPE_I32ARR + 1; // 64

	// _t_sym () -> eqref: the cached-t helper's signature.
	static final int TYPE_T_SYM = TYPE_IV_SET + 1; // 65

	// fd_readdir(fd, buf, buf_len, cookie, retptr) -> errno:
	// (i32, i32, i32, i64, i32) -> i32. Appended after the last fixed type rather than
	// slotted next to TYPE_PATH_OPEN so every type index above keeps its value; the
	// conditional --simd / async / instance blocks follow it through IARR_TYPE_LAST.
	static final int TYPE_FD_READDIR = TYPE_T_SYM + 1; // 66

	// _ub_read ((ref null eq) shadow, i64 raw) -> (ref null eq): the unboxed-local
	// boxed-read helper's signature. Appended after the last fixed type, like
	// TYPE_FD_READDIR above, so every type index keeps its value.
	static final int TYPE_UB_READ = TYPE_FD_READDIR + 1; // 67

	// _arr_set ((ref null eq) header, i32 flat, (ref null eq) value) -> (ref null eq):
	// the shared general-array store's signature. _arr_get reuses TYPE_BIG_SHIFT, which
	// is already ((ref null eq), i32) -> (ref null eq). Appended after the last fixed
	// type, like the two above, so every type index keeps its value.
	static final int TYPE_ARR_SET = TYPE_UB_READ + 1; // 68

	// path_rename(old_fd, old_ptr, old_len, new_fd, new_ptr, new_len) -> errno:
	// (i32 x 6) -> i32. The create/unlink imports reuse the (i32, i32, i32) -> i32
	// TYPE_RD_MEMEQ, but nothing in the module has this six-i32 shape. Appended
	// after the last fixed type, like the three above, so every type index keeps
	// its value; the conditional --simd / async / instance blocks follow it through
	// IARR_TYPE_LAST.
	static final int TYPE_PATH_RENAME = TYPE_ARR_SET + 1; // 69

	static final int IARR_TYPE_LAST = TYPE_PATH_RENAME;

	// The shortest-decimal runtime's types. Unconditional, like the
	// printer itself; the tree shaker removes what a program does not reach.
	// TYPE_DEC_SCALE / TYPE_DEC carry the shape of whichever printer the level picks:
	// (i64, i32, i32) -> i64 and (i64, i64, i32) -> (i64, i32) for the window printer's
	// _dec_scale / _dec, (i64, i64) -> i64 and (i64, i64, i64) -> i64 for the table
	// printer's _schub_umulhi / _schub_rop.
	static final int TYPE_DEC_SCALE = IARR_TYPE_LAST + 1;

	static final int TYPE_DEC = TYPE_DEC_SCALE + 1;

	static final int TYPE_F64_DEC = TYPE_DEC + 1; // (f64) -> (i64, i32)

	static final int TYPE_F32_DEC = TYPE_F64_DEC + 1; // (f32) -> (i64, i32)

	static final int TYPE_DEC_FMT = TYPE_F32_DEC + 1; // (f64, i64, i32, i32) -> i32

	static final int TYPE_F64_TEXT = TYPE_DEC_FMT + 1; // (f64) -> (ref null eq)

	static final int TYPE_F32_TEXT = TYPE_F64_TEXT + 1; // (f32) -> (ref null eq)

	static final int TYPE_SHORTEST_DEC = TYPE_F32_TEXT + 1; // (f64, i32) -> (ref null eq)

	static final int TYPE_PRINT_F32 = TYPE_SHORTEST_DEC + 1; // (f32) -> ()

	// struct {f32}: the transient box a packed single-float array element prints
	// through, so the generic printer can spell it at its f32 width. No Lisp value
	// holds one outside the array printer's buckets.
	static final int TYPE_F32BOX = TYPE_PRINT_F32 + 1;

	// The fdlibm runtime's own four signatures (WasmFdlibmRuntimeBuilder), appended after
	// the shortest-decimal block so no fixed type index above moves; the fifth is
	// TYPE_INTERN's.
	static final int TYPE_FD_UNARY = TYPE_F32BOX + 1; // (f64) -> f64

	static final int TYPE_FD_BINARY = TYPE_FD_UNARY + 1; // (f64, f64) -> f64

	static final int TYPE_FD_KERNEL = TYPE_FD_BINARY + 1; // (f64, f64, i32) -> f64

	static final int TYPE_FD_REM = TYPE_FD_KERNEL + 1; // (f64) -> i32

	// The exact prefix steps' signature (FUNC_RAT_ADD_F64 ..), appended after the
	// fdlibm block so no fixed type index above moves.
	static final int TYPE_RAT_STEP_F64 = TYPE_FD_REM + 1; // ((ref null eq), (ref null
															// eq)) -> f64

	// The handles of the string streams (WasmStringStreamRuntimeBuilder), appended after
	// the exact prefix steps' signature so no fixed type index above moves. One type a
	// direction, so that a module that opens none of a direction loses its arms to the
	// type-test fold; each shape is its own (the bytes of the input one are immutable).

	// struct {(ref null $str_bytes) bytes, (mut i32) cursor}
	static final int TYPE_STR_ISTREAM = TYPE_RAT_STEP_F64 + 1;

	// struct {(mut (ref null $str_bytes)) buffer, (mut i32) length}
	static final int TYPE_STR_OSTREAM = TYPE_STR_ISTREAM + 1;

	// _ostream_room ((ref null $ostream), i32) -> (ref null $str_bytes)
	static final int TYPE_OSTREAM_ROOM = TYPE_STR_OSTREAM + 1;

	// _obj_in (WasmBulkRuntimeBuilder), a value against a run of layout records.
	static final int TYPE_RUN_TEST = TYPE_OSTREAM_ROOM + 1; // ((ref null eq), i32, i32)
															// -> i32

	// TYPE_DEC_G: _schub_g (i32 k) -> (i64 g1, i64 g0), the table printer's one slot
	// with no window twin
	static final int TYPE_DEC_G = TYPE_RUN_TEST + 1;

	static final int SCHUB_TYPE_LAST = TYPE_DEC_G;

	// --- the --simd block (see WasmVecSimdRuntimeBuilder) -------------------------
	//
	// Four types, emitted ONLY under --simd, appended after the packed integer-vector
	// types and before the export/import wrapper signatures (which shift past them via
	// fixedTypeCount()). Declaring an (array (mut v128)) at all requires the SIMD
	// proposal, so the default module keeps validating on a runtime that has it turned
	// off -- which is exactly the dead-flag guard WasmLispCompilerIntegrationTest runs.

	// array (mut v128) -- the lane-group storage of a packed float array under --simd.
	// A bare array comptype (implicitly sub final), so a subtype of eq. array.new_default
	// zeroes every lane, which is what lets the kernels drop their scalar tails.
	static final int TYPE_V128ARR = SCHUB_TYPE_LAST + 1;

	// struct {i32 count, i32 kind, (ref null eq) groups} -- the --simd replacement for
	// the
	// TYPE_F64ARR/TYPE_F32ARR data of a TYPE_FARRAY, stored in the SAME (ref null eq)
	// data
	// field. `count` is the logical element count, `kind` the width tag (0 =
	// double-float,
	// 1 = single-float) that replaces `ref.test $f32arr` now both widths share one
	// TYPE_V128ARR, and `groups` holds ceil(count / lanes) + 1 groups -- the trailing one
	// a
	// zero sentinel so matvec's shuffle window can always read one group past its last.
	static final int TYPE_VBLOCK = SCHUB_TYPE_LAST + 2;

	// _v_get ((ref null eq) vblock, i32 index) -> f64
	static final int TYPE_V_GET = SCHUB_TYPE_LAST + 3;

	// _v_set ((ref null eq) vblock, i32 index, f64 value) -> f64 (the value AS STORED)
	static final int TYPE_V_SET = SCHUB_TYPE_LAST + 4;

	// How many type entries the --simd block appends.
	static final int SIMD_TYPE_COUNT = 4;

	// --- the async block (asyncMode only; see WasmAsyncEmit) ----------------------
	//
	// Three struct types in ONE rec group (the first two are structurally identical,
	// and rec-group membership is what keeps them distinct under wasm-GC's structural
	// type canonicalization): TYPE_FUTURE {mut i32 state, mut value, mut waiters,
	// mut extras} at asyncTypeBase(), TYPE_ASYNC_FRAME {mut i32 state, mut spill,
	// mut future, mut env, mut owner} right after it, then TYPE_WASI_STREAM -- plus the
	// callback function type (i32 event, i32 waitable, i32 code) -> i32 packed code
	// used by _sched_dispatch and the serve callback export _async_cb. Appended before
	// the export/import wrapper signatures (which shift past them via
	// fixedTypeCount()).
	static final int ASYNC_TYPE_COUNT = 4;

	// --- the P1 stream struct (usesP1Streams only) --------------------------------
	//
	// TYPE_P1_STREAM {mut i32 eof, mut readFn, mut closeFn} at p1StreamTypeBase(), in its
	// OWN rec group: the degenerate tier's first-class stream value, structurally the
	// same three fields as the async block's TYPE_WASI_STREAM (a stream is a read thunk,
	// a close thunk and a drained flag -- nothing about that is WASI). The two never
	// coexist (asyncMode is --component-only), so they share the slot and no other type
	// index moves. The shape collides with nothing else: TYPE_VBLOCK is the only other
	// 3-field struct and its fields are {i32, i32, eqref}, all immutable.

	// --- the instance struct (usesInstances only) ---------------------------------
	//
	// TYPE_INSTANCE = struct {i32 layout address (const), (ref null eq) slots (MUT)},
	// in its OWN rec group, appended after the fixed types, the --simd block and the
	// async block so every TYPE_* constant above keeps its value. `slots` holds a
	// TYPE_HASH_BUCKETS array, one element per layout slot; `layout` points at the
	// linear-memory record WasmInstanceLayouts bakes, which is what makes an instance
	// self-describing to the printer.
	//
	// The shape is 2 fields, BOTH mutable: field 1 because slots are written, field 0
	// because change-class swaps an instance's layout in place. Two other
	// struct types share the {i32, eqref} shape: TYPE_CLOSURE {const i32, const eqref},
	// kept apart by rec-group identity (it is member 3 of the 5-member group), and
	// TYPE_P1_FUTURE {mut i32, mut eqref} -- which a MUTABLE field 0 makes structurally
	// IDENTICAL to this one. The rec group therefore carries a second, never
	// instantiated member: wasm canonicalizes a rec GROUP as a whole, so a 2-member
	// group can never equal the 1-member group TYPE_P1_FUTURE sits in, and ref.test
	// keeps telling an instance from a future. Do NOT "simplify" this to three fields
	// either: {i32, i32, eqref} with an immutable tail would canonicalize equal to
	// TYPE_VBLOCK under --simd and ref.test could no longer tell an instance from a
	// packed-array block.
	static final int INSTANCE_TYPE_COUNT = 2;

	// The exception tag index of the one Lisp condition tag ($lisp-cond), emitted only
	// in EH mode (the program uses handler-case/ignore-errors/unwind-protect). Its
	// payload is a cons (condition-instance . message-string) over TYPE_CONS, and its
	// function type reuses TYPE_PRINT_VAL (((ref null eq)) -> ()), so no type-section
	// entry is added. Tags have their own index space; $lisp-cond is always tag 0.
	static final int TAG_LISP_COND = 0;

	// The block-exit tag a cross-lambda return-from throws/catches, carrying a
	// (block-instance-id . value) cons; its payload type also reuses TYPE_PRINT_VAL, so
	// no
	// type-section entry is added. Emitted (tag 1) only when the program lowers a
	// cross-lambda exit, so a program that does not stays byte-identical to before.
	static final int TAG_BLOCK_EXIT = 1;

	// The empty block type (0x40) for block/try_table instructions without a result.
	static final int BLOCKTYPE_EMPTY = 0x40;

	// Global (wasm global section) index holding the runtime eval top-level environment
	// (an association list of cons(name, value) bindings; ref.null eq when empty).
	static final int GLOBAL_ENV = 0;

	// Global (wasm global section) index holding the runtime eval function namespace
	// (Lisp-2): defuns evaluated at runtime (e.g. from load) are bound here, separate
	// from the variable environment above. (Await results are memoized inside each
	// TYPE_P1_FUTURE struct, so no global cache is needed.)
	static final int GLOBAL_FENV = 1;

	// Memory layout
	static final int PRINT_BUF_OFFSET = 0;

	/**
	 * The address behind a float's text, in front of the iovec: at most 24 characters and
	 * a quote on each side.
	 */
	static final int FLOAT_TEXT_END = PRINT_BUF_OFFSET + 31;

	static final int IOV_OFFSET = 32;

	static final int NWRITTEN_OFFSET = 48;

	static final int OUT_BUF_OFFSET = 64;

	static final int HEAP_PTR_ADDR = 84;

	// FLOOR for the transient _start-prologue allocation that forces the engine to grow
	// its GC heap once, up front (see gcHeapPregrowBytes, the emission site in compile()
	// and .kb/wasm-gc-heap-pregrow.md). 16 MiB dwarfs the live set of a program that
	// loads no library stack at all; the array is garbage immediately, so the cost is a
	// one-time zeroing plus the retained heap capacity, not a live copy on every
	// collection.
	static final int GC_HEAP_PREGROW_BYTES = 16 * 1024 * 1024;

	// CEILING for the same allocation. Growth costs ~1.5 ms per MiB (first-touch page
	// faults on the new semispace), so the headroom a very large program would ask for
	// under the factor below is capped rather than paid in unbounded startup latency;
	// 64 MiB is twice what the largest stack measured here (cl-postgres + rove) needs.
	static final int GC_HEAP_PREGROW_MAX_BYTES = 64 * 1024 * 1024;

	// How much heap headroom one byte of emitted user code is worth. The long-lived
	// environment a library stack leaves behind -- interned symbols, function wrappers,
	// CLOS/defstruct metaobjects, the class and dispatch tables -- scales with the
	// amount of code loaded, and a copying collector needs roughly twice the live set as
	// headroom before it stops collecting every few hundred KB. A fixed 16 MiB covered
	// the biggest stack while that was cl-postgres alone; rove on top of it pushed the
	// live set past what 16 MiB buys, so the size follows the program instead of being
	// guessed once (.kb/wasm-gc-heap-pregrow.md). Measured on that stack: 3.3 MB of
	// emitted defuns still collects at a 26.5 MiB heap and stops at 32 MiB, i.e. ~9x;
	// 16x leaves the same ~2x margin over the live set that the heap-size sweep found
	// the plateau at.
	static final int GC_HEAP_PREGROW_CODE_FACTOR = 16;

	/** The bump heap a program with no static data of its own still gets, in pages. */
	static final int HEAP_HEADROOM_MIN_PAGES = 3;

	// The serve-mode counterpart: its floor. A served component is instantiated MANY
	// times over a process lifetime (wasmtime serve retires an instance after
	// --max-instance-reuse-count requests, 128 by default for a WASIp3 component; Spin
	// uses the same default), so the pre-grow is paid per instance rather than per
	// process and its cost lands on request latency. It is not free: the growth is
	// linear in the size, ~1 ms per MiB on the 51.x engine (mostly first-touch page
	// faults on the new semispace), i.e. 55 ms for 64 MiB. 1 MiB is what a small
	// program wants -- see .kb/wasm-gc-heap-pregrow.md for the sweep and the
	// re-evaluation trigger.
	static final int GC_HEAP_PREGROW_SERVE_BYTES = 1024 * 1024;

	// What a served component's size follows from there, at every level: a framework's
	// start-up runs in the instance's first request and collects its way through tens of
	// megabytes in a heap that starts at the floor, and what the start-up starts from in
	// the module's image is live from the first. The size is the factor times the code
	// past the free part, which a small program (a servlet, a Lisp handler, Clack, a
	// handler loading cl-postgres and cl-who) stays within, so it keeps the floor and its
	// module; the first request of a Spring application wants 16 to 32 MiB
	// (.kb/wasm-gc-heap-pregrow.md, "Why serve is different").
	static final int GC_HEAP_PREGROW_SERVE_CODE_FACTOR = 3;

	static final int GC_HEAP_PREGROW_SERVE_FREE_CODE_BYTES = 512 * 1024;

	// Reader cursor/end (absolute byte offsets) used by the read/load runtime.
	static final int READ_CURSOR_ADDR = 88;

	static final int READ_END_ADDR = 92;

	// Scratch for path_open's output file descriptor (for load).
	static final int READ_FD_ADDR = 96;

	// 0 until _intern's first call, then one more than the symbols it has added at
	// runtime -- symbols parsed or built at runtime but absent from the compile-time
	// table (e.g. lambda parameters in loaded files), each given a stable offset across
	// occurrences. _intern derives its hash table's size from it; the per-call heap
	// resets read a change in it as "this call may have advanced the heap for good".
	static final int RT_INTERN_COUNT_ADDR = 100;

	// Capture mode for the string runtime: while CAPTURE_FLAG is non-zero, _write_str
	// appends bytes at CAPTURE_CUR (a heap cursor) instead of writing to stdout.
	static final int CAPTURE_FLAG_ADDR = 104;

	static final int CAPTURE_CUR_ADDR = 108;

	// Scratch for path_open's output file descriptor (for open).
	static final int OPEN_FD_ADDR = 112;

	// Tracks whether stdout is at the start of a line (0 = at line start, 1 = mid-line),
	// updated by _write_str on every stdout write so fresh-line (~&) can decide whether
	// to
	// emit a newline. Zero-initialized linear memory means we start at a line start.
	static final int LINE_START_ADDR = 116;

	// Scratch (8 bytes) where random_get writes its entropy bytes (Preview 1: the host's
	// wasi_snapshot_preview1 random_get; component: the adapter's wasi:random-backed
	// one).
	static final int RANDOM_SCRATCH_ADDR = 120;

	// Scratch (8 bytes) where clock_time_get writes the current time in nanoseconds.
	static final int TIME_SCRATCH_ADDR = 128;

	// read-line's missing-newline-p, left by a _read_line built to record it
	// (WasmRuntimeBuilder.buildReadLineBody) and read by %read-line-pair straight after
	// the call. It shares the time scratch: nothing between that call and that read can
	// run a time built-in, and the module is single-threaded, so the cell is never live
	// for both at once -- the 252 bytes below DATA_BASE_OFFSET hold no free word.
	static final int READ_LINE_END_ADDR = TIME_SCRATCH_ADDR;

	// The two words environ_sizes_get / args_sizes_get answer into: how many strings the
	// host has and the bytes they take (WasmHostStrings, which stages the strings
	// themselves above HEAP_PTR).
	static final int ENV_COUNT_ADDR = 136;

	static final int ENV_BUFSIZE_ADDR = 140;

	// gensym counter word (zero-initialized linear memory, so the first symbol is
	// "#:g1").
	static final int GENSYM_CTR_ADDR = 144;

	// One-byte scratch cell moved through fd_read / fd_write by the read-byte /
	// write-byte runtime helpers (below the DATA_BASE_OFFSET=256 headroom, so no
	// interned string bytes are clobbered).
	static final int BYTE_SCRATCH_ADDR = 148;

	// Cell holding the runtime intern hash table's address; seeded by an active data
	// segment at instantiation to the reservation above the program's actual static
	// data (see RT_INTERN_MIN_BASE), moved to the heap when the table grows.
	static final int RT_INTERN_BASE_ADDR = 152;

	// Monotonic counter cell handing out the id (field 0) of every RUNTIME-built string
	// and uninterned symbol via _str_fresh. Zero-initialized and counting DOWN, so
	// runtime ids run from 0xFFFFFFFF and never meet an interned name's id, which is
	// its offset in linear memory -- the pool _intern advances HEAP_PTR into at run time
	// included -- and never repeat even though the bump scratch offset they were
	// assembled at is reused (HEAP_PTR is a stack pointer -- see FUNC_STR_FRESH).
	// No data segment.
	static final int STRING_ID_CTR_ADDR = 156;

	// Per-call snapshot cells for the --component canonical string ABI:
	// the appended cabi_realloc saves HEAP_PTR + the runtime intern count on its first
	// call of an export invocation (ACTIVE flag), and the cabi_post_* post-return
	// restores HEAP_PTR when the intern count is unchanged (interned tokens are permanent
	// heap copies that must survive -- same guard as the serve adapter's per-request
	// reset). Zero-initialized memory means "no mark active"; no data segment needed.
	static final int CABI_MARK_ACTIVE_ADDR = 160;

	static final int CABI_MARK_HEAP_ADDR = 164;

	static final int CABI_MARK_INTERN_ADDR = 168;

	// High-water mark of the interned-symbol byte pool: the HEAP_PTR value just after
	// _intern's last PERMANENT advance. Only written when the host arena API is emitted
	// (a memory-exporting non-component module), so every other module's _intern body is
	// byte-identical to before. Zero-initialized memory means "nothing
	// permanent above heapBase yet", which is exactly what __ronto_alloc_reset's
	// max(mark, high-water) pop wants. In a component it is the floor a wrapper's pop
	// stops at instead: the memory module's "async" allocator raises it past an answer
	// the host lowered while a wrapper waited (WasmComponentBuilder.ASYNC_REALLOC), and
	// a wait leaving no such answer pending takes it down
	// (WasmComponentImportCompiler.countsAnswersPending).
	static final int RT_INTERN_HEAP_ADDR = 172;

	// Doorbell scratch of the callback-task runtime (asyncMode with a callback-lifted
	// export): the standing doorbell reads of EVERY task share one 8-byte cell (the
	// payload is discarded -- overlapping host writes are harmless), and doorbell
	// writes read a throwaway u64 element out of a second one. Both 8-aligned, below
	// the DATA_BASE_OFFSET=256 headroom.
	static final int DB_READ_SCRATCH_ADDR = 176;

	static final int DB_WRITE_SCRATCH_ADDR = 184;

	// The reader's block-comment nesting depth (the inline whitespace skipper uses no
	// locals, so #| ... |# nesting counts through this cell instead).
	static final int RD_DEPTH_ADDR = 192;

	// How the reader's last read-from-string parse ended -- 0 with a datum, bit 0 set
	// when the text ran out before a datum was complete (or held none), 2 at a ')' that
	// closed nothing (WasmReadRuntimeBuilder.emitMarkEof / the _read_expr ')' arm). It
	// SHARES the block-comment depth cell: a comment that closes leaves the cell at 0,
	// one the text ends inside of overwrites it with the end-of-file 1, and after either
	// failure the cursor sits at the end, so no later comment is entered to overwrite
	// the record. Reset by every read-from-string setup and by _load.
	static final int READ_FAIL_ADDR = RD_DEPTH_ADDR;

	// Monotonic counter cell minting the dynamic block-instance id of the cross-lambda
	// non-local-exit machinery ({@code %nlx-tag}, see WasmNlxCompiler): each catch
	// activation gets the next integer as an i31 value, so throw/catch matching is
	// VALUE equality on i31 (ref.eq of equal i31s is true by spec), never GC-struct
	// identity. Zero-initialized memory starts the ids at 1.
	static final int NLX_ID_CTR_ADDR = 196;

	// The BYTE pushback of a WASI file descriptor (WasmUtf8StreamDecoder): bytes read
	// off it that the stream has not consumed yet, which every character read takes
	// first. Two writers: peek-char parks the bytes the character it answers was decoded
	// from, and a character decode parks the byte that interrupted a malformed UTF-8
	// sequence (it starts the next character). PUSHBACK_KEY_ADDR holds
	// (fd + 1) << 3 | count (0 = empty, so the zero-initialized memory starts out
	// drained), PUSHBACK_BYTES_ADDR the 1..4 bytes, the front in the low byte. One
	// descriptor at a time: keying on the fd keeps one stream's bytes from being read
	// by another, and a push for another fd replaces them. String input streams never
	// use it -- their record carries a cursor.
	static final int PUSHBACK_KEY_ADDR = 200;

	static final int PUSHBACK_BYTES_ADDR = 204;

	// Scratch word where fd_readdir reports how many bytes it wrote into the listing
	// buffer (%list-directory). Still below the DATA_BASE_OFFSET=256 headroom, so no
	// interned string bytes are clobbered.
	static final int READDIR_USED_ADDR = 208;

	// _path_dirfd's second out-cell, the length of the path it resolved (212..215, the
	// word left free between READDIR_USED_ADDR and the 8-aligned RANDOM_STATE_ADDR); the
	// pointer is PATH_PTR_ADDR.
	static final int PATH_LEN_ADDR = 212;

	// The PRNG's 64-bit state cell (8-aligned at 216..223, still below the
	// DATA_BASE_OFFSET=256 headroom). EVERY build reads and writes it: `random` is a
	// SplitMix64 step over this cell inlined at the call site (WasmRandomCompiler), not
	// a host call, on Preview 1 / --component / --no-wasi alike (.kb/random.md).
	// Zero-initialized memory is a valid SplitMix64 seed -- the step adds the
	// golden-ratio gamma before mixing, so state 0 is no weaker than any other -- so no
	// data segment seeds it. A module with a host to ask replaces the zero with eight
	// bytes of random_get entropy on its FIRST draw (RANDOM_SEEDED_ADDR below); a
	// --no-wasi module has no host, so every instance of it walks the SAME sequence
	// unless the exported __ronto_seed_random hook is called (deliberate; see
	// .kb/wasm-export-no-wasi.md).
	static final int RANDOM_STATE_ADDR = 216;

	// The --no-wasi module's ONE clock: nanoseconds since the Unix epoch, handed over by
	// the exported __ronto_set_time hook (8-aligned at 224..231, still below the
	// DATA_BASE_OFFSET=256 headroom). Zero -- the state of untouched linear memory -- is
	// the UNSET sentinel, so no data segment seeds it, and the three clock built-ins
	// SIGNAL over that state instead of reporting the 1970 it literally names: a host
	// that never called the hook has handed over no time, and inventing one is what the
	// --no-wasi stub rule forbids. A host that did call it hands over its own real time,
	// which is not an invention at all -- see .kb/wasm-export-no-wasi.md. Only a
	// --no-wasi module reads this cell; every other build calls the clock_time_get
	// import, whose slot here stays the trapping backstop.
	static final int HOST_TIME_ADDR = 224;

	// The --reentrant park-block allocator's two cells (240/244, still below the
	// DATA_BASE_OFFSET=256 headroom): the head of the free list of park blocks (0 =
	// empty, which untouched memory already says), and the park FLOOR -- the bump-heap
	// top just after the newest carve, which every arena pop of a reentrant module
	// clamps to so no pop can hand a live park block's bytes out again. See
	// WasmExportRuntimeBuilder.buildParkAllocBody.
	static final int PARK_FREE_ADDR = 240;

	static final int PARK_FLOOR_ADDR = 244;

	// _path_dirfd's out-cell for the pointer of the path the fd it answers is to see
	// (its length is PATH_LEN_ADDR). Usually a suffix of the staged path -- the staged
	// pointer itself for a relative one, past the preopen's name for an absolute one --
	// but a relative path with a ".." component may be JOINED onto fd 3's name in fresh
	// scratch, which is why the answer is a pointer and a length rather than a skip.
	static final int PATH_PTR_ADDR = 248;

	// "The PRNG has been seeded" flag (252..255, the last word below the
	// DATA_BASE_OFFSET=256 headroom): zero-initialized memory means "not yet", so the
	// first `random` draw of an instance that HAS a host draws eight bytes from
	// random_get into RANDOM_STATE_ADDR and sets this, and no later draw pays a host
	// call. A --no-wasi module without --host-random emits no seeding at all -- it has
	// no host to ask -- and never reads this cell.
	static final int RANDOM_SEEDED_ADDR = 252;

	// Socket scratch cell in page 4 (0x40000), between the rontolisp data/heap (pages
	// 0-3) and the adapter scratch (page 5+). sock.tcp-connect / tcp-listen /
	// tcp-accept write the preview1-style socket fd (>= 200, serviced by the sockets
	// adapter's fd_read/fd_write/fd_close branches) through this out-pointer; the
	// compiler boxes it as an i31 integer -- the stream handle. Component mode only.
	// (The address is historical: the cells below it held the deleted 0.2 fetch
	// adapter's scratch.)
	static final int SOCK_FD_ADDR = 0x40018;

	// Minimum base address of the runtime intern hash table (_intern's index over the
	// compile-time rows and the symbols first seen at runtime). The actual base is
	// computed per program -- max(this, 16-aligned end of the static string segment)
	// -- and seeded into the RT_INTERN_BASE_ADDR cell at instantiation, so the table
	// can never start inside the interned-string data (which outgrows a fixed 8192
	// base on large programs; the old fixed base let runtime interning silently
	// corrupt static strings and the eval registry).
	static final int RT_INTERN_MIN_BASE = 8192;

	// The least bytes reserved for the runtime intern table between its base and the
	// heap base (the historical 8192..16384 gap); an interning module reserves its
	// initial hash table instead when that is larger. The bump-allocator heap starts
	// above the reservation.
	static final int RT_INTERN_REGION_SIZE = 8192;

	// The interned-string data segment must start ABOVE every fixed scratch address
	// below, or the host/adapter writes for the environment and the command line
	// (ENV_COUNT_ADDR=136 .. ENV_BUFSIZE_ADDR=143) and
	// the time built-ins (TIME_SCRATCH_ADDR=128 .. 135) would clobber shared string bytes
	// (notably the newline at the old base+9). The highest scratch byte
	// (RANDOM_SEEDED_ADDR=252 .. 255) ends at 255, so 256
	// exactly fits it; the next fixed region (RT_INTERN_BASE=8192) is far above realistic
	// string-segment sizes. Shifting this base does not move any function/import index,
	// so
	// the --component blobs are unaffected (see CLAUDE.md index-stability invariant).
	private static final int DATA_BASE_OFFSET = 256;

	// The --component interned-string data base: page 6, ABOVE every other writer of
	// the component's ONE shared memory -- the core's fixed cells and socket scratch
	// (pages 0-4), the preview1 adapter's scratch cells (page 5, 0x50000..),
	// and the serve memory module's canonical-ABI cell/window at 0x10000. A large
	// program's static data (cl-postgres: ~3 MB) otherwise grows straight across
	// those regions: the segment bytes install at instantiation, so the adapter's
	// zero-initialized flag cells read back interned-string bytes and its first
	// blocking wait dies with "unknown handle index" (the cached waitable-set cell
	// held string data). Preview 1 keeps DATA_BASE_OFFSET and stays byte-identical;
	// under --component the non-serve canonical-ABI allocator no longer has a fixed
	// region at all (mem.wat's cabi_realloc bumps the core's HEAP_PTR cell -- one
	// shared monotonic allocator, see src/wasm-component/mem.wat).
	private static final int COMPONENT_DATA_BASE_OFFSET = 0x60000;

	/**
	 * A defun body over this is cut into pieces ({@link AstOutliner}): the bound of
	 * {@code .kb/wasm-function-body-size.md}. Past it a body costs Cranelift gigabytes to
	 * compile, and its native frame alone can exhaust wasmtime's default 512 KiB stack --
	 * fast-http's {@code parse-header-field-and-value} came out at 748 KB and trapped
	 * with "call stack exhausted" nine frames deep.
	 */
	static final int FUNCTION_BODY_LIMIT_BYTES = 256 * 1024;

	/** What an outlined piece should come in at: the top-level chunk target. */
	private static final int OUTLINE_TARGET_BYTES = 48 * 1024;

	/**
	 * Below this another whole compile is not worth it: the function is one the pass
	 * cannot cut small enough, and it stays over the limit.
	 */
	private static final int OUTLINE_TARGET_FLOOR_BYTES = 16 * 1024;

	/**
	 * An attempt measured a defun body over {@link #FUNCTION_BODY_LIMIT_BYTES}; the next
	 * one cuts it at the AST level. Never escapes {@link #compile(List)}.
	 */
	private static final class FunctionTooLarge extends RuntimeException {

		/** The functions to cut next time, each with the budget to cut it under. */
		private final Map<String, AstOutliner.Budget> budgets;

		private FunctionTooLarge(Map<String, AstOutliner.Budget> budgets) {
			super(null, null, false, false);
			this.budgets = budgets;
		}

	}

	/**
	 * An attempt decided EH mode -- and with it the entry function's uncaught-report
	 * landing pad -- on a program the report pre-scan had judged unable to reach it, so
	 * the expansion ran with signal messages narrowed away and the pad would print an
	 * empty report. The next attempt runs the expansion as the pad requires. Never
	 * escapes {@link #compile(List)}.
	 */
	private static final class UncaughtReportUnforeseen extends RuntimeException {

		private UncaughtReportUnforeseen() {
			super(null, null, false, false);
		}

	}

	/**
	 * The top-level forms a compile is handed, in a holder the compile empties once the
	 * module is generated and nothing reads the forms any more (the optimizer and the
	 * wrapper work on the bytes). A caller that owns the list hands a release that
	 * empties the list in place, so every frame holding the same list lets the forms go;
	 * a caller that keeps the list ({@link #compile(List)}) passes none and keeps its
	 * list. Once released, the forms are gone: only a compile that will not run again may
	 * release them (the attempt loop's retries all happen while generating, before the
	 * release).
	 */
	public static final class ProgramForms {

		private @Nullable List<LispVal> forms;

		private @Nullable Runnable release;

		private ProgramForms(List<LispVal> forms, @Nullable Runnable release) {
			this.forms = forms;
			this.release = release;
		}

		/**
		 * A holder of a list its caller keeps.
		 * @param forms the top-level forms
		 * @return the holder
		 */
		public static ProgramForms of(List<LispVal> forms) {
			return new ProgramForms(forms, null);
		}

		/**
		 * A holder that also empties the caller's list when the compile releases the
		 * forms.
		 * @param forms the top-level forms, mutable
		 * @param release empties {@code forms} in place
		 * @return the holder
		 */
		public static ProgramForms releasable(List<LispVal> forms, Runnable release) {
			return new ProgramForms(forms, release);
		}

		/**
		 * The forms still held, for a backend that takes the list itself instead of this
		 * holder.
		 * @return the top-level forms
		 */
		public List<LispVal> forms() {
			List<LispVal> current = this.forms;
			if (current == null) {
				throw new IllegalStateException("the program's forms were already released");
			}
			return current;
		}

		private void release() {
			this.forms = null;
			Runnable clear = this.release;
			this.release = null;
			if (clear != null) {
				clear.run();
			}
		}

	}

	/**
	 * What the optimizer and the wrapper take from a generated core module: only data
	 * built of bytes, numbers and names, no form of the program.
	 */
	private record Generated(byte[] coreModule, boolean ready, int importShift,
			List<am.ik.wasm.WasmTreeShaker.OwnedDataSegment> caseFoldSegments,
			List<am.ik.wasm.WasmTreeShaker.DroppableDataRange> stringRanges,
			List<am.ik.wasm.WasmTreeShaker.HostCellHook> hostCellHooks, @Nullable Map<Integer, String> funcSizeNames,
			Set<Integer> literalGlobals, int keyedConstantsBase, int keyedConstantsEnd, int mvSpillGlobal,
			java.util.function.@Nullable IntPredicate runtime, @Nullable ValueDispatchers dispatchers,
			Map<Integer, am.ik.wasm.WasmRefTypeFolder.Classifier> classifiers,
			Map<Integer, am.ik.wasm.WasmRefTypeFolder.Search> searches,
			am.ik.wasm.WasmRefTypeFolder.@Nullable Identities identities, int nthcdrStep, int lister, int[] siteBodies,
			java.util.BitSet runOnce, java.util.BitSet sized, List<WasmComponentImportCompiler.Import> componentImports,
			List<ExportPlan> exportPlans, boolean uncaughtReportPad, boolean errorOutputNamed, boolean fileStatNamed) {

		/**
		 * A module that is returned as it is ({@code checks}, {@code rawCoreForTest}).
		 */
		static Generated bytes(byte[] coreModule) {
			return new Generated(coreModule, false, 0, List.of(), List.of(), List.of(), null, Set.of(), 0, 0, -1, null,
					null, Map.of(), Map.of(), null, 0, 0, new int[0], new java.util.BitSet(), new java.util.BitSet(),
					List.of(), List.of(), false, false, false);
		}

	}

	@Override
	public byte[] compile(List<LispVal> program) {
		return compile(ProgramForms.of(program), this.sourceLeavesClUser != null ? this.sourceLeavesClUser
				: am.ik.rontolisp.compiler.CurrentPackageIntern.leavesClUser(program));
	}

	/**
	 * Compiles a program with the front end's answer whether it can run under a package
	 * other than {@code cl-user}.
	 * @param program the forms
	 * @param leavesClUser whether the program can leave {@code cl-user}
	 * @return the module
	 */
	public byte[] compile(List<LispVal> program, boolean leavesClUser) {
		return compile(ProgramForms.of(program), leavesClUser);
	}

	/**
	 * Compiles a program whose forms the holder lets go once the module is generated.
	 * @param program the forms, possibly emptied by the compile
	 * @return the module
	 */
	public byte[] compile(ProgramForms program) {
		return compile(program, this.sourceLeavesClUser != null ? this.sourceLeavesClUser
				: am.ik.rontolisp.compiler.CurrentPackageIntern.leavesClUser(program.forms()));
	}

	/**
	 * Compiles a program whose forms the holder lets go once the module is generated,
	 * with the front end's answer whether it can run under a package other than
	 * {@code cl-user}.
	 * @param program the forms, possibly emptied by the compile
	 * @param leavesClUser whether the program can leave {@code cl-user}
	 * @return the module
	 */
	public byte[] compile(ProgramForms program, boolean leavesClUser) {
		// The JVM backend's outlining loop (JvmLispCompiler.compile): a function
		// measured over the limit is cut by the backend-shared AstOutliner and the
		// program compiled again. The map strictly grows -- a name is added, or its
		// target shrinks toward the floor -- so the loop terminates. An attempt's
		// warnings print only when it is the one that ships.
		// The uncaught-report retry flips its flag once, so it adds at most one attempt.
		Map<String, AstOutliner.Budget> outline = new LinkedHashMap<>();
		boolean reportsUncaught = false;
		// The instance tags an attempt built without the scans' having predicted them
		// (InstanceGateRefusal): the set strictly grows too.
		Set<String> unforeseenInstances = new LinkedHashSet<>();
		this.readsUndefined = false;
		Boolean outerLogicalPathnames = LispMacroExpander.LOGICAL_PATHNAMES.get();
		LispMacroExpander.LOGICAL_PATHNAMES
			.set(programUsesSymbol(program.forms(), LispNames.LOGICAL_PATHNAME_P_INTERNAL));
		try {
			return compileLoop(program, outline, reportsUncaught, unforeseenInstances, leavesClUser);
		}
		finally {
			LispMacroExpander.LOGICAL_PATHNAMES.set(outerLogicalPathnames);
		}
	}

	private byte[] compileLoop(ProgramForms program, Map<String, AstOutliner.Budget> outline, boolean reportsUncaught,
			Set<String> unforeseenInstances, boolean leavesClUser) {
		while (true) {
			CompileWarnings.startAttempt();
			try {
				Generated generated = compileProgram(program, outline, reportsUncaught, unforeseenInstances,
						leavesClUser);
				byte[] bytes = finishModule(generated);
				CompileWarnings.flushAttempt();
				return bytes;
			}
			catch (FunctionTooLarge signal) {
				CompileWarnings.discardAttempt();
				outline.putAll(signal.budgets);
				CompileProgress
					.detail(() -> "functions too large for a module: again, " + outline.keySet() + " in parts");
			}
			catch (UncaughtReportUnforeseen signal) {
				CompileWarnings.discardAttempt();
				reportsUncaught = true;
			}
			catch (RuntimeException | Error ex) {
				String unforeseen = InstanceGateRefusal.tagOf(ex);
				if (unforeseen != null && unforeseenInstances.add(unforeseen)) {
					CompileWarnings.discardAttempt();
					if (Boolean.getBoolean("rontolisp.debug.gate")) {
						System.err.println("[gate] underpredicted=[instances] unresolved=" + unforeseen);
					}
					continue;
				}
				if (!this.readsUndefined && !this.dynamic && UndefinedVariableRefusal.isCause(ex)) {
					// A read of a name nothing defines: again, with each such name a
					// global that signals unbound-variable when read.
					CompileWarnings.discardAttempt();
					this.readsUndefined = true;
					continue;
				}
				CompileWarnings.flushAttempt();
				throw ex;
			}
			finally {
				// The census is a per-compilation answer; do not keep the program alive.
				SymbolCensus.forget();
			}
		}
	}

	private Generated compileProgram(ProgramForms forms, Map<String, AstOutliner.Budget> outlineBudgets,
			boolean reportsUncaughtUnforeseen, Set<String> unforeseenInstances, boolean leavesClUser) {
		List<LispVal> program = forms.forms();
		CompileProgress.stage("generating WebAssembly");
		// The load-context brackets LoadInliner put around each spliced file become
		// assignments of *load-pathname* / *load-truename* -- when the program reads
		// either; otherwise they are dropped here and nothing downstream sees them.
		// Before the resolver, whose own marker arm is the backstop for a bracket this
		// pass did not lower.
		program = LispMacroExpander.lowerLoadContextMarkers(program);
		// The spliced components' brackets become asdf:perform calls over top-level
		// groups once the program defines a perform method, and nothing otherwise
		// (compiler/SplicedComponentGroups); WasmToplevelEmit emits the groups.
		program = SplicedComponentGroups.lower(program, null);
		// Resolve packages (in-package directives, qualified symbols, *package*) up front
		// so
		// the rest of compilation sees canonical names.
		PackageResolver packageResolver = new PackageResolver();
		program = packageResolver.resolveProgram(program);
		// A store through a symbol macro is one of the variable it stands for: every pass
		// from here on that asks what a form assigns reads it so.
		program = LispMacroExpander.withoutSymbolMacrolets(program);
		// A program whose symbols print by the current package alone has the answers as
		// functions the raw prin1 asks (compiler/PackagePrinter).
		program = PackagePrinter.inject(program, packageResolver, false);
		// The passes below rewrite what a check-type and an assert hold; their reports
		// name it as it is here (compiler/ReportTexts).
		program = ReportTexts.process(program);
		// A handler's variable signalled again is a condition (compiler/HeldConditions).
		program = HeldConditions.process(program);
		// A stream operator's argument is a stream (compiler/StreamOperandChecks).
		StreamOperandChecks.Result streamChecks = StreamOperandChecks.process(program);
		program = streamChecks.program();
		// A quoted designator of a wrapped built-in becomes #'name before any wrapper
		// gate scans the program for that spelling (compiler/FunctionDesignators).
		program = am.ik.rontolisp.compiler.FunctionDesignators.normalizeBuiltinDesignators(program);
		// The car/cdr compositions only quoted data names get a named wrapper below,
		// decided over the program as written.
		Set<String> dataCalledNames = am.ik.rontolisp.compiler.FunctionDesignators.dataCalledNames(program);
		// The printer's accessibility table (.kb/pretty-printer.md), as on the JVM
		// backend: baked only for a program that can print under a package other than
		// cl-user.
		am.ik.rontolisp.SymbolPrintTable symbolPrintTable = am.ik.rontolisp.compiler.CurrentPackageScan
			.symbolPrintTable(program, packageResolver);
		// Whether the program ITSELF names a printer-control variable, decided here --
		// before expandTopLevelDefinitions injects the renderer's defvars, which mention
		// every one of them.
		boolean printControlVariables = LispMacroExpander.mentionsPrintControlVariable(program);
		// Splice top-level (progn ...)/(eval-when ...) so Pass 1 collects the defuns
		// nested in them (the CLI already flattens via UserMacroExpander; this keeps
		// direct compiler invocations equivalent).
		program = LispMacroExpander.flattenTopLevel(program);
		// rontolisp:wasm-import :async t declares that the host function may SUSPEND
		// (WebAssembly.Suspending / JSPI). The wrapper only wraps the result in a
		// settled future -- the suspension itself is the host's business -- so the
		// BUILD states what the host now owes (compiler/SuspendingImports; the
		// --host-fetch precedent). Skipped under --component, where the directive is
		// rejected outright below.
		Map<String, String> suspendingImports = new LinkedHashMap<>(
				this.component ? Map.of() : SuspendingImports.declared(program));
		// --host-timer's two waits (compiler/HostTimer) suspend too, but no program
		// DECLARED them: the flag spliced them (eval/HostTimerLibrary) and the glue
		// implements them, entering _initialize through WebAssembly.promising as well --
		// so they owe the host nothing the lines below would tell, and the load path may
		// reach them. They count where a suspension is what matters: the re-entry guard
		// and the promising entries.
		Map<String, String> timerWaits = new LinkedHashMap<>();
		suspendingImports.entrySet().removeIf(entry -> {
			String imported = entry.getValue();
			int dot = imported.indexOf('.');
			boolean timer = dot > 0
					&& HostTimer.imports(entry.getKey(), imported.substring(0, dot), imported.substring(dot + 1));
			if (timer) {
				timerWaits.put(entry.getKey(), imported);
			}
			return timer;
		});
		boolean hostTimer = !timerWaits.isEmpty();
		// A --no-wasi module's canonical-ABI imports (a rontolisp:wit-import the flat set
		// does not carry) are answered by its JavaScript host, the generated glue: each
		// may SUSPEND -- Workers KV answers a promise -- but for what the glue answers
		// synchronously (a resource's release, wasi:keyvalue's open). The same
		// obligations
		// as :async t follow, without the future: the call answers its value.
		Map<String, String> canonicalSuspending = this.noWasi && !this.component ? canonicalSuspendingImports(program)
				: Map.of();
		// And its host's sockets (--host-sockets): the wait a read and a connect wait in,
		// a write's completion and a close are promises of a JavaScript host's.
		Map<String, String> socketSuspending = this.noWasi && !this.component ? hostSocketImports(program) : Map.of();
		Map<String, String> maySuspend = new LinkedHashMap<>(suspendingImports);
		maySuspend.putAll(canonicalSuspending);
		maySuspend.putAll(socketSuspending);
		maySuspend.putAll(timerWaits);
		// A function that can reach a suspending import is a value (#'name, or a lambda
		// -- a Java handler main registers): the per-export walk is seeded from that
		// export alone, so a value made anywhere ELSE is invisible to it and the answer
		// below would under-report -- which is a MISSING WebAssembly.promising, not a
		// wasted one. Kept as a variable because the
		// generated host glue widens the same way (compiler/HostGlueEmitter).
		// A canonical import is bound for a front end too -- a Java interface's binding
		// calls it from a native the program reaches through its own dispatch, which the
		// walk does not follow (measured: a servlet's handle-request was not found to
		// reach its store's get) -- so every export may reach one.
		// A socket is reached the same way: a stream's read and write are the front
		// end's dispatch, and a Lisp program's are generic stream operators.
		boolean anySuspendingImportEscapes = !canonicalSuspending.isEmpty() || !socketSuspending.isEmpty()
				|| ((!maySuspend.isEmpty() || this.hostFetch)
						&& SuspendingImports.anyTakenAsValue(program, maySuspend.keySet(), this.hostFetch));
		if (!canonicalSuspending.isEmpty()) {
			CompileWarnings.note("this --no-wasi module imports " + String.join(", ", canonicalSuspending.values())
					+ " through the canonical ABI, which its JavaScript host may answer by suspending (JSPI): the"
					+ " glue --emit-js-glue writes wraps each the host marks in WebAssembly.Suspending, enters the"
					+ " exports that can reach one through WebAssembly.promising and serialises calls");
			// _initialize runs the load path on a stack no promising entered, where a
			// suspension traps.
			List<String> onLoadPath = SuspendingImports.onLoadPathOfCanonical(program, canonicalSuspending);
			if (!onLoadPath.isEmpty()) {
				throw new UnsupportedOperationException(onLoadPath.get(0));
			}
		}
		if (!socketSuspending.isEmpty()) {
			CompileWarnings.note("--host-sockets: this module imports its host's sockets ("
					+ String.join(", ", socketSuspending.values())
					+ " and what answers at once), which a JavaScript host answers by suspending (JSPI): the glue"
					+ " --emit-js-glue writes answers them over connect() of cloudflare:sockets, enters every"
					+ " export through WebAssembly.promising and serialises calls."
					+ (hostTimer ? "" : " No socket is used while the module loads: _initialize runs on a stack no"
							+ " promising entered, where a suspension traps"));
		}
		if (hostTimer) {
			List<String> waits = new ArrayList<>(timerWaits.values());
			if (declaresImport(program, HostTimer.RING_FIELD)) {
				waits.add(HostTimer.MODULE + "." + HostTimer.RING_FIELD);
			}
			boolean wakes = declaresImport(program, HostTimer.WAKE_FIELD);
			if (wakes) {
				waits.add(HostTimer.MODULE + "." + HostTimer.WAKE_FIELD);
			}
			String last = waits.remove(waits.size() - 1);
			CompileWarnings.note("--host-timer: this module imports "
					+ (waits.isEmpty() ? last : String.join(", ", waits) + " and " + last)
					+ ", its host's waits: a wait for a time suspends in the host (WebAssembly.Suspending) and the"
					+ " clock moves by that time at least before it returns, and a call with nothing to do idles"
					+ " there while the host calls the module for other requests, until it is rung or its time comes."
					+ (wakes ? " What the threads have left with no call idling the host takes in a call of "
							+ HostTimer.TURN_EXPORT + ", at the time " + HostTimer.MODULE + "." + HostTimer.WAKE_FIELD
							+ " names." : "")
					+ " Every export and _initialize are entered through WebAssembly.promising; --emit-js-glue"
					+ " writes all of it");
		}
		if (!suspendingImports.isEmpty()) {
			CompileWarnings.note(":async t: this module imports " + String.join(", ", suspendingImports.values())
					+ ", declared suspending. The host must wrap each in WebAssembly.Suspending (JSPI), enter the"
					+ " exports that can reach one through WebAssembly.promising, and "
					+ (this.reentrant ? "may OVERLAP calls (--reentrant: the module owns its per-call state; a"
							+ " :string/:s-expr result crosses as a __ronto_park_alloc block the reader frees with"
							+ " __ronto_park_free)"
							: "serialise calls (a suspended"
									+ " module can be re-entered; a re-entered export refuses with a trap instead of"
									+ " corrupting both calls)")
					+ "; a host that answers synchronously is equally valid -- the call then returns"
					+ " an already-settled future either way");
			if (anySuspendingImportEscapes) {
				// Whoever received it can call it, so the per-export answer below would
				// under-report -- widen it to every export instead.
				CompileWarnings.note(":async t: a function that can reach a suspending import is taken as a value"
						+ " (#'name or a lambda), so ANY export may reach one -- enter every export through"
						+ " WebAssembly.promising");
			}
			else {
				List<String> exportsReaching = new ArrayList<>();
				for (LispVal expr : program) {
					if (WasmExportCompiler.isExportForm(expr)) {
						WasmExportCompiler.Decl decl = WasmExportCompiler.parse((LispCons) expr);
						if (suspendingImports.containsKey(decl.name())
								|| SuspendingImports.reaches(program, suspendingImports.keySet(), decl.name())) {
							exportsReaching.add(decl.exportName());
						}
					}
				}
				if (!exportsReaching.isEmpty()) {
					CompileWarnings.note(":async t: the exports that can reach a suspending import -- enter each"
							+ " through WebAssembly.promising: " + String.join(", ", exportsReaching));
				}
			}
			if (this.noWasi) {
				// _initialize runs the load path on a stack no promising entered, and
				// the program DECLARED the host may suspend -- an error, not a line
				// (unlike --host-fetch, where a synchronous host is an equally valid
				// implementation of the flag).
				List<String> onLoadPath = SuspendingImports.onLoadPath(program, suspendingImports.keySet());
				if (!onLoadPath.isEmpty()) {
					throw new UnsupportedOperationException(onLoadPath.get(0));
				}
			}
		}
		// Whether a host import may SUSPEND (an :async t declaration, or --host-fetch's
		// env.fetch with fetch actually used): control then returns to the host's event
		// loop mid-call, so an export can be re-entered while the first call is parked.
		// Nothing in the module owns its state per call -- the allocator bracket's marks
		// interleave and the shallowly-bound specials share one global cell -- so the
		// export wrappers of such a module carry a re-entry guard that traps the second
		// entry instead of corrupting both calls. Any other module gains no guard, no
		// global, no instruction.
		boolean hostMaySuspend = !maySuspend.isEmpty()
				|| (this.hostFetch && programUsesSymbol(program, LispNames.FETCH_QUALIFIED));
		// --reentrant relaxes the guard, so it only means anything where the guard would
		// have existed: a module nothing can suspend has no overlap to allow.
		if (this.reentrant && !socketSuspending.isEmpty()) {
			throw new UnsupportedOperationException("--reentrant cannot be combined with --host-sockets: a socket's"
					+ " reads and writes are one call's, and what a thread of a program waits for is kept in the"
					+ " module, which overlapped calls would share (drop --reentrant)");
		}
		if (this.reentrant && !hostMaySuspend) {
			throw new UnsupportedOperationException("--reentrant requires a program that can suspend (a"
					+ " rontolisp:wasm-import declared :async t, or --host-fetch with rontolisp:fetch used):"
					+ " without a suspension no host can overlap calls, so the flag would buy nothing");
		}
		// The streaming boundary's body imports compose with --reentrant only in their
		// ID-CARRYING shape (a leading :int naming the call / the reply, which the CLI
		// synthesizes under the flag): without it they are a GLOBAL cursor on the host
		// side -- "the current request's body", "the last fetch's reply" -- which is
		// exactly the per-call identity overlapped calls do not have. Refuse the id-less
		// shape (a hand-written reactor's own imports reach here) instead of shipping a
		// cursor that serves one call another call's octets.
		if (this.reentrant) {
			for (LispVal form : program) {
				if (!WasmImportCompiler.isImportForm(form)) {
					continue;
				}
				WasmImportCompiler.Decl decl = WasmImportCompiler.parse((LispCons) form);
				if (ReactorEnvelope.HOST_MODULE.equals(decl.module())
						&& (ReactorEnvelope.REQUEST_BODY_FIELD.equals(decl.field())
								|| ReactorEnvelope.RESPONSE_BODY_FIELD.equals(decl.field())
								|| FetchResponseShape.HOST_BODY_IMPORT_FIELD.equals(decl.field()))
						&& (decl.paramTypes().isEmpty() || decl.paramTypes().get(0) != BoundaryType.S32)) {
					throw new UnsupportedOperationException("--reentrant requires the streaming body protocol to carry"
							+ " a call identity: env." + decl.field()
							+ " is declared without the leading :int id, so it"
							+ " is a host-side cursor and overlapped calls would read each other's octets. Give the"
							+ " import a leading :int parameter naming the call (what --host-boundary=streaming"
							+ " synthesizes under --reentrant), or use --host-boundary=envelope, whose boundary"
							+ " carries no cursor");
				}
			}
		}
		if (this.noWasi) {
			// Every --no-wasi refusal is a call-time condition, which is right for a call
			// site that may be dead -- but reached from a TOP-LEVEL form there is nothing
			// to catch it and no output to read it in, so the host sees a nameless
			// RuntimeError. The build knows which ones the load path reaches, so it says
			// so (the clock's line is a HOST OBLIGATION rather than a refusal: it names
			// __ronto_set_time). Before the rewrite below, which is what takes the
			// file-opening forms out of the program.
			NoWasiLoadPathRefusals.warn(program, this.hostRandom, this.hostFetch, hostTimer, this.component);
			// --host-fetch states its host obligation once, whatever position fetch
			// sits in: the compiler emits nothing for the suspension, so the BUILD is
			// the only place that can say what the host now owes (the clock-hook
			// precedent). A synchronous env.fetch is unconditionally valid; a
			// suspending one (WebAssembly.Suspending) constrains how the exports are
			// entered, and a re-entry is refused by the guard the wrappers carry.
			if (this.hostFetch && programUsesSymbol(program, LispNames.FETCH_QUALIFIED)) {
				// Which imports it really names is the BOUNDARY's answer
				// (--host-boundary), so the line reads the splice rather than restating
				// one shape: with the reply body in band there is no second import, no
				// pull and no mid-body failure to warn about.
				boolean split = declaresImport(program, FetchResponseShape.HOST_BODY_IMPORT_FIELD);
				CompileWarnings.note("--host-fetch: this module imports env.fetch(request-json, body) -> " + (split
						? "response-head-json and env.readResponseBody(" + (this.reentrant ? "reply-id, " : "")
								+ "ptr, cap) -> i32, and every rontolisp:fetch crosses both"
								+ " -- the head with the call, the reply BODY pulled out of band afterwards (0 = end"
								+ " of stream, a negative count = the transfer failed mid-body)."
						: "response-json" + ", and every rontolisp:fetch crosses it whole -- the reply's body rides the"
								+ " head's own \"body\" key (--host-boundary=envelope).")
						+ " A host may answer synchronously; a host"
						+ " whose fetch suspends (WebAssembly.Suspending / JSPI) must enter every export through"
						+ " WebAssembly.promising, and "
						+ (this.reentrant
								? "may OVERLAP calls (--reentrant: the module owns its per-call state; a"
										+ " :string/:s-expr result crosses as a __ronto_park_alloc block the reader"
										+ " frees with __ronto_park_free)"
								: "must serialise calls (a suspended module can be"
										+ " re-entered; a re-entered export refuses with a trap instead of corrupting"
										+ " both calls)"));
			}
			// A --no-wasi module has no filesystem, so file-opening forms lower to
			// call-time error stubs. First, so every scan below (usesRead/usesEval,
			// EH mode, the funcall-dispatch gate) reads the program that is actually
			// compiled: clack's dead (read)/(eval) file loader otherwise holds the
			// gate open and pulls the reader+eval runtimes into every Worker module.
			program = NoWasiFilesystemStubs.rewrite(program);
		}
		// A (boundp 'name) over a literal symbol is decided here, against the globals the
		// top-level forms before it declare (compiler/CompileTimeBoundp): the probe is
		// what forces the eval runtime, and the guard it tests is what keeps the
		// definition it wraps from surfacing as a top-level definer. AFTER the --no-wasi
		// rewrite above for the same reason the scans below are: the fold refuses a
		// program that can eval, and clack's DEAD file loader is exactly such a program
		// until that rewrite takes it out. The CLI folds the same program before its
		// tree-shaker runs (where the rewrite has not happened yet); this run decides
		// what only the canonical spellings and the rewritten program can decide, and
		// keeps a direct compiler invocation equivalent.
		program = CompileTimeBoundp.fold(program, this.dynamic, true);
		if (this.optimize.eliminatesDeadCode()) {
			// A typecase clause whose type no call site's argument can have is dead code
			// the tree-shaker cannot see, because its reachability is by NAME
			// (compiler/DeadTypeBranchPruner, .kb/optimize-dead-code-elimination.md).
			// After the rewrite above: it is what closes the funcall-dispatch gate on a
			// clack Worker, and the pruner declines while the gate is open.
			program = DeadTypeBranchPruner.prune(program, LispMacroExpander.usesRestartSystem(program));
		}
		// rontolisp:await placement is checked on the raw forms; then every
		// async-defun/async-lambda lowers to an ordinary defun/lambda over the
		// %async-run primitive. On this backend %async-run runs the body immediately
		// and wraps the result in a settled future: Preview 1 has no asynchronous host
		// I/O (everything settles), and under --component the body's awaits block the
		// stackful task exactly like the rest of the module's I/O.
		// The (rontolisp:async (defun ...)) wrapper expands first (the CLI already did;
		// this keeps direct compiler invocations and the playground equivalent), so the
		// placement check and the async passes below only ever see the canonical
		// async-defun/async-lambda forms.
		try {
			program = LispMacroExpander.rewriteAsyncSugar(program);
			am.ik.rontolisp.macro.LispAsync.checkTopLevel(program);
		}
		catch (IllegalArgumentException ex) {
			throw new UnsupportedOperationException(ex.getMessage());
		}
		// Socket I/O redirection + async promotion: a no-op unless a socket dispatch
		// provider is spliced -- the component's sockets.lisp / stdin-dispatch.lisp, or
		// the --native runner's runner-sockets.lisp, whose futures are settled values
		// the degenerate Preview 1 await passes through. Runs before any await counting
		// so the promoted awaits are sized like user awaits.
		program = WasmSocketsRewrite.rewrite(program);
		// --component compiles the raw async forms as entry+resume state machines
		// (WasmAsyncEmit): a top-level async-defun becomes a plain defun whose name is
		// remembered, and lowerProgram is skipped. Everything else (Preview 1 but for a
		// program that settles futures of its own, and a component with no async
		// surface -- where lowering is a no-op) keeps the degenerate %async-run
		// lowering.
		// %subtask-future counts too: a wit-import binding of an async func member
		// returns a first-class future through it, which needs the async runtime even
		// when the program itself never awaits (the caller may hand the future around).
		boolean usesAsync = programUsesSymbol(program, LispNames.ASYNC_DEFUN_QUALIFIED)
				|| programUsesSymbol(program, LispNames.ASYNC_LAMBDA_QUALIFIED)
				|| programUsesSymbol(program, LispNames.AWAIT_QUALIFIED)
				|| programUsesSymbol(program, LispNames.SUBTASK_FUTURE_INTERNAL_QUALIFIED);
		// A --no-wasi reactor component has no host I/O to suspend on (its import
		// surface is empty by contract), so it keeps the Preview 1 degenerate lowering:
		// every future settles immediately. A program that settles futures of its own
		// (%future-new: the threads of a Java program, java.lisp) has bodies that
		// suspend on any target, so it gets the state machines on Preview 1 as well:
		// with no host future the scheduler members are the stubs a component binding
		// no async interface has, and an await of a pending future at top level polls.
		this.asyncMode = usesAsync
				&& ((this.component && !this.noWasi) || programUsesSymbol(program, LispNames.FUTURE_NEW_QUALIFIED));
		// The callback-task runtime (per-task waitable-sets over context slots +
		// doorbell streams) exists exactly when the module has a CALLBACK-lifted export:
		// serve's `handle` (its %serve-handle target is an async-defun, so serve implies
		// asyncMode), or a test-designated export.
		boolean cbMode = this.asyncMode && (this.serve || !this.callbackExportsForTest.isEmpty());
		Set<String> asyncDefunNames = new HashSet<>();
		if (this.asyncMode) {
			program = rewriteTopLevelAsyncDefuns(program, asyncDefunNames);
		}
		else {
			program = am.ik.rontolisp.macro.LispAsync.lowerProgram(program);
		}
		// Splice top-level defstructs/defclasses/defgenerics/defmethods into their
		// generated defuns before lambda-list desugaring (the generated constructors
		// use &key) so Pass 1 collects them as ordinary functions; the registries make
		// accessors setf-able places and resolve make-instance/slot-value/dispatch.
		Map<String, Integer> structAccessors = new HashMap<>();
		ClosRegistry closRegistry = new ClosRegistry();
		// The pure scans of the program between the lowering above and the first rewrite
		// below read it alone: they run together where the threads pay
		// (ParallelScans), in the same order whatever thread ran which.
		final List<LispVal> scannedProgram = program;
		SymbolCensus scannedNames = SymbolCensus.of(program);
		Object[] scanned = ParallelScans.run(scannedProgram.size(),
				() -> scannedNames.holds(LispNames.STREAM_NEW_INTERNAL_QUALIFIED),
				() -> scannedNames.holds(LispNames.FUTURE_DEFERRED_QUALIFIED),
				() -> scannedNames.holds(LispNames.ASYNC_RUN_QUALIFIED),
				() -> LispMacroExpander.usesRestartSystem(scannedProgram),
				() -> LispMacroExpander.needsSignalClauseMatch(scannedProgram),
				() -> LispMacroExpander.establishesLandingPad(scannedProgram),
				() -> LispMacroExpander.runtimeErrorDispatchReports(scannedProgram, closRegistry),
				() -> programUsesEhForm(scannedProgram), () -> scannedNames.holds(LispNames.CATCH),
				() -> scannedNames.holds(LispNames.THROW), () -> WasmUncaughtLocations.readsAnyFile(scannedProgram),
				() -> RuntimeNameProducers.anyNameResolvable(scannedNames::holds),
				() -> LispMacroExpander.mayHoldConditions(scannedNames, closRegistry),
				() -> RedefinedDefuns.names(scannedNames));
		// Whether the degenerate tier's first-class stream value can exist: the program
		// names %stream-new, its one producer. Outside asyncMode only -- a --component
		// async program builds TYPE_WASI_STREAMs from the same primitive instead.
		this.usesP1Streams = !this.asyncMode && (Boolean) scanned[0];
		// Whether a DEFERRED degenerate future can exist: the program names
		// %future-deferred, its one producer (a --native fetch). Only then does the
		// await runtime carry the arm that runs its thunk.
		boolean namesDeferred = (Boolean) scanned[1];
		this.usesDeferredFutures = !this.asyncMode && namesDeferred;
		// The same primitive where the state machines run: the poll carries the arm.
		this.usesAsyncDeferredFutures = this.asyncMode && namesDeferred;
		// Whether a degenerate TYPE_P1_FUTURE can exist in this module at all. It has
		// exactly three producers outside asyncMode: the %async-run the lowering above
		// leaves behind (WasmAsyncRunCompiler), a `wasm-import ... :async t` wrapper
		// (WasmImportCompiler), and the settled future every stream-read of the line
		// above answers. The export wrappers read it to decide whether a returned
		// future must be resolved at the boundary; a module with no producer cannot
		// meet one and gains no instruction.
		boolean p1Futures = !this.asyncMode && ((Boolean) scanned[2] || !suspendingImports.isEmpty()
				|| this.usesP1Streams || this.usesDeferredFutures);
		// Whether the program uses the restart system (handler-bind / restart-case /
		// invoke-restart & friends). Decided on the SURFACE program -- the expansions
		// happen lazily during Pass 2, so the pre-scans below (block-exit tag, EH
		// mode, instance gate) cannot see their catch/throw/%obj-new products.
		// Computed before expandTopLevelDefinitions, which runs the same scan to
		// inject the restart-runtime defuns.
		boolean restartMode = (Boolean) scanned[3];
		if (restartMode) {
			program = CorrectablePlaces.process(program);
		}
		// Whether signal needs the clause-type match at the signal point (the program
		// both signals and establishes a handler-case). Decided on the SURFACE program
		// like restartMode; expandTopLevelDefinitions runs the same scan to inject the
		// %hc-match-p defun and the cluster-stack defvar.
		boolean signalClauseMatch = (Boolean) scanned[4];
		// Whether a handler landing pad exists -- the gate for a %program-error signal
		// carrying its program-error INSTANCE (LispMacroExpander.lowerProgramError) and
		// for baking that layout (usedLayoutTags); a pad forces the instance gate on.
		boolean hasLandingPad = (Boolean) scanned[5];
		// Whether the entry function's landing pad will READ the condition that escapes
		// it (WasmUncaughtReportCompiler) -- which is exactly EH mode, decided below on
		// the post-expansion program but needed here, because the report-routing gate is
		// part of the expansion. The scan covers every trigger that can accompany a
		// signal: a catching/cleanup form, catch/throw, restart mode, asyncMode, and a
		// computed error whose dispatch can name a class or carries arguments
		// (LispMacroExpander.runtimeErrorDispatchReports), which such a module reports as
		// the literal call's text says it should. What it
		// cannot see -- a cross-lambda return-from, which reaches ehMode through
		// blockExitTag and is lowered only after this pass (it has to run after it, or a
		// generated dispatcher's return-from would not be lowered at all), or any other
		// trigger only the expansion produces -- is caught where ehMode is decided: the
		// attempt is abandoned and the next one runs with reportsUncaughtUnforeseen, so
		// every EH-mode module carries every signal's message.
		boolean runtimeDispatchReports = (Boolean) scanned[6];
		boolean ehFormReport = reportsUncaughtUnforeseen || (Boolean) scanned[7] || this.asyncMode || restartMode
				|| (Boolean) scanned[8] || (Boolean) scanned[9] || runtimeDispatchReports;
		// --report-locations gives the report to a program with none of those, too: EH
		// mode for the throw path and the landing pad, with nothing else in the module
		// able to catch (SignalMessages.ENTRY_REPORT). Only where a form was read from a
		// file -- with nothing to locate, the option asks for nothing, and the module is
		// the one it would have been without it -- and not for a --no-wasi reactor whose
		// standard error is a discarding sink (no --host-output): the report would cost
		// EH mode and print nowhere.
		boolean outputSink = this.noWasi && !this.hostOutput;
		boolean entryReportOnly = !ehFormReport && this.reportLocations != null && !outputSink && (Boolean) scanned[10];
		// Standard error a sink, so the entry pad reads nothing there. Where no program
		// code can hold a condition either, no report is read at all: each throw carries
		// its class, and no text (Ctx.unreadReports).
		this.unreadReports = outputSink && !reportsUncaughtUnforeseen && !this.dynamic && !restartMode && !p1Futures
				&& !(Boolean) scanned[11] && !(Boolean) scanned[12];
		boolean reportsUncaught = (ehFormReport && !this.unreadReports) || entryReportOnly;
		// SignalMessages.LAZY: without a landing pad that reads it, this backend never
		// renders a signal's message (an uncaught condition is a bare trap and the
		// %error/%error-cond compilers skip the message operand), so the report-routing
		// gate narrows to "can program code HOLD a condition" -- see the
		// expandTopLevelDefinitions overload. In EH mode the landing pad IS a holder, of
		// every condition that escapes, so the gate goes back to the broad answer: the
		// report machinery it injects has ONE call site there, not one per signal. When
		// that pad is the ONLY holder (ENTRY_REPORT), the printing operators keep the
		// narrow answer: no program code can hand them a condition. Where the output is a
		// sink the handlers are the only holders (HANDLED), and no signal carries a text.
		SignalMessages signalMessages = SignalMessages.LAZY;
		if (entryReportOnly) {
			signalMessages = SignalMessages.ENTRY_REPORT;
		}
		else if (reportsUncaught) {
			signalMessages = outputSink ? SignalMessages.HANDLED : SignalMessages.ERRORS_RENDERED;
		}
		// The dispatch narrower drops generic-function branches no call site can select
		// (compiler/GenericDispatchNarrowing); only an optimizing, early-bound compile
		// may narrow -- under --dynamic any name resolves at run time.
		// The program's own defuns it replaces or retires by a literal name, read before
		// the expansion adds the definitions that are no defun of its own.
		@SuppressWarnings("unchecked")
		Set<String> redefinedDefuns = (Set<String>) scanned[13];
		closRegistry.markGenericDefinitions();
		// A string or symbol argument is checked where the program and its libraries
		// wrote the call, before the built-in lowerings build calls of their own
		// (compiler/OperandArgumentChecks) -- in a module that can catch or report a
		// condition, the one place the check is observable; every other module keeps
		// its bytes.
		boolean checksArguments = ehFormReport || entryReportOnly;
		if (checksArguments) {
			program = am.ik.rontolisp.compiler.OperandArgumentChecks.process(program);
		}
		// A throw no catch holds signals where it is thrown (compiler/CatchTagChecks); a
		// program that spells throw is in EH mode. The component's tasks interleave, and
		// no special is bound around their awaits.
		program = am.ik.rontolisp.compiler.CatchTagChecks.process(program, this.asyncMode);
		program = LispMacroExpander.expandTopLevelDefinitions(program, structAccessors, closRegistry,
				packageResolver::internedSpelling, this.dynamic, signalMessages,
				this.optimize.eliminatesDeadCode() && !this.dynamic
						? new am.ik.rontolisp.compiler.GenericDispatchNarrowing() : null);
		if (this.unreadReports && closRegistry.routesConditionReports()) {
			// The expansion gave program code a condition the surface scan did not see.
			throw new UncaughtReportUnforeseen();
		}
		// With no report read, a landing that also needs no class needs no instance: a
		// pad no longer observes the class, so no throw builds one for it.
		this.handlersReadNoClass = this.unreadReports
				&& LispMacroExpander.handlersTakeEveryThrow(program, closRegistry);
		boolean padAsksNothing = hasLandingPad && this.handlersReadNoClass;
		hasLandingPad = hasLandingPad && !this.handlersReadNoClass;
		// The (setf (symbol-function 'n) ...) forwarders: no definition of their name, so
		// out of the registry, and #'n / fboundp read the runtime function namespace.
		Set<String> fenvForwarders = new HashSet<>(LispMacroExpander.symbolFunctionForwarderNames(program));
		// What the run-time reader asks of the current package, where it can be another
		// than the pristine cl-user (LispMacroExpander.injectReadHome).
		am.ik.rontolisp.macro.BakedSymbolAccess symbolAccess = am.ik.rontolisp.macro.BakedSymbolAccess
			.of(packageResolver);
		program = LispMacroExpander.injectReadHome(program, packageResolver, symbolAccess);
		// The read/compile-time package table for the runtime package API (see
		// .kb/packages.md): injected after package resolution, from the resolver's
		// final registry, only when the program can need it at run time.
		program = LispMacroExpander.injectBakedPackageTable(program, symbolAccess);
		// The rows a find-symbol / intern the lowerings cannot fold reads what a package
		// reaches through an import, a re-export or a use from (injectBakedAccess).
		// Before the find-package helper: the rows' status helper calls find-package.
		program = LispMacroExpander.injectBakedAccess(program, symbolAccess);
		if (symbolAccess.clUserWhole()) {
			// The implementation's own interns stay the primitive: any other adds its
			// name to cl-user's row.
			program = am.ik.rontolisp.compiler.CurrentPackageIntern.tellingInternsApart(program);
		}
		program = LispMacroExpander.injectPrintStandardNames(program, symbolPrintTable);
		// The computed find-package lookup, once per program: its sites call it instead
		// of building the baked table each (LispMacroExpander.injectFindPackageHelper).
		// What the program asks of its package-local nicknames when it runs goes to a
		// table it builds as it runs (LispMacroExpander.injectLocalNicknames).
		boolean localNicknames = packageResolver.programHasLocalNicknames();
		boolean localNicknamesAsked = localNicknames && LispMacroExpander.readsLocalNicknames(program);
		program = LispMacroExpander.injectFindPackageHelper(program, packageResolver.runtimePackageTable(),
				packageResolver.runtimePackagesMutable(), localNicknamesAsked);
		program = LispMacroExpander.injectLocalNicknames(program, localNicknames, localNicknamesAsked);
		program = LispMacroExpander.injectUninternedSymbolPackage(program);
		// Whether the PROGRAM itself needs the concatenate 'string argument normalizer
		// (see Ctx.usesSeqString); computed before the wrappers so the lowering only
		// calls a helper that is actually injected. AFTER expandTopLevelDefinitions --
		// the same slot the JVM compiler scans in -- so the registry can resolve a user
		// deftype alias of the string family the way the CONCATENATE lowering will.
		// The pure scans of this program version run together where the threads pay.
		final List<LispVal> postProgram = program;
		Object[] post = ParallelScans.run(postProgram.size(),
				() -> ConcatenateForms.needsSeqString(postProgram, closRegistry),
				() -> MutableStringProducers.programUsesAny(postProgram),
				() -> postProgram.stream()
					.anyMatch(expr -> BuiltinFunctionWrappers.referencesFunctionValue(expr, LispNames.CONCATENATE)),
				() -> ConcatenateForms.needsSeqIntVector(postProgram, closRegistry),
				() -> ConcatenateForms.needsSeqIntVectorConcat(postProgram, closRegistry),
				() -> ConcatenateForms.needsSeqFloatVector(postProgram, closRegistry),
				() -> WasmSocketsRewrite.builtinDispatchAliases(postProgram));
		// The #'concatenate wrapper's string arm calls %seq-string too: without this its
		// body would call a helper the exclusion list just dropped.
		boolean usesSeqString = (Boolean) post[0] || (Boolean) post[2];
		// Whether the flipped string producers wrap their results into mutable
		// character vectors -- the same scan the JVM backend wraps (and joins its array
		// gate) under, so the backends agree on which results carry identity.
		boolean mutableStringProducers = (Boolean) post[1];
		// Whether the packed (unsigned-byte 8|16|32) vector builder is reachable: a
		// concatenate whose result type spells a packed element type lowers to a call to
		// it. No array gate to force here -- the packed array types and _iv_set are
		// unconditional on wasm-GC.
		boolean usesSeqIntVector = (Boolean) post[3];
		// The direct copy path of a literal concatenate to a packed integer vector, on
		// its own gate so a program that only coerces/maps to one keeps the old bytes.
		boolean usesSeqIntVectorConcat = (Boolean) post[4];
		// The same for the packed FLOAT builder, on its own gate so a program that asks
		// only for packed integer vectors carries none of the float allocations. No array
		// gate to force here either: the packed float array types are unconditional on
		// wasm-GC -- and the helper's bfloat16 arm compiles to the call-time signal
		// WasmArrayCompiler emits for the width, provably dead in a program that never
		// names it (.kb/bfloat16.md).
		boolean usesSeqFloatVector = (Boolean) post[5];
		// A generic function whose name is a compiler-lowered built-in (fast-io's close
		// methods): rename its dispatcher, keep the built-in as the default method, and
		// route the program's call sites through it. No-op without such a generic.
		// With a socket dispatch provider spliced (sockets.lisp under --component,
		// runner-sockets.lisp on a --native module), WasmSocketsRewrite has already
		// redirected close/listen/... call sites onto its %io-* dispatch defuns, so the
		// alias map makes those heads dispatch too and points each fall-through at the
		// %io-* defun (whose socket-table bookkeeping must stay in the loop).
		@SuppressWarnings("unchecked")
		Map<String, ShadowedBuiltins.BuiltinAlias> dispatchAliases = (Map<String, ShadowedBuiltins.BuiltinAlias>) post[6];
		program = ShadowedBuiltins.process(program, closRegistry, dispatchAliases);
		// A defun nested in a function body REDEFINES a top-level defun of the same name
		// at run time, and only a global variable can hold both answers: the top-level
		// definition is renamed and an assignment of its function value takes its place,
		// so the name resolves through the variable like every other non-top-level defun
		// (.kb/core-representation.md, "Three-pass compilation"). A no-op unless the two
		// spellings actually meet, and placed after every pass that can introduce a
		// top-level defun of its own (defstruct/defclass accessors, ShadowedBuiltins).
		// A nested defun a run-time name can reach (a computed name, fmakunbound, eval)
		// lives in the run-time function namespace instead of its global, so every
		// reference reads it from there as for a setf-only symbol-function name
		// (compiler/NestedDefunNamespace).
		Set<String> namespaceNestedDefuns = NestedDefunNamespace.heldNames(program);
		fenvForwarders.addAll(namespaceNestedDefuns);
		program = NestedDefunRedefinition.rewrite(program, namespaceNestedDefuns);
		// A name the program itself replaces has the same one home: every reference reads
		// what the namespace holds when it runs. A name a write it cannot read can reach
		// keeps its compiled definition and reads a cell (compiler/RedefinedDefuns).
		Map<String, String> shadowedDispatchers = ShadowedBuiltins.dispatchers(closRegistry);
		boolean computedFunctionWrites = programUsesEval(program) || programUsesSymbol(program, LispNames.LOAD)
				|| RedefinedDefuns.writesComputedNames(program);
		Set<String> celledDefuns = RedefinedDefuns.celledDefuns(program, redefinedDefuns, computedFunctionWrites,
				shadowedDispatchers);
		program = RedefinedDefuns.rewrite(program, redefinedDefuns, celledDefuns, shadowedDispatchers,
				name -> closRegistry.gfProtocol() && closRegistry.findGeneric(name) != null);
		fenvForwarders.addAll(LispMacroExpander.symbolFunctionForwarderNames(program));
		// Every struct/class layout is registered by the pass above, so the instance gate
		// can be decided here -- it must be, because the struct type index and the baked
		// layout addresses are needed as constants before any body is compiled. Restart
		// mode forces it on: the signal hook synthesizes simple-* instances for plain
		// string signals.
		// The numbers of a Java program's objects go into the objects where the table
		// java.lisp keeps them in is the one thing hashing by identity: asked of the
		// program the identity gate below is decided on, which then finds no table.
		program = JavaIdentitySlots.process(program);
		// The gates decided on this snapshot: each reads the program and the registry
		// alone, so they run together where the threads pay.
		final List<LispVal> gatesProgram = program;
		Object[] gates = ParallelScans.run(gatesProgram.size(),
				() -> LispMacroExpander.mayCreateInstances(gatesProgram, closRegistry, this.handlersReadNoClass)
						|| restartMode,
				() -> am.ik.rontolisp.compiler.ComplexCapability.mayObserveComplex(gatesProgram, closRegistry),
				() -> LispMacroExpander.programMakesEqualpHashTable(gatesProgram),
				() -> LispMacroExpander.programHashesByIdentity(gatesProgram) ? IdentitySlots.EVERY
						: LispMacroExpander.programAsksIdentitySlots(gatesProgram) ? IdentitySlots.OBJECTS
								: IdentitySlots.NONE,
				() -> LispMacroExpander.mayCreateStreamValues(gatesProgram), () -> OpenAdmission.of(gatesProgram));
		this.usesInstances = (Boolean) gates[0] || !unforeseenInstances.isEmpty();
		// The complex gate, decided on the same snapshot and for the same reason: the
		// complex block shifts userFuncBase(), which every body compiled from here on
		// reads.
		this.complexCapable = (Boolean) gates[1];
		// The equalp key fold, decided on the same snapshot: a table whose keys are
		// folded carries a flag in its header count, so every count read in the module
		// has to agree about whether the flag is there. One program-wide answer is what
		// makes that agreement structural rather than a convention.
		this.usesEqualpHashTables = (Boolean) gates[2];
		// The identity tables, decided on the same snapshot for the same reason: a
		// table whose aggregates key by identity carries its test in the header
		// count, so every count read in the module has to agree about the tag. A
		// %identity-hash call reads the same slot, so it turns the gate on too. An
		// %identity-slot call alone has no such table, and no cons is asked for its slot.
		this.identitySlots = (IdentitySlots) gates[3];
		// The stream-value gate is decided on the SAME program snapshot, because
		// mayCreateInstances above already answers for it: read them apart and a later
		// desugaring could turn one on without the other, which is a %obj-new with no
		// instance type behind it.
		final boolean usesStreamValues = (Boolean) gates[4];
		if (usesStreamValues) {
			closRegistry.ensureClosedStreamErrorSeeded();
		}
		final boolean resolvesStreamDesignators = usesStreamValues && streamChecks.resolvesDesignators();
		// What a computed open option can be, beyond the six-leaf dispatch: decided on
		// the program as written, before any open is lowered.
		final OpenAdmission openAdmission = (OpenAdmission) gates[5];
		final boolean pathMayTakeStream = usesStreamValues && (this.sourcePathMayTakeStream != null
				? this.sourcePathMayTakeStream : FileStreamPaths.mayTakeStream(gatesProgram));
		// Cut a defun an earlier attempt measured over FUNCTION_BODY_LIMIT_BYTES into
		// pieces, exactly where the JVM backend cuts one over HotSpot's limit: before
		// the lowering below, which turns a go/return-from LEAVING an outlined form into
		// a non-local exit. Empty (a no-op) on a first attempt.
		AstOutliner.Result astOutlined = AstOutliner.outline(program, outlineBudgets);
		program = astOutlined.program();
		// Lower a return-from that crosses a lambda boundary into an EH-based non-local
		// exit (before desugarProgram, so the %fn-block wrap for a same-function
		// return-from naturally nests around the injected let/%nlx-catch).
		CrossLambdaExitLowering.Result crossLambda = CrossLambdaExitLowering.lower(program);
		program = crossLambda.program();
		// catch/throw throw on the same block-exit tag (a wrapped payload tells the two
		// kinds apart), so either one emits the tag and makes handler-case aware of it.
		// Restart mode rides it too: the restart-case expansion transfers through
		// catch/throw, invisible to the surface scans (blockExitTag also implies EH
		// mode below, which the expansions' unwind-protects need). A direct call of the
		// internal pair the cross-lambda lowering emits throws or catches on it too.
		boolean blockExitTag = crossLambda.used() || programUsesSymbol(program, LispNames.CATCH)
				|| programUsesSymbol(program, LispNames.THROW) || restartMode
				|| programUsesSymbol(program, LispNames.NLX_CATCH_INTERNAL)
				|| programUsesSymbol(program, LispNames.NLX_THROW_INTERNAL);
		// Read before the lambda lists lose their &optional bounds.
		Set<String> builtinShapedDefuns = BuiltinCallArity.builtinShapedDefuns(program);
		// A binding of a name that only local special declarations make special is
		// lexical where no such declaration names it: renamed apart here, on the lambda
		// lists as written, so every occurrence of a name in the special set collected
		// below is special (compiler/SpecialDeclarationScoping).
		program = am.ik.rontolisp.compiler.SpecialDeclarationScoping.scope(program);
		// Desugar extended lambda lists (&optional/&key/&aux) into the native
		// "required + &rest" shape so the passes below only see that shape. The
		// desugaring keeps the binding of a supplied-p variable named like a special, so
		// it is handed the specials the program declares; a parameter named like one is
		// bound dynamically where Pass 1 and Pass 2 extract the function
		// (LambdaLists.toNative), against the full set collected below.
		program = LambdaLists.desugarProgram(program, LambdaLists.MAX_PHYSICAL_PARAMS,
				SpecialVarCollector.collectDeclared(program),
				(form, failure) -> CompiledAheadSite.markForm(failure, form));
		// A lookup %symbol-cell answers is one for both its values.
		program = am.ik.rontolisp.compiler.SymbolCellLookups.mark(program, symbolAccess);
		// Create the %mv-spill global (a top-level setq) when the program uses a
		// multiple-value operator: the expansions read/write it across functions.
		program = LispMacroExpander.injectMvSpillGlobal(program, this.runtimeFeatures, restartMode);
		// %read-line-pair, the read under a read-line producer's multiple-value lowering,
		// exists only where one was lowered: a settled defun tail already spells it, and
		// a consumer lowers its producer during Pass 2 -- in a program with the channel
		// that names read-line (or its --component alias), or runs forms whose call
		// reaches the settled wrapper.
		boolean namesReadLine = programUsesSymbol(program, LispNames.READ_LINE)
				|| programUsesSymbol(program,
						PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, LispNames.READ_LINE_RAW_INTERNAL))
				|| LispMacroExpander.runsFormsAtRunTime(SymbolCensus.of(program));
		this.usesReadLinePairs = programUsesSymbol(program, LispNames.READ_LINE_PAIR_INTERNAL)
				|| (LispMacroExpander.declaresMvSpill(program) && namesReadLine);
		// Take the arguments of too-wide defuns as one rest list so real-library
		// signatures compile despite the MAX_CALLABLE_ARITY type limit; such a defun
		// checks its count itself, through _arity_chk where one is built.
		List<LispVal> bundled = WasmArityBundler.bundle(program, this.optimize.prefersSizeOverSpeed());
		boolean bundlesWideDefuns = bundled != program;
		program = bundled;
		// The same bundling for too-wide first-class functions (lambda values,
		// flet/labels clauses, nested defuns): their callers pack a variadic
		// callee's rest list already, so no call site is rewritten.
		List<LispVal> lambdaBundled = WasmArityBundler.bundleLambdas(program, this.optimize.prefersSizeOverSpeed());
		boolean bundlesWideLambdas = lambdaBundled != program;
		program = lambdaBundled;
		// A CALL SITE wider than the fixed block is a different question from a too-wide
		// DEFUN: the arguments of a keyword lambda list go through verbatim for the
		// callee's own dispatcher to parse, so a seven-parameter function is funcalled
		// with eleven. Give the program its own per-arity dispatchers up to the widest
		// such site (appended, so no fixed index moves) and route only what is still too
		// wide through apply, whose SPREAD dispatcher has no per-argument parameter --
		// one
		// function over EVERY callable, and 12 KB of the zlib artifact when the only
		// thing
		// that wanted it was an eleven-argument funcall. BEFORE the usesEval scan below:
		// an injected apply is what turns the eval runtime (and with it the spread
		// dispatcher's body) on.
		int widestDispatch = WasmArityBundler.widestDispatchArity(program);
		this.extraCallArity = widestDispatch > MAX_CALLABLE_ARITY + MAX_EXTRA_CALL_ARITY ? 0
				: Math.max(0, widestDispatch - MAX_CALLABLE_ARITY);
		program = WasmArityBundler.spreadOverArityFuncalls(program, callArityCeiling());
		// No pass rewrites the program from here on: what the rest of the compile asks of
		// it is asked once each, ahead of the gates that read it where the threads pay.
		final SettledProgram settled = new SettledProgram(program, closRegistry);
		settled.askAhead();
		// Special (dynamically bound) variables -- the program's own and the standard
		// ones injectMvSpillGlobal declared. Collected over the WHOLE program: a local
		// (declare (special x)) inside a defun body (cl-ppcre's remove-registers-p) must
		// make x a global cell for its free readers too. Here, before Pass 1, because a
		// parameter named like one binds it dynamically (LambdaLists.toNative). A
		// SequencedSet, not a plain Set: this order assigns the module-global indices,
		// and collectDynamicallyBound copies it wholesale when the program has a progv,
		// so an unordered set here makes the emitted module differ per JVM run
		// (.kb/emitted-output-determinism.md).
		SequencedSet<String> specialVars = settled.specials.get();
		// What constantp answers t for at run time (LispMacroExpander.expandConstantp).
		closRegistry.registerConstantNames(settled.constants.get());
		// Detect whether the program uses (eval ...). When it does, a runtime
		// interpreter (_eval) and a function-name registry are emitted, and dispatch
		// functions are generated for every registered arity so _eval can apply them.
		// The reader runtime is emitted for read/load; load also evaluates each form, so
		// it pulls in the eval runtime as well.
		// %host-argv on Preview 1: the two WASI command-line imports and the real _argv
		// body, or neither. A --component program has the spliced environment.lisp defun
		// instead (get-arguments off the fixed block), and a --no-wasi reactor has no
		// command line at all -- the expression compiler answers nil there, the way it
		// does for %host-getcwd.
		boolean usesHostArgv = !this.component && !this.noWasi && programUsesSymbol(program, LispNames.HOST_ARGV);
		// file-position is gated on the program asking it -- naming file-position, or
		// holding an indexed with-input-from-string, whose expansion asks it after this
		// census -- so a program that never does keeps every byte where it was. A
		// string stream answers on every target; a file stream's answer rides one
		// injected import on either WASI backend -- the adapter's file_position_get /
		// file_position_set pair under --component, the real
		// wasi_snapshot_preview1.fd_seek under Preview 1. A --no-wasi module has no
		// filesystem, so a file stream answers nil there and nothing is injected.
		boolean usesFilePosition = programUsesSymbol(program, LispNames.FILE_POSITION)
				|| (programUsesSymbol(program, LispNames.WITH_INPUT_FROM_STRING)
						&& LispMacroExpander.indexesStringInput(program));
		boolean hostFilePosition = usesFilePosition && !this.noWasi;
		// Preview 1 answers through fd_seek; --component answers through the adapter,
		// which owns the tracked offset.
		boolean preview1FilePosition = hostFilePosition && !this.component;
		// file-write-date and the removal of a directory each ride one injected import
		// on either WASI backend, gated on the program naming the operator so every
		// other module keeps its bytes: path_filestat_get behind file-write-date,
		// path_remove_directory behind %delete-file (which every directory-removing
		// operator bottoms out in). Preview 1 binds the real wasi_snapshot_preview1
		// functions, --component the adapter's over wasi:filesystem's stat-at /
		// remove-directory-at. A --no-wasi module has no files, so neither is injected
		// there: the date answers nil and a directory is not removed.
		// %file-stat (the Java subset's files ask it) rides the same path_filestat_get,
		// and %file-set-times one more import, path_filestat_set_times, the adapter's
		// over wasi:filesystem's set-times-at under --component.
		boolean hostWriteDate = !this.noWasi && (programUsesSymbol(program, LispNames.FILE_WRITE_DATE)
				|| programUsesSymbol(program, LispNames.FILE_STAT_INTERNAL));
		boolean hostSetTimes = !this.noWasi && programUsesSymbol(program, LispNames.FILE_SET_TIMES_INTERNAL);
		boolean hostRemoveDirectory = !this.noWasi && programUsesSymbol(program, LispNames.DELETE_FILE_INTERNAL);
		// %read-link (behind truename's walk, %real-path) rides one more, gated the same
		// way: path_readlink, the adapter's over wasi:filesystem's readlink-at under
		// --component. A --no-wasi module has no links, so %read-link answers nil there.
		boolean hostReadLink = !this.noWasi && programUsesSymbol(program, LispNames.READ_LINK_INTERNAL);
		// %make-link one more: path_symlink, the adapter's over wasi:filesystem's
		// symlink-at under --component.
		boolean hostMakeLink = !this.noWasi && programUsesSymbol(program, LispNames.MAKE_LINK_INTERNAL);
		// %make-hard-link one more: path_link, the adapter's over wasi:filesystem's
		// link-at under --component.
		boolean hostHardLink = !this.noWasi && programUsesSymbol(program, LispNames.MAKE_HARD_LINK_INTERNAL);
		// %host-getcwd reads fd 3's preopen name over the two fixed prestat imports; a
		// --no-wasi module has no preopens (they are trap stubs there), so it answers
		// nil.
		boolean hostGetcwd = !this.noWasi && programUsesSymbol(program, LispNames.HOST_GETCWD);
		// %terminal-p (behind interactive-stream-p) asks fd_fdstat_get whether a standard
		// stream is a character device: wasmtime's own on Preview 1, the adapter's over
		// wasi:cli's get-terminal-* under --component. A --no-wasi module has no standard
		// streams of its own, so it answers nil there.
		boolean hostTerminal = !this.noWasi && programUsesSymbol(program, LispNames.TERMINAL_P_INTERNAL);
		// The BIDIRECTIONAL open (:direction :io) and its :if-exists :overwrite sibling
		// need path_open to ask for BOTH rights and to skip O_TRUNC, which is a different
		// _open body -- gated on the surface fact so every other module keeps its bytes.
		boolean usesBidirectionalOpen = !this.noWasi && openAdmission.bidirectional();
		// %host-environ on Preview 1 is the _getenv helper called with no name; only a
		// program naming it gets the listing arm. Under --component it is the spliced
		// environment.lisp defun over wasi:cli/environment instead, as uiop:getenv is
		// (.kb/time-environment-builtins.md).
		boolean usesHostEnviron = !this.component && programUsesSymbol(program, LispNames.HOST_ENVIRON);
		boolean usesShortestDecimal = programUsesSymbol(program, LispNames.SHORTEST_DECIMAL);
		boolean usesShortestScientific = programUsesSymbol(program, LispNames.SHORTEST_SCIENTIFIC);
		boolean usesShortestGeneral = programUsesSymbol(program, LispNames.SHORTEST_GENERAL);
		// The bulk character read behind read-sequence: emitted for real only where a
		// read-sequence exists to call it. Over-emitting costs bytes and under-emitting
		// costs speed, so neither direction can be wrong about behavior.
		boolean usesCharSequenceIo = programUsesSymbol(program, LispNames.READ_SEQUENCE)
				|| programUsesSymbol(program, LispNames.READ_SEQUENCE_RAW_INTERNAL);
		boolean usesLoad = programUsesSymbol(program, LispNames.LOAD);
		boolean usesRead = programUsesSymbol(program, LispNames.READ)
				|| programUsesSymbol(program, LispNames.READ_FROM_STRING) || usesLoad;
		// boundp/symbol-value/fboundp probe the eval global envs through
		// _env_lookup/_lookup, so they force the eval runtime; intern needs the real
		// _intern body (canonical offsets) which lives in the reader runtime. A boundp of
		// a global whose variable carries its bound-ness reads that variable alone, so a
		// program whose every boundp is such a literal probe does not (the tracked set is
		// checked again once the runtime is injected).
		// A defvar whose store the top-level order cannot decide tests its variable at
		// run
		// time (compiler/DefvarGuards): its name starts as the UNBOUND marker, and a
		// literal boundp of it reads that variable.
		SequencedSet<String> guardedDefvars = settled.guardedDefvars.get();
		SequencedSet<String> probedBeforeInjection = settled.probedBeforeInjection.get();
		boolean boundpReadsMirror = programUsesSymbol(program, LispNames.BOUNDP)
				&& LispMacroExpander.boundpReachesMirror(program, probedBeforeInjection);
		// The globals that are no special and that a read can reach before their first
		// store (compiler/ReadBeforeStore) start as the UNBOUND marker too. Read off
		// the program here: no pass changes it before the globals are collected below.
		SequencedSet<String> readBeforeStore = settled.readBeforeStore.get();
		// Once an attempt refused a read of a name nothing defines or assigns, each such
		// name gets a global holding the marker for good
		// (ReadBeforeStore.collectUndefined).
		SequencedSet<String> undefinedGlobals = !this.readsUndefined ? new LinkedHashSet<>()
				: ReadBeforeStore.collectUndefined(program, closRegistry.conditionReports().values(), specialVars);
		// Whether a read can find a global's UNBOUND marker (Ctx.unboundGlobals) and
		// signal its unbound-variable: a special only a binding or an assignment gives a
		// value, a literally probed global without one, a global a read can reach
		// before its first store, a name a guarded defvar tests (compiler/DefvarGuards),
		// or a special a progv short of values binds.
		boolean readsUnboundGlobal = !readBeforeStore.isEmpty() || !undefinedGlobals.isEmpty()
				|| !probedBeforeInjection.isEmpty() || !guardedDefvars.isEmpty()
				|| !SpecialVarCollector.valueless(settled.valued.get(), specialVars).isEmpty()
				|| !settled.unbindable.get().isEmpty();
		// Every reason for the runtime except the four pure READERS: the program can
		// write GLOBAL_FENV (eval's defun, load, fmakunbound, a (setf (symbol-function
		// ...)) whose raw place shape is scanned, since the %set-symbol-function
		// lowering happens per expression, after this gate, a nested defun the
		// namespace holds), so the dispatchers probe it before the registry. A
		// reader-only program's GLOBAL_FENV stays empty.
		boolean writesFunctionNamespace = programUsesEval(program) || usesLoad || this.dynamic
				|| programUsesSymbol(program, LispNames.FMAKUNBOUND) || settled.symbolFunctionWritten.get()
				|| programUsesSymbol(program, LispNames.SET_SYMBOL_FUNCTION_INTERNAL)
				|| !namespaceNestedDefuns.isEmpty() || !redefinedDefuns.isEmpty() || computedFunctionWrites
				|| !celledDefuns.isEmpty();
		// Of those writers, the ones that can bind a name no definition in the program
		// has: a call of such a name reads GLOBAL_FENV instead of compiling to the
		// undefined-function signal alone (fmakunbound only retires, and a quoted
		// (setf (symbol-function 'n) ...) name has its forwarder defun).
		boolean bindsRuntimeFunctionNames = programUsesEval(program) || usesLoad
				|| settled.computedFunctionNameWritten.get();
		// A computed make-synonym-stream reads its variable through a symbol-value the
		// lowering synthesizes after this scan.
		boolean usesEval = writesFunctionNamespace || boundpReadsMirror || settled.symbolReaderTaken.get()
				|| settled.computedSynonymStream.get();
		// Whether the standard input gets its buffer (WasmStdinBufferRuntimeBuilder): a
		// program naming a reader that can take it, or resolving names at run time.
		boolean usesStdinBuffer = this.dynamic || usesEval;
		for (String reader : STANDARD_INPUT_READERS) {
			usesStdinBuffer |= programUsesSymbol(program, reader);
		}
		usesStdinBuffer &= !this.noWasi;
		// A runtime apply -- a computed designator, a multiple-value-call, or a
		// flet-bound/unknown literal target -- needs _apply and the SPREAD dispatcher,
		// but NOT the _eval interpreter: an apply whose literal #'f/'f target names a
		// compiled function is a physical direct call and needs neither (it
		// used to put the whole eval runtime into the artifact). The wrapper-name set
		// counts only wrappers whose injection the apply site itself guarantees:
		// unconditional catalog entries plus the reference-gated group (the #'name
		// spelling is the reference), minus every group behind a program-scan gate the
		// #'name spelling does not fire. What a scan of the source can tell before Pass
		// 2: an injected wrapper whose body calls apply -- the map* family, every/some,
		// funcall -- counts here where the program takes it as #'name, and through
		// whatever else reaches it once the bodies are compiled (appliesAtRunTime).
		boolean usesApplyRuntime = usesEval || settled.applyRuntimeNeeded.get() || !java.util.Collections
			.disjoint(settled.functionValues.get(), BuiltinFunctionWrappers.APPLY_USING_FUNCTIONS);
		// A funcall/apply through a RUNTIME designator resolves a symbol late through
		// the name registry (see the _lookup emission gate below).
		boolean usesRuntimeDesignator = settled.runtimeDesignator.get();
		// rontolisp:fetch is component-only: it is the spliced http.lisp defun over the
		// canon-lowered wasi:http user import. In Preview 1 mode it raises a compile
		// error (WasmFetchCompiler). await/futurep are generic future operations that
		// compile in every mode.
		// EH mode: the program uses a catching/cleanup form, so the module carries the
		// $lisp-cond exception tag, %error/%error-cond throw it (instead of a bare
		// unreachable) and every entry function converts an uncaught throw back into a
		// trap with a catch_all wrapper. A program without these forms is byte-identical
		// to a build that never knew about EH (the usesStringOp gating precedent). The
		// with-* macros and the usocket guard/with-* family count as triggers too: their
		// expansions
		// ride unwind-protect / handler-case on WASM now, so a program using them needs
		// the EH machinery --
		// and the host's exception-handling proposal (default-on since wasmtime 47).
		// asyncMode implies EH mode: the async entry's reject path and the
		// rejected-await re-signal throw on the $lisp-cond tag.
		// A cross-lambda return-from lowers to a throw/catch on a dedicated block-exit
		// tag,
		// so it forces EH mode (and the host's exception-handling proposal) exactly like
		// a
		// catching form. A program without one stays byte-identical and flag-free.
		// --report-locations outside it turns it on as well (entryReportOnly above).
		boolean ehMode = programUsesEhForm(program) || this.asyncMode || blockExitTag || entryReportOnly
				|| runtimeDispatchReports;
		if (ehMode && !reportsUncaught && !this.unreadReports) {
			// The pad below reads every escaping condition, but the expansion above ran
			// for a module that has none: its signals carry no message.
			throw new UncaughtReportUnforeseen();
		}
		this.catches = ehMode;
		// Whether the entry function gets the uncaught-condition landing pad. It writes
		// fd 2 through a %warn call the compiler SYNTHESIZES in pass 2, so it is a
		// producer of the reserved *error-output* handle that no scan of the user's text
		// can find -- and the --component narrowing below reads this same fact rather
		// than re-deriving one, so the two cannot drift apart.
		boolean uncaughtReportPad = WasmUncaughtReportCompiler.emittedFor(ehMode) && !outputSink;
		boolean uncaughtTrapPad = ehMode && outputSink;
		this.usesFailedFutures = ehMode && p1Futures;
		// Whether this module carries _arity_chk: it shifts userFuncBase(), so the
		// decision has to be made here, in front of pass 2, rather than beside the
		// dispatchers that call it. The site scan is deliberately loose -- the literal
		// (apply #'f list) sites live in bodies not yet compiled, and an INJECTED
		// wrapper can add one after this point -- so it asks only whether the program
		// mentions apply at all; a module that turns out to have no guarded site pays
		// one unreferenced function. A handler-case's :no-error clause counts its values
		// through it too. Where a thrown program-error has no representation
		// or no catcher (outside EH mode behind a handler landing pad) the guard traps
		// instead, as a dispatcher's no-match arm does there -- a wrong count is never
		// a silent bind (WasmRuntimeBuilder.buildArityChkBody). The SPREAD dispatcher of
		// a module that has none of these needs no slot: it is built after pass 2.
		this.emitsArityChk = usesApplyRuntime || programUsesSymbol(program, LispNames.APPLY) || bundlesWideDefuns
				|| bundlesWideLambdas || programUsesSymbol(program, ":NO-ERROR");
		// Whether this module carries _funcref (see emitsFuncref): decided here for
		// the same reason, over the same pre-pass program the registry gate reads.
		this.emitsFuncref = settled.runtimeFunctionBox.get() || usesEval;
		// Whether this module carries the JSON codec (see emitsJsonCodec).
		this.emitsJsonCodec = programUsesSymbol(program, LispNames.JSON_DECODE_INTERNAL_QUALIFIED)
				|| programUsesSymbol(program, LispNames.JSON_ENCODE_INTERNAL_QUALIFIED);
		this.emitsJsonSpan = programUsesSymbol(program, LispNames.JSON_SCAN_INTERNAL_QUALIFIED);
		// The instance layouts this module bakes (null: every one), decided here because
		// the gate below reads them, and baked in front of Pass 2a.
		java.util.@Nullable Set<String> bakedLayoutTags = this.usesInstances ? usedLayoutTags(settled, closRegistry,
				usesEval || usesRead, readsUnboundGlobal, restartMode, unforeseenInstances) : java.util.Set.of();
		// Whether this module carries _undefined_function: for a name fmakunbound
		// retired,
		// and for a direct call of a name no definition has (WasmFunctionCallCompiler's
		// call-time stub) wherever the throw can be the typed undefined-function -- its
		// layout baked -- since elsewhere the stub's own message-only signal reports the
		// same. Deliberately loose like emitsArityChk: the undefined calls are found in
		// bodies not yet compiled.
		boolean typedUndefinedFunction = this.usesInstances && (bakedLayoutTags == null
				|| bakedLayoutTags.contains(LispLayout.CLASS_TAG_PREFIX + ClosRegistry.UNDEFINED_FUNCTION_CLASS_NAME));
		this.emitsUndefinedFunction = ehMode
				&& (programUsesSymbol(program, LispNames.FMAKUNBOUND) || typedUndefinedFunction);
		// The rontolisp:tcp-* built-ins are spliced defuns the same way: sockets.lisp
		// over a wit-imported wasi:sockets@0.3.0 under --component (an ordinary user
		// import -- the base variant; the dedicated sockets blob variant and its
		// hand-written adapter are gone), runner-sockets.lisp over the runner's rltcp
		// imports on a --native module. A plain Preview 1 module compiles each call to
		// a call-time error (WasmExprCompiler). fetch + tcp and serve + tcp compose:
		// both are just user imports of different interfaces.
		// The nodes two literals of the program reach: one object across their sites
		// (.kb/quoted-data.md), so the sites have to be known before any body compiles.
		am.ik.rontolisp.compiler.QuotedSharing quotedSharing = settled.quotedSharing.get().orElse(null);
		// Pass 1: Collect defun declarations and top-level expressions. Lisp-2: only a
		// real (defun ...) form defines a function; a top-level (setq name (lambda ...))
		// binds a variable to a closure like any other setq.
		List<DefunDecl> defuns = new ArrayList<>();
		// Each source defun's defining form, for --report-locations: the definition line
		// a frame reports under =function (WasmUncaughtLocations).
		Map<DefunDecl, LispVal> defunForms = new IdentityHashMap<>();
		List<LispVal> topLevelExprs = new ArrayList<>();
		// (rontolisp:wasm-export ...) directives: collected here and turned into
		// host-callable
		// export
		// wrappers below. They produce no code in the _start body. In component mode the
		// scalar wrappers are additionally lifted into component-model exports
		// (WasmComponentBuilder).
		List<WasmExportCompiler.Decl> exportDecls = new ArrayList<>();
		// (rontolisp:wasm-import ...) directives: each becomes a Lisp-callable wrapper
		// registered like a top-level defun (Preview 1 only; rejected in component
		// mode), calling the imported host function through a placeholder index that
		// the WasmImportInjector post-pass resolves.
		List<WasmImportCompiler.Decl> importDecls = new ArrayList<>();
		// (rontolisp::%component-import ...) forms (the --component lowering of
		// rontolisp:wit-import): each bound WIT function becomes a synthetic defun whose
		// body marshals through the canonical ABI, and the interface becomes a
		// component-level import wired by WasmComponentBuilder (canon lower).
		List<WasmComponentImportCompiler.Import> componentImports = new ArrayList<>();
		for (LispVal expr : program) {
			if (expr instanceof LispCons cons && cons.car() instanceof LispSymbol sym
					&& LispNames.DEFUN.equals(sym.name())) {
				DefunDecl decl = extractSetqLambda(LispMacroExpander.expandDefun(cons), specialVars);
				defuns.add(decl);
				defunForms.put(decl, cons);
			}
			else if (WasmExportCompiler.isExportForm(expr)) {
				exportDecls.add(WasmExportCompiler.parse((LispCons) expr));
			}
			else if (am.ik.rontolisp.compiler.JvmExportDirective.isExportForm(expr)) {
				// rontolisp:jvm-export declares a typed Java entry point for the JVM
				// backend; on WASM it is a no-op, exactly as wasm-export is on the JVM.
			}
			else if (WasmImportCompiler.isImportForm(expr)) {
				WasmImportCompiler.Decl decl = WasmImportCompiler.parse((LispCons) expr);
				if (WasmImportCompiler.usesExtern(decl)) {
					if (this.component) {
						throw new UnsupportedOperationException("rontolisp:wasm-import :extern is a core-module"
								+ " boundary type; a component has no host reference to hand it, in " + expr.print());
					}
					this.usesHostRefs = true;
				}
				importDecls.add(decl);
			}
			else if (WasmComponentImportCompiler.isComponentImportForm(expr)) {
				componentImports.add(WasmComponentImportCompiler.parse((LispCons) expr));
			}
			else {
				topLevelExprs.add(expr);
			}
		}
		// a component's memory is the adapter's, but for the reactor component's
		WasmExportCompiler.checkNames(exportDecls, !this.component || this.noWasi, this.component && !this.serve);
		// _start drops every top-level form's value, so a form that is nothing BUT a
		// value has nothing to emit. The resolvers leave these behind in bulk -- an
		// in-package/defpackage directive resolves to a quoted symbol, an unselected
		// eval-when to nil (compiler/ToplevelStatements,
		// .kb/toplevel-statement-values.md).
		topLevelExprs = ToplevelStatements.prune(topLevelExprs);
		// Two independently spliced libraries can bind the SAME interface (each in its
		// own %-package). Merge them into one import per
		// interface so the component-level wiring sees a single instance -- the two
		// packages'
		// wrappers stay distinct defuns (their duplicate core imports of the same host
		// function are legal and both resolve to the one lowered instance export). A
		// program
		// with no such overlap is unchanged (merge is a no-op), so every existing
		// component
		// stays byte-identical.
		componentImports = WasmComponentImportCompiler.mergeByIface(componentImports);
		// An interface whose resources another one uses must be imported first (its
		// instance is what the dependent's instance type aliases the resource out of).
		// Sorted HERE, once, so the component wiring, the synthesized core instances, the
		// core module's import fields and its instantiation arguments cannot disagree.
		componentImports = WasmComponentImportCompiler.inDependencyOrder(componentImports);
		if (!importDecls.isEmpty() && this.component) {
			throw new UnsupportedOperationException(
					"rontolisp:wasm-import is not supported with --component (Preview 1 core modules only)");
		}
		// A --no-wasi core module's host is the generated glue, which lifts and lowers
		// the
		// canonical ABI itself: the same marshalling wrappers, their imports left in the
		// module's import section for the glue to answer (compiler/HostGlueEmitter). Any
		// other core module's host is a WASI runtime, which answers none of them.
		if (!componentImports.isEmpty() && !this.component && !this.noWasi) {
			throw new UnsupportedOperationException("the canonical-ABI import lowering requires --component, or a"
					+ " --no-wasi core module, whose host is the --emit-js-glue glue");
		}
		// The canonical wrappers stage on the bump heap with an absolute pop, which two
		// overlapped extents cannot share (the reason --component refuses the flag too).
		if (!componentImports.isEmpty() && this.reentrant) {
			throw new UnsupportedOperationException("--reentrant does not compose with an import through the"
					+ " canonical ABI (the WIT interface '" + componentImports.get(0).ifaceId() + "', which the flat"
					+ " set does not carry): its wrappers stage arguments on the bump heap that overlapped calls"
					+ " would share; drop --reentrant");
		}
		// The one shared enforcement point of the --no-wasi contract on this path: a
		// reactor component imports NOTHING, and every WIT interface binding -- a user
		// rontolisp:wit-import or a wasi:*-binding library splice the CLI failed to
		// gate -- would become a component-level instance import.
		if (!componentImports.isEmpty() && this.component && this.noWasi) {
			throw new UnsupportedOperationException(
					"--no-wasi asks for a component that imports nothing, but the program binds the WIT interface '"
							+ componentImports.get(0).ifaceId()
							+ "' (rontolisp:wit-import); drop --no-wasi or the import");
		}
		// A resource of an interface the world does not export, which its exports name,
		// is the component's import -- of that interface, for the type -- and its handle
		// the integer a wit-import binding takes: the interface joins the imports, an
		// interface the program binds nothing of as its types alone.
		List<WitExportSignature.Imported> exportImports = WitExportSignature.importedResources(exportDecls);
		if (!exportImports.isEmpty() && (!this.component || this.noWasi || this.serve)) {
			WitExportSignature.Imported first = exportImports.get(0);
			throw new UnsupportedOperationException(
					first.at() + ": the world's exports name the resource '" + first.types().get(0) + "' of "
							+ first.ifaceId() + ", which the component imports with that interface: "
							+ (this.component && this.noWasi
									? "--no-wasi asks for a component that imports nothing; drop --no-wasi"
									: "only a component carries it (--component)"));
		}
		componentImports = WasmComponentImportCompiler.withExportUses(componentImports, exportImports);
		// Whether a literal :string argument may be staged straight into linear memory
		// at its call site (see emitsLitStage): asked of the DIRECTIVES, in front of
		// pass 2, because the helper's presence shifts userFuncBase().
		this.emitsLitStage = !this.reentrant
				&& importDecls.stream().anyMatch(WasmImportCompiler::canLowerLiteralCallSite);
		// Filled in by the lowered call sites themselves (Ctx.litStageBytes) and read by
		// the static layout below, which reserves exactly the widest site's regions.
		int[] litStageBytes = new int[1];
		// Register each import as a synthetic defun so ordinary calls, #'name, funcall
		// and eval all reach it through the regular defun machinery; Pass 2a swaps in
		// the marshalling wrapper body instead of compiling the (empty) Lisp body.
		Map<String, WasmImportCompiler.Decl> importWrappers = new LinkedHashMap<>();
		for (WasmImportCompiler.Decl decl : importDecls) {
			boolean duplicate = importWrappers.containsKey(decl.name())
					|| defuns.stream().anyMatch(d -> d.name.equals(decl.name()));
			if (duplicate) {
				throw new UnsupportedOperationException(
						"rontolisp:wasm-import name collides with an existing function: " + decl.name());
			}
			List<String> paramNames = new ArrayList<>();
			// lispArity, not the declared parameter count: a :returns :bytes import takes
			// one extra trailing argument, the caller-passed receive buffer.
			for (int i = 0; i < WasmImportCompiler.lispArity(decl); i++) {
				paramNames.add("%wasm-import-p" + i);
			}
			importWrappers.put(decl.name(), decl);
			defuns.add(new DefunDecl(decl.name(), paramNames, false, List.of()));
		}
		// Component-import bindings register the same way: a synthetic defun per bound
		// WIT function (Pass 2a reserves the body slot; the canonical-ABI marshalling
		// body is filled in once the memory-helper indices are known).
		Map<String, WasmComponentImportCompiler.Decl> componentImportWrappers = new LinkedHashMap<>();
		for (WasmComponentImportCompiler.Import imported : componentImports) {
			for (WasmComponentImportCompiler.Decl decl : imported.decls()) {
				boolean duplicate = componentImportWrappers.containsKey(decl.lispName())
						|| defuns.stream().anyMatch(d -> d.name.equals(decl.lispName()));
				if (duplicate) {
					throw new UnsupportedOperationException(
							"rontolisp:wit-import name collides with an existing function: " + decl.lispName());
				}
				List<String> paramNames = new ArrayList<>();
				for (int i = 0; i < WasmComponentImportCompiler.lispArity(decl); i++) {
					paramNames.add("%component-import-p" + i);
				}
				componentImportWrappers.put(decl.lispName(), decl);
				defuns.add(new DefunDecl(decl.lispName(), paramNames, false, List.of()));
			}
		}
		// A resource drop binds the same way, and takes the handle as its one parameter.
		// It follows the function bindings in the placeholder ordinal space, so the two
		// maps are walked in this order everywhere below.
		Map<String, WasmComponentImportCompiler.Drop> componentDropWrappers = new LinkedHashMap<>();
		for (WasmComponentImportCompiler.Import imported : componentImports) {
			for (WasmComponentImportCompiler.Drop drop : imported.drops()) {
				boolean duplicate = componentDropWrappers.containsKey(drop.lispName())
						|| componentImportWrappers.containsKey(drop.lispName())
						|| defuns.stream().anyMatch(d -> d.name.equals(drop.lispName()));
				if (duplicate) {
					throw new UnsupportedOperationException(
							"rontolisp:wit-import name collides with an existing function: " + drop.lispName());
				}
				componentDropWrappers.put(drop.lispName(), drop);
				defuns.add(new DefunDecl(drop.lispName(), List.of("%component-import-p0"), false, List.of()));
			}
		}
		// An async built-in binds the same way. It follows the drops in the placeholder
		// ordinal space, so the three maps are walked in this order everywhere below.
		Map<String, WasmComponentImportCompiler.Async> componentAsyncWrappers = new LinkedHashMap<>();
		for (WasmComponentImportCompiler.Import imported : componentImports) {
			for (WasmComponentImportCompiler.Async async : imported.asyncs()) {
				boolean duplicate = componentAsyncWrappers.containsKey(async.lispName())
						|| componentDropWrappers.containsKey(async.lispName())
						|| componentImportWrappers.containsKey(async.lispName())
						|| defuns.stream().anyMatch(d -> d.name.equals(async.lispName()));
				if (duplicate) {
					throw new UnsupportedOperationException(
							"rontolisp:wit-import name collides with an existing function: " + async.lispName());
				}
				List<String> paramNames = new ArrayList<>();
				for (int i = 0; i < WasmComponentImportCompiler.lispArity(async); i++) {
					paramNames.add("%component-import-p" + i);
				}
				componentAsyncWrappers.put(async.lispName(), async);
				defuns.add(new DefunDecl(async.lispName(), paramNames, false, List.of()));
			}
		}
		// An async func member binds TWO wrappers -- the start (async-lowered call,
		// returning the (packed . retptr) token) and the lift (result lift out of the
		// return area, called by _subtask_future / the scheduler once the subtask has
		// returned) -- registered like the other synthetic defuns, after the async
		// built-ins in the placeholder ordinal space.
		// A call started and waited on with no scheduler (<member>-start /
		// <member>-wait) binds a wait wrapper in the lift's place.
		Map<String, WasmComponentImportCompiler.AsyncCall> componentCallStartWrappers = new LinkedHashMap<>();
		Map<String, WasmComponentImportCompiler.AsyncCall> componentCallLiftWrappers = new LinkedHashMap<>();
		Map<String, WasmComponentImportCompiler.AsyncCall> componentCallWaitWrappers = new LinkedHashMap<>();
		for (WasmComponentImportCompiler.Import imported : componentImports) {
			for (WasmComponentImportCompiler.AsyncCall call : imported.calls()) {
				List<String> wrapperNames = new ArrayList<>(List.of(call.startName()));
				if (call.liftName() != null) {
					wrapperNames.add(call.liftName());
				}
				if (call.waitName() != null) {
					wrapperNames.add(call.waitName());
				}
				for (String wrapperName : wrapperNames) {
					boolean duplicate = componentCallStartWrappers.containsKey(wrapperName)
							|| componentCallLiftWrappers.containsKey(wrapperName)
							|| componentCallWaitWrappers.containsKey(wrapperName)
							|| componentAsyncWrappers.containsKey(wrapperName)
							|| componentDropWrappers.containsKey(wrapperName)
							|| componentImportWrappers.containsKey(wrapperName)
							|| defuns.stream().anyMatch(d -> d.name.equals(wrapperName));
					if (duplicate) {
						throw new UnsupportedOperationException(
								"rontolisp:wit-import name collides with an existing function: " + wrapperName);
					}
				}
				List<String> startParams = new ArrayList<>();
				for (int i = 0; i < WasmComponentImportCompiler.lispArity(call); i++) {
					startParams.add("%component-import-p" + i);
				}
				componentCallStartWrappers.put(call.startName(), call);
				defuns.add(new DefunDecl(call.startName(), startParams, false, List.of()));
				if (call.liftName() != null) {
					componentCallLiftWrappers.put(call.liftName(), call);
					defuns.add(new DefunDecl(call.liftName(), List.of("%component-import-p0"), false, List.of()));
				}
				if (call.waitName() != null) {
					componentCallWaitWrappers.put(call.waitName(), call);
					defuns.add(new DefunDecl(call.waitName(), List.of("%component-import-p0"), false, List.of()));
				}
			}
		}
		// A task-return built-in binds the same way (one parameter: the result value).
		Map<String, WasmComponentImportCompiler.TaskReturn> componentTaskReturnWrappers = new LinkedHashMap<>();
		for (WasmComponentImportCompiler.Import imported : componentImports) {
			for (WasmComponentImportCompiler.TaskReturn tr : imported.taskReturns()) {
				boolean duplicate = componentTaskReturnWrappers.containsKey(tr.lispName())
						|| componentCallStartWrappers.containsKey(tr.lispName())
						|| componentCallLiftWrappers.containsKey(tr.lispName())
						|| componentCallWaitWrappers.containsKey(tr.lispName())
						|| componentAsyncWrappers.containsKey(tr.lispName())
						|| componentDropWrappers.containsKey(tr.lispName())
						|| componentImportWrappers.containsKey(tr.lispName())
						|| defuns.stream().anyMatch(d -> d.name.equals(tr.lispName()));
				if (duplicate) {
					throw new UnsupportedOperationException(
							"rontolisp:wit-import name collides with an existing function: " + tr.lispName());
				}
				componentTaskReturnWrappers.put(tr.lispName(), tr);
				defuns.add(new DefunDecl(tr.lispName(), List.of("%component-import-p0"), false, List.of()));
			}
		}
		// A :s-expr export parameter parses host-provided text with the embedded reader,
		// so
		// force the reader runtime on (FUNC_READ_EXPR must be a real body, not a stub).
		// Applies to Preview 1 / no-wasi and component non-serve;
		// serve mode's synthetic %http-dispatch export is :string-only.
		boolean exportNeedsReader = !(this.component && this.serve) && exportDecls.stream()
			.anyMatch(d -> d.paramTypes().contains(am.ik.rontolisp.compiler.BoundaryType.S_EXPR));
		// An :s-expr import result likewise parses host-provided text at runtime.
		boolean importNeedsReader = importDecls.stream().anyMatch(WasmImportCompiler::needsReader);
		if (exportNeedsReader || importNeedsReader) {
			usesRead = true;
		}
		// The intern built-in canonicalizes through the reader runtime's _intern (so a
		// runtime-interned symbol's offset matches literals in env lookups); it forces
		// the real _intern body without pulling in the rest of the reader.
		// uiop:symbol-call lowers to (funcall (intern ...) ...) inside the expression
		// compiler, after this scan -- its pre-lowering spelling counts.
		// A computed find-symbol (call position or the reference-gated #' wrapper)
		// lowers to intern, so it needs the _intern runtime too, and so does a (setf
		// place) function name built at run time (%setf-function-symbol). Each of
		// INTERN_SITES is a package-error site as well: the #'intern wrapper the gate
		// injects constructs one.
		boolean usesIntern = usesRead || programUsesSymbol(program, LispNames.UIOP_SYMBOL_CALL)
				|| LispMacroExpander.INTERN_SITES.stream().anyMatch(SymbolCensus.of(program)::holds);

		// Whether a mutable CHARACTER VECTOR can exist at run time
		// (Ctx.charvecPossible). The question is decided by an ALLOWLIST -- the gate
		// closes only when every operator the program spells is one that provably
		// cannot make a string it was not given -- because a scan for the CONSTRUCTOR
		// spellings silently under-approximates: the constructors are introduced by
		// Pass 2 lowerings the source never names (measured 2026-09-12:
		// `(write-string "hello" t :start 1 :end 3)` and `(format t "~:d" 1000000)`
		// both reach _subseq_str through %subseq-runtime while naming neither, and a
		// constructor-name gate turned them into a cast-failure trap at the boundary).
		// An operator this list has never heard of therefore OPENS the gate.
		this.charvecPossible = usesEval || anyNameResolvable(program, usesRead, usesLoad)
				|| !charvecFreeProgram(program, defunNames(settled.nestedDefuns.get(), defuns));
		this.pairsJoined = defuns.stream().anyMatch(defun -> defun.name.startsWith(JAVA_RUN_TIME_PREFIX));

		// Inject built-in function wrappers (user defuns take priority)
		Set<String> userDefinedNames = new HashSet<>();
		for (DefunDecl defun : defuns) {
			userDefinedNames.add(defun.name);
		}
		// parse-integer is inlined on WASM (no helper), but read-from-string pulls in the
		// reader runtime (FUNC_READ_EXPR), emitted only when usesRead. Exclude each
		// wrapper
		// unless the program references the symbol so the wrapper and its helper stay
		// gated
		// together (parse-integer gated for symmetry with the JVM backend).
		Set<String> wrapperExcludes = new HashSet<>(BuiltinFunctionWrappers.WASM_UNSUPPORTED);
		if (!programUsesSymbol(program, LispNames.PARSE_INTEGER)) {
			wrapperExcludes.add(LispNames.PARSE_INTEGER);
		}
		if (!usesRead) {
			wrapperExcludes.add(LispNames.READ_FROM_STRING);
		}
		// fresh-line's wrapper would compile a _fresh_line_stream call, and with it the
		// line start every character write owes it, in a module that cannot reach the
		// wrapper.
		if (!(this.dynamic || usesEval || anyNameResolvable(program, usesRead, usesLoad) || settled.symbolBuilder.get()
				|| settled.freshLineNamed.get())) {
			wrapperExcludes.add(LispNames.FRESH_LINE);
		}
		// The intern wrapper body calls _intern_sym -> _intern, which is a stub unless
		// the program itself calls intern (usesIntern), so gate the wrapper the same way
		// as read-from-string.
		if (!usesIntern) {
			wrapperExcludes.add(LispNames.INTERN);
		}
		// Whether the symbol-name wrapper can be reached: only then does its computed
		// site make the module carry _intern (Ctx.symbolNameCompiled), as the shaker
		// drops it otherwise. A call compiles in place without it.
		final boolean anyValueLive = this.dynamic || usesEval || anyNameResolvable(program, usesRead, usesLoad);
		final boolean symbolNameValueLive = anyValueLive || settled.symbolNameNamed.get();
		// And whether the make-hash-table wrapper, injected with the group below, can:
		// only then does its site make a table the module may hold (Ctx.hashTableMade).
		final boolean makeHashTableValueLive = anyValueLive || programUsesSymbol(program, LispNames.MAKE_HASH_TABLE);
		// Hash-table wrappers compile inline hash code (and register maphash's arity-2
		// dispatch); only inject them when the program uses a hash table, gating the
		// whole
		// group together for symmetry with the JVM backend.
		if (!programUsesAnyHashOp(program)) {
			wrapperExcludes.addAll(BuiltinFunctionWrappers.HASH_FUNCTIONS);
		}
		// Fill-pointer array wrappers likewise: inject them only for array-using
		// programs, for symmetry with the JVM backend (where they reference the gated
		// array runtime helpers).
		if (!programUsesAnyArrayOp(program)) {
			wrapperExcludes.addAll(BuiltinFunctionWrappers.ARRAY_FILL_POINTER_FUNCTIONS);
		}
		// %seq-string is the concatenate 'string argument normalizer, not a first-class
		// value: inject it exactly when a lowering will call it
		// (.kb/concatenate-result-families.md).
		if (!usesSeqString) {
			wrapperExcludes.add(LispNames.SEQ_STRING);
		}
		// %seq-int-vector is the concatenate packed-vector builder, gated the same way,
		// and %seq-float-vector is its float twin on its own gate.
		if (!usesSeqIntVector) {
			wrapperExcludes.add(LispNames.SEQ_INT_VECTOR);
		}
		if (!usesSeqIntVectorConcat) {
			wrapperExcludes.add(LispNames.SEQ_INT_VECTOR_CONCAT);
		}
		if (!usesSeqFloatVector) {
			wrapperExcludes.add(LispNames.SEQ_FLOAT_VECTOR);
		}
		// #'error/#'cerror/#'signal/#'warn wrappers forward the datum only (lite), and
		// #'format renders via the runtime control renderer; inject each only when the
		// program takes the operator as a first-class value, so every other program
		// stays byte-identical (JVM gate mirrored). Condition :report lambdas live only
		// in the class registry (define-condition is rewritten out of the program) but
		// are re-injected by the error/signal expansions, so they count as references
		// too.
		Set<String> takenAsValues = new HashSet<>(settled.functionValues.get());
		takenAsValues.addAll(BuiltinFunctionWrappers.functionValueNames(closRegistry.conditionReports().values()));
		// A place (apply #'aref ...) / (apply #'svref ...) lowers lazily, during codegen
		// (WasmExprCompiler's SETF case), to a (function array-row-major-index) reference
		// no scan of the surface program above can see coming -- the scan has to be told,
		// the JVM gate mirrored.
		if (settled.arrayAccessorApplied.get()) {
			takenAsValues.add(LispNames.ARRAY_ROW_MAJOR_INDEX);
		}
		if (settled.sequenceTypeComputed.get()) {
			takenAsValues.add(LispNames.MAKE_SEQUENCE);
		}
		if (openAdmission.computedKey()) {
			takenAsValues.add(LispNames.OPEN);
		}
		for (String op : BuiltinFunctionWrappers.REFERENCE_GATED_FUNCTIONS) {
			if (!takenAsValues.contains(op)) {
				wrapperExcludes.add(op);
			}
		}
		// #'upgraded-complex-part-type wrapper probes (subtypep <var> 'real), which
		// compiles to the gated %subtypep-runtime -- inject it only when the program
		// takes the operator as a first-class value (the JVM complex-wrapper gate
		// mirrored).
		if (!takenAsValues.contains(LispNames.UPGRADED_COMPLEX_PART_TYPE)) {
			wrapperExcludes.add(LispNames.UPGRADED_COMPLEX_PART_TYPE);
		}
		// The defuns from here down are INJECTED runtime, not the user's program: the
		// built-in wrapper catalog and the shared sequence helpers. What they spell is no
		// name the program holds, in every program: recording which defuns they are is
		// what lets the name-registry gate below read the user's spellings only
		// (Ctx.injectedRuntimeBody).
		Set<String> injectedRuntimeDefuns = new HashSet<>();
		// gethash/find-symbol/... publish their second value only in a program that
		// names them as a designator.
		Set<String> designatedNames = new HashSet<>(settled.designatedFunctions.get());
		designatedNames
			.addAll(BuiltinFunctionWrappers.functionDesignatorNames(closRegistry.conditionReports().values()));
		if (openAdmission.computedKey()) {
			designatedNames.add(LispNames.OPEN);
		}
		Set<String> designatedProducers = BuiltinFunctionWrappers.designatedValueProducers(settled.formsRun.get(),
				designatedNames);
		// A keyword-taking built-in's value judges its keyword tail as the call does,
		// where the program can reach it: a wrapper no program reaches is compiled
		// still, and its check's strings would move every module's data.
		boolean anyWrapperReached = this.dynamic || usesEval || anyNameResolvable(program, usesRead, usesLoad);
		// A program compiled with no front end may have no *package* for the wrappers to
		// read.
		List<LispVal> generated = am.ik.rontolisp.compiler.FunctionValueWrappers.generate(userDefinedNames,
				wrapperExcludes, dataCalledNames, StreamDesignators.standardOutputBound(program, specialVars),
				leavesClUser && specialVars.contains(LispNames.PACKAGE_VAR));
		if (!anyWrapperReached && !settled.stringFunctionTaken.get()) {
			generated = BuiltinFunctionWrappers.withFreshStringWrapper(generated);
		}
		if (!anyWrapperReached && !settled.symbolBuilder.get() && !settled.mapNamed.get()) {
			generated = BuiltinFunctionWrappers.withoutMapDispatch(generated);
		}
		generated = BuiltinFunctionWrappers.withOpenAdmission(generated, openAdmission);
		if (usesEval) {
			generated = BuiltinFunctionWrappers.withPathnameChecks(generated);
		}
		java.util.function.Predicate<String> wrapperReached = name -> anyWrapperReached
				|| designatedNames.contains(name);
		List<LispVal> wrappers = BuiltinFunctionWrappers.withKeywordTailChecks(generated, wrapperReached);
		if (checksArguments) {
			// A built-in's function value checks what its call checks: the wrapper of a
			// name the program spells, or of any name where one can be resolved at run
			// time -- every other wrapper is shaken, and its checks would name rows of
			// the operator table it never reports.
			SymbolCensus spelled = SymbolCensus.of(program);
			wrappers = am.ik.rontolisp.compiler.OperandArgumentChecks.processWrappers(wrappers,
					name -> anyWrapperReached || spelled.holds(name));
		}
		if (LispMacroExpander.declaresMvSpill(program)) {
			// A wrapper is a function body like any other: its tail settles the
			// multiple-value channel (the defuns' tails were settled by
			// injectMvSpillGlobal, which ran before the wrappers existed).
			wrappers = LispMacroExpander.settleWrapperLambdas(
					am.ik.rontolisp.compiler.SymbolCellLookups.mark(wrappers, symbolAccess), designatedProducers);
		}
		final List<LispVal> finalWrappers = wrappers;
		// The pure scans of the program and the final wrappers run together where the
		// threads pay: each reads both lists alone.
		final List<LispVal> sharedProgram = program;
		SymbolCensus sharedNames = SymbolCensus.of(program);
		Object[] shared = ParallelScans.run(sharedProgram.size() + finalWrappers.size(),
				() -> LispMacroExpander.programUsesSort(sharedProgram)
						|| LispMacroExpander.programUsesSort(finalWrappers),
				() -> LispMacroExpander.sharesPositionRuntime(sharedProgram),
				() -> LispMacroExpander.sharesParseIntegerRuntime(sharedProgram),
				() -> LispMacroExpander.programUsesCopyList(sharedProgram)
						|| LispMacroExpander.programUsesCopyList(finalWrappers),
				() -> BuiltinFunctionWrappers.keywordCheckers(finalWrappers),
				() -> userDefinedNames.stream().anyMatch(LispMacroExpander.sequenceOpRuntimeNames()::contains)
						? List.<LispVal>of()
						: LispMacroExpander.sequenceOpRuntimeWrappers(sharedProgram, finalWrappers),
				() -> LispMacroExpander.programUsesSeqConversion(sharedProgram)
						|| LispMacroExpander.programUsesSeqConversion(finalWrappers),
				() -> LispMacroExpander.programUsesSequenceCheck(sharedProgram)
						|| LispMacroExpander.programUsesSequenceCheck(finalWrappers),
				() -> collectStreamChecks(sharedProgram, finalWrappers),
				() -> LispMacroExpander.programUsesStreamCheck(sharedProgram)
						|| LispMacroExpander.programUsesStreamCheck(finalWrappers)
						|| LispMacroExpander.programCallsPprintLogicalBlock(sharedProgram),
				() -> LispMacroExpander.programUsesSubseq(sharedProgram)
						|| LispMacroExpander.programUsesSubseq(finalWrappers),
				() -> LispMacroExpander.programUsesSet(sharedNames),
				() -> LispMacroExpander.programUsesComputedSymbolValue(sharedProgram),
				() -> LispMacroExpander.programCallsProgv(sharedProgram),
				() -> getfCallers(defuns, finalWrappers, wrapperReached),
				() -> usesStreamValues && LispMacroExpander.sharesCloseRuntime(sharedProgram),
				() -> LispMacroExpander.sharesClassDesignatorRuntime(sharedProgram),
				() -> LispMacroExpander.sharesClassOfRuntime(sharedProgram),
				() -> LispMacroExpander.programUsesCountCheck(sharedProgram, wrapperReached));
		boolean hasSort = (Boolean) shared[0];
		boolean sharesPosition = (Boolean) shared[1];
		boolean sharesParseInteger = (Boolean) shared[2];
		boolean hasCopyList = (Boolean) shared[3];
		@SuppressWarnings("unchecked")
		Set<String> keywordCheckers = (Set<String>) shared[4];
		keywordCheckers.addAll(ShadowedBuiltins.keywordCheckers(closRegistry));
		@SuppressWarnings("unchecked")
		List<LispVal> seqOpHelpers = (List<LispVal>) shared[5];
		boolean hasSeqConversion = (Boolean) shared[6];
		boolean hasSequenceCheck = (Boolean) shared[7];
		@SuppressWarnings("unchecked")
		Set<String> streamCheckOperators = (Set<String>) shared[8];
		boolean hasStreamCheck = (Boolean) shared[9];
		boolean hasSubseq = (Boolean) shared[10];
		boolean programSets = (Boolean) shared[11];
		boolean programComputedSymbolValue = (Boolean) shared[12];
		boolean programProgv = (Boolean) shared[13];
		@SuppressWarnings("unchecked")
		Set<String> getfCallers = (Set<String>) shared[14];
		boolean sharesClose = (Boolean) shared[15];
		boolean sharesClassDesignator = (Boolean) shared[16];
		boolean sharesClassOf = (Boolean) shared[17];
		boolean hasCountCheck = (Boolean) shared[18];
		// Their forms too, for the dynamically-bound collection under --reentrant: the
		// injected runtime is compiled like the program, so a parameter of it named like
		// a special binds it.
		List<LispVal> injectedForms = new ArrayList<>();
		for (LispVal wrapper : wrappers) {
			inject(wrapper, defuns, injectedRuntimeDefuns, injectedForms, specialVars);
		}
		int firstRuntime = defuns.size();
		// The shared merge sort, once per program that sorts -- from its own source or
		// from the #'sort wrapper just added, which is why this sits here beside the
		// other shared sequence helpers (.kb/sort.md). When it is absent
		// WasmExprCompiler keeps the inline sort.
		if (!userDefinedNames.contains(LispNames.SORT_RUNTIME) && hasSort) {
			inject(LispMacroExpander.sortRuntimeWrapper(), defuns, injectedRuntimeDefuns, injectedForms, specialVars);
		}
		// The shared position/find scan and parse-integer, once per program spelling two
		// sites of either, beside the sort (.kb/position-runtime.md). The wrappers are
		// not counted: every one is generated and few are reached, and a #'parse-integer
		// alone holds two sites. A wrapper's site calls the helper where it is there.
		// No array gate: the scan's body is a %position-scan form expanded with the
		// class's own.
		if (!userDefinedNames.contains(LispNames.POSITION_RUNTIME) && sharesPosition) {
			inject(LispMacroExpander.positionRuntimeWrapper(), defuns, injectedRuntimeDefuns, injectedForms,
					specialVars);
		}
		if (!userDefinedNames.contains(LispNames.PARSE_INTEGER_RUNTIME) && sharesParseInteger) {
			inject(LispMacroExpander.parseIntegerRuntimeWrapper(), defuns, injectedRuntimeDefuns, injectedForms,
					specialVars);
		}
		// The shared elt, which map, search and the like expand to as well: every site
		// calls it, and the tree shaker drops it where there is none.
		if (!userDefinedNames.contains(LispNames.ELT_RUNTIME) && this.optimize.eliminatesDeadCode()) {
			inject(LispMacroExpander.eltRuntimeWrapper(), defuns, injectedRuntimeDefuns, injectedForms, specialVars);
		}
		// The shared copy-list, once per program naming copy-list (its own source or a
		// #'copy-list wrapper body), for the same reason as the sort above.
		if (!userDefinedNames.contains(LispNames.COPY_LIST_RUNTIME) && hasCopyList) {
			inject(LispMacroExpander.copyListRuntimeWrapper(), defuns, injectedRuntimeDefuns, injectedForms,
					specialVars);
		}
		// The shared scan of a getf, where two sites or more would call it
		// (WasmExprCompiler.callsSharedGetf).
		if (!userDefinedNames.contains(LispNames.GETF_RUNTIME) && this.optimize.eliminatesDeadCode()
				&& (getfCallers.stream().anyMatch(wrapperReached.or(WasmLispCompiler::isImplementationName))
						|| this.optimize.prefersSizeOverSpeed() && LispMacroExpander.countGetfs(program) >= 2)) {
			inject(LispMacroExpander.getfRuntimeWrapper(), defuns, injectedRuntimeDefuns, injectedForms, specialVars);
		}
		// The keyword-tail check the wrappers of keyword-taking built-ins call; shaken
		// with them where no wrapper is reached.
		for (String checker : keywordCheckers) {
			inject(am.ik.rontolisp.macro.BuiltinKeywords.checkerRuntimeWrapper(checker), defuns, injectedRuntimeDefuns,
					injectedForms, specialVars);
		}
		if (!keywordCheckers.isEmpty()) {
			inject(am.ik.rontolisp.macro.BuiltinKeywords.pairRuntimeWrapper(), defuns, injectedRuntimeDefuns,
					injectedForms, specialVars);
		}
		// The shared subseq dispatch, once per program that calls subseq -- from its own
		// source or from a wrapper body just added, which is why this is here and not in
		// expandTopLevelDefinitions (.kb/subseq-runtime.md). No array gate: this backend
		// holds every representation unconditionally, so the helper is a strict
		// improvement wherever there is a caller, and WasmSubseqCompiler routes a site to
		// it exactly when it is present.
		//
		// The replace/fill/map-into runtimes sit beside it for the same reason (a
		// #'replace / #'fill wrapper body is a site of its own), and BEFORE it: their
		// bodies call subseq, so they count toward its gate
		// (.kb/sequence-op-runtimes.md).
		for (LispVal helper : seqOpHelpers) {
			inject(helper, defuns, injectedRuntimeDefuns, injectedForms, specialVars);
		}
		if (!userDefinedNames.contains(LispNames.SUBSEQ_RUNTIME)
				&& (hasSubseq || LispMacroExpander.programUsesSubseq(seqOpHelpers))) {
			inject(LispMacroExpander.subseqRuntimeWrapper(), defuns, injectedRuntimeDefuns, injectedForms, specialVars);
		}
		// The shared sequence conversions, once per program whose lowerings can
		// reach a literal coerce -- every generic sequence operator's dispatch does, and
		// most sites live in the wrapper bodies just added, so this sits beside the
		// subseq helper for the same reason. No array gate here either; the compilers'
		// coerce case routes a site to them exactly when they are present
		// (.kb/seq-conversion-runtime.md).
		if (!userDefinedNames.contains(LispNames.SEQ_TO_LIST) && hasSeqConversion) {
			List<LispVal> conversions = LispMacroExpander.seqConversionWrappers(true,
					!this.optimize.prefersSizeOverSpeed());
			if (LispMacroExpander.programRebuildsVector(sharedProgram)) {
				conversions.add(LispMacroExpander.simpleVectorConversionWrapper());
			}
			for (LispVal helper : conversions) {
				inject(helper, defuns, injectedRuntimeDefuns, injectedForms, specialVars);
			}
		}
		// The shared sequence check every %check-sequence site calls: one vectorp for the
		// whole module instead of one per site.
		if (!userDefinedNames.contains(LispNames.CHECK_SEQUENCE_RUNTIME)
				&& (hasSequenceCheck || LispMacroExpander.programUsesSequenceCheck(seqOpHelpers))) {
			inject(LispMacroExpander.checkSequenceRuntimeWrapper(), defuns, injectedRuntimeDefuns, injectedForms,
					specialVars);
		}
		// The check of a count that every %check-count site calls.
		if (hasCountCheck && !userDefinedNames.contains(LispNames.CHECK_COUNT_RUNTIME)) {
			inject(LispMacroExpander.checkCountRuntimeWrapper(), defuns, injectedRuntimeDefuns, injectedForms,
					specialVars);
		}
		// The shared check every %check-stream site calls, one streamp for the module. A
		// program with no stream value keeps raw handles for the string streams its
		// reports open, which are records: an integer is refused.
		if (hasStreamCheck) {
			inject(usesStreamValues
					? LispMacroExpander.checkStreamValueRuntimeWrapper(
							programUsesSymbol(program, LispNames.MAKE_SYNONYM_STREAM), ehMode && hasLandingPad,
							resolvesStreamDesignators)
					: LispMacroExpander.checkStreamRuntimeWrapper(LispNames.STREAM_HANDLE_P_QUALIFIED, false), defuns,
					injectedRuntimeDefuns, injectedForms, specialVars);
			if (usesStreamValues) {
				inject(LispMacroExpander.checkAnyStreamRuntimeWrapper(), defuns, injectedRuntimeDefuns, injectedForms,
						specialVars);
			}
			if (resolvesStreamDesignators) {
				inject(LispMacroExpander.checkFormatDestinationRuntimeWrapper(
						streamChecks.rebound().contains(LispNames.STANDARD_OUTPUT_VAR)), defuns, injectedRuntimeDefuns,
						injectedForms, specialVars);
			}
		}
		// The shared helpers injected above and below are called only from the sites the
		// compiler lowers onto them, never through a designator: no dispatcher case
		// (registryFuncIds), so a program whose names resolve at run time does not
		// keep one alive that no reachable site calls. A symbol-function forwarder is
		// called only from direct call sites the same way: a designator of its name
		// resolves through GLOBAL_FENV, and a registry row would answer the forwarder
		// before the setf ran.
		Set<String> callOnlyRuntimes = new HashSet<>(fenvForwarders);
		defuns.subList(firstRuntime, defuns.size()).forEach(helper -> callOnlyRuntimes.add(helper.name));
		// What every landing pad reads its condition with. A pad has the instance
		// representation on, and a module without a pad drops the function again.
		if (ehMode && this.usesInstances && !this.handlersReadNoClass) {
			inject(WasmHandlerCaseCompiler.payloadConditionRuntime(this.unreadReports), defuns, injectedRuntimeDefuns,
					injectedForms, specialVars);
			callOnlyRuntimes.add(defuns.getLast().name);
		}
		boolean usesSet = programSets || LispMacroExpander.programUsesSet(injectedForms);
		// A computed symbol-value reads through the shared accessor injected with the
		// global set below (LispMacroExpander.dynamicFirstSymbolValue).
		boolean computedSymbolValue = programComputedSymbolValue
				|| LispMacroExpander.programUsesComputedSymbolValue(injectedForms)
				|| LispMacroExpander.programUsesComputedSymbolValue(closRegistry.conditionReports().values());
		boolean symbolValueShared = computedSymbolValue && !specialVars.isEmpty()
				&& !LispMacroExpander.definesRuntimeName(userDefinedNames, LispNames.SYMBOL_VALUE_DYNAMIC);
		// The shared progv runtime: a site hands its lists to %progv-bind, whose
		// per-name dispatch is over the special set. When it is absent a site spells the
		// loops inline (LispMacroExpander.expandProgvForCompile).
		if (programProgv && !LispMacroExpander.definesRuntimeName(userDefinedNames, LispNames.PROGV_BIND_RUNTIME)
				&& !LispMacroExpander.definesRuntimeName(userDefinedNames, LispNames.PROGV_UNBIND_RUNTIME)) {
			for (LispVal definition : LispMacroExpander.progvRuntime(specialVars, usesEval)) {
				inject(definition, defuns, injectedRuntimeDefuns, injectedForms, specialVars);
				callOnlyRuntimes.add(defuns.getLast().name);
			}
		}

		// Collect top-level global variables and give each its own module-level wasm
		// global (mut (ref null eq)), placed after GLOBAL_ENV/GLOBAL_FENV (indices 2+).
		// A reference compiles to global.get from any function body, so a defun/lambda
		// can read a defvar/defparameter global. Indices follow declaration order.
		// A SequencedSet for the same reason specialVars below is one: this set's
		// iteration order assigns the module-global indices
		// (.kb/emitted-output-determinism.md).
		SequencedSet<String> globals = GlobalVarCollector.collect(topLevelExprs);
		// A defun nested in a top-level defun's BODY needs the same store: it lowers to
		// (setq name (lambda ...)) like every other non-top-level defun, and a top-level
		// defun is not among topLevelExprs, so this is the one spelling collect() cannot
		// see.
		globals.addAll(settled.nestedInDefuns.get());
		// Both spellings of a non-top-level defun, for the call sites: the function value
		// of such a name is only ever in its global variable, so a call and a #'name have
		// to reach the variable before the --dynamic late-binding fallback does.
		Set<String> nestedDefunNames = settled.nestedDefuns.get();
		// Special (dynamically bound) variables, collected before Pass 1, need the same
		// module-global backing store (a let of a special save/restores over it), so
		// union them in before indices are assigned; a let/let* of one of these names
		// becomes a dynamic binding (WasmLetCompiler).
		globals.addAll(specialVars);
		// The standard stream variables' defaults are stream VALUES
		// (StreamDesignators), so a program that names one reads it from a module global
		// seeded once: a read that built the value afresh would answer a new object
		// each time, and (eq *standard-output* *standard-output*) would be false.
		for (String streamVar : StreamDesignators.standardStreamDefaults().keySet()) {
			if (programUsesSymbol(program, streamVar)) {
				globals.add(streamVar);
			}
		}
		// A name a function body or a top-level form assigns with no lexical binding in
		// scope is a global, as on the interpreter and in SBCL. Last, so a name already a
		// global (a special a local declaration proclaims) keeps its place and a program
		// with none its indices.
		globals.addAll(settled.freeAssigned.get());
		// A name read that nothing defines, after every other global for the same reason.
		undefinedGlobals.removeAll(globals);
		globals.addAll(undefinedGlobals);
		// The shared close, once per program spelling two sites
		// (.kb/read-load-streams.md, "A stream is a VALUE, not a handle"): here because
		// its check reads which standard streams are globals. The wrappers are not
		// counted, as for the shared position scan.
		if (!userDefinedNames.contains(LispNames.CLOSE_RUNTIME) && sharesClose) {
			inject(LispMacroExpander.closeRuntimeWrapper(
					globals.contains(LispNames.STANDARD_OUTPUT_VAR) || globals.contains(LispNames.STANDARD_INPUT_VAR)),
					defuns, injectedRuntimeDefuns, injectedForms, specialVars);
			callOnlyRuntimes.add(defuns.getLast().name);
		}
		// The shared class designator, and what a class-of does with it, each once per
		// program spelling two sites (.kb/clos.md, "MOP boundary").
		if (!userDefinedNames.contains(LispNames.CLASS_DESIGNATOR_RUNTIME) && sharesClassDesignator) {
			boolean synonymStreams = programUsesSymbol(program, LispNames.MAKE_SYNONYM_STREAM);
			inject(LispMacroExpander.classDesignatorRuntimeWrapper(synonymStreams, usesStreamValues, closRegistry),
					defuns, injectedRuntimeDefuns, injectedForms, specialVars);
			callOnlyRuntimes.add(defuns.getLast().name);
			if (sharesClassOf) {
				inject(LispMacroExpander.classOfRuntimeWrapper(synonymStreams, usesStreamValues, closRegistry), defuns,
						injectedRuntimeDefuns, injectedForms, specialVars);
				callOnlyRuntimes.add(defuns.getLast().name);
			}
		}
		// The one dispatch every access of a global by name goes through -- a computed
		// symbol-value, a set, the eval runtime's variable lookup and assignment -- here
		// because its arms are the FINAL global set. A program that only reads gets the
		// arms of its specials alone. When it is absent a site spells its dispatch
		// inline (LispMacroExpander.dynamicFirstSymbolValue / expandSetForCompile) and
		// eval reaches the mirror alone. The eval runtime goes through it only in a
		// program that runs forms through eval: the runtime is also switched on by
		// boundp, symbol-value, fboundp (and on the JVM by the Java, Objective-C and FFI
		// bridges), which reach no variable through it.
		boolean evalRunsForms = programUsesEval(program) || usesLoad || this.dynamic;
		boolean accessorStores = usesSet || evalRunsForms;
		if ((accessorStores || symbolValueShared) && !globals.isEmpty()
				&& !LispMacroExpander.definesRuntimeName(userDefinedNames, LispNames.GLOBAL_ACCESS_RUNTIME)) {
			for (LispVal segment : LispMacroExpander.globalAccessRuntime(specialVars, globals, accessorStores)) {
				inject(segment, defuns, injectedRuntimeDefuns, injectedForms, specialVars);
				callOnlyRuntimes.add(defuns.getLast().name);
			}
			if (symbolValueShared) {
				inject(LispMacroExpander.symbolValueDynamicRuntime(specialVars), defuns, injectedRuntimeDefuns,
						injectedForms, specialVars);
				callOnlyRuntimes.add(defuns.getLast().name);
			}
			if (usesSet && !LispMacroExpander.definesRuntimeName(userDefinedNames, LispNames.SET_GLOBAL_RUNTIME)) {
				inject(LispMacroExpander.setGlobalRuntime(globals), defuns, injectedRuntimeDefuns, injectedForms,
						specialVars);
				callOnlyRuntimes.add(defuns.getLast().name);
			}
		}
		if (userDefinedNames.contains(LispNames.EVAL_SPECIAL_LET)) {
			inject(LispMacroExpander
				.compiledSpecialRuntime(SpecialVarCollector.withoutLocallyDeclared(specialVars, program)), defuns,
					injectedRuntimeDefuns, injectedForms, specialVars);
			callOnlyRuntimes.add(defuns.getLast().name);
		}
		if (evalRunsForms) {
			Set<String> conditionalNames = new HashSet<>(namespaceNestedDefuns);
			conditionalNames.addAll(redefinedDefuns);
			if (programUsesSymbol(program, LispNames.FMAKUNBOUND) && RedefinedDefuns.writesComputedNames(program)) {
				conditionalNames.addAll(userDefinedNames);
			}
			// The entry, which the eval runtime finds by name, then what finds the
			// function's name, which only it and the macro table call.
			List<LispVal> evalSetfRuntime = LispMacroExpander.evalSetfRuntime(userDefinedNames, conditionalNames,
					usesIntern);
			for (int i = 0; i < evalSetfRuntime.size(); i++) {
				inject(evalSetfRuntime.get(i), defuns, injectedRuntimeDefuns, injectedForms, specialVars);
				if (i > 0) {
					callOnlyRuntimes.add(defuns.getLast().name);
				}
			}
		}
		// The symbol a (setf name) function is stored under, made by one function where
		// the program makes two: the evaluator's defun makes one.
		if (usesIntern && LispMacroExpander.setfFunctionSymbolSites(program)
				+ LispMacroExpander.setfFunctionSymbolSites(injectedForms) + (evalRunsForms ? 1 : 0) >= 2) {
			inject(LispMacroExpander.setfFunctionSymbolWrapper(), defuns, injectedRuntimeDefuns, injectedForms,
					specialVars);
			callOnlyRuntimes.add(defuns.getLast().name);
		}
		// The specials only a binding or an assignment gives a value
		// (SpecialVarCollector.collectValueless): _start seeds their module global with
		// the UNBOUND marker, a store overwrites it, a binding saves and restores it like
		// any value, and a read of it signals the unbound-variable naming the variable
		// (Ctx.unboundGlobals, WasmExprCompiler.compileSymbolRef) -- what the
		// interpreter's read does. The dynamically bound ones whose bound-ness the
		// program probes answer boundp from their variable instead of the eval mirror,
		// which no binding writes (Ctx.probedUnboundGlobals); a computed boundp
		// dispatches its name over them through one shared runtime. Without the mirror,
		// every global a literal boundp names and no definer gives a value carries its
		// bound-ness the same way.
		List<LispVal> compiledForms = new ArrayList<>(program);
		compiledForms.addAll(injectedForms);
		List<LispVal> probedForms = new ArrayList<>(compiledForms);
		probedForms.addAll(closRegistry.conditionReports().values());
		SequencedSet<String> probedUnboundGlobals = SpecialVarCollector.collectProbedValueless(probedForms,
				specialVars);
		@Nullable SequencedSet<String> boundSpecials = probedUnboundGlobals.isEmpty() && !this.reentrant ? null
				: SpecialVarCollector.collectDynamicallyBound(compiledForms, specialVars);
		if (boundSpecials != null) {
			probedUnboundGlobals.retainAll(boundSpecials);
		}
		if (!usesEval && programUsesSymbol(program, LispNames.BOUNDP)) {
			probedUnboundGlobals
				.addAll(GlobalVarCollector.collectProbedUnbound(probedForms, program, globals, guardedDefvars));
			LispMacroExpander.requireBoundpOffMirror(compiledForms, probedUnboundGlobals);
		}
		Set<String> valued = SpecialVarCollector.valuedNames(injectedForms);
		valued.addAll(SpecialVarCollector.valuedNames(closRegistry.conditionReports().values()));
		valued.addAll(settled.valued.get());
		SequencedSet<String> unboundGlobals = SpecialVarCollector.valueless(valued, specialVars);
		unboundGlobals.addAll(probedUnboundGlobals);
		readBeforeStore.retainAll(globals);
		unboundGlobals.addAll(readBeforeStore);
		unboundGlobals.addAll(guardedDefvars);
		unboundGlobals.addAll(undefinedGlobals);
		// A progv short of values binds the symbols it has no value for to the marker
		// (LispNames.PROGV_UNBOUND), and any special can be one of them: in a program
		// that calls progv every read of a special is checked, the ones that start with a
		// value included -- which keep their plain start.
		SequencedSet<String> checkedGlobals = new LinkedHashSet<>(unboundGlobals);
		checkedGlobals.addAll(settled.unbindable.get());
		this.emitsUnboundVariable = ehMode && !checkedGlobals.isEmpty();
		if (!probedUnboundGlobals.isEmpty() && LispMacroExpander.programUsesComputedBoundp(probedForms)
				&& !LispMacroExpander.definesRuntimeName(userDefinedNames, LispNames.BOUNDP_DYNAMIC)) {
			for (LispVal segment : LispMacroExpander.boundpDynamicRuntime(probedUnboundGlobals, specialVars)) {
				inject(segment, defuns, injectedRuntimeDefuns, injectedForms, specialVars);
				callOnlyRuntimes.add(defuns.getLast().name);
			}
		}
		// --reentrant: the specials that are ever DYNAMICALLY BOUND get a slot in the
		// per-call task record (WasmDynVars); every other special keeps its plain
		// module-global read. The JVM hybrid's decision procedure, and the JVM's
		// contract with it: over-collection is only a read cost, under-collection is a
		// compile-time throw at the binding site, never a silent process-global binding.
		Map<String, Integer> dynSlots = new LinkedHashMap<>();
		if (this.reentrant) {
			for (String name : Objects.requireNonNull(boundSpecials)) {
				dynSlots.put(name, dynSlots.size());
			}
		}
		Map<String, Integer> globalIndices = new HashMap<>();
		int nextGlobalIndex = GLOBAL_FENV + 1;
		for (String g : globals) {
			globalIndices.put(g, nextGlobalIndex++);
		}
		int globalCount = globals.size();
		// EH mode: the handler-depth counter global goes AFTER the user-variable
		// globals, so their indices are unchanged whether or not EH mode is on.
		int ehDepthGlobalIndex = ehMode ? GLOBAL_FENV + 1 + globalCount : -1;
		// asyncMode: the scheduler registry (a cons list of (waitable . (kind .
		// (future . data))) entries -- kind 0 = subtask, kind 1 = in-flight stream
		// read), the CURRENT task's waitable-set handle, the read-buffer free list,
		// the CURRENT task record (null at a synchronous boundary), the task-record
		// list of the callback driver and its id counter, and the next-turn list (the
		// futures of host calls that returned at once, settled by the scheduler's next
		// turn), after the EH depth counter (asyncMode implies ehMode). Every non-async
		// module is byte-identical to a build that never knew about them.
		int schedRegistryGlobalIndex = this.asyncMode ? ehDepthGlobalIndex + 1 : -1;
		int schedSetGlobalIndex = this.asyncMode ? ehDepthGlobalIndex + 2 : -1;
		int schedReadFreeGlobalIndex = this.asyncMode ? ehDepthGlobalIndex + 3 : -1;
		int currentTaskGlobalIndex = this.asyncMode ? ehDepthGlobalIndex + 4 : -1;
		int tasksGlobalIndex = this.asyncMode ? ehDepthGlobalIndex + 5 : -1;
		int taskSeqGlobalIndex = this.asyncMode ? ehDepthGlobalIndex + 6 : -1;
		int schedNextTurnGlobalIndex = this.asyncMode ? ehDepthGlobalIndex + 7 : -1;
		// The last global every mode below shares.
		int baseModeGlobalIndex = this.asyncMode ? schedNextTurnGlobalIndex
				: ehMode ? ehDepthGlobalIndex : GLOBAL_FENV + globalCount;
		// Serve mode and a reactor: the init-once flag (a mut i32 = 0) the handle
		// wrapper, or every export wrapper of a reactor, checks. Neither component lifts
		// `run`, so nothing else executes the top level (defvar/defparameter globals,
		// library state, user top-level forms); the first call runs _start under this
		// flag instead. Appended after every other global so any other output is
		// byte-identical (serve implies asyncMode, so its flag is where it always was).
		int initOnceGlobalIndex = this.serve || this.reactor ? baseModeGlobalIndex + 1 : -1;
		// The re-entry guard flag (a mut i32) of a module whose host import may suspend
		// (hostMaySuspend above): every export wrapper sets it on entry and clears it on
		// return, and a second entry -- a call arriving while the first is parked on the
		// suspended import -- traps at the boundary instead of interleaving over the bump
		// allocator and the shallow special bindings. Only when the module both can
		// suspend and exports something, so every other module is byte-identical.
		int lastModeGlobalIndex = initOnceGlobalIndex >= 0 ? initOnceGlobalIndex : baseModeGlobalIndex;
		// --reentrant retires the guard (overlap is the point) and instead -- when any
		// special is dynamically bound -- carries the CURRENT task record in a global of
		// its own, swapped by the export wrappers and around the suspending host calls
		// (WasmDynVars). Mutually exclusive with the guard, so they share the slot after
		// lastModeGlobalIndex.
		int reentryGuardGlobalIndex = hostMaySuspend && !exportDecls.isEmpty() && !this.reentrant
				? lastModeGlobalIndex + 1 : -1;
		int reentrantTaskGlobalIndex = this.reentrant && !dynSlots.isEmpty() ? lastModeGlobalIndex + 1 : -1;
		// The cached symbol t (built lazily by _t_sym) and the raw-local sentinel (a
		// private TYPE_CELL instance no user value can be ref.eq to; "shadow ==
		// sentinel" marks an unboxed local's raw i64 as authoritative -- null cannot
		// mark it, because nil IS null), always the LAST globals so every mode-gated
		// index above keeps its value. The sentinel is also the UNSUPPLIED marker of a
		// physical optional (WasmPhysicalArgs) and the UNBOUND marker a global's module
		// global holds while it has no value (Ctx.unboundGlobals), and
		// Ctx.tSymGlobalIndex() reads the t global as the one right before it.
		int tSymGlobalIndex = Math.max(Math.max(reentryGuardGlobalIndex, reentrantTaskGlobalIndex), lastModeGlobalIndex)
				+ 1;
		int rawSentinelGlobalIndex = tSymGlobalIndex + 1;
		// The live recursion depth of _hash, the one piece of state its depth cap needs
		// (its signature is fixed at ((ref null eq)) -> i32, and a hash-table call site
		// cannot pass a budget in). Emitted only for a hash-table-using program, so
		// every other module is byte-identical to a build that never knew the cap; if
		// the source scan under-predicts, _hash simply keeps its uncapped recursion.
		// Appended AFTER the two above for the same reason they are last.
		int hashDepthGlobalIndex = programUsesAnyHashOp(program) ? rawSentinelGlobalIndex + 1 : -1;
		// The other piece of state the cap needs: _hash's remaining WORK budget, which
		// the depth cap does not bound (a key with shared substructure has exponentially
		// many root-to-leaf paths, so 64 levels of them is astronomical). Refilled by the
		// outermost entry rather than restored on the way out, so it is the whole
		// traversal's. Present exactly when the depth global is, and beside it.
		int hashGasGlobalIndex = hashDepthGlobalIndex >= 0 ? hashDepthGlobalIndex + 1 : -1;
		// The live recursion depth of _equalp_key, capped for the same reason and by the
		// same rule. Emitted only for a program that writes a :test 'equalp table --
		// which is also the whole gate on the fold -- so every other module keeps the
		// globals it had. Last, after the two hash counters it sits beside.
		int equalpDepthGlobalIndex = usesEqualpHashTables ? hashGasGlobalIndex + 1 : -1;
		// And _equalp_key's work budget, the counterpart of the hash's: the fold BUILDS a
		// structure, so an unbudgeted walk of a shared key does not merely take
		// exponential time, it allocates exponential space.
		int equalpGasGlobalIndex = equalpDepthGlobalIndex >= 0 ? equalpDepthGlobalIndex + 1 : -1;
		// The head of an instance's equalp fold (WasmEqualpKeyRuntimeBuilder), a
		// (mut (ref null eq)) = null the fold fills with one cell on first use: a value
		// _equal compares by identity, so no key a program writes can match a fold that
		// starts with it. Only beside the fold of a program that can build an instance.
		int equalpMarkerGlobalIndex = equalpGasGlobalIndex >= 0 && this.usesInstances ? equalpGasGlobalIndex + 1 : -1;
		int lastEqualpGlobalIndex = equalpMarkerGlobalIndex >= 0 ? equalpMarkerGlobalIndex : equalpGasGlobalIndex;
		int lastHashGlobalIndex = lastEqualpGlobalIndex >= 0 ? lastEqualpGlobalIndex
				: hashGasGlobalIndex >= 0 ? hashGasGlobalIndex : rawSentinelGlobalIndex;
		// The identity-hash sequence _ihash draws from (WasmIdentityHashRuntimeBuilder):
		// present exactly when objects of the module carry the slot it fills. After the
		// equalp globals, so every other module keeps the globals it had.
		int identityHashSeqGlobalIndex = this.identitySlots.objects() ? lastHashGlobalIndex + 1 : -1;
		// The renderers' shared cycle guard (the wasm twin of RenderCycleGuard): the
		// current rendering path -- a TYPE_HASH_BUCKETS array lazily allocated by the
		// print branch -- and its depth. A value already on the path, or the frame past
		// RenderCycleGuard.MAX_RENDER_DEPTH, prints as "#" instead of exhausting the
		// wasm stack, and the cons arm's chain-cycle detection rides the same pair.
		// Unconditional -- the cons arm is in every module -- and
		// appended after the recursion counters for the same reason they are last.
		int lastCounterGlobalIndex = identityHashSeqGlobalIndex >= 0 ? identityHashSeqGlobalIndex : lastHashGlobalIndex;
		int renderPathGlobalIndex = lastCounterGlobalIndex + 1;
		int renderDepthGlobalIndex = lastCounterGlobalIndex + 2;
		// The operator register (WasmOperandTypes), EH mode only: outside it a
		// wrong-type operand traps with no message to name an operator in.
		int operandOpGlobalIndex = ehMode ? renderDepthGlobalIndex + 1 : -1;
		// The ended-stream latch (WasmFutureRuntimeBuilder.StreamLatch) of a module that
		// binds a component stream.read or stream.write. After the operator register, so
		// every module without either keeps the globals it had.
		boolean copiesComponentStream = componentAsyncWrappers.values()
			.stream()
			.anyMatch(async -> async.stream() && (async.op() == WasmComponentImportCompiler.AsyncOp.READ
					|| async.op() == WasmComponentImportCompiler.AsyncOp.WRITE
					|| async.op() == WasmComponentImportCompiler.AsyncOp.WRITE_BEHIND));
		int streamEndedGlobalIndex = copiesComponentStream
				? (operandOpGlobalIndex >= 0 ? operandOpGlobalIndex : renderDepthGlobalIndex) + 1 : -1;
		// The queues of the writes in flight (WasmStreamWriteBuilder), a global of each
		// alias with a -write-behind, right behind the latch such a module has.
		final List<WasmComponentImportCompiler.Async> streamWriters = componentAsyncWrappers.values()
			.stream()
			.filter(async -> async.op() == WasmComponentImportCompiler.AsyncOp.WRITE_BEHIND)
			.toList();
		this.writesStreamsBehind = this.asyncMode && !streamWriters.isEmpty();
		int streamLastGlobalIndex = streamEndedGlobalIndex >= 0 ? streamEndedGlobalIndex + streamWriters.size() : -1;
		// The count of the answers pending of a module whose call waited for in two
		// halves answers through the allocator
		// (WasmComponentImportCompiler.countsAnswersPending), a (mut i32) = 0. After the
		// ended-stream latch, so every module without one keeps the globals it had.
		int answersPendingGlobalIndex = WasmComponentImportCompiler
			.countsAnswersPending(componentCallWaitWrappers.values())
					? (streamLastGlobalIndex >= 0 ? streamLastGlobalIndex
							: operandOpGlobalIndex >= 0 ? operandOpGlobalIndex : renderDepthGlobalIndex) + 1
					: -1;
		// The quoted-datum constants (.kb/quoted-data.md): one (mut (ref null eq)) =
		// null per quoted aggregate the bodies compile, discovered DURING body
		// compilation, so they are appended after every fixed-index global above --
		// the render-guard pair included -- and nothing renumbers. A program with no
		// quoted aggregate allocates none and is byte-identical to a build that never
		// knew about them.
		int functionCellGlobalBase = (answersPendingGlobalIndex >= 0 ? answersPendingGlobalIndex
				: streamLastGlobalIndex >= 0 ? streamLastGlobalIndex
						: operandOpGlobalIndex >= 0 ? operandOpGlobalIndex : renderDepthGlobalIndex)
				+ 1;
		// The function-namespace cells (WasmFunctionCells), one (mut (ref null eq)) =
		// null
		// per name a literal reference reads, by each spelling that names it at compile
		// time: a generic on a lowered built-in shares its dispatcher's.
		Map<String, Integer> functionCellGlobals = new LinkedHashMap<>();
		for (String name : new java.util.TreeSet<>(fenvForwarders)) {
			functionCellGlobals.put(name, functionCellGlobalBase + functionCellGlobals.size());
		}
		for (String name : celledDefuns) {
			functionCellGlobals.putIfAbsent(name, functionCellGlobalBase + functionCellGlobals.size());
		}
		// At the size levels the cells of the functions can end as the elements of one
		// array, which one more global holds (WasmFunctionCells.numbered).
		final boolean numbersCells = this.optimize.prefersSizeOverSpeed() && this.emitsFuncref && !this.rawCoreForTest
				&& !fenvForwarders.containsAll(celledDefuns);
		final int cellArrayGlobal = functionCellGlobalBase + functionCellGlobals.size();
		final int functionCellGlobalCount = functionCellGlobals.size() + (numbersCells ? 1 : 0);
		shadowedDispatchers.forEach((generic, dispatcher) -> {
			Integer global = functionCellGlobals.get(dispatcher);
			if (global != null) {
				functionCellGlobals.put(generic, global);
			}
		});
		// The quoted-datum constants (.kb/quoted-data.md), continued: after the cells.
		QuoteGlobals quoteGlobals = new QuoteGlobals(functionCellGlobalBase + functionCellGlobalCount);
		quoteGlobals.sharing(quotedSharing);

		// Create string table. The page-6 component base exists to keep the static data
		// clear of the OTHER writers of the shared memory (the adapter's page-5 scratch,
		// the serve cabi window); a --no-wasi reactor has no adapter and owns its whole
		// memory, so it keeps the Preview 1 base and stops reserving 384 KB of address
		// space per instance.
		int dataBase = this.component && !this.noWasi ? COMPONENT_DATA_BASE_OFFSET : DATA_BASE_OFFSET;
		StringTable stringTable = new StringTable(dataBase, this.usesEqualpHashTables, this.identitySlots.tables());
		StringTable.StringEntry tSymEntry = stringTable.addBodyString("T");
		// Whether the operand landings can build a type-error (operandTypeErrorShape): a
		// handler landing pad bakes the class (usedLayoutTags) and forces the instance
		// representation on.
		boolean operandTypeErrorPossible = ehMode && hasLandingPad && this.usesInstances;
		// The operators taking a string or a symbol whose calls an EH-mode module checks
		// (compiler/OperandArgumentChecks): each the program's check sites name gets a
		// row, and SYMBOL its texts, so a module with none keeps its addresses.
		Map<String, am.ik.rontolisp.compiler.OperandTypes.Kind> argumentChecked = new java.util.TreeMap<>();
		if (ehMode) {
			program.forEach(form -> am.ik.rontolisp.compiler.OperandArgumentChecks.collectCheckedOperators(form,
					argumentChecked));
			wrappers.forEach(form -> am.ik.rontolisp.compiler.OperandArgumentChecks.collectCheckedOperators(form,
					argumentChecked));
			// The operators a site the lowerings build names
			// (OperandTypes.siteOperators):
			// progv's list checks, which land SYMBOL, and the string designator
			// coercions, which land a compound type -- one row each the program spells,
			// STRING's for a bare %string too.
			// file-length's is its check's, which a library's own call does not make, and
			// make-synonym-stream's its computed arm's.
			for (String site : am.ik.rontolisp.compiler.OperandTypes.siteOperators()) {
				boolean spelled = switch (site) {
					case LispNames.FILE_LENGTH -> programUsesSymbol(program, LispNames.CHECK_FILE_STREAM_INTERNAL);
					case LispNames.STRING ->
						programUsesSymbol(program, site) || programUsesSymbol(program, LispNames.STRING_RAW);
					case LispNames.MAKE_SYNONYM_STREAM -> LispMacroExpander.makesComputedSynonymStream(program);
					default -> programUsesSymbol(program, site);
				};
				if (spelled && !argumentChecked.containsKey(site)) {
					argumentChecked.put(site, am.ik.rontolisp.compiler.OperandTypes.siteKind(site));
				}
			}
		}
		// The _type_err_int/_type_err_num/_type_err_real texts, interned HERE -- before
		// any body compiles -- because the landing bodies are built after the data
		// segment's content is fixed. EH mode only: outside it all three bodies are a
		// bare `unreachable` that cites no bytes.
		WasmOperandTypes.Texts operandTexts = ehMode ? WasmOperandTypes.Texts.intern(stringTable,
				operandTypeErrorPossible, this.asyncMode || this.usesP1Streams,
				argumentChecked.containsValue(am.ik.rontolisp.compiler.OperandTypes.Kind.SYMBOL)) : null;
		// A program that can resolve ANY name at run time (eval, read, a runtime load,
		// --dynamic) can reach any built-in through it.
		boolean resolvesAnyName = this.dynamic || usesEval || anyNameResolvable(program, usesRead, usesLoad);
		final List<LispVal> spelledDivisions = program;
		// Whether a division by zero signals through _div_zero: EH mode, and an operator
		// that can divide by zero reachable (spelled, or resolvable at run time).
		// Elsewhere every division helper keeps its bytes and its trap, so an EH-mode
		// program that never divides is byte-identical to one built before the landing.
		boolean divZeroLanding = ehMode && (resolvesAnyName
				|| DIVISION_OPERATORS.stream().anyMatch(op -> programUsesSymbol(spelledDivisions, op)));
		// _div_zero's text, interned HERE for the same reason as operandTexts above.
		StringTable.StringEntry divZeroMessage = divZeroLanding
				? stringTable.addBodyString("\"" + ClosRegistry.DIVISION_BY_ZERO_MESSAGE + "\"") : null;
		java.util.Set<String> byteOperators = ehMode ? LispMacroExpander.computedByteOperators(program)
				: java.util.Set.of();
		// The head of what a left ash _big_ash cannot build signals, the count printed
		// after it: EH mode, and ash reachable (spelled, or resolvable at run time, or in
		// a byte operation). The runtime's own _big_ash calls (rational, isqrt, the float
		// conversions) shift by bounded counts, so elsewhere the guard keeps its trap and
		// the module its bytes.
		StringTable.StringEntry ashTooLargePrefix = ehMode && (resolvesAnyName
				|| programUsesSymbol(spelledDivisions, LispNames.ASH) || byteOperators.contains(LispNames.ASH))
						? stringTable.addBodyString("\"" + ClosRegistry.ASH_COUNT_TOO_LARGE_MESSAGE_PREFIX + "\"")
						: null;
		// subseq's bounds-error text (_subseq, _subseq_str, %subseq-end), interned HERE
		// for the same reason as operandTexts above: those bodies are built after the
		// data segment's content is fixed. EH mode only: outside it the check is a bare
		// `unreachable`. The list and vector reports cut their " for KIND of length "
		// out of the string one (WasmStringRuntimeBuilder.emitKindOfLength): a new
		// entry would move every later address of every EH-mode module.
		StringTable.StringEntry subseqBoundsPrefix = ehMode
				? stringTable.addBodyString(WasmSubseqCompiler.BOUNDS_PREFIX) : null;
		StringTable.StringEntry subseqBoundsComma = ehMode ? stringTable.addBodyString(WasmSubseqCompiler.BOUNDS_COMMA)
				: null;
		StringTable.StringEntry subseqBoundsForLength = ehMode
				? stringTable.addBodyString(WasmSubseqCompiler.STRING_LENGTH) : null;
		final List<LispVal> spelledProgram = program;
		boolean evalStoreArms = evalRunsForms
				&& (programUsesSymbol(spelledProgram, EvalMacroRows.EVAL_STORE_ARMS_POSITION)
						|| programUsesSymbol(spelledProgram, EvalMacroRows.EVAL_STORE_ARMS_COMPOSITION));
		WasmOperandTypes.Operators namedOperators = ehMode
				? WasmOperandTypes.Operators.place(stringTable,
						name -> programUsesSymbol(spelledProgram, name)
								|| (evalStoreArms && WasmOperandTypes.EVAL_STORE_OPERATORS.contains(name)),
						resolvesAnyName, byteOperators, streamCheckOperators, argumentChecked)
				: WasmOperandTypes.Operators.NONE;
		boolean signalsRawFailures = ehMode && LispMacroExpander.signalsRawFailures(program);
		WasmOperandTypes.Operators operandOperators = signalsRawFailures ? namedOperators.unnamed() : namedOperators;
		// What such a program prints as the reader would read it is an atom, but the
		// payload of a WIT call's error arm, which can be a list.
		boolean printsPayloads = !signalsRawFailures
				|| programUsesSymbol(program, LispLayout.CLASS_TAG_PREFIX + WIT_ERROR_CLASS_NAME);
		// The symbols of the type a rank mismatch in _arr_check_rank is not of, interned
		// HERE for the same reason as operandTexts above: where the table names an
		// access that checks a rank (aref, (setf aref) -- svref and elt through it);
		// elsewhere the check keeps its trap and every EH-mode module its addresses.
		boolean reportsRank = namedOperators.ids().containsKey(LispNames.AREF)
				|| namedOperators.ids().containsKey(am.ik.rontolisp.compiler.OperandTypes.SETF_AREF);
		WasmArrayRuntimeBuilder.RankNames rankNames = reportsRank ? new WasmArrayRuntimeBuilder.RankNames(
				stringTable.addBodyString(am.ik.rontolisp.compiler.OperandTypes.VECTOR_TYPE),
				stringTable.addBodyString(am.ik.rontolisp.compiler.OperandTypes.ARRAY_TYPE),
				stringTable.addBodyString(am.ik.rontolisp.compiler.OperandTypes.WILDCARD)) : null;
		// The fdlibm trig reduction's tables (WasmFdlibmRuntimeBuilder.tables()): the
		// same shape of blob, placed only when a name that can reach sin/cos/tan is
		// spelled at all (the real trig, and the arms of exp/expt/cis/sinh/cosh/tanh
		// that rotate through them), or under --simd, whose kernel bodies reach them
		// unconditionally. Which functions get real bodies is decided after Pass 2
		// (fdlibmNeeded); a body that addresses the blob without it being placed is a
		// compiler bug and refused there.
		// A program that can resolve ANY name at run time (eval, read, a runtime load,
		// --dynamic) keeps every wrapper-catalog body reachable, the trig ones included.
		boolean mayReachTrig = this.simd || resolvesAnyName;
		// With a symbol BUILDER in the program, a STRING literal spelling one of these
		// names makes its wrapper dispatchable too (DesignatorSpellings.of's framed
		// spellings, applied by registryFuncIds after Pass 2), so the tables must be
		// placed for that shape as well, or the wrapper body compiles against an
		// unplaced blob.
		boolean symbolBuildersForTrig = settled.symbolBuilder.get();
		// A package walk arms every name the baked universes carry (registryFuncIds
		// reads walkSpellings), the trig names among them.
		Set<String> walkSpellings = RuntimeNameProducers.packageWalkSpellings(program);
		// %strict-math reaches the trig through its :sin/:cos/:tan keywords.
		for (String name : new String[] { LispNames.SIN, LispNames.COS, LispNames.TAN, LispNames.EXP, LispNames.EXPT,
				LispNames.CIS, LispNames.SINH, LispNames.COSH, LispNames.TANH, LispNames.STRICT_MATH_INTERNAL }) {
			mayReachTrig |= programUsesSymbol(program, name)
					|| (symbolBuildersForTrig && programSpellsStringLiteral(program, name))
					|| walkSpellings.contains(name);
		}
		boolean windowPrinter = this.optimize.prefersSizeOverSpeed();
		int fdlibmTablesBase = mayReachTrig ? stringTable.appendReaderOwnedBlob(WasmFdlibmRuntimeBuilder.tables()) : -1;
		// Bake the instance layouts into the data segment BEFORE Pass 2a: %obj-new
		// emits a record's address as an i32.const inside an ordinary function body, so
		// unlike the eval registry, the intern table and the case-fold tables -- all of
		// which are consumed by runtime helper bodies built after their append -- these
		// addresses must exist before any body is compiled. (Like them, the append must
		// also land before the data segment is snapshotted.)
		// slot-exists-p of a name computed at run time expands to %obj-slot-index inside
		// Pass 2. A tag or a type asked of what may be a bare structure's object ends the
		// attempt that numbers those (WasmInstanceCompiler.compileLayoutSymbol).
		boolean describesInstances = bakedLayoutTags == null
				|| unforeseenInstances.contains(LispLayout.STRUCT_TAG_PREFIX)
				|| programUsesSymbol(program, LispNames.OBJ_SLOT_INDEX)
				|| programUsesSymbol(program, LispNames.SLOT_EXISTS_P);
		WasmInstanceLayouts.Baked baked = this.usesInstances ? WasmInstanceLayouts.emit(closRegistry, stringTable,
				bakedLayoutTags, packsWrittenShapes(), describesInstances) : WasmInstanceLayouts.Baked.NONE;
		Map<String, Integer> layoutAddresses = baked.addresses();
		this.layoutFormat = baked.format();
		this.layoutBarredKeys = baked.barredKeys();
		this.layoutKeywordsBelow = baked.keywordsBelow();
		this.addressKeyedLayout = java.util.stream.Stream.of(LispNames.OBJC_POINTER_TYPE)
			.map(name -> layoutAddresses.get(LispLayout.STRUCT_TAG_PREFIX + name))
			.filter(java.util.Objects::nonNull)
			.mapToInt(Integer::intValue)
			.toArray();

		// Assign funcIds and build function info map
		int[] nextFuncId = { 0 };
		Map<String, WasmFunctionInfo> functions = new HashMap<>();
		// The fusion-inlinable defuns: a UNIQUELY-defined,
		// fixed-arity defun whose single body expression is a closed integer-operation
		// tree over its parameters (WasmIntFusionCompiler.isInlinableDefun). A call to
		// one inside a fused expression tree substitutes the body, so ironclad-style
		// one-liner arithmetic wrappers (mod32+, rol32) stop chopping hot expression
		// trees into boxed call boundaries. Never under --dynamic (late binding must
		// keep observing redefinition), and never an async-defun: under asyncMode its
		// rewritten plain defun LOOKS inlinable (a one-form body is a closed int
		// tree), but calling one must build the TYPE_FUTURE its entry+resume state
		// machine answers -- splicing the raw body would hand a synchronous caller
		// the value where every other backend hands a future. A name a run-time write
		// can reach (celledDefuns: every defun of a program holding eval) is one too:
		// a fused site checks its cell and, once a write filled it, calls through it
		// (WasmIntFusionCompiler.CelledCall).
		Map<String, DefunDecl> inlinableDefuns = new HashMap<>();
		if (!this.dynamic) {
			Map<String, Integer> defunCounts = new HashMap<>();
			for (DefunDecl defun : defuns) {
				defunCounts.merge(defun.name(), 1, Integer::sum);
			}
			// A body calling inlinable defuns is one too: grown to a fixpoint, so a
			// definition's place in the file decides nothing (a call cycle never joins).
			boolean grew = true;
			while (grew) {
				grew = false;
				for (DefunDecl defun : defuns) {
					if (!inlinableDefuns.containsKey(defun.name()) && defunCounts.getOrDefault(defun.name(), 0) == 1
							&& !asyncDefunNames.contains(defun.name())
							&& WasmIntFusionCompiler.isInlinableDefun(defun, inlinableDefuns)) {
						inlinableDefuns.put(defun.name(), defun);
						grew = true;
					}
				}
			}
		}
		// The defuns a call of which is the instance primitive their body is
		// (WasmStructAccess): a defstruct's predicates and slot readers, under the
		// conditions an inlinable defun's substitution has.
		Map<String, DefunDecl> structAccessDefuns = new HashMap<>();
		if (!this.dynamic) {
			Map<String, Integer> defunCounts = new HashMap<>();
			for (DefunDecl defun : defuns) {
				defunCounts.merge(defun.name(), 1, Integer::sum);
			}
			for (DefunDecl defun : defuns) {
				if (defunCounts.getOrDefault(defun.name(), 0) == 1 && !asyncDefunNames.contains(defun.name())
						&& WasmStructAccess.isAccessDefun(defun)) {
					structAccessDefuns.put(defun.name(), defun);
				}
			}
		}
		// a function that declares its own wrong-count report (DeclaredArityReport) is
		// named like a built-in operator, through the same shared message function. In a
		// program of a language with failures of its own no value it holds is either: a
		// built-in's is its run time's, which hands one what it takes.
		this.emitsArityMessage = ehMode && hasLandingPad && this.usesInstances && !signalsRawFailures
				&& (!arityOperatorFuncIds(defuns, null, Set.of()).isEmpty()
						|| programUsesSymbol(program, LispNames.ARITY_REPORT_INTERNAL));
		Map<String, int[]> celledShapes = new LinkedHashMap<>();
		for (DefunDecl defun : defuns) {
			if (celledDefuns.contains(defun.name)) {
				int positional = defun.paramNames.size() - (defun.variadic ? 1 : 0);
				celledShapes.put(defun.name,
						new int[] { positional - defun.optionals, defun.optionals, defun.variadic ? 1 : 0 });
			}
		}
		final int[] cellTypes = { -1, -1 };
		this.functionCells = WasmFunctionCells.of(functionCellsBase(), functionCellGlobals, celledShapes,
				!numbersCells ? null : new WasmFunctionCells.Numbering(cellArrayGlobal, symfuncrefFuncIndex(),
						FUNC_DISPATCH_BASE, this::undefinedFunctionFuncIndex, () -> cellTypes[0], () -> cellTypes[1]));
		for (int i = 0; i < defuns.size(); i++) {
			DefunDecl defun = defuns.get(i);
			int funcId = nextFuncId[0]++;
			int arity = defun.paramNames.size();
			if (arity > MAX_CALLABLE_ARITY) {
				throw new UnsupportedOperationException("Cannot compile function '" + defun.name
						+ "': the WASM backend " + "supports at most " + MAX_CALLABLE_ARITY + " parameters, got "
						+ arity + " (bundle the extra arguments into a list)");
			}
			functions.put(defun.name, new WasmFunctionInfo(defun.name, arity, defun.variadic, defun.optionals, funcId,
					TYPE_CALLABLE_BASE + arity, userFuncBase() + i, DeclaredArityReport.of(defun.bodyExprs),
					this.functionCells.entryIndex(defun.name), functionCellGlobals.getOrDefault(defun.name, -1)));
			if (Boolean.getBoolean("rontolisp.debug.functable")) {
				// Profiling aid: map a perf "wasm[0]::function[N]" index back to its
				// defun (the emitted module carries no name section).
				System.err.println("[functable] " + (userFuncBase() + i) + "\t" + defun.name);
			}
		}

		// Shared state for lambda discovery
		List<LambdaInfo> lambdaDecls = new ArrayList<>();
		// Every funcId Pass 2 materializes as a first-class function value (see
		// Ctx.valueFuncIds). Filled while the bodies are emitted, read below to size the
		// dispatch ladders.
		Set<Integer> valueFuncIds = new HashSet<>();
		// The function each of them is made in, credited per Pass 2 unit below (see
		// WasmValueMakers): what lets a ladder case go with the body that made it.
		WasmValueMakers valueMakers = new WasmValueMakers();
		// Whether the finished module's function values are numbered from 0 once the ones
		// nothing makes are gone (narrowLadders).
		final boolean numbersValues = this.optimize.eliminatesDeadCode() && !this.rawCoreForTest;
		// Every literal spelling Pass 2 emits as a runtime value (see
		// Ctx.spelledLiterals). Filled while the bodies are emitted, read below by the
		// dispatch gate's name probes.
		Set<String> spelledLiterals = new HashSet<>();
		// The half of it the user's own text spells; see Ctx.userSpelledLiterals.
		Set<String> userSpelledLiterals = new HashSet<>();
		// The cl functions whose user defun an operator interception already warned
		// about: the warning is per NAME, not per call site (see
		// Ctx.warnedClRedefinitions).
		Set<String> warnedClRedefinitions = new HashSet<>();
		Set<Integer> indirectCallArities = new HashSet<>();
		// The fdlibm functions the emitted bodies call (Ctx.fdlibmUsed): under --simd
		// the kernel bodies call every unary one, so all of those are needed regardless
		// of what the program spells.
		Set<WasmFdlibmRuntimeBuilder.Fn> fdlibmUsed = EnumSet.noneOf(WasmFdlibmRuntimeBuilder.Fn.class);
		if (this.simd) {
			fdlibmUsed.addAll(EnumSet.of(WasmFdlibmRuntimeBuilder.Fn.EXP, WasmFdlibmRuntimeBuilder.Fn.LOG,
					WasmFdlibmRuntimeBuilder.Fn.TANH, WasmFdlibmRuntimeBuilder.Fn.SIN, WasmFdlibmRuntimeBuilder.Fn.COS,
					WasmFdlibmRuntimeBuilder.Fn.TAN, WasmFdlibmRuntimeBuilder.Fn.ASIN, WasmFdlibmRuntimeBuilder.Fn.ACOS,
					WasmFdlibmRuntimeBuilder.Fn.ATAN, WasmFdlibmRuntimeBuilder.Fn.SINH,
					WasmFdlibmRuntimeBuilder.Fn.COSH));
		}
		// Told by the emitters where a function value is called and what may arrive
		// there; the registry gate below asks it.
		WasmDesignatorFlow designatorFlow = new WasmDesignatorFlow();
		for (DefunDecl defun : defuns) {
			// the prelude's, which names an internal of its own
			if ((LispNames.GET_MACRO_CHARACTER.equals(defun.name())
					|| LispNames.GET_DISPATCH_MACRO_CHARACTER.equals(defun.name()))
					&& programUsesSymbol(defun.bodyExprs(), LispNames.RT_ENTRY_INTERNAL)) {
				designatorFlow.answersKept(defun.name());
			}
		}
		// Set by a Preview 1 %sleep-ms site (Ctx.sleepCompiled), read where the
		// poll_oneoff import is appended.
		boolean[] sleepCompiled = new boolean[1];
		// Set by a computed symbol-name site (Ctx.symbolNameCompiled), read where the
		// runtime intern table is decided.
		boolean[] symbolNameCompiled = new boolean[1];
		// Set by a %string-hash site (Ctx.stringHashCompiled), read where _hash is built.
		boolean[] stringHashCompiled = new boolean[1];
		// Set by a make-hash-table site (Ctx.hashTableMade), read where _hash is built.
		boolean[] hashTableMade = new boolean[1];
		// Set by a vector-push-extend of a computed extension (Ctx.extensionCompiled),
		// read where _vec_push is built.
		boolean[] extensionCompiled = new boolean[1];
		// Set by a %datum-text site (Ctx.datumTextCompiled), read where _tilde is built.
		boolean[] datumTextCompiled = new boolean[1];
		// Filled by the array type tests (Ctx.arrayKindsAsked), read where _array_kind is
		// built.
		WasmArrayKind.Asked arrayKindsAsked = new WasmArrayKind.Asked();
		// The lambdas the injected runtime bodies build; see Ctx.injectedRuntimeLambdas.
		Set<Integer> injectedRuntimeLambdas = new HashSet<>();
		// The async waiter wake-up goes through the arity-1 dispatch (the resume
		// functions are arity-1 lambdas), and the wasi-stream read/close thunks
		// through the arity-0 one, so both bodies must be real.
		if (this.asyncMode) {
			indirectCallArities.add(0);
			indirectCallArities.add(1);
		}
		// The degenerate tier's stream runtime calls its read/close thunks through the
		// same arity-0 dispatch, and unlike %async-run (which registers the arity at its
		// own call site) a stream can be created by a program that never lowers one.
		if (this.usesP1Streams) {
			indirectCallArities.add(0);
		}
		// So does the await runtime's deferred arm, whose thunk it runs.
		if (this.usesDeferredFutures || this.usesAsyncDeferredFutures) {
			indirectCallArities.add(0);
		}

		// When eval is used, _eval applies any registered function via the dispatch
		// functions, so ensure a real dispatch body exists for every registered arity.
		// A variadic function is reachable from every dispatch arity >= its required
		// count, so all of those need real bodies.
		if (usesEval) {
			for (WasmFunctionInfo fi : functions.values()) {
				if (fi.paramCount() <= MAX_CALLABLE_ARITY) {
					if (fi.variadic()) {
						for (int a = fi.required(); a <= MAX_CALLABLE_ARITY; a++) {
							indirectCallArities.add(a);
						}
					}
					else {
						indirectCallArities.add(fi.paramCount());
					}
				}
			}
		}

		// Defun names defined more than once: a defstruct accessor's slot :type is only
		// trusted while the generated accessor is the ONE definition its name reaches
		// (WasmArrayCompiler.arrayKindOfExpr).
		Set<String> duplicatedDefunNames = new HashSet<>();
		Set<String> seenDefunNames = new HashSet<>();
		for (DefunDecl defun : defuns) {
			if (!seenDefunNames.add(defun.name)) {
				duplicatedDefunNames.add(defun.name);
			}
		}
		// The constants a fused read may take for the packed vector they were built as:
		// only in a program that cannot name a variable at run time, where the analysis's
		// scan of every use is the whole story.
		boolean namesVariablesAtRunTime = usesEval || programUsesSymbol(program, LispNames.PROGV);
		Map<String, WasmArrayCompiler.ConstantArray> constantArrays = namesVariablesAtRunTime || this.dynamic ? Map.of()
				: WasmArrayCompiler.constantArrays(program, closRegistry);
		// Elsewhere a leaf still reads one as its vector while the global holds one,
		// which it tests when it starts (WasmLeafVersioning).
		Map<String, WasmArrayCompiler.ConstantArray> leafConstantArrays = namesVariablesAtRunTime && !this.dynamic
				? WasmArrayCompiler.constantArrays(program, closRegistry, true) : Map.of();

		// Reusable builder template with shared constants and state
		// --report-locations: the frames' shared state, in EH mode only -- the only mode
		// with an uncaught report to put location lines under (the option turned it on
		// for a program with a file to locate into).
		WasmUncaughtLocations.Module uncaughtLocations = this.reportLocations != null && uncaughtReportPad
				? new WasmUncaughtLocations.Module(this.reportLocations, program,
						this.asyncMode || programUsesSymbol(program, LispNames.ASYNC_RUN_QUALIFIED),
						this.asyncMode || this.usesFailedFutures)
				: null;
		int typedArrayCodes = settled.arrayElementTypes.get();
		this.bitVectorsPossible = (typedArrayCodes & (1 << am.ik.rontolisp.ArrayElementTypes.BIT)) != 0;
		boolean keepsJavaArrayClasses = LispMacroExpander.givesJavaArrayClasses(program);
		Ctx.Builder ctxBuilder = Ctx.builder()
			.stringTable(stringTable)
			.ehMode(ehMode)
			.blockExitTag(blockExitTag)
			.restartMode(restartMode)
			.signalClauseMatch(signalClauseMatch)
			.hasLandingPad(hasLandingPad)
			.printControls(LispMacroExpander.usesPrintControls(program))
			.printControlVariables(printControlVariables)
			.usesSeqString(usesSeqString)
			.mutableStringProducers(mutableStringProducers)
			.charvecPossible(this.charvecPossible)
			.getfCallers(getfCallers)
			.ehDepthGlobalIndex(ehDepthGlobalIndex)
			.operandOpGlobalIndex(operandOpGlobalIndex)
			.operandOperators(operandOperators)
			.uncaughtLocations(uncaughtLocations)
			.rawSentinelGlobalIndex(rawSentinelGlobalIndex)
			.functions(functions)
			.inlinableDefuns(inlinableDefuns)
			.structAccessDefuns(structAccessDefuns)
			.duplicatedDefunNames(duplicatedDefunNames)
			.constantArrays(constantArrays)
			.leafConstantArrays(leafConstantArrays)
			.lambdaDecls(lambdaDecls)
			.indirectCallArities(indirectCallArities)
			.fdlibmUsed(fdlibmUsed)
			.designatorFlow(designatorFlow)
			.sleepCompiled(sleepCompiled)
			.symbolNameCompiled(symbolNameCompiled)
			.stringHashCompiled(stringHashCompiled)
			.hashTableMade(hashTableMade)
			.extensionCompiled(extensionCompiled)
			.datumTextCompiled(datumTextCompiled)
			.arrayKindsAsked(arrayKindsAsked)
			.injectedRuntimeLambdas(injectedRuntimeLambdas)
			.valueFuncIds(valueFuncIds)
			.valueMakers(valueMakers)
			.lateFuncIds(numbersValues)
			.spelledLiterals(spelledLiterals)
			.userSpelledLiterals(userSpelledLiterals)
			.nextFuncId(nextFuncId)
			.dynamic(this.dynamic)
			.optimize(this.optimize)
			// Every ctx.component dispatch asks "are the wasi:*-binding library splices
			// (http.lisp / wait.lisp / sockets.lisp / environment.lisp) here to resolve
			// this primitive?". A --no-wasi reactor deliberately has none of them -- its
			// primitives keep the Preview 1 --no-wasi contract -- so the expression
			// compilers see the Preview 1 answer; ctx.noWasi tells the reject sites the
			// reason so their messages name the actual conflict.
			.component(this.component && !this.noWasi)
			.filePosition(usesFilePosition)
			.noWasi(this.noWasi)
			.reactorComponent(this.component && this.noWasi)
			.reactor(this.reactor)
			.hostRandom(this.hostRandom)
			// Both transports make fetch a spliced defun the call site falls through to.
			.hostFetch(this.hostFetch || this.runnerFetch)
			// And both socket providers the tcp-* built-ins.
			.socketsSpliced(WasmSocketsRewrite.spliced(program))
			.serve(this.serve)
			.simd(this.simd)
			.userFuncBase(userFuncBase())
			.callArityCeiling(callArityCeiling())
			.extraDispatchFuncBase(extraDispatchFuncBase())
			.arityChkFuncIndex(arityChkFuncIndex())
			.namesArityOperators(this.emitsArityMessage)
			.litStageFuncIndex(litStageFuncIndex())
			.undefinedFunctionFuncIndex(undefinedFunctionFuncIndex())
			.symfuncrefFuncIndex(symfuncrefFuncIndex())
			.jsonCodecFuncBase(jsonCodecFuncIndex())
			.jsonSpanFuncBase(jsonSpanFuncIndex())
			.unboundVariableFuncIndex(unboundVariableFuncIndex())
			.litStageBytes(litStageBytes)
			.importDecls(importWrappers)
			.numDefuns(defuns.size())
			.userDefunNames(Set.copyOf(userDefinedNames))
			.builtinShapedDefuns(builtinShapedDefuns)
			.warnedClRedefinitions(warnedClRedefinitions)
			.usesFmakunbound(programUsesSymbol(program, LispNames.FMAKUNBOUND))
			.fenvForwarders(Set.copyOf(fenvForwarders))
			.functionCells(functionCellGlobals)
			.functionCellRestore(this.functionCells.restoreIndex())
			.placesTakeOther((resolvesAnyName || symbolBuildersForTrig) && defuns.stream()
				.anyMatch(defun -> DesignatorSpellings.placeTakesOther(defun.name, settled.nameAsGiven.get())))
			.bindsRuntimeFunctionNames(bindsRuntimeFunctionNames)
			.usesRuntimePackages(packageResolver.runtimePackagesMutable())
			// Every context carries the flag (not just _start): the progv lowering
			// maintains the eval env mirror from any position, while the top-level-only
			// consumers keep their own ctx.topLevel guard.
			.usesEval(usesEval)
			.unbindsSpecials(settled.unbindsSpecials.get())
			.packageTable(packageResolver.runtimePackageTable())
			.packageUseTable(packageResolver.runtimePackageUseTable())
			.bakedSymbolAccess(symbolAccess)
			.symbolPrintTable(symbolPrintTable)
			.structAccessors(structAccessors)
			.closRegistry(closRegistry)
			.globals(globals)
			.nestedDefunNames(nestedDefunNames)
			.specialVars(specialVars)
			.unboundGlobals(checkedGlobals)
			.undefinedGlobals(undefinedGlobals)
			.probedUnboundGlobals(probedUnboundGlobals)
			.guardedDefvars(guardedDefvars)
			.globalIndices(globalIndices)
			.quoteGlobals(quoteGlobals)
			.futureTypeIndex(this.asyncMode ? asyncTypeBase() : -1)
			.frameTypeIndex(this.asyncMode ? asyncTypeBase() + 1 : -1)
			.wasiStreamTypeIndex(this.asyncMode ? asyncTypeBase() + 2 : -1)
			.p1StreamTypeIndex(this.usesP1Streams ? p1StreamTypeBase() : -1)
			.p1StreamFuncBase(this.usesP1Streams ? p1StreamFuncBase() : -1)
			.instanceTypeIndex(this.usesInstances ? instanceTypeBase() : -1)
			.caughtTypeIndex(this.catches ? caughtTypeIndex() : -1)
			.usesSynonymStreams(programUsesSymbol(program, LispNames.MAKE_SYNONYM_STREAM))
			.asksStreamDirection(programUsesSymbol(program, LispNames.INPUT_STREAM_P)
					|| programUsesSymbol(program, LispNames.OUTPUT_STREAM_P))
			.usesEqualpHashTables(this.usesEqualpHashTables)
			.keepsJavaArrayClasses(keepsJavaArrayClasses)
			.identitySlots(this.identitySlots)
			.usesStreamValues(usesStreamValues)
			.resolvesStreamDesignators(resolvesStreamDesignators)
			.openAdmission(openAdmission)
			.pathMayTakeStream(pathMayTakeStream)
			.typedArrayCodes(typedArrayCodes)
			.layoutAddresses(layoutAddresses)
			.runTables(this.optimize.prefersSizeOverSpeed() && this.layoutFormat.numbers()
					&& WasmInstanceCompiler.tabulatesRuns(SymbolCensus.of(program), layoutAddresses) ? new HashMap<>()
							: null)
			.layoutFormat(this.layoutFormat)
			.asyncFuncBase(this.asyncMode ? asyncFuncBase() : -1)
			.asyncDefunNames(Set.copyOf(asyncDefunNames))
			.p1Futures(p1Futures)
			.unreadReports(this.unreadReports)
			.handlersReadNoClass(this.handlersReadNoClass)
			.currentTaskGlobalIndex(currentTaskGlobalIndex)
			.waitSetGlobalIndex(schedSetGlobalIndex)
			.initOnceGlobalIndex(initOnceGlobalIndex)
			.reentryGuardGlobalIndex(reentryGuardGlobalIndex)
			.reentrant(this.reentrant)
			.dynSlots(dynSlots)
			.reentrantTaskGlobalIndex(reentrantTaskGlobalIndex)
			.callbackExports(cbMode ? this.callbackExportsForTest : Set.of());
		// The complex block, built before any body compiles: a site that calls one of
		// its functions records that body's fdlibm calls as its own (WasmComplexBlock).
		// Each body gets a set of its own, so the block alone gives no fdlibm function a
		// real body.
		WasmComplexBlock complexBlock = this.complexCapable ? new WasmComplexBlock(complexBlockFuncBase(),
				(stream, uses) -> ctxBuilder.writer(new WasmWriter(stream)).bodyStream(stream).fdlibmUsed(uses).build())
				: null;
		ctxBuilder.fdlibmUsed(fdlibmUsed).complexBlock(complexBlock);

		// The names of the cells behind one another, in the order of their definitions,
		// ahead of what interns some of them alone: a %restore-compiled-definition names
		// the ones it takes by the stretch they fill. For good, as _fc_publish's rows
		// intern them.
		functionCellGlobals.keySet().forEach(stringTable::addString);

		// Passes 2a-2c emit function BODIES, and a body is the only consumer of a string
		// it interns (an i32.const the tree shaker can see). Everything interned outside
		// this window ends up somewhere the shaker cannot follow -- a word in the
		// _lookup registry blob, the instance-layout blob, a reader table, a runtime
		// helper built later -- so only what is interned here may be shaken out with its
		// body. See .kb/optimize-dead-code-elimination.md.
		stringTable.attributing(true);

		// --report-locations: which defuns are frames, decided before any body compiles
		// -- a tail call INTO one may leave the caller's frame, a tail call into any
		// other function keeps it (WasmUncaughtLocations.tailCallOp).
		Map<DefunDecl, WasmUncaughtLocations.Spec> defunFrames = new IdentityHashMap<>();
		if (uncaughtLocations != null) {
			for (DefunDecl defun : defuns) {
				if (injectedRuntimeDefuns.contains(defun.name)
						|| (this.asyncMode && asyncDefunNames.contains(defun.name))) {
					continue;
				}
				WasmUncaughtLocations.Spec spec = WasmUncaughtLocations.functionSpec(uncaughtLocations, defun.name,
						defunForms.get(defun), defun.bodyExprs);
				if (spec != null) {
					defunFrames.put(defun, spec);
					uncaughtLocations.framedFunctions.add(defun.name);
					uncaughtLocations.defunSpecs.put(defun.name, spec);
				}
			}
		}

		// Pass 2a: Compile each defun body (with env param at slot 0)
		List<byte[]> userFunctionBodies = new ArrayList<>();
		// Import wrapper bodies are deferred until after the lambda pass: a :string
		// result calls the _str_from_mem helper, whose index follows the lambdas.
		Map<String, Integer> importBodySlots = new HashMap<>();
		ctxBuilder.injectedRuntimeDefunNames(injectedRuntimeDefuns);
		// The fdlibm functions each INJECTED body calls, kept apart from the module-wide
		// set: a wrapper catalog body reaches them only when the wrapper itself is
		// reachable, which is decided below once the dispatch gate has run
		// (fdlibmNeeded). Recording them into the module-wide set would give every
		// program every fdlibm body, since the catalog wraps every transcendental.
		Map<String, Set<WasmFdlibmRuntimeBuilder.Fn>> injectedFdlibmUses = new HashMap<>();
		// The bodies by name, made where a start-up image's decoder asks for another
		// function's (WasmStartupDecoder).
		java.util.function.Supplier<Map<String, List<LispVal>>> defunBodies = new java.util.function.Supplier<>() {
			private @Nullable Map<String, List<LispVal>> bodies;

			@Override
			public Map<String, List<LispVal>> get() {
				Map<String, List<LispVal>> known = this.bodies;
				if (known == null) {
					known = new HashMap<>();
					for (DefunDecl each : defuns) {
						known.put(each.name, each.bodyExprs);
					}
					this.bodies = known;
				}
				return known;
			}
		};
		// The functions whose heads declare speed 0, by the index each is given.
		java.util.BitSet sized = new java.util.BitSet();
		for (DefunDecl defun : defuns) {
			// The function this body becomes: the one every value it makes is credited
			// to.
			valueMakers.open(userFuncBase() + userFunctionBodies.size());
			boolean injectedBody = injectedRuntimeDefuns.contains(defun.name);
			ctxBuilder.injectedRuntimeBody(injectedBody);
			ctxBuilder.fdlibmUsed(injectedBody ? injectedFdlibmUses.computeIfAbsent(defun.name,
					k -> EnumSet.noneOf(WasmFdlibmRuntimeBuilder.Fn.class)) : fdlibmUsed);
			// An injected body is compiled as if a character vector were possible even
			// when the gate is closed. It is not the program: it is the wrapper catalog
			// and the shared sequence helpers, which a gate-closed program can only
			// reach through a function VALUE -- so it is shaken out whole, and the
			// alternative (compiling it with the gate) would leave a reachable helper
			// constructing a character vector the callers no longer normalize.
			ctxBuilder.charvecPossible(this.charvecPossible || injectedBody);
			// A wrapper nothing can reach leaves the shared flag alone (a holder of its
			// own), so an unreachable site gives no module _intern.
			ctxBuilder
				.symbolNameCompiled(injectedBody && !symbolNameValueLive && LispNames.SYMBOL_NAME.equals(defun.name)
						? new boolean[1] : symbolNameCompiled);
			ctxBuilder
				.hashTableMade(injectedBody && !makeHashTableValueLive && LispNames.MAKE_HASH_TABLE.equals(defun.name)
						? new boolean[1] : hashTableMade);
			ctxBuilder.extensionCompiled(injectedBody && LispNames.VECTOR_PUSH_EXTEND.equals(defun.name)
					? new boolean[1] : extensionCompiled);
			if (importWrappers.containsKey(defun.name) || componentImportWrappers.containsKey(defun.name)
					|| componentDropWrappers.containsKey(defun.name) || componentAsyncWrappers.containsKey(defun.name)
					|| componentCallStartWrappers.containsKey(defun.name)
					|| componentCallLiftWrappers.containsKey(defun.name)
					|| componentCallWaitWrappers.containsKey(defun.name)
					|| componentTaskReturnWrappers.containsKey(defun.name)) {
				importBodySlots.put(defun.name, userFunctionBodies.size());
				userFunctionBodies.add(null); // filled in below
				continue;
			}
			if (this.asyncMode && asyncDefunNames.contains(defun.name)) {
				// entry + resume state machine (WasmAsyncEmit): the resume registers
				// itself in the lambda table; the entry is the defun's own function.
				ByteArrayOutputStream protoBuf = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
				Ctx protoCtx = ctxBuilder.writer(new WasmWriter(protoBuf)).bodyStream(protoBuf).build();
				WasmAsyncEmit.Resume resume = WasmAsyncEmit.compileResume(protoCtx, defun.paramNames, defun.bodyExprs,
						List.of(), false, injectedBody ? null : WasmUncaughtLocations.asyncBodySpec(uncaughtLocations,
								defun.name, defunForms.get(defun), defun.bodyExprs));
				userFunctionBodies.add(WasmAsyncEmit.buildEntryBody(protoCtx, defun.paramNames.size(), false, resume));
				continue;
			}
			ByteArrayOutputStream funcBody = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			WasmWriter funcWriter = new WasmWriter(funcBody);
			Ctx funcCtx = ctxBuilder.writer(funcWriter).bodyStream(funcBody).build();
			funcCtx.writtenIn = defun.name;

			// A function of a start-up image's decoder the backend has a body of its
			// own for, which does what the Lisp does (WasmStartupDecoder).
			byte[] decoder = WasmStartupDecoder.body(defun.name,
					defun.variadic || defun.optionals > 0 ? -1 : defun.paramNames.size(), defun.bodyExprs,
					name -> defunBodies.get().get(name), funcCtx);
			if (decoder != null) {
				userFunctionBodies.add(decoder);
				continue;
			}

			// Slot 0 = env (unused for defuns), params start at slot 1
			funcCtx.closureEnvSlot = 0;
			for (int i = 0; i < defun.paramNames.size(); i++) {
				funcCtx.locals.put(defun.paramNames.get(i), i + 1);
			}
			designatorFlow.bindsParameters(defun.name, defun.paramNames, funcCtx);
			funcCtx.nextLocal = defun.paramNames.size() + 1;
			// (declare (type ...)) at the body head: array kinds for the parameters, so
			// a declared site emits the single-arm accessor
			// (.kb/declarations-type-checks.md).
			funcCtx.declaredArrays = WasmArrayCompiler.functionBodyDeclaredPins(defun.bodyExprs, funcCtx);
			// and integer ranges, which a fused site takes with no bail, and floats,
			// which a
			// float site takes raw (WasmDeclaredDoubles)
			funcCtx.declaredIntegers = WasmIntFusionCompiler.functionBodyDeclaredIntegers(defun.bodyExprs, funcCtx);
			funcCtx.declaredDoubles = WasmDeclaredDoubles.functionBodyDeclared(defun.bodyExprs, funcCtx);
			// (declare (optimize (speed 0))) at the body head asks for what the size
			// levels make of every body (DeclaredOptimize), and there that no dispatch
			// of it grows for an engine's sake (WasmTabledArms).
			if (am.ik.rontolisp.compiler.DeclaredOptimize.functionBodyDeclaresSpeedZero(defun.bodyExprs)) {
				funcCtx.declinesSpeedTrades = !funcCtx.optimize.prefersSizeOverSpeed();
				sized.set(userFuncBase() + userFunctionBodies.size());
			}

			// Determine which params are captured by nested lambdas: they live in a cell.
			Set<String> capturedVars = FreeVarAnalyzer.findCapturedVars(defun.bodyExprs,
					new HashSet<>(defun.paramNames), functions.keySet(), funcCtx.captureMemo);
			funcCtx.boxedVars = capturedVars;
			// Box captured params
			for (String paramName : defun.paramNames) {
				if (capturedVars.contains(paramName)) {
					Integer slot = funcCtx.locals.get(paramName);
					if (slot != null) {
						WasmEmitHelper.emitBoxLocal(funcCtx, slot);
					}
				}
			}

			// A parameter the body's head declares an integer range of is kept raw
			// from the entry on, as a declared let binding is (WasmLetCompiler).
			WasmIntFusionCompiler.unboxDeclaredParameters(defun.paramNames.subList(0, defun.required()),
					defun.bodyExprs, funcCtx);
			WasmDeclaredDoubles.unboxDeclaredParameters(defun.paramNames.subList(0, defun.required()), defun.bodyExprs,
					funcCtx);
			// and a parameter declared an array of doubles unpacked once
			WasmDoubleArrayViews.enterFunction(defun.bodyExprs, funcCtx);
			// and one declared a packed integer vector cast once
			WasmPackedViews.enterFunction(defun.paramNames.subList(0, defun.required()), defun.bodyExprs, funcCtx);

			// --report-locations: a function read from a file notes where a condition
			// leaving it happened (an injected runtime body is library code, never).
			funcCtx.ucFunctionName = injectedBody ? null : defun.name;
			funcCtx.ucWrittenIn = funcCtx.ucFunctionName;
			funcCtx.debugOwner = defun.name;
			WasmUncaughtLocations.open(funcCtx, defunFrames.get(defun));
			// A leaf calling inlinable defuns with cells, or reading a constant's
			// table in a program that can name a variable at run time, compiles
			// twice: on those facts, and without them (WasmLeafVersioning).
			WasmLeafVersioning.Assumptions assumptions = WasmLeafVersioning.assumptions(defun.bodyExprs, funcCtx);
			if (LispNames.SCHAR_SET_RUNTIME.equals(defun.name)) {
				// (s i c op), behind the closure argument: the store that needs none of
				// the calls the body makes
				WasmCharCompiler.emitStoreInPlace(funcCtx, 1, 2, 3);
			}
			try {
				if (assumptions.isEmpty()) {
					compileDefunBody(defun.bodyExprs, funcCtx);
				}
				else {
					WasmLeafVersioning.compile(assumptions, () -> compileDefunBody(defun.bodyExprs, funcCtx), funcCtx);
				}
			}
			catch (RuntimeException ex) {
				// A literal form compiled ahead is left to the compiled eval when its
				// function fails (CompiledAheadSite).
				throw CompiledAheadSite.mark(ex, defun.name);
			}
			WasmUncaughtLocations.close(funcCtx);
			funcWriter.write(Instruction.END);

			// Rebuild with correct local declarations (extra locals beyond env+params)
			userFunctionBodies.add(buildLocalsAndPatch(funcCtx, defun.paramNames.size() + 1, funcBody));
		}

		valueMakers.close();

		// Every defun body exists now, so this is where a REAL size exists to check (a
		// body's bytes per AST node vary by an order of magnitude, because the surface
		// macros expand during this pass). Only a defun is reported: a lambda's
		// generated name cannot be pointed back at a form for the next attempt to cut.
		Map<String, AstOutliner.Budget> tooLarge = new LinkedHashMap<>();
		for (int i = 0; i < defuns.size(); i++) {
			byte[] body = userFunctionBodies.get(i);
			if (body == null || body.length <= FUNCTION_BODY_LIMIT_BYTES) {
				continue;
			}
			String name = defuns.get(i).name;
			// Ask again only when there is something new to ask: a budget whose cut
			// differs from what this attempt compiled (AstOutliner.Result.nextBudget).
			AstOutliner.Budget next = astOutlined.nextBudget(name, body.length, outlineBudgets.get(name),
					OUTLINE_TARGET_BYTES, OUTLINE_TARGET_FLOOR_BYTES);
			if (next != null) {
				tooLarge.put(name, next);
			}
		}
		if (!tooLarge.isEmpty()) {
			throw new FunctionTooLarge(tooLarge);
		}

		// Every body from here on is the user's program again (the lambda pass included:
		// a lambda lifted out of a wrapper body is compiled here, and counting it as the
		// user's is the conservative direction).
		ctxBuilder.injectedRuntimeBody(false);
		ctxBuilder.fdlibmUsed(fdlibmUsed);
		ctxBuilder.charvecPossible(this.charvecPossible);
		ctxBuilder.symbolNameCompiled(symbolNameCompiled);
		ctxBuilder.hashTableMade(hashTableMade);
		ctxBuilder.extensionCompiled(extensionCompiled);

		// Pass 2b: Build _start function body
		ByteArrayOutputStream startBody = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter startWriter = new WasmWriter(startBody);
		Ctx ctx = ctxBuilder.writer(startWriter).bodyStream(startBody).build();
		ctx.topLevel = true;
		// The top-level chunks are called from _start alone, so _start makes their
		// values too.
		valueMakers.open(FUNC_START);

		// The heap pointer (HEAP_PTR_ADDR) is seeded by an active data segment at
		// instantiation (see writeDataSection below), not here: its value depends on
		// the final static-data size, which is unknown while this body is built.

		// Pre-grow the engine's GC heap before any user code runs: one large,
		// immediately-dropped byte-array allocation. wasmtime's copying collector
		// only grows the heap when a single allocation cannot fit in the space a
		// collection frees, so a program whose long-lived environment (symbols,
		// wrappers, library data) occupies a sizable share of the heap otherwise
		// collects -- copying the entire live set -- every few hundred KB of
		// allocation, and the cost of every hot loop scales with the amount of code
		// loaded. The heap never shrinks, so this single allocation permanently buys
		// headroom instead. A SERVE component pays this per INSTANCE, not per process
		// (the host retires an instance every N requests), so it pre-grows a smaller
		// heap. A Proxy-Wasm filter pre-grows nothing: its hosts do not run that
		// collector, and the array costs them memory. Nor does a --no-wasi core module
		// at --optimize=closed: its hosts are JavaScript engines, where zeroing the
		// array is the instance's start-up cost and buys nothing. See
		// .kb/wasm-gc-heap-pregrow.md.
		if (exportDecls.stream().noneMatch(WasmExportCompiler::isProxyWasmAbiVersion)
				&& !(this.noWasi && !this.component && this.optimize.assumesOneThread())) {
			startWriter.write(Instruction.I32_CONST);
			startWriter.writeSignedLeb128(gcHeapPregrowBytes(userFunctionBodies));
			startWriter.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT);
			startWriter.writeUnsignedLeb128(TYPE_STR_BYTES);
			startWriter.write(Instruction.DROP);
		}

		// --reentrant with dynamically-bound specials: the LOAD PATH binds against a
		// task record too (a top-level let of a special), so seed one before any user
		// code runs -- binding sites then never need a null check (WasmDynVars).
		WasmDynVars.emitTaskBegin(ctx);

		// A global only an assignment or a binding gives a value starts UNBOUND: the
		// marker (the raw-local sentinel) until something assigns it
		// (Ctx.unboundGlobals).
		for (String name : unboundGlobals) {
			startWriter.write(Instruction.GET_GLOBAL);
			startWriter.writeUnsignedLeb128(ctx.rawSentinelGlobalIndex);
			startWriter.write(Instruction.SET_GLOBAL);
			startWriter.writeUnsignedLeb128(Objects.requireNonNull(ctx.globalIndices.get(name)));
		}

		// A program that names or binds a standard stream variable (the variable has a
		// module global only then) seeds its global default from StreamDesignators'
		// table, as the interpreter does: a stream value over the t designator (the
		// process standard stream) for *standard-output* / *standard-input*, the bare t
		// where the program never names the variable; *error-output*'s is over the
		// handle 2 instead -- the process standard ERROR, which the t designator does not
		// name; here it is literally the WASI fd the write helpers send stderr to.
		for (String streamVarName : StreamDesignators.standardStreamDefaults().keySet()) {
			Map.Entry<String, LispVal> streamVar = Map.entry(streamVarName,
					StreamDesignators.standardStreamDefault(streamVarName, programUsesSymbol(program, streamVarName)));
			Integer streamGlobal = ctx.globalIndices.get(streamVar.getKey());
			if (streamGlobal != null) {
				emitStandardStreamDefault(startWriter, streamVar.getValue(), ctx);
				startWriter.write(Instruction.SET_GLOBAL);
				startWriter.writeUnsignedLeb128(streamGlobal);
			}
			// The eval runtime's global-environment mirror is the SECOND home of the same
			// value, and symbol-value/boundp/eval read only that one -- so it seeds from
			// the same table, or a variable the module global just took reads back as
			// unbound there and symbol-value traps (.kb/symbol-runtime-api.md). Gated on
			// the name appearing in the source, which keeps a program that never mentions
			// one byte-identical AND is the very scan the --component stderr narrowing
			// uses, so the two cannot disagree about whether handle 2 is reachable.
			if (!usesEval || !programUsesSymbol(program, streamVar.getKey())) {
				continue;
			}
			// GLOBAL_ENV = cons(cons(name, default), GLOBAL_ENV) -- the binding shape
			// _store prepends, so a later top-level assignment MUTATES this cell rather
			// than shadowing it. The name goes through the string table, so its offset is
			// the one _env_lookup compares a runtime-interned symbol against.
			WasmEmitHelper.compileComparedLiteral(streamVar.getKey(), ctx);
			if (streamGlobal != null) {
				// The very value the module global was just seeded with: a second
				// construction would make symbol-value answer an object that is not eq to
				// what a direct read answers.
				startWriter.write(Instruction.GET_GLOBAL);
				startWriter.writeUnsignedLeb128(streamGlobal);
			}
			else {
				emitStandardStreamDefault(startWriter, streamVar.getValue(), ctx);
			}
			WasmEmitHelper.emitNewCons(startWriter, this.identitySlots);
			startWriter.write(Instruction.GET_GLOBAL);
			startWriter.writeUnsignedLeb128(GLOBAL_ENV);
			WasmEmitHelper.emitNewCons(startWriter, this.identitySlots);
			startWriter.write(Instruction.SET_GLOBAL);
			startWriter.writeUnsignedLeb128(GLOBAL_ENV);
		}

		// EH mode: an uncaught $lisp-cond throw escaping the top level keeps today's
		// trap shape (host-visible exit class) but no longer keeps its silence -- the
		// landing pad catches the tag, writes the condition's report to fd 2 and only
		// then falls into the unreachable. The normal path returns from inside the
		// try_table, which sidesteps needing a result blocktype.
		if (uncaughtReportPad) {
			WasmUncaughtReportCompiler.emitPrologue(ctx);
		}
		else if (uncaughtTrapPad) {
			WasmEmitHelper.emitCatchAllPrologue(ctx);
		}
		int topLevelAwaits = 0;
		// A sequence proven not to be a string takes the byte arm directly, so the dead
		// character arm leaves the artifact (compiler/SequenceIoNarrowing). After every
		// gate scan: the narrowed expansion still attempts %read-sequence-packed first,
		// and the gates that emit that runtime key on the unexpanded spelling.
		topLevelExprs = SequenceIoNarrowing.narrow(topLevelExprs,
				usesStreamValues && functions.containsKey(LispNames.CHARACTER_STREAM_P_INTERNAL),
				functions.containsKey(LispNames.WIDE_WIDTH_INTERNAL),
				functions.containsKey(LispNames.CHECK_SEQUENCE_BOUNDS_INTERNAL));
		// A reference the gates above have read makes no value: only an evaluation could
		// (compiler/ToplevelStatements).
		topLevelExprs = ToplevelStatements.pruneFunctionReferences(topLevelExprs, functions::containsKey,
				name -> Objects.requireNonNull(functions.get(name)).cellGlobal() >= 0 || fenvForwarders.contains(name));
		if (this.asyncMode) {
			for (LispVal expr : topLevelExprs) {
				topLevelAwaits += WasmAwaitAnalysis.countAwaits(expr);
			}
		}
		if (topLevelAwaits > 0) {
			// The top level is implicitly asynchronous: it compiles as an entry+resume
			// pair like any async-defun. An uncaught condition (incl. a rejected
			// top-level await's re-signal) escapes to the catch-all prologue -- the
			// same trap an uncaught error produces today.
			WasmAsyncEmit.Resume topResume = WasmAsyncEmit.compileResume(ctx, List.of(), topLevelExprs, List.of(), true,
					WasmUncaughtLocations.topLevelSpec(uncaughtLocations));
			WasmAsyncEmit.emitStartEntry(ctx, topResume);
		}
		else {
			// Not a plain loop over the forms: a program's top level is unbounded, and
			// wasmtime's cold compile needs memory superlinear in the size of ONE
			// function body, so concatenating every form into _start makes a large
			// program un-runnable rather than slow. See .kb/wasm-function-body-size.md.
			WasmToplevelEmit.emit(topLevelExprs, ctx);
		}
		if (this.component && !this.noWasi) {
			// _start returns i32 (0 = ok) so it can be lifted as wasi:cli/run `run`.
			// A --no-wasi reactor exports no run at all -- its top level is the core
			// START SECTION, whose function must be () -> () -- so it keeps the
			// Preview 1 void shape.
			startWriter.write(Instruction.I32_CONST);
			startWriter.writeSignedLeb128(0);
		}
		if (uncaughtReportPad) {
			WasmUncaughtReportCompiler.emitEpilogue(ctx, UncaughtReport.reporter(topLevelExprs));
		}
		else if (uncaughtTrapPad) {
			WasmEmitHelper.emitCatchAllEpilogue(ctx);
		}
		startWriter.write(Instruction.END);

		byte[] finalStartBytes = buildLocalsAndPatch(ctx, 0, startBody);
		valueMakers.close();

		// Pass 2c: Compile lambda bodies iteratively
		List<byte[]> lambdaFunctionBodies = new ArrayList<>();
		int lambdaIdx = 0;
		while (lambdaIdx < lambdaDecls.size()) {
			LambdaInfo lambda = lambdaDecls.get(lambdaIdx);
			if (lambda.precompiled() != null) {
				// an async entry/resume half, compiled out of line by WasmAsyncEmit
				lambdaFunctionBodies.add(lambda.precompiled());
				lambdaIdx++;
				continue;
			}
			if (lambda.paramNames().size() > MAX_CALLABLE_ARITY) {
				throw new UnsupportedOperationException("Cannot compile lambda: the WASM backend supports at most "
						+ MAX_CALLABLE_ARITY + " parameters, got " + lambda.paramNames().size()
						+ " (bundle the extra arguments into a list)");
			}
			valueMakers.open(lambda.funcIndex());
			ByteArrayOutputStream lambdaBody = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			WasmWriter lambdaWriter = new WasmWriter(lambdaBody);
			// A lambda an injected wrapper body built is injected runtime too (see
			// Ctx.injectedRuntimeLambdas); a nested one inherits it through this ctx.
			Ctx lambdaCtx = ctxBuilder.injectedRuntimeBody(injectedRuntimeLambdas.contains(lambda.funcId()))
				.writer(lambdaWriter)
				.bodyStream(lambdaBody)
				.build();
			// A bundled lambda's count check names this body for the report.
			lambdaCtx.enclosingLambdaFuncId = lambda.funcId();
			lambdaCtx.debugOwner = lambda.methodName();
			lambdaCtx.writtenIn = lambdaCtx.lambdaWrittenIn.get(lambda.funcId());

			// Slot 0 = env (closure environment)
			lambdaCtx.closureEnvSlot = 0;
			// Lambda params start at slot 1
			for (int i = 0; i < lambda.paramNames.size(); i++) {
				lambdaCtx.locals.put(lambda.paramNames.get(i), i + 1);
			}
			designatorFlow.bindsParameters(lambda.funcId(), lambda.paramNames, lambda.variadic, lambdaCtx);
			lambdaCtx.nextLocal = lambda.paramNames.size() + 1;
			// (declare (type ...)) at the body head (a local function's sits inside its
			// (block name ...) wrap): array kinds for the parameters.
			lambdaCtx.declaredArrays = WasmArrayCompiler.functionBodyDeclaredPins(lambda.bodyExprs, lambdaCtx);
			lambdaCtx.declaredIntegers = WasmIntFusionCompiler.functionBodyDeclaredIntegers(lambda.bodyExprs,
					lambdaCtx);
			lambdaCtx.declaredDoubles = WasmDeclaredDoubles.functionBodyDeclared(lambda.bodyExprs, lambdaCtx);

			// Set up captures mapping (free vars accessed from env cons list)
			Map<String, Integer> captures = new HashMap<>();
			for (int i = 0; i < lambda.freeVarNames.size(); i++) {
				captures.put(lambda.freeVarNames.get(i), i);
			}
			lambdaCtx.captures = captures;
			designatorFlow.enters(lambda.funcId(), lambdaCtx);

			// Determine which locals are captured by further nested lambdas
			Set<String> lambdaLocalVars = new HashSet<>(lambda.paramNames);
			Set<String> capturedVars = FreeVarAnalyzer.findCapturedVars(lambda.bodyExprs, lambdaLocalVars,
					functions.keySet(), lambdaCtx.captureMemo);
			lambdaCtx.boxedVars = capturedVars;
			// Box captured params of this lambda
			for (String paramName : lambda.paramNames) {
				if (capturedVars.contains(paramName)) {
					Integer slot = lambdaCtx.locals.get(paramName);
					if (slot != null) {
						WasmEmitHelper.emitBoxLocal(lambdaCtx, slot);
					}
				}
			}

			List<String> lambdaRequired = lambda.paramNames.subList(0,
					lambda.paramNames.size() - (lambda.variadic ? 1 : 0) - lambda.optionals);
			WasmIntFusionCompiler.unboxDeclaredParameters(lambdaRequired, lambda.bodyExprs, lambdaCtx);
			WasmDeclaredDoubles.unboxDeclaredParameters(lambdaRequired, lambda.bodyExprs, lambdaCtx);
			WasmDoubleArrayViews.enterFunction(lambda.bodyExprs, lambdaCtx);
			WasmPackedViews.enterFunction(lambdaRequired, lambda.bodyExprs, lambdaCtx);

			if (uncaughtLocations != null) {
				lambdaCtx.ucWrittenIn = uncaughtLocations.lambdaWrittenIn.get(lambda.funcId());
			}
			WasmUncaughtLocations.open(lambdaCtx,
					uncaughtLocations == null ? null : uncaughtLocations.lambdaSpecs.get(lambda.funcId()));
			try {
				for (int i = 0; i < lambda.bodyExprs.size(); i++) {
					// Non-tail statements compile for effect, like a defun body's.
					if (i < lambda.bodyExprs.size() - 1) {
						WasmExprCompiler.compileForEffect(lambda.bodyExprs.get(i), lambdaCtx);
					}
					else {
						lambdaCtx.tailPosition = true;
						WasmUncaughtLocations.tailForm(lambdaCtx, lambda.bodyExprs.get(i));
						WasmExprCompiler.compileExpr(lambda.bodyExprs.get(i), lambdaCtx);
					}
				}
			}
			catch (RuntimeException ex) {
				// A literal form compiled ahead is left to the compiled eval when a
				// lambda
				// of its function, or of the top level calling it, fails
				// (CompiledAheadSite).
				LispVal body = LispNil.INSTANCE;
				for (int i = lambda.bodyExprs.size() - 1; i >= 0; i--) {
					body = new LispCons(lambda.bodyExprs.get(i), body);
				}
				throw CompiledAheadSite.markCalls(CompiledAheadSite.mark(ex, lambdaCtx.writtenIn), body);
			}
			if (lambda.bodyExprs.isEmpty()) {
				// An empty-body (lambda ()) returns nil.
				lambdaWriter.write(Instruction.REF_NULL);
				lambdaWriter.writeHeapType(Type.EQ);
			}
			WasmUncaughtLocations.close(lambdaCtx);
			lambdaWriter.write(Instruction.END);

			lambdaFunctionBodies.add(buildLocalsAndPatch(lambdaCtx, lambda.paramNames.size() + 1, lambdaBody));
			valueMakers.close();
			lambdaIdx++;
		}
		WasmUncaughtLocations.finishFramePredicate(uncaughtLocations, lambdaFunctionBodies, functions);
		stringTable.attributing(false);

		// Build dispatch function bodies
		int numDefuns = defuns.size();
		int numLambdas = lambdaDecls.size();

		// Build host-callable export wrappers (all modes; component mode restricts the
		// types to Tier-1 scalars and lifts each wrapper into a component-model export).
		// Each (rontolisp:wasm-export ...) directive becomes a thin wrapper function
		// appended after
		// all user defuns and lambdas, exported under its Lisp name with a host-friendly
		// numeric / memory signature. Indices: wrapper function indices follow the
		// lambdas;
		// wrapper type indices follow TYPE_HASH_BUCKETS (the last fixed type).
		List<ExportPlan> exportPlans = new ArrayList<>();
		List<byte[]> exportBodies = new ArrayList<>();
		// Memory-backed exports (:string/:s-expr) need two appended helper functions: the
		// host-facing bump allocator __ronto_alloc and the _str_from_mem string builder.
		// They precede the wrappers so the fixed FUNC_* constants are unaffected. In
		// component (non-serve) mode the host reaches __ronto_alloc through the appended
		// cabi_realloc instead of calling it directly.
		boolean exportUsesMemory = exportDecls.stream().anyMatch(WasmExportCompiler::usesMemory);
		int exportHelperBase = userFuncBase() + numDefuns + numLambdas;
		// A :string import result is written into linear memory by the host and boxed
		// with the same _str_from_mem helper, so it forces the helper pair on too.
		boolean importUsesStrFromMem = importDecls.stream().anyMatch(WasmImportCompiler::usesStrFromMem);
		// A component-import wrapper stages arguments and lifts string results through
		// the same helper pair (__ronto_alloc for the return area, _str_from_mem for
		// host-written bytes), so any bound interface forces the helpers on.
		// The :bytes boundary type (raw (unsigned-byte 8) transfers, both directions):
		// its wrappers stage through __ronto_alloc and call the three _bytes_* helpers
		// below, all gated on the designator actually appearing so every other module
		// stays byte-identical.
		boolean bytesBoundary = exportDecls.stream().anyMatch(WasmExportCompiler::usesBytes)
				|| importDecls.stream().anyMatch(WasmImportCompiler::usesBytes);
		// A component byte-stream read (http.lisp's body-stream-read, sockets' recv)
		// lifts its chunk as a packed (unsigned-byte 8) vector -- the raw octets, no
		// decode -- through the same _bytes_from_mem helper, so a byte-stream reader
		// forces that one helper on (its two siblings stay gated on the :bytes
		// designator). Every module without one is byte-identical.
		boolean streamReadsBytes = componentAsyncWrappers.values()
			.stream()
			.anyMatch(WasmComponentImportCompiler.Async::byteElement);
		// A component import bound with :octets t lifts a list<u8> in its result as the
		// same packed vector, so it forces the helper on too -- only where such a result
		// exists, so an :octets binding with none is byte-identical to one without.
		boolean liftsOctets = componentImportWrappers.values()
			.stream()
			.anyMatch(WasmComponentImportCompiler.Decl::liftsOctets)
				|| componentCallLiftWrappers.values()
					.stream()
					.anyMatch(WasmComponentImportCompiler.AsyncCall::liftsOctets)
				|| componentCallWaitWrappers.values()
					.stream()
					.anyMatch(WasmComponentImportCompiler.AsyncCall::liftsOctets)
				|| componentAsyncWrappers.values().stream().anyMatch(WasmComponentImportCompiler.Async::liftsOctets)
				// a canonical export bound with :octets t lifts a list<u8> parameter so
				|| exportDecls.stream().anyMatch(decl -> decl.wit() != null && decl.wit().liftsOctets());
		boolean bytesFromMem = bytesBoundary || streamReadsBytes || liftsOctets;
		// An import wrapper that stages two or more :string/:s-expr PARAMETERS needs the
		// park allocator under --reentrant (the regions must survive a park, and an
		// absolute pop is what interleaved extents cannot share), and the park helpers
		// ride on the memory pair. Serialised staging needs neither, so only a reentrant
		// module changes shape.
		boolean importStagesMemoryParams = importDecls.stream().anyMatch(WasmImportCompiler::stagesMemoryParams);
		boolean memoryHelpers = exportUsesMemory || importUsesStrFromMem || bytesBoundary
				|| importDecls.stream().anyMatch(WasmMemoryIntrinsic::needsArena)
				|| (this.reentrant && importStagesMemoryParams) || !componentImportWrappers.isEmpty()
				|| !componentAsyncWrappers.isEmpty() || !componentCallStartWrappers.isEmpty()
				|| !componentTaskReturnWrappers.isEmpty();
		int allocFuncIndex = memoryHelpers ? exportHelperBase : -1;
		int strFromMemFuncIndex = memoryHelpers ? exportHelperBase + 1 : -1;
		// Host arena API: __ronto_alloc_mark / __ronto_alloc_reset, appended right after
		// the two memory helpers. Emitted only when the module EXPORTS its memory -- i.e.
		// never under --component, where the memory is imported and the host reaches the
		// heap through the canonical cabi_realloc / cabi_post_* pair instead (which does
		// the same intern-guarded pop for itself). So every component module stays
		// byte-identical.
		boolean hostArena = memoryHelpers && !this.component;
		int memoryHelperCount = memoryHelpers ? (hostArena ? 4 : 2) : 0;
		int allocMarkFuncIndex = hostArena ? exportHelperBase + 2 : -1;
		int allocResetFuncIndex = hostArena ? exportHelperBase + 3 : -1;
		// The :bytes marshalling helpers, appended right after the memory helpers:
		// _bytes_from_mem ((i32,i32)->(ref null eq), reuses TYPE_RAT_NEW), then
		// _bytes_copy and _bytes_fill (((ref null eq),i32,i32)->i32, one appended
		// signature at abiTypeBase shared by both).
		int bytesFromMemFuncIndex = bytesFromMem ? exportHelperBase + memoryHelperCount : -1;
		int bytesCopyFuncIndex = bytesBoundary ? exportHelperBase + memoryHelperCount + 1 : -1;
		int bytesFillFuncIndex = bytesBoundary ? exportHelperBase + memoryHelperCount + 2 : -1;
		int bytesHelperCount = bytesBoundary ? 3 : (bytesFromMem ? 1 : 0);
		// The ended-stream latch's _stream_rename and _stream_latch, after the bytes
		// helpers: in a module with the latch's list.
		int latchHelperBase = exportHelperBase + memoryHelperCount + bytesHelperCount;
		int latchHelperCount = streamEndedGlobalIndex >= 0 ? 2 : 0;
		final WasmFutureRuntimeBuilder.StreamLatch streamLatch = latchHelperCount > 0
				? new WasmFutureRuntimeBuilder.StreamLatch(latchHelperBase, latchHelperBase + 1) : null;
		// The --reentrant park-block allocator
		// (WasmExportRuntimeBuilder.buildParkAllocBody):
		// _park_alloc / _park_free (both exported -- the host's cross-call staging must
		// come from park blocks too) and _park_str_result (the export wrappers'
		// :string/:s-expr result staging, host-freed). Appended after the latch's
		// helpers;
		// present exactly when a reentrant module has any memory-typed boundary, so
		// every other module is byte-identical.
		boolean parkHelpers = this.reentrant && memoryHelpers;
		int parkAllocFuncIndex = parkHelpers ? latchHelperBase + latchHelperCount : -1;
		int parkFreeFuncIndex = parkHelpers ? parkAllocFuncIndex + 1 : -1;
		int parkStrResultFuncIndex = parkHelpers ? parkAllocFuncIndex + 2 : -1;
		int parkHelperCount = parkHelpers ? 3 : 0;
		ctxBuilder.hostRefTypeIndex(this.usesHostRefs ? hostRefTypeIndex() : -1);
		ctxBuilder.parkAllocFuncIndex(parkAllocFuncIndex)
			.parkFreeFuncIndex(parkFreeFuncIndex)
			.parkStrResultFuncIndex(parkStrResultFuncIndex);
		// __ronto_seed_random (i64) -> (): the host's escape hatch out of the --no-wasi
		// generator's constant start state (WasmIoRuntimeBuilder.buildSeedRandomBody).
		// Appended after the memory helpers, so it shifts only the COMPUTED wrapper/ABI
		// bases below -- every fixed FUNC_* constant is under userFuncBase(). Core-module
		// shape only: a reactor component would have to LIFT it to expose it at all.
		// Under --host-random there is no module-local generator state left to seed, so
		// the hook is not emitted at all rather than exported as a no-op that a host
		// could reasonably read as "seeding still matters here".
		boolean seedRandom = this.noWasi && !this.component && !this.hostRandom;
		int seedRandomFuncIndex = seedRandom ? latchHelperBase + latchHelperCount + parkHelperCount : -1;
		// __ronto_set_time (i64) -> (): the same move for the clock -- the host hands
		// over the one value it really knows and the module could never invent
		// (WasmIoRuntimeBuilder.buildSetTimeBody). Emitted on every --no-wasi CORE
		// module, independently of the seed hook (--host-random retires that one but
		// leaves the clock exactly as it was), and NOT on the reactor component, for the
		// same reason: its top level runs at instantiation, so there is no window in
		// which a host could set the time before the load-time reads.
		boolean setTime = this.noWasi && !this.component;
		int setTimeFuncIndex = setTime ? latchHelperBase + latchHelperCount + parkHelperCount + (seedRandom ? 1 : 0)
				: -1;
		int helperFuncCount = memoryHelperCount + bytesHelperCount + latchHelperCount + parkHelperCount
				+ (seedRandom ? 1 : 0) + (setTime ? 1 : 0);
		// Unique host-import slots. Two Lisp wrappers can bind the SAME host function --
		// a serve+fetch program's two spliced halves may each call
		// wasi:http/types.fields-append, body-stream-read, ... in their own
		// %-package -- and the component model forbids a core module from importing one
		// (module, field) twice. So the wrappers stay distinct defuns but SHARE one core
		// import: this list has one entry per unique (module, field), and every wrapper
		// of
		// that function calls its slot's placeholder ordinal. Order = wasm-import decls,
		// then
		// component-import decls, then drops (the hostImports / import-type order below).
		// A
		// program with no overlap gets one slot per wrapper, exactly as before, so its
		// bytes
		// do not change.
		record ImportSlot(String module, String field, Type[] params, Type[] results) {
		}
		LinkedHashMap<String, Integer> importSlotIndex = new LinkedHashMap<>();
		List<ImportSlot> importSlots = new ArrayList<>();
		for (WasmImportCompiler.Decl decl : importWrappers.values()) {
			if (WasmMemoryIntrinsic.isIntrinsic(decl)) {
				continue;
			}
			if (importSlotIndex.putIfAbsent(decl.module() + "\0" + decl.field(), importSlots.size()) == null) {
				importSlots.add(new ImportSlot(decl.module(), decl.field(), WasmImportCompiler.hostParamTypes(decl),
						WasmImportCompiler.hostResultTypes(decl)));
			}
		}
		for (WasmComponentImportCompiler.Decl decl : componentImportWrappers.values()) {
			if (importSlotIndex.putIfAbsent(decl.module() + "\0" + decl.field(), importSlots.size()) == null) {
				importSlots
					.add(new ImportSlot(decl.module(), decl.field(), WasmComponentImportCompiler.hostParamTypes(decl),
							WasmComponentImportCompiler.hostResultTypes(decl)));
			}
		}
		for (WasmComponentImportCompiler.Drop drop : componentDropWrappers.values()) {
			if (importSlotIndex.putIfAbsent(drop.module() + "\0" + drop.field(), importSlots.size()) == null) {
				importSlots.add(new ImportSlot(drop.module(), drop.field(),
						WasmComponentImportCompiler.dropParamTypes(), new Type[] {}));
			}
		}
		for (WasmComponentImportCompiler.Async async : componentAsyncWrappers.values()) {
			if (importSlotIndex.putIfAbsent(async.module() + "\0" + async.field(), importSlots.size()) == null) {
				importSlots.add(new ImportSlot(async.module(), async.field(),
						WasmComponentImportCompiler.asyncParamTypes(async),
						WasmComponentImportCompiler.asyncResultTypes(async)));
			}
		}
		// Async-lowered calls, then the waitable builtins each calling interface shares
		// (one set per interface, driven by every await wrapper of that interface), then
		// the task-return built-ins.
		for (WasmComponentImportCompiler.AsyncCall call : componentCallStartWrappers.values()) {
			if (importSlotIndex.putIfAbsent(call.module() + "\0" + call.field(), importSlots.size()) == null) {
				importSlots
					.add(new ImportSlot(call.module(), call.field(), WasmComponentImportCompiler.hostParamTypes(call),
							WasmComponentImportCompiler.hostResultTypes(call)));
			}
		}
		// The waitable built-ins are the same canonical ones whichever interface's module
		// they are imported from, so the first interface binding one serves them all.
		final Map<String, Integer> waitableSlots = new HashMap<>();
		for (WasmComponentImportCompiler.Import imported : componentImports) {
			for (String field : imported.waitables()) {
				Integer slot = waitableSlots.get(field);
				if (slot == null) {
					slot = importSlots.size();
					waitableSlots.put(field, slot);
					importSlots.add(new ImportSlot(imported.ifaceId(), field,
							WasmComponentImportCompiler.waitableParamTypes(field),
							WasmComponentImportCompiler.waitableResultTypes(field)));
				}
				importSlotIndex.put(imported.ifaceId() + "\0" + field, slot);
			}
		}
		for (WasmComponentImportCompiler.TaskReturn tr : componentTaskReturnWrappers.values()) {
			if (importSlotIndex.putIfAbsent(tr.module() + "\0" + tr.field(), importSlots.size()) == null) {
				importSlots.add(new ImportSlot(tr.module(), tr.field(),
						WasmComponentImportCompiler.taskReturnParamTypes(tr), new Type[] {}));
			}
		}
		// The scheduler's waitable trio: any async-calling interface's builtins work
		// (they alias the same canonical built-ins as every other interface's), so the
		// first one's ordinals are wired into the async runtime (_subtask_future /
		// _sched_loop). Null when the program binds no async-calling interface --
		// nothing can produce a host-backed pending future there, and the two
		// scheduler members become unreachable stubs.
		WasmFutureRuntimeBuilder.Sched schedWiring = null;
		if (this.asyncMode) {
			for (WasmComponentImportCompiler.Import imported : componentImports) {
				if (imported.calls().isEmpty() && imported.asyncs().isEmpty()) {
					continue;
				}
				String schedIface = imported.ifaceId();
				schedWiring = new WasmFutureRuntimeBuilder.Sched(waitOrdinals(importSlotIndex, schedIface),
						schedRegistryGlobalIndex, schedSetGlobalIndex, schedReadFreeGlobalIndex, allocFuncIndex,
						strFromMemFuncIndex, bytesFromMemFuncIndex, streamLatch, schedNextTurnGlobalIndex,
						streamWriters.stream()
							.map(async -> Objects.requireNonNull(functions.get(async.lispName())))
							.peek(designatorFlow::isCalledWithAnything)
							.map(WasmFunctionInfo::callIndex)
							.toList());
				break;
			}
		}
		final WasmFutureRuntimeBuilder.Sched sched = schedWiring;
		// The callback-task built-ins ($sched): context slots, the doorbell stream and
		// the scheduler's waitable-set new/join pair -- an interface's, or its own where
		// none binds one -- imported exactly when the module has a callback-lifted
		// export (serve's handle; the component builder canon-defines them into a
		// synthesized "$sched" core instance).
		WasmFutureRuntimeBuilder.Cb cbWiring = null;
		if (cbMode) {
			for (String field : WasmComponentImportCompiler.SCHED_FIELDS) {
				Integer waitable = waitableSlots.get(WasmComponentImportCompiler.waitableOf(field));
				if (waitable != null) {
					importSlotIndex.put(WasmComponentImportCompiler.SCHED_MODULE + "\0" + field, waitable);
				}
				else if (importSlotIndex.putIfAbsent(WasmComponentImportCompiler.SCHED_MODULE + "\0" + field,
						importSlots.size()) == null) {
					importSlots.add(new ImportSlot(WasmComponentImportCompiler.SCHED_MODULE, field,
							WasmComponentImportCompiler.schedParamTypes(field),
							WasmComponentImportCompiler.schedResultTypes(field)));
				}
			}
			cbWiring = new WasmFutureRuntimeBuilder.Cb(
					schedOrdinal(importSlotIndex, WasmComponentImportCompiler.FIELD_CONTEXT_GET_0),
					schedOrdinal(importSlotIndex, WasmComponentImportCompiler.FIELD_CONTEXT_SET_0),
					schedOrdinal(importSlotIndex, WasmComponentImportCompiler.FIELD_DOORBELL_NEW),
					schedOrdinal(importSlotIndex, WasmComponentImportCompiler.FIELD_DOORBELL_READ),
					schedOrdinal(importSlotIndex, WasmComponentImportCompiler.FIELD_DOORBELL_WRITE),
					schedOrdinal(importSlotIndex, WasmComponentImportCompiler.FIELD_SCHED_SET_NEW),
					schedOrdinal(importSlotIndex, WasmComponentImportCompiler.FIELD_SCHED_JOIN), schedSetGlobalIndex,
					tasksGlobalIndex, taskSeqGlobalIndex);
		}
		final WasmFutureRuntimeBuilder.Cb cb = cbWiring;
		// The built-ins of each resource the world exports (canon resource.new / .rep /
		// .drop, which the component defines over its own resource type): the export
		// wrappers call them where a handle crosses. Last in the ordinal space, so a
		// program that exports no resource keeps every ordinal it had.
		Map<String, ExportHandles.Resource> exportedResources = new LinkedHashMap<>();
		for (WasmExportCompiler.Decl decl : exportDecls) {
			String resource = decl.destructorOf();
			if (resource == null) {
				continue;
			}
			if ((!this.component && !this.noWasi) || this.serve) {
				throw new UnsupportedOperationException("rontolisp:wasm-export '" + decl.exportName()
						+ "' is the destructor of the resource '" + resource + "', which a component exports"
						+ " (--component), or a --no-wasi module through its --emit-js-glue glue; a WASI module's"
						+ " host calls a core export with core values, which hold no resource");
			}
			String module = ExportHandles.module(Objects.requireNonNull(decl.iface()));
			int[] ordinals = new int[ExportHandles.FIELDS.size()];
			for (int i = 0; i < ordinals.length; i++) {
				String field = ExportHandles.FIELDS.get(i) + resource;
				ordinals[i] = importSlots.size();
				importSlotIndex.put(module + "\0" + field, ordinals[i]);
				importSlots.add(new ImportSlot(module, field, new Type[] { Type.I32 },
						i == ExportHandles.DROP ? new Type[] {} : new Type[] { Type.I32 }));
			}
			exportedResources.put(decl.iface() + "#" + resource, new ExportHandles.Resource(ordinals[ExportHandles.NEW],
					ordinals[ExportHandles.REP], ordinals[ExportHandles.DROP]));
		}
		final ExportHandles exportHandles = exportedResources.isEmpty() ? null
				: ExportHandles.of(exportedResources, exportDecls, name -> {
					WasmFunctionInfo helper = functions.get(name);
					if (helper == null) {
						throw new IllegalStateException("the program exports a resource without " + name);
					}
					designatorFlow.isCalledWithAnything(helper);
					return helper.callIndex();
				});
		// The drop of each resource the component imports that an export borrows: the
		// export releases what it was lent through the built-in a binding's
		// <resource>-drop imports, one slot shared. Last, so a program whose exports
		// borrow nothing keeps every ordinal it had.
		final Map<String, Integer> exportDrops = new LinkedHashMap<>();
		for (WasmComponentImportCompiler.Import imported : componentImports) {
			for (String resource : imported.exportUses().borrowed()) {
				String field = WasmComponentImportCompiler.DROP_PREFIX + resource;
				Integer ordinal = importSlotIndex.putIfAbsent(imported.ifaceId() + "\0" + field, importSlots.size());
				if (ordinal == null) {
					ordinal = importSlots.size();
					importSlots.add(new ImportSlot(imported.ifaceId(), field,
							WasmComponentImportCompiler.dropParamTypes(), new Type[] {}));
				}
				exportDrops.put(imported.ifaceId() + "#" + resource, ordinal);
			}
		}
		// Fill in the deferred import wrapper bodies now that the helper indices are
		// known (their positions in userFunctionBodies were reserved in Pass 2a). Each
		// wrapper calls its (module, field) slot's ordinal, so duplicate bindings
		// collapse
		// onto one import.
		{
			for (WasmImportCompiler.Decl decl : importWrappers.values()) {
				if (WasmMemoryIntrinsic.isIntrinsic(decl)) {
					userFunctionBodies.set(Objects.requireNonNull(importBodySlots.get(decl.name())),
							WasmImportCompiler.buildIntrinsicBody(ctxBuilder, decl, strFromMemFuncIndex, allocFuncIndex,
									allocMarkFuncIndex, allocResetFuncIndex, bytesFromMemFuncIndex));
					continue;
				}
				int ordinal = Objects.requireNonNull(importSlotIndex.get(decl.module() + "\0" + decl.field()));
				// The literal call-site lowering settled its own ordinal from the
				// declarations alone, long before this list existed
				// (WasmImportCompiler.hostImportOrdinal); a site calling one placeholder
				// while the wrapper calls another would be a silently wrong host call, so
				// the two answers are checked against each other rather than trusted.
				if (ordinal != WasmImportCompiler.hostImportOrdinal(importWrappers, decl.name())) {
					throw new IllegalStateException(
							"host import ordinal disagrees for " + decl.name() + ": slot " + ordinal + " vs site "
									+ WasmImportCompiler.hostImportOrdinal(importWrappers, decl.name()));
				}
				byte[] body = WasmImportCompiler.buildWrapperBody(ctxBuilder, decl, ordinal, strFromMemFuncIndex,
						allocFuncIndex, bytesCopyFuncIndex, bytesFillFuncIndex, bytesFromMemFuncIndex);
				userFunctionBodies.set(Objects.requireNonNull(importBodySlots.get(decl.name())), body);
			}
			for (WasmComponentImportCompiler.Decl decl : componentImportWrappers.values()) {
				int ordinal = Objects.requireNonNull(importSlotIndex.get(decl.module() + "\0" + decl.field()));
				byte[] body = WasmComponentImportCompiler.buildWrapperBody(ctxBuilder, decl, ordinal, allocFuncIndex,
						strFromMemFuncIndex, bytesFromMemFuncIndex);
				userFunctionBodies.set(Objects.requireNonNull(importBodySlots.get(decl.lispName())), body);
			}
			for (WasmComponentImportCompiler.Drop drop : componentDropWrappers.values()) {
				int ordinal = Objects.requireNonNull(importSlotIndex.get(drop.module() + "\0" + drop.field()));
				byte[] body = WasmComponentImportCompiler.buildDropBody(ctxBuilder, drop, ordinal);
				userFunctionBodies.set(Objects.requireNonNull(importBodySlots.get(drop.lispName())), body);
			}
			for (WasmComponentImportCompiler.Async async : componentAsyncWrappers.values()) {
				int ordinal = Objects.requireNonNull(importSlotIndex.get(async.module() + "\0" + async.field()));
				WasmComponentImportCompiler.WaitOrdinals asyncWaitOrdinals = waitOrdinals(importSlotIndex,
						async.module());
				if (async.op() == WasmComponentImportCompiler.AsyncOp.WRITE_BEHIND
						|| async.op() == WasmComponentImportCompiler.AsyncOp.WRITE_PLACE) {
					if (sched == null) {
						throw new UnsupportedOperationException("'" + async.lispName()
								+ "' leaves a write in flight, which the program has to await; the alias's -write waits"
								+ " where it is");
					}
					byte[] body;
					if (async.op() == WasmComponentImportCompiler.AsyncOp.WRITE_PLACE) {
						body = WasmStreamWriteBuilder.buildPlace(asyncWaitOrdinals, sched.setGlobal());
					}
					else {
						// a call that may give a place withdraws its write
						String cancel = async.module() + "\0" + WasmComponentImportCompiler
							.asyncField(WasmComponentImportCompiler.AsyncOp.WRITE_PLACE, async.alias());
						body = WasmStreamWriteBuilder.build(new WasmStreamWriteBuilder.Wiring(streamWritesTypeIndex(),
								streamEndedGlobalIndex + 1 + streamWriters.indexOf(async), streamWriters.size() > 1,
								ordinal, importSlotIndex.getOrDefault(cancel, -1), asyncWaitOrdinals, sched,
								asyncFuncBase(), asyncTypeBase(), this.identitySlots, this.charvecPossible));
					}
					userFunctionBodies.set(Objects.requireNonNull(importBodySlots.get(async.lispName())), body);
					continue;
				}
				// a settling wrapper writes again what its cancel-write withdrew
				int writeOrdinal = async.op() == WasmComponentImportCompiler.AsyncOp.WRITE_SETTLE
						? Objects.requireNonNull(
								importSlotIndex.get(async.module() + "\0"
										+ WasmComponentImportCompiler
											.asyncField(WasmComponentImportCompiler.AsyncOp.WRITE, async.alias())))
						: -1;
				byte[] body = WasmComponentImportCompiler.buildAsyncBody(ctxBuilder, async, ordinal, asyncWaitOrdinals,
						allocFuncIndex, strFromMemFuncIndex, bytesFromMemFuncIndex, sched, streamLatch, writeOrdinal);
				userFunctionBodies.set(Objects.requireNonNull(importBodySlots.get(async.lispName())), body);
			}
			for (WasmComponentImportCompiler.AsyncCall call : componentCallStartWrappers.values()) {
				int ordinal = Objects.requireNonNull(importSlotIndex.get(call.module() + "\0" + call.field()));
				byte[] body = WasmComponentImportCompiler.buildAsyncStartBody(ctxBuilder, call, ordinal, allocFuncIndex,
						strFromMemFuncIndex, answersPendingGlobalIndex);
				userFunctionBodies.set(Objects.requireNonNull(importBodySlots.get(call.startName())), body);
			}
			for (WasmComponentImportCompiler.AsyncCall call : componentCallLiftWrappers.values()) {
				byte[] body = WasmComponentImportCompiler.buildAsyncLiftBody(ctxBuilder, call, allocFuncIndex,
						strFromMemFuncIndex, bytesFromMemFuncIndex, answersPendingGlobalIndex);
				userFunctionBodies.set(Objects.requireNonNull(importBodySlots.get(call.liftName())), body);
			}
			for (WasmComponentImportCompiler.AsyncCall call : componentCallWaitWrappers.values()) {
				byte[] body = WasmComponentImportCompiler.buildAsyncWaitBody(ctxBuilder, call,
						waitOrdinals(importSlotIndex, call.module()), allocFuncIndex, strFromMemFuncIndex,
						bytesFromMemFuncIndex, answersPendingGlobalIndex);
				userFunctionBodies.set(Objects.requireNonNull(importBodySlots.get(call.waitName())), body);
			}
			for (WasmComponentImportCompiler.TaskReturn tr : componentTaskReturnWrappers.values()) {
				int ordinal = Objects.requireNonNull(importSlotIndex.get(tr.module() + "\0" + tr.field()));
				byte[] body = WasmComponentImportCompiler.buildTaskReturnBody(ctxBuilder, tr, ordinal, allocFuncIndex,
						strFromMemFuncIndex);
				userFunctionBodies.set(Objects.requireNonNull(importBodySlots.get(tr.lispName())), body);
			}
		}
		if (!exportDecls.isEmpty()) {
			UncaughtReport.Reporter exportReporter = UncaughtReport.reporter(topLevelExprs);
			int wrapperFuncIndex = exportHelperBase + helperFuncCount;
			int wrapperTypeIndex = fixedTypeCount();
			for (WasmExportCompiler.Decl decl : exportDecls) {
				// Component-model exports (non-serve --component): scalars lift
				// synchronously with no canonical options; :string/:s-expr lift through
				// the canonical string ABI over the appended cabi_realloc / post-return
				// / retptr-shim helpers.
				// :bytes is a core-module transfer (Preview 1 / --no-wasi): the component
				// boundary would have to lift it as a canonical-ABI list<u8>, which is
				// its
				// own change, so refuse it eagerly with the reason.
				if (this.component && WasmExportCompiler.usesBytes(decl)) {
					throw new UnsupportedOperationException("rontolisp:wasm-export '" + decl.name()
							+ "' declares :bytes, a core-module (Preview 1 / --no-wasi) boundary type; the"
							+ " --component path does not lift it yet");
				}
				// A canonical export's types are a component's, or a --no-wasi module's,
				// whose glue lifts and lowers them in JavaScript: a WASI module's host
				// calls a core export with core values, which say no record.
				WitExportSignature wit = decl.wit();
				if (wit != null && !this.component && !this.noWasi) {
					throw new UnsupportedOperationException(wit.at() + ": export '" + decl.exportName()
							+ "' carries a type only a component's export does (--component), or a --no-wasi module's"
							+ " through its --emit-js-glue glue; a WASI module exports the flat types alone ("
							+ BoundaryType.witNames() + ")");
				}
				// What the result stages stays until the glue has lifted it, under the
				// call's bracket, which overlapped calls would share.
				if (wit != null && this.reentrant) {
					throw new UnsupportedOperationException(wit.at() + ": export '" + decl.exportName()
							+ "' carries a type the flat set does not, whose answer stays on the bump heap until the"
							+ " glue has read it, which overlapped calls would share; drop --reentrant");
				}
				if (this.component && !this.serve && !WasmExportCompiler.isResourceExportName(decl)) {
					if (!WasmExportCompiler.COMPONENT_EXPORT_NAME.matcher(decl.exportName()).matches()) {
						throw new UnsupportedOperationException("rontolisp:wasm-export name '" + decl.exportName()
								+ "' is not a valid component-model export name (lower-kebab-case words, e.g."
								+ " \"sum-squared\"); rename it with :as \"kebab-name\"");
					}
					// The core module already exports "run" (the lifted wasi:cli/run
					// entry); a second core export under the same name would make the
					// module invalid. A --no-wasi reactor exports no run at all, so the
					// name is free there.
					if ("run".equals(decl.exportName()) && !this.noWasi) {
						throw new UnsupportedOperationException("rontolisp:wasm-export name 'run' collides with the"
								+ " component's wasi:cli/run entry; rename it with :as");
					}
				}
				WasmFunctionInfo target = functions.get(decl.name());
				if (target == null || !userDefinedNames.contains(decl.name())) {
					throw new UnsupportedOperationException(
							"rontolisp:wasm-export names an unknown function (must be a top-level defun): "
									+ decl.name());
				}
				if (target.variadic()) {
					// Its physical parameters are no signature a host can fill: an
					// optional is an argument or the UNSUPPLIED marker, the rest a list
					// (the JVM backend's jvm-export refuses it with the same words).
					throw new UnsupportedOperationException("rontolisp:wasm-export cannot export '" + decl.name()
							+ "': its lambda list takes &optional/&rest/&key arguments, which have no fixed"
							+ " host signature");
				}
				if (decl.arity() != target.paramCount()) {
					throw new UnsupportedOperationException("rontolisp:wasm-export arity mismatch for '" + decl.name()
							+ "': declared " + decl.arity() + " params, but the function takes " + target.paramCount());
				}
				// A canonical export's scratch is the two pools its marshalling draws
				// from, sized by what its types' nesting measured.
				WasmComponentImportCompiler.ExportPools pools = wit == null ? null
						: WasmComponentImportCompiler.measureExport(ctxBuilder, decl, allocFuncIndex,
								strFromMemFuncIndex, bytesFromMemFuncIndex, exportHandles, exportDrops);
				ByteArrayOutputStream bodyStream = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
				WasmWriter bodyWriter = new WasmWriter(bodyStream);
				Ctx wrapperCtx = ctxBuilder.writer(bodyWriter).bodyStream(bodyStream).build();
				// What a call leaves uncaught is reported where the entry's is; serve's
				// handler is the serve loop's to report.
				wrapperCtx.exportsReportUncaught = uncaughtReportPad && !this.serve;
				wrapperCtx.uncaughtReporter = exportReporter;
				int paramSlots = WasmExportCompiler.paramSlotCount(decl);
				// The wrapper's typed scratch locals occupy the slots directly after the
				// parameters, so the boxing code can address them by a base it knows
				// before emission; the (ref null eq) temps allocTemp hands out follow,
				// then what a report compiled into the wrapper asks for.
				List<Type> scratch = pools == null ? WasmExportCompiler.scratchTypes(decl) : pools.types();
				// An async func's call may wait with its mark taken, and the host runs a
				// plain func of the instance meanwhile: the wrapper holds its call's
				// mark in three locals behind the scratch (WasmExportCompiler.emitBody).
				int heldMark = -1;
				if (this.component && !this.serve && WasmExportCompiler.waitsOverMemory(decl)) {
					heldMark = paramSlots + scratch.size();
					scratch = new ArrayList<>(scratch);
					scratch.addAll(List.of(Type.I32, Type.I32, Type.I32));
				}
				// What a canonical result stages is released by the post-return of the
				// core's own cabi_realloc, the first function behind the wrappers; a
				// core module's glue pops it with the call's bracket.
				WasmComponentImportCompiler.ExportMarshal marshal = pools == null ? null
						: WasmComponentImportCompiler.exportMarshal(wrapperCtx, decl, pools, allocFuncIndex,
								strFromMemFuncIndex, bytesFromMemFuncIndex,
								this.component ? exportHelperBase + helperFuncCount + exportDecls.size() : -1,
								exportHandles, exportDrops);
				// (the marshalling counts its pools alone)
				wrapperCtx.nextLocal = paramSlots + scratch.size();
				designatorFlow.isCalledWithAnything(target);
				WasmExportCompiler.emitBody(wrapperCtx, decl, target.callIndex(), strFromMemFuncIndex,
						bytesFromMemFuncIndex, bytesCopyFuncIndex, marshal, heldMark);
				exportBodies.add(assembleEntry(wrapperCtx, scratch, wrapperCtx.nextLocal - paramSlots - scratch.size(),
						new byte[0], bodyStream.toByteArray()));
				exportPlans.add(new ExportPlan(decl, target.funcIndex(), wrapperTypeIndex++, wrapperFuncIndex++));
			}
		}

		// The host glue the CLI's --emit-js-glue writes (compiler/HostGlueEmitter): the
		// JavaScript half of this boundary, from the same declarations the module was
		// built from, so the two sides cannot drift -- the gl-imports.js precedent. Built
		// HERE because every fact it needs is settled by now and none of it is re-walked:
		// the import/export declarations, the allocation bracket the module carries
		// (hostArena), and -- for the promising entries -- the same suspending-import
		// question the obligation lines above asked. What the shake drops later is no
		// such fact: the glue asks the module it runs for that. --component instantiates
		// through jco instead, and a WASI module's host is wasmtime, so only a --no-wasi
		// core module has glue to write at all.
		if (this.noWasi && !this.component) {
			List<HostGlueEmitter.Import> glueImports = new ArrayList<>();
			// --host-timer's waits the glue IMPLEMENTS, as it does the two below: they
			// hold
			// the module's call order, which is the glue's.
			List<HostGlueEmitter.Import> timerImports = new ArrayList<>();
			for (WasmImportCompiler.Decl decl : importWrappers.values()) {
				if (WasmMemoryIntrinsic.isIntrinsic(decl)) {
					continue;
				}
				HostGlueEmitter.Import imported = new HostGlueEmitter.Import(decl.module(), decl.field(),
						decl.paramTypes(), decl.returnType());
				if (HostTimer.imports(decl.name(), decl.module(), decl.field())) {
					timerImports.add(imported);
				}
				else {
					glueImports.add(imported);
				}
			}
			// --host-random routes random_get at an import no directive named, and one
			// the glue IMPLEMENTS rather than asks for: preview1 fixes what
			// random_get(buf, len) does, and filling linear memory is this side's job
			// anyway. Its declared shape is preview1's own, so a host that would rather
			// forward its WASI implementation still can.
			HostGlueEmitter.Import entropy = this.hostRandom ? new HostGlueEmitter.Import(HOST_RANDOM_MODULE,
					HOST_RANDOM_FIELD, List.of(BoundaryType.S32, BoundaryType.S32), BoundaryType.S32) : null;
			// --host-output's fd_write the same way: preview1 fixes what it does.
			HostGlueEmitter.Import output = this.hostOutput ? new HostGlueEmitter.Import(HOST_RANDOM_MODULE,
					HOST_OUTPUT_FIELD, List.of(BoundaryType.S32, BoundaryType.S32, BoundaryType.S32, BoundaryType.S32),
					BoundaryType.S32) : null;
			List<HostGlueEmitter.Export> glueExports = new ArrayList<>();
			// --host-timer's turn of the program's own, which the glue calls where the
			// module asks for it (env.wake) and offers no host as an entry point.
			boolean turn = false;
			// A resource the world exports: the glue makes its handles objects, and its
			// destructor is what disposing of one calls, no entry point of its own.
			List<HostGlueEmitter.Resource> glueResources = new ArrayList<>();
			for (ExportPlan plan : exportPlans) {
				WasmExportCompiler.Decl decl = plan.decl();
				if (hostTimer && HostTimer.turns(decl.name(), decl.exportName())) {
					turn = true;
					continue;
				}
				String resource = decl.destructorOf();
				if (resource != null) {
					String iface = Objects.requireNonNull(decl.iface());
					glueResources.add(new HostGlueEmitter.Resource(iface + "#" + resource, resource,
							ExportHandles.module(iface), decl.exportName()));
					continue;
				}
				// Under --host-timer EVERY entry is: a sleep is lowered to its wait only
				// in the backend, after the walk that asks which exports reach one.
				boolean promising = hostMaySuspend && (hostTimer || anySuspendingImportEscapes
						|| maySuspend.containsKey(decl.name())
						|| SuspendingImports.reaches(program, maySuspend.keySet(), this.hostFetch, decl.name()));
				glueExports.add(new HostGlueEmitter.Export(decl.exportName(), decl.paramTypes(), decl.returnType(),
						promising, decl.wit() == null ? null : WitGlueLayouts.of(decl.wit())));
			}
			// The two halves of this boundary the glue can WRITE rather than ask for --
			// both read off the imports that are here, never off a flag threaded down,
			// because what the module really imports is the whole of the question.
			//
			// A --host-fetch build whose reply body did NOT leave the envelope
			// (--host-boundary=envelope) fixes BOTH directions of env.fetch: the request
			// envelope and the whole reply, error arm included (compiler
			// /FetchResponseShape). With the body out of band the host also owns the
			// reader the octets come from and when the cursor moves, which is precisely
			// what a declaration cannot state -- so there the glue asks.
			// programUsesSymbol as well as the import: --host-fetch splices the
			// declaration ONLY for a program that fetches, so without that clause a
			// program declaring its OWN env.fetch -- any shape, any meaning -- would be
			// offered a host half implementing rontolisp's HTTP envelope for it.
			boolean derivedFetch = this.hostFetch && programUsesSymbol(program, LispNames.FETCH_QUALIFIED)
					&& imported(importWrappers, FetchResponseShape.HOST_IMPORT_FIELD);
			// And the reactor's own entry point takes the whole envelope -- a Request in,
			// a Response out -- on EITHER boundary: where the bodies left it, the reader
			// they come from is the platform Request the glue is already holding and the
			// Response it is already building, so that half stays derivable too.
			// Recognised by the synthesized BRIDGE defun rather than by the export name,
			// because "handle-request" is a name any program may choose and only this one
			// is the boundary the compile path built (compiler/ReactorEnvelope). BOTH
			// names, because the member alone is only half a fingerprint: a program may
			// spell a function %reactor-dispatch, and the synthesized bridge is always
			// exported under the transport's own export name as well.
			String envelopeExport = null;
			for (ExportPlan plan : exportPlans) {
				PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(plan.decl().name());
				String member = qn == null ? plan.decl().name() : qn.member();
				if (ReactorEnvelope.BRIDGE_FUNCTION.equalsIgnoreCase(member)
						&& ReactorEnvelope.EXPORT_NAME.equals(plan.decl().exportName())) {
					envelopeExport = plan.decl().exportName();
				}
			}
			// The canonical-ABI imports, which the glue lifts and lowers itself: one per
			// import slot, a resource's release included.
			List<HostGlueEmitter.WitImport> witImports = new ArrayList<>();
			for (WasmComponentImportCompiler.Decl decl : componentImportWrappers.values()) {
				witImports.add(WitGlueLayouts.of(decl));
			}
			for (WasmComponentImportCompiler.Drop drop : componentDropWrappers.values()) {
				witImports.add(WitGlueLayouts.of(drop));
			}
			this.hostGlue = new HostGlueEmitter.Surface(glueImports, entropy, output, glueExports, hostArena,
					"_initialize", derivedFetch, envelopeExport, this.reentrant, List.copyOf(witImports),
					List.copyOf(timerImports), turn, List.copyOf(glueResources),
					derivedFetch && FetchResponseShape.namesTimeout(program));
		}

		// Canonical string ABI for --component :string/:s-expr exports:
		// cabi_realloc (the host lowers string arguments through it; delegates to
		// __ronto_alloc and snapshots the CABI_MARK_* cells), one retptr shim per
		// :string/:s-expr-RETURNING export (MAX_FLAT_RESULTS = 1, so the lifted core
		// function returns a single i32 pointing at an 8-byte (ptr,len) record instead of
		// the wrapper's two values), and one cabi_post_* post-return per flat-result
		// signature (pops the bump heap to the snapshot once the host has copied the
		// results out, intern-count-guarded). All appended after every existing function
		// -- no index shifts -- and emitted ONLY under component (non-serve) with a
		// memory-typed export, so scalar-only components stay byte-identical to Tier 1.
		boolean componentStringAbi = this.component && !this.serve
				&& exportDecls.stream().anyMatch(WasmExportCompiler::usesMemory);
		List<ExportPlan> retptrShimPlans = new ArrayList<>();
		// kind -> the post-return's single flat-result core type (null = void result).
		LinkedHashMap<String, @org.jspecify.annotations.Nullable Type> componentPostKinds = new LinkedHashMap<>();
		if (componentStringAbi) {
			for (ExportPlan p : exportPlans) {
				if (WasmExportCompiler.returnsMemory(p.decl())) {
					retptrShimPlans.add(p);
				}
				if (WasmExportCompiler.usesMemory(p.decl())) {
					String kind = WasmExportCompiler.componentPostReturnKind(p.decl());
					componentPostKinds.putIfAbsent(kind, WasmExportCompiler.postReturnParam(kind));
				}
			}
		}
		// The type entries appended after the fixed types, the export wrappers and the
		// import signatures: the component string-ABI block, or (mutually exclusive,
		// since
		// the host arena is non-component only) the two arena signatures. Preview 1's
		// fd_seek signature slots in between -- it is the one appended import whose
		// shape (i32, i64, i32, i32) -> i32 no fixed type already has, so it is also the
		// one that has to be counted here.
		int fdSeekTypeIndex = preview1FilePosition ? fixedTypeCount() + exportPlans.size() + importSlots.size() : -1;
		// path_filestat_get(fd, flags, path, path_len, buf) -> errno is the other
		// appended shape: (i32 x 5) -> i32, which no fixed type carries either. It
		// follows fd_seek's entry, and only a program naming file-write-date has it.
		int pathStatTypeIndex = hostWriteDate
				? fixedTypeCount() + exportPlans.size() + importSlots.size() + (preview1FilePosition ? 1 : 0) : -1;
		// path_filestat_set_times(fd, flags, path, path_len, atim, mtim, fst_flags) ->
		// errno, (i32 x 4, i64, i64, i32) -> i32, follows it: only a program naming
		// %file-set-times has it.
		int setTimesTypeIndex = hostSetTimes ? fixedTypeCount() + exportPlans.size() + importSlots.size()
				+ (preview1FilePosition ? 1 : 0) + (hostWriteDate ? 1 : 0) : -1;
		// path_symlink(old_path, old_len, fd, new_path, new_len) -> errno is
		// path_filestat_get's (i32 x 5) -> i32: that one's type where the program has it,
		// else one more after set-times's.
		boolean symlinkType = hostMakeLink && !hostWriteDate;
		int symlinkTypeIndex = !hostMakeLink ? -1 : hostWriteDate ? pathStatTypeIndex : fixedTypeCount()
				+ exportPlans.size() + importSlots.size() + (preview1FilePosition ? 1 : 0) + (hostSetTimes ? 1 : 0);
		// path_link(old_fd, old_flags, old_path, old_len, new_fd, new_path, new_len) ->
		// errno, (i32 x 7) -> i32, follows: only a program naming %make-hard-link has it.
		int hardLinkTypeIndex = hostHardLink
				? fixedTypeCount() + exportPlans.size() + importSlots.size() + (preview1FilePosition ? 1 : 0)
						+ (hostWriteDate ? 1 : 0) + (hostSetTimes ? 1 : 0) + (symlinkType ? 1 : 0)
				: -1;
		int abiTypeBase = fixedTypeCount() + exportPlans.size() + importSlots.size() + (preview1FilePosition ? 1 : 0)
				+ (hostWriteDate ? 1 : 0) + (hostSetTimes ? 1 : 0) + (symlinkType ? 1 : 0) + (hostHardLink ? 1 : 0);
		// _funcref's (i32) -> (ref null eq) signature, appended after every entry
		// above (the component string-ABI block or the arena pair, the :bytes
		// helper, the park helper and the shared host-hook signature), so no
		// existing type index moves. Only meaningful when this module carries
		// _funcref (emitsFuncref); every other module's type section is untouched.
		int appendedTypeEnd = abiTypeBase
				+ (componentStringAbi ? 1 + componentPostKinds.size() + retptrShimPlans.size() : 0)
				+ (hostArena ? 2 : 0) + (bytesBoundary ? 1 : 0) + (parkHelpers ? 1 : 0)
				+ ((seedRandom || setTime) ? 1 : 0);
		int funcrefTypeIndex = this.emitsFuncref ? appendedTypeEnd : -1;
		// _lit_init's () -> (), behind _funcref's: only where TYPE_START is not that
		// signature and the module has a literal to build (below).
		int voidTypeIndex = appendedTypeEnd + (this.emitsFuncref ? 1 : 0);
		int abiFuncBase = exportHelperBase + helperFuncCount + exportPlans.size();
		int cabiReallocFuncIndex = abiFuncBase;
		int cabiPostFuncBase = cabiReallocFuncIndex + 1;
		int retptrShimFuncBase = cabiPostFuncBase + componentPostKinds.size();

		// Host-ABI type entries for the imported functions follow the export wrapper
		// types; the WasmImportInjector post-pass prepends the matching import entries
		// and resolves the placeholder call indices after the module is assembled. One
		// entry
		// per unique (module, field) slot -- a wasm-import, a component-import call
		// (module =
		// the interface's canonical id, field = the canonical-ABI function name), or a
		// resource drop (field = "[resource-drop]<resource>") -- so a host function bound
		// by
		// two Lisp wrappers is imported once, which the component model requires.
		List<am.ik.wasm.WasmImportInjector.HostImport> hostImports = new ArrayList<>();
		int importTypeIndex = fixedTypeCount() + exportPlans.size();
		for (ImportSlot slot : importSlots) {
			hostImports
				.add(new am.ik.wasm.WasmImportInjector.HostImport(slot.module(), slot.field(), importTypeIndex++));
		}
		// --host-random: the entropy source joins the same ordinal space, LAST, so a
		// program that also declares rontolisp:wasm-import functions keeps their
		// ordinals (and its bytes) exactly as they were. It needs no appended type
		// entry -- preview1's random_get is (i32, i32) -> i32, which is TYPE_INTERN's
		// shape, and the fixed types are emitted by every module -- so abiTypeBase,
		// planned over importSlots above, is unaffected too.
		final int hostRandomOrdinal = this.hostRandom ? hostImports.size() : -1;
		if (this.hostRandom) {
			hostImports
				.add(new am.ik.wasm.WasmImportInjector.HostImport(HOST_RANDOM_MODULE, HOST_RANDOM_FIELD, TYPE_INTERN));
		}
		// --host-output: standard output and error, after the entropy source for the
		// same reason, on the fixed TYPE_FD_WRITE its slot already has.
		final int hostOutputOrdinal = this.hostOutput ? hostImports.size() : -1;
		if (this.hostOutput) {
			hostImports.add(
					new am.ik.wasm.WasmImportInjector.HostImport(HOST_RANDOM_MODULE, HOST_OUTPUT_FIELD, TYPE_FD_WRITE));
		}
		// %host-argv: the WASI command-line pair joins the same ordinal space LAST, for
		// the same reason --host-random does -- a program that also declares
		// rontolisp:wasm-import functions keeps their ordinals and its bytes. Both are
		// (i32, i32) -> i32, TYPE_INTERN's shape, so no type entry is appended either.
		// Preview 1 only: under --component %host-argv is the spliced environment.lisp
		// defun over wasi:cli/environment's get-arguments, and a --no-wasi reactor has
		// no command line to read at all (the compiler answers nil there).
		final int @Nullable [] argvOrdinals = usesHostArgv ? new int[] { hostImports.size(), hostImports.size() + 1 }
				: null;
		if (argvOrdinals != null) {
			hostImports
				.add(new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "args_sizes_get", TYPE_INTERN));
			hostImports
				.add(new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "args_get", TYPE_INTERN));
		}
		// file-position rides the same ordinal space LAST, for the same reason
		// --host-random and %host-argv do. Under --component it is the two adapter
		// exports the _file_position runtime calls, both (i32, i32) -> i32 -- the fd plus
		// a memory pointer to the tracked 8-byte offset, the fd_filestat_get shape -- so
		// each is TYPE_INTERN and no type entry is appended. Under Preview 1 it is ONE
		// import, the real wasi_snapshot_preview1 fd_seek, which serves both directions:
		// (fd, 0, cur) reads the descriptor's cursor and (fd, n, set) moves it. Its
		// (i32, i64, i32, i32) -> i32 shape is the one appended type (fdSeekTypeIndex
		// above). Adding it here rather than as a SIXTEENTH index-pinned preview1 slot is
		// what keeps IMPORT_FUNC_COUNT, every emitted function index, the --no-wasi stub
		// block and both component adapter blobs untouched.
		// Gated on a WASI program asking file-position (see hostFilePosition above);
		// otherwise nothing is injected.
		final int @Nullable [] filePosOrdinals = hostFilePosition
				? new int[] { hostImports.size(), hostImports.size() + (preview1FilePosition ? 0 : 1) } : null;
		if (filePosOrdinals != null) {
			if (preview1FilePosition) {
				hostImports.add(
						new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "fd_seek", fdSeekTypeIndex));
			}
			else {
				hostImports.add(new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "file_position_get",
						TYPE_INTERN));
				hostImports.add(new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "file_position_set",
						TYPE_INTERN));
			}
		}
		// The path stat and the directory removal ride the same ordinal space LAST, for
		// the same reason file-position does (see hostWriteDate above). Both keep the
		// preview1 name and shape on either WASI backend: under --component the adapter
		// exports them under those names over wasi:filesystem's stat-at /
		// remove-directory-at. path_remove_directory is (i32, i32, i32) -> i32, the
		// path_unlink_file shape (TYPE_RD_MEMEQ), so it appends no type.
		final int writeDateOrdinal = hostWriteDate ? hostImports.size() : -1;
		if (hostWriteDate) {
			hostImports.add(new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "path_filestat_get",
					pathStatTypeIndex));
		}
		final int setTimesOrdinal = hostSetTimes ? hostImports.size() : -1;
		if (hostSetTimes) {
			hostImports.add(new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE,
					"path_filestat_set_times", setTimesTypeIndex));
		}
		final int removeDirectoryOrdinal = hostRemoveDirectory ? hostImports.size() : -1;
		if (hostRemoveDirectory) {
			hostImports.add(new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "path_remove_directory",
					TYPE_RD_MEMEQ));
		}
		// path_readlink(fd, path, path_len, buf, buf_len, bufused) -> errno is six i32
		// in, one out: path_rename's shape (TYPE_PATH_RENAME), so it appends no type.
		final int readLinkOrdinal = hostReadLink ? hostImports.size() : -1;
		if (hostReadLink) {
			hostImports.add(new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "path_readlink",
					TYPE_PATH_RENAME));
		}
		final int symlinkOrdinal = hostMakeLink ? hostImports.size() : -1;
		if (hostMakeLink) {
			hostImports.add(new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "path_symlink",
					symlinkTypeIndex));
		}
		final int hardLinkOrdinal = hostHardLink ? hostImports.size() : -1;
		if (hostHardLink) {
			hostImports.add(
					new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "path_link", hardLinkTypeIndex));
		}
		// fd_fdstat_get(fd, buf) -> errno is (i32, i32) -> i32, _intern's shape
		// (TYPE_INTERN), so it appends no type.
		final int fdstatOrdinal = hostTerminal ? hostImports.size() : -1;
		if (hostTerminal) {
			hostImports
				.add(new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "fd_fdstat_get", TYPE_INTERN));
		}
		// poll_oneoff(in, out, nsubscriptions, nevents) -> errno is fd_write's shape
		// (TYPE_FD_WRITE), so it appends no type. Gated on what Pass 2 EMITTED -- a
		// Preview 1 sleep compiled anywhere (Ctx.sleepCompiled) -- rather than on a
		// source scan, so the wait can never be the nil stub; --component waits in
		// wait.lisp and --no-wasi refuses, so neither reaches the lowering.
		final int pollOneoffOrdinal = sleepCompiled[0] ? hostImports.size() : -1;
		if (sleepCompiled[0]) {
			hostImports
				.add(new am.ik.wasm.WasmImportInjector.HostImport(WASI_PREVIEW1_MODULE, "poll_oneoff", TYPE_FD_WRITE));
		}

		// Which funcIds the arity ladders (and the name registry below) must carry a case
		// for. Every emitted body has been compiled by now, so ctx.valueFuncIds holds
		// EXACTLY the funcIds this program turns into callable values -- including the
		// ones a lazily-expanded macro synthesized during Pass 2, which no pre-scan of
		// the source program can see. A defun that is only ever CALLED DIRECTLY needs no
		// case, and without one the tree shaker stops seeing the ladder's call edge to
		// it: that is what makes --optimize reach the library code an ASDF system
		// splices (.kb/optimize-dead-code-elimination.md; the ladders' edges used to
		// keep every spliced defun reachable, so --optimize dropped 22 of 2618 functions
		// on a cl-postgres component).
		//
		// The second source is the name registry: a SYMBOL designator resolves late
		// through _lookup, so any defun whose name the program interned must stay
		// callable. See buildNameRegistrySet -- and note it runs BEFORE the registry
		// blob is built, since building it interns every surviving name.
		boolean nameResolvable = anyNameResolvable(program, usesRead, usesLoad);
		boolean symbolBuilders = settled.symbolBuilder.get();
		// A package walk interns the baked universes' spellings at run time: names the
		// program holds without emitting them, which the probes read like its own.
		spelledLiterals.addAll(walkSpellings);
		userSpelledLiterals.addAll(walkSpellings);
		if (!walkSpellings.isEmpty()) {
			Set<Integer> tableReaders = new HashSet<>();
			for (String reader : RuntimeNameProducers.tableReaders(designatorFlow::callers)) {
				WasmFunctionInfo fi = functions.get(reader);
				tableReaders.add(fi == null ? FUNC_START : fi.funcIndex());
			}
			valueMakers.noteWalked(walkSpellings, tableReaders);
		}
		// The runtime bodies call these by index: the reader, and each vec: SIMD helper
		// the scalar vec.lisp defun it replaced, which a width-mismatched call inside it
		// declines to rather than trapping (.kb/vec.md).
		if (functions.get(LispNames.READ_HOME_INTERNAL) instanceof WasmFunctionInfo readHome) {
			designatorFlow.isCalledWithAnything(readHome);
		}
		// The raw prin1 calls these (compiler/PackagePrinter).
		final WasmStringRuntimeBuilder.@Nullable QualifierAnswers qualifierAnswers = PackagePrinter
			.rawPrin1Asks(functions::containsKey)
					? new WasmStringRuntimeBuilder.QualifierAnswers(functions.get(LispNames.PRINT_BARE_P_INTERNAL),
							functions.get(LispNames.PRINT_PREFIX_INTERNAL),
							globalIndices.getOrDefault(LispNames.PRINT_PACKAGE_VAR, -1))
					: null;
		final @Nullable WasmFunctionInfo printAsk = qualifierAnswers != null
				? functions.get(LispNames.PRINT_ASK_INTERNAL) : null;
		if (qualifierAnswers != null) {
			Stream.of(printAsk, qualifierAnswers.bareP(), qualifierAnswers.prefix())
				.filter(Objects::nonNull)
				.forEach(designatorFlow::isCalledWithAnything);
		}
		final WasmRuntimeBuilder.@Nullable RawFailures rawFailures = signalsRawFailures
				? new WasmRuntimeBuilder.RawFailures(
						rawFailure(LispNames.RAW_FAILURE_INTERNAL, functions, designatorFlow),
						rawFailure(LispNames.RAW_INDEX_FAILURE_INTERNAL, functions, designatorFlow),
						rawFailure(LispNames.RAW_DIVISION_FAILURE_INTERNAL, functions, designatorFlow))
				: null;
		final int[] vecScalarFuncs = this.simd ? WasmVecSimdCompiler.scalarFallbacks(functions, designatorFlow)
				: new int[0];
		// Whether a runtime SYMBOL designator can arrive at a call, by what Pass 2 told
		// of every call through a function value: funcall and apply, and the operators
		// that call their function argument -- mapcar, sort, reduce, maphash, and the
		// whole sequence family, which reaches funcall through a Pass 2 macro expansion.
		// A symbol that arrives is asked of _lookup where the program calls a designator
		// of its own (the source scan above, which reads the funcall/apply spellings),
		// and wherever it spells a name (or can build or read one) _lookup could answer.
		Map<String, WasmFunctionInfo> runTimeDispatchers = ShadowedBuiltins.runTimeNames(closRegistry, functions::get);
		// A symbol a program of a language with failures of its own calls is a value of
		// another class, which is such a failure: its run time calls none by its name.
		WasmDesignatorFlow.Arrival arrival = !signalsRawFailures
				&& (usesRuntimeDesignator || usesApplyRuntime || nameResolvable
						|| anyDefunNameSpelled(defuns, runTimeDispatchers.keySet(), userSpelledLiterals,
								symbolBuilders)) ? designatorFlow.symbolArrives(functions.values())
										: WasmDesignatorFlow.Arrival.NONE;
		// A computed (symbol-function x) / (fdefinition x) boxes the resolved funcId
		// as a function VALUE, and a (coerce v 'function) over a literal function
		// designator (or a computed result type, which can name FUNCTION at run
		// time) lowers to the same box -- so the name registry has to be live even
		// when no funcall/apply call site spell it.
		boolean runtimeFunctionBox = settled.runtimeFunctionBox.get();
		boolean registryLive = usesEval || arrival != WasmDesignatorFlow.Arrival.NONE || runtimeFunctionBox;
		// The registry's rows are the names a runtime designator can carry; the ladders
		// take those plus every funcId materialized as a value. Computed together, so a
		// row always has its case.
		// Where no symbol but those the program quotes arrives, none a run makes of data
		// does.
		Predicate<String> arrivesUnspelled = arrivesUnspelled(
				nameResolvable && (usesEval || arrival == WasmDesignatorFlow.Arrival.ANY || runtimeFunctionBox));
		Set<Integer> registryFuncIds = registryFuncIds(defuns, runTimeDispatchers, valueFuncIds, spelledLiterals,
				registryLive, arrivesUnspelled, symbolBuilders, callOnlyRuntimes);
		Set<Integer> dispatchableFuncIds = new HashSet<>(valueFuncIds);
		dispatchableFuncIds.addAll(registryFuncIds);
		// What an injected wrapper body needs of the gated runtimes -- the fdlibm
		// functions, _apply, _vec_push's check of an extension -- counts once the wrapper
		// can run: every other one is dead code the shaker drops, and what it calls keeps
		// its stub. A name can become a literal designator, and its call a direct one,
		// after every scan of the source: (funcall (car '(cos)) x) folds.
		WasmDesignatorFlow.Running running = designatorFlow.running(functions.values(), registryFuncIds);
		for (int i = 0; i < defuns.size(); i++) {
			String name = defuns.get(i).name;
			Set<WasmFdlibmRuntimeBuilder.Fn> uses = injectedFdlibmUses.get(name);
			if (uses != null && (dispatchableFuncIds.contains(i) || settled.functionValues.get().contains(name)
					|| running.functions().contains(name))) {
				fdlibmUsed.addAll(uses);
				extensionCompiled[0] |= LispNames.VECTOR_PUSH_EXTEND.equals(name);
			}
		}
		// Whether a body that can run calls _apply: decided here, where no spelling of
		// the name that reached a wrapper matters. The wrapper of a mapcar the program
		// holds in quoted data, builds with intern or reads is one the scan behind
		// usesApplyRuntime cannot see, and against the stub its call answers nil.
		final boolean appliesAtRunTime = usesApplyRuntime || running.applies();
		// A dispatcher whose br_table over every callable would be too big for one
		// function body is emitted as a TREE of pages instead, and those pages are
		// appended after EVERY other function -- so no existing index moves and a
		// program that needs none is byte-identical (WasmRuntimeBuilder.buildDispatch,
		// .kb/wasm-function-body-size.md). One list of bodies with the matching type
		// index per entry, in the order the function and code sections must emit them.
		int dispatchPageFuncBase = abiFuncBase
				+ (componentStringAbi ? 1 + componentPostKinds.size() + retptrShimPlans.size() : 0);
		List<byte[]> dispatchPageBodies = new ArrayList<>();
		List<Integer> dispatchPageTypes = new ArrayList<>();
		List<byte[]> dispatchBodies = new ArrayList<>();
		// The wrong-argument-count report the per-arity dispatchers' no-match arm
		// throws. Gated on the module actually HAVING a dispatcher, on EH mode and on a
		// handler landing pad: outside those nothing could catch the throw, the
		// program-error instance may have no representation, and the arm stays the
		// `unreachable` it was -- so a module that reports nothing is byte-identical,
		// down to the five interned message pieces this does not add.
		SortedMap<Integer, String> arityNamedFuncIds = this.emitsArityMessage
				? arityOperatorFuncIds(defuns, dispatchableFuncIds, valueMakers.reported()) : new TreeMap<>();
		SortedMap<Integer, DeclaredArityReport> arityDeclaredFuncIds = this.emitsArityMessage
				? declaredArityFuncIds(functions, lambdaDecls, dispatchableFuncIds, valueMakers.reported())
				: new TreeMap<>();
		// The operator the eval runtime counts itself with no callee behind it (eval)
		// gets an id of its own, which only the report's opening reads.
		SortedMap<Integer, String> unbackedArityOperators = new TreeMap<>();
		int lastNamedFuncId = Math.max(arityNamedFuncIds.isEmpty() ? -1 : arityNamedFuncIds.lastKey(),
				arityDeclaredFuncIds.isEmpty() ? -1 : arityDeclaredFuncIds.lastKey());
		int unbackedId = unbackedArityOperatorId(usesEval, lastNamedFuncId, numbersValues ? nextFuncId[0]++ : -1);
		if (unbackedId >= 0) {
			unbackedArityOperators.put(unbackedId, LispNames.EVAL);
		}
		// Nor does a program that signals its raw failures itself report one: a wrong
		// count is such a failure.
		WasmRuntimeBuilder.ArityReport arityReport = arityReport(
				ehMode && !signalsRawFailures && (hasLandingPad && this.usesInstances || padAsksNothing)
						&& (!indirectCallArities.isEmpty() || appliesAtRunTime || this.emitsArityChk),
				closRegistry, stringTable, layoutAddresses, arityNamedFuncIds, arityDeclaredFuncIds,
				unbackedArityOperators);
		// The report made and thrown in one function the dispatchers and _arity_chk call,
		// where that is fewer bytes than each assembling it: appended in front of the
		// dispatch pages, as _dispatch_miss below.
		int missedInSlot = -1;
		if (arityReport != null) {
			int dispatchers = 0;
			for (int arity : indirectCallArities) {
				if (arity <= callArityCeiling()
						&& WasmRuntimeBuilder.reportsCount(arity, defuns, lambdaDecls, dispatchableFuncIds)) {
					dispatchers++;
				}
			}
			int reporting = dispatchers + (this.emitsArityChk || appliesAtRunTime ? 1 : 0);
			if (reporting > 1) {
				byte[] errBody = WasmRuntimeBuilder.buildArityErrBody(arityReport);
				int index = dispatchPageFuncBase + dispatchPageBodies.size();
				// local.get shape, the count, call, unreachable
				int call = 2 + 2 + 1 + (index < 1 << 7 ? 1 : index < 1 << 14 ? 2 : 3) + 1;
				if (reporting * (errBody.length - call) > errBody.length + (errBody.length < 1 << 7 ? 1 : 2) + 1) {
					arityReport.sharedAt(index);
					dispatchPageBodies.add(errBody);
					dispatchPageTypes.add(TYPE_RAT_NEW);
				}
			}
			if (dispatchers > 1 && numbersValues) {
				// The function the dispatchers over the values left may hand a callee
				// they
				// cannot serve to (narrowLadders): no body before, and none where each
				// tells the callees' shapes itself.
				missedInSlot = dispatchPageFuncBase + dispatchPageBodies.size();
				dispatchPageBodies.add(UNREACHABLE_BODY);
				dispatchPageTypes.add(TYPE_STR_TO_MEM);
			}
		}
		// The guard the SPREAD cases and the literal apply call sites share. Its slot was
		// reserved in the pre-pass (userFuncBase() shifts by it) where a literal site may
		// name it; a module with no program-error to throw gets the body that traps on a
		// wrong count.
		byte[] arityChkBody = this.emitsArityChk || appliesAtRunTime
				? WasmRuntimeBuilder.buildArityChkBody(arityReport, this.emitsArityMessage, rawFailures) : new byte[0];
		// The shared opening a report reads a built-in operator's name through; a stub
		// where no report is built, since then nothing calls it.
		byte[] arityMessageBody = this.emitsArityMessage
				? (arityReport != null ? WasmRuntimeBuilder.buildArityMessageBody(arityReport)
						: WasmRuntimeBuilder.buildArityMessageStubBody())
				: new byte[0];
		int arityChkIndex = arityChkFuncIndex();
		if (arityChkIndex < 0 && appliesAtRunTime) {
			// Only the SPREAD cases call it: in front of the dispatch pages, like the
			// reports above.
			arityChkIndex = dispatchPageFuncBase + dispatchPageBodies.size();
			dispatchPageBodies.add(arityChkBody);
			dispatchPageTypes.add(TYPE_STR_TO_MEM);
		}
		final @Nullable Misses misses = missedInSlot < 0 ? null
				: new Misses(missedInSlot, Objects.requireNonNull(arityReport), arityChkIndex);
		// The type-error a wrong-type operand's landing throws (WasmOperandTypes): only
		// where the texts interned its type symbols (operandTypeErrorPossible); elsewhere
		// the message-only payload reports the same text.
		WasmOperandTypes.@Nullable TypeErrorShape operandTypeError = operandTexts != null
				&& operandTexts.typeNames() != null ? operandTypeErrorShape(closRegistry, layoutAddresses) : null;
		WasmRuntimeBuilder.@Nullable ConditionInstance operandTypeErrorInstance = operandTypeError != null
				? operandTypeError.instance() : null;
		// The division-by-zero _div_zero throws: where usedLayoutTags baked the class (a
		// handler landing pad and a division operator spelled); elsewhere the
		// message-only payload reports the same text.
		WasmRuntimeBuilder.@Nullable ConditionInstance divZeroInstance = divZeroLanding && this.usesInstances
				? conditionInstance(ClosRegistry.DIVISION_BY_ZERO_CLASS_NAME, closRegistry, layoutAddresses) : null;
		// What a dispatcher throws for a value that names no function: EH mode only,
		// where a throw has a tag and a catcher (the entry landing pad at least).
		WasmRuntimeBuilder.NotFunctionReport notFunctionReport = ehMode
				? new WasmRuntimeBuilder.NotFunctionReport(stringTable,
						this.usesInstances ? operandTypeErrorShape(closRegistry, layoutAddresses) : null,
						this.usesInstances ? conditionInstance(ClosRegistry.UNDEFINED_FUNCTION_CLASS_NAME, closRegistry,
								layoutAddresses) : null,
						slotIndex(closRegistry, ClosRegistry.UNDEFINED_FUNCTION_CLASS_NAME, "NAME"), this.identitySlots,
						this.unreadReports, rawFailures)
				: null;
		// The two reports of a value that names no function, made in one function the
		// dispatchers and _undefined_function call where that is fewer bytes than each
		// dispatcher built assembling them: appended in front of the dispatch pages, so
		// no other index moves.
		if (notFunctionReport != null) {
			int built = appliesAtRunTime ? 1 : 0;
			for (int arity : indirectCallArities) {
				if (arity <= callArityCeiling()) {
					built++;
				}
			}
			if (built > 0) {
				byte[] missBody = WasmRuntimeBuilder.buildDispatchMissBody(notFunctionReport);
				int inline = WasmRuntimeBuilder.inlineReportBytes(notFunctionReport);
				int index = dispatchPageFuncBase + dispatchPageBodies.size();
				int call = 2 * (1 + 1 + 1 + 1 + 1 + (index < 1 << 7 ? 1 : index < 1 << 14 ? 2 : 3) + 1);
				if (built * (inline - call) > missBody.length + (missBody.length < 1 << 7 ? 1 : 2) + 1) {
					notFunctionReport.sharedAt(index);
					dispatchPageBodies.add(missBody);
					dispatchPageTypes.add(TYPE_STR_TO_MEM);
				}
			}
		}
		// The undefined-function throw a name in hand reaches, built here beside the
		// dispatchers so its texts are interned with theirs.
		byte[] undefinedFunctionBody = this.emitsUndefinedFunction
				? WasmRuntimeBuilder.buildUndefinedFunctionBody(notFunctionReport) : new byte[0];
		// One dispatcher over a funcId set. Built here over every dispatchable funcId
		// and,
		// once the module is assembled, rebuilt over the ones a kept function makes
		// (narrowLadders).
		final int ladderUserFuncBase = userFuncBase();
		final WasmRuntimeBuilder.@Nullable ArityReport ladderArityReport = arityReport;
		final WasmRuntimeBuilder.@Nullable NotFunctionReport ladderNotFunction = notFunctionReport;
		final int ladderArityChkIndex = arityChkIndex;
		final int ladderNumDefuns = numDefuns;
		final boolean ladderProbesNamespace = writesFunctionNamespace;
		final int ladderRawSentinel = rawSentinelGlobalIndex;
		// A funcallable instance is called through the function installed in it: only a
		// program defining a funcallable class gets the prologue arm.
		final @Nullable WasmFuncallableInstances ladderFuncallable = WasmFuncallableInstances.of(closRegistry,
				layoutAddresses, this.usesInstances ? instanceTypeBase() : -1);
		// At the size levels the finished module calls a function value of a fixed count
		// through a table its number indexes, where the values fit one
		// (.kb/optimize-dead-code-elimination.md, "The callees of function values, a
		// table by funcId"): the ladders are built, and the shake run, for that table.
		final boolean tablesCallees = this.optimize.prefersSizeOverSpeed()
				&& am.ik.wasm.WasmKeyedCallees.fits(dispatchableFuncIds.size());
		LadderBuilder ladderBuilder = (ladder, dispatchable, maxPages, routes, tabled, central, evaluates, numbers,
				named, missedIn) -> WasmRuntimeBuilder.buildDispatch(ladder.arity(), defuns, lambdaDecls,
						ladderNumDefuns, stringTable, evaluates, ladderProbesNamespace, ladderUserFuncBase,
						ladder.spread(), dispatchable, ladder.pageBase(),
						ladderArityReport == null ? null : ladderArityReport.numbered(numbers).missedIn(missedIn),
						ladderArityChkIndex, this.optimize.prefersSizeOverSpeed(),
						named || ladderNotFunction == null ? ladderNotFunction : ladderNotFunction.unnamed(),
						this.identitySlots, ladderRawSentinel, ladderFuncallable, routes, maxPages, tabled, central,
						numbers);
		// The page slots a ladder over the finished module's numbers can need, whichever
		// of these values it is left.
		final int ladderPages = !numbersValues ? 0 : WasmRuntimeBuilder
			.maxDispatchPages(dispatchableFuncIds.size() + arityNamedFuncIds.size() + arityDeclaredFuncIds.size() + 1);
		List<Ladder> ladders = new ArrayList<>();
		for (int arity = 0; arity <= MAX_CALLABLE_ARITY; arity++) {
			if (indirectCallArities.contains(arity)) {
				Ladder ladder = new Ladder(FUNC_DISPATCH_BASE + arity, arity, false,
						dispatchPageFuncBase + dispatchPageBodies.size(), 0);
				WasmRuntimeBuilder.DispatchFunctions built = ladderBuilder.build(ladder, dispatchableFuncIds, -1, null,
						tablesCallees, false, usesEval, WasmValueNumbers.FUNC_IDS, registryLive, -1);
				List<byte[]> pages = pageSlots(built, ladderPages);
				ladders.add(ladder.withPages(pages.size()));
				dispatchBodies.add(built.body());
				for (byte[] page : pages) {
					dispatchPageBodies.add(page);
					dispatchPageTypes.add(TYPE_CALLABLE_BASE + arity);
				}
			}
			else {
				// Unused arity: unreachable body
				ByteArrayOutputStream db = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
				WasmWriter dw = new WasmWriter(db);
				dw.write(0); // 0 locals
				dw.write(Instruction.UNREACHABLE);
				dw.write(Instruction.END);
				dispatchBodies.add(db.toByteArray());
			}
		}
		// The spread dispatcher (FUNC_DISPATCH_SPREAD): only _apply calls it, so it is
		// built exactly when _apply is (the apply runtime, with or without the _eval
		// interpreter); otherwise its body is unreachable like an unused arity's.
		if (appliesAtRunTime) {
			Ladder ladder = new Ladder(FUNC_DISPATCH_SPREAD, 0, true, dispatchPageFuncBase + dispatchPageBodies.size(),
					0);
			WasmRuntimeBuilder.DispatchFunctions built = ladderBuilder.build(ladder, dispatchableFuncIds, -1, null,
					tablesCallees, false, usesEval, WasmValueNumbers.FUNC_IDS, registryLive, -1);
			List<byte[]> pages = pageSlots(built, ladderPages);
			ladders.add(ladder.withPages(pages.size()));
			dispatchBodies.add(built.body());
			for (byte[] page : pages) {
				dispatchPageBodies.add(page);
				// The spread dispatcher reuses the arity-1 signature, so its pages do
				// too: (funcval, argList) -> value.
				dispatchPageTypes.add(TYPE_CALLABLE_BASE + 1);
			}
		}
		else {
			ByteArrayOutputStream db = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			WasmWriter dw = new WasmWriter(db);
			dw.write(0);
			dw.write(Instruction.UNREACHABLE);
			dw.write(Instruction.END);
			dispatchBodies.add(db.toByteArray());
		}
		// The EXTRA per-arity dispatchers (extraDispatchFuncBase()..), emitted with the
		// async block rather than here so the fixed indices above keep their values. The
		// slot has to exist as soon as the pre-scan sizes the tier -- Pass 2 writes the
		// index into every call -- but a site the scan saw and Pass 2 never emitted (one
		// inside a defmacro body, say) leaves it an unused arity, stubbed like the fixed
		// block's.
		List<byte[]> extraDispatchBodies = new ArrayList<>();
		for (int arity = MAX_CALLABLE_ARITY + 1; arity <= callArityCeiling(); arity++) {
			if (indirectCallArities.contains(arity)) {
				Ladder ladder = new Ladder(extraDispatchFuncBase() + (arity - MAX_CALLABLE_ARITY - 1), arity, false,
						dispatchPageFuncBase + dispatchPageBodies.size(), 0);
				WasmRuntimeBuilder.DispatchFunctions built = ladderBuilder.build(ladder, dispatchableFuncIds, -1, null,
						tablesCallees, false, usesEval, WasmValueNumbers.FUNC_IDS, registryLive, -1);
				List<byte[]> pages = pageSlots(built, ladderPages);
				ladders.add(ladder.withPages(pages.size()));
				extraDispatchBodies.add(built.body());
				for (byte[] page : pages) {
					dispatchPageBodies.add(page);
					dispatchPageTypes.add(extraCallableTypeBase() + (arity - MAX_CALLABLE_ARITY - 1));
				}
			}
			else {
				ByteArrayOutputStream db = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
				WasmWriter dw = new WasmWriter(db);
				dw.write(0);
				dw.write(Instruction.UNREACHABLE);
				dw.write(Instruction.END);
				extraDispatchBodies.add(db.toByteArray());
			}
		}

		// Build helper function bodies
		byte[] printI32Body = WasmRuntimeBuilder.buildPrintI32Core(true);
		byte[] writeStrBody = WasmRuntimeBuilder.buildWriteStrBody();
		byte[] printValBody = WasmRuntimeBuilder.buildPrintValBody(stringTable, this.simd,
				this.asyncMode ? asyncTypeBase() : -1, this.usesP1Streams ? p1StreamTypeBase() : -1,
				this.usesInstances ? instanceTypeBase() : -1, this.layoutFormat, renderPathGlobalIndex,
				renderDepthGlobalIndex, this.charvecPossible, this.identitySlots, !printsPayloads,
				this.layoutBarredKeys, printAsk != null ? printAsk.funcIndex() : -1);
		byte[] printI32NoNlBody = WasmRuntimeBuilder.buildPrintI32Core(false);
		// The fdlibm functions that get real bodies: what Pass 2 (and the --simd
		// kernels) recorded, closed over the callees. A trig function without the
		// tables placed would read its reduction out of address -1: the pre-scan that
		// places them is broader than any call path, so this is a compiler bug.
		Set<WasmFdlibmRuntimeBuilder.Fn> fdlibmNeeded = WasmFdlibmRuntimeBuilder.closure(fdlibmUsed);
		if (WasmFdlibmRuntimeBuilder.needsTables(fdlibmNeeded) && fdlibmTablesBase < 0) {
			throw new IllegalStateException("fdlibm trig reached without its tables placed: " + fdlibmNeeded);
		}
		for (WasmFdlibmRuntimeBuilder.Fn fn : fdlibmNeeded) {
			if (WasmFdlibmRuntimeBuilder.addressesTables(fn)) {
				stringTable.readBlob(fdlibmTablesBase, fdlibmFunc(fn));
			}
		}
		// (a non-list lands in _type_err_list under APPEND in EH mode)
		byte[] appendBody = WasmRuntimeBuilder.buildAppendBody(this.identitySlots, operandOpGlobalIndex,
				operandOperators.ids().getOrDefault(LispNames.APPEND, 0));
		byte[] readLineBody = WasmRuntimeBuilder.buildReadLineBody(stringTable, this.usesReadLinePairs,
				!this.optimize.prefersSizeOverSpeed());
		byte[] princValBody = WasmRuntimeBuilder.buildPrincValBody(stringTable, this.simd,
				this.asyncMode ? asyncTypeBase() : -1, this.usesP1Streams ? p1StreamTypeBase() : -1,
				this.usesInstances ? instanceTypeBase() : -1, this.layoutFormat, renderPathGlobalIndex,
				renderDepthGlobalIndex, this.charvecPossible, this.identitySlots, MarkerColonNames.mayHold(program),
				signalsRawFailures, this.layoutKeywordsBelow);

		// Build the eval runtime (interpreter + function-name registry). The registry
		// maps a symbol-name string offset to the funcId. Because the string table
		// deduplicates, a quoted symbol such as 'car compiles to the same offset as the
		// registry entry for "car", so lookup is a plain i32 offset comparison.
		final byte[] envLookupBody;
		final byte[] evalBody;
		final byte[] applyBody;
		final byte[] storeBody;
		// The name registry + real _lookup are needed by the eval runtime AND by the
		// dispatch functions: a funcall whose designator is a SYMBOL at run time
		// (cl-postgres passes 'list-row-reader through exec-query) resolves through
		// _lookup, matching the interpreter's late binding. Gated on the program
		// actually having such a call -- the registry embeds every defun NAME, so
		// emitting it unconditionally would make two programs with identical CODE
		// differ in bytes (the wit-import byte-identity pins).
		List<RegistryRow> registryRows = new ArrayList<>();
		final RowSpellings rowSpellings = new RowSpellings(this.dynamic || nameResolvable, arrivesUnspelled,
				nameProducers(functions), symbolBuilders,
				(this.dynamic || nameResolvable || symbolBuilders) && settled.nameAsGiven.get(),
				definesSetfNameMapper(defuns), spelledLiterals, this.writtenInternals, runTimeDispatchers);
		int registryStart = -1;
		int registryBase = -1;
		if (registryLive) {
			// A row compares offsets, and reads no name's bytes. Only the runtime intern
			// table reads them for a row: it hands out a name no body cites. Elsewhere
			// the bytes stand or fall with the bodies citing them.
			java.util.function.Function<String, StringTable.StringEntry> rowName = usesIntern ? stringTable::addString
					: stringTable::addBodyString;
			for (int i = 0; i < defuns.size(); i++) {
				DefunDecl defun = defuns.get(i);
				// Only the names a runtime designator can carry (registryFuncIds): a
				// row whose name the program never spells cannot be hit (see
				// Ctx.spelledLiterals), and a function VALUE carries its funcId to the
				// ladder without one. Every row's funcId has a ladder case -- the two
				// sets are computed together so they cannot drift apart.
				if (!registryFuncIds.contains(i)) {
					continue;
				}
				WasmFunctionInfo function = Objects.requireNonNull(functions.get(defun.name));
				// A dispatcher standing in for a built-in answers the built-in's name.
				if (runTimeDispatchers.containsKey(defun.name) || runTimeDispatchers.containsValue(function)) {
					continue;
				}
				// A name's row answers its last definition, the one its calls bind
				// (.kb/core-representation.md): this module emits every body.
				if (function.funcId() != i) {
					continue;
				}
				// funcId == defun index
				registryRows.add(new RegistryRow(defun.name, i, rowName.apply(defun.name)));
			}
			// A built-in's name a program defines a method on answers the dispatcher
			// (ShadowedBuiltins.runTimeNames).
			for (Map.Entry<String, WasmFunctionInfo> row : runTimeDispatchers.entrySet()) {
				int dispatcher = row.getValue().funcId();
				if (registryFuncIds.contains(dispatcher)) {
					registryRows.add(new RegistryRow(row.getKey(), dispatcher, rowName.apply(row.getKey())));
				}
			}
			ByteArrayOutputStream registry = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			for (RegistryRow row : registryRows) {
				DefunDecl defun = defuns.get(row.funcId());
				writeLittleEndian32(registry, row.entry().offset());
				writeLittleEndian32(registry, row.funcId());
				writeLittleEndian32(registry, defun.variadic ? -defun.paramNames.size() : defun.paramNames.size());
			}
			registryStart = stringTable.nextOffset;
			registryBase = stringTable.appendBlob(registry.toByteArray());
		}
		// The function cells' block, a cell by its function's name (WasmFunctionCells).
		Map<Integer, Integer> functionCellRows = new LinkedHashMap<>();
		functionCellGlobals
			.forEach((name, global) -> functionCellRows.put(stringTable.addString(name).offset(), global));
		List<byte[]> functionCellBodies = new ArrayList<>();
		this.functionCells.forEachBody(functionCellRows,
				name -> Objects.requireNonNull(functions.get(name)).funcIndex(), rawSentinelGlobalIndex,
				this.identitySlots, functionCellBodies::add);
		// The table _fun_name searches to print a closure value as
		// #<function NAME> (interpreter parity). One 12-byte {number, nameOff,
		// nameLen} row per defun whose funcId MATERIALIZES as a callable value
		// (valueFuncIds) -- printing names VALUES, never call targets -- EXCEPT that
		// a runtime-resolved designator boxes a funcId no compile-time gate can
		// predict: when the program boxes (usesRuntimeFunctionBox) or can evaluate a
		// (function name), the table covers every DISPATCHABLE defun instead, so the
		// boxed value prints its registered name. The number is the funcId here (a
		// defun's index); narrowLadders tells the names of the values left again, over
		// the numbers those are given (WasmFunctionNames). _fun_name alone reads the
		// table, and each name nothing else reads joins the droppable ranges DECIDED BY
		// IT (see addFunName and shakeableRanges): it reaches the names only through
		// words
		// inside the table, a citation the constant scan cannot follow, so table and
		// names live and fall together with _fun_name
		// (.kb/optimize-dead-code-elimination.md). A hello-shaped program whose internal
		// #'identity/#'eql values are dead-code-eliminated keeps NEITHER. The placement
		// is unaligned (appendUnaligned): an alignment pad here would charge a quoted
		// u16/u8 vector's next element for the pad it shifts, breaking the per-element
		// cost pin
		// (WasmLispCompilerTest#anElementOfALiteralTableOrAVectorCallCostsItsOwnBytes).
		SortedMap<Integer, StringTable.StringEntry> funNames = new TreeMap<>();
		Set<Integer> funNameIds = runtimeFunctionBox || usesEval && settled.functionFormRun.get() ? dispatchableFuncIds
				: valueFuncIds;
		for (int i = 0; i < defuns.size(); i++) {
			if (funNameIds.contains(i)) {
				// funcId == defun index
				funNames.put(i, stringTable.addFunName(BuiltinFunctionWrappers.printedName(defuns.get(i).name)));
			}
		}
		// No rows: no bytes appended, so a program with no nameable function value is
		// byte-identical to the one from before this table existed.
		final WasmFunctionNames.Emitted emittedRows = new WasmFunctionNames.Emitted(registryStart, registryBase,
				registryRows.stream().map(RegistryRow::functionName).toList(), stringTable.nextOffset,
				functionNames(funNames));
		final WasmFunctionNames emittedNames = WasmFunctionNames.emitted(emittedRows);
		stringTable.appendUnaligned(emittedRows.printedRows());
		// _funcref: the canonical function-value box of a funcId, shared by every
		// static (function name) site and every computed resolution of one
		// definition, so all three paths -- static, computed, eval -- answer the SAME
		// object. Its table covers every defun, the funcIds the registry and a
		// static site can name; its global is allocated here, before the global
		// section is emitted.
		// The literals are known: no body after this one gives a literal a global.
		final boolean literalGlobals = quoteGlobals.sealLiterals();
		final boolean countedLiterals = literalGlobals && !this.optimize.prefersSizeOverSpeed();
		final byte[] strLitBody = countedLiterals ? WasmStringRuntimeBuilder.buildStrLitBody() : UNREACHABLE_BODY;
		// _lit_init's signature: a start function takes and answers nothing, which
		// TYPE_START does but where it is the component's `run`; there a type is
		// appended for it, last of all.
		final boolean appendsVoidType = literalGlobals && this.component && !this.noWasi;
		final int litInitType = appendsVoidType ? voidTypeIndex : TYPE_START;
		cellTypes[0] = funcrefTypeIndex;
		cellTypes[1] = voidTypeIndex + (appendsVoidType ? 1 : 0);
		final byte[] funcrefBody;
		if (this.emitsFuncref) {
			funcrefBody = WasmEvalRuntimeBuilder.buildFuncrefBody(defuns.size(), quoteGlobals.funcBoxTableIndex(),
					this.identitySlots);
		}
		else {
			funcrefBody = new byte[0];
		}
		// What _eval, _symbol_value and _unbound_variable throw for an unbound name: EH
		// mode only, like the dispatchers' report, the typed unbound-variable where
		// usedLayoutTags baked it.
		final WasmRuntimeBuilder.@Nullable UnboundVariableReport unboundReport = ehMode
				? new WasmRuntimeBuilder.UnboundVariableReport(stringTable,
						this.usesInstances ? conditionInstance(ClosRegistry.UNBOUND_VARIABLE_CLASS_NAME, closRegistry,
								layoutAddresses) : null,
						slotIndex(closRegistry, ClosRegistry.UNBOUND_VARIABLE_CLASS_NAME, "NAME"), this.identitySlots,
						this.unreadReports)
				: null;
		List<Integer> lambdaListKeywordOffsets = new ArrayList<>();
		WasmEvalRuntimeBuilder.EvalHooks evalHooks = WasmEvalRuntimeBuilder.EvalHooks.NONE;
		if (evalRunsForms) {
			for (String keyword : ClConstants.LAMBDA_LIST_KEYWORD_NAMES) {
				lambdaListKeywordOffsets.add(stringTable.addEvaluatorName(keyword).offset());
			}
			WasmEvalRuntimeBuilder.SpecialFormOffsets.Builder offsetsBuilder = WasmEvalRuntimeBuilder.SpecialFormOffsets
				.builder()
				.add(stringTable, LispNames.QUOTE)
				.add(stringTable, LispNames.IF)
				.add(stringTable, LispNames.PROGN)
				.add(stringTable, LispNames.LET)
				.add(stringTable, LispNames.LAMBDA)
				.add(stringTable, LispNames.DEFUN)
				.add(stringTable, LispNames.COND)
				.add(stringTable, LispNames.AND)
				.add(stringTable, LispNames.OR)
				.add(stringTable, LispNames.WHEN)
				.add(stringTable, LispNames.UNLESS)
				.add(stringTable, LispNames.WHILE)
				.add(stringTable, LispNames.SETQ)
				.add(stringTable, LispNames.EVAL)
				.add(stringTable, LispNames.FUNCALL)
				.add(stringTable, "T")
				.add(stringTable, LispNames.FIRST)
				.add(stringTable, LispNames.SECOND)
				.add(stringTable, LispNames.THIRD)
				.add(stringTable, LispNames.FOURTH)
				.add(stringTable, LispNames.FIFTH)
				.add(stringTable, LispNames.SIXTH)
				.add(stringTable, LispNames.SEVENTH)
				.add(stringTable, LispNames.EIGHTH)
				.add(stringTable, LispNames.NINTH)
				.add(stringTable, LispNames.TENTH)
				.add(stringTable, LispNames.NTH)
				.add(stringTable, LispNames.SETF)
				.add(stringTable, LispNames.FUNCTION);
			List<String> evalForwarders = new ArrayList<>(fenvForwarders);
			java.util.Collections.sort(evalForwarders);
			for (String forwarded : evalForwarders) {
				offsetsBuilder.add(stringTable, forwarded);
			}
			evalHooks = new WasmEvalRuntimeBuilder.EvalHooks(globalIndices.getOrDefault(LispNames.MV_SPILL, -1),
					evalRuntimeIndices(functions),
					usesIntern ? null : evaluatedSetfFunctions(stringTable, spelledLiterals));
			if (evalHooks.localMacros()) {
				offsetsBuilder.add(stringTable, LispNames.EVAL_LOCAL_MACROS);
			}
			if (evalHooks.localMacros() || evalHooks.localFunctions()) {
				offsetsBuilder.add(stringTable, LispNames.EVAL_LOCAL_NIL);
			}
			if (evalHooks.symbolMacros()) {
				offsetsBuilder.add(stringTable, LispNames.EVAL_SYMBOL_MACRO);
			}
			if (evalHooks.globalSymbolMacros()) {
				offsetsBuilder.add(stringTable, LispNames.EVAL_GLOBAL_SYMBOL_MACROS);
			}
			if (evalHooks.carries(LispNames.EVAL_SPECIAL_LET)) {
				offsetsBuilder.add(stringTable, LispNames.EVAL_SPECIAL_MARK);
			}
			if (evalHooks.localFunctions()) {
				offsetsBuilder.add(stringTable, LispNames.EVAL_LOCAL_FUNCTIONS);
			}
			WasmEvalRuntimeBuilder.SpecialFormOffsets offsets = offsetsBuilder.build();
			// The shape the arm that checks its own count reports through: eval, which no
			// wrapper backs, named by the id the report reserved.
			Map<String, Integer> countedIds = new HashMap<>();
			int asking = valueMakers.enter(FUNC_EVAL);
			for (String operator : WasmEvalRuntimeBuilder.SELF_COUNTED_OPERATORS) {
				int funcId = -1;
				for (Map.Entry<Integer, String> named : arityNamedFuncIds.entrySet()) {
					if (named.getValue().equals(operator)) {
						funcId = named.getKey();
					}
				}
				for (Map.Entry<Integer, String> named : unbackedArityOperators.entrySet()) {
					if (named.getValue().equals(operator)) {
						funcId = named.getKey();
					}
				}
				countedIds.put(operator, funcId);
				if (funcId >= 0) {
					valueMakers.noteReported(funcId);
				}
			}
			valueMakers.open(asking);
			WasmEvalRuntimeBuilder.CountChecks counts = new WasmEvalRuntimeBuilder.CountChecks(arityChkIndex,
					countedIds, numbersValues);
			envLookupBody = WasmEvalRuntimeBuilder.buildEnvLookupBody(true,
					evalHooks.carries(LispNames.EVAL_SPECIAL_LET) ? offsets.of(LispNames.EVAL_SPECIAL_MARK) : -1);
			evalBody = WasmEvalRuntimeBuilder.buildEvalBody(offsets, counts,
					evalRuntimeIndex(functions, LispNames.GLOBAL_ACCESS_RUNTIME, 4), evalForwarders, this.identitySlots,
					symfuncrefFuncIndex(), unboundReport, evalHooks);
			storeBody = WasmEvalRuntimeBuilder.buildStoreBody(offsets, this.identitySlots, evalHooks,
					operandOpGlobalIndex, operandOperators.ids());
		}
		else {
			// The mirror of the globals alone.
			envLookupBody = usesEval ? WasmEvalRuntimeBuilder.buildEnvLookupBody(false, -1)
					: WasmEvalRuntimeBuilder.buildEnvLookupStub();
			evalBody = WasmEvalRuntimeBuilder.buildEvalStub();
			storeBody = usesEval ? WasmEvalRuntimeBuilder.buildVariableStoreBody(this.identitySlots)
					: WasmEvalRuntimeBuilder.buildStoreStub();
		}
		// _apply exists whenever the apply runtime does; without the _eval interpreter
		// its body skips the $fenv and interpreted-closure arms (nothing can create
		// either without _eval/_store).
		applyBody = appliesAtRunTime ? WasmEvalRuntimeBuilder.buildApplyBody(evalRunsForms, arityChkIndex,
				lambdaListKeywordOffsets, this.identitySlots, evalHooks.valueChannel())
				: WasmEvalRuntimeBuilder.buildApplyStub();

		// The symbol-API helper bodies (always emitted) embed the offset of the symbol
		// T; intern it before the runtime intern blob below is snapshotted so a runtime
		// (intern "T") resolves to the same offset literals use (uppercase-canonical).
		int symbolTOffset = stringTable.addBodyString("T").offset();
		// The type a negative index of logbitp is not of (_big_logbitp), where the
		// operator table names logbitp: here, behind every body's strings, so the
		// addresses those took stay.
		StringTable.StringEntry logbitpIndexType = operandOperators.ids().containsKey(LispNames.LOGBITP)
				? stringTable.addBodyString(LispNames.UNSIGNED_BYTE) : null;
		// The type a negative count of nthcdr is not of (_nthcdr), in EH mode where a
		// landing names it.
		StringTable.StringEntry nthcdrCountType = operandOpGlobalIndex >= 0
				&& operandOperators.ids().containsKey(LispNames.NTHCDR)
						? stringTable.addBodyString(LispNames.UNSIGNED_BYTE) : null;
		// Build the reader runtime (read/load). Symbols parsed at runtime are interned
		// against a compile-time table of (offset,length) so they match the offsets the
		// eval runtime compares against. The intern built-in reuses _intern for the same
		// canonicalization (usesIntern), without the rest of the reader.
		final byte[] internBody;
		final byte[] readExprBody;
		final byte[] readListBody;
		final byte[] readStrBody;
		final byte[] loadBody;
		final byte[] rdCharlitBody;
		final byte[] rdRadixBody;
		final byte[] rdBitsBody;
		final byte[] rdArrayNBody;
		final byte[] rdPackedBody;
		final byte[] rdStructBody;
		final byte[] rdTokenBody;
		final byte[] rdLenBody;
		final byte[] rdLevelBody;
		final byte[] rdDimsBody;
		final byte[] rdFlatBody;
		final byte[] rdInferBody;
		final byte[] rdMemeqBody;
		final int internBase;
		// NIL's offset in the runtime intern table (-1 without one): _intern_sym maps a
		// runtime spelling NIL to the null ref by it.
		int internNilOffset = -1;
		int internEmptyNameOffset = -1;
		// Whether the program holds a name a run-time intern may be handed with the other
		// number of colons. The names a kept function holds decide it where the ladders
		// are narrowed.
		final boolean otherSpellings = usesIntern && (registryRows.stream().anyMatch(rowSpellings::takesOther)
				|| rowSpellings.holdsTakingOther(valueMakers, unit -> true));
		// The bytes reserved at the runtime intern base: the initial hash table of an
		// interning module (sized to its compile-time rows), the historical gap
		// otherwise -- so a module that never interns keeps every address it had.
		int rtInternRegionSize = RT_INTERN_REGION_SIZE;
		// A computed symbol-name canonicalizes its name through _intern too.
		final boolean internLive = usesIntern || symbolNameCompiled[0];
		// ... and remembers each name it answered, by its symbol, in a table of its own.
		final int symbolNameCache = symbolNameCompiled[0] ? quoteGlobals.symbolNameCache() : -1;
		if (internLive) {
			// Intern NIL/quote/function before snapshotting so the runtime resolves them
			// to the same offsets the eval runtime uses (uppercase-canonical: the
			// embedded
			// reader upcases a runtime-read token, so nil reads as NIL, and t reads as
			// the
			// ordinary interned symbol T -- no t special-case in the reader). T itself is
			// interned above via symbolTOffset.
			// Without them (a computed symbol-name alone) nothing interns a symbol, and
			// only a framed string's row can match a name's framed spelling: the table
			// holds those rows alone.
			int nilOffset = usesIntern ? stringTable.addString("NIL").offset() : -1;
			internNilOffset = nilOffset;
			internEmptyNameOffset = usesIntern ? stringTable.addString(LispSymbol.CL_USER_EMPTY_NAME).offset() : -1;
			int quoteOffset = usesIntern ? stringTable.addString(LispNames.QUOTE).offset() : -1;
			int functionOffset = usesIntern ? stringTable.addString(LispNames.FUNCTION).offset() : -1;
			List<StringTable.StringEntry> internEntries = new ArrayList<>(
					usesIntern ? stringTable.entries() : stringTable.framedEntries());
			// The strings in the order they lie in: the table names each by where the
			// one before it ends (buildInternBlob), a byte a string where a row of its
			// address and length was four or eight.
			internEntries.sort(java.util.Comparator.comparingInt(StringTable.StringEntry::offset)
				.thenComparing(java.util.Comparator.comparingInt(StringTable.StringEntry::length).reversed()));
			int internCount = internEntries.size();
			byte[] internBlob = stringTable.internTable(internEntries);
			if (usesIntern) {
				internBase = stringTable.appendBlob(internBlob);
			}
			else {
				// _intern is the one reader, and _sym_name its one caller: a site the
				// shaker drops (a library body nothing reaches) takes the table with it.
				internBase = stringTable.readBlob(stringTable.appendReaderOwnedBlob(internBlob), FUNC_INTERN);
			}
			internBody = WasmReadRuntimeBuilder.buildInternBody(internBase, internCount, hostArena);
			rtInternRegionSize = Math.max(RT_INTERN_REGION_SIZE,
					WasmReadRuntimeBuilder.internTableSlots(internCount) * 8);
			if (usesRead) {
				WasmReadRuntimeBuilder.ReadCtx readCtx = WasmReadRuntimeBuilder.buildReadCtx(stringTable, nilOffset,
						internEmptyNameOffset, quoteOffset, functionOffset, ehMode, this.simd,
						this.usesInstances ? instanceTypeBase() : -1, this.identitySlots, closRegistry, layoutAddresses,
						this.layoutFormat,
						new WasmReadRuntimeBuilder.ReadBaseVar(globalIndices.getOrDefault(LispNames.READ_BASE_VAR, -1),
								reentrantTaskGlobalIndex >= 0 && dynSlots.containsKey(LispNames.READ_BASE_VAR)
										? reentrantTaskGlobalIndex : -1,
								dynSlots.getOrDefault(LispNames.READ_BASE_VAR, -1)),
						functions.containsKey(LispNames.READ_HOME_INTERNAL)
								? functions.get(LispNames.READ_HOME_INTERNAL).funcIndex() : -1,
						symbolAccess.reExports(), packageResolver.clUserIsPristine(),
						otherSpellings && !functions.containsKey(LispNames.READ_HOME_INTERNAL),
						functions.containsKey(LispNames.READ_GUARDED_INTERNAL),
						functions.containsKey(LispNames.RD_EVALUATE_INTERNAL),
						functions.containsKey(LispNames.RD_TEMPLATE), functions.containsKey(LispNames.RD_BUILD),
						functions.containsKey(LispNames.RTR_READ), this.complexCapable);
				readExprBody = WasmReadRuntimeBuilder.buildReadExprBody(readCtx);
				readListBody = WasmReadRuntimeBuilder.buildReadListBody(readCtx);
				readStrBody = WasmReadRuntimeBuilder.buildReadStrBody();
				loadBody = WasmReadRuntimeBuilder.buildLoadBody(readCtx);
				rdCharlitBody = WasmReadRuntimeBuilder.buildRdCharlitBody(readCtx);
				rdRadixBody = WasmReadRuntimeBuilder.buildRdRadixBody(readCtx);
				rdBitsBody = WasmReadRuntimeBuilder.buildRdBitsBody(readCtx);
				rdArrayNBody = WasmReadRuntimeBuilder.buildRdArrayNBody(readCtx);
				rdPackedBody = WasmReadRuntimeBuilder.buildRdPackedBody(readCtx);
				rdStructBody = WasmReadRuntimeBuilder.buildRdStructBody(readCtx);
				rdTokenBody = WasmReadRuntimeBuilder.buildRdTokenBody(readCtx);
				rdLenBody = WasmReadRuntimeBuilder.buildRdLenBody(readCtx);
				rdLevelBody = WasmReadRuntimeBuilder.buildRdLevelBody(readCtx);
				rdDimsBody = WasmReadRuntimeBuilder.buildRdDimsBody(readCtx);
				rdFlatBody = WasmReadRuntimeBuilder.buildRdFlatBody(readCtx);
				rdInferBody = WasmReadRuntimeBuilder.buildRdInferBody();
				rdMemeqBody = WasmReadRuntimeBuilder.buildRdMemeqBody();
			}
			else {
				readExprBody = WasmReadRuntimeBuilder.buildReadExprStub();
				readListBody = WasmReadRuntimeBuilder.buildReadListStub();
				readStrBody = WasmReadRuntimeBuilder.buildReadStrStub();
				loadBody = WasmReadRuntimeBuilder.buildLoadStub();
				rdCharlitBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
				rdRadixBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
				rdBitsBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
				rdArrayNBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
				rdPackedBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
				rdStructBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
				rdTokenBody = WasmReadRuntimeBuilder.buildRdTokenStub();
				rdLenBody = WasmReadRuntimeBuilder.buildRdI32Stub();
				rdLevelBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
				rdDimsBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
				rdFlatBody = WasmReadRuntimeBuilder.buildRdI32Stub();
				rdInferBody = WasmReadRuntimeBuilder.buildRdI32Stub();
				rdMemeqBody = WasmReadRuntimeBuilder.buildRdI32Stub();
			}
		}
		else {
			internBase = -1;
			internBody = WasmReadRuntimeBuilder.buildInternStub();
			readExprBody = WasmReadRuntimeBuilder.buildReadExprStub();
			readListBody = WasmReadRuntimeBuilder.buildReadListStub();
			readStrBody = WasmReadRuntimeBuilder.buildReadStrStub();
			loadBody = WasmReadRuntimeBuilder.buildLoadStub();
			rdCharlitBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
			rdRadixBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
			rdBitsBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
			rdArrayNBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
			rdPackedBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
			rdStructBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
			rdTokenBody = WasmReadRuntimeBuilder.buildRdTokenStub();
			rdLenBody = WasmReadRuntimeBuilder.buildRdI32Stub();
			rdLevelBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
			rdDimsBody = WasmReadRuntimeBuilder.buildRdEqrefStub();
			rdFlatBody = WasmReadRuntimeBuilder.buildRdI32Stub();
			rdInferBody = WasmReadRuntimeBuilder.buildRdI32Stub();
			rdMemeqBody = WasmReadRuntimeBuilder.buildRdI32Stub();
		}
		// Symbol-API helper bodies (FUNC_MAKE_SYMBOL .. FUNC_FMAKUNBOUND), built before
		// the
		// string table is serialized because they embed the offset of the symbol t.
		final byte[] makeSymbolBody = WasmSymbolApiRuntimeBuilder.buildMakeSymbol();
		final int symNilOffset = internNilOffset;
		final int symEmptyNameOffset = internEmptyNameOffset;
		final java.util.function.Function<Boolean, byte[]> internSym = otherSpelling -> WasmSymbolApiRuntimeBuilder
			.buildInternSym(symNilOffset, symEmptyNameOffset, otherSpelling ? internBase : -1);
		final byte[] internSymBody = internSym.apply(otherSpellings && !numbersValues);
		final byte[] boundpBody = WasmSymbolApiRuntimeBuilder.buildBoundp(symbolTOffset);
		final byte[] symbolValueBody = WasmSymbolApiRuntimeBuilder.buildSymbolValue(symbolTOffset, unboundReport);
		final byte[] unboundVariableBody = this.emitsUnboundVariable
				? WasmRuntimeBuilder.buildUnboundVariableBody(Objects.requireNonNull(unboundReport)) : new byte[0];
		final byte[] fboundpBody = WasmSymbolApiRuntimeBuilder.buildFboundp(symbolTOffset);
		final byte[] fmakunboundBody = WasmSymbolApiRuntimeBuilder.buildFmakunbound(this.identitySlots,
				this.functionCells.publishIndex());
		final byte[] setSymbolFunctionBody = WasmSymbolApiRuntimeBuilder.buildSetSymbolFunction(this.identitySlots,
				this.functionCells.publishIndex());

		// Case-fold tables. Two compressed (from, to, delta) triple tables, generated
		// from Character.toUpperCase(int) / toLowerCase(int) so char-upcase /
		// char-downcase
		// fold every Unicode letter (Latin-1 supplement, Greek, Cyrillic, ...) the same
		// way the interpreter and the JVM compile path already do. Placed right after the
		// string data at the same addresses appendBlob would have given them, but emitted
		// as their OWN active data segments (see writeDataSection below): their ~16 KB is
		// referenced only from the two helper bodies, so the tree shaker can drop the
		// segments together with the helpers when the program never case-folds. See
		// WasmCaseFoldRuntimeBuilder.
		// What a float mod/rem with no remainder signals besides division-by-zero (a NaN
		// or infinite operand): the floor family's non-finite rounding text, under
		// _div_zero's gate and only where a remainder is spelled. Interned LAST, so a
		// module whose _rat_rem/_rat_mod is shaken out loses it from the tail and keeps
		// every other address; a body built without it traps there, as outside EH mode.
		StringTable.StringEntry nonFiniteRemainderMessage = divZeroLanding && (resolvesAnyName
				|| REMAINDER_OPERATORS.stream().anyMatch(op -> programUsesSymbol(spelledDivisions, op)))
						? stringTable.addBodyString("\"" + ClosRegistry.NON_FINITE_ROUNDING_MESSAGE + "\"") : null;
		byte[] stringData = stringTable.toByteArray();
		final byte[] upperFoldBytes = WasmCaseFoldRuntimeBuilder.upperTableBytes();
		final byte[] lowerFoldBytes = WasmCaseFoldRuntimeBuilder.lowerTableBytes();
		final byte[] canonBytes = WasmCaseFoldRuntimeBuilder.canonTableBytes();
		final byte[] alphaBytes = WasmCaseFoldRuntimeBuilder.alphaTableBytes();
		final byte[] digitBytes = WasmCaseFoldRuntimeBuilder.digitTableBytes();
		final int upperFoldOffset = (dataBase + stringData.length + 3) & ~3;
		final int lowerFoldOffset = upperFoldOffset + upperFoldBytes.length;
		final int canonOffset = lowerFoldOffset + lowerFoldBytes.length;
		final int alphaOffset = canonOffset + canonBytes.length;
		final int digitOffset = alphaOffset + alphaBytes.length;
		final byte[] charUpcaseBody = WasmCaseFoldRuntimeBuilder.buildBody(upperFoldOffset,
				WasmCaseFoldRuntimeBuilder.upperTableCount());
		final byte[] charDowncaseBody = WasmCaseFoldRuntimeBuilder.buildBody(lowerFoldOffset,
				WasmCaseFoldRuntimeBuilder.lowerTableCount());
		final byte[] charCanonBody = WasmCaseFoldRuntimeBuilder.buildBody(canonOffset,
				WasmCaseFoldRuntimeBuilder.canonTableCount());
		final byte[] charAlphaBody = WasmCaseFoldRuntimeBuilder.buildAlphaBody(alphaOffset,
				WasmCaseFoldRuntimeBuilder.alphaTableCount());
		final byte[] charDigitBody = WasmCaseFoldRuntimeBuilder.buildDigitBody(digitOffset,
				WasmCaseFoldRuntimeBuilder.digitTableCount());
		final byte[] charAlnumBody = WasmCaseFoldRuntimeBuilder.buildAlnumBody();

		// Final static-data layout. The static data ends after the character-class
		// tables, and never below the footprint the former upper/lower/alnum tables
		// reserved (legacyLayoutBytes): the runtime intern table's base and the
		// bump-allocator heap base are derived from that end and seeded into fixed cells
		// by active data segments below, so a program calling no character helper keeps
		// the addresses (and bytes) it had. This keeps runtime interning and heap
		// allocation above the static data no matter how large the program is.
		// At the size levels it holds the constants of the dispatches over keys as well,
		// which a pass over the finished module writes there (WasmKeyedConstants): behind
		// the tables, up to keyedConstantsEnd, nothing else stands.
		int keyedConstantsBase = digitOffset + digitBytes.length;
		// The table printer's 523-byte powers sit after the character tables, inside the
		// legacy layout floor, as their own segment owned by _schub_g: the shaker drops
		// the segment of a module that cannot print a float, leaving every other address
		// (and the module) as the window printer's.
		final byte[] schubBlobBytes = windowPrinter ? new byte[0] : SchubfachTables.blob();
		final int schubBlobBase = (keyedConstantsBase + 3) & ~3;
		int tablesEnd = Math.max(
				keyedConstantsBase + (this.optimize.prefersSizeOverSpeed() ? stringTable.keyedConstantsBytes() : 0),
				windowPrinter ? 0 : schubBlobBase + schubBlobBytes.length);
		// The names of the bare structures that are numbers, behind every table: a
		// segment owned by _bare_name, which a module that names no object has not.
		final WasmInstanceLayouts.Names bareNames = WasmInstanceLayouts.Names.of(baked.numbered(),
				(tablesEnd + 3) & ~3);
		boolean named = bareNames.bytes().length > 0;
		int staticEnd = Math.max(named ? bareNames.address() + bareNames.bytes().length : tablesEnd,
				upperFoldOffset + WasmCaseFoldRuntimeBuilder.legacyLayoutBytes());
		int keyedConstantsEnd = named ? bareNames.address() : staticEnd;
		// The literal :string staging block, between that and the intern table: the
		// widest single lowered call site's regions, reserved once because they all
		// belong to ONE host call and nothing else ever writes there
		// (WasmStringRuntimeBuilder.buildLitStageBody). Reserving it here rather than
		// staging on the bump heap is what lets _lit_stage skip the grow guard -- the
		// block is inside the module's own minimum memory by construction. A module that
		// lowered nothing reserves nothing and keeps every address it had.
		int litStageBase = litStageBytes[0] > 0 ? (staticEnd + 15) & ~15 : staticEnd;
		int litStageEnd = litStageBase + litStageBytes[0];
		// The standard input's buffer (WasmStdinBufferRuntimeBuilder), above them: its
		// position and end cells and its bytes, owned by _fd_read alone. Reserved only
		// for a program that names a reader -- _fd_read is otherwise a plain fd_read --
		// so every other module keeps every address it had. The gate decides speed
		// alone: every reader takes the same _fd_read, buffered or not.
		int stdinBufferBase = usesStdinBuffer ? (litStageEnd + 15) & ~15 : -1;
		int stdinBufferEnd = usesStdinBuffer ? stdinBufferBase + WasmStdinBufferRuntimeBuilder.REGION_BYTES
				: litStageEnd;
		// The window a float's digits are made in (WasmSchubfachRuntimeBuilder), above
		// them all: no constant of a body but its own moves by it.
		// Reserved at every level: the table printer does not use the window, but the
		// addresses above it (and so every module that does not print a float) stay put.
		int floatWindowBase = stdinBufferEnd;
		int floatWindowEnd = floatWindowBase + WasmSchubfachRuntimeBuilder.WINDOW_BYTES;
		int rtInternBase = Math.max(RT_INTERN_MIN_BASE, (floatWindowEnd + 15) & ~15);
		int heapBase = rtInternBase + rtInternRegionSize;

		// Pass 2c numbered the lambdas, and every function past them: code compiled after
		// it (an export wrapper's report) may call a lambda, never declare one.
		if (lambdaDecls.size() != lambdaFunctionBodies.size()) {
			throw new IllegalStateException("WASM backend: " + lambdaDecls.size() + " lambdas declared, "
					+ lambdaFunctionBodies.size() + " compiled; the first one past them is "
					+ lambdaDecls.get(lambdaFunctionBodies.size()).methodName());
		}
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter mainWriter = new WasmWriter(out);
		mainWriter //
			.write("\0asm")
			.writeLittleEndian4(1)
			// Type section
			.writeTypeSection(types -> {
				// type 0: fd_write
				types.addFunc(new Type[] { Type.I32, Type.I32, Type.I32, Type.I32 }, new Type[] { Type.I32 });
				// type 1: _start -- in component mode it returns i32 (0 = ok) so it can
				// be lifted as the wasi:cli/run `run` entry. A --no-wasi reactor keeps
				// the Preview 1 () -> () shape: its top level runs from the core START
				// SECTION, whose function type must be empty.
				types.addFunc(new Type[] {}, this.component && !this.noWasi ? new Type[] { Type.I32 } : new Type[] {});
				// type 2: print_i32 / _print_i32_no_nl
				types.addFunc(new Type[] { Type.I32 }, new Type[] {});
				// types 3-7: struct types in rec group. In a module that makes an
				// eq/eql table (identitySlots) the cons, the cell and the
				// closure carry a trailing (mut i32) IDENTITY-HASH slot, 0 until the
				// object is first keyed (WasmIdentityHashRuntimeBuilder); the instance
				// struct below carries the same. Every allocation site goes through
				// WasmEmitHelper.emitNewCons/emitNewCell/emitNewClosure/emitNewInstance,
				// which push the slot's 0 exactly when this declares it, and every other
				// module keeps the two-field cons, one-field cell and two-field closure
				// byte for byte.
				types.addRecGroup(rec -> {
					// type 3: cons struct {(mut ref null eq) car, (mut ref null eq) cdr
					// [, (mut i32) ihash]}
					rec.addSubFinalStruct(fields -> {
						fields.addField(true, w -> w.writeRefType(true, Type.EQ));
						fields.addField(true, w -> w.writeRefType(true, Type.EQ));
						if (this.identitySlots.conses()) {
							fields.addField(true, w -> w.write(Type.I32));
						}
					});
					// type 4: string struct {i32 id, i32 len, (ref null eq) data,
					// (mut i32) ci, (mut i32) cb, (mut i32) cc, (mut i32) hash}. id is
					// the canonical integer identity (interned offset or runtime id,
					// compared with i32.eq); len is the byte length; data is the
					// $str_bytes GC array holding the quote-framed bytes (nil until a
					// builder fills it -- see FUNC_STR_BUILD). ci/cb are the
					// character-index cursor (_str_char_byte_offset): character ci
					// starts at byte cb; cc is the character count once _str_char_count
					// has counted it, -1 before; hash is what _hash folded the bytes
					// to, 0 before (STRING_HASH_FIELD). Every builder seeds (0, 1, -1,
					// 0).
					rec.addSubFinalStruct(fields -> {
						fields.addField(false, w -> w.write(Type.I32));
						fields.addField(false, w -> w.write(Type.I32));
						fields.addField(false, w -> w.writeRefType(true, Type.EQ));
						fields.addField(true, w -> w.write(Type.I32));
						fields.addField(true, w -> w.write(Type.I32));
						fields.addField(true, w -> w.write(Type.I32));
						fields.addField(true, w -> w.write(Type.I32));
					});
					// type 5: cell struct {(mut ref null eq) value, (mut (ref null
					// TYPE_HASH_BUCKETS)) storage, (mut (ref null TYPE_CONS)) meta [,
					// (mut i32) ihash]}
					rec.addSubFinalStruct(fields -> {
						fields.addField(true, w -> w.writeRefType(true, Type.EQ));
						fields.addField(true, w -> w.writeRefType(true, TYPE_HASH_BUCKETS));
						fields.addField(true, w -> w.writeRefType(true, TYPE_CONS));
						if (this.identitySlots.objects()) {
							fields.addField(true, w -> w.write(Type.I32));
						}
					});
					// type 6: closure struct {i32 funcId, (ref null eq) env [, (mut i32)
					// ihash]}
					rec.addSubFinalStruct(fields -> {
						fields.addField(false, w -> w.write(Type.I32));
						fields.addField(false, w -> w.writeRefType(true, Type.EQ));
						if (this.identitySlots.objects()) {
							fields.addField(true, w -> w.write(Type.I32));
						}
					});
					// type 7: float struct {f64 value}
					rec.addSubFinalStruct(fields -> {
						fields.addField(false, w -> w.write(Type.F64));
					});
					// type 8 (TYPE_HASH_BUCKETS): array (mut (ref null eq)) -- hash-table
					// buckets and a general array's storage, which the cell's storage
					// field names.
					rec.addSubFinalArray(w -> {
						w.writeRefType(true, Type.EQ);
						w.write(am.ik.wasm.Mutability.VAR);
					});
				});
				// type 8: _write_str
				types.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] {});
				// type 9: _print_val
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(1);
					w.writeRefType(true, Type.EQ);
					w.write(0);
				});
				// type 10: _print_f64_no_nl
				types.addFunc(new Type[] { Type.F64 }, new Type[] {});
				// types 11-21: callable types for arities 0-10 (MAX_CALLABLE_ARITY).
				// Each: (ref null eq)^(arity+1) -> (ref null eq)
				for (int arity = 0; arity <= MAX_CALLABLE_ARITY; arity++) {
					int paramCount = arity + 1; // env + args
					types.add(w -> {
						w.write(Type.FUNC);
						w.write(paramCount);
						for (int i = 0; i < paramCount; i++) {
							w.writeRefType(true, Type.EQ);
						}
						w.write(1);
						w.writeRefType(true, Type.EQ);
					});
				}
				// type 19: _read_line () -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(0); // no params
					w.write(1); // 1 result
					w.writeRefType(true, Type.EQ);
				});
				// type 20: _lookup (i32) -> (i32)
				types.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 });
				// type 21: _env_lookup (i32, (ref null eq)) -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.write(Type.I32);
					w.writeRefType(true, Type.EQ);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 22: _intern (i32, i32) -> (i32)
				types.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32 });
				// type 23: path_open (i32,i32,i32,i32,i32,i64,i64,i32,i32) -> (i32)
				types.addFunc(new Type[] { Type.I32, Type.I32, Type.I32, Type.I32, Type.I32, Type.I64, Type.I64,
						Type.I32, Type.I32 }, new Type[] { Type.I32 });
				// type 24: ratio struct {(ref null eq) numerator, (ref null eq)
				// denominator, i32 tag} -- see TYPE_RATIO for the tag
				types.addRecGroup(rec -> rec.addSubFinalStruct(fields -> {
					fields.addField(false, w -> w.writeRefType(true, Type.EQ));
					fields.addField(false, w -> w.writeRefType(true, Type.EQ));
					fields.addField(false, w -> w.write(Type.I32));
				}));
				// type 25: (i32, i32) -> (ref null eq), TYPE_RAT_NEW
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.write(Type.I32);
					w.write(Type.I32);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 26: ((ref null eq)) -> (i32), TYPE_RAT_GET
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(1);
					w.writeRefType(true, Type.EQ);
					w.write(1);
					w.write(Type.I32);
				});
				// type 27: _rat_cmp ((ref null eq), (ref null eq)) -> (i32)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.writeRefType(true, Type.EQ);
					w.writeRefType(true, Type.EQ);
					w.write(1);
					w.write(Type.I32);
				});
				// type 28: _read_line (i32 fd) -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(1);
					w.write(Type.I32);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 29: _open ((ref null eq) path, i32 mode) -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 30: clock_time_get (i32, i64, i32) -> i32
				types.addFunc(new Type[] { Type.I32, Type.I64, Type.I32 }, new Type[] { Type.I32 });
				// type 31 (TYPE_CHAR): character struct {i32 code}
				types.addRecGroup(
						rec -> rec.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.I32))));
				// type 33 (TYPE_P1_FUTURE): degenerate-future struct {mut i32 kind, mut
				// (ref null eq) value} -- always created settled (kind 2) by %async-run.
				types.addRecGroup(rec -> rec.addSubFinalStruct(fields -> {
					fields.addField(true, w -> w.write(Type.I32));
					fields.addField(true, w -> w.writeRefType(true, Type.EQ));
				}));
				// type 34 (TYPE_STR_BYTES): array (mut i8) -- a string's byte storage.
				// A bare array comptype (implicitly sub final), so a subtype of eq: it
				// stores in TYPE_STRING's (ref null eq) data field and readers ref.cast
				// it.
				// The element is the packed storage type i8 (0x78; no Type constant).
				types.add(w -> {
					w.write(Type.ARRAY_TYPE);
					w.write(0x78); // i8 packed storage type
					w.write(am.ik.wasm.Mutability.VAR);
				});
				// type 35 (TYPE_STR_TO_MEM): _str_to_mem ((ref null eq), i32) -> i32
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.write(1);
					w.write(Type.I32);
				});
				// type 36 (TYPE_WRITE_STR_GC): _write_str_gc ((ref null eq), i32, i32,
				// i32) -> () -- the trailing i32 is the *print-escape* flag.
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(4);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.write(Type.I32);
					w.write(Type.I32);
					w.write(0);
				});
				// type 37 (TYPE_F64ARR): array (mut f64) -- packed float-array data
				// storage.
				// A bare array comptype (implicitly sub final), a subtype of eq.
				types.add(w -> {
					w.write(Type.ARRAY_TYPE);
					w.write(Type.F64);
					w.write(am.ik.wasm.Mutability.VAR);
				});
				// type 38 (TYPE_FARRAY): struct {(ref null eq) dims, (ref null eq) data}
				// --
				// a packed rank-n double-float array (dims = a TYPE_HASH_BUCKETS of i31
				// sizes, data = a TYPE_F64ARR). Both fields immutable (aset mutates the
				// f64 array contents, not the struct).
				types.addRecGroup(rec -> rec.addSubFinalStruct(fields -> {
					fields.addField(false, w -> w.writeRefType(true, Type.EQ));
					fields.addField(false, w -> w.writeRefType(true, Type.EQ));
				}));
				// type 39 (TYPE_F32ARR): array (mut f32) -- packed single-float array
				// data
				// storage. A bare array comptype (implicitly sub final), a subtype of eq;
				// stored in TYPE_FARRAY's data field alongside TYPE_F64ARR (the width is
				// told apart by ref.test $f32arr).
				types.add(w -> {
					w.write(Type.ARRAY_TYPE);
					w.write(Type.F32);
					w.write(am.ik.wasm.Mutability.VAR);
				});
				// type 40 (TYPE_RD_DIMS): _rd_dims ((ref null eq), i32) -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 41 (TYPE_RD_FLAT): _rd_flat ((ref null eq), i32, (ref null eq),
				// (ref null eq), i32) -> i32
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(5);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.writeRefType(true, Type.EQ);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.write(1);
					w.write(Type.I32);
				});
				// type 42 (TYPE_RD_TOKEN): _rd_token () -> (i32, i32)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(0);
					w.write(2);
					w.write(Type.I32);
					w.write(Type.I32);
				});
				// type 43 (TYPE_RD_MEMEQ): _rd_memeq (i32, i32, i32) -> i32
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(3);
					w.write(Type.I32);
					w.write(Type.I32);
					w.write(Type.I32);
					w.write(1);
					w.write(Type.I32);
				});
				// type 44 (TYPE_BIGNUM): struct {i64 value} -- a boxed exact integer
				// outside the i31 fixnum range. Own rec group; the only {i64} struct in
				// the module, so ref.test discriminates it from every other value.
				types.addRecGroup(
						rec -> rec.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.I64))));
				// type 45 (TYPE_INT_NEW): _int_new (i64) -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(1);
					w.write(Type.I64);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 46 (TYPE_INT_VAL): _int_val ((ref null eq)) -> i64
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(1);
					w.writeRefType(true, Type.EQ);
					w.write(1);
					w.write(Type.I64);
				});
				// type 47 (TYPE_PRINT_I64): _print_i64_no_nl (i64) -> ()
				types.addFunc(new Type[] { Type.I64 }, new Type[] {});
				// types 48+49 (TYPE_LIMBS + TYPE_BIGINT), ONE rec group: the limb array
				// (array (mut i32)) and the struct holding it as a typed (ref null
				// $limbs) field. The intra-group reference keeps the pair structurally
				// unique, so ref.test discriminates TYPE_BIGINT.
				types.addRecGroup(rec -> {
					rec.addSubFinalArray(w -> {
						w.write(Type.I32);
						w.write(am.ik.wasm.Mutability.VAR);
					});
					rec.addSubFinalStruct(fields -> fields.addField(false, w -> w.writeRefType(true, TYPE_LIMBS)));
				});
				// type 50 (TYPE_BIG_SHIFT): ((ref null eq), i32) -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 51 (TYPE_BIG_TRIPLE): ((ref null eq), (ref null eq), i32) ->
				// (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(3);
					w.writeRefType(true, Type.EQ);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 52 (TYPE_BIG_GROW): ((ref null eq), i32, i32) -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(3);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.write(Type.I32);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 53 (TYPE_BIG_TO_F64): ((ref null eq)) -> f64
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(1);
					w.writeRefType(true, Type.EQ);
					w.write(1);
					w.write(Type.F64);
				});
				// (TYPE_COMPLEX): struct {i32 tag, (ref null eq) re, (ref null eq)
				// im} -- a complex number's tag plus its two real parts. Own rec
				// group (see the constant's comment for why the tag exists).
				types.addRecGroup(rec -> rec.addSubFinalStruct(fields -> {
					fields.addField(false, w -> w.write(Type.I32));
					fields.addField(false, w -> w.writeRefType(true, Type.EQ));
					fields.addField(false, w -> w.writeRefType(true, Type.EQ));
				}));
				// type 54 (TYPE_FX_VAL): _fx_val ((ref null eq)) -> (i64, i32)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(1);
					w.writeRefType(true, Type.EQ);
					w.write(2);
					w.write(Type.I64);
					w.write(Type.I32);
				});
				// type 55 (TYPE_FX_BIN): _fx_add/_fx_sub/_fx_mul/_fx_ash (i64, i64) ->
				// (i64, i32)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.write(Type.I64);
					w.write(Type.I64);
					w.write(2);
					w.write(Type.I64);
					w.write(Type.I32);
				});
				// type 56 (TYPE_FX_DIV): _fx_mod/_fx_rem (i64, i64) -> i64
				types.addFunc(new Type[] { Type.I64, Type.I64 }, new Type[] { Type.I64 });
				// types 57-59 (TYPE_I8ARR/TYPE_I16ARR/TYPE_I32ARR): the packed
				// integer-vector storage -- bare array (mut i8|i16|i32) values (rank-1,
				// no struct wrapper). ONE rec group, so the i32 width stays structurally
				// distinct from TYPE_LIMBS under wasm-GC canonicalization.
				types.addRecGroup(rec -> {
					rec.addSubFinalArray(w -> {
						w.write(Type.I8_STORAGE);
						w.write(am.ik.wasm.Mutability.VAR);
					});
					rec.addSubFinalArray(w -> {
						w.write(Type.I16_STORAGE);
						w.write(am.ik.wasm.Mutability.VAR);
					});
					rec.addSubFinalArray(w -> {
						w.write(Type.I32);
						w.write(am.ik.wasm.Mutability.VAR);
					});
				});
				// type 60 (TYPE_IV_SET): _iv_set ((ref null eq), i32, i64) -> ()
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(3);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.write(Type.I64);
					w.write(0);
				});
				// type 61 (TYPE_T_SYM): _t_sym () -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(0);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 62 (TYPE_FD_READDIR): fd_readdir
				// (i32 fd, i32 buf, i32 buf_len, i64 cookie, i32 retptr) -> i32 errno
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(5);
					w.write(Type.I32);
					w.write(Type.I32);
					w.write(Type.I32);
					w.write(Type.I64);
					w.write(Type.I32);
					w.write(1);
					w.write(Type.I32);
				});
				// type 63 (TYPE_UB_READ): _ub_read
				// ((ref null eq) shadow, i64 raw) -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I64);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 64 (TYPE_ARR_SET): _arr_set ((ref null eq) header, i32 flat,
				// (ref null eq) value) -> (ref null eq). _arr_get needs no type of its
				// own: TYPE_BIG_SHIFT is already ((ref null eq), i32) -> (ref null eq).
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(3);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.writeRefType(true, Type.EQ);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// type 65 (TYPE_PATH_RENAME): path_rename (i32 old_fd, i32 old_ptr,
				// i32 old_len, i32 new_fd, i32 new_ptr, i32 new_len) -> i32 errno.
				// The create/unlink imports reuse TYPE_RD_MEMEQ's (i32, i32, i32) ->
				// i32, so this six-i32 shape is the only new entry.
				types.addFunc(new Type[] { Type.I32, Type.I32, Type.I32, Type.I32, Type.I32, Type.I32 },
						new Type[] { Type.I32 });
				// The shortest-decimal runtime, in constant order.
				if (this.optimize.prefersSizeOverSpeed()) {
					// TYPE_DEC_SCALE: _dec_scale (i64 c, i32 p, i32 k) -> i64
					types.addFunc(new Type[] { Type.I64, Type.I32, Type.I32 }, new Type[] { Type.I64 });
					// TYPE_DEC: _dec (i64 b, i64 bits, i32 bias) -> (i64 digits, i32 k)
					types.addFunc(new Type[] { Type.I64, Type.I64, Type.I32 }, new Type[] { Type.I64, Type.I32 });
				}
				else {
					// TYPE_DEC_SCALE: _schub_umulhi (i64 a, i64 b) -> i64
					types.addFunc(new Type[] { Type.I64, Type.I64 }, new Type[] { Type.I64 });
					// TYPE_DEC: _schub_rop (i64 g1, i64 g0, i64 cp) -> i64
					types.addFunc(new Type[] { Type.I64, Type.I64, Type.I64 }, new Type[] { Type.I64 });
				}
				// TYPE_F64_DEC: (f64) -> (i64 digits, i32 k)
				types.addFunc(new Type[] { Type.F64 }, new Type[] { Type.I64, Type.I32 });
				// TYPE_F32_DEC: (f32) -> (i64 digits, i32 k)
				types.addFunc(new Type[] { Type.F32 }, new Type[] { Type.I64, Type.I32 });
				// TYPE_DEC_FMT: (f64 v, i64 digits, i32 k, i32 letter) -> i32 start
				types.addFunc(new Type[] { Type.F64, Type.I64, Type.I32, Type.I32 }, new Type[] { Type.I32 });
				// TYPE_F64_TEXT: (f64) -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(1);
					w.write(Type.F64);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// TYPE_F32_TEXT: (f32) -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(1);
					w.write(Type.F32);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// TYPE_SHORTEST_DEC: (f64, i32 places) -> (ref null eq)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.write(Type.F64);
					w.write(Type.I32);
					w.write(1);
					w.writeRefType(true, Type.EQ);
				});
				// TYPE_PRINT_F32: (f32) -> ()
				types.addFunc(new Type[] { Type.F32 }, new Type[] {});
				// TYPE_F32BOX: struct {f32} -- the transient single-float print box
				types.addRecGroup(rec -> rec.addSubFinalStruct(fields -> {
					fields.addField(false, w -> w.write(Type.F32));
				}));
				// The fdlibm runtime's signatures, in constant order.
				// TYPE_FD_UNARY: (f64) -> f64
				types.addFunc(new Type[] { Type.F64 }, new Type[] { Type.F64 });
				// TYPE_FD_BINARY: (f64, f64) -> f64
				types.addFunc(new Type[] { Type.F64, Type.F64 }, new Type[] { Type.F64 });
				// TYPE_FD_KERNEL: (f64 x, f64 y, i32 iy) -> f64
				types.addFunc(new Type[] { Type.F64, Type.F64, Type.I32 }, new Type[] { Type.F64 });
				// TYPE_FD_REM: (f64) -> i32
				types.addFunc(new Type[] { Type.F64 }, new Type[] { Type.I32 });
				// TYPE_RAT_STEP_F64: ((ref null eq) a, (ref null eq) b) -> f64
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.writeRefType(true, Type.EQ);
					w.writeRefType(true, Type.EQ);
					w.write(1);
					w.write(Type.F64);
				});
				// TYPE_STR_ISTREAM: struct {(ref null $str_bytes) bytes, (mut i32)
				// cursor}
				types.addRecGroup(rec -> rec.addSubFinalStruct(fields -> {
					fields.addField(false, w -> w.writeRefType(true, TYPE_STR_BYTES));
					fields.addField(true, w -> w.write(Type.I32));
				}));
				// TYPE_STR_OSTREAM: struct {(mut (ref null $str_bytes)) buffer,
				// (mut i32) length}
				types.addRecGroup(rec -> rec.addSubFinalStruct(fields -> {
					fields.addField(true, w -> w.writeRefType(true, TYPE_STR_BYTES));
					fields.addField(true, w -> w.write(Type.I32));
				}));
				// TYPE_OSTREAM_ROOM: ((ref null $ostream), i32) -> (ref null $str_bytes)
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(2);
					w.writeRefType(true, TYPE_STR_OSTREAM);
					w.write(Type.I32);
					w.write(1);
					w.writeRefType(true, TYPE_STR_BYTES);
				});
				// TYPE_RUN_TEST: ((ref null eq), i32 start, i32 span) -> i32
				types.add(w -> {
					w.write(Type.FUNC);
					w.write(3);
					w.writeRefType(true, Type.EQ);
					w.write(Type.I32);
					w.write(Type.I32);
					w.write(1);
					w.write(Type.I32);
				});
				// TYPE_DEC_G: _schub_g (i32 k) -> (i64 g1, i64 g0)
				types.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I64, Type.I64 });
				if (this.simd) {
					// type 48 (TYPE_V128ARR): array (mut v128) -- the lane-group storage
					// of a packed float array. Declaring it at all requires the SIMD
					// proposal, which is why it is gated on --simd.
					types.add(w -> {
						w.write(Type.ARRAY_TYPE);
						w.write(Type.V128);
						w.write(am.ik.wasm.Mutability.VAR);
					});
					// type 45 (TYPE_VBLOCK): struct {i32 count, i32 kind, (ref null eq)
					// groups} -- what TYPE_FARRAY's data field holds under --simd. All
					// fields immutable (an aset mutates a v128 group, not the struct).
					types.addRecGroup(rec -> rec.addSubFinalStruct(fields -> {
						fields.addField(false, w -> w.write(Type.I32));
						fields.addField(false, w -> w.write(Type.I32));
						fields.addField(false, w -> w.writeRefType(true, Type.EQ));
					}));
					// type 46 (TYPE_V_GET): _v_get ((ref null eq), i32) -> f64
					types.add(w -> {
						w.write(Type.FUNC);
						w.write(2);
						w.writeRefType(true, Type.EQ);
						w.write(Type.I32);
						w.write(1);
						w.write(Type.F64);
					});
					// type 47 (TYPE_V_SET): _v_set ((ref null eq), i32, f64) -> f64
					types.add(w -> {
						w.write(Type.FUNC);
						w.write(3);
						w.writeRefType(true, Type.EQ);
						w.write(Type.I32);
						w.write(Type.F64);
						w.write(1);
						w.write(Type.F64);
					});
				}
				if (this.asyncMode) {
					// TYPE_FUTURE + TYPE_ASYNC_FRAME + TYPE_WASI_STREAM in ONE rec
					// group: the first two are structurally identical, and same-group
					// membership is what keeps identical shapes distinct under wasm-GC's
					// structural type canonicalization (a separate group would
					// canonicalize them EQUAL and ref.test could no longer tell them
					// apart). TYPE_WASI_STREAM joins the group for the same reason (its
					// shape is one field away from colliding with a future refactor).
					types.addRecGroup(rec -> {
						// TYPE_FUTURE {mut i32 state, mut value, mut waiters,
						// mut extras}
						rec.addSubFinalStruct(fields -> {
							fields.addField(true, w -> w.write(Type.I32));
							fields.addField(true, w -> w.writeRefType(true, Type.EQ));
							fields.addField(true, w -> w.writeRefType(true, Type.EQ));
							fields.addField(true, w -> w.writeRefType(true, Type.EQ));
						});
						// TYPE_ASYNC_FRAME {mut i32 state, mut spill, mut future,
						// mut env, mut owner} -- owner is the task record of the
						// callback task the frame belongs to (null for a synchronous
						// boundary's frame), the routing key of _wake_list's
						// cross-task doorbell deferral.
						rec.addSubFinalStruct(fields -> {
							fields.addField(true, w -> w.write(Type.I32));
							fields.addField(true, w -> w.writeRefType(true, Type.EQ));
							fields.addField(true, w -> w.writeRefType(true, Type.EQ));
							fields.addField(true, w -> w.writeRefType(true, Type.EQ));
							fields.addField(true, w -> w.writeRefType(true, Type.EQ));
						});
						// TYPE_WASI_STREAM {mut i32 eof, mut readFn, mut closeFn}: a
						// first-class stream value over a wasi-backed byte stream. The
						// two closures (arity 0, dispatched through dispatch_0) carry
						// the handle and the close protocol; eof flips once and makes
						// close idempotent.
						rec.addSubFinalStruct(fields -> {
							fields.addField(true, w -> w.write(Type.I32));
							fields.addField(true, w -> w.writeRefType(true, Type.EQ));
							fields.addField(true, w -> w.writeRefType(true, Type.EQ));
						});
					});
					// The callback type (i32 event, i32 waitable, i32 code) -> i32
					// packed code: _sched_dispatch and the serve callback _async_cb.
					types.add(w -> {
						w.write(Type.FUNC);
						w.write(3);
						w.write(Type.I32);
						w.write(Type.I32);
						w.write(Type.I32);
						w.write(1);
						w.write(Type.I32);
					});
				}
				if (this.writesStreamsBehind) {
					WasmStreamWriteBuilder.addType(types, streamWritesTypeIndex());
				}
				if (this.usesP1Streams) {
					// TYPE_P1_STREAM {mut i32 eof, mut readFn, mut closeFn} in its OWN
					// rec group: the degenerate tier's stream value, the same shape the
					// async block gives TYPE_WASI_STREAM (which cannot be present at the
					// same time, so the two share this slot). Nothing else in the module
					// is a 3-field struct of {i32, eqref, eqref}, so a 1-member group is
					// enough to keep ref.test discriminating.
					types.addRecGroup(rec -> rec.addSubFinalStruct(fields -> {
						fields.addField(true, w -> w.write(Type.I32));
						fields.addField(true, w -> w.writeRefType(true, Type.EQ));
						fields.addField(true, w -> w.writeRefType(true, Type.EQ));
					}));
				}
				if (this.usesInstances) {
					// TYPE_INSTANCE {i32 layout address (MUT -- change-class swaps it),
					// (ref null TYPE_HASH_BUCKETS) slots (mut)} in its OWN rec group, so
					// it can never
					// canonicalize into TYPE_CLOSURE (member 3 of the group opened
					// above). The group's SECOND member is a never-instantiated empty
					// struct: it exists only to give the group a size TYPE_P1_FUTURE's
					// 1-member group cannot match, since the two structs are otherwise
					// structurally identical ({mut i32, mut eq}) and ref.test would stop
					// telling an instance from a future. The slots field is of the
					// slots array's own type, so a slot read is the instance's cast and
					// no second one.
					// With the identity-hash slot (identitySlots) the shape is
					// {mut i32, mut eqref, mut i32}, which nothing else in the module
					// has either; the twin stays, so the group's size is the same
					// argument in both shapes.
					types.addRecGroup(rec -> {
						rec.addSubFinalStruct(fields -> {
							fields.addField(true, w -> w.write(Type.I32));
							fields.addField(true, w -> w.writeRefType(true, TYPE_HASH_BUCKETS));
							if (this.identitySlots.objects()) {
								fields.addField(true, w -> w.write(Type.I32));
							}
						});
						rec.addSubFinalStruct(fields -> {
						});
					});
				}
				// The EXTRA callable signatures (extraCallableTypeBase()..), one per
				// per-arity dispatcher past the fixed block: arity N is
				// (ref null eq)^(N+1) -> (ref null eq), the same shape as
				// TYPE_CALLABLE_BASE + N. Appended here rather than continuing that block
				// so no existing type index moves; the dispatchers are their only users
				// (a defun/lambda is still capped at MAX_CALLABLE_ARITY parameters).
				for (int arity = MAX_CALLABLE_ARITY + 1; arity <= callArityCeiling(); arity++) {
					int paramCount = arity + 1; // env + args
					types.add(w -> {
						w.write(Type.FUNC);
						w.write(paramCount);
						for (int i = 0; i < paramCount; i++) {
							w.writeRefType(true, Type.EQ);
						}
						w.write(1);
						w.writeRefType(true, Type.EQ);
					});
				}
				// The host-reference box at hostRefTypeIndex(): (struct (field
				// externref)), what an :extern import result lives in as a Lisp value.
				if (this.usesHostRefs) {
					types.addRecGroup(rec -> rec
						.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.EXTERNREF))));
				}
				// A protected region's landing pad at caughtTypeIndex(): () -> ((ref null
				// eq), (ref null exn)).
				if (this.catches) {
					types.add(w -> {
						w.write(Type.FUNC);
						w.write(0);
						w.write(2);
						w.writeRefType(true, Type.EQ);
						w.writeRefType(true, Type.EXNREF);
					});
				}
				// Export wrapper signatures (host-callable), appended after the last
				// fixed type (TYPE_F32ARR, or the --simd block's TYPE_V_SET). One per
				// (rontolisp:wasm-export ...) directive.
				for (ExportPlan p : exportPlans) {
					// a CALLBACK-lifted export (the serve-mode handle, or a
					// test-designated one): its core signature carries the trailing
					// i32 packed callback code
					types.addFunc(WasmExportCompiler.paramWasmTypes(p.decl()),
							WasmExportCompiler.isServeHandle(this.serve, p.decl())
									|| this.callbackExportsForTest.contains(p.decl().exportName())
											? new Type[] { Type.I32 } : WasmExportCompiler.resultWasmTypes(p.decl()));
				}
				// Host-ABI signatures of the imported functions, one per unique (module,
				// field) slot, in the same order as the hostImports entries above -- a
				// host
				// import's declared type index is positional. A slot is a wasm-import
				// signature, a component-import binding's canonical-ABI flat signature,
				// or a
				// resource drop's (func (param i32)); duplicate bindings of one host
				// function
				// share a slot, so its type is written once.
				for (ImportSlot slot : importSlots) {
					types.addFunc(slot.params(), slot.results());
				}
				// Preview 1's fd_seek(fd, offset, whence, newoffset_ptr) -> errno, the
				// one
				// appended import whose shape no fixed type already carries. Emitted only
				// for a Preview 1 program that calls file-position, so every other
				// module's type section -- and the abiTypeBase computed over it -- is
				// untouched.
				if (preview1FilePosition) {
					types.addFunc(new Type[] { Type.I32, Type.I64, Type.I32, Type.I32 }, new Type[] { Type.I32 });
				}
				// path_filestat_get(fd, flags, path, path_len, buf) -> errno, at
				// pathStatTypeIndex: only a WASI program naming file-write-date.
				if (hostWriteDate) {
					types.addFunc(new Type[] { Type.I32, Type.I32, Type.I32, Type.I32, Type.I32 },
							new Type[] { Type.I32 });
				}
				// path_filestat_set_times(fd, flags, path, path_len, atim, mtim,
				// fst_flags) -> errno, at setTimesTypeIndex: only a WASI program naming
				// %file-set-times.
				if (hostSetTimes) {
					types.addFunc(new Type[] { Type.I32, Type.I32, Type.I32, Type.I32, Type.I64, Type.I64, Type.I32 },
							new Type[] { Type.I32 });
				}
				// path_symlink(old_path, old_len, fd, new_path, new_len) -> errno, at
				// symlinkTypeIndex: only a WASI program naming %make-link and not
				// file-write-date, whose type it shares.
				if (symlinkType) {
					types.addFunc(new Type[] { Type.I32, Type.I32, Type.I32, Type.I32, Type.I32 },
							new Type[] { Type.I32 });
				}
				// path_link(old_fd, old_flags, old_path, old_len, new_fd, new_path,
				// new_len) -> errno, at hardLinkTypeIndex: only a WASI program naming
				// %make-hard-link.
				if (hostHardLink) {
					types.addFunc(new Type[] { Type.I32, Type.I32, Type.I32, Type.I32, Type.I32, Type.I32, Type.I32 },
							new Type[] { Type.I32 });
				}
				// Component string-ABI signatures, from abiTypeBase:
				// cabi_realloc, one cabi_post_* per flat-result signature, then one
				// retptr shim per :string/:s-expr-returning export (the wrapper's
				// params, a single i32 return pointer).
				if (componentStringAbi) {
					types.addFunc(new Type[] { Type.I32, Type.I32, Type.I32, Type.I32 }, new Type[] { Type.I32 });
					for (Type flat : componentPostKinds.values()) {
						types.addFunc(flat == null ? new Type[0] : new Type[] { flat }, new Type[0]);
					}
					for (ExportPlan p : retptrShimPlans) {
						types.addFunc(WasmExportCompiler.paramWasmTypes(p.decl()), new Type[] { Type.I32 });
					}
				}
				// Host arena signatures, from abiTypeBase (the component string-ABI block
				// above is mutually exclusive with them, so the base is shared):
				// __ronto_alloc_mark () -> i32, __ronto_alloc_reset (i32) -> ().
				if (hostArena) {
					types.addFunc(new Type[0], new Type[] { Type.I32 });
					types.addFunc(new Type[] { Type.I32 }, new Type[0]);
				}
				// The :bytes helper signature ((ref null eq),i32,i32) -> i32, shared by
				// _bytes_copy and _bytes_fill (_bytes_from_mem reuses the fixed
				// TYPE_RAT_NEW). Appended only when the designator appears, so every
				// other module's type section is untouched.
				if (bytesBoundary) {
					types.add(w -> {
						w.write(Type.FUNC);
						w.write(3);
						w.writeRefType(true, Type.EQ);
						w.write(Type.I32);
						w.write(Type.I32);
						w.write(1);
						w.write(Type.I32);
					});
				}
				// The --reentrant _park_str_result signature ((ref null eq)) -> (i32,
				// i32). _park_alloc reuses the fixed TYPE_LOOKUP and _park_free the
				// arena-reset signature above (hostArena is always on when parkHelpers
				// is), so this is the only park type appended.
				if (parkHelpers) {
					types.add(w -> {
						w.write(Type.FUNC);
						w.write(1);
						w.writeRefType(true, Type.EQ);
						w.write(2);
						w.write(Type.I32);
						w.write(Type.I32);
					});
				}
				// The host hooks' shared (i64) -> () signature, last of the appended
				// block (a --no-wasi core module never takes the component string-ABI
				// branch above). __ronto_seed_random and __ronto_set_time have the same
				// shape -- one i64 the host hands in -- so they share ONE type entry
				// however many of them this module emits.
				if (seedRandom || setTime) {
					types.addFunc(new Type[] { Type.I64 }, new Type[0]);
				}
				// _funcref (i32) -> (ref null eq): the canonical function-value box
				// of a funcId. Appended last of all, so no existing type index moves,
				// and only a module carrying _funcref gains the entry.
				if (this.emitsFuncref) {
					types.add(w -> {
						w.write(Type.FUNC);
						w.write(1);
						w.write(Type.I32);
						w.write(1);
						w.writeRefType(true, Type.EQ);
					});
				}
				// _lit_init's () -> (), where TYPE_START is `run`'s () -> i32: after
				// every other type, in a module with a literal to build.
				if (appendsVoidType) {
					types.addFunc(new Type[0], new Type[0]);
				}
				// The calls of a function by its number (WasmFunctionCells), a shape's
				// parameters between the environment and the number: the last of all.
				for (int count : this.functionCells.callParams()) {
					types.add(w -> {
						w.write(Type.FUNC);
						w.write(count + 2);
						for (int i = 0; i <= count; i++) {
							w.writeRefType(true, Type.EQ);
						}
						w.write(Type.I32);
						w.write(1);
						w.writeRefType(true, Type.EQ);
					});
				}
			})
			// Import section
			.writeImportSection(imports -> {
				// No-wasi (reactor) mode: emit no wasi_snapshot_preview1 imports so the
				// module instantiates with no import object. Function indices 0-8 are
				// filled
				// with internal trap stubs in the function/code sections below, keeping
				// every
				// FUNC_* constant valid.
				// Serve mode keeps the imports: the preview1 bridge
				// (adapter-http-server-p1.wasm, instantiated before this core by
				// WasmServeComponentBuilder) provides them over the wasi:http proxy
				// world (random / clocks / stdout-stderr; graceful stubs for the rest).
				if (!this.noWasi) {
					imports.addImport("wasi_snapshot_preview1", "fd_write", ExternalKind.FUNCTION, TYPE_FD_WRITE)
						.addImport("wasi_snapshot_preview1", "fd_read", ExternalKind.FUNCTION, TYPE_FD_WRITE)
						.addImport("wasi_snapshot_preview1", "path_open", ExternalKind.FUNCTION, TYPE_PATH_OPEN)
						.addImport("wasi_snapshot_preview1", "fd_close", ExternalKind.FUNCTION, TYPE_LOOKUP)
						// random_get(buf, len) -> errno: (i32, i32) -> i32, same shape as
						// _intern. Preview 1 binds the real host function; component mode
						// binds
						// the adapter's wasi:random-backed implementation.
						.addImport("wasi_snapshot_preview1", "random_get", ExternalKind.FUNCTION, TYPE_INTERN)
						// clock_time_get / environ_sizes_get / environ_get for time and
						// getenv.
						// Component mode binds adapter implementations over wasi:clocks /
						// wasi:cli-environment; Preview 1 binds the real host functions.
						.addImport("wasi_snapshot_preview1", "clock_time_get", ExternalKind.FUNCTION,
								TYPE_CLOCK_TIME_GET)
						.addImport("wasi_snapshot_preview1", "environ_sizes_get", ExternalKind.FUNCTION, TYPE_INTERN)
						.addImport("wasi_snapshot_preview1", "environ_get", ExternalKind.FUNCTION, TYPE_INTERN)
						// fd_readdir backs %list-directory. Preview 1 binds the real host
						// function; component mode binds the adapter's implementation
						// over wasi:filesystem's read-directory.
						.addImport("wasi_snapshot_preview1", "fd_readdir", ExternalKind.FUNCTION, TYPE_FD_READDIR)
						// The preopen table, read by _path_dirfd so an ABSOLUTE runtime
						// path resolves against the preopen that actually covers it
						// instead of being handed to fd 3 whole. fd_prestat_get(fd, buf)
						// -> errno is (i32,i32)->i32 like _intern;
						// fd_prestat_dir_name(fd, ptr, len) -> errno is
						// (i32,i32,i32)->i32
						// like _rd_memeq -- no new type entry for either.
						.addImport("wasi_snapshot_preview1", "fd_prestat_get", ExternalKind.FUNCTION, TYPE_INTERN)
						.addImport("wasi_snapshot_preview1", "fd_prestat_dir_name", ExternalKind.FUNCTION,
								TYPE_RD_MEMEQ)
						// fd_filestat_get backs file-length. fd_filestat_get(fd, buf) ->
						// errno is (i32,i32)->i32 like _intern, so no new type entry.
						// Component mode binds the adapter's implementation over
						// wasi:filesystem's descriptor.stat.
						.addImport("wasi_snapshot_preview1", "fd_filestat_get", ExternalKind.FUNCTION, TYPE_INTERN)
						// path_create_directory backs %make-directories.
						// path_create_directory(fd, path_ptr, path_len) -> errno is
						// (i32,i32,i32)->i32 like _rd_memeq, so no new type entry.
						// Component mode binds the adapter's implementation over
						// wasi:filesystem's descriptor.create-directory-at.
						.addImport("wasi_snapshot_preview1", "path_create_directory", ExternalKind.FUNCTION,
								TYPE_RD_MEMEQ)
						// path_unlink_file backs %delete-file: same (i32,i32,i32)->i32
						// shape (TYPE_RD_MEMEQ). Component mode binds the adapter's
						// implementation over wasi:filesystem's
						// descriptor.unlink-file-at.
						.addImport("wasi_snapshot_preview1", "path_unlink_file", ExternalKind.FUNCTION, TYPE_RD_MEMEQ)
						// path_rename backs %rename-file: (i32 x 6) -> i32, the new
						// TYPE_PATH_RENAME. Component mode binds the adapter's
						// implementation over wasi:filesystem's descriptor.rename-at.
						.addImport("wasi_snapshot_preview1", "path_rename", ExternalKind.FUNCTION, TYPE_PATH_RENAME);
				}
				if (this.component && !this.noWasi) {
					// Import the linear memory from the shared canonical-memory module so
					// the lowered WASI imports and this module share one memory. The min
					// page count matches the P1 own-memory declaration
					// ({@link #memoryMinPages}) so a program whose static data / intern
					// pool needs more than the mem module's default six pages tells its
					// component builder to grow that module too -- otherwise
					// instantiation traps on the first data-segment write.
					// A --no-wasi reactor is this module's ONLY writer of linear memory,
					// so it declares and exports its own (the memory section below),
					// exactly like the Preview 1 build.
					final int componentMemMinPages = memoryMinPages(heapBase);
					imports.add(w -> {
						w.write("mem".length(), "mem", "memory".length(), "memory");
						w.write(ExternalKind.MEMORY);
						w.write(0x00); // limits: min only
						w.writeUnsignedLeb128(componentMemMinPages);
					});
				}
			})
			// Function section
			.writeFunction(fnDef -> {
				// No-wasi mode: the fifteen wasi imports were omitted, so define fifteen
				// trap
				// stubs at function indices 0-14 with the SAME type indices the imports
				// used
				// (fd_write, fd_read, path_open, fd_close, random_get, clock_time_get,
				// environ_sizes_get, environ_get, fd_readdir, fd_prestat_get,
				// fd_prestat_dir_name, fd_filestat_get, path_create_directory,
				// path_unlink_file, path_rename). This keeps every FUNC_*
				// constant
				// valid.
				if (this.noWasi) {
					fnDef.addFunction(TYPE_FD_WRITE) // 0: fd_write
						.addFunction(TYPE_FD_WRITE) // 1: fd_read
						.addFunction(TYPE_PATH_OPEN) // 2: path_open
						.addFunction(TYPE_LOOKUP) // 3: fd_close
						.addFunction(TYPE_INTERN) // 4: random_get
						.addFunction(TYPE_CLOCK_TIME_GET) // 5: clock_time_get
						.addFunction(TYPE_INTERN) // 6: environ_sizes_get
						.addFunction(TYPE_INTERN) // 7: environ_get
						.addFunction(TYPE_FD_READDIR) // 8: fd_readdir
						.addFunction(TYPE_INTERN) // 9: fd_prestat_get
						.addFunction(TYPE_RD_MEMEQ) // 10: fd_prestat_dir_name
						.addFunction(TYPE_INTERN) // 11: fd_filestat_get
						.addFunction(TYPE_RD_MEMEQ) // 12: path_create_directory
						.addFunction(TYPE_RD_MEMEQ) // 13: path_unlink_file
						.addFunction(TYPE_PATH_RENAME); // 14: path_rename
				}
				fnDef.addFunction(TYPE_START) // _start
					.addFunction(TYPE_PRINT_I32) // print_i32
					.addFunction(TYPE_WRITE_STR) // _write_str
					.addFunction(TYPE_PRINT_VAL) // _print_val
					.addFunction(TYPE_PRINT_I32) // _print_i32_no_nl
					.addFunction(TYPE_PRINT_F64) // _print_f64_no_nl
					.addFunction(TYPE_DEC_SCALE) // _dec_scale
					.addFunction(TYPE_DEC) // _dec
					.addFunction(TYPE_F64_DEC) // _f64_dec
					.addFunction(TYPE_F32_DEC) // _f32_dec
					.addFunction(TYPE_DEC_FMT) // _dec_fmt
					.addFunction(TYPE_F64_TEXT) // _f64_text
					.addFunction(TYPE_F32_TEXT) // _f32_text
					.addFunction(TYPE_PRINT_F32) // _print_f32_no_nl
					.addFunction(TYPE_CALLABLE_BASE + 1) // _append
					.addFunction(TYPE_CALLABLE_BASE + 0) // _read_line (stream) -> value
					.addFunction(TYPE_PRINT_VAL); // _princ_val
				fnDef.addFunction(TYPE_LOOKUP); // _lookup
				fnDef.addFunction(TYPE_ENV_LOOKUP); // _env_lookup
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _eval (form, env) -> value
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _apply (fn, args) -> value
				fnDef.addFunction(TYPE_CALLABLE_BASE + 2); // _store (place, value, env)
															// -> value
				fnDef.addFunction(TYPE_INTERN); // _intern (off, len) -> canonicalOff
				fnDef.addFunction(TYPE_READ_LINE); // _read_expr () -> value
				fnDef.addFunction(TYPE_READ_LINE); // _read_list () -> value
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _read_str (str) -> value
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _load (path) -> value
				// Rational runtime
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _rat_new (num, den)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _rat_num
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _rat_den
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _rat_add
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _rat_sub
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _rat_mul
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _rat_div
				fnDef.addFunction(TYPE_RAT_CMP); // _rat_cmp
				fnDef.addFunction(TYPE_RAT_CMP); // _rat_cmp_bits
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _rat_trunc
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _rat_floor
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _rat_ceil
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _rat_round
				// String runtime
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _princ_to_str
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _prin1_to_str
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _string_concat
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _string_upcase
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _string_downcase
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _string_capitalize
				fnDef.addFunction(TYPE_CALLABLE_BASE + 2); // _subseq
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _string_eq
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _string_equal
				fnDef.addFunction(TYPE_CALLABLE_BASE + 2); // _string_trim
				// File-stream runtime
				fnDef.addFunction(TYPE_OPEN); // _open
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _close
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _write_line
				// Structural equality runtime
				fnDef.addFunction(TYPE_RAT_CMP); // _equal ((ref null eq), (ref null eq))
													// -> i32
				// getenv runtime
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _getenv ((ref null eq)) ->
															// (ref null eq)
				// Dispatch functions (arities 0-10) plus the spread one, which reuses the
				// arity-1 signature ((funcval, argList) -> value).
				for (int arity = 0; arity <= MAX_CALLABLE_ARITY; arity++) {
					fnDef.addFunction(TYPE_CALLABLE_BASE + arity);
				}
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _invoke_v
				// plist runtime helper (FUNC_PLIST_GET)
				fnDef.addFunction(TYPE_OPEN); // _plist_get ((ref null eq), i32) ->
												// (ref null eq)
				// Hash-table runtime helpers
				fnDef.addFunction(TYPE_RAT_GET); // _hash ((ref null eq)) -> i32
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _ht_entries (header) ->
															// entries (FUNC_HT_ENTRIES)
				// Modulo / remainder runtime helpers
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _rat_rem
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _rat_mod
				// gensym runtime helper
				fnDef.addFunction(TYPE_RAT_NEW); // _gensym (i32, i32) -> (ref null eq)
				// p1-future-await runtime helper
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _p1_future_await
				// binary stream runtime helpers
				fnDef.addFunction(TYPE_CALLABLE_BASE + 2); // _read_byte (stream,
															// eof-error-p, eof-value) ->
															// (ref null eq)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _write_byte (byte, stream)
															// -> (ref null eq)
				// string-stream runtime helpers
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _write_stream_str (str,
															// stream) -> (ref null eq)
				fnDef.addFunction(TYPE_READ_LINE); // _make_str_ostream () -> (ref null
													// eq)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _make_str_istream (str)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _str_stream_contents
															// (stream)
				// symbol runtime API helpers
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _make_symbol (str)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _intern_sym (str)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _boundp (sym)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _symbol_value (sym)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _fboundp (sym)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _fmakunbound (sym)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _set_symbol_function (sym,
															// value)
				// read-char runtime helper
				fnDef.addFunction(TYPE_CALLABLE_BASE + 2); // _read_char (stream,
															// eof-error-p, eof-value) ->
															// (ref null eq)
				// _str_build (off, len) -> (ref null eq): reuses the (i32,i32)->ref shape
				fnDef.addFunction(TYPE_RAT_NEW); // _str_build (FUNC_STR_BUILD)
				fnDef.addFunction(TYPE_RAT_NEW); // _str_lit (FUNC_STR_LIT)
				fnDef.addFunction(TYPE_RAT_NEW); // _str_fresh (FUNC_STR_FRESH)
				fnDef.addFunction(TYPE_STR_TO_MEM); // _str_to_mem (FUNC_STR_TO_MEM)
				fnDef.addFunction(TYPE_WRITE_STR_GC); // _write_str_gc (FUNC_WRITE_STR_GC)
				fnDef.addFunction(TYPE_WRITE_STR_GC); // _sym_esc_gc (FUNC_SYM_ESC_GC)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _charvec_to_str
															// (FUNC_CHARVEC_TO_STR)
				fnDef.addFunction(TYPE_RAT_GET); // _charvec_p (FUNC_CHARVEC_P)
				fnDef.addFunction(TYPE_RAT_GET); // _str_char_count (FUNC_STR_CHAR_COUNT)
				fnDef.addFunction(TYPE_STR_TO_MEM); // _str_char_at (FUNC_STR_CHAR_AT)
				fnDef.addFunction(TYPE_STR_TO_MEM); // _str_char_byte_offset
													// (FUNC_STR_CHAR_BYTE_OFFSET)
				fnDef.addFunction(TYPE_LOOKUP); // _char_upcase (FUNC_CHAR_UPCASE)
				fnDef.addFunction(TYPE_LOOKUP); // _char_downcase (FUNC_CHAR_DOWNCASE)
				fnDef.addFunction(TYPE_LOOKUP); // _char_alnum_p (FUNC_CHAR_ALNUM_P)
				fnDef.addFunction(TYPE_LOOKUP); // _char_canon (FUNC_CHAR_CANON)
				fnDef.addFunction(TYPE_LOOKUP); // _char_alpha_p (FUNC_CHAR_ALPHA_P)
				fnDef.addFunction(TYPE_LOOKUP); // _char_digit (FUNC_CHAR_DIGIT)
				// the reader # dispatch helpers (FUNC_RD_CHARLIT .. FUNC_RD_MEMEQ)
				fnDef.addFunction(TYPE_READ_LINE); // _rd_charlit () -> value
				fnDef.addFunction(TYPE_RD_RADIX); // _rd_radix (radix) -> value
				fnDef.addFunction(TYPE_READ_LINE); // _rd_bits () -> value
				fnDef.addFunction(TYPE_RD_RADIX); // _rd_arrayn (rank) -> value
				fnDef.addFunction(TYPE_RD_RADIX); // _rd_packed (single) -> value
				fnDef.addFunction(TYPE_READ_LINE); // _rd_struct () -> value
				fnDef.addFunction(TYPE_RD_TOKEN); // _rd_token () -> (i32, i32)
				fnDef.addFunction(TYPE_RAT_GET); // _rd_len (v) -> i32
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _rd_level (v) -> value
				fnDef.addFunction(TYPE_RD_DIMS); // _rd_dims (rows, rank) -> dims
				fnDef.addFunction(TYPE_RD_FLAT); // _rd_flat (items, depth, dims, out,
													// idx) -> idx
				fnDef.addFunction(TYPE_RAT_GET); // _rd_infer_rank (rows) -> i32
				fnDef.addFunction(TYPE_RD_MEMEQ); // _rd_memeq (a, b, len) -> i32
				// bignum helpers (FUNC_INT_NEW, FUNC_INT_VAL, FUNC_PRINT_I64_NO_NL)
				fnDef.addFunction(TYPE_INT_NEW); // _int_new (i64) -> (ref null eq)
				fnDef.addFunction(TYPE_INT_VAL); // _int_val ((ref null eq)) -> i64
				fnDef.addFunction(TYPE_RAT_GET); // _u32_val ((ref null eq)) -> i32
				fnDef.addFunction(TYPE_PRINT_I64); // _print_i64_no_nl (i64) -> ()
				// the limb bigint runtime (FUNC_LIMB_OF .. FUNC_BIG_HASH)
				fnDef.addFunction(TYPE_CALLABLE_BASE); // _limb_of
				fnDef.addFunction(TYPE_CALLABLE_BASE); // _limb_new
				fnDef.addFunction(TYPE_STR_TO_MEM); // _limb_get
				fnDef.addFunction(TYPE_BIG_TRIPLE); // _limb_addsub
				fnDef.addFunction(TYPE_CALLABLE_BASE); // _limb_neg
				fnDef.addFunction(TYPE_CALLABLE_BASE); // _limb_copy
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _limb_mul
				fnDef.addFunction(TYPE_RAT_CMP); // _limb_cmp
				fnDef.addFunction(TYPE_BIG_SHIFT); // _limb_shl
				fnDef.addFunction(TYPE_BIG_SHIFT); // _limb_shr
				fnDef.addFunction(TYPE_BIG_TRIPLE); // _limb_divrem_mag
				fnDef.addFunction(TYPE_STR_TO_MEM); // _limb_divmod_small
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _big_add
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _big_sub
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _big_mul
				fnDef.addFunction(TYPE_CALLABLE_BASE); // _big_neg
				fnDef.addFunction(TYPE_BIG_TRIPLE); // _big_divrem
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _big_mod
				fnDef.addFunction(TYPE_RAT_CMP); // _big_cmp
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _big_and
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _big_or
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _big_xor
				fnDef.addFunction(TYPE_CALLABLE_BASE); // _big_not
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _big_ash
				fnDef.addFunction(TYPE_CALLABLE_BASE); // _big_intlen
				fnDef.addFunction(TYPE_RAT_CMP); // _big_logbitp
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _big_gcd
				fnDef.addFunction(TYPE_BIG_GROW); // _big_grow
				fnDef.addFunction(TYPE_BIG_TO_F64); // _big_to_f64
				fnDef.addFunction(TYPE_PRINT_VAL); // _big_print
				fnDef.addFunction(TYPE_PRINT_VAL); // _big_print_mag
				fnDef.addFunction(TYPE_PRINT_I32); // _big_pad9
				fnDef.addFunction(TYPE_RAT_CMP); // _big_eq
				fnDef.addFunction(TYPE_RAT_GET); // _big_hash
				fnDef.addFunction(TYPE_BIG_TRIPLE); // _big_fdiv
				fnDef.addFunction(TYPE_FX_VAL); // _fx_val
				fnDef.addFunction(TYPE_FX_BIN); // _fx_add
				fnDef.addFunction(TYPE_FX_BIN); // _fx_sub
				fnDef.addFunction(TYPE_FX_BIN); // _fx_mul
				fnDef.addFunction(TYPE_FX_BIN); // _fx_ash
				fnDef.addFunction(TYPE_FX_DIV); // _fx_mod
				fnDef.addFunction(TYPE_FX_DIV); // _fx_rem
				fnDef.addFunction(TYPE_IV_SET); // _iv_set
				fnDef.addFunction(TYPE_T_SYM); // _t_sym
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _probe_file
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _fresh_line_stream
				fnDef.addFunction(TYPE_WRITE_STR); // _line_mark (fd, mid)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 2); // _peek_char (stream,
															// eof-error-p, eof-value) ->
															// (ref null eq)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _list_directory
				fnDef.addFunction(TYPE_UB_READ); // _ub_read
				fnDef.addFunction(TYPE_CALLABLE_BASE + 3); // _fixed_dec (value, places,
															// int-digits, plus) -> string
				fnDef.addFunction(TYPE_SHORTEST_DEC); // _shortest_dec (value, places)
				fnDef.addFunction(TYPE_BIG_TO_F64); // _as_f64 (value) -> f64
				fnDef.addFunction(TYPE_BIG_SHIFT); // _arr_get (header, flat) -> value
				fnDef.addFunction(TYPE_ARR_SET); // _arr_set (header, flat, value) ->
													// value
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _seq_len (value) -> length
				fnDef.addFunction(TYPE_OSTREAM_ROOM); // _ostream_room
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _iv_utf8_str (v) -> string
															// (FUNC_IV_UTF8_STR)
				fnDef.addFunction(TYPE_INTERN); // _path_dirfd (ptr, len) -> dirfd
												// (FUNC_PATH_DIRFD)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 3); // _read_packed (seq, stream,
															// start, end) -> value
				fnDef.addFunction(TYPE_CALLABLE_BASE + 3); // _write_packed (seq, stream,
															// start, end) -> value
				fnDef.addFunction(TYPE_READ_LINE); // _argv () -> arg list (FUNC_ARGV)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _equalp_key (key) -> key
															// (FUNC_EQUALP_KEY)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _file_length (stream) ->
															// length (FUNC_FILE_LENGTH)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _file_position (stream) ->
															// position
															// (FUNC_FILE_POSITION)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _file_position_set (stream,
															// position) -> t | nil
															// (FUNC_FILE_POSITION_SET)
				fnDef.addFunction(TYPE_PRINT_VAL); // _type_err_int (FUNC_TYPE_ERR_INT)
				fnDef.addFunction(TYPE_PRINT_VAL); // _type_err_num (FUNC_TYPE_ERR_NUM)
				fnDef.addFunction(TYPE_RAT_CMP); // _str_char_ref (s, boxed i) -> code
													// point (FUNC_STR_CHAR_REF)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _str_to_cv (str) -> cell
															// (FUNC_STR_TO_CV)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 2); // _subseq_str (seq, start,
															// end) -> value
															// (FUNC_SUBSEQ_STR)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _to_mut_str (v) -> value
															// (FUNC_TO_MUT_STR)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _arr_dims (dims) -> buckets
															// (FUNC_ARR_DIMS)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _arr_total (buckets) -> i31
															// (FUNC_ARR_TOTAL)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _arr_fp (fp, buckets) ->
															// i31 | null (FUNC_ARR_FP)
				fnDef.addFunction(TYPE_BIG_SHIFT); // _arr_check_rank (arr, given) -> arr
													// (FUNC_ARR_CHECK_RANK)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _arr_undisplace (header) ->
															// header
															// (FUNC_ARR_UNDISPLACE)
				fnDef.addFunction(TYPE_BIG_TRIPLE); // _f64_fdiv (a, b, mode) -> quotient
													// | null (FUNC_F64_FDIV)
				fnDef.addFunction(TYPE_PRINT_I32); // _fun_name (funcId) -> write name tag
													// (FUNC_FUN_NAME)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _ccomplex (re, im) -> value
															// (FUNC_C_COMPLEX)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _cadd (a, b) -> value
															// (FUNC_C_ADD)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _csub (a, b) -> value
															// (FUNC_C_SUB)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _cmul (a, b) -> value
															// (FUNC_C_MUL)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _cdiv (a, b) -> value
															// (FUNC_C_DIV)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _cneg (a) -> value
															// (FUNC_C_NEG)
				fnDef.addFunction(TYPE_PRINT_VAL); // _type_err_real (culprit) -> ()
													// (FUNC_TYPE_ERR_REAL)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _csignum (a) -> value
				// (FUNC_C_SIGNUM)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _make_directories (path) ->
															// T | nil
				// (FUNC_MAKE_DIRECTORIES)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _delete_file (path) -> T |
															// nil
				// (FUNC_DELETE_FILE)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _rename_file (from, to) -> T
															// | nil
				// (FUNC_RENAME_FILE)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 3); // _read_seq_chars (seq,
															// stream, start, end) ->
															// value (FUNC_READ_SEQ_CHARS)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _car (list) -> value
															// (FUNC_CAR)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _cdr (list) -> value
															// (FUNC_CDR)
				// the fdlibm runtime (FUNC_FD_BASE ..), in Fn ordinal order
				for (WasmFdlibmRuntimeBuilder.Fn fn : WasmFdlibmRuntimeBuilder.Fn.values()) {
					fnDef.addFunction(fdlibmType(fn));
				}
				fnDef.addFunction(TYPE_RAT_GET); // _ihash (key) -> i32 (FUNC_IHASH)
				fnDef.addFunction(TYPE_RAT_CMP); // _eql_tail (a, b) -> i32
													// (FUNC_EQL_TAIL)
				fnDef.addFunction(TYPE_PRINT_VAL); // _type_err_list (culprit) -> ()
													// (FUNC_TYPE_ERR_LIST)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _idx_chk (index, op) ->
															// index (FUNC_IDX_CHK)
				fnDef.addFunction(TYPE_STR_TO_MEM); // _type_err (culprit, kind) -> i32
													// (FUNC_TYPE_ERR)
				fnDef.addFunction(TYPE_BIG_SHIFT); // _tilde (string, mode) -> string
													// (FUNC_TILDE)
				fnDef.addFunction(TYPE_STR_TO_MEM); // _idx_in (subscript, bound) -> i32
													// (FUNC_IDX_IN)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _idx_bound (array,
															// subscript)
															// -> subscript
															// (FUNC_IDX_BOUND)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 2); // _idx_ref (array, subscript,
															// op) -> subscript
															// (FUNC_IDX_REF)
				fnDef.addFunction(TYPE_STR_TO_MEM); // _chr_code (value, op) -> i32
													// (FUNC_CHR_CODE)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _type_err_of (culprit,
															// type) -> value
															// (FUNC_TYPE_ERR_OF)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _fp_hdr (value, op) ->
															// header (FUNC_FP_HDR)
				fnDef.addFunction(TYPE_BIG_TO_F64); // _rat_to_f64 (rational) -> f64
													// (FUNC_RAT_TO_F64)
				fnDef.addFunction(TYPE_START); // _div_zero () -> () (FUNC_DIV_ZERO)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 3); // _subseq_bad (start, end,
															// length, piece) -> value
															// (FUNC_SUBSEQ_BAD)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 2); // _ck_bounds (seq, start,
															// end) -> nil
															// (FUNC_CK_BOUNDS)
				// _rat_add_f64 .. _rat_div_f64 (a, b) -> f64 (FUNC_RAT_ADD_F64 ..)
				for (int i = 0; i < 4; i++) {
					fnDef.addFunction(TYPE_RAT_STEP_F64);
				}
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _rand_big (limit) -> value
															// (FUNC_RAND_BIG)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _file_write_date (path) ->
															// value
															// (FUNC_FILE_WRITE_DATE)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _read_link (path) -> value
															// (FUNC_READ_LINK)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 5); // _str_search (six values) ->
															// value (FUNC_STR_SEARCH)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _str_order (a, b) -> value
															// (FUNC_STR_ORDER)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _str_code (string, index) ->
															// code (FUNC_STR_CODE)
				// the hash-table runtime block (FUNC_HT_BASE ..)
				for (int i = 0; i < WasmHashTableRuntimeBuilder.FUNC_COUNT; i++) {
					fnDef.addFunction(WasmHashTableRuntimeBuilder.typeIndexOf(i));
				}
				fnDef.addFunction(TYPE_READ_LINE); // _host_getcwd () -> value
													// (FUNC_HOST_GETCWD)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _terminal_p (fd) -> value
															// (FUNC_TERMINAL_P)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _sleep_ms (ms) -> value
															// (FUNC_SLEEP_MS)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _file_stat (path, follow)
															// -> value (FUNC_FILE_STAT)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 3); // _file_set_times (path,
															// follow, accessed, modified)
															// -> value
															// (FUNC_FILE_SET_TIMES)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _make_link (target, path)
															// -> value (FUNC_MAKE_LINK)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _make_hard_link (target,
															// path) -> value
															// (FUNC_MAKE_HARD_LINK)
				fnDef.addFunction(TYPE_FD_WRITE); // _fd_read (fd, iov, cnt, nread)
													// -> errno (FUNC_FD_READ_BUFFERED)
				// the bulk primitives (FUNC_BULK_BASE ..)
				for (int i = 0; i < WasmBulkRuntimeBuilder.FUNC_COUNT; i++) {
					fnDef.addFunction(WasmBulkRuntimeBuilder.litInitPart(i) >= 0 ? litInitType
							: WasmBulkRuntimeBuilder.typeIndexOf(i, !this.optimize.prefersSizeOverSpeed()));
				}
				fnDef.addFunction(TYPE_CALLABLE_BASE + 0); // _nthcdr_step (list) -> value
															// (FUNC_NTHCDR_STEP)
				fnDef.addFunction(TYPE_CALLABLE_BASE + 1); // _nthcdr (count, list) ->
															// value (FUNC_NTHCDR)
				fnDef.addFunction(TYPE_DEC_G); // _schub_g (k) -> (g1, g0) (FUNC_DEC_G)
				// vec: SIMD block (--simd only): the three element helpers + twelve
				// kernels
				if (this.simd) {
					for (int i = 0; i < WasmVecSimdRuntimeBuilder.FUNC_COUNT; i++) {
						fnDef.addFunction(WasmVecSimdRuntimeBuilder.typeIndexOf(i));
					}
					// linalg: SIMD block (--simd only): fifteen kernels, right after.
					for (int i = 0; i < WasmLinalgSimdRuntimeBuilder.FUNC_COUNT; i++) {
						fnDef.addFunction(WasmLinalgSimdRuntimeBuilder.typeIndexOf(i));
					}
				}
				// Async future runtime (asyncMode only), right after the --simd block.
				if (this.asyncMode) {
					for (int i = 0; i < WasmFutureRuntimeBuilder.FUNC_COUNT; i++) {
						fnDef.addFunction(WasmFutureRuntimeBuilder.typeIndexOf(i, asyncTypeBase() + 3));
					}
				}
				// The degenerate tier's stream runtime, in the slot the async block would
				// have taken (the two never coexist).
				if (this.usesP1Streams) {
					for (int i = 0; i < WasmP1StreamRuntimeBuilder.FUNC_COUNT; i++) {
						fnDef.addFunction(WasmP1StreamRuntimeBuilder.typeIndexOf(i));
					}
				}
				// The EXTRA per-arity dispatchers, right after the async block, over the
				// callable signatures appended at extraCallableTypeBase().
				for (int i = 0; i < this.extraCallArity; i++) {
					fnDef.addFunction(extraCallableTypeBase() + i);
				}
				// The wrong-argument-count guard, right after them: reuses
				// TYPE_STR_TO_MEM's ((ref null eq), i32) -> i32 signature, so no module
				// gains a type entry for it.
				if (this.emitsArityChk) {
					fnDef.addFunction(TYPE_STR_TO_MEM);
				}
				// The shared report opening, right after it: reuses TYPE_RAT_NEW's
				// (i32, i32) -> (ref null eq) signature.
				if (this.emitsArityMessage) {
					fnDef.addFunction(TYPE_RAT_NEW);
				}
				// The undefined-function throw, right after it, over the arity-0
				// callable signature.
				if (this.emitsUndefinedFunction) {
					fnDef.addFunction(TYPE_CALLABLE_BASE);
				}
				// The unbound-variable throw, right after it: reuses TYPE_WRITE_STR's
				// (i32, i32) -> () signature, the name's (offset, length).
				if (this.emitsUnboundVariable) {
					fnDef.addFunction(TYPE_WRITE_STR);
				}
				// The literal :string staging helper, right after it: reuses
				// TYPE_RD_MEMEQ's (i32, i32, i32) -> i32 signature, so no module gains a
				// type entry for it either.
				if (this.emitsLitStage) {
					fnDef.addFunction(TYPE_RD_MEMEQ);
				}
				// The complex block, right after it, over fixed signatures only.
				if (complexBlock != null) {
					for (WasmComplexBlock.Fn fn : WasmComplexBlock.Fn.values()) {
						fnDef.addFunction(fn.typeIndex);
					}
				}
				// _funcref, right after it, over the appended (i32) -> (ref null
				// eq) signature: the canonical box a computed symbol-function
				// resolution and the eval runtime's registry hit answer through.
				if (this.emitsFuncref) {
					fnDef.addFunction(funcrefTypeIndex);
				}
				// The function cells' block, in functionCellsBase() order.
				this.functionCells.forEachType(fnDef::addFunction);
				// The JSON codec, right after it, over fixed signatures only.
				if (this.emitsJsonCodec) {
					for (int i = 0; i < WasmJsonRuntimeBuilder.FUNC_COUNT; i++) {
						fnDef.addFunction(WasmJsonRuntimeBuilder.typeIndexOf(i));
					}
				}
				// The JSON span scan, right after it.
				if (this.emitsJsonSpan) {
					for (int i = 0; i < WasmJsonSpanRuntimeBuilder.FUNC_COUNT; i++) {
						fnDef.addFunction(WasmJsonSpanRuntimeBuilder.typeIndexOf(i));
					}
				}
				// User defun functions
				for (DefunDecl defun : defuns) {
					fnDef.addFunction(TYPE_CALLABLE_BASE + defun.paramNames.size());
				}
				// Lambda functions
				for (LambdaInfo lambda : lambdaDecls) {
					fnDef.addFunction(TYPE_CALLABLE_BASE + lambda.paramNames.size());
				}
				// Memory-export helpers: __ronto_alloc ((i32)->i32, reuses TYPE_LOOKUP)
				// and
				// _str_from_mem ((i32,i32)->(ref null eq), reuses TYPE_RAT_NEW).
				if (memoryHelpers) {
					fnDef.addFunction(TYPE_LOOKUP);
					fnDef.addFunction(TYPE_RAT_NEW);
					// Host arena API: __ronto_alloc_mark / __ronto_alloc_reset, with the
					// two signatures appended at abiTypeBase.
					if (hostArena) {
						fnDef.addFunction(abiTypeBase);
						fnDef.addFunction(abiTypeBase + 1);
					}
				}
				// The :bytes marshalling helpers: _bytes_from_mem (TYPE_RAT_NEW), then
				// _bytes_copy / _bytes_fill sharing the one appended signature.
				if (bytesFromMem) {
					fnDef.addFunction(TYPE_RAT_NEW);
				}
				if (bytesBoundary) {
					fnDef.addFunction(abiTypeBase + (hostArena ? 2 : 0));
					fnDef.addFunction(abiTypeBase + (hostArena ? 2 : 0));
				}
				// The ended-stream latch: _stream_rename, _stream_latch.
				if (streamLatch != null) {
					fnDef.addFunction(TYPE_INTERN);
					fnDef.addFunction(TYPE_WRITE_STR);
				}
				// The --reentrant park helpers: _park_alloc ((i32)->i32, TYPE_LOOKUP),
				// _park_free ((i32)->(), the arena-reset signature) and _park_str_result
				// (the one appended park signature).
				if (parkHelpers) {
					fnDef.addFunction(TYPE_LOOKUP);
					fnDef.addFunction(abiTypeBase + 1);
					fnDef.addFunction(abiTypeBase + (hostArena ? 2 : 0) + (bytesBoundary ? 1 : 0));
				}
				// The host hooks, which share the (i64)->() signature following them.
				if (seedRandom) {
					fnDef.addFunction(
							abiTypeBase + (hostArena ? 2 : 0) + (bytesBoundary ? 1 : 0) + (parkHelpers ? 1 : 0));
				}
				if (setTime) {
					fnDef.addFunction(
							abiTypeBase + (hostArena ? 2 : 0) + (bytesBoundary ? 1 : 0) + (parkHelpers ? 1 : 0));
				}
				// Export wrapper functions (host-callable), one per
				// (rontolisp:wasm-export ...).
				for (ExportPlan p : exportPlans) {
					fnDef.addFunction(p.typeIndex());
				}
				// Component string-ABI functions: cabi_realloc, the
				// cabi_post_* post-returns, then the retptr shims, matching abiTypeBase.
				if (componentStringAbi) {
					int abiType = abiTypeBase;
					fnDef.addFunction(abiType++);
					for (int k = 0; k < componentPostKinds.size(); k++) {
						fnDef.addFunction(abiType++);
					}
					for (int k = 0; k < retptrShimPlans.size(); k++) {
						fnDef.addFunction(abiType++);
					}
				}
				// Dispatcher pages, LAST: a paged dispatcher's tree of br_table nodes
				// (WasmRuntimeBuilder.buildDispatch). Appended after every other
				// function so no index above moves, and present only for a program
				// whose ladder would not fit in one body.
				for (int pageType : dispatchPageTypes) {
					fnDef.addFunction(pageType);
				}
			})
			// Memory section -- in component mode the memory is imported (above), so this
			// section is empty; a --no-wasi reactor declares its own like Preview 1.
			.writeMemory(memories -> {
				if (!this.component || this.noWasi) {
					memories.addMemory(memoryMinPages(heapBase));
				}
			});
		// Tag section (EH mode only): the one $lisp-cond exception tag, whose payload
		// type reuses TYPE_PRINT_VAL (((ref null eq)) -> ()). Belongs between the memory
		// and global sections. Emitting it at all requires the host to enable the
		// exception-handling proposal, which is why it is gated.
		if (ehMode) {
			mainWriter.writeTagSection(tags -> {
				tags.addTag(TYPE_PRINT_VAL);
				// The block-exit tag (index 1), only when a cross-lambda return-from is
				// lowered or catch/throw is used -- so a handler-case-only program keeps
				// exactly one tag and stays byte-identical.
				if (blockExitTag) {
					tags.addTag(TYPE_PRINT_VAL);
				}
			});
		}
		mainWriter
			// Global section: the eval top-level variable environment (GLOBAL_ENV) and
			// the Lisp-2 function namespace (GLOBAL_FENV), both (mut (ref null eq)) =
			// null
			.writeGlobal(gs -> {
				gs.add(g -> {
					g.writeRefType(true, Type.EQ);
					g.write(am.ik.wasm.Mutability.VAR.code());
					g.write(Instruction.REF_NULL);
					g.writeHeapType(Type.EQ);
					g.write(Instruction.END);
				}).add(g -> {
					g.writeRefType(true, Type.EQ);
					g.write(am.ik.wasm.Mutability.VAR.code());
					g.write(Instruction.REF_NULL);
					g.writeHeapType(Type.EQ);
					g.write(Instruction.END);
				});
				// One (mut (ref null eq)) = null per top-level global variable (indices
				// 2+).
				for (int i = 0; i < globalCount; i++) {
					gs.add(g -> {
						g.writeRefType(true, Type.EQ);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.REF_NULL);
						g.writeHeapType(Type.EQ);
						g.write(Instruction.END);
					});
				}
				// EH mode: the handler-depth counter, a (mut i32) = 0 at
				// ehDepthGlobalIndex (after every user global).
				if (ehMode) {
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
				}
				// asyncMode: the scheduler registry, a (mut (ref null eq)) = null, the
				// CURRENT task's waitable-set handle, a (mut i32) = 0 (created lazily),
				// the read-buffer free list, a (mut (ref null eq)) = null, then the
				// callback-task runtime's three: the CURRENT task record and the
				// task-record list (both (mut (ref null eq)) = null) and the task-id
				// counter, a (mut i32) = 0, and last the next-turn list, a (mut (ref null
				// eq)) = null.
				if (this.asyncMode) {
					gs.add(g -> {
						g.writeRefType(true, Type.EQ);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.REF_NULL);
						g.writeHeapType(Type.EQ);
						g.write(Instruction.END);
					});
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
					gs.add(g -> {
						g.writeRefType(true, Type.EQ);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.REF_NULL);
						g.writeHeapType(Type.EQ);
						g.write(Instruction.END);
					});
					gs.add(g -> {
						g.writeRefType(true, Type.EQ);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.REF_NULL);
						g.writeHeapType(Type.EQ);
						g.write(Instruction.END);
					});
					gs.add(g -> {
						g.writeRefType(true, Type.EQ);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.REF_NULL);
						g.writeHeapType(Type.EQ);
						g.write(Instruction.END);
					});
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
					gs.add(g -> {
						g.writeRefType(true, Type.EQ);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.REF_NULL);
						g.writeHeapType(Type.EQ);
						g.write(Instruction.END);
					});
				}
				// Serve mode and a reactor: the init-once flag at initOnceGlobalIndex, a
				// (mut i32) = 0. The handle wrapper (every export wrapper of a reactor)
				// runs the top level (_start) under it in the first call, since neither
				// component lifts `run`.
				if (initOnceGlobalIndex >= 0) {
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
				}
				// The re-entry guard flag at reentryGuardGlobalIndex, a (mut i32) = 0:
				// set by every export wrapper on entry, cleared on return. A second
				// entry while a call is parked on a suspending host import traps at
				// the boundary instead of interleaving over the bump allocator and
				// the shallow special bindings.
				if (reentryGuardGlobalIndex >= 0) {
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
				}
				// --reentrant: the CURRENT task record at reentrantTaskGlobalIndex, a
				// (mut (ref null eq)) = null -- the per-call dynamic-variable store
				// (WasmDynVars), set by _start for the load path and by every export
				// wrapper on entry, saved/restored around the suspending host calls.
				if (reentrantTaskGlobalIndex >= 0) {
					gs.add(g -> {
						g.writeRefType(true, Type.EQ);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.REF_NULL);
						g.writeHeapType(Type.EQ);
						g.write(Instruction.END);
					});
				}
				// The cached symbol t at tSymGlobalIndex, a (mut (ref null eq)) = null,
				// built lazily by _t_sym; then the raw-local sentinel at
				// rawSentinelGlobalIndex, an immutable (ref null eq) initialized by the
				// constant expression (struct.new TYPE_CELL (ref.null eq)) -- a private
				// instance nothing else can hold. Always last, so every other index is
				// stable.
				gs.add(g -> {
					g.writeRefType(true, Type.EQ);
					g.write(am.ik.wasm.Mutability.VAR.code());
					g.write(Instruction.REF_NULL);
					g.writeHeapType(Type.EQ);
					g.write(Instruction.END);
				});
				gs.add(g -> {
					g.writeRefType(true, Type.EQ);
					g.write(am.ik.wasm.Mutability.CONST.code());
					g.write(Instruction.REF_NULL);
					g.writeHeapType(Type.EQ);
					WasmEmitHelper.emitNewCell(g, this.identitySlots);
					g.write(Instruction.END);
				});
				// The _hash recursion depth at hashDepthGlobalIndex, a (mut i32) = 0:
				// incremented on entry and restored on exit, so the cap is by DEPTH and
				// two equal keys still fold identically.
				if (hashDepthGlobalIndex >= 0) {
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
				}
				// The _hash work budget at hashGasGlobalIndex, a (mut i32) whose initial
				// value never matters: the outermost entry (depth == 0) refills it before
				// it is read, which is what keeps a key's hash a function of that key
				// alone.
				if (hashGasGlobalIndex >= 0) {
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
				}
				// The _equalp_key recursion depth at equalpDepthGlobalIndex, the same
				// (mut i32) = 0 counter for the same depth cap, present only for a
				// program that folds a key.
				if (equalpDepthGlobalIndex >= 0) {
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
				}
				// The _equalp_key work budget at equalpGasGlobalIndex, refilled by the
				// outermost entry exactly like the hash's, so its initial value never
				// matters.
				if (equalpGasGlobalIndex >= 0) {
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
				}
				// The instance fold's marker at equalpMarkerGlobalIndex, a
				// (mut (ref null eq)) = null the fold fills on first use.
				if (equalpMarkerGlobalIndex >= 0) {
					gs.add(g -> {
						g.writeRefType(true, Type.EQ);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.REF_NULL);
						g.writeHeapType(Type.EQ);
						g.write(Instruction.END);
					});
				}
				// The identity-hash sequence at identityHashSeqGlobalIndex, a (mut i32)
				// = 0 that _ihash advances before mixing, so the first hash it hands out
				// is fmix32(1) and never the unassigned 0. Present exactly when objects
				// of the module carry the slot (identitySlots).
				if (identityHashSeqGlobalIndex >= 0) {
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
				}
				// The renderers' shared cycle guard at renderPathGlobalIndex (the
				// rendering path, a (mut (ref null eq)) = null lazily allocated by the
				// print branch) and renderDepthGlobalIndex (its depth, a (mut i32) =
				// 0). Unconditional: the guarded cons arm is in every module.
				gs.add(g -> {
					g.writeRefType(true, Type.EQ);
					g.write(am.ik.wasm.Mutability.VAR.code());
					g.write(Instruction.REF_NULL);
					g.writeHeapType(Type.EQ);
					g.write(Instruction.END);
				});
				gs.add(g -> {
					g.write(Type.I32);
					g.write(am.ik.wasm.Mutability.VAR.code());
					g.write(Instruction.I32_CONST);
					g.writeSignedLeb128(0);
					g.write(Instruction.END);
				});
				// The operator register at operandOpGlobalIndex, a (mut i32) = 0.
				if (operandOpGlobalIndex >= 0) {
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
				}
				// The ended-stream latch at streamEndedGlobalIndex, a (mut (ref null eq))
				// = null (the empty list), present only when a stream.read or a
				// stream.write is bound.
				if (streamEndedGlobalIndex >= 0) {
					gs.add(g -> {
						g.writeRefType(true, Type.EQ);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.REF_NULL);
						g.writeHeapType(Type.EQ);
						g.write(Instruction.END);
					});
				}
				for (int i = 0; i < streamWriters.size(); i++) {
					gs.add(g -> WasmStreamWriteBuilder.addList(g, streamWritesTypeIndex()));
				}
				// The count of the answers pending at answersPendingGlobalIndex, a
				// (mut i32) = 0.
				if (answersPendingGlobalIndex >= 0) {
					gs.add(g -> {
						g.write(Type.I32);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.I32_CONST);
						g.writeSignedLeb128(0);
						g.write(Instruction.END);
					});
				}
				// One (mut (ref null eq)) = null per function-namespace cell
				// (WasmFunctionCells), each published when the program makes the name's
				// binding.
				for (int i = 0; i < functionCellGlobalCount; i++) {
					boolean array = numbersCells && i == functionCellGlobalCount - 1;
					gs.add(g -> {
						if (array) {
							g.writeRefType(true, TYPE_HASH_BUCKETS);
						}
						else {
							g.writeRefType(true, Type.EQ);
						}
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.REF_NULL);
						if (array) {
							g.writeHeapType(TYPE_HASH_BUCKETS);
						}
						else {
							g.writeHeapType(Type.EQ);
						}
						g.write(Instruction.END);
					});
				}
				// One (mut (ref null eq)) = null per quoted aggregate datum
				// (.kb/quoted-data.md), filled lazily by its quote site's first
				// evaluation (WasmQuoteCompiler.compile) -- and per canonical
				// function-value box of a module without _funcref, filled lazily by
				// its first (function name) site
				// (WasmQuoteCompiler.compileSharedFunctionBox), or the one box table
				// of a module with it, each keyed by a token no quoted datum can be.
				// Discovered during body compilation -- the table just after, before
				// this section is written -- hence appended after every fixed-index
				// global.
				for (int i = 0; i < quoteGlobals.count(); i++) {
					gs.add(g -> {
						g.writeRefType(true, Type.EQ);
						g.write(am.ik.wasm.Mutability.VAR.code());
						g.write(Instruction.REF_NULL);
						g.writeHeapType(Type.EQ);
						g.write(Instruction.END);
					});
				}
			})
			// Export section -- component mode exports `run` (the i32-returning _start)
			// for the lifted wasi:cli/run entry; the memory is imported, not exported.
			// Whatever the component wrap does not alias stays unexported: an export is
			// a shaker root
			.writeExport(exports -> {
				if (this.component && this.noWasi) {
					// A --no-wasi REACTOR component: no `run` (the top level is the core
					// start section, run by the engine at instantiation, after the data
					// segments install) and no `_initialize` (nothing would call it). The
					// component wrap aliases `memory` (the canonical string options name
					// it) and lifts each wasm-export wrapper -- a :string/:s-expr-
					// returning one through its retptr shim -- plus the canonical string
					// ABI helpers, exactly like the base component below.
					exports.addExport("memory", ExternalKind.MEMORY, 0);
					for (ExportPlan p : exportPlans) {
						int shim = retptrShimPlans.indexOf(p);
						exports.addExport(WasmExportCompiler.componentCoreName(p.decl()), ExternalKind.FUNCTION,
								shim >= 0 ? retptrShimFuncBase + shim : p.funcIndex());
					}
					if (componentStringAbi) {
						exports.addExport(WasmExportCompiler.CABI_REALLOC, ExternalKind.FUNCTION, cabiReallocFuncIndex);
						int k = 0;
						for (String kind : componentPostKinds.keySet()) {
							exports.addExport(WasmExportCompiler.cabiPostExportName(kind), ExternalKind.FUNCTION,
									cabiPostFuncBase + k++);
						}
					}
				}
				else if (this.component) {
					// (a served program's first request runs the top level)
					if (!this.serve) {
						exports.addExport("run", ExternalKind.FUNCTION, FUNC_START);
					}
					// The REAL callback of a callback-lifted export (serve's handle):
					// the component builder aliases it as the `callback` canonical
					// option, and the host invokes it with each event of the waiting
					// task's waitable-set.
					if (cbMode) {
						exports.addExport("async_cb", ExternalKind.FUNCTION,
								asyncFuncBase() + WasmFutureRuntimeBuilder.OFF_ASYNC_CB);
					}
					// Core-export each (rontolisp:wasm-export ...) wrapper: the component
					// wrapper aliases it and lifts it into a host-callable
					// component-model export (in serve mode the one `handle`). A
					// :string/:s-expr-returning export is exported as its retptr shim
					// (the two-value wrapper stays reachable through the shim's call but
					// is not itself an export).
					for (ExportPlan p : exportPlans) {
						int shim = retptrShimPlans.indexOf(p);
						exports.addExport(
								this.serve ? p.decl().exportName() : WasmExportCompiler.componentCoreName(p.decl()),
								ExternalKind.FUNCTION, shim >= 0 ? retptrShimFuncBase + shim : p.funcIndex());
					}
					// The canonical string ABI helpers the component wrap aliases.
					if (componentStringAbi) {
						exports.addExport(WasmExportCompiler.CABI_REALLOC, ExternalKind.FUNCTION, cabiReallocFuncIndex);
						int k = 0;
						for (String kind : componentPostKinds.keySet()) {
							exports.addExport(WasmExportCompiler.cabiPostExportName(kind), ExternalKind.FUNCTION,
									cabiPostFuncBase + k++);
						}
					}
				}
				else {
					// A no-wasi module is a reactor/library, not a WASI command, so name
					// its
					// top-level init entry `_initialize` (the reactor ABI convention: a
					// host
					// runs it once after instantiation) rather than `_start` (the command
					// entrypoint a no-WASI host never calls). Either way it runs the
					// program's
					// top-level initializers (defvar/defparameter/setq globals an export
					// reads)
					// and seeds the heap pointer, and stays a tree-shaker root.
					String initExport = this.noWasi ? "_initialize" : "_start";
					exports.addExport("memory", ExternalKind.MEMORY, 0)
						.addExport(initExport, ExternalKind.FUNCTION, FUNC_START);
					// The host-facing bump allocator, when any memory-typed export is
					// present (a host calls it to reserve a scratch buffer for
					// string/sexpr inputs) or an import returns a :string the host must
					// write into linear memory.
					if (memoryHelpers) {
						exports.addExport("__ronto_alloc", ExternalKind.FUNCTION, allocFuncIndex);
						// The host arena API: snapshot the bump-heap top before the host
						// allocates its input buffer, pop back to it after the call. The
						// engine reclaims the Lisp side; this reclaims the linear-memory
						// buffer at the boundary, which it cannot see.
						exports.addExport("__ronto_alloc_mark", ExternalKind.FUNCTION, allocMarkFuncIndex);
						exports.addExport("__ronto_alloc_reset", ExternalKind.FUNCTION, allocResetFuncIndex);
					}
					// --reentrant: the park-block allocator, for host staging that must
					// stay valid while a call is parked (a receive buffer handed into an
					// export, a :string import result) -- the arena bracket cannot cover
					// those, its pops being what overlapped calls interleave.
					if (parkHelpers) {
						exports.addExport("__ronto_park_alloc", ExternalKind.FUNCTION, parkAllocFuncIndex);
						exports.addExport("__ronto_park_free", ExternalKind.FUNCTION, parkFreeFuncIndex);
					}
					// The host's seed hook: a --no-wasi module's `random` runs on its
					// own generator, whose start state is a constant unless a host
					// replaces it here. An EXPORT, not an import: an import would cost
					// the module its instantiate-with-nothing contract.
					if (seedRandom) {
						exports.addExport(HostGlueEmitter.SEED_RANDOM_EXPORT, ExternalKind.FUNCTION,
								seedRandomFuncIndex);
					}
					// The host's clock hook, the same move for the one service a module
					// with no imports cannot answer on its own: the host writes the time
					// it really knows (nanoseconds since the Unix epoch) and the clock
					// built-ins report it. Until it is called they signal, because a
					// zero cell names 1970 rather than reporting "no time".
					if (setTime) {
						exports.addExport(HostGlueEmitter.SET_TIME_EXPORT, ExternalKind.FUNCTION, setTimeFuncIndex);
					}
					// Host-callable Lisp functions requested via (rontolisp:wasm-export
					// ...), each under its :as alias (default: the Lisp name).
					for (ExportPlan p : exportPlans) {
						exports.addExport(p.decl().exportName(), ExternalKind.FUNCTION, p.funcIndex());
					}
				}
			});
		// Start section (--no-wasi reactor component only): the engine runs the
		// top-level init at instantiation, after the data segments install -- so a
		// top-level (defparameter ...) is readable from the very first export call,
		// which the host-driven `run` export could never guarantee. The tree shaker
		// treats it as a root and renumbers it like any function reference.
		// A module with a literal inside a function starts with _lit_init, which builds
		// each one into its global before any export can be called; the reactor's top
		// level then runs behind them, called by it.
		if (literalGlobals) {
			mainWriter.writeStartSection(FUNC_BULK_BASE + WasmBulkRuntimeBuilder.LIT_INIT);
		}
		else if (this.component && this.noWasi) {
			mainWriter.writeStartSection(FUNC_START);
		}
		mainWriter
			// Code section
			.writeCode(code -> {
				// Every call is compiled by now, or the global section just written would
				// have no slot for it.
				final int lineStartTable = quoteGlobals.lineStartTableIfAsked();
				// No-wasi mode: bodies for the fifteen stubs at indices 0-14. TWO are
				// `unreachable; end` (no locals) -- fd_read and clock_time_get;
				// unreachable is stack-polymorphic so one shape satisfies every WASI
				// signature, and calling one traps.
				// The other ten ANSWER, each for its own reason (see the builders):
				// fd_write is a SINK, so writing to stdout/stderr on a reactor discards
				// the bytes instead of killing the instance; random_get is a
				// self-contained SplitMix64 generator over a linear-memory state cell
				// (which nothing calls here any more -- `random` inlines the same step
				// at the draw site, .kb/random.md -- so the shaker drops it unless
				// --host-random makes it the seeding forwarder);
				// the two environ functions report an EMPTY environment; and the seven
				// filesystem slots report an errno, which the _open / _probe_file /
				// _list_directory / _file_length / _load / _make_directories /
				// _delete_file / _rename_file runtimes already turn into
				// nil. EBADF on
				// fd_prestat_get is what ends _path_dirfd's preopen walk at the FIRST
				// fd, so a reactor answers "no preopen covers this path" instead of
				// looping.
				// The line the last two keep trapping over: a stub may discard output,
				// draw a pseudo-random number, or report a state the module really is
				// in (no environment, no files) -- but it may not invent INPUT, and it
				// may not name a time that is not the time. clock_time_get is a
				// BACKSTOP rather than the clock now: the three clock built-ins read
				// the host-set HOST_TIME_ADDR cell directly (WasmTimeCompiler), so
				// nothing reaches this slot unless a future path calls it without
				// going through them.
				// --host-random opts ONE slot out of all this: random_get stops being a
				// stub and forwards to a host import, which is the only way an answer
				// here can be the host's rather than a fact about the module. That is
				// what %random-byte spends per byte and what seeds `random`'s generator
				// once per instance. --host-output does the same for fd_write.
				if (this.noWasi) {
					for (int i = 0; i < IMPORT_FUNC_COUNT; i++) {
						code.addFunction(switch (i) {
							case FUNC_FD_WRITE -> this.hostOutput
									? WasmIoRuntimeBuilder.buildNoWasiHostForwardBody(4,
											WasmImportCompiler.PLACEHOLDER_FUNC_BASE + hostOutputOrdinal)
									: WasmIoRuntimeBuilder.buildNoWasiFdWriteSinkBody();
							case FUNC_RANDOM_GET -> this.hostRandom
									? WasmIoRuntimeBuilder.buildNoWasiHostForwardBody(2,
											WasmImportCompiler.PLACEHOLDER_FUNC_BASE + hostRandomOrdinal)
									: WasmIoRuntimeBuilder.buildNoWasiRandomGetBody();
							case FUNC_ENVIRON_SIZES_GET -> WasmIoRuntimeBuilder.buildNoWasiEnvironSizesGetBody();
							case FUNC_ENVIRON_GET -> WasmIoRuntimeBuilder.buildNoWasiErrnoBody(0);
							case FUNC_PATH_OPEN, FUNC_PATH_CREATE_DIRECTORY, FUNC_PATH_UNLINK_FILE, FUNC_PATH_RENAME ->
								WasmIoRuntimeBuilder.buildNoWasiErrnoBody(WasmIoRuntimeBuilder.ERRNO_NOENT);
							case FUNC_FD_CLOSE, FUNC_FD_READDIR, FUNC_FD_PRESTAT_GET, FUNC_FD_PRESTAT_DIR_NAME,
									FUNC_FD_FILESTAT_GET ->
								WasmIoRuntimeBuilder.buildNoWasiErrnoBody(WasmIoRuntimeBuilder.ERRNO_BADF);
							default -> new byte[] { 0x00, 0x00, 0x0b };
						});
					}
				}
				// The two digit printers: the window at the size levels, the table at the
				// rest (.kb/format.md). Slots FUNC_DEC_SCALE / FUNC_DEC hold _dec_scale
				// and
				// _dec or _schub_umulhi and _schub_rop; FUNC_DEC_G (at the end of the
				// fixed
				// block) holds _schub_g or an unreachable body.
				byte[] scaleOrUmulhiBody = windowPrinter
						? WasmSchubfachRuntimeBuilder.buildScaleBody(floatWindowBase, true, false)
						: WasmSchubfachRuntimeBuilder.buildSchubUmulhiBody();
				byte[] decOrRopBody = windowPrinter ? WasmSchubfachRuntimeBuilder.buildDecBody(FUNC_DEC_SCALE)
						: WasmSchubfachRuntimeBuilder.buildSchubRopBody(FUNC_DEC_SCALE);
				byte[] f64DecBody = windowPrinter ? WasmSchubfachRuntimeBuilder.buildF64DecBody(FUNC_DEC)
						: WasmSchubfachRuntimeBuilder.buildTableF64DecBody(FUNC_DEC_G, FUNC_DEC);
				byte[] f32DecBody = windowPrinter ? WasmSchubfachRuntimeBuilder.buildF32DecBody(FUNC_DEC)
						: WasmSchubfachRuntimeBuilder.buildTableF32DecBody(FUNC_DEC_G, FUNC_DEC_SCALE);
				code.addFunction(finalStartBytes)
					.addFunction(printI32Body)
					.addFunction(writeStrBody)
					.addFunction(printValBody)
					.addFunction(printI32NoNlBody)
					.addFunction(WasmSchubfachRuntimeBuilder.buildPrintBody(false, FUNC_F64_DEC, FUNC_DEC_FMT,
							FUNC_WRITE_STR, FLOAT_TEXT_END))
					.addFunction(scaleOrUmulhiBody)
					.addFunction(decOrRopBody)
					.addFunction(f64DecBody)
					.addFunction(f32DecBody)
					.addFunction(WasmSchubfachRuntimeBuilder.buildDecFmtBody(FLOAT_TEXT_END))
					.addFunction(WasmSchubfachRuntimeBuilder.buildTextBody(false, FUNC_F64_DEC, FUNC_DEC_FMT,
							FUNC_STR_FRESH, FLOAT_TEXT_END))
					.addFunction(WasmSchubfachRuntimeBuilder.buildTextBody(true, FUNC_F32_DEC, FUNC_DEC_FMT,
							FUNC_STR_FRESH, FLOAT_TEXT_END))
					.addFunction(WasmSchubfachRuntimeBuilder.buildPrintBody(true, FUNC_F32_DEC, FUNC_DEC_FMT,
							FUNC_WRITE_STR, FLOAT_TEXT_END))
					.addFunction(appendBody)
					.addFunction(readLineBody)
					.addFunction(princValBody)
					.addFunction(emittedNames.lookupBody())
					.addFunction(envLookupBody)
					.addFunction(evalBody)
					.addFunction(applyBody)
					.addFunction(storeBody)
					.addFunction(internBody)
					.addFunction(readExprBody)
					.addFunction(readListBody)
					.addFunction(readStrBody)
					.addFunction(loadBody)
					.addFunction(WasmRatioRuntimeBuilder.buildRatNewBody(!this.optimize.prefersSizeOverSpeed(),
							divZeroLanding))
					.addFunction(WasmRatioRuntimeBuilder.buildRatNumBody())
					.addFunction(WasmRatioRuntimeBuilder.buildRatDenBody())
					.addFunction(WasmRatioRuntimeBuilder.buildRatBinaryBody(Instruction.I32_ADD, Instruction.F64_ADD,
							this.complexCapable ? FUNC_C_ADD : -1))
					.addFunction(WasmRatioRuntimeBuilder.buildRatBinaryBody(Instruction.I32_SUB, Instruction.F64_SUB,
							this.complexCapable ? FUNC_C_SUB : -1))
					.addFunction(WasmRatioRuntimeBuilder.buildRatBinaryBody(Instruction.I32_MUL, Instruction.F64_MUL,
							this.complexCapable ? FUNC_C_MUL : -1))
					.addFunction(WasmRatioRuntimeBuilder.buildRatDivBody(this.complexCapable ? FUNC_C_DIV : -1))
					.addFunction(WasmRatioRuntimeBuilder.buildRatCmpBody())
					.addFunction(WasmRatioRuntimeBuilder.buildRatCmpBitsBody())
					.addFunction(WasmRatioRuntimeBuilder.buildRatRoundingBody(0))
					.addFunction(WasmRatioRuntimeBuilder.buildRatRoundingBody(1))
					.addFunction(WasmRatioRuntimeBuilder.buildRatRoundingBody(2))
					.addFunction(WasmRatioRuntimeBuilder.buildRatRoundingBody(3))
					.addFunction(WasmRuntimeBuilder.buildToStringBody(FUNC_PRINC_VAL, 1))
					.addFunction(printsPayloads ? WasmRuntimeBuilder.buildToStringBody(FUNC_PRINT_VAL, 1)
							: WasmRuntimeBuilder.buildPrin1AsPrincBody())
					.addFunction(WasmStringRuntimeBuilder.buildStringConcatBody(this.charvecPossible, this.pairsJoined))
					.addFunction(WasmStringRuntimeBuilder.buildCaseConvertBody(true))
					.addFunction(WasmStringRuntimeBuilder.buildCaseConvertBody(false))
					.addFunction(WasmStringRuntimeBuilder.buildCapitalizeBody())
					.addFunction(
							WasmStringRuntimeBuilder.buildSubseqBody(this.identitySlots, ehMode, subseqBoundsForLength))
					.addFunction(WasmStringRuntimeBuilder.buildStringEqBody(false))
					.addFunction(WasmStringRuntimeBuilder.buildStringEqBody(true))
					.addFunction(WasmStringRuntimeBuilder.buildTrimBody())
					.addFunction(WasmIoRuntimeBuilder.buildOpenBody(usesBidirectionalOpen))
					.addFunction(WasmIoRuntimeBuilder.buildCloseBody(stringTable, lineStartTable >= 0))
					.addFunction(WasmIoRuntimeBuilder.buildWriteLineBody(stringTable, this.charvecPossible,
							lineStartTable >= 0))
					.addFunction(WasmRuntimeBuilder.buildEqualBody(this.usesInstances ? instanceTypeBase() : -1,
							this.addressKeyedLayout, this.layoutFormat, this.charvecPossible, this.bitVectorsPossible))
					.addFunction(this.noWasi ? WasmHostStrings.buildStub()
							: WasmGetenvRuntimeBuilder.build(usesHostEnviron, this.identitySlots));
				// Dispatch function bodies
				for (byte[] body : dispatchBodies) {
					code.addFunction(body);
				}
				// plist runtime helper body (FUNC_PLIST_GET)
				code.addFunction(WasmPlistRuntimeBuilder.buildPlistGet());
				// Hash-table runtime helper bodies (FUNC_HASH, FUNC_HT_ENTRIES). A module
				// that asks something of a table and makes none has no key to place.
				boolean holdsTables = hashTableMade[0] || this.emitsJsonCodec;
				code.addFunction(WasmRuntimeBuilder.buildHashBody(this.usesInstances ? instanceTypeBase() : -1,
						this.addressKeyedLayout, this.layoutFormat, holdsTables ? hashDepthGlobalIndex : -1,
						holdsTables ? hashGasGlobalIndex : -1, this.charvecPossible, this.identitySlots,
						!this.optimize.prefersSizeOverSpeed(), this.bitVectorsPossible, stringHashCompiled[0]));
				code.addFunction(WasmHashTableRuntimeBuilder
					.buildEntries(this.usesEqualpHashTables || this.identitySlots.tables()));
				// Modulo / remainder runtime helper bodies (FUNC_RAT_REM, FUNC_RAT_MOD)
				code.addFunction(
						WasmRatioRuntimeBuilder.buildRatRemBody(false, nonFiniteRemainderMessage, this.identitySlots));
				code.addFunction(
						WasmRatioRuntimeBuilder.buildRatRemBody(true, nonFiniteRemainderMessage, this.identitySlots));
				// gensym runtime helper body (FUNC_GENSYM)
				code.addFunction(WasmGensymRuntimeBuilder.build());
				// p1-future-await runtime helper body (FUNC_P1_FUTURE_AWAIT)
				code.addFunction(WasmP1FutureRuntimeBuilder.buildAwait(this.usesDeferredFutures, this.usesFailedFutures,
						uncaughtLocations != null ? uncaughtLocations.reawaitFuncIndex() : -1,
						globalIndices.getOrDefault(LispNames.MV_SPILL, -1)));
				// binary stream runtime helper bodies (FUNC_READ_BYTE, FUNC_WRITE_BYTE)
				code.addFunction(WasmIoRuntimeBuilder.buildReadByteBody());
				code.addFunction(WasmIoRuntimeBuilder.buildWriteByteBody());
				// string-stream runtime helper bodies (FUNC_WRITE_STREAM_STR,
				// FUNC_MAKE_STR_OSTREAM, FUNC_MAKE_STR_ISTREAM, FUNC_STR_STREAM_CONTENTS)
				code.addFunction(WasmStringStreamRuntimeBuilder.buildWriteStreamStrBody(this.charvecPossible,
						lineStartTable >= 0));
				code.addFunction(WasmStringStreamRuntimeBuilder.buildMakeOutputStreamBody());
				code.addFunction(WasmStringStreamRuntimeBuilder.buildMakeInputStreamBody());
				code.addFunction(WasmStringStreamRuntimeBuilder.buildContentsBody());
				// symbol-API helper bodies (FUNC_MAKE_SYMBOL .. FUNC_FMAKUNBOUND)
				code.addFunction(makeSymbolBody);
				code.addFunction(internSymBody);
				code.addFunction(boundpBody);
				code.addFunction(symbolValueBody);
				code.addFunction(fboundpBody);
				code.addFunction(fmakunboundBody);
				code.addFunction(setSymbolFunctionBody);
				// read-char runtime helper body (FUNC_READ_CHAR)
				code.addFunction(WasmIoRuntimeBuilder.buildReadCharBody());
				// _str_build helper body (FUNC_STR_BUILD): linear[off..off+len) -> a
				// TYPE_STRING backed by a $str_bytes GC array.
				code.addFunction(WasmStringRuntimeBuilder.buildStrBuildBody());
				// _str_lit (FUNC_STR_LIT): a literal built and counted, for _lit_init.
				code.addFunction(strLitBody);
				// _str_fresh (FUNC_STR_FRESH): like _str_build but id = --STRING_ID_CTR.
				code.addFunction(WasmStringRuntimeBuilder.buildStrFreshBody());
				// _str_to_mem (FUNC_STR_TO_MEM): copy a string's GC array into
				// linear[ptr..).
				code.addFunction(WasmStringRuntimeBuilder.buildStrToMemBody(this.charvecPossible,
						!this.optimize.prefersSizeOverSpeed()));
				// _write_str_gc (FUNC_WRITE_STR_GC): print a string value from its GC
				// array.
				code.addFunction(WasmStringRuntimeBuilder.buildWriteStrGcBody());
				// _sym_esc_gc (FUNC_SYM_ESC_GC): the |...|-escaping half of
				// *print-escape* = t for a bare symbol name.
				code.addFunction(WasmStringRuntimeBuilder.buildSymEscGcBody(stringTable.holdsFramedClUserName(),
						this.layoutBarredKeys, qualifierAnswers));
				// _charvec_to_str (FUNC_CHARVEC_TO_STR): normalize a mutable character
				// vector into the equivalent runtime string.
				code.addFunction(WasmStringRuntimeBuilder.buildCharvecToStrBody(this.pairsJoined));
				// _charvec_p (FUNC_CHARVEC_P): the shape half of the above -- is this
				// value a mutable character vector? -- in constant time.
				code.addFunction(WasmStringRuntimeBuilder.buildCharvecPBody(!this.optimize.prefersSizeOverSpeed()));
				// _str_char_count (FUNC_STR_CHAR_COUNT): count Unicode characters in a
				// UTF-8-encoded string.
				code.addFunction(WasmStringRuntimeBuilder.buildStrCharCountBody());
				// _str_char_at (FUNC_STR_CHAR_AT): the i-th character's code point in a
				// UTF-8-encoded string.
				code.addFunction(WasmStringRuntimeBuilder.buildStrCharAtBody(ehMode));
				// _str_char_byte_offset (FUNC_STR_CHAR_BYTE_OFFSET): the byte offset of
				// the i-th character in a UTF-8-encoded string.
				code.addFunction(WasmStringRuntimeBuilder.buildStrCharByteOffsetBody());
				// _char_upcase (FUNC_CHAR_UPCASE): full-Unicode case fold backed by
				// Character.toUpperCase(int); binary-searches the compressed range table
				// baked into the static data at upperFoldOffset.
				code.addFunction(charUpcaseBody);
				// _char_downcase (FUNC_CHAR_DOWNCASE): the same shape, backed by
				// Character.toLowerCase(int); binary-searches the table at
				// lowerFoldOffset.
				code.addFunction(charDowncaseBody);
				// _char_alnum_p (FUNC_CHAR_ALNUM_P): _char_alpha_p(cp) or
				// _char_digit(cp) >= 0.
				code.addFunction(charAlnumBody);
				// _char_canon (FUNC_CHAR_CANON): the equalsIgnoreCase normal form
				// toLowerCase(toUpperCase(cp)); binary-searches the table at canonOffset.
				code.addFunction(charCanonBody);
				// _char_alpha_p (FUNC_CHAR_ALPHA_P): Character.isLetter(int)
				// membership; binary-searches the pair table at alphaOffset.
				code.addFunction(charAlphaBody);
				// _char_digit (FUNC_CHAR_DIGIT): Character.digit(cp, 36), -1 on a miss;
				// binary-searches the triple table at digitOffset.
				code.addFunction(charDigitBody);
				// the reader # dispatch helper bodies (FUNC_RD_CHARLIT .. FUNC_RD_MEMEQ),
				// stubs when the program does not read
				code.addFunction(rdCharlitBody);
				code.addFunction(rdRadixBody);
				code.addFunction(rdBitsBody);
				code.addFunction(rdArrayNBody);
				code.addFunction(rdPackedBody);
				code.addFunction(rdStructBody);
				code.addFunction(rdTokenBody);
				code.addFunction(rdLenBody);
				code.addFunction(rdLevelBody);
				code.addFunction(rdDimsBody);
				code.addFunction(rdFlatBody);
				code.addFunction(rdInferBody);
				code.addFunction(rdMemeqBody);
				// bignum helper bodies (FUNC_INT_NEW, FUNC_INT_VAL, FUNC_PRINT_I64_NO_NL)
				code.addFunction(WasmBignumRuntimeBuilder.buildIntNewBody());
				code.addFunction(WasmBignumRuntimeBuilder.buildIntValBody());
				code.addFunction(WasmBignumRuntimeBuilder.buildU32ValBody());
				code.addFunction(WasmBignumRuntimeBuilder.buildPrintI64NoNlBody());
				// the limb bigint runtime bodies (FUNC_LIMB_OF .. FUNC_BIG_HASH)
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbOfBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbNewBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbGetBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbAddsubBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbNegBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbCopyBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbMulBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbCmpBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbShlBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbShrBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbDivremMagBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildLimbDivmodSmallBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigAddBody(false));
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigAddBody(true));
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigMulBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigNegBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigDivremBody(divZeroLanding));
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigModBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigCmpBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigBitopBody(am.ik.wasm.Instruction.I64_AND));
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigBitopBody(am.ik.wasm.Instruction.I64_OR));
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigBitopBody(am.ik.wasm.Instruction.I64_XOR));
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigNotBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigAshBody(ashTooLargePrefix, operandOpGlobalIndex,
						this.identitySlots, this.unreadReports));
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigIntlenBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigLogbitpBody(logbitpIndexType));
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigGcdBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigGrowBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigToF64Body());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigPrintBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigPrintMagBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigPad9Body());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigEqBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigHashBody());
				code.addFunction(WasmBigIntRuntimeBuilder.buildBigFdivBody());
				// the unboxed-fixnum fusion helper bodies (FUNC_FX_VAL .. FUNC_FX_REM)
				code.addFunction(WasmFxRuntimeBuilder.buildFxValBody());
				code.addFunction(WasmFxRuntimeBuilder.buildFxAddBody(false));
				code.addFunction(WasmFxRuntimeBuilder.buildFxAddBody(true));
				code.addFunction(WasmFxRuntimeBuilder.buildFxMulBody());
				code.addFunction(WasmFxRuntimeBuilder.buildFxAshBody());
				code.addFunction(WasmFxRuntimeBuilder.buildFxModBody(divZeroLanding));
				code.addFunction(WasmFxRuntimeBuilder.buildFxRemBody(divZeroLanding));
				code.addFunction(WasmFxRuntimeBuilder.buildIvSetBody());
				code.addFunction(
						WasmFxRuntimeBuilder.buildTSymBody(tSymEntry.offset(), tSymEntry.length(), tSymGlobalIndex));
				// probe-file runtime helper body (FUNC_PROBE_FILE)
				code.addFunction(WasmIoRuntimeBuilder.buildProbeFileBody());
				// FUNC_FRESH_LINE_STREAM and FUNC_LINE_MARK, only where a call was
				// compiled
				code.addFunction(lineStartTable >= 0 ? WasmStringStreamRuntimeBuilder
					.buildFreshLineStreamBody(stringTable.newline.offset(), lineStartTable) : UNREACHABLE_BODY);
				code.addFunction(lineStartTable >= 0 ? WasmStringStreamRuntimeBuilder.buildLineMarkBody(lineStartTable)
						: UNREACHABLE_BODY);
				// peek-char runtime helper body (FUNC_PEEK_CHAR)
				code.addFunction(WasmIoRuntimeBuilder.buildPeekCharBody());
				// %list-directory runtime helper body (FUNC_LIST_DIRECTORY)
				code.addFunction(WasmIoRuntimeBuilder.buildListDirectoryBody(this.identitySlots));
				// unboxed-local boxed-read helper body (FUNC_UB_READ)
				code.addFunction(WasmFxRuntimeBuilder.buildUbReadBody(rawSentinelGlobalIndex));
				// %fixed-decimal runtime helper body (FUNC_FIXED_DEC)
				code.addFunction(WasmFixedDecimalRuntimeBuilder.build());
				// %shortest-decimal runtime helper body (FUNC_SHORTEST_DEC), only where
				// the program names it or one of its two siblings: Java's formats do
				code.addFunction(usesShortestDecimal || usesShortestScientific || usesShortestGeneral
						? WasmFixedDecimalRuntimeBuilder.buildShortest(usesShortestDecimal, usesShortestScientific,
								usesShortestGeneral)
						: UNREACHABLE_BODY);
				// shared numeric-to-f64 coercion body (FUNC_AS_F64)
				code.addFunction(WasmEmitHelper.buildAsF64Body());
				// shared general-array element access bodies (FUNC_ARR_GET/FUNC_ARR_SET)
				code.addFunction(WasmArrayRuntimeBuilder.buildArrGetBody(this.simd));
				code.addFunction(WasmArrayRuntimeBuilder.buildArrSetBody(this.simd, this.identitySlots,
						!this.optimize.prefersSizeOverSpeed()));
				// shared generic sequence-length dispatch body (FUNC_SEQ_LEN)
				// (a non-sequence lands in _type_err_list under LENGTH in EH mode)
				code.addFunction(WasmLengthCompiler.buildSeqLenBody(operandOpGlobalIndex,
						operandOperators.ids().getOrDefault(LispNames.LENGTH, 0)));
				// string output-stream buffer helper body (FUNC_OSTREAM_ROOM)
				code.addFunction(WasmStringStreamRuntimeBuilder.buildOstreamRoomBody());
				// lenient UTF-8 octet-vector decode body (FUNC_IV_UTF8_STR)
				code.addFunction(WasmStringRuntimeBuilder.buildIvUtf8StrBody());
				// preopen-resolving path front end body (FUNC_PATH_DIRFD)
				code.addFunction(WasmIoRuntimeBuilder.buildPathDirFdBody());
				// bulk packed-buffer binary I/O bodies (FUNC_READ_PACKED,
				// FUNC_WRITE_PACKED)
				code.addFunction(WasmPackedIoRuntimeBuilder.buildReadPackedBody(this.simd));
				code.addFunction(WasmPackedIoRuntimeBuilder.buildWritePackedBody(this.simd));
				// command-line vector body (FUNC_ARGV); a stub unless the program
				// reads its arguments, since the real one calls imports only a reader
				// declares.
				code.addFunction(argvOrdinals == null ? WasmHostStrings.buildStub()
						: WasmArgvRuntimeBuilder.build(WasmImportCompiler.PLACEHOLDER_FUNC_BASE + argvOrdinals[0],
								WasmImportCompiler.PLACEHOLDER_FUNC_BASE + argvOrdinals[1], this.identitySlots));
				// equalp key-fold body (FUNC_EQUALP_KEY); an identity stub unless the
				// program writes a :test 'equalp table, since nothing else calls it.
				code.addFunction(equalpDepthGlobalIndex < 0 ? WasmEqualpKeyRuntimeBuilder.buildStub()
						: WasmEqualpKeyRuntimeBuilder.build(equalpDepthGlobalIndex, equalpGasGlobalIndex,
								this.charvecPossible, this.identitySlots,
								equalpMarkerGlobalIndex >= 0 ? instanceTypeBase() : -1, this.addressKeyedLayout,
								this.layoutFormat, equalpMarkerGlobalIndex));
				// file-length body (FUNC_FILE_LENGTH), over the fd_filestat_get import.
				code.addFunction(WasmIoRuntimeBuilder.buildFileLengthBody());
				// file-position bodies (FUNC_FILE_POSITION / FUNC_FILE_POSITION_SET):
				// the string-stream arms, then a file stream over the injected preview1
				// fd_seek or the adapter's file_position_get / file_position_set pair (no
				// host under --no-wasi, where a file stream answers nil); a nil
				// double-stubbed pair unless the program asks file-position, since
				// elsewhere the operator compiles to the nil constant and nothing calls
				// them.
				WasmIoRuntimeBuilder.@Nullable FilePositionAbi filePosAbi = filePosOrdinals == null ? null
						: new WasmIoRuntimeBuilder.FilePositionAbi(preview1FilePosition,
								WasmImportCompiler.PLACEHOLDER_FUNC_BASE + filePosOrdinals[0],
								WasmImportCompiler.PLACEHOLDER_FUNC_BASE + filePosOrdinals[1]);
				code.addFunction(!usesFilePosition ? WasmEmitHelper.buildNilBody()
						: WasmIoRuntimeBuilder.buildFilePositionBody(filePosAbi));
				code.addFunction(!usesFilePosition ? WasmEmitHelper.buildNilBody()
						: WasmIoRuntimeBuilder.buildFilePositionSetBody(filePosAbi));
				// arithmetic non-number landing bodies (FUNC_TYPE_ERR_INT,
				// FUNC_TYPE_ERR_NUM): a catchable $lisp-cond throw in EH mode, a bare
				// `unreachable` outside it (no tag section exists there, and referencing
				// the prin1 renderer would pin the printer family into every module).
				code.addFunction(
						WasmOperandTypes.buildLandingBody(am.ik.rontolisp.compiler.OperandTypes.Kind.INTEGER, ehMode));
				code.addFunction(
						WasmOperandTypes.buildLandingBody(am.ik.rontolisp.compiler.OperandTypes.Kind.NUMBER, ehMode));
				// either-representation character index body (FUNC_STR_CHAR_REF)
				code.addFunction(WasmStringRuntimeBuilder.buildStrCharRefBody(ehMode, operandOpGlobalIndex,
						!this.optimize.prefersSizeOverSpeed()));
				// string -> mutable character vector body (FUNC_STR_TO_CV)
				code.addFunction(WasmStringRuntimeBuilder.buildStrToCvBody(this.identitySlots));
				// mutable-result string/list subseq lane body (FUNC_SUBSEQ_STR)
				code.addFunction(WasmStringRuntimeBuilder.buildSubseqStrBody(ehMode, subseqBoundsForLength));
				// flipped-producer mutable-result wrap body (FUNC_TO_MUT_STR)
				code.addFunction(WasmStringRuntimeBuilder.buildToMutStrBody());
				// shared make-array dimension parse bodies
				// (FUNC_ARR_DIMS/FUNC_ARR_TOTAL);
				// the parse checks every dimension under the caller's operator in EH mode
				code.addFunction(WasmArrayRuntimeBuilder.buildArrDimsBody(ehMode ? operandOpGlobalIndex : -1));
				code.addFunction(WasmArrayRuntimeBuilder.buildArrTotalBody());
				// shared :fill-pointer resolution body (FUNC_ARR_FP)
				code.addFunction(WasmArrayRuntimeBuilder.buildArrFpBody());
				// shared aref/%aset rank-check body (FUNC_ARR_CHECK_RANK)
				code.addFunction(WasmArrayRuntimeBuilder.buildArrCheckRankBody(operandOpGlobalIndex, rankNames,
						this.identitySlots, this.unreadReports));
				// shared displaced-view materialization body (FUNC_ARR_UNDISPLACE)
				code.addFunction(WasmArrayRuntimeBuilder.buildArrUndisplaceBody(this.simd));
				// exact float floor-family division body (FUNC_F64_FDIV)
				code.addFunction(WasmFloatFdivRuntimeBuilder.buildBody(divZeroLanding));
				// closure-value name tag body (FUNC_FUN_NAME); a constant when the
				// funcId -> name table has no rows
				code.addFunction(emittedNames.funNameBody(stringTable));
				// complex-number runtime bodies (FUNC_C_COMPLEX .. FUNC_C_NEG)
				code.addFunction(WasmComplexRuntimeBuilder.buildComplexBody());
				code.addFunction(WasmComplexRuntimeBuilder.buildAddBody());
				code.addFunction(WasmComplexRuntimeBuilder.buildSubBody());
				code.addFunction(WasmComplexRuntimeBuilder.buildMulBody());
				code.addFunction(WasmComplexRuntimeBuilder.buildDivBody());
				code.addFunction(WasmComplexRuntimeBuilder.buildNegBody());
				// ordering-over-complex landing body (FUNC_TYPE_ERR_REAL)
				code.addFunction(
						WasmOperandTypes.buildLandingBody(am.ik.rontolisp.compiler.OperandTypes.Kind.REAL, ehMode));
				// complex signum body (FUNC_C_SIGNUM)
				code.addFunction(WasmComplexRuntimeBuilder.buildCsignumBody());
				// directory-creation body (FUNC_MAKE_DIRECTORIES)
				code.addFunction(WasmIoRuntimeBuilder.buildMakeDirectoriesBody(stringTable));
				// file-removal body (FUNC_DELETE_FILE)
				code.addFunction(WasmIoRuntimeBuilder.buildDeleteFileBody(stringTable, removeDirectoryOrdinal < 0 ? -1
						: WasmImportCompiler.PLACEHOLDER_FUNC_BASE + removeDirectoryOrdinal));
				// file-rename body (FUNC_RENAME_FILE)
				code.addFunction(WasmIoRuntimeBuilder.buildRenameFileBody(stringTable));
				// bulk character read body (FUNC_READ_SEQ_CHARS); a declining stub
				// unless the program reads a sequence at all, since nothing else calls
				// it.
				code.addFunction(usesCharSequenceIo ? WasmCharIoRuntimeBuilder.buildReadSeqCharsBody()
						: WasmCharIoRuntimeBuilder.buildStub());
				// the nil-passing cons field readers (FUNC_CAR, FUNC_CDR): called from
				// every car/cdr site under --optimize=size, dead and shaken otherwise.
				// checked in EH mode: a non-list lands in _type_err_list under CAR/CDR
				code.addFunction(WasmConsRuntimeBuilder.buildFieldBody(0, operandOpGlobalIndex,
						operandOperators.ids().getOrDefault(LispNames.CAR, 0)));
				code.addFunction(WasmConsRuntimeBuilder.buildFieldBody(1, operandOpGlobalIndex,
						operandOperators.ids().getOrDefault(LispNames.CDR, 0)));
				// the fdlibm runtime (FUNC_FD_BASE ..): a real body for every function
				// Pass 2 (or a --simd kernel) reaches, closed over the callees; a
				// trapping stub in every other slot.
				for (WasmFdlibmRuntimeBuilder.Fn fn : WasmFdlibmRuntimeBuilder.Fn.values()) {
					code.addFunction(fdlibmNeeded.contains(fn)
							? WasmFdlibmRuntimeBuilder.build(fn, WasmLispCompiler::fdlibmFunc, fdlibmTablesBase)
							: WasmFdlibmRuntimeBuilder.stub(fn));
				}
				// the identity-hash body (FUNC_IHASH): what a table places a key by, or
				// what a program asking for its objects' numbers alone reads, where the
				// module's objects carry the slot; a constant-0 stub otherwise.
				int identityInstance = this.usesInstances ? instanceTypeBase() : -1;
				code.addFunction(switch (this.identitySlots) {
					case EVERY -> WasmIdentityHashRuntimeBuilder.build(identityHashSeqGlobalIndex, identityInstance,
							this.addressKeyedLayout);
					case OBJECTS ->
						WasmIdentityHashRuntimeBuilder.buildNumbers(identityHashSeqGlobalIndex, identityInstance);
					case NONE -> WasmIdentityHashRuntimeBuilder.buildStub();
				});
				// the eq/eql tail body (FUNC_EQL_TAIL): shaken when no site compares.
				code.addFunction(WasmRuntimeBuilder.buildEqlTailBody(this.usesInstances ? instanceTypeBase() : -1,
						this.addressKeyedLayout));
				// the non-list landing body (FUNC_TYPE_ERR_LIST): shaken when no site
				// checks a cons field.
				code.addFunction(
						WasmOperandTypes.buildLandingBody(am.ik.rontolisp.compiler.OperandTypes.Kind.LIST, ehMode));
				// the subscript check body (FUNC_IDX_CHK): EH mode only calls it
				code.addFunction(WasmEmitHelper.buildIndexCheckBody(operandOpGlobalIndex));
				// the shared landing body (FUNC_TYPE_ERR), the operator table's one
				// reader
				if (operandOperators.base() >= 0 && !this.unreadReports) {
					stringTable.readBlob(operandOperators.base(), FUNC_TYPE_ERR);
				}
				code.addFunction(rawFailures != null
						? WasmOperandTypes.buildRawFailureLandingBody(rawFailures, operandOperators.indexed())
						: this.unreadReports && ehMode
								? WasmRuntimeBuilder.buildUnreadThrowBody(operandTypeErrorInstance, this.identitySlots)
								: WasmOperandTypes.buildSharedLandingBody(operandTexts, operandOperators,
										operandOpGlobalIndex, operandTypeError, this.identitySlots));
				// the text-control body (FUNC_TILDE): shaken when no condition stores or
				// renders text.
				code.addFunction(WasmStringRuntimeBuilder.buildTildeBody(datumTextCompiled[0]));
				// the bound check body (FUNC_IDX_IN): shaken when no site checks a bound.
				code.addFunction(WasmEmitHelper
					.buildIndexBoundBody(ehMode && operandOperators.indexed() ? operandOpGlobalIndex : -1));
				// the flat bound check body (FUNC_IDX_BOUND): shaken with its sites.
				code.addFunction(WasmArrayRuntimeBuilder
					.buildIndexBoundBody(ehMode && operandOperators.indexed() ? operandOpGlobalIndex : -1));
				// the read's subscript check body (FUNC_IDX_REF): shaken with its sites.
				code.addFunction(WasmArrayRuntimeBuilder
					.buildIndexRefBody(ehMode && operandOperators.indexed() ? operandOpGlobalIndex : -1));
				// the character check body (FUNC_CHR_CODE): shaken with its sites.
				code.addFunction(WasmCharCompiler.buildCodeCheckBody(ehMode ? operandOpGlobalIndex : -1));
				// the compound landing body (FUNC_TYPE_ERR_OF), the operator table's
				// other reader: shaken when nothing lands through it.
				if (operandOperators.base() >= 0 && !this.unreadReports) {
					stringTable.readBlob(operandOperators.base(), FUNC_TYPE_ERR_OF);
				}
				code.addFunction(rawFailures != null ? WasmOperandTypes.buildRawFailureLandingBody(rawFailures, false)
						: this.unreadReports && ehMode
								? WasmRuntimeBuilder.buildUnreadThrowBody(operandTypeErrorInstance, this.identitySlots)
								: WasmOperandTypes.buildCompoundLandingBody(operandTexts, operandOperators,
										operandOpGlobalIndex, operandTypeError, this.identitySlots));
				// the fill-pointer check body (FUNC_FP_HDR): shaken with its sites.
				code.addFunction(WasmOperandTypes.buildFillPointerCheckBody(operandTexts, operandOpGlobalIndex,
						this.identitySlots));
				// the ratio-to-double body (FUNC_RAT_TO_F64): shaken with the ratios.
				code.addFunction(WasmRatioRuntimeBuilder.buildRatToF64Body());
				// the division-by-zero landing body (FUNC_DIV_ZERO): shaken when nothing
				// divides.
				code.addFunction(rawFailures != null && divZeroMessage != null
						? WasmRuntimeBuilder.buildRawFailureDivZeroBody(rawFailures)
						: this.unreadReports && divZeroMessage != null
								? WasmRuntimeBuilder.buildUnreadThrowBody(divZeroInstance, this.identitySlots)
								: WasmRuntimeBuilder.buildDivZeroBody(divZeroMessage, divZeroInstance,
										this.identitySlots));
				// the subseq bounds landing body (FUNC_SUBSEQ_BAD): shaken when nothing
				// refuses a range.
				code.addFunction(rawFailures != null ? WasmOperandTypes.buildRawFailureLandingBody(rawFailures, false)
						: this.unreadReports && ehMode
								? WasmRuntimeBuilder.buildUnreadThrowBody(operandTypeErrorInstance, this.identitySlots)
								: WasmStringRuntimeBuilder.buildSubseqBadBody(subseqBoundsPrefix, subseqBoundsComma,
										operandTypeError,
										operandTexts != null ? operandTexts.compoundNames()
											.get(am.ik.rontolisp.compiler.OperandTypes.INTEGER_TYPE) : null,
										this.identitySlots));
				// the bounds check body (FUNC_CK_BOUNDS): shaken when nothing spells a
				// bound.
				code.addFunction(WasmStringRuntimeBuilder.buildCheckBoundsBody(ehMode, subseqBoundsForLength));
				// the exact prefix steps (FUNC_RAT_ADD_F64 ..): shaken when no site has
				// an
				// exact prefix.
				code.addFunction(WasmRatioRuntimeBuilder.buildRatStepF64Body(FUNC_RAT_ADD, Instruction.F64_ADD));
				code.addFunction(WasmRatioRuntimeBuilder.buildRatStepF64Body(FUNC_RAT_SUB, Instruction.F64_SUB));
				code.addFunction(WasmRatioRuntimeBuilder.buildRatStepF64Body(FUNC_RAT_MUL, Instruction.F64_MUL));
				code.addFunction(WasmRatioRuntimeBuilder.buildRatStepF64Body(FUNC_RAT_DIV, Instruction.F64_DIV));
				// the limb-tier random draw (FUNC_RAND_BIG): shaken with its sites.
				code.addFunction(WasmRandomCompiler.buildRandBigBody(ehMode));
				// the path stat (FUNC_FILE_WRITE_DATE): over the injected
				// path_filestat_get, or a nil stub where nothing declared it (no
				// file-write-date in the program, or a --no-wasi module with no files).
				code.addFunction(writeDateOrdinal < 0 ? WasmEmitHelper.buildNilBody() : WasmIoRuntimeBuilder
					.buildFileWriteDateBody(WasmImportCompiler.PLACEHOLDER_FUNC_BASE + writeDateOrdinal));
				// the link read (FUNC_READ_LINK): over the injected path_readlink, or a
				// nil stub where nothing declared it.
				code.addFunction(readLinkOrdinal < 0 ? WasmEmitHelper.buildNilBody() : WasmIoRuntimeBuilder
					.buildReadLinkBody(WasmImportCompiler.PLACEHOLDER_FUNC_BASE + readLinkOrdinal));
				// search's string arm (FUNC_STR_SEARCH): shaken when nothing searches.
				code.addFunction(WasmStringRuntimeBuilder.buildStrSearchBody());
				// the string order (FUNC_STR_ORDER): shaken when nothing orders.
				code.addFunction(WasmStringRuntimeBuilder.buildStrOrderBody());
				// a character's code (FUNC_STR_CODE): shaken when nothing asks.
				code.addFunction(WasmStringRuntimeBuilder.buildStrCodeBody(this.charvecPossible));
				// the hash-table runtime block (FUNC_HT_BASE ..): shaken from a module
				// that makes no table.
				WasmHashTableRuntimeBuilder.Flags tableFlags = new WasmHashTableRuntimeBuilder.Flags(
						this.usesEqualpHashTables || this.identitySlots.tables(), this.identitySlots,
						this.usesEqualpHashTables);
				for (int i = 0; i < WasmHashTableRuntimeBuilder.FUNC_COUNT; i++) {
					code.addFunction(WasmHashTableRuntimeBuilder.build(i, tableFlags));
				}
				// the working directory (FUNC_HOST_GETCWD): fd 3's absolute preopen name,
				// or a nil stub where nothing names %host-getcwd.
				code.addFunction(
						hostGetcwd ? WasmIoRuntimeBuilder.buildHostGetcwdBody() : WasmEmitHelper.buildNilBody());
				// the terminal probe (FUNC_TERMINAL_P): over the injected fd_fdstat_get,
				// or a nil stub where nothing declared it.
				code.addFunction(fdstatOrdinal < 0 ? WasmEmitHelper.buildNilBody() : WasmIoRuntimeBuilder
					.buildTerminalPBody(WasmImportCompiler.PLACEHOLDER_FUNC_BASE + fdstatOrdinal, stringTable));
				// the wait (FUNC_SLEEP_MS): over the injected poll_oneoff, or a nil stub
				// where no Preview 1 sleep was compiled.
				code.addFunction(pollOneoffOrdinal < 0 ? WasmEmitHelper.buildNilBody() : WasmIoRuntimeBuilder
					.buildSleepMsBody(WasmImportCompiler.PLACEHOLDER_FUNC_BASE + pollOneoffOrdinal));
				// the path stat and its times' writer (FUNC_FILE_STAT,
				// FUNC_FILE_SET_TIMES): over the injected path_filestat_get and
				// path_filestat_set_times, or the fixnum 1 (nothing there) on a --no-wasi
				// module; shaken from a program naming neither.
				code.addFunction(writeDateOrdinal < 0 ? WasmIoRuntimeBuilder.buildNothingThereBody()
						: WasmIoRuntimeBuilder.buildFileStatBody(
								WasmImportCompiler.PLACEHOLDER_FUNC_BASE + writeDateOrdinal, this.identitySlots));
				code.addFunction(
						setTimesOrdinal < 0 ? WasmIoRuntimeBuilder.buildNothingThereBody() : WasmIoRuntimeBuilder
							.buildFileSetTimesBody(WasmImportCompiler.PLACEHOLDER_FUNC_BASE + setTimesOrdinal));
				// the link's maker (FUNC_MAKE_LINK): over the injected path_symlink, or
				// nil
				// on a --no-wasi module; shaken from a program not naming it.
				code.addFunction(symlinkOrdinal < 0 ? WasmEmitHelper.buildNilBody() : WasmIoRuntimeBuilder
					.buildMakeLinkBody(WasmImportCompiler.PLACEHOLDER_FUNC_BASE + symlinkOrdinal, stringTable));
				// the hard link's maker (FUNC_MAKE_HARD_LINK): over the injected
				// path_link,
				// or the fixnum 44 on a --no-wasi module; shaken from a program not
				// naming
				// it.
				code.addFunction(hardLinkOrdinal < 0 ? WasmIoRuntimeBuilder.buildErrnoBody(44) : WasmIoRuntimeBuilder
					.buildMakeHardLinkBody(WasmImportCompiler.PLACEHOLDER_FUNC_BASE + hardLinkOrdinal));
				// the buffered read (FUNC_FD_READ_BUFFERED): shaken with the readers.
				code.addFunction(WasmStdinBufferRuntimeBuilder.buildFdReadBody(stdinBufferBase));
				// the bulk primitives (FUNC_BULK_BASE ..): shaken with their sites.
				WasmBulkRuntimeBuilder.Flags bulkFlags = new WasmBulkRuntimeBuilder.Flags(this.identitySlots,
						this.charvecPossible, !this.optimize.prefersSizeOverSpeed(), this.pairsJoined, internLive,
						symbolNameCache, arrayKindsAsked, this.simd, this.usesInstances ? instanceTypeBase() : -1,
						this.layoutFormat, bareNames, operandOpGlobalIndex,
						operandOperators.ids().getOrDefault(LispNames.VECTOR_PUSH, 0),
						operandOperators.ids().getOrDefault(LispNames.VECTOR_PUSH_EXTEND, 0), rawSentinelGlobalIndex,
						typedArrayCodes, extensionCompiled[0],
						ehMode && operandOperators.indexed() ? operandOpGlobalIndex : -1,
						operandOperators.ids().getOrDefault(OperandTypes.reportedOperator(LispNames.ASET), 0),
						keepsJavaArrayClasses);
				// _lit_init and its parts: a literal counted as it is built where speed
				// is asked for; and where the top level is the start function, it runs
				// behind them.
				int[] litInitParts = new int[WasmBulkRuntimeBuilder.LIT_INIT_PARTS];
				for (int i = 0; i < WasmBulkRuntimeBuilder.FUNC_COUNT; i++) {
					int part = WasmBulkRuntimeBuilder.litInitPart(i);
					if (part >= 0) {
						litInitParts[part] = FUNC_BULK_BASE + i;
					}
				}
				List<byte[]> litInitBodies = literalGlobals
						? quoteGlobals.literalInitBodies(countedLiterals ? FUNC_STR_LIT : FUNC_STR_BUILD, litInitParts,
								this.component && this.noWasi ? FUNC_START : -1)
						: List.of();
				for (int i = 0; i < WasmBulkRuntimeBuilder.FUNC_COUNT; i++) {
					int part = WasmBulkRuntimeBuilder.litInitPart(i);
					if (part < 0) {
						code.addFunction(WasmBulkRuntimeBuilder.build(i, bulkFlags));
					}
					else {
						code.addFunction(literalGlobals ? litInitBodies.get(part) : UNREACHABLE_BODY);
					}
				}
				// the step of an nthcdr by a literal count (FUNC_NTHCDR_STEP):
				// _cdr's body under NTHCDR's name, shaken with its sites.
				code.addFunction(WasmConsRuntimeBuilder.buildFieldBody(1, operandOpGlobalIndex,
						operandOperators.ids().getOrDefault(LispNames.NTHCDR, 0)));
				// the walk of an nthcdr by any other count (FUNC_NTHCDR), shaken with its
				// sites.
				code.addFunction(WasmConsRuntimeBuilder.buildNthcdrBody(operandOpGlobalIndex,
						operandOperators.ids().getOrDefault(LispNames.NTHCDR, 0), nthcdrCountType));
				// _schub_g of the table printer, or the window printer's empty slot
				// (FUNC_DEC_G): shaken from a module that never prints a float.
				code.addFunction(windowPrinter ? UNREACHABLE_BODY
						: WasmSchubfachRuntimeBuilder.buildSchubGBody(FUNC_DEC_SCALE, schubBlobBase));
				// vec: SIMD block bodies (--simd only), in FUNC_VEC_BASE index order.
				if (this.simd) {
					for (int i = 0; i < WasmVecSimdRuntimeBuilder.FUNC_COUNT; i++) {
						code.addFunction(WasmVecSimdRuntimeBuilder.build(i, FUNC_VEC_BASE, vecScalarFuncs));
					}
					// linalg: SIMD block bodies, in linalgFuncBase() index order.
					for (int i = 0; i < WasmLinalgSimdRuntimeBuilder.FUNC_COUNT; i++) {
						code.addFunction(WasmLinalgSimdRuntimeBuilder.build(i, FUNC_VEC_BASE));
					}
				}
				// The stream helpers' operand check, EH mode only: a value that is no
				// stream is the operator's type-error, where the cast of it trapped.
				WasmOperandTypes.StreamCheck streamCheck = operandTexts != null && operandOpGlobalIndex >= 0
						&& (this.asyncMode || this.usesP1Streams)
								? new WasmOperandTypes.StreamCheck(operandOpGlobalIndex,
										operandOperators.ids().getOrDefault(LispNames.STREAM_READ, 0),
										operandOperators.ids().getOrDefault(LispNames.STREAM_CLOSE, 0), operandTexts,
										this.identitySlots)
								: null;
				// Async future runtime bodies (asyncMode only), in asyncFuncBase() order.
				if (this.asyncMode) {
					for (int i = 0; i < WasmFutureRuntimeBuilder.FUNC_COUNT; i++) {
						code.addFunction(WasmFutureRuntimeBuilder.build(i, asyncFuncBase(), asyncTypeBase(),
								asyncTypeBase() + 1, asyncTypeBase() + 2, currentTaskGlobalIndex, sched, cb,
								this.identitySlots, globalIndices.getOrDefault(LispNames.MV_SPILL, -1),
								uncaughtLocations != null ? uncaughtLocations.reawaitFuncIndex() : -1, streamCheck,
								blockExitTag,
								WasmFutureRuntimeBuilder.HandlerState.of(globalIndices, ehDepthGlobalIndex),
								this.usesAsyncDeferredFutures));
					}
				}
				// The degenerate tier's stream runtime bodies, in p1StreamFuncBase()
				// order.
				if (this.usesP1Streams) {
					for (int i = 0; i < WasmP1StreamRuntimeBuilder.FUNC_COUNT; i++) {
						code.addFunction(WasmP1StreamRuntimeBuilder.build(i, p1StreamTypeBase(), streamCheck));
					}
				}
				// The EXTRA per-arity dispatcher bodies, in extraDispatchFuncBase()
				// order.
				for (byte[] body : extraDispatchBodies) {
					code.addFunction(body);
				}
				// The wrong-argument-count guard body, in arityChkFuncBase() order.
				if (this.emitsArityChk) {
					code.addFunction(arityChkBody);
				}
				// The shared report message body, in arityMessageFuncBase() order.
				if (this.emitsArityMessage) {
					code.addFunction(arityMessageBody);
				}
				// The undefined-function throw body, in undefinedFunctionFuncBase()
				// order.
				if (this.emitsUndefinedFunction) {
					code.addFunction(undefinedFunctionBody);
				}
				// The unbound-variable throw body, in unboundVariableFuncBase() order.
				if (this.emitsUnboundVariable) {
					code.addFunction(unboundVariableBody);
				}
				// The literal :string staging helper, in litStageFuncBase() order.
				if (this.emitsLitStage) {
					code.addFunction(WasmStringRuntimeBuilder.buildLitStageBody(litStageBase));
				}
				// The complex block's bodies, in complexBlockFuncBase() order.
				if (complexBlock != null) {
					for (WasmComplexBlock.Fn fn : WasmComplexBlock.Fn.values()) {
						code.addFunction(complexBlock.body(fn));
					}
				}
				// The _funcref body, in symfuncrefFuncBase() order.
				if (this.emitsFuncref) {
					code.addFunction(funcrefBody);
				}
				// The function cells' block, in functionCellsBase() order.
				functionCellBodies.forEach(code::addFunction);
				// The JSON codec's bodies, in jsonCodecFuncBase() order.
				WasmJsonRuntimeBuilder.Flags jsonFlags = new WasmJsonRuntimeBuilder.Flags(this.identitySlots,
						this.charvecPossible, this.usesEqualpHashTables,
						this.usesEqualpHashTables || this.identitySlots.tables());
				if (this.emitsJsonCodec) {
					for (int i = 0; i < WasmJsonRuntimeBuilder.FUNC_COUNT; i++) {
						code.addFunction(WasmJsonRuntimeBuilder.build(i, jsonCodecFuncBase(), jsonFlags));
					}
				}
				// The JSON span scan's body, in jsonSpanFuncBase() order.
				if (this.emitsJsonSpan) {
					for (int i = 0; i < WasmJsonSpanRuntimeBuilder.FUNC_COUNT; i++) {
						code.addFunction(WasmJsonSpanRuntimeBuilder.build(i, jsonFlags));
					}
				}
				// User defun function bodies
				for (byte[] body : userFunctionBodies) {
					code.addFunction(body);
				}
				// Lambda function bodies
				for (byte[] body : lambdaFunctionBodies) {
					code.addFunction(body);
				}
				// Memory-export helper bodies (must precede the wrapper bodies to match
				// the
				// function-section order).
				if (memoryHelpers) {
					code.addFunction(WasmExportRuntimeBuilder.buildAllocBody());
					code.addFunction(
							WasmExportRuntimeBuilder.buildStrFromMemBody(!this.optimize.prefersSizeOverSpeed()));
					if (hostArena) {
						code.addFunction(WasmExportRuntimeBuilder.buildAllocMarkBody());
						// A reentrant module's arena pops also clamp to the park floor:
						// a park block carved while a bracket was open holds another
						// in-flight call's staging.
						code.addFunction(WasmExportRuntimeBuilder.buildAllocResetBody(this.reentrant));
					}
				}
				// The :bytes marshalling helper bodies, matching the function-section
				// order.
				if (bytesFromMem) {
					code.addFunction(WasmExportRuntimeBuilder.buildBytesFromMemBody());
				}
				if (bytesBoundary) {
					code.addFunction(WasmExportRuntimeBuilder.buildBytesCopyBody());
					code.addFunction(WasmExportRuntimeBuilder.buildBytesFillBody());
				}
				// The ended-stream latch's bodies, same order.
				if (streamLatch != null) {
					code.addFunction(WasmFutureRuntimeBuilder.buildStreamRenameBody(streamEndedGlobalIndex));
					code.addFunction(WasmFutureRuntimeBuilder.buildStreamLatchBody(streamEndedGlobalIndex,
							streamLatch.renameFuncIndex(), this.identitySlots));
				}
				// The --reentrant park-block allocator bodies, matching the
				// function-section order.
				if (parkHelpers) {
					code.addFunction(WasmExportRuntimeBuilder.buildParkAllocBody(allocFuncIndex));
					code.addFunction(WasmExportRuntimeBuilder.buildParkFreeBody());
					code.addFunction(WasmExportRuntimeBuilder.buildParkStrResultBody(parkAllocFuncIndex));
				}
				// __ronto_seed_random: the host's replacement for the generator's
				// constant start state, matching the function-section order.
				if (seedRandom) {
					code.addFunction(WasmIoRuntimeBuilder.buildSeedRandomBody());
				}
				// __ronto_set_time: the host's clock, same order.
				if (setTime) {
					code.addFunction(WasmIoRuntimeBuilder.buildSetTimeBody());
				}
				// Export wrapper bodies (host-callable), one per (rontolisp:wasm-export
				// ...).
				for (byte[] body : exportBodies) {
					code.addFunction(body);
				}
				// Component string-ABI bodies, matching the function
				// section: cabi_realloc, one cabi_post_* per flat-result signature
				// (identical bodies; the flat params are ignored), then the retptr
				// shims.
				if (componentStringAbi) {
					code.addFunction(WasmExportRuntimeBuilder.buildCabiReallocBody(allocFuncIndex));
					for (int k = 0; k < componentPostKinds.size(); k++) {
						code.addFunction(WasmExportRuntimeBuilder.buildCabiPostReturnBody());
					}
					for (ExportPlan p : retptrShimPlans) {
						code.addFunction(WasmExportRuntimeBuilder.buildRetptrShimBody(p.funcIndex(),
								cabiReallocFuncIndex, WasmExportCompiler.paramSlotCount(p.decl())));
					}
				}
				// Dispatcher page bodies, LAST, matching the function-section order.
				for (byte[] page : dispatchPageBodies) {
					code.addFunction(page);
				}
			})
			// Data section
			.writeDataSection(data -> {
				// The heap pointer and the runtime intern table's base are seeded at
				// instantiation (values computed above from the final static-data size).
				// Instantiation-time seeding also covers hosts that call exported
				// functions without running _start.
				data.addActiveData(0, HEAP_PTR_ADDR, littleEndian32(heapBase));
				data.addActiveData(0, RT_INTERN_BASE_ADDR, littleEndian32(rtInternBase));
				if (stringData.length > 0) {
					data.addActiveData(0, dataBase, stringData);
				}
				// Own segments so the shaker can drop each with its sole reader
				// (_char_upcase / _char_downcase / _char_canon / _char_alpha_p /
				// _char_digit) -- see caseFoldSegments below.
				data.addActiveData(0, upperFoldOffset, upperFoldBytes);
				data.addActiveData(0, lowerFoldOffset, lowerFoldBytes);
				data.addActiveData(0, canonOffset, canonBytes);
				data.addActiveData(0, alphaOffset, alphaBytes);
				data.addActiveData(0, digitOffset, digitBytes);
				if (schubBlobBytes.length > 0) {
					data.addActiveData(0, schubBlobBase, schubBlobBytes);
				}
				if (named) {
					data.addActiveData(0, bareNames.address(), bareNames.bytes());
				}
			});
		byte[] coreModule = out.toByteArray();
		if (this.checks) {
			releaseForms(forms);
			return Generated.bytes(coreModule);
		}
		WasmFunctionNames functionNames = emittedNames;
		List<StringTable.StringEntry> printedNames = List.of();
		java.util.BitSet valueNumbers = new java.util.BitSet();
		boolean tablesValues = false;
		List<am.ik.wasm.WasmKeyedCallees.ByKey> callsByNumber = List.of();
		int missedIn = -1;
		// Before the injection below, whose renumbering a rebuilt ladder body would miss.
		if (numbersValues) {
			SortedMap<Integer, Object> reported = new TreeMap<>(arityNamedFuncIds);
			reported.putAll(arityDeclaredFuncIds);
			reported.putAll(unbackedArityOperators);
			NarrowedLadders narrowed = narrowLadders(coreModule, ladders, ladderBuilder, misses, dispatchableFuncIds,
					valueMakers, registryFuncIds, registryRows, rowSpellings, defuns, lambdaDecls, stringTable,
					new ValueTables(nextFuncId[0], defuns.size(), reported.keySet(),
							this.emitsArityMessage && arityReport != null ? arityReport : null, uncaughtLocations,
							funNames, emittedRows,
							this.emitsFuncref ? size -> WasmEvalRuntimeBuilder.buildFuncrefBody(size,
									quoteGlobals.funcBoxTableIndex(), this.identitySlots) : null,
							() -> internSym.apply(true), dataBase, functionCellRows,
							name -> Objects.requireNonNull(functions.get(name))),
					!evalRunsForms ? Map.of()
							: Map.of(FUNC_APPLY,
									WasmEvalRuntimeBuilder.buildApplyBody(false, arityChkIndex, List.of(),
											this.identitySlots, -1),
									FUNC_STORE, WasmEvalRuntimeBuilder.buildVariableStoreBody(this.identitySlots)));
			coreModule = narrowed.module();
			functionNames = narrowed.names();
			printedNames = narrowed.printed();
			valueNumbers = narrowed.values();
			tablesValues = narrowed.tabled();
			callsByNumber = narrowed.byKey();
			missedIn = narrowed.missedIn();
		}
		// Resolve (rontolisp:wasm-import ...) directives: prepend the host imports and
		// renumber every function reference (incl. the placeholder call indices). Must
		// run before the tree shaker -- the module is not valid until then.
		if (!hostImports.isEmpty()) {
			coreModule = am.ik.wasm.WasmImportInjector.inject(coreModule, hostImports,
					WasmImportCompiler.PLACEHOLDER_FUNC_BASE);
		}
		if (this.rawCoreForTest) {
			// The callback-probe integration test assembles its own component around
			// the raw core module.
			releaseForms(forms);
			return Generated.bytes(coreModule);
		}
		// The character-class tables' segments are owned by their sole readers; the
		// injector (just above) shifted every defined function index up by the injected
		// import count, so the owners' indices shift with them. Segments 0-1 are the
		// fixed
		// seed cells, then the string data (when present), then the five tables.
		int upperFoldSegIndex = stringData.length > 0 ? 3 : 2;
		List<am.ik.wasm.WasmTreeShaker.OwnedDataSegment> caseFoldSegments = new java.util.ArrayList<>(List.of(
				new am.ik.wasm.WasmTreeShaker.OwnedDataSegment(upperFoldSegIndex,
						new int[] { FUNC_CHAR_UPCASE + hostImports.size() }),
				new am.ik.wasm.WasmTreeShaker.OwnedDataSegment(upperFoldSegIndex + 1,
						new int[] { FUNC_CHAR_DOWNCASE + hostImports.size() }),
				new am.ik.wasm.WasmTreeShaker.OwnedDataSegment(upperFoldSegIndex + 2,
						new int[] { FUNC_CHAR_CANON + hostImports.size() }),
				new am.ik.wasm.WasmTreeShaker.OwnedDataSegment(upperFoldSegIndex + 3,
						new int[] { FUNC_CHAR_ALPHA_P + hostImports.size() }),
				new am.ik.wasm.WasmTreeShaker.OwnedDataSegment(upperFoldSegIndex + 4,
						new int[] { FUNC_CHAR_DIGIT + hostImports.size() })));
		if (!windowPrinter) {
			caseFoldSegments.add(new am.ik.wasm.WasmTreeShaker.OwnedDataSegment(upperFoldSegIndex + 5,
					new int[] { FUNC_DEC_G + hostImports.size() }));
		}
		int bareNamesSegIndex = upperFoldSegIndex + caseFoldSegments.size();
		if (named) {
			caseFoldSegments.add(new am.ik.wasm.WasmTreeShaker.OwnedDataSegment(bareNamesSegIndex,
					new int[] { FUNC_BULK_BASE + WasmBulkRuntimeBuilder.BARE_NAME + hostImports.size() }));
		}
		// A string interned by a body Pass 2a-2c emitted, and by nothing else, goes when
		// that body does. The compile-time intern table, which _intern hashes on its
		// first call, names EVERY entry, by its length: the byte it holds for a
		// candidate is offered as a range that follows the string's, so the two are zeros
		// together and _intern passes the string by
		// (WasmReadRuntimeBuilder.buildInternBody). A candidate interned after the blob
		// snapshot is not in the table -- such an entry is runtime-invisible by
		// construction (T is interned BEFORE the snapshot for exactly that reason).
		int stringDataSegIndex = upperFoldSegIndex - 1;
		List<am.ik.wasm.WasmTreeShaker.DroppableDataRange> stringRanges = stringData.length == 0 ? new ArrayList<>()
				: stringTable.shakeableRanges(stringDataSegIndex, dataBase, internBase,
						functionNames.droppable(packsData() ? LONGEST_HOLE : Integer.MAX_VALUE), printedNames,
						hostImports.size());
		if (named) {
			stringRanges.addAll(bareNames.ranges(bareNamesSegIndex, stringTable::holdsLayout));
		}
		// The two --no-wasi host setters, offered to the shaker as cell hooks: each is an
		// export (hence a root, hence immortal) whose only effect is a store to one cell,
		// so a module in which no OTHER surviving body names that cell can drop the hook
		// entirely -- body, function entry and export name. Offered on every build shape;
		// a build that exports neither has nothing to decide. See
		// .kb/wasm-export-no-wasi.md.
		List<am.ik.wasm.WasmTreeShaker.HostCellHook> hostCellHooks = List.of(
				new am.ik.wasm.WasmTreeShaker.HostCellHook(HostGlueEmitter.SEED_RANDOM_EXPORT, RANDOM_STATE_ADDR),
				new am.ik.wasm.WasmTreeShaker.HostCellHook(HostGlueEmitter.SET_TIME_EXPORT, HOST_TIME_ADDR));
		@Nullable Map<Integer, String> funcSizeNames = debugFuncSizes() ? funcSizeNames(functions, lambdaDecls,
				dispatchPageFuncBase, dispatchPageBodies.size(), symfuncrefFuncIndex()) : null;
		if (funcSizeNames != null && notFunctionReport != null && notFunctionReport.sharedIndex() >= 0) {
			funcSizeNames.put(notFunctionReport.sharedIndex(), "_dispatch_miss");
		}
		if (funcSizeNames != null && arityReport != null && arityReport.sharedIndex() >= 0) {
			funcSizeNames.put(arityReport.sharedIndex(), "_arity_err");
		}
		if (funcSizeNames != null && missedIn >= 0) {
			funcSizeNames.put(missedIn, "_arity_miss");
		}
		if (funcSizeNames != null && arityChkIndex >= 0) {
			funcSizeNames.put(arityChkIndex, "_arity_chk");
		}
		// What the type fold cannot read off a call of the shared getf: its list is the
		// parameter behind the environment, and it answers a car.
		WasmFunctionInfo getf = functions.get(LispNames.GETF_RUNTIME);
		Map<Integer, am.ik.wasm.WasmRefTypeFolder.Search> searches = getf == null ? Map.of() : Map
			.of(getf.funcIndex() + hostImports.size(), new am.ik.wasm.WasmRefTypeFolder.Search(1, 2, TYPE_CONS, 0));
		// The type tests that are calls: an array's, and an id's.
		WasmFunctionInfo toList = functions.get(LispNames.SEQ_TO_LIST);
		int lister = toList == null ? -1 : toList.funcIndex() + hostImports.size();
		Map<Integer, am.ik.wasm.WasmRefTypeFolder.Classifier> classifiers = new HashMap<>(
				WasmArrayKind.classifiers(arrayKindsAsked, hostImports.size()));
		classifiers.putAll(
				WasmBulkRuntimeBuilder.idTestAnswers(this.usesInstances ? instanceTypeBase() : -1, hostImports.size()));
		// What an instance is of: its layout's record or number, a constant where one is
		// made, but for the reader's #S and the start-up image's maker, which read it out
		// of their tables.
		am.ik.wasm.WasmRefTypeFolder.@Nullable Identities identities = this.usesInstances
				? new am.ik.wasm.WasmRefTypeFolder.Identities(instanceTypeBase(), stringTable.heldLayouts(),
						layoutReaders(functions, hostImports.size()),
						WasmBulkRuntimeBuilder.layoutTests(hostImports.size()))
				: null;
		// The two questions the component wrapper asks of the program's names after the
		// module is shaken, answered here while the forms are still held.
		boolean errorOutputNamed = programUsesSymbol(program, LispNames.ERROR_OUTPUT_VAR)
				|| programUsesSymbol(program, LispNames.WARN) || programUsesSymbol(program, LispNames.WARN_INTERNAL);
		boolean fileStatNamed = programUsesSymbol(program, LispNames.FILE_STAT_INTERNAL);
		Set<Integer> literalGlobalSet = Set.copyOf(quoteGlobals.literalGlobalIndices());
		Generated result = new Generated(coreModule, true, hostImports.size(), caseFoldSegments, stringRanges,
				hostCellHooks, funcSizeNames, literalGlobalSet, keyedConstantsBase, keyedConstantsEnd,
				globalIndices.getOrDefault(LispNames.MV_SPILL, -1), runtimeFunctions(functions),
				valueDispatchers(tablesValues ? ladders : List.of(), missedIn, hostImports.size(), valueNumbers,
						callsByNumber, symfuncrefFuncIndex()),
				classifiers, searches, identities, operandOpGlobalIndex >= 0 ? FUNC_NTHCDR_STEP : FUNC_CDR, lister,
				siteBodies(functions, hostImports.size()), runOnce(functions, hostImports.size()),
				shifted(sized, hostImports.size()), componentImports, exportPlans, uncaughtReportPad, errorOutputNamed,
				fileStatNamed);
		// Nothing reads the forms any more: the optimizer and the wrapper work on the
		// module's bytes. Every retry the attempt loop makes is thrown while generating,
		// before this point, so the forms are handed back only here and the attempt
		// loop needs them no more.
		releaseForms(forms);
		return result;
	}

	/**
	 * Drops the program's forms from the holder and from what the thread keeps of them:
	 * the recorded positions ({@link SourceProvenance#releaseForms}) and the symbol
	 * census. The caller's own list is emptied by the holder's release.
	 */
	private static void releaseForms(ProgramForms forms) {
		forms.release();
		SourceProvenance.releaseForms();
		SymbolCensus.forget();
	}

	/**
	 * Optimizes the generated core module and wraps it in its component or module shape:
	 * what runs after generation, reading the module's bytes alone.
	 */
	private byte[] finishModule(Generated gen) {
		byte[] coreModule = gen.coreModule();
		if (!gen.ready()) {
			return coreModule;
		}
		int importShift = gen.importShift();
		Set<Integer> literalGlobals = gen.literalGlobals();
		if (this.component) {
			if (this.optimize.eliminatesDeadCode()) {
				coreModule = shakeCore(coreModule, gen.caseFoldSegments(), gen.stringRanges(), gen.hostCellHooks(),
						gen.funcSizeNames(), importShift, literalGlobals::contains, packsData(),
						this.optimize.prefersSizeOverSpeed(), gen.keyedConstantsBase(), gen.keyedConstantsEnd(),
						gen.mvSpillGlobal(), Objects.requireNonNull(gen.runtime()),
						Objects.requireNonNull(gen.dispatchers()), gen.classifiers(), gen.searches(), gen.identities(),
						gen.nthcdrStep(), gen.lister(), gen.siteBodies(), gen.runOnce(), gen.sized());
			}
			else if (gen.funcSizeNames() != null) {
				dumpFuncSizes(coreModule, gen.funcSizeNames(), importShift,
						am.ik.wasm.WasmSections.importedFunctionCount(coreModule), null);
			}
			CompileProgress.stage("wrapping the module as a component");
			if (this.serve) {
				// rontolisp:http-handler: wrap the core (which exports %http-dispatch)
				// into a wasi:http/handler@0.3 component (wasmtime serve). A program that
				// also fetches reaches http.lisp's client half through the same block --
				// serve and serve+fetch are ONE component shape.
				// A rontolisp:wit-import joins the fixed wasi:http surface as an extra
				// instance import (canon lower), so a handler's state can live in a real
				// store.
				// http.lisp's own wasi:http imports are part of the
				// FIXED
				// surface (the import block), so they must NOT be re-emitted as user
				// imports
				// (that double-declares their packages in the emitted WIT) -- only the
				// ADDITIONAL rontolisp:wit-import interfaces are (a served handler whose
				// state
				// lives in a real store: wasi:keyvalue joins as an extra instance
				// import).
				boolean narrow = this.optimize.eliminatesDeadCode();
				this.componentWit = WitEmitter.emit(WitEmitter.VARIANT_HTTP_SERVER, List.of(),
						WasmComponentBuilder.importedBy(coreModule,
								WasmServeComponentBuilder.additionalImports(gen.componentImports())),
						WasmServeComponentBuilder.wasiMembers(coreModule, gen.componentImports(), narrow));
				return shortNamed(WasmComponentBuilder.buildServe(coreModule, gen.componentImports(), narrow));
			}
			// Lift each wasm-export into a host-callable component-model export
			// (synchronous canon lift; WAVE-invokable) alongside wasi:cli/run. Scalar
			// exports lift with no canonical options; :string/:s-expr ones with the
			// canonical string options over the appended ABI helpers.
			List<WasmExportCompiler.Decl> componentExportDecls = new ArrayList<>();
			for (ExportPlan p : gen.exportPlans()) {
				// a resource's destructor is a core export the resource type names,
				// not a function the component lifts
				if (p.decl().destructorOf() == null) {
					componentExportDecls.add(p.decl());
				}
			}
			if (this.noWasi) {
				// --no-wasi: a REACTOR component that imports nothing -- no import
				// block, no adapter, no shared memory module, with or without
				// --optimize (the zero-import property is the flag's contract, not a
				// narrowing outcome). Its WIT world is the same empty world as the
				// --no-gc reactor's.
				this.componentWit = WitEmitter.emit(WitEmitter.VARIANT_REACTOR, componentExportDecls);
				return shortNamed(WasmComponentBuilder.buildReactor(coreModule, componentExportDecls));
			}
			// This is the non-serve component path (serve returned above), where
			// emitHttpImport is always false: rontolisp:fetch here is the http.lisp
			// library
			// over canon-lowered wasi:http user imports (the base variant), not the WAT
			// http-client blob.
			// An interface the block itself declares (wait.lisp's
			// wasi:clocks/monotonic-clock) is part of the fixed WASI surface, so the
			// emitted WIT must not re-declare it as a user import.
			// Under --optimize the fixed surface itself is narrowed to what the shaken
			// core still reaches, so the world must name only the interfaces, and of
			// each only the members, that survived -- the same set the builder prunes the
			// import block to.
			// One narrowing question the core module's bytes cannot answer: a file
			// descriptor is a VALUE there, so "can this program write fd 2" is decided
			// here. The reserved *error-output* handle is materialized by a read of that
			// variable, by warn's report, by the _start seed the variable's own binding
			// installs, and by the entry function's uncaught-condition landing pad (all
			// go through StreamDesignators.STANDARD_ERROR_HANDLE) -- so naming the two
			// source spellings covers the first three. The fourth is injected by the
			// compiler and its text is never in the program, but it catches by the tag:
			// a shaken module that has none has no pad left, which is every program
			// nothing is thrown in. --dynamic makes every symbol reachable at run time,
			// which no source scan can bound, so it keeps the wider surface.
			WasmComponentBuilder.Narrowing narrowing = new WasmComponentBuilder.Narrowing(
					this.optimize.eliminatesDeadCode(),
					this.dynamic || gen.uncaughtReportPad() && am.ik.wasm.WasmSections.hasTags(coreModule)
							|| gen.errorOutputNamed(),
					this.dynamic || gen.fileStatNamed());
			this.componentWit = WitEmitter.emit(
					this.reactor ? WitEmitter.VARIANT_BASE_REACTOR : WitEmitter.VARIANT_BASE, componentExportDecls,
					WasmComponentBuilder.importedBy(coreModule,
							WasmComponentBuilder.additionalImports(gen.componentImports())),
					WasmComponentBuilder.wasiMembers(coreModule, gen.componentImports(), narrowing));
			return shortNamed(WasmComponentBuilder.build(coreModule, componentExportDecls, gen.componentImports(),
					narrowing, !this.reactor));
		}
		if (this.optimize.eliminatesDeadCode()) {
			return shakeCore(coreModule, gen.caseFoldSegments(), gen.stringRanges(), gen.hostCellHooks(),
					gen.funcSizeNames(), importShift, literalGlobals::contains, packsData(),
					this.optimize.prefersSizeOverSpeed(), gen.keyedConstantsBase(), gen.keyedConstantsEnd(),
					gen.mvSpillGlobal(), Objects.requireNonNull(gen.runtime()),
					Objects.requireNonNull(gen.dispatchers()), gen.classifiers(), gen.searches(), gen.identities(),
					gen.nthcdrStep(), gen.lister(), gen.siteBodies(), gen.runOnce(), gen.sized());
		}
		if (gen.funcSizeNames() != null) {
			dumpFuncSizes(coreModule, gen.funcSizeNames(), importShift,
					am.ik.wasm.WasmSections.importedFunctionCount(coreModule), null);
		}
		return coreModule;
	}

	/**
	 * One dispatcher as {@code compile} built it: the function every call site names, its
	 * shape, and the page slots it was given.
	 *
	 * @param funcIndex the dispatcher's module function index (before host-import
	 * injection)
	 * @param arity the argument count (0 for the spread dispatcher)
	 * @param spread whether it is the spread dispatcher
	 * @param pageBase the module function index of its first page slot
	 * @param pages how many page slots it holds
	 */
	private record Ladder(int funcIndex, int arity, boolean spread, int pageBase, int pages) {

		Ladder withPages(int count) {
			return new Ladder(this.funcIndex, this.arity, this.spread, this.pageBase, count);
		}

	}

	/**
	 * The dispatchers over function values as the shake receives them, for the table the
	 * size levels call a callee of a fixed count through
	 * ({@code am.ik.wasm.WasmKeyedCallees}); none where no such table is planned.
	 *
	 * @param callers the per-arity dispatchers, each calling the callees of its own count
	 * @param readers the spread dispatcher and the function the others hand a callee they
	 * cannot serve to, which call none through the table
	 * @param values the numbers of the values the module can make
	 * @param byKey the functions that call one by its number
	 * @param funcref {@code _funcref}, whose value for a number they hand a dispatcher,
	 * or -1 where the module has none
	 */
	private record ValueDispatchers(int[] callers, int[] readers, java.util.BitSet values,
			List<am.ik.wasm.WasmKeyedCallees.ByKey> byKey, int funcref) {
	}

	private static ValueDispatchers valueDispatchers(List<Ladder> ladders, int missedIn, int importShift,
			java.util.BitSet values, List<am.ik.wasm.WasmKeyedCallees.ByKey> byKey, int funcref) {
		java.util.stream.IntStream readers = ladders.stream().filter(Ladder::spread).mapToInt(Ladder::funcIndex);
		if (missedIn >= 0 && !ladders.isEmpty()) {
			readers = java.util.stream.IntStream.concat(readers, java.util.stream.IntStream.of(missedIn));
		}
		return new ValueDispatchers(
				ladders.stream().filter(l -> !l.spread()).mapToInt(l -> l.funcIndex() + importShift).toArray(),
				readers.map(f -> f + importShift).toArray(), values,
				byKey.stream().map(caller -> caller.moved(f -> f + importShift)).toList(),
				funcref < 0 ? -1 : funcref + importShift);
	}

	// The page slots of a ladder: the pages it was built in, and as many as it can need
	// over the finished module's numbers.
	private static List<byte[]> pageSlots(WasmRuntimeBuilder.DispatchFunctions built, int slots) {
		List<byte[]> pages = new ArrayList<>(built.pages());
		while (pages.size() < slots) {
			pages.add(UNREACHABLE_BODY);
		}
		return pages;
	}

	/** Builds one {@link Ladder} over a funcId set. */
	@FunctionalInterface
	private interface LadderBuilder {

		/**
		 * The ladder over the funcIds.
		 * @param maxPages the pages it may take (a rebuild keeps the slots it was given),
		 * or -1 for any number
		 * @param routes the per-arity dispatchers the spread one may hand a list to, or
		 * {@code null}
		 * @param tabled whether the finished module tables the callees of a fixed count
		 * @param central whether the per-arity ones hand the spread one every call their
		 * table does not answer
		 * @param evaluates whether a value can be an interpreted closure
		 * @param numbers the number each function has as a value
		 * @param named whether {@code _lookup} finds a name
		 * @param missedIn the function a per-arity one hands a callee it cannot serve to,
		 * or -1 where it tells the callees' shapes itself
		 */
		WasmRuntimeBuilder.DispatchFunctions build(Ladder ladder, Set<Integer> dispatchable, int maxPages,
				java.util.@Nullable SortedSet<Integer> routes, boolean tabled, boolean central, boolean evaluates,
				WasmValueNumbers numbers, boolean named, int missedIn);

	}

	/**
	 * The function the per-arity dispatchers may hand a callee they cannot serve to
	 * ({@code WasmRuntimeBuilder.buildArityMissBody}).
	 *
	 * @param funcIndex its module function index
	 * @param report the report it makes, which names a callee by its funcId
	 * @param arityChkIndex {@code _arity_chk}'s, which alone reports a count besides the
	 * dispatchers, or -1
	 */
	private record Misses(int funcIndex, WasmRuntimeBuilder.ArityReport report, int arityChkIndex) {
	}

	/** The string data's segment, where the module has any, behind the two seed cells. */
	private static final int STRING_DATA_SEGMENT = 2;

	/**
	 * The bytes the shake may drop at one place of string data the pack takes: a hole of
	 * {@code DataPackSegments.CLUSTER_GAP} would part it, the pack takes one part, and
	 * two such places can be neighbours.
	 */
	private static final int LONGEST_HOLE = 1 << 14;

	/**
	 * One row of the {@code _lookup} registry.
	 *
	 * @param name the name it answers, as the program spells it
	 * @param funcId the function it answers
	 * @param entry the name in the string data
	 */
	private record RegistryRow(String name, int funcId, StringTable.StringEntry entry) {

		WasmFunctionNames.Name functionName() {
			return new WasmFunctionNames.Name(this.entry.offset(), this.entry.length(), this.funcId);
		}

	}

	// The names function values print as.
	private static List<WasmFunctionNames.Name> functionNames(SortedMap<Integer, StringTable.StringEntry> byFuncId) {
		return byFuncId.entrySet()
			.stream()
			.map(e -> new WasmFunctionNames.Name(e.getValue().offset(), e.getValue().length(), e.getKey()))
			.toList();
	}

	/**
	 * What decides which function holds a name the registry answers.
	 *
	 * @param anyNameArrives whether a run can produce a name this compile never sees
	 * spelled ({@code --dynamic}, a data evaluator)
	 * @param arrivesUnspelled the names it then can
	 * @param nameProducers the functions that produce one ({@link #nameProducers})
	 * @param symbolBuilders whether the program contains a symbol builder
	 * @param nameAsGiven whether one takes a name as a string spells it
	 * ({@code RuntimeNameProducers.anyNameAsGiven})
	 * @param setfNamesBuilt whether it maps a {@code (setf place)} list built at run time
	 * @param spelledLiterals the literal spellings Pass 2 emitted as runtime values
	 * @param writtenInternals the internal names the program's own source writes
	 * @param runTimeDispatchers {@code ShadowedBuiltins.runTimeNames}
	 */
	private record RowSpellings(boolean anyNameArrives, Predicate<String> arrivesUnspelled, Set<Integer> nameProducers,
			boolean symbolBuilders, boolean nameAsGiven, boolean setfNamesBuilt, Set<String> spelledLiterals,
			Set<String> writtenInternals, Map<String, WasmFunctionInfo> runTimeDispatchers) {

		/** Whether a run-time intern answers the row's name for its other spelling. */
		boolean takesOther(RegistryRow row) {
			return (this.anyNameArrives || this.symbolBuilders)
					&& DesignatorSpellings.functionTakesOther(row.name(), this.spelledLiterals, this.symbolBuilders,
							this.setfNamesBuilt, this.nameAsGiven, this.writtenInternals);
		}

		/**
		 * Whether one of the functions {@code kept} takes holds a symbol a run-time
		 * intern answers for its other spelling.
		 */
		boolean holdsTakingOther(WasmValueMakers valueMakers, java.util.function.IntPredicate kept) {
			return (this.anyNameArrives || this.symbolBuilders) && valueMakers.holdsSymbol(
					name -> DesignatorSpellings.symbolTakesOther(name, this.spelledLiterals, this.nameAsGiven), kept);
		}

		/**
		 * The functions one of which has to be kept for {@code _lookup} to be asked for
		 * {@code name}: those whose bodies hold a spelling of it, and those that produce
		 * a name that arrives without one.
		 */
		Set<Integer> askers(String name, WasmValueMakers valueMakers) {
			Set<Integer> units = new HashSet<>();
			if (this.arrivesUnspelled.test(name)) {
				units.addAll(this.nameProducers);
			}
			for (String spelling : DesignatorSpellings.all(name, this.symbolBuilders, this.setfNamesBuilt)) {
				units.addAll(valueMakers.spellers(spelling));
			}
			return units;
		}

	}

	/**
	 * What a module holds its function values' numbers in beside the ladders and the
	 * constants of its bodies, made under the funcIds.
	 *
	 * @param funcIds one past the last funcId
	 * @param defuns how many of them are a defun's, the first
	 * @param reported the funcIds a wrong-count report names a callee by
	 * @param report that report, whose text {@code _arity_message} opens, or {@code null}
	 * @param frames the functions {@code _uc_frame_p} answers for, or {@code null}
	 * @param funNames the names {@code _fun_name}'s table holds, by funcId
	 * @param nameRows the rows of that table and of {@code _lookup}'s
	 * @param funcref {@code _funcref}'s body for a table of a size, or {@code null}
	 * @param otherSpellingIntern {@code _intern_sym}'s body where a name may be handed to
	 * it with the other number of colons
	 * @param dataBase the address of the string data
	 */
	private record ValueTables(int funcIds, int defuns, Set<Integer> reported,
			WasmRuntimeBuilder.@Nullable ArityReport report, WasmUncaughtLocations.@Nullable Module frames,
			SortedMap<Integer, StringTable.StringEntry> funNames, WasmFunctionNames.Emitted nameRows,
			java.util.function.@Nullable IntFunction<byte[]> funcref,
			java.util.function.Supplier<byte[]> otherSpellingIntern, int dataBase, Map<Integer, Integer> cellRows,
			java.util.function.Function<String, WasmFunctionInfo> functions) {

		/**
		 * These tables in a module where a wrong count's shape can name only some
		 * callees.
		 * @param carried the funcIds one can carry
		 * @return the tables, whose report names no other callee
		 */
		ValueTables reporting(Set<Integer> carried) {
			Set<Integer> named = new java.util.TreeSet<>(this.reported);
			named.retainAll(carried);
			return new ValueTables(this.funcIds, this.defuns, named,
					this.report != null ? this.report.over(named) : null, this.frames, this.funNames, this.nameRows,
					this.funcref, this.otherSpellingIntern, this.dataBase, this.cellRows, this.functions);
		}

	}

	/**
	 * What {@link #narrowLadders} leaves.
	 *
	 * @param module the module, its ladders over the values a kept function makes and the
	 * values numbered from 0
	 * @param names the names of the functions {@code _lookup} and {@code _fun_name} read
	 * @param printed the ones {@code _fun_name} does
	 * @param values the numbers of the values the ladders are over
	 * @param tabled whether a table their number indexes can hold them
	 * @param byKey the functions that call one of them by its number
	 * @param missedIn the function the ladders hand a callee they cannot serve to, or -1
	 */
	private record NarrowedLadders(byte[] module, WasmFunctionNames names, List<StringTable.StringEntry> printed,
			java.util.BitSet values, boolean tabled, List<am.ik.wasm.WasmKeyedCallees.ByKey> byKey, int missedIn) {

		NarrowedLadders callingByKey(List<am.ik.wasm.WasmKeyedCallees.ByKey> callers) {
			return new NarrowedLadders(this.module, this.names, this.printed, this.values, this.tabled, callers,
					this.missedIn);
		}

		NarrowedLadders missingIn(int function) {
			return new NarrowedLadders(this.module, this.names, this.printed, this.values, this.tabled, this.byKey,
					function);
		}

	}

	/**
	 * Rebuilds the dispatch ladders over the funcIds a KEPT function makes. A funcId
	 * joins {@code valueFuncIds} wherever its {@code (lambda ...)} / {@code #'name} is
	 * compiled -- in a body the shake then drops too -- and its arm's {@code call} would
	 * keep the callee, and all it reaches, for a value nothing can make. The tree shaker
	 * answers which values the module makes when an arm is followed only once a reached
	 * function makes its value ({@code WasmTreeShaker.valueReach}); the makers are
	 * {@link WasmValueMakers}' credits, plus for a name-registry row every function
	 * spelling its name (the symbol {@code _lookup} is asked for is a literal one of them
	 * holds) or producing names the program does not spell. A row no reached function can
	 * hand a symbol for is dead with its arm, and {@code _lookup} is the stub when every
	 * row is.
	 *
	 * <p>
	 * The values left are numbered from 0 ({@link WasmValueNumbers}): the ladders are
	 * built over the numbers, the constants of the bodies are given them, and so is what
	 * else holds one ({@link ValueTables}).
	 *
	 * <p>
	 * A rebuilt ladder takes the page slots it was given, which are as many as its
	 * numbers can need; a slot it leaves over gets an {@code unreachable} body, which the
	 * shake drops. Every other index, type and section is untouched.
	 *
	 * <p>
	 * {@code _apply} calls {@code _eval} for an interpreted closure and {@code _store}
	 * for a place that is no variable. {@code _eval} alone makes the one and hands on the
	 * other, so where no other function the module reaches calls it, those two do not
	 * either: they and the ladders are rebuilt without it, and the shake drops it with
	 * what its table of macros reaches.
	 * @param unevaluated the bodies those two take in a module that evaluates no form, by
	 * function; empty where the module has no {@code _eval}
	 * @return the module, its functions' names and the numbers
	 */
	private NarrowedLadders narrowLadders(byte[] coreModule, List<Ladder> ladders, LadderBuilder ladderBuilder,
			@Nullable Misses misses, Set<Integer> dispatchable, WasmValueMakers valueMakers,
			Set<Integer> registryFuncIds, List<RegistryRow> registryRows, RowSpellings rowSpellings,
			List<DefunDecl> defuns, List<LambdaInfo> lambdaDecls, StringTable stringTable, ValueTables tables,
			Map<Integer, byte[]> unevaluated) {
		if (ladders.isEmpty() && registryRows.isEmpty() && unevaluated.isEmpty() && tables.reported().isEmpty()) {
			Map<Integer, byte[]> rebuilt = new HashMap<>();
			if (rowSpellings.holdsTakingOther(valueMakers, unit -> true)) {
				rebuilt.put(FUNC_INTERN_SYM, tables.otherSpellingIntern().get());
			}
			return numberValues(coreModule, dispatchable, rebuilt,
					names(dispatchable, new java.util.BitSet(), true, tables), stringTable, tables, false);
		}
		Set<Integer> dispatchers = new HashSet<>();
		for (Ladder ladder : ladders) {
			dispatchers.add(ladder.funcIndex());
			for (int page = 0; page < ladder.pages(); page++) {
				dispatchers.add(ladder.pageBase() + page);
			}
		}
		Map<Integer, Integer> targetValues = new HashMap<>();
		Map<Integer, Set<Integer>> makers = new HashMap<>();
		Set<Integer> alwaysMade = new HashSet<>();
		int userBase = userFuncBase();
		Map<Integer, List<String>> dispatcherNames = new HashMap<>();
		rowSpellings.runTimeDispatchers()
			.forEach((name, fi) -> dispatcherNames.computeIfAbsent(fi.funcId(), k -> new ArrayList<>()).add(name));
		for (int funcId : dispatchable) {
			if (funcId < defuns.size()) {
				targetValues.put(userBase + funcId, funcId);
				if (registryFuncIds.contains(funcId)) {
					Set<Integer> units = new HashSet<>(rowSpellings.askers(defuns.get(funcId).name, valueMakers));
					for (String name : dispatcherNames.getOrDefault(funcId, List.of())) {
						units.addAll(rowSpellings.askers(name, valueMakers));
					}
					for (int unit : units) {
						if (unit == WasmValueMakers.UNATTRIBUTED) {
							alwaysMade.add(funcId);
						}
						else {
							makers.computeIfAbsent(unit, k -> new HashSet<>()).add(funcId);
						}
					}
				}
			}
		}
		for (LambdaInfo lambda : lambdaDecls) {
			if (dispatchable.contains(lambda.funcId())) {
				targetValues.put(lambda.funcIndex(), lambda.funcId());
			}
		}
		for (Map.Entry<Integer, Set<Integer>> made : valueMakers.makers().entrySet()) {
			for (int unit : made.getValue()) {
				if (unit == WasmValueMakers.UNATTRIBUTED) {
					alwaysMade.add(made.getKey());
				}
				else {
					makers.computeIfAbsent(unit, k -> new HashSet<>()).add(made.getKey());
				}
			}
		}
		am.ik.wasm.WasmTreeShaker.ValueCalls calls = new am.ik.wasm.WasmTreeShaker.ValueCalls(dispatchers, targetValues,
				makers, alwaysMade);
		Map<Integer, byte[]> rebuilt = new HashMap<>(unevaluated);
		am.ik.wasm.WasmTreeShaker.ValueReach reach = am.ik.wasm.WasmTreeShaker.valueReach(coreModule, rebuilt, calls);
		boolean evaluates = !unevaluated.isEmpty() && reach.reached().contains(FUNC_EVAL);
		if (evaluates) {
			rebuilt.clear();
			reach = am.ik.wasm.WasmTreeShaker.valueReach(coreModule, rebuilt, calls);
		}
		else {
			stringTable.releaseEvaluatorNames();
		}
		Set<Integer> reachedFunctions = reach.reached();
		java.util.BitSet deadRows = new java.util.BitSet();
		boolean otherSpellings = rowSpellings.holdsTakingOther(valueMakers, reachedFunctions::contains);
		for (int row = 0; row < registryRows.size(); row++) {
			boolean hit = reachedFunctions.contains(FUNC_LOOKUP)
					&& rowSpellings.askers(registryRows.get(row).name(), valueMakers)
						.stream()
						.anyMatch(unit -> unit == WasmValueMakers.UNATTRIBUTED || reachedFunctions.contains(unit));
			deadRows.set(row, !hit);
			otherSpellings |= hit && rowSpellings.takesOther(registryRows.get(row));
		}
		Set<Integer> live = new HashSet<>(dispatchable);
		live.retainAll(reach.made());
		if (Boolean.getBoolean("rontolisp.debug.dispatchgate")) {
			reportMadeValues(live, makers, alwaysMade, userBase, defuns, lambdaDecls);
		}
		// The per-arity dispatchers the spread one may hand a list to (buildDispatch's
		// routes): the ones the module reaches as built, its spread dispatcher handing
		// nothing to them. A route to one only dead code calls would bring it back, and
		// every function it calls (the Clack Workers +120 KB).
		java.util.SortedSet<Integer> routes = new java.util.TreeSet<>();
		boolean applies = false;
		for (Ladder ladder : ladders) {
			boolean reached = reachedFunctions.contains(ladder.funcIndex());
			applies |= ladder.spread() && reached;
			if (!ladder.spread() && ladder.arity() <= MAX_CALLABLE_ARITY && reached) {
				routes.add(ladder.arity());
			}
		}
		// The shape of a wrong count carries a value left, or a callee some function left
		// checks a count in the name of: the report names no other.
		Set<Integer> carried = valueMakers.reported(reachedFunctions::contains);
		carried.addAll(live);
		ValueTables left = tables.reporting(carried);
		WasmFunctionNames names = names(live, deadRows, reachedFunctions.contains(FUNC_FUN_NAME), left);
		WasmValueNumbers numbers = names.numbers();
		// The numbers left are what the size levels' table is indexed by.
		boolean tabled = this.optimize.prefersSizeOverSpeed() && am.ik.wasm.WasmKeyedCallees.fits(live.size());
		// An apply the module runs keeps the spread dispatcher and every callee it can
		// name: the per-arity ones then hand it what their table does not answer. Where
		// none runs, that hand-over would bring all of them back.
		boolean central = tabled && applies && !routes.isEmpty();
		int interned = stringTable.entries().size();
		int missedIn = -1;
		if (misses != null && tabled && !central) {
			List<Integer> counts = ladders.stream()
				.filter(ladder -> !ladder.spread() && reachedFunctions.contains(ladder.funcIndex())
						&& WasmRuntimeBuilder.reportsCount(ladder.arity(), defuns, lambdaDecls, live))
				.map(Ladder::arity)
				.toList();
			if (MISS_ARM_BYTES * WasmRuntimeBuilder.repeatedMissShapes(counts, defuns, lambdaDecls,
					live) > MISS_FUNCTION_BYTES + counts.size()) {
				missedIn = misses.funcIndex();
				WasmRuntimeBuilder.ArityReport report = misses.report().numbered(numbers);
				if (!reachedFunctions.contains(misses.arityChkIndex())) {
					// Nothing else makes the report then.
					report.sharedAt(-1);
				}
				rebuilt.put(missedIn,
						WasmRuntimeBuilder.buildArityMissBody(defuns, lambdaDecls, live, numbers, report));
			}
		}
		for (Ladder ladder : ladders) {
			WasmRuntimeBuilder.DispatchFunctions built = ladderBuilder.build(ladder, live, ladder.pages(),
					ladder.spread() && !routes.isEmpty() ? routes : null, tabled, central, evaluates, numbers,
					names.finds(), missedIn);
			if (built.pages().size() > ladder.pages()) {
				throw new IllegalStateException(
						"a narrowed dispatch ladder takes " + built.pages().size() + " pages of " + ladder.pages());
			}
			rebuilt.put(ladder.funcIndex(), built.body());
			for (int page = 0; page < ladder.pages(); page++) {
				rebuilt.put(ladder.pageBase() + page,
						page < built.pages().size() ? built.pages().get(page) : UNREACHABLE_BODY);
			}
		}
		// The cells that are fewer bytes as the elements of one array
		// (WasmFunctionCells.numbered).
		WasmFunctionCells.@Nullable Numbered cells = tabled
				? numberedCells(coreModule, tables, live, registryRows, deadRows, reachedFunctions, numbers) : null;
		if (cells != null) {
			coreModule = am.ik.wasm.WasmReferences.replace(coreModule, symfuncrefFuncIndex(), cells.values(),
					cells.reads(), cells.sites());
			rebuilt.putAll(cells.bodies());
		}
		if (stringTable.entries().size() != interned) {
			// The data section is written: a string new here would have no bytes.
			throw new IllegalStateException("a narrowed dispatch ladder interned a string the full one did not");
		}
		if (otherSpellings) {
			rebuilt.put(FUNC_INTERN_SYM, left.otherSpellingIntern().get());
		}
		NarrowedLadders narrowed = numberValues(coreModule, live, rebuilt, names, stringTable, left, tabled)
			.missingIn(missedIn);
		return cells != null ? narrowed.callingByKey(cells.callers()) : narrowed;
	}

	/**
	 * An arm of a shape a finished dispatcher of the size levels cannot serve: the test
	 * of the callee's type, the branches and the shape.
	 */
	private static final int MISS_ARM_BYTES = 17;

	/**
	 * What {@code _arity_miss} has to save: its frame, its reading of the callee's number
	 * and the calls of it.
	 */
	private static final int MISS_FUNCTION_BYTES = 40;

	private WasmFunctionCells.@Nullable Numbered numberedCells(byte[] coreModule, ValueTables tables, Set<Integer> live,
			List<RegistryRow> registryRows, java.util.BitSet deadRows, Set<Integer> reached, WasmValueNumbers numbers) {
		if (!this.functionCells.canNumber()) {
			return null;
		}
		Map<Integer, Integer> named = new HashMap<>();
		for (int row = 0; row < registryRows.size(); row++) {
			if (!deadRows.get(row)) {
				RegistryRow kept = registryRows.get(row);
				named.merge(kept.entry().offset(), kept.funcId(), (one, other) -> one.equals(other) ? one : -1);
			}
		}
		int globals = 1 + tables.cellRows().values().stream().mapToInt(Integer::intValue).max().orElse(-1);
		return this.functionCells.numbered(new WasmFunctionCells.Finished(tables.cellRows(),
				name -> tables.functions().apply(name).funcIndex(), name -> tables.functions().apply(name).funcId(),
				live::contains, offset -> named.getOrDefault(offset, -1), reached::contains,
				am.ik.wasm.WasmReferences.count(coreModule, globals, symfuncrefFuncIndex(), reached::contains),
				numbers));
	}

	// The names of the functions left, and with them the numbers of the values left: the
	// functions with a name first, in the order the names ask for, then every other by
	// its funcId.
	private WasmFunctionNames names(Set<Integer> live, java.util.BitSet deadRows, boolean prints, ValueTables tables) {
		WasmFunctionNames.Packing packing = !packsData() ? WasmFunctionNames.Packing.NONE
				: this.optimize.prefersSizeOverSpeed() ? WasmFunctionNames.Packing.BY_BLOCKS
						: WasmFunctionNames.Packing.BY_BYTES;
		return WasmFunctionNames.least(tables.nameRows(), deadRows, functionNames(printed(live, tables)), prints,
				packing, tables.reported(), first -> {
					Set<Integer> order = new LinkedHashSet<>(first);
					order.retainAll(live);
					order.addAll(new java.util.TreeSet<>(live));
					return WasmValueNumbers.of(tables.funcIds(), order, tables.reported());
				});
	}

	// The names the values left print as.
	private static SortedMap<Integer, StringTable.StringEntry> printed(Set<Integer> live, ValueTables tables) {
		SortedMap<Integer, StringTable.StringEntry> printed = new TreeMap<>(tables.funNames());
		printed.keySet().retainAll(live);
		return printed;
	}

	/**
	 * Gives the values left their numbers, wherever the module holds one.
	 * @param coreModule the module
	 * @param live the values some kept function makes
	 * @param bodies the ladders' bodies over those numbers, by function
	 * @param names the names of the functions, and the numbers
	 * @param tables what else holds a number
	 * @param tabled whether a table indexed by them can hold the values
	 */
	private NarrowedLadders numberValues(byte[] coreModule, Set<Integer> live, Map<Integer, byte[]> bodies,
			WasmFunctionNames names, StringTable stringTable, ValueTables tables, boolean tabled) {
		WasmValueNumbers numbers = names.numbers();
		if (tables.report() != null) {
			bodies.put(arityMessageFuncIndex(),
					WasmRuntimeBuilder.buildArityMessageBody(tables.report().numbered(numbers)));
		}
		if (tables.frames() != null) {
			WasmUncaughtLocations.numberFrames(tables.frames(), live, numbers, bodies);
		}
		if (tables.funcref() != null) {
			int boxes = 0;
			for (int funcId : live) {
				if (funcId < tables.defuns()) {
					boxes = Math.max(boxes, numbers.of(funcId) + 1);
				}
			}
			bodies.put(symfuncrefFuncIndex(), tables.funcref().apply(boxes));
		}
		bodies.put(FUNC_LOOKUP, names.lookupBody());
		bodies.put(FUNC_FUN_NAME, names.funNameBody(stringTable));
		Map<Integer, byte[]> data = new HashMap<>();
		names.data().forEach((address, bytes) -> data.put(address - tables.dataBase(), bytes));
		java.util.BitSet values = new java.util.BitSet();
		live.forEach(funcId -> values.set(numbers.of(funcId)));
		byte[] module = am.ik.wasm.WasmLateConstants.resolve(coreModule, bodies, numbers);
		return new NarrowedLadders(am.ik.wasm.WasmSections.overwriteData(module, STRING_DATA_SEGMENT, data), names,
				List.copyOf(printed(live, tables).values()), values, tabled, List.of(), -1);
	}

	/**
	 * The {@code -Drontolisp.debug.dispatchgate} report: which function holds each arm.
	 */
	private static void reportMadeValues(Set<Integer> live, Map<Integer, Set<Integer>> makers, Set<Integer> alwaysMade,
			int userBase, List<DefunDecl> defuns, List<LambdaInfo> lambdaDecls) {
		Map<Integer, String> functions = new HashMap<>();
		Map<Integer, String> values = new HashMap<>();
		for (int i = 0; i < defuns.size(); i++) {
			functions.put(userBase + i, defuns.get(i).name);
			values.put(i, defuns.get(i).name);
		}
		for (LambdaInfo lambda : lambdaDecls) {
			functions.put(lambda.funcIndex(), lambda.methodName());
			values.put(lambda.funcId(), lambda.methodName());
		}
		functions.put(FUNC_LOOKUP, "_lookup");
		functions.put(FUNC_START, "_start");
		for (int value : new java.util.TreeSet<>(live)) {
			List<String> by = new ArrayList<>();
			if (alwaysMade.contains(value)) {
				by.add("every module");
			}
			makers.forEach((fn, made) -> {
				if (made.contains(value)) {
					by.add(functions.getOrDefault(fn, String.valueOf(fn)));
				}
			});
			by.sort(null);
			System.err
				.println("[dispatch-gate] made\t" + values.getOrDefault(value, String.valueOf(value)) + "\tby\t" + by);
		}
	}

	/** A body that only traps: valid under every function type. */
	static final byte[] UNREACHABLE_BODY = { 0, Instruction.UNREACHABLE, Instruction.END };

	// The import-slot ordinal of a $sched builtin field.
	private static int schedOrdinal(Map<String, Integer> importSlotIndex, String field) {
		return Objects.requireNonNull(importSlotIndex.get(WasmComponentImportCompiler.SCHED_MODULE + "\0" + field));
	}

	// The import-slot ordinals of an interface's waitable-set built-ins and its
	// subtask.drop, which every interface binding an async call or built-in imports.
	private static WasmComponentImportCompiler.WaitOrdinals waitOrdinals(Map<String, Integer> importSlotIndex,
			String module) {
		java.util.function.ToIntFunction<String> ordinal = field -> Objects
			.requireNonNull(importSlotIndex.get(module + "\0" + field));
		return new WasmComponentImportCompiler.WaitOrdinals(
				ordinal.applyAsInt(WasmComponentImportCompiler.FIELD_WAITABLE_SET_NEW),
				ordinal.applyAsInt(WasmComponentImportCompiler.FIELD_WAITABLE_SET_WAIT),
				ordinal.applyAsInt(WasmComponentImportCompiler.FIELD_WAITABLE_SET_DROP),
				ordinal.applyAsInt(WasmComponentImportCompiler.FIELD_WAITABLE_JOIN),
				ordinal.applyAsInt(WasmComponentImportCompiler.FIELD_SUBTASK_DROP),
				importSlotIndex.getOrDefault(module + "\0" + WasmComponentImportCompiler.FIELD_THREAD_YIELD, -1));
	}

	/**
	 * Whether the finished module's initial memory is packed ({@code WasmDataPack}): for
	 * every target that is not a served component, which is instantiated per request
	 * batch and would pay the decoding each time. A {@code --no-wasi} module (a Worker)
	 * packs too, and so does a served component at {@code --optimize=closed}: raw bytes
	 * are what its size is asked in, and the pack saves a fifth to half of them while
	 * gzip grows a few percent.
	 */
	private boolean packsData() {
		return !this.serve || closedService();
	}

	/**
	 * A finished component with the names its core modules are wired together by, which
	 * nothing outside it reads, as short as they go; at {@code --optimize=off} as it is.
	 */
	private byte[] shortNamed(byte[] component) {
		return this.optimize.eliminatesDeadCode() ? ComponentCoreNames.shorten(component) : component;
	}

	// -Drontolisp.wasm.debug-func-sizes (the wasm twin of
	// rontolisp.jvm.debug-method-sizes): dump every SHIPPED function's code-entry size
	// with its final index and the Lisp definition (or runtime helper) it came from.
	static boolean debugFuncSizes() {
		return System.getProperty("rontolisp.wasm.debug-func-sizes") != null;
	}

	/**
	 * Pre-injection function index to human-readable label, for {@link #dumpFuncSizes}:
	 * the {@code FUNC_*} runtime helper constants (via reflection over this class's own
	 * fields -- a debug aid, so a native image that strips the metadata just degrades to
	 * positional labels), the dispatch ladder, and every user defun / lambda / top-level
	 * chunk by its Lisp-derived name.
	 */
	private static Map<Integer, String> funcSizeNames(Map<String, WasmFunctionInfo> functions,
			List<LambdaInfo> lambdaDecls, int dispatchPageFuncBase, int dispatchPageCount, int funcrefFuncIndex) {
		Map<Integer, String> names = new HashMap<>();
		if (funcrefFuncIndex >= 0) {
			names.put(funcrefFuncIndex, "_funcref");
		}
		for (java.lang.reflect.Field f : WasmLispCompiler.class.getDeclaredFields()) {
			if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) && f.getType() == int.class
					&& f.getName().startsWith("FUNC_")) {
				try {
					names.put(f.getInt(null), f.getName());
				}
				catch (IllegalAccessException ex) {
					// a missing label only degrades the dump
				}
			}
		}
		for (int a = 0; a <= MAX_CALLABLE_ARITY; a++) {
			names.put(FUNC_DISPATCH_BASE + a, "_dispatch_" + a);
		}
		names.put(FUNC_DISPATCH_SPREAD, "_dispatch_spread");
		for (WasmFunctionInfo fi : functions.values()) {
			names.put(fi.funcIndex(), fi.name());
		}
		for (LambdaInfo li : lambdaDecls) {
			names.put(li.funcIndex(), li.methodName());
		}
		for (int i = 0; i < dispatchPageCount; i++) {
			names.put(dispatchPageFuncBase + i, "_dispatch_page_" + i);
		}
		return names;
	}

	private static final String WIT_ERROR_CLASS_NAME = PackageRegistry.qualify(LispNames.RONTOLISP_PKG,
			LispNames.WIT_ERROR);

	/** The index of a function the program signals its raw failures by. */
	private static int rawFailure(String member, Map<String, WasmFunctionInfo> functions, WasmDesignatorFlow flow) {
		WasmFunctionInfo signal = java.util.Objects
			.requireNonNull(functions.get(PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, member)));
		flow.isCalledWithAnything(signal);
		return signal.funcIndex();
	}

	/**
	 * Tree-shake the core module, dumping per-function sizes when the debug flag asks.
	 */
	private static byte[] shakeCore(byte[] coreModule,
			List<am.ik.wasm.WasmTreeShaker.OwnedDataSegment> caseFoldSegments,
			List<am.ik.wasm.WasmTreeShaker.DroppableDataRange> stringRanges,
			List<am.ik.wasm.WasmTreeShaker.HostCellHook> hostCellHooks, @Nullable Map<Integer, String> funcNames,
			int importShift, java.util.function.IntPredicate literalGlobals, boolean packData, boolean prefersSize,
			int keyedConstantsBase, int keyedConstantsEnd, int mvSpillGlobal, java.util.function.IntPredicate runtime,
			ValueDispatchers dispatchers, Map<Integer, am.ik.wasm.WasmRefTypeFolder.Classifier> classifiers,
			Map<Integer, am.ik.wasm.WasmRefTypeFolder.Search> searches,
			am.ik.wasm.WasmRefTypeFolder.@Nullable Identities identities, int nthcdrStep, int lister, int[] siteBodies,
			java.util.BitSet runOnce, java.util.BitSet sized) {
		CompileProgress.stage("optimizing WebAssembly");
		measured("generated", coreModule);
		// The functions the module has as the passes below receive it: one past them is a
		// function a pass made.
		int emitted = am.ik.wasm.WasmSections.functionCount(coreModule);
		// The type-test fold first, then the call redirection through the forwarders it
		// leaves, then the adjacent-instruction peepholes: all three rewrite bodies in
		// place and renumber nothing, so the segment and range claims above still speak
		// in the module's indices, and the reachability shake then drops what the folded
		// branches and the bypassed hops stopped calling (.kb/wasm-ref-type-fold.md).
		String coreDump = System.getProperty("rontolisp.wasm.debug-core");
		if (coreDump != null) {
			// -Drontolisp.wasm.debug-core=<path>: the core module as the shake path
			// receives
			// it (host imports injected, nothing folded or dropped yet), for driving the
			// passes below by hand.
			try {
				java.nio.file.Files.write(java.nio.file.Path.of(coreDump), coreModule);
				StringBuilder claims = new StringBuilder();
				for (am.ik.wasm.WasmTreeShaker.OwnedDataSegment owned : caseFoldSegments) {
					claims.append("segment ")
						.append(owned.segmentIndex())
						.append(' ')
						.append(Arrays.toString(owned.ownerFuncIndices()))
						.append('\n');
				}
				for (am.ik.wasm.WasmTreeShaker.DroppableDataRange range : stringRanges) {
					claims.append("range ")
						.append(range.segmentIndex())
						.append(' ')
						.append(range.start())
						.append(' ')
						.append(range.end())
						.append(' ')
						.append(range.probeStart())
						.append(' ')
						.append(range.probeEnd());
					int @Nullable [] readers = range.readerFuncIndices();
					if (readers != null) {
						claims.append(" readers ").append(Arrays.toString(readers));
					}
					claims.append('\n');
				}
				java.nio.file.Files.writeString(java.nio.file.Path.of(coreDump + ".claims.txt"), claims.toString());
			}
			catch (java.io.IOException ex) {
				throw new java.io.UncheckedIOException(ex);
			}
		}
		// First the quoted data and the function values made of constants alone, each its
		// global's initializer instead of what the first site stores
		// (.kb/optimize-dead-code-elimination.md, "An object an initializer makes"): the
		// fold reads more off such a global.
		coreModule = pass(coreModule, m -> am.ik.wasm.WasmConstantGlobals.initialize(m, prefersSize));
		// At the size level the steps of an nthcdr by a literal count are a call of the
		// walk in a module that has it anyway (.kb/cons-access-runtime.md): in front of
		// the fold, which fits a body to what its callers hand it.
		if (prefersSize) {
			coreModule = pass(coreModule,
					m -> am.ik.wasm.WasmRepeatedCalls.count(m, nthcdrStep + importShift, FUNC_NTHCDR + importShift));
			// The index a vector is listed by steps where it stands in a module that has
			// the generic difference for nothing else (.kb/seq-conversion-runtime.md,
			// "The list of a vector at the size level").
			coreModule = pass(coreModule,
					m -> am.ik.wasm.WasmIndexSteps.inPlace(m, FUNC_RAT_SUB + importShift, lister));
		}
		// A literal's global is assigned by the start function, _lit_init, before any
		// body reads it: the fold takes the string it holds for what a read answers. And
		// a type test that is a call the fold decides as the type tests it stands for.
		coreModule = pass(coreModule,
				m -> am.ik.wasm.WasmRefTypeFolder.fold(m, literalGlobals, classifiers, searches, identities));
		coreModule = pass(coreModule, am.ik.wasm.WasmCallForwarding::redirect);
		// A literal read in one place that runs once, or on the way to a throw, is built
		// there (.kb/wasm-gc-strings.md, "A literal is one object"): behind the fold,
		// which retires readers.
		coreModule = pass(coreModule,
				m -> am.ik.wasm.WasmColdLiterals.build(m, literalGlobals, FUNC_STR_BUILD + importShift, runOnce::get));
		// The fold retires readers; what they read goes before the peepholes collect the
		// values it stored.
		coreModule = pass(coreModule, am.ik.wasm.WasmWriteOnlyGlobals::rewrite);
		// Then the adjacent-instruction peepholes, over the bodies those two leave: the
		// emitter's own store/load pairs and statement-position values, plus the
		// `i32.const; drop` / `ref.null; drop` debris the fold makes of a folded
		// argument, and a t/nil box (_t_sym is a pure non-null producer: the symbol it
		// lazily builds is what every other consumer calls for itself) that its
		// consumer only tests for nil. Before the move below, so a body it shrinks can
		// still fit the move's budget.
		coreModule = pass(coreModule, m -> am.ik.wasm.WasmPeephole.rewrite(m, peepholePureNonNullCalls(importShift)));
		// Then the stores to the multiple-value channel no read can see: a tail's clear
		// where no consumer's producer reaches the function, a cleanup's save and restore
		// where nothing reads what it restores (.kb/multiple-values.md, "A store no
		// consumer reads"). In front of the move, whose budget a shorter body meets.
		if (mvSpillGlobal >= 0) {
			coreModule = pass(coreModule, m -> am.ik.wasm.WasmDeadGlobalStores.drop(m, mvSpillGlobal));
		}
		// What is written for its bytes, every function at the size levels and at the
		// speed levels those that declare speed 0: there a local's null test whose null a
		// call answers -- a Java dereference, (or x (%java-npe)) -- is a call of a
		// function testing its parameter (.kb/optimize-dead-code-elimination.md, "A null
		// test a call answers"), a frame more on every dereference. In front of the sink,
		// which takes the tees nothing reads any more.
		boolean sizes = prefersSize || !sized.isEmpty();
		if (sizes) {
			java.util.function.IntPredicate small = prefersSize ? f -> true : sized::get;
			coreModule = pass(coreModule, m -> am.ik.wasm.WasmNullTests.outline(m, small));
			// And a trusted integer read with its two traps, one function a reader
			// and width (.kb/wasm-int-fusion.md, "The size level: the smaller
			// emission of each site").
			coreModule = pass(coreModule, m -> am.ik.wasm.WasmCheckedReads.outline(m, small));
		}
		// Then an operand computed into a local ahead of the ones in front of it,
		// computed where it is taken (.kb/optimize-dead-code-elimination.md, "The order
		// of the operands"): here for the budgets of the move, and again over what the
		// move leaves.
		coreModule = pass(coreModule, m -> am.ik.wasm.WasmOperandOrder.order(m, true));
		// Then the single-call-site move, which needs all of those in front of it (the
		// fold is what leaves a helper with one caller) and the shake behind it (it
		// unreferences the callee rather than deleting it). The case-fold owners and the
		// reader-owned blobs' readers are pinned: their claims name them by index, so a
		// moved body would take the table with it
		// (.kb/optimize-dead-code-elimination.md).
		Set<Integer> pinnedSet = new java.util.TreeSet<>();
		for (am.ik.wasm.WasmTreeShaker.OwnedDataSegment owned : caseFoldSegments) {
			for (int owner : owned.ownerFuncIndices()) {
				pinnedSet.add(owner);
			}
		}
		for (am.ik.wasm.WasmTreeShaker.DroppableDataRange range : stringRanges) {
			int @Nullable [] readers = range.readerFuncIndices();
			if (readers != null) {
				for (int reader : readers) {
					pinnedSet.add(reader);
				}
			}
		}
		int[] pinned = pinnedSet.stream().mapToInt(Integer::intValue).toArray();
		// At the size level the functions the constants' merge below makes one of in
		// fewer bytes stay (.kb/optimize-dead-code-elimination.md, "The single-call-site
		// move").
		coreModule = prefersSize
				? pass(coreModule, m -> am.ik.wasm.WasmInliner.inlineForSize(m, pinned, dispatchers.callers()))
				: pass(coreModule, m -> am.ik.wasm.WasmInliner.inline(m, pinned, among(siteBodies)));
		// Then the single-use local sink, over the residue the move's argument hand-over
		// and the emitter's own temporaries leave: a function's own locals only, so it
		// is invisible to every index-addressed claim the shake reads.
		coreModule = pass(coreModule, m -> am.ik.wasm.WasmLocalSink.sink(m, true));
		// Then the peepholes again, over what the passes since the first left: a getter
		// whose clear of the multiple-value channel no read saw is one pure value now,
		// and a call of it whose value is dropped goes (a Java volatile field's lock).
		coreModule = pass(coreModule, m -> am.ik.wasm.WasmPeephole.rewrite(m, peepholePureNonNullCalls(importShift)));
		// Then the parameters no body reads, with the argument each call pushes for them:
		// a defun's closure environment, which every direct call passes as ref.null. In
		// front of the shake, which drops the types the trimmed functions stopped naming.
		coreModule = pass(coreModule, am.ik.wasm.WasmUnusedParams::drop);
		// Then the calls through the forwarders again: a defun that only hands its
		// parameters on is one now that neither it nor its target takes an environment
		// (.kb/wasm-ref-type-fold.md, "What follows it").
		coreModule = pass(coreModule, am.ik.wasm.WasmCallForwarding::redirect);
		// At the size level, the functions the same but for their integer constants are
		// one body taking those constants (.kb/optimize-dead-code-elimination.md,
		// "Functions the same but for constants, one body"), in front of the shake, which
		// drops the ones no call names any more. The ones the claims above and the
		// literal table below name by index stay as they are; a function made here is
		// the runtime's where one it holds the body of is.
		int build = FUNC_STR_BUILD + importShift;
		int counted = FUNC_STR_LIT + importShift;
		java.util.function.IntPredicate runtimeOrHeld = runtime;
		int emittedOrHeld = emitted;
		if (prefersSize) {
			byte[] beforeConstant = coreModule;
			am.ik.wasm.WasmConstantParams.Merged merged = pass(beforeConstant,
					m -> am.ik.wasm.WasmConstantParams.merge(m,
							f -> f == build || f == counted || pinnedSet.contains(f), dispatchers.callers()),
					new am.ik.wasm.WasmConstantParams.Merged(beforeConstant, new int[0][]));
			coreModule = merged.module();
			int[][] members = merged.members();
			java.util.BitSet runtimeHeld = new java.util.BitSet();
			for (int i = 0; i < members.length; i++) {
				for (int m : members[i]) {
					if (m >= emitted ? runtimeHeld.get(m - emitted) : runtime.test(m - importShift)) {
						runtimeHeld.set(i);
					}
				}
				if (funcNames != null) {
					int first = members[i][0] - importShift;
					funcNames.put(emitted + i - importShift,
							funcNames.getOrDefault(first, "_func_" + first) + "%constants");
				}
			}
			runtimeOrHeld = f -> f + importShift >= emitted ? runtimeHeld.get(f + importShift - emitted)
					: runtime.test(f);
			emittedOrHeld = emitted + members.length;
		}
		// The functions nothing reaches go first: over the ones left, a try_table nothing
		// is thrown in is a block and the code no path reaches goes with the values made
		// for nobody (.kb/optimize-dead-code-elimination.md, "The shake, twice"). Then
		// the shake again, which decides the data by what is left.
		am.ik.wasm.WasmTreeShaker.ShakeResult reached = am.ik.wasm.WasmTreeShaker.shakeWithRemap(coreModule, List.of(),
				List.of(), hostCellHooks);
		measured("reached", reached.module());
		CompileProgress.stage("simplifying the functions the program reaches");
		int @Nullable [] kept = reached.funcRemap();
		java.util.BitSet pure = new java.util.BitSet();
		for (int f : finished(peepholePureNonNullCalls(importShift), emitted, kept)) {
			pure.set(f);
		}
		byte[] swept = pass(reached.module(), am.ik.wasm.WasmWriteOnlyGlobals::rewrite);
		swept = pass(swept, m -> am.ik.wasm.WasmIdleHandlers.drop(m, WasmLispCompiler::onlyReturns));
		swept = pass(swept, am.ik.wasm.WasmDeadEnds::mark);
		swept = pass(swept, am.ik.wasm.WasmUntargetedBlocks::unwrap);
		swept = pass(swept, am.ik.wasm.WasmLocalSink::sink);
		swept = pass(swept, m -> am.ik.wasm.WasmPeephole.rewrite(m, pure::get));
		// Last, over the shaken bodies, the locals: the ones of a type never live at once
		// share a slot (Ctx.allocTemp never recycles one, and V8's baseline compiler
		// takes a time of the locals times the blocks open; .kb/startup-image.md, "The
		// first request"), then a function with more than 128 locals gets its one-byte
		// indices for the locals it uses most. Both inside each function, so they can
		// follow everything that reads function indices or moves bodies between them.
		am.ik.wasm.WasmTreeShaker.ShakeResult res = am.ik.wasm.WasmTreeShaker.shakeWithRemap(swept,
				caseFoldSegments.stream()
					.map(owned -> new am.ik.wasm.WasmTreeShaker.OwnedDataSegment(owned.segmentIndex(),
							finished(owned.ownerFuncIndices(), kept)))
					.toList(),
				am.ik.wasm.WasmTreeShaker.DroppableDataRange.renumbered(stringRanges,
						readers -> finished(readers, kept)),
				hostCellHooks);
		// At the size level, over the shaken bodies, a helper call under the operator
		// register -- set before the call, cleared after -- is a call of a function of
		// the helper's type doing all three, one per helper and operator, as the JVM's
		// wrappers are (.kb/optimize-dead-code-elimination.md, "A call under the operator
		// register"): a frame more on a generic call, so not at the speed level. It
		// appends functions and renumbers none.
		// Then the boxed fixnum constants the shaken module builds over and over, each an
		// immutable global of the module, in front of the index order that gives them
		// their one-byte indices (.kb/optimize-dead-code-elimination.md, "A constant
		// once").
		byte[] shortened = pass(res.module(), am.ik.wasm.WasmLateConstants::shorten);
		// At the size level, a vector of function values, whose numbers follow one
		// another, is a call of a function that counts
		// (.kb/optimize-dead-code-elimination.md, "The numbers of the function values"):
		// in front of the runs below, which would take each value on its own.
		byte[] countedModule = pass(shortened, m -> prefersSize ? am.ik.wasm.WasmCountedArrays.count(m) : m);
		byte[] hoisted = pass(countedModule, am.ik.wasm.WasmSharedConstants::hoist);
		// Then the top-level copies a local's reads need not keep
		// (.kb/optimize-dead-code-elimination.md, "A copy the forward propagation
		// takes").
		byte[] copied = pass(hoisted, am.ik.wasm.WasmLocalCopies::eliminate);
		// Then an inline slot read's miss takes the value its cast failed on, with the
		// reader's environment push gone from between the two (.kb/defstruct.md, "A call
		// of a predicate or a reader is the primitive"): behind the copies, one of which
		// a re-read that a local keeps is.
		copied = pass(copied, am.ik.wasm.WasmCastMisses::rewrite);
		// Then the order of the operands again, at the size level behind the runs.
		if (!prefersSize) {
			copied = pass(copied, m -> am.ik.wasm.WasmOperandOrder.order(m, false));
		}
		// Then a local that keeps a reference while it is tested for null, as the branch
		// that keeps it on the stack (.kb/optimize-dead-code-elimination.md, "A null test
		// as the branch"): in front of the merge, which gives such a local other values.
		copied = pass(copied, am.ik.wasm.WasmNullBranches::rewrite);
		int @Nullable [] remap = composed(kept, res.funcRemap());
		if (sizes) {
			java.util.function.IntPredicate small = prefersSize ? f -> true : finished(sized, remap)::get;
			copied = pass(copied, m -> am.ik.wasm.WasmBracketedCalls.outline(m, small));
		}
		if (!prefersSize) {
			// At the speed levels an integer a body has as a number and another reads as
			// one is handed on as the number: an argument, an answer, a local's value
			// (.kb/wasm-unboxed-locals.md, "An integer handed on as a number"). In front
			// of the outline, whose sites it takes away and makes.
			int numbers = finished(FUNC_INT_NEW + importShift, remap);
			copied = pass(copied, m -> am.ik.wasm.WasmRawIntegers.rewrite(m, numbers));
			// Then a trusted integer read keeps its i31 arm where it
			// stands and calls one function a struct and width for a boxed integer, a
			// value a call made (.kb/wasm-int-fusion.md, "The size level: the smaller
			// emission of each site"): over the shaken module, whose sites are the
			// ones that stay.
			copied = pass(copied, am.ik.wasm.WasmBoxedReads::outline);
		}
		// Then the stores no path reads (.kb/optimize-dead-code-elimination.md, "A store
		// no path reads"), each of which would keep its local's slot from the locals live
		// there.
		byte[] shaken = pass(copied, am.ik.wasm.WasmLocalSink::sink);
		shaken = pass(shaken, am.ik.wasm.WasmLocalCoalesce::coalesce);
		shaken = pass(shaken, am.ik.wasm.WasmLocalOrder::reorder);
		// At the size level, the arms of a dispatch that are the same but for a constant
		// are one reading it from the static data by the key
		// (.kb/optimize-dead-code-elimination.md, "The constants of a dispatch's arms, a
		// table by the key"): a load and a call more there, so not at the speed level.
		// In front of the pack, which takes the tables with the rest.
		if (prefersSize) {
			shaken = pass(shaken,
					m -> am.ik.wasm.WasmKeyedConstants.table(m, keyedConstantsBase, keyedConstantsEnd, packData));
		}
		// Then the ladders -- a dispatcher's, a table's over keys --, over the bodies the
		// shake made one of: what their arms all read first read once in front of the
		// blocks, and the arms that are the same instructions one
		// (.kb/optimize-dead-code-elimination.md, "A ladder's arms").
		shaken = pass(shaken, am.ik.wasm.WasmLadderArms::rewrite);
		// Then the start function's literals as a table, over the finished module: the
		// shake has taken the dead ones whole (.kb/wasm-gc-strings.md, "A literal is one
		// object").
		int finalBuild = remap == null ? build : remap[build];
		int finalCounted = remap == null ? counted : remap[counted];
		shaken = pass(shaken, m -> am.ik.wasm.WasmLiteralTable.rewrite(m,
				f -> f >= 0 && (f == finalBuild || f == finalCounted), prefersSize));
		measured("simplified", shaken);
		if (packData) {
			CompileProgress.stage("packing the data");
			// Last, the initial memory packed: the active data segments one passive
			// segment of LZ77 sequences the start function writes back first
			// (.kb/optimize-dead-code-elimination.md, "The initial memory, packed").
			// At the size levels the Huffman-coded stream competes and the smaller raw
			// module wins; the default level keeps LZ4.
			shaken = pass(shaken, m -> am.ik.wasm.WasmDataPack.pack(m, prefersSize));
			measured("with its data packed", shaken);
		}
		int @Nullable [] finalRemap = remap;
		if (prefersSize) {
			CompileProgress.stage("sharing repeated code");
			// At the size level the indices by use here already, for the passes that
			// weigh an index by its bytes.
			am.ik.wasm.WasmIndexOrder.Reordered ordered = am.ik.wasm.WasmIndexOrder.reorder(shaken);
			shaken = ordered.module();
			finalRemap = composed(finalRemap, ordered.funcRemap());
			// Then, over the ordered module, the functions the same but for
			// what their instructions push or name are one body taking those operands
			// (.kb/optimize-dead-code-elimination.md, "Functions the same but for their
			// operands, one body"), where that saves more than the runs behind it would.
			int @Nullable [] mergedFrom = finalRemap;
			java.util.function.IntPredicate wholeBefore = keptWhole(mergedFrom, importShift, emittedOrHeld,
					runtimeOrHeld);
			am.ik.wasm.WasmOperandParams.Merged merged = pass(shaken,
					m -> am.ik.wasm.WasmOperandParams.mergeAhead(m, finished(FUNC_START + importShift, mergedFrom),
							finished(dispatchers.callers(), mergedFrom), wholeBefore),
					new am.ik.wasm.WasmOperandParams.Merged(shaken, null, wholeSet(shaken, wholeBefore)));
			finalRemap = composed(finalRemap, merged.funcRemap());
			// Then the runs of instructions the module repeats, each a function that is
			// called where one stood (.kb/optimize-dead-code-elimination.md, "A run of
			// instructions, once"): a frame more there, so not at the speed level, and
			// not in the runtime's functions nor in the ones the passes in front of the
			// shake made, which every path of a program runs through, but for their cold
			// code.
			int @Nullable [] outlineFrom = finalRemap;
			am.ik.wasm.WasmOutliner.Outlined outlined = pass(merged.module(),
					m -> am.ik.wasm.WasmOutliner.outline(m, merged.whole()::get, finished(runOnce, outlineFrom)::get),
					new am.ik.wasm.WasmOutliner.Outlined(merged.module(), null, new java.util.BitSet()));
			shaken = outlined.module();
			measured("with its repeated code shared", shaken);
			finalRemap = composed(finalRemap, outlined.funcRemap());
			// Then the calls that box a function's last argument pass the i32, the callee
			// boxing it (.kb/optimize-dead-code-elimination.md, "A boxed last argument,
			// boxed by the callee"), behind the runs, which take such calls as they
			// are. A stub, a call more, stands only in front of the program's own
			// functions, as a run; what the pass appends takes the indices its calls
			// earn.
			java.util.function.IntPredicate whole = keptWhole(finalRemap, importShift, emittedOrHeld, runtimeOrHeld);
			java.util.BitSet runs = outlined.made();
			byte[] unboxed = pass(shaken, m -> am.ik.wasm.WasmI31Arguments.unbox(m, f -> !whole.test(f)));
			if (unboxed != shaken) {
				am.ik.wasm.WasmIndexOrder.Reordered again = am.ik.wasm.WasmIndexOrder.reorder(unboxed);
				shaken = again.module();
				finalRemap = composed(finalRemap, again.funcRemap());
				runs = finished(runs, again.funcRemap());
			}
			// Then the single-call-site move again, whatever the size of the body, no
			// pass behind it making one of two (.kb/optimize-dead-code-elimination.md,
			// "The single-call-site move"): not into the runtime's functions, which every
			// path of a program runs through, but for an id test, a few instructions
			// that stood in line there, and not where the tables below read. Into a run
			// too: what a run alone calls it calls wherever it stood.
			int @Nullable [] movesFrom = finalRemap;
			java.util.function.IntPredicate stays = keptWhole(movesFrom, importShift, emittedOrHeld, runtimeOrHeld);
			java.util.BitSet taking = runs;
			java.util.BitSet idTests = new java.util.BitSet();
			for (int f : finished(WasmBulkRuntimeBuilder.idTests(importShift), movesFrom)) {
				idTests.set(f);
			}
			byte[] moved = pass(shaken,
					m -> am.ik.wasm.WasmInliner.inlineLast(m,
							finished(java.util.stream.IntStream
								.concat(Arrays.stream(dispatchers.callers()), Arrays.stream(dispatchers.readers()))
								.toArray(), movesFrom),
							f -> stays.test(f) && !taking.get(f), idTests::get,
							among(finished(siteBodies, movesFrom))));
			if (moved != shaken) {
				// As behind the first one: an argument handed over in a local goes where
				// the body reads it, and a body's null tests stand in its caller's
				// frames.
				byte[] refined = pass(moved, am.ik.wasm.WasmLocalSink::sink);
				refined = pass(refined, am.ik.wasm.WasmLocalCopies::eliminate);
				refined = pass(refined, am.ik.wasm.WasmNullBranches::rewrite);
				refined = pass(refined, am.ik.wasm.WasmLocalCoalesce::coalesce);
				shaken = pass(refined, am.ik.wasm.WasmLocalOrder::reorder);
			}
		}
		CompileProgress.stage("shortening the code");
		// Every level's last step: the code behind a call that does not come back
		// (.kb/optimize-dead-code-elimination.md, "A call that does not come back") or a
		// transfer and the blocks no branch names, which the folds above leave, and what
		// the blocks gone from between them make adjacent
		// (.kb/optimize-dead-code-elimination.md, "Code no path reaches, and blocks no
		// branch names"). A run executes no more for it, so not only at the size level;
		// in place, renumbering nothing.
		shaken = pass(shaken, am.ik.wasm.WasmDeadEnds::mark);
		shaken = pass(shaken, am.ik.wasm.WasmUntargetedBlocks::unwrap);
		if (prefersSize) {
			// At the size level, behind all of those: the dispatchers over function
			// values call a callee of their own count through a table its funcId indexes
			// (.kb/optimize-dead-code-elimination.md, "The callees of function values,
			// a table by funcId"), then a dispatch whose arms each leave the function is
			// one call through a table of functions, an arm a slot
			// (.kb/optimize-dead-code-elimination.md, "The arms of a dispatch, a table
			// of functions"). An indirect call where a branch and a direct one stood, so
			// not at the speed level; and behind the passes that read no table.
			int @Nullable [] tableFrom = finalRemap;
			shaken = pass(shaken, m -> am.ik.wasm.WasmKeyedCallees.table(m, finished(dispatchers.callers(), tableFrom),
					finished(dispatchers.readers(), tableFrom), dispatchers.values(),
					finishedCallers(dispatchers.byKey(), tableFrom), finished(dispatchers.funcref(), tableFrom)));
			shaken = pass(shaken, m -> am.ik.wasm.WasmTabledArms.table(m, finished(sized, tableFrom)::get));
			// Then the arms of the dispatches left as branches that are the same but for
			// a function, one naming it by that table
			// (.kb/optimize-dead-code-elimination.md, "The functions of a dispatch's
			// arms, a table by the key").
			shaken = pass(shaken, am.ik.wasm.WasmKeyedFunctions::table);
			// Then the tables of labels still there, over keys far apart mostly the
			// default's, in the parts that say something
			// (.kb/optimize-dead-code-elimination.md, "A table of labels in parts"): a
			// comparison more a part, so not at the speed level.
			shaken = pass(shaken, am.ik.wasm.WasmTableParts::cut);
		}
		// Then the locals those left written and read once or stored where no path reads
		// them, and what stands at the end of a body's frames, in fewer bytes
		// (.kb/optimize-dead-code-elimination.md, "The end of a frame"): behind the
		// tables, which read an arm by the `return` it ends in.
		shaken = pass(shaken, am.ik.wasm.WasmLocalSink::sink);
		shaken = pass(shaken, am.ik.wasm.WasmFrameEnds::shorten);
		// Then what every call of a function does -- the same argument, the same
		// instructions around it --, done by the function, and its parameters in the
		// order its calls compute them in (.kb/optimize-dead-code-elimination.md, "What
		// every call of a function does"): it runs no more for it, so not only at the
		// size level.
		shaken = pass(shaken, am.ik.wasm.WasmCallSites::absorb);
		if (prefersSize) {
			// Then the operands' merge again.
			int @Nullable [] mergeFrom = finalRemap;
			am.ik.wasm.WasmOperandParams.Merged merged = pass(shaken,
					m -> am.ik.wasm.WasmOperandParams.merge(m, finished(FUNC_START + importShift, mergeFrom)),
					new am.ik.wasm.WasmOperandParams.Merged(shaken, null, new java.util.BitSet()));
			shaken = merged.module();
			finalRemap = composed(finalRemap, merged.funcRemap());
		}
		// Then the adjacent-instruction peepholes over the finished bodies: what those
		// make adjacent, a constant boxed at every call and unboxed by the callee, and
		// the tests, whose shapes no pass reads any more
		// (.kb/optimize-dead-code-elimination.md, "The adjacent-instruction peepholes").
		// Behind the merge, to which a number pushed wide and narrowed is the operand it
		// is where it is pushed wide alone.
		shaken = pass(shaken, am.ik.wasm.WasmPeephole::finish);
		if (!prefersSize) {
			// At the speed levels: a null test and a failed cast a call that does not
			// come back answers leave for one landing a body, where the sites pay for
			// it (.kb/optimize-dead-code-elimination.md, "The misses of a body, one
			// landing"). The size levels' sites are calls already.
			shaken = pass(shaken, am.ik.wasm.WasmMissLandings::rewrite);
		}
		// Then what a body computes again is computed once: a test of an instance's class
		// by its layout's address, and any value every path to it has computed -- an
		// instance's slots, a number, its box and what a box holds, two boxes of one
		// number being one to a program (.kb/eq-numbers.md). Behind the runs the size
		// levels share, which a value kept in a local would part. The blocks whose
		// branches all went with them go (.kb/optimize-dead-code-elimination.md, "A field
		// tested again, read once" and "A value computed again, computed once").
		shaken = pass(shaken, am.ik.wasm.WasmFieldsOnce::rewrite);
		int boxer = finished(FUNC_INT_NEW + importShift, finalRemap);
		shaken = pass(shaken, m -> am.ik.wasm.WasmValuesOnce.rewrite(m, boxer));
		shaken = pass(shaken, am.ik.wasm.WasmUntargetedBlocks::unwrap);
		// Then the ends of the frames once more, which those left other than they found
		// them (.kb/optimize-dead-code-elimination.md, "The end of a frame").
		shaken = pass(shaken, am.ik.wasm.WasmFrameEnds::shorten);
		// Then the locals: the ones that merge and those reads made share the slots of
		// the ones never live with them, as every other local does.
		shaken = pass(shaken, am.ik.wasm.WasmLocalCoalesce::coalesce);
		shaken = pass(shaken, am.ik.wasm.WasmLocalOrder::reorder);
		// Then what stands in front of a frame, the frame's parameter: a value every way
		// into a loop stores, one both ways out of a condition load first, and one
		// stored there (.kb/optimize-dead-code-elimination.md, "A value a frame takes").
		// Behind the passes that read an instruction next to the load it takes.
		shaken = pass(shaken, am.ik.wasm.WasmFrameParams::enter);
		if (prefersSize) {
			// Then the literals the finished bodies read in many places, a global each
			// again (.kb/wasm-gc-strings.md, "A literal is one object").
			shaken = pass(shaken, am.ik.wasm.WasmLiteralArray::settle);
		}
		// Then the constants again: the bodies' passes took places of the boxed ones that
		// have a global away and left the arguments written out, and none reads the
		// numbers behind this. Not the integers at the speed levels: an engine has one in
		// the instruction that takes it.
		shaken = pass(shaken, m -> am.ik.wasm.WasmSharedConstants.settle(m, prefersSize));
		// Last, the indices themselves: what the code names most takes the indices a
		// one-byte LEB128 holds, and a type nothing names goes
		// (.kb/optimize-dead-code-elimination.md, "The indices by use").
		am.ik.wasm.WasmIndexOrder.Reordered last = am.ik.wasm.WasmIndexOrder.reorder(shaken);
		shaken = last.module();
		finalRemap = composed(finalRemap, last.funcRemap());
		if (!prefersSize) {
			// At the speed levels, over the ordered module, the runs of its cold code, of
			// its misses and of the functions that declare speed 0, each a function that
			// is called where one stood (.kb/optimize-dead-code-elimination.md, "A run of
			// instructions, once"): a frame more on the way to a throw, in what runs once
			// and behind a type test that failed, none where one held.
			int @Nullable [] asideFrom = finalRemap;
			am.ik.wasm.WasmOutliner.Outlined outlined = pass(shaken,
					m -> am.ik.wasm.WasmOutliner.outlineAside(m, finished(sized, asideFrom)::get,
							finished(runOnce, asideFrom)::get),
					new am.ik.wasm.WasmOutliner.Outlined(shaken, null, new java.util.BitSet()));
			shaken = outlined.module();
			finalRemap = composed(finalRemap, outlined.funcRemap());
		}
		if (funcNames != null) {
			dumpFuncSizes(shaken, funcNames, importShift, reached.importedFunctionCount(), finalRemap);
		}
		measured("optimized", shaken);
		return shaken;
	}

	/** Tells how large the module {@link #shakeCore} works on is by now. */
	private static void measured(String how, byte[] module) {
		CompileProgress.detail(() -> am.ik.wasm.WasmSections.functionCount(module) + " functions in " + module.length
				+ " bytes " + how);
	}

	// A pass of one module for another: where it throws a defect, the module it was given
	// stands (.kb/optimize-dead-code-elimination.md, "A body a pass leaves alone").
	private static byte[] pass(byte[] module, java.util.function.Function<byte[], byte[]> work) {
		return am.ik.wasm.WasmBodyRefusal.pass(module, work::apply);
	}

	// A pass of one module for a result, with what stands for the module it leaves as it
	// was: the input module or what the pass answers for it.
	private static <T> T pass(byte[] module, java.util.function.Function<byte[], T> work, T kept) {
		return am.ik.wasm.WasmBodyRefusal.attempt(kept, () -> work.apply(module));
	}

	// The functions a predicate holds of, as the operand parameters' merge keeps them.
	private static java.util.BitSet wholeSet(byte[] module, java.util.function.IntPredicate whole) {
		java.util.BitSet kept = new java.util.BitSet();
		for (int f = 0; f < am.ik.wasm.WasmSections.functionCount(module); f++) {
			if (whole.test(f)) {
				kept.set(f);
			}
		}
		return kept;
	}

	// The shared bodies whose sites the program's forms count, dead ones too: with one
	// site left, that site holds it (.kb/clos.md, "MOP boundary";
	// .kb/adjustable-arrays.md, "What an element access costs").
	private static int[] siteBodies(Map<String, WasmFunctionInfo> functions, int importShift) {
		IntStream runtime = IntStream.of(FUNC_BULK_BASE + WasmBulkRuntimeBuilder.VECTOR_SET);
		IntStream library = Stream.of(LispNames.CLASS_DESIGNATOR_RUNTIME, LispNames.CLASS_OF_RUNTIME)
			.map(functions::get)
			.filter(Objects::nonNull)
			.mapToInt(WasmFunctionInfo::funcIndex);
		return IntStream.concat(runtime, library).map(f -> f + importShift).toArray();
	}

	// The functions that make an instance of a layout out of a table in the data
	// (StringTable.pinLayoutRecord).
	private static Set<Integer> layoutReaders(Map<String, WasmFunctionInfo> functions, int importShift) {
		Set<Integer> readers = new HashSet<>();
		readers.add(FUNC_RD_STRUCT + importShift);
		for (WasmFunctionInfo fi : functions.values()) {
			if (fi.name().startsWith(LispNames.STARTUP_IMAGE_PREFIX)) {
				readers.add(fi.funcIndex() + importShift);
			}
		}
		return readers;
	}

	// The functions that run once: the top level, and what initializes a Java program's
	// classes.
	private static java.util.BitSet runOnce(Map<String, WasmFunctionInfo> functions, int importShift) {
		java.util.BitSet once = new java.util.BitSet();
		once.set(FUNC_START + importShift);
		functions.forEach((name, fi) -> {
			if (LispNames.isJavaInitialization(name)) {
				once.set(fi.funcIndex() + importShift);
			}
		});
		return once;
	}

	// Functions by the compiler's own indices, by the ones the module's imports make
	// theirs.
	private static java.util.BitSet shifted(java.util.BitSet functions, int importShift) {
		java.util.BitSet moved = new java.util.BitSet();
		functions.stream().map(f -> f + importShift).forEach(moved::set);
		return moved;
	}

	private static java.util.function.IntPredicate among(int[] functions) {
		return f -> Arrays.stream(functions).anyMatch(g -> g == f);
	}

	// The functions of the module as the shake received it, by the index the finished
	// module gives them; one the shake dropped is left out.
	private static int[] finished(int[] functions, int @Nullable [] remap) {
		return Arrays.stream(functions).map(f -> finished(f, remap)).filter(f -> f >= 0).toArray();
	}

	// Those of the first so many functions a predicate holds of.
	private static int[] finished(java.util.function.IntPredicate functions, int count, int @Nullable [] remap) {
		return finished(java.util.stream.IntStream.range(0, count).filter(functions).toArray(), remap);
	}

	// Whether a function import comes back by its answer or not at all: WASI's do, but
	// for the one that ends the program, which a JavaScript host may answer by throwing.
	private static boolean onlyReturns(String module, String field) {
		return module.equals(WASI_PREVIEW1_MODULE) && !field.equals("proc_exit");
	}

	private static List<am.ik.wasm.WasmKeyedCallees.ByKey> finishedCallers(
			List<am.ik.wasm.WasmKeyedCallees.ByKey> callers, int @Nullable [] remap) {
		return callers.stream().map(caller -> caller.moved(f -> finished(f, remap))).toList();
	}

	private static java.util.BitSet finished(java.util.BitSet functions, int @Nullable [] remap) {
		java.util.BitSet now = new java.util.BitSet();
		Arrays.stream(finished(functions.stream().toArray(), remap)).forEach(now::set);
		return now;
	}

	// One of them, -1 where the shake dropped it or there was none.
	private static int finished(int function, int @Nullable [] remap) {
		return remap == null || function < 0 ? function : function < remap.length ? remap[function] : -1;
	}

	/**
	 * The runtime's functions, by the index the compiler gives them: its own, in front of
	 * the first user function, and the ones a start-up image is made again with, which
	 * the front end splices into the program ({@link LispNames#STARTUP_IMAGE_PREFIX}).
	 */
	private java.util.function.IntPredicate runtimeFunctions(Map<String, WasmFunctionInfo> functions) {
		int userBase = userFuncBase();
		java.util.BitSet spliced = new java.util.BitSet();
		for (WasmFunctionInfo fi : functions.values()) {
			if (fi.name().startsWith(LispNames.STARTUP_IMAGE_PREFIX)) {
				spliced.set(fi.funcIndex());
				if (fi.entryIndex() >= 0) {
					spliced.set(fi.entryIndex());
				}
			}
		}
		return f -> f < userBase || spliced.get(f);
	}

	/**
	 * The functions whose bodies stay as they are, by the index the finished module gives
	 * them: the runtime's, and the ones a pass made, which no index of the emitted module
	 * maps to. A function whose body a user function and a runtime one share stays whole.
	 * @param remap the emitted module's function indices to the finished one's, or null
	 * where they are the same
	 * @param importShift the imports in front of the compiler's own indices
	 * @param emitted the functions of the emitted module, imports included
	 * @param runtime whether a function, by the compiler's index, is the runtime's
	 */
	static java.util.function.IntPredicate keptWhole(int @Nullable [] remap, int importShift, int emitted,
			java.util.function.IntPredicate runtime) {
		java.util.BitSet user = new java.util.BitSet();
		for (int pre = importShift; pre < emitted; pre++) {
			int now = remap == null ? pre : pre < remap.length ? remap[pre] : -1;
			if (now >= 0 && !runtime.test(pre - importShift)) {
				user.set(now);
			}
		}
		for (int pre = 0; pre < emitted; pre++) {
			int now = remap == null ? pre : pre < remap.length ? remap[pre] : -1;
			if (now >= 0 && (pre < importShift || runtime.test(pre - importShift))) {
				user.clear(now);
			}
		}
		return f -> !user.get(f);
	}

	// The shake's renumbering followed by the index order's; a function the shake did
	// not renumber keeps its index into the second.
	private static int @Nullable [] composed(int @Nullable [] shake, int @Nullable [] order) {
		if (order == null) {
			return shake;
		}
		if (shake == null) {
			return order;
		}
		int[] out = new int[shake.length];
		for (int i = 0; i < shake.length; i++) {
			out[i] = shake[i] < 0 ? -1 : order[shake[i]];
		}
		return out;
	}

	/**
	 * Walks the finished module's code section and prints one stderr line per function,
	 * largest first: {@code [func-size] <bytes>\t<final index>\t<name>}. Sizes are the
	 * post-shake code-entry sizes, so they are the artifact's actual bytes; names come
	 * from {@link #funcSizeNames} joined through the shaker's index remap.
	 */
	private static void dumpFuncSizes(byte[] module, Map<Integer, String> funcNames, int importShift,
			int importedBefore, int @Nullable [] funcRemap) {
		int importedAfter = importedBefore;
		int[] preOfFinal = null;
		if (funcRemap != null) {
			importedAfter = 0;
			for (int i = 0; i < importedBefore; i++) {
				if (funcRemap[i] >= 0) {
					importedAfter++;
				}
			}
			// Several pre indices can share one final index (identical bodies fold to a
			// survivor); the first -- the survivor -- names the shared body.
			preOfFinal = new int[funcRemap.length];
			Arrays.fill(preOfFinal, -1);
			for (int pre = 0; pre < funcRemap.length; pre++) {
				if (funcRemap[pre] >= 0 && preOfFinal[funcRemap[pre]] < 0) {
					preOfFinal[funcRemap[pre]] = pre;
				}
			}
		}
		record Row(int size, int finalIndex, String name) {
		}
		List<Row> rows = new ArrayList<>();
		int[] p = { 8 };
		while (p[0] < module.length) {
			int id = module[p[0]++] & 0xFF;
			int size = readLebU32(module, p);
			int end = p[0] + size;
			if (id == 10) {
				int count = readLebU32(module, p);
				for (int i = 0; i < count; i++) {
					int bodySize = readLebU32(module, p);
					int finalIndex = importedAfter + i;
					int pre = preOfFinal == null ? finalIndex
							: finalIndex < preOfFinal.length ? preOfFinal[finalIndex] : -1;
					// A function a pass behind the shake appended has no index before it.
					String name = pre < 0 ? "_appended_" + finalIndex
							: funcNames.getOrDefault(pre - importShift, "_func_" + (pre - importShift));
					rows.add(new Row(bodySize, finalIndex, name));
					p[0] += bodySize;
				}
				break;
			}
			p[0] = end;
		}
		rows.sort((a, b) -> Integer.compare(b.size(), a.size()));
		long total = 0;
		for (Row row : rows) {
			total += row.size();
			System.err.println("[func-size] " + row.size() + "\t" + row.finalIndex() + "\t" + row.name());
		}
		System.err.println("[func-size] total " + total + " bytes in " + rows.size() + " functions");
	}

	private static int readLebU32(byte[] bytes, int[] p) {
		int result = 0;
		int shift = 0;
		while (true) {
			int b = bytes[p[0]++] & 0xFF;
			result |= (b & 0x7F) << shift;
			if ((b & 0x80) == 0) {
				return result;
			}
			shift += 7;
		}
	}

	static boolean hasDoubleLiteral(List<LispVal> args) {
		for (int i = 1; i < args.size(); i++) {
			if (containsDouble(args.get(i))) {
				return true;
			}
		}
		return false;
	}

	/** The forms whose value is an integer whatever their argument types. */
	private static final java.util.Set<String> INTEGER_VALUED_FORMS = java.util.Set.of(LispNames.ROUND,
			LispNames.TRUNCATE, LispNames.FLOOR, LispNames.CEILING);

	static boolean containsDouble(LispVal val) {
		if (val instanceof LispDouble) {
			return true;
		}
		if (val instanceof LispCons cons) {
			// A rounding form yields an integer whatever its argument types, so a
			// double literal inside it must not drag the ENCLOSING arithmetic onto
			// the double path: (- 0 (round (* v 100.0))) is integer work.
			if (cons.car() instanceof LispSymbol head && INTEGER_VALUED_FORMS.contains(head.name())) {
				return false;
			}
			for (LispVal element : cons.toList()) {
				if (containsDouble(element)) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The operators this backend's {@code _rat_*} helpers answer a float for as soon as
	 * one operand is one -- each one's float arm unconditionally boxes the f64 result, so
	 * a tree over them with a proven-double operand inside is itself a proven double (or
	 * a signal, never a non-double value).
	 */
	private static final java.util.Set<String> CONTAGIOUS_ARITHMETIC_FORMS = java.util.Set.of(LispNames.ADD,
			LispNames.SUB, LispNames.MUL, LispNames.DIV, LispNames.MOD, LispNames.REM);

	/**
	 * True when {@code val}'s VALUE is proven to be a double, unlike
	 * {@link #containsDouble}, which only asks whether a double literal occurs anywhere
	 * in the subtree. That guess only picks the sites worth a look: converting an operand
	 * the guess did not prove turns an exact value into a float, so {@code + - * /} fold
	 * exactly ahead of the first operand proven here, and {@code (- x)}, {@code (/ x)},
	 * {@code abs} and {@code random} take their {@code f64} path only for an operand
	 * proven here. Nor is it a basis for choosing a comparison's path: a float beside an
	 * exact number compares exact values (the float's exact binary value, as
	 * {@code rational} answers it), so coercing the exact side through f64 rounds a near
	 * tie to equality -- {@code (= 0.6666666666666666 2/3)} must be NIL, not T. The
	 * comparison and min/max call sites therefore take the unboxed f64 path only when
	 * BOTH operands prove double here (the JVM backend's {@code isDefinitelyDouble}
	 * distinction, {@code .kb/jvm-double-arithmetic.md}); anything else goes through
	 * {@code _rat_cmp_bits}, whose float-vs-exact arm is exact. Recursion is bounded to
	 * {@link #CONTAGIOUS_ARITHMETIC_FORMS} -- true contagion, not a guess -- and never
	 * crosses into an arbitrary call (whose return type this pass cannot see) or into
	 * {@code min}/{@code max} themselves (whose result is exactly one operand, so the
	 * same ambiguity). A syntactically visible complex anywhere in the tree disqualifies
	 * it outright (the {@code DoubleValuedForms.certainlyDouble} gate): complex
	 * arithmetic steers to the {@code _c*} helpers and answers a complex, not a double.
	 * @param val the expression tree
	 * @return true only when val is guaranteed to evaluate to a double
	 */
	static boolean isDefinitelyDouble(LispVal val) {
		return isDefinitelyDouble(val, leaf -> false);
	}

	/**
	 * {@link #isDefinitelyDouble(LispVal)} where what the scope's declarations prove a
	 * double is one too ({@link WasmDeclaredDoubles#proves}): a variable declared a
	 * float, an element read of an array declared to hold doubles.
	 * @param val the expression tree
	 * @param declared whether a variable, or a form that is no arithmetic, is a double by
	 * the declarations in the scope compiled
	 * @return true only when val is guaranteed to evaluate to a double
	 */
	static boolean isDefinitelyDouble(LispVal val, java.util.function.Predicate<LispVal> declared) {
		if (val instanceof LispDouble) {
			return true;
		}
		if (val instanceof LispSymbol) {
			return declared.test(val);
		}
		if (val instanceof LispCons cons && cons.isProperList() && cons.car() instanceof LispSymbol head
				&& CONTAGIOUS_ARITHMETIC_FORMS.contains(head.name())) {
			List<LispVal> parts = cons.toList();
			for (int i = 1; i < parts.size(); i++) {
				if (LispMacroExpander.containsComplex(parts.get(i))) {
					return false;
				}
			}
			for (int i = 1; i < parts.size(); i++) {
				if (isDefinitelyDouble(parts.get(i), declared)) {
					return true;
				}
			}
			return false;
		}
		return val instanceof LispCons && declared.test(val);
	}

	/**
	 * Whether any defun's name is one a runtime designator could CARRY -- a spelling this
	 * compile emits as a value, or one a symbol builder can assemble from those. The
	 * registry answers names and nothing else, so a module holding no such spelling has
	 * nothing for {@code _lookup} to find and needs neither it nor the blob, however many
	 * designators Pass 2 dispatched. Uses the probe {@link #registryFuncIds} uses for the
	 * rows themselves, so the gate and the rows agree by construction.
	 * @param defuns the program's top-level functions
	 * @param dispatchedNames the names answering a dispatcher
	 * ({@link ShadowedBuiltins#runTimeNames}), which no defun carries
	 * @param spelledLiterals every literal spelling Pass 2 emitted as a runtime value
	 * @param symbolBuilders whether the program contains a symbol builder
	 * @return {@code true} when at least one defun name is reachable as a designator
	 */
	private static boolean anyDefunNameSpelled(List<DefunDecl> defuns, Set<String> dispatchedNames,
			Set<String> spelledLiterals, boolean symbolBuilders) {
		boolean setfNamesBuilt = definesSetfNameMapper(defuns);
		for (DefunDecl defun : defuns) {
			if (DesignatorSpellings.anySpelled(defun.name, spelledLiterals, symbolBuilders, setfNamesBuilt)) {
				return true;
			}
		}
		for (String name : dispatchedNames) {
			if (DesignatorSpellings.anySpelled(name, spelledLiterals, symbolBuilders, setfNamesBuilt)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the program maps a {@code (setf place)} list built at run time onto its
	 * function ({@code compiler.RuntimeFunctionNames}): then a {@code (setf place)}
	 * function resolves wherever its place is spelled.
	 */
	private static boolean definesSetfNameMapper(List<DefunDecl> defuns) {
		for (DefunDecl defun : defuns) {
			if (LispNames.FUNCTION_NAME_INTERNAL.equals(defun.name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The id the eval runtime's own count checks report under. In a module that numbers
	 * its function values last, one no function has: a spread dispatcher that computes a
	 * callee's shape from its number would name the callee after the operator. Elsewhere
	 * one past the largest named funcId, which no dispatcher arm or spread case names a
	 * callee by, and past the naming ceiling
	 * ({@code WasmRuntimeBuilder.ARITY_MAX_NAMED_FUNC_ID}) there is no id left to give:
	 * the shape carries {@code funcId + 1} in sixteen bits, so the eval runtime reports
	 * as {@code Function} there, like every other over-limit callee.
	 * @param usesEval whether the module embeds the eval runtime
	 * @param lastNamedFuncId the largest named funcId, or -1 when none is named
	 * @param freeId an id no function has, which is given its number last, or -1
	 * @return the unbacked id, or -1 when the runtime reports unnamed
	 */
	static int unbackedArityOperatorId(boolean usesEval, int lastNamedFuncId, int freeId) {
		if (!usesEval || lastNamedFuncId < 0) {
			return -1;
		}
		if (freeId >= 0) {
			return freeId;
		}
		return lastNamedFuncId + 1 < WasmRuntimeBuilder.ARITY_MAX_NAMED_FUNC_ID ? lastNamedFuncId + 1 : -1;
	}

	/**
	 * The defuns a wrong-count report names the operator of, as {@code funcId -> name}:
	 * every defun under a built-in operator's name
	 * ({@link BuiltinFunctionWrappers#arityOperator}) whose funcId a callee shape can
	 * carry ({@code WasmRuntimeBuilder.arityShape}) and a report can reach -- a
	 * dispatchable one, or the callee of a guarded literal {@code apply}. Every wrapper
	 * is injected and most are shaken, so naming them all would keep every operator's
	 * piece alive in every module. A defun's funcId is its index.
	 * @param defuns the module's defuns
	 * @param dispatchable the dispatchable funcIds, or null for the pre-pass question
	 * "could any defun be named"
	 * @param guardedCallees the literal-apply callees whose shape carries their funcId
	 * @return the named funcIds
	 */
	static SortedMap<Integer, String> arityOperatorFuncIds(List<DefunDecl> defuns, @Nullable Set<Integer> dispatchable,
			Set<Integer> guardedCallees) {
		SortedMap<Integer, String> named = new TreeMap<>();
		for (int i = 0; i < defuns.size() && i < WasmRuntimeBuilder.ARITY_MAX_NAMED_FUNC_ID; i++) {
			String operator = BuiltinFunctionWrappers.arityOperator(defuns.get(i).name());
			if (operator != null && (dispatchable == null || dispatchable.contains(i) || guardedCallees.contains(i))) {
				named.put(i, operator);
			}
		}
		return named;
	}

	/**
	 * The callables whose body declares its own wrong-count report
	 * ({@link DeclaredArityReport}), as {@code funcId -> report}: a defun or a lambda a
	 * report can reach, as {@link #arityOperatorFuncIds} picks them.
	 * @param functions the module's defuns by name
	 * @param lambdaDecls the module's lambdas
	 * @param dispatchable the dispatchable funcIds, or null for all
	 * @param guardedCallees the literal-apply callees whose shape carries their funcId
	 * @return the declaring funcIds
	 */
	static SortedMap<Integer, DeclaredArityReport> declaredArityFuncIds(Map<String, WasmFunctionInfo> functions,
			List<LambdaInfo> lambdaDecls, @Nullable Set<Integer> dispatchable, Set<Integer> guardedCallees) {
		SortedMap<Integer, DeclaredArityReport> declared = new TreeMap<>();
		for (WasmFunctionInfo fi : functions.values()) {
			if (fi.declaredArity() != null && fi.funcId() < WasmRuntimeBuilder.ARITY_MAX_NAMED_FUNC_ID
					&& (dispatchable == null || dispatchable.contains(fi.funcId())
							|| guardedCallees.contains(fi.funcId()))) {
				declared.put(fi.funcId(), fi.declaredArity());
			}
		}
		for (LambdaInfo lambda : lambdaDecls) {
			if (lambda.funcId() < WasmRuntimeBuilder.ARITY_MAX_NAMED_FUNC_ID
					&& (dispatchable == null || dispatchable.contains(lambda.funcId()))) {
				DeclaredArityReport report = DeclaredArityReport.of(lambda.bodyExprs());
				if (report != null) {
					declared.put(lambda.funcId(), report);
				}
			}
		}
		return declared;
	}

	/**
	 * The wrong-argument-count report a dispatcher's no-match arm throws, or {@code null}
	 * when this module reports none. The message pieces are interned by the report on
	 * first use rather than here: a module can have dispatchers and still report nothing,
	 * and strings nothing reads cost it a split data segment (see
	 * {@code WasmRuntimeBuilder.ArityReport}).
	 * @param on whether this module reports a wrong argument count at all
	 * @param closRegistry the class registry, for the program-error slot layout
	 * @param stringTable the module's string table
	 * @param layoutAddresses the baked instance layout records
	 * @param arityOperatorFuncIds the callees whose report names their operator
	 * @param declaredFuncIds the callees whose report their body declares
	 * @param unbackedOperators the operators named by an id no callee has
	 * @return the report, or null
	 */
	private WasmRuntimeBuilder.@Nullable ArityReport arityReport(boolean on, ClosRegistry closRegistry,
			StringTable stringTable, Map<String, Integer> layoutAddresses,
			SortedMap<Integer, String> arityOperatorFuncIds, SortedMap<Integer, DeclaredArityReport> declaredFuncIds,
			SortedMap<Integer, String> unbackedOperators) {
		WasmRuntimeBuilder.ConditionInstance instance = on && !this.handlersReadNoClass
				? conditionInstance(ClosRegistry.PROGRAM_ERROR_CLASS_NAME, closRegistry, layoutAddresses) : null;
		if (on && this.handlersReadNoClass) {
			// No landing asks the class, and a wrong count still has to reach the
			// landing.
			return new WasmRuntimeBuilder.ArityReport(stringTable, -1, -1, 0, 0, this.identitySlots,
					arityOperatorFuncIds, declaredFuncIds, unbackedOperators, arityMessageFuncIndex(), true);
		}
		if (instance == null) {
			return null;
		}
		return new WasmRuntimeBuilder.ArityReport(stringTable, instance.layoutAddress(), instance.instanceTypeIndex(),
				instance.slotCapacity(), instance.formatControlSlot(), this.identitySlots, arityOperatorFuncIds,
				declaredFuncIds, unbackedOperators, arityMessageFuncIndex(), this.unreadReports);
	}

	/**
	 * The seeded condition class a runtime helper can construct, or {@code null} when
	 * this module did not bake its layout (or the class reports no
	 * {@code format-control}).
	 * @param className the seeded condition class name
	 * @param closRegistry the class registry, for the slot layout
	 * @param layoutAddresses the baked instance layout records
	 * @return the instance shape, or null
	 */
	private WasmRuntimeBuilder.@Nullable ConditionInstance conditionInstance(String className,
			ClosRegistry closRegistry, Map<String, Integer> layoutAddresses) {
		String tag = LispLayout.CLASS_TAG_PREFIX + className;
		Integer address = layoutAddresses.get(tag);
		ClosRegistry.ClassInfo info = closRegistry.findClass(className);
		LispLayout layout = closRegistry.findLayoutByTag(tag);
		if (address == null || info == null || layout == null) {
			return null;
		}
		for (int i = 0; i < info.slots().size(); i++) {
			if ("FORMAT-CONTROL".equals(info.slots().get(i).baseName())) {
				return new WasmRuntimeBuilder.ConditionInstance(address, instanceTypeBase(), layout.capacity(), i,
						this.identitySlots);
			}
		}
		return null;
	}

	/**
	 * The index of a seeded class's slot in its instance's slot array, or -1.
	 * @param closRegistry the class registry, for the slot layout
	 * @param className the class
	 * @param slotName the slot's base name
	 * @return the index, or -1
	 */
	private static int slotIndex(ClosRegistry closRegistry, String className, String slotName) {
		ClosRegistry.ClassInfo info = closRegistry.findClass(className);
		if (info == null) {
			return -1;
		}
		for (int i = 0; i < info.slots().size(); i++) {
			if (slotName.equals(info.slots().get(i).baseName())) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * The {@code type-error} shape the operand landings construct, or {@code null} when
	 * this module did not bake the class.
	 * @param closRegistry the class registry, for the slot layout
	 * @param layoutAddresses the baked instance layout records
	 * @return the shape, or null
	 */
	private WasmOperandTypes.@Nullable TypeErrorShape operandTypeErrorShape(ClosRegistry closRegistry,
			Map<String, Integer> layoutAddresses) {
		WasmRuntimeBuilder.ConditionInstance instance = conditionInstance(ClosRegistry.TYPE_ERROR_CLASS_NAME,
				closRegistry, layoutAddresses);
		ClosRegistry.ClassInfo info = closRegistry.findClass(ClosRegistry.TYPE_ERROR_CLASS_NAME);
		if (instance == null || info == null) {
			return null;
		}
		int datum = -1;
		int expectedType = -1;
		for (int i = 0; i < info.slots().size(); i++) {
			switch (info.slots().get(i).baseName()) {
				case "DATUM" -> datum = i;
				case "EXPECTED-TYPE" -> expectedType = i;
				default -> {
				}
			}
		}
		return datum < 0 || expectedType < 0 ? null
				: new WasmOperandTypes.TypeErrorShape(instance, datum, expectedType);
	}

	/**
	 * The funcIds the {@code _lookup} name registry answers -- the names a runtime SYMBOL
	 * designator can resolve. The dispatch ladders take these plus {@code valueFuncIds}
	 * (what Pass 2 actually materialized as a closure); every other defun is called only
	 * through a direct {@code call}, so naming it in a ladder would do nothing except
	 * keep it alive for {@code --optimize}
	 * ({@code .kb/optimize-dead-code-elimination.md}).
	 *
	 * <p>
	 * A function VALUE never reaches the registry: it carries its funcId to the ladder.
	 * So a defun materialized as a value has a row only when its name is reachable too:
	 * {@code narrowLadders} counts {@code _lookup} as a maker, so a row for a
	 * {@code #'name} compiled only in dead code would make a value no live function
	 * makes. A SYMBOL reaches a ladder through {@code _lookup} alone, so without a
	 * registry nothing is here, whatever names a run can produce.
	 *
	 * <p>
	 * {@code _lookup} matches INTERNED OFFSETS, so a registry row is reachable only when
	 * the program interned that name for some other reason -- a quoted symbol, a string
	 * literal, an {@code intern} of a literal. A name nothing spells gets a
	 * runtime-interned offset that matches no static row. The probe reads
	 * {@code Ctx.spelledLiterals} -- the spellings Pass 2 emitted as VALUES -- not the
	 * whole string table: the table also holds entries the compiler interned for its
	 * private structures (an instance layout's slot names, the printer's
	 * {@code "-"}/{@code "/"} pieces, registry row names), and no run-time path turns
	 * those bytes into a designator the program did not spell itself, so letting them arm
	 * a row gave every same-named defun a ladder case -- measured as one row + arm per
	 * chipz accessor whose slot name the layout directory happened to intern. Which
	 * spellings count is the shared {@link am.ik.rontolisp.compiler.DesignatorSpellings},
	 * so the JVM twin cannot drift from this one.
	 *
	 * <p>
	 * The carve-out is {@link am.ik.rontolisp.eval.LibraryDefunPruner}'s, verbatim: a
	 * program that FORGES a function name at run time out of computed strings loses it.
	 * The pruner has already removed such a defun outright in that case (the error is the
	 * ordinary undefined-function one); here the name simply stops resolving. Compile
	 * with {@code --dynamic} -- which turns this gate off entirely, since late binding
	 * resolves any name at run time -- to keep every function dispatchable.
	 * @param defuns the program's defuns, index = funcId
	 * @param runTimeDispatchers {@link ShadowedBuiltins#runTimeNames}: a name it holds
	 * arms its dispatcher, not a defun of its own
	 * @param valueFuncIds the funcIds Pass 2 materialized as closures
	 * @param spelledLiterals the literal spellings Pass 2 emitted as runtime values
	 * @param registryLive whether a real {@code _lookup} registry is emitted at all
	 * @param arrivesUnspelled the names a run can produce without a constant spelling
	 * them ({@link #arrivesUnspelled})
	 * @param symbolBuilders whether the program contains a symbol BUILDER
	 * ({@code RuntimeNameProducers.anySymbolBuilder}) -- only then can a framed string
	 * literal or keyword spelling become a designator, so only then are those probes
	 * applied
	 * @param callOnly the compiler's shared name dispatches, called only from the sites
	 * lowered onto them -- never a designator's target, however names resolve
	 * @return the funcIds that get a registry row (and a ladder case)
	 */
	private Set<Integer> registryFuncIds(List<DefunDecl> defuns, Map<String, WasmFunctionInfo> runTimeDispatchers,
			Set<Integer> valueFuncIds, Set<String> spelledLiterals, boolean registryLive,
			Predicate<String> arrivesUnspelled, boolean symbolBuilders, Set<String> callOnly) {
		Set<Integer> rows = new HashSet<>();
		boolean setfNamesBuilt = definesSetfNameMapper(defuns);
		if (registryLive) {
			for (Map.Entry<String, WasmFunctionInfo> row : runTimeDispatchers.entrySet()) {
				if (arrivesUnspelled.test(row.getKey()) || DesignatorSpellings.anySpelled(row.getKey(), spelledLiterals,
						symbolBuilders, setfNamesBuilt)) {
					rows.add(row.getValue().funcId());
				}
			}
			for (int i = 0; i < defuns.size(); i++) {
				String name = defuns.get(i).name;
				if (callOnly.contains(name) || runTimeDispatchers.containsKey(name)) {
					continue;
				}
				// Every spelling a runtime designator can carry for the name -- with
				// either number of colons, the bare member, and (only with a symbol
				// BUILDER present) the framed string literal and the two package-less
				// symbol spellings. The list is shared with the JVM twin
				// (compiler.DesignatorSpellings) so the two cannot drift.
				if (arrivesUnspelled.test(name)
						|| DesignatorSpellings.anySpelled(name, spelledLiterals, symbolBuilders, setfNamesBuilt)) {
					rows.add(i);
				}
			}
		}
		if (Boolean.getBoolean("rontolisp.debug.dispatchgate")) {
			// Sizing aid: how much of the program the ladders still name. A defun listed
			// as neither VALUE nor INTERNED is one --optimize can now reach; a
			// name-armed row names the literal spelling that holds it open.
			int dispatchable = 0;
			for (int i = 0; i < defuns.size(); i++) {
				if (rows.contains(i) || valueFuncIds.contains(i)) {
					dispatchable++;
				}
			}
			System.err.println("[dispatch-gate] " + dispatchable + " of " + defuns.size() + " defuns dispatchable ("
					+ valueFuncIds.size() + " funcIds materialized as values, " + rows.size() + " registry rows)");
			if (!registryLive) {
				System.err.println("[dispatch-gate] no name keeps a function: no symbol arrives at a call");
			}
			for (int i = 0; i < defuns.size(); i++) {
				String name = defuns.get(i).name;
				if (rows.contains(i)) {
					String spelling = DesignatorSpellings.matched(name, spelledLiterals, symbolBuilders,
							setfNamesBuilt);
					System.err.println("[dispatch-gate] name-armed\t" + name + "\tby\t"
							+ (spelling != null ? spelling : "a name the run produces"));
				}
				else if (!valueFuncIds.contains(i)) {
					System.err.println("[dispatch-gate] call-only\t" + name);
				}
			}
		}
		return rows;
	}

	/**
	 * The names a run can hand {@code _lookup} though no constant of the program spells
	 * them: every one under late binding, and under a data evaluator every one the
	 * program can know ({@link DesignatorSpellings#arrivesUnspelled}).
	 */
	private Predicate<String> arrivesUnspelled(boolean anyNameResolvable) {
		return name -> this.dynamic
				|| anyNameResolvable && DesignatorSpellings.arrivesUnspelled(name, this.writtenInternals);
	}

	/**
	 * The functions that hand on a name no constant spells ({@link #arrivesUnspelled}):
	 * {@code _read_expr}, which every {@code read}, {@code load} and {@code :s-expr}
	 * boundary reads its data through, {@code _eval}, and the {@code ~/name/} arm of a
	 * run-time {@code format}. A program spells {@code read} or {@code eval} in functions
	 * nothing calls -- a wrapper, a library's -- and those give no name. Under late
	 * binding {@code _lookup} itself.
	 */
	private Set<Integer> nameProducers(Map<String, WasmFunctionInfo> functions) {
		if (this.dynamic) {
			return Set.of(FUNC_LOOKUP);
		}
		Set<Integer> producers = new HashSet<>(Set.of(FUNC_READ_EXPR, FUNC_EVAL));
		if (functions.get(FormatRenderer.FUNCTION_DESIGNATOR) instanceof WasmFunctionInfo named) {
			producers.add(named.funcIndex());
		}
		return producers;
	}

	/**
	 * Whether the program can produce a function NAME this compile never sees spelled out
	 * -- in which case {@link #registryFuncIds} must keep every function it can know
	 * ({@link #arrivesUnspelled}) dispatchable while a symbol can arrive at a call,
	 * because {@code _lookup} may be asked for any of them.
	 *
	 * <p>
	 * Only the DATA EVALUATORS answer yes -- {@code eval}, {@code read},
	 * {@code read-from-string}, a runtime {@code load}: {@code (eval (read))} calls a
	 * function whose name exists only in the input, which no probe of the module's own
	 * constants can cover. The symbol builders ({@code intern}, {@code find-symbol},
	 * {@code uiop:symbol-call}, ...) no longer bail: whatever they can produce that
	 * RESOLVES is a spelling the module holds, and {@link #registryFuncIds} probes every
	 * such spelling (symbol, framed string literal, keyword, alias, bare member). A name
	 * forged out of computed pieces is {@code LibraryDefunPruner}'s documented carve-out
	 * -- the ordinary undefined-function error, {@code --dynamic} to restore. The trigger
	 * is syntactic: whether such a symbol arrives at a call is what makes the registry
	 * live, and is asked of the calls; whether a kept function produces one is asked of
	 * the linked module ({@link #nameProducers}).
	 * @param program the program, after every AST pass
	 * @param usesRead whether the reader runtime is emitted
	 * @param usesLoad whether a runtime load survived the inliner
	 * @return true when a live registry must answer every name the program can know
	 */
	private static boolean anyNameResolvable(List<LispVal> program, boolean usesRead, boolean usesLoad) {
		// RuntimeNameProducers first, so the -Drontolisp.debug.dispatchgate report names
		// every operator holding the gate open rather than only the first one.
		boolean producer = RuntimeNameProducers.anyNameResolvable(SymbolCensus.of(program)::holds);
		if ((usesRead || usesLoad) && Boolean.getBoolean("rontolisp.debug.dispatchgate")) {
			System.err.println("[dispatch-gate] every function stays dispatchable because of: "
					+ (usesRead ? "read/read-from-string" : "load"));
		}
		return producer || usesRead || usesLoad;
	}

	private static boolean programUsesEval(List<LispVal> program) {
		return programUsesSymbol(program, LispNames.EVAL);
	}

	/**
	 * Pushes a standard stream variable's seeded default onto the {@code _start} body: a
	 * stream value, the bare designator {@code t} (the interned {@code t} symbol) or an
	 * i31 stream handle where no instance can be built. The two homes that need the value
	 * -- the variable's module global and the eval runtime's {@code GLOBAL_ENV} mirror --
	 * both push it through here, so neither can drift from {@link StreamDesignators}'
	 * table.
	 */
	private static void emitStandardStreamDefault(WasmWriter w, LispVal value, Ctx ctx) {
		if (value instanceof LispInteger handle) {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128((int) handle.value());
			w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
			return;
		}
		if (value instanceof LispCons) {
			// A stream VALUE, the (%obj-new '%STREAM <handle> :<kind> ...) form
			// StreamDesignators hands out. ctx.writer IS this start-function writer here,
			// so the ordinary expression compiler builds it -- no second copy of the
			// instance layout.
			//
			// With the instance gate OFF there is nothing to build it out of: a program
			// can be given a module global for a standard stream variable it never
			// NAMES (progv gives every special one), and with no %obj-is in it either
			// the raw handle is the same answer to everything it can ask.
			if (ctx.instanceTypeIndex < 0) {
				emitStandardStreamDefault(w, StreamDesignators.streamValueHandle(value), ctx);
				return;
			}
			WasmExprCompiler.compileExpr(value, ctx);
			return;
		}
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(FUNC_T_SYM);
	}

	/**
	 * Whether a string literal anywhere in the program spells {@code name} exactly -- the
	 * framed-string arm of {@code DesignatorSpellings.of}, which arms a function's
	 * wrapper once a symbol builder is present.
	 */
	private static boolean programSpellsStringLiteral(List<LispVal> program, String name) {
		for (LispVal expr : program) {
			if (spellsStringLiteral(expr, name)) {
				return true;
			}
		}
		return false;
	}

	private static boolean spellsStringLiteral(LispVal val, String name) {
		if (val instanceof am.ik.rontolisp.LispString str) {
			return str.value().equals(name);
		}
		LispVal cur = val;
		while (cur instanceof LispCons cell) {
			if (spellsStringLiteral(cell.car(), name)) {
				return true;
			}
			cur = cell.cdr();
		}
		return false;
	}

	// Whether the program calls, references or designates set, symbol-value or
	// fboundp, which resolve a symbol at run time against the eval runtime's mirror and
	// registry. A variable named like one (eval/uri.lisp's set) is no use of it.
	private static boolean takesSymbolReaderAsFunction(List<LispVal> program, SymbolCensus census) {
		return SYMBOL_READERS.stream().anyMatch(census::holds) && FunctionNameUses.any(program, SYMBOL_READERS);
	}

	private static final Set<String> SYMBOL_READERS = Set.of(LispNames.SET, LispNames.SYMBOL_VALUE, LispNames.FBOUNDP);

	// The imports of its host's sockets a --no-wasi module makes that the host answers
	// by suspending (compiler/HostSockets): Lisp name -> module.field. The provider's
	// own, by their shape: a program's import of a module of that name is its own.
	private static Map<String, String> hostSocketImports(List<LispVal> program) {
		Map<String, String> imports = new LinkedHashMap<>();
		for (LispVal form : program) {
			if (WasmImportCompiler.isImportForm(form)) {
				WasmImportDirective directive = WasmImportDirective.parse((LispCons) form);
				if (!HostSockets.MODULE.equals(directive.module())
						|| !HostSockets.SUSPENDING.contains(directive.field())) {
					continue;
				}
				WasmImportCompiler.Decl decl = WasmImportCompiler.parse((LispCons) form);
				if (HostSockets.declares(decl.module(), decl.field(), decl.paramTypes(), decl.returnType())) {
					imports.put(decl.name(), decl.module() + "." + decl.field());
				}
			}
		}
		return imports;
	}

	// The canonical-ABI imports a --no-wasi module makes that its glue may answer by
	// suspending: Lisp name -> module.field, the host's spelling.
	private static Map<String, String> canonicalSuspendingImports(List<LispVal> program) {
		Map<String, String> imports = new LinkedHashMap<>();
		for (LispVal form : program) {
			if (WasmComponentImportCompiler.isComponentImportForm(form)) {
				for (WasmComponentImportCompiler.Decl decl : WasmComponentImportCompiler.parse((LispCons) form)
					.decls()) {
					if (!HostGlueEmitter.answersSynchronously(decl.module(), decl.field())) {
						imports.put(decl.lispName(), decl.module() + "." + decl.field());
					}
				}
			}
		}
		return imports;
	}

	// Whether the named symbol stands anywhere in the program, quoted data included.
	private static boolean programUsesSymbol(List<LispVal> program, String name) {
		return SymbolCensus.of(program).holds(name);
	}

	/**
	 * Whether a program names an operator other than in the operator position of a call
	 * -- as {@code #'name}, as a quoted symbol, inside quoted data, or as a variable --
	 * so its function value may be needed. Answers true for anything it cannot tell.
	 * @param program the program
	 * @param name the operator's name
	 * @return whether the name occurs outside an operator position
	 */
	private static boolean namedAsValue(List<LispVal> program, String name) {
		for (LispVal form : program) {
			if (namedAsValue(form, name, false)) {
				return true;
			}
		}
		return false;
	}

	private static boolean namedAsValue(LispVal val, String name, boolean quoted) {
		if (val instanceof LispSymbol sym) {
			return name.equals(sym.name());
		}
		if (!(val instanceof LispCons cons)) {
			return false;
		}
		LispVal cur = cons;
		boolean inner = quoted;
		if (!quoted && cons.car() instanceof LispSymbol head) {
			// The operator position is a call's, never a value; the operand of quote
			// or function is data.
			inner = LispNames.QUOTE.equals(head.name()) || LispNames.FUNCTION.equals(head.name());
			cur = cons.cdr();
		}
		while (cur instanceof LispCons cell) {
			if (namedAsValue(cell.car(), name, inner)) {
				return true;
			}
			cur = cell.cdr();
		}
		return namedAsValue(cur, name, inner);
	}

	/**
	 * The program once no pass rewrites it any more, and what the rest of the compile
	 * asks of it: each question asked once, by the first gate that reads it, or ahead of
	 * them all beside the others where the threads pay ({@link ParallelScans#ahead}). One
	 * whose operator the census does not hold walks nothing.
	 */
	private static final class SettledProgram {

		private final List<Asked<?>> questions = new ArrayList<>();

		private final int size;

		/** {@link SymbolCensus#of}, which {@link #programUsesSymbol} reads. */
		final Asked<SymbolCensus> census;

		/** {@link SpecialVarCollector#collect}. */
		final Asked<LinkedHashSet<String>> specials;

		/** {@link DefvarGuards#collect}. */
		final Asked<LinkedHashSet<String>> guardedDefvars;

		/** {@link am.ik.rontolisp.compiler.QuotedSharing#of}. */
		final Asked<java.util.Optional<am.ik.rontolisp.compiler.QuotedSharing>> quotedSharing;

		/** {@link #takesSymbolReaderAsFunction}. */
		final Asked<Boolean> symbolReaderTaken;

		/** {@link GlobalVarCollector#collectFreeAssigned}. */
		final Asked<LinkedHashSet<String>> freeAssigned;

		/** {@link GlobalVarCollector#collectNestedInDefunBodies}. */
		final Asked<LinkedHashSet<String>> nestedInDefuns;

		/** {@link GlobalVarCollector#collectAllNestedDefunNames}. */
		final Asked<LinkedHashSet<String>> nestedDefuns;

		/** {@link ReadBeforeStore#collect}. */
		final Asked<LinkedHashSet<String>> readBeforeStore;

		/** {@link RuntimeNameProducers#anySymbolBuilder}. */
		final Asked<Boolean> symbolBuilder;

		/** {@link RuntimeNameProducers#anyNameAsGiven}. */
		final Asked<Boolean> nameAsGiven;

		/** {@link LispMacroExpander#signalCanSignalTypeError}. */
		final Asked<Boolean> typeErrorSignalled;

		/** {@link LispMacroExpander#usesRuntimeFunctionBox}. */
		final Asked<Boolean> runtimeFunctionBox;

		/** {@link EvalReferences#evaluates} of {@code function}. */
		final Asked<Boolean> functionFormRun;

		/** {@link LispMacroExpander#appliesArrayAccessor}. */
		final Asked<Boolean> arrayAccessorApplied;

		/** {@link LispMacroExpander#makeArrayElementTypeCodes}. */
		final Asked<Integer> arrayElementTypes;

		/** {@link SpecialVarCollector#valuedNames}. */
		final Asked<Set<String>> valued;

		/** {@link BuiltinFunctionWrappers#takesStringFunction}. */
		final Asked<Boolean> stringFunctionTaken;

		/** {@link BuiltinFunctionWrappers#functionValueNames}. */
		final Asked<Set<String>> functionValues;

		/** {@link BuiltinFunctionWrappers#functionDesignatorNames}. */
		final Asked<Set<String>> designatedFunctions;

		/** {@link LispMacroExpander#runsFormsAtRunTime}. */
		final Asked<Boolean> formsRun;

		/** {@link BuiltinFunctionWrappers#namesFreshLine}, the reports read too. */
		final Asked<Boolean> freshLineNamed;

		/** {@link #namedAsValue} of {@code symbol-name}. */
		final Asked<Boolean> symbolNameNamed;

		/** {@link BuiltinFunctionWrappers#namesMap}, the reports read too. */
		final Asked<Boolean> mapNamed;

		/** {@link LispMacroExpander#needsApplyRuntime}. */
		final Asked<Boolean> applyRuntimeNeeded;

		/** {@link LispMacroExpander#usesRuntimeFunctionDesignator}. */
		final Asked<Boolean> runtimeDesignator;

		/** {@link LispMacroExpander#establishesLandingPad}. */
		final Asked<Boolean> landingPad;

		/** {@link SpecialVarCollector#collectConstants}. */
		final Asked<LinkedHashSet<String>> constants;

		/** {@link LispMacroExpander#programUnbindsSpecials}. */
		final Asked<Boolean> unbindsSpecials;

		/** {@link SpecialVarCollector#collectUnbindable}. */
		final Asked<LinkedHashSet<String>> unbindable;

		/** {@link LispMacroExpander#usesSymbolFunctionWrite}. */
		final Asked<Boolean> symbolFunctionWritten;

		/** {@link LispMacroExpander#writesComputedFunctionName}. */
		final Asked<Boolean> computedFunctionNameWritten;

		/** {@link LispMacroExpander#makesComputedSynonymStream}. */
		final Asked<Boolean> computedSynonymStream;

		/** {@link LispMacroExpander#computesMakeSequenceType}. */
		final Asked<Boolean> sequenceTypeComputed;

		/** {@link GlobalVarCollector#collectProbedUnboundBeforeInjection}. */
		final Asked<LinkedHashSet<String>> probedBeforeInjection;

		/** {@link #tagsMade}. */
		final Asked<Set<String>> tagsMade;

		SettledProgram(List<LispVal> program, ClosRegistry closRegistry) {
			java.util.Collection<LispVal> reports = closRegistry.conditionReports().values();
			this.size = program.size();
			// the longest first, one that reads another's answer behind it
			this.census = asked(() -> SymbolCensus.of(program));
			this.specials = asked(() -> SpecialVarCollector.collect(program));
			this.guardedDefvars = asked(() -> DefvarGuards.collect(this.census.get()));
			this.quotedSharing = asked(
					() -> java.util.Optional.ofNullable(am.ik.rontolisp.compiler.QuotedSharing.of(program)));
			this.symbolReaderTaken = asked(() -> takesSymbolReaderAsFunction(program, this.census.get()));
			this.freeAssigned = asked(() -> GlobalVarCollector.collectFreeAssigned(program));
			this.nestedInDefuns = asked(() -> GlobalVarCollector.collectNestedInDefunBodies(program));
			this.nestedDefuns = asked(() -> GlobalVarCollector.collectAllNestedDefunNames(program));
			this.symbolBuilder = asked(() -> RuntimeNameProducers.anySymbolBuilder(program));
			this.nameAsGiven = asked(() -> RuntimeNameProducers.anyNameAsGiven(program));
			this.typeErrorSignalled = asked(
					() -> LispMacroExpander.signalCanSignalTypeError(this.census.get(), closRegistry));
			this.runtimeFunctionBox = asked(() -> LispMacroExpander.usesRuntimeFunctionBox(program));
			this.functionFormRun = asked(() -> EvalReferences.evaluates(program, LispNames.FUNCTION));
			this.arrayAccessorApplied = asked(() -> (uses(LispNames.AREF) || uses(LispNames.SVREF))
					&& LispMacroExpander.appliesArrayAccessor(program));
			this.arrayElementTypes = asked(() -> LispMacroExpander.makeArrayElementTypeCodes(program, closRegistry));
			this.valued = asked(() -> SpecialVarCollector.valuedNames(program));
			this.stringFunctionTaken = asked(() -> BuiltinFunctionWrappers.takesStringFunction(program));
			this.functionValues = asked(() -> BuiltinFunctionWrappers.functionValueNames(program));
			this.designatedFunctions = asked(() -> BuiltinFunctionWrappers.functionDesignatorNames(program));
			this.formsRun = asked(() -> LispMacroExpander.runsFormsAtRunTime(this.census.get()));
			this.freshLineNamed = asked(() -> BuiltinFunctionWrappers.namesFreshLine(program)
					|| BuiltinFunctionWrappers.namesFreshLine(reports));
			this.symbolNameNamed = asked(() -> this.census.get().holds(LispNames.SYMBOL_NAME)
					&& namedAsValue(program, LispNames.SYMBOL_NAME));
			this.mapNamed = asked(
					() -> BuiltinFunctionWrappers.namesMap(program) || BuiltinFunctionWrappers.namesMap(reports));
			this.applyRuntimeNeeded = asked(() -> LispMacroExpander.needsApplyRuntime(program, applyGateWrappers()));
			this.runtimeDesignator = asked(() -> LispMacroExpander.usesRuntimeFunctionDesignator(program));
			this.landingPad = asked(() -> LispMacroExpander.establishesLandingPad(program));
			this.constants = asked(() -> SpecialVarCollector.collectConstants(program));
			this.readBeforeStore = asked(
					() -> ReadBeforeStore.collect(program, reports, this.specials.get(), closRegistry));
			this.unbindsSpecials = asked(() -> (uses(LispNames.PROGV) || uses(LispNames.MAKUNBOUND))
					&& LispMacroExpander.programUnbindsSpecials(program));
			this.unbindable = asked(() -> this.unbindsSpecials.get()
					? SpecialVarCollector.collectUnbindable(program, this.specials.get()) : new LinkedHashSet<>());
			this.symbolFunctionWritten = asked(
					() -> this.census.get().holdsMember(LispNames.SYMBOL_FUNCTION, LispNames.FDEFINITION)
							&& LispMacroExpander.usesSymbolFunctionWrite(program));
			this.computedFunctionNameWritten = asked(
					() -> this.symbolFunctionWritten.get() && LispMacroExpander.writesComputedFunctionName(program));
			this.computedSynonymStream = asked(
					() -> uses(LispNames.MAKE_SYNONYM_STREAM) && LispMacroExpander.makesComputedSynonymStream(program));
			this.sequenceTypeComputed = asked(
					() -> uses(LispNames.MAKE_SEQUENCE) && LispMacroExpander.computesMakeSequenceType(program));
			this.probedBeforeInjection = asked(
					() -> uses(LispNames.BOUNDP) ? GlobalVarCollector.collectProbedUnboundBeforeInjection(program,
							reports, this.specials.get(), false, this.guardedDefvars.get()) : new LinkedHashSet<>());
			this.tagsMade = asked(() -> tagsMade(this.census.get()));
		}

		/** The tags of the {@code %obj-new} forms of a program. */
		private static Set<String> tagsMade(SymbolCensus census) {
			Set<String> made = new HashSet<>();
			for (LispVal form : census.formsHolding(0, LispNames.OBJ_NEW)) {
				LispTrees.anyCons(form, cons -> {
					if (cons.car() instanceof LispSymbol operator && LispNames.OBJ_NEW.equals(operator.name())
							&& cons.cdr() instanceof LispCons arguments && arguments.car() instanceof LispCons quoted
							&& quoted.cdr() instanceof LispCons datum && datum.car() instanceof LispSymbol tag) {
						made.add(tag.name());
					}
					return false;
				});
			}
			return made;
		}

		private <T> Asked<T> asked(java.util.concurrent.Callable<T> question) {
			Asked<T> asked = new Asked<>(question);
			this.questions.add(asked);
			return asked;
		}

		private boolean uses(String name) {
			return this.census.get().holds(name);
		}

		/** Asks what a gate may read, where the threads pay. */
		void askAhead() {
			// on this thread, whose last census it starts from
			this.census.get();
			ParallelScans.ahead(this.size, this.questions);
		}

		/**
		 * The wrappers whose injection an {@code (apply #'name ...)} site itself
		 * guarantees: unconditional catalog entries plus the reference-gated group (the
		 * {@code #'name} spelling is the reference), minus every group behind a
		 * program-scan gate the {@code #'name} spelling does not fire.
		 */
		private static Set<String> applyGateWrappers() {
			Set<String> wrappers = BuiltinFunctionWrappers.wrapperNames();
			wrappers.removeAll(BuiltinFunctionWrappers.WASM_UNSUPPORTED);
			wrappers.removeAll(BuiltinFunctionWrappers.HASH_FUNCTIONS);
			wrappers.removeAll(BuiltinFunctionWrappers.ARRAY_FILL_POINTER_FUNCTIONS);
			wrappers.removeAll(
					Set.of(LispNames.PARSE_INTEGER, LispNames.READ_FROM_STRING, LispNames.INTERN, LispNames.SEQ_STRING,
							LispNames.SEQ_INT_VECTOR, LispNames.SEQ_INT_VECTOR_CONCAT, LispNames.SEQ_FLOAT_VECTOR));
			return wrappers;
		}

	}

	/**
	 * asyncMode: rewrites every top-level {@code (rontolisp:async-defun name (ll)
	 * body...)} into the equivalent plain {@code (defun name (ll) body...)} and records
	 * the name -- Pass 2a compiles those defuns as entry+resume state machines
	 * ({@code WasmAsyncEmit}) instead of plain bodies. A nested async-defun is rejected
	 * (define it at top level; a first-class async function value is
	 * {@code rontolisp:async-lambda}).
	 * @param program the resolved, flattened top-level forms
	 * @param asyncDefunNames receives the rewritten names
	 * @return the rewritten program
	 */
	private static List<LispVal> rewriteTopLevelAsyncDefuns(List<LispVal> program, Set<String> asyncDefunNames) {
		List<LispVal> out = new ArrayList<>(program.size());
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.isProperList() && cons.car() instanceof LispSymbol head
					&& LispNames.ASYNC_DEFUN_QUALIFIED.equals(head.name())) {
				if (!(cons.cdr() instanceof LispCons rest) || !(rest.car() instanceof LispSymbol name)) {
					throw new UnsupportedOperationException(LispNames.ASYNC_DEFUN_QUALIFIED
							+ " expects (async-defun name (params) body...): " + form.print());
				}
				asyncDefunNames.add(name.name());
				out.add(SourceProvenance.inherit(cons, new LispCons(new LispSymbol(LispNames.DEFUN), cons.cdr())));
			}
			else {
				out.add(form);
			}
		}
		return out;
	}

	// True when the program contains a form that flips the module into EH mode: a
	// catching/cleanup form, one of the with-* macros whose expansion rides
	// unwind-protect on WASM, or the usocket guard/with-* family
	// (the guard sits in the spliced usocket.lisp defun bodies, so any
	// usocket-using program qualifies).
	private static Set<String> collectStreamChecks(List<LispVal> program, List<LispVal> wrappers) {
		Set<String> operators = new java.util.TreeSet<>();
		program.forEach(form -> LispMacroExpander.collectStreamCheckOperators(form, operators));
		wrappers.forEach(form -> LispMacroExpander.collectStreamCheckOperators(form, operators));
		if (LispMacroExpander.programCallsPprintLogicalBlock(program)
				|| LispMacroExpander.programCallsPprintLogicalBlock(wrappers)) {
			operators.add(LispNames.PPRINT_LOGICAL_BLOCK);
		}
		return operators;
	}

	private static boolean programUsesEhForm(List<LispVal> program) {
		for (LispVal expr : program) {
			if (usesEhForm(expr)) {
				return true;
			}
		}
		return false;
	}

	private static boolean usesEhForm(LispVal val) {
		while (val instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol sym) {
				switch (sym.name()) {
					case LispNames.HANDLER_CASE, LispNames.IGNORE_ERRORS, LispNames.UNWIND_PROTECT,
							LispNames.WITH_OPEN_FILE, LispNames.WITH_OUTPUT_TO_STRING, LispNames.WITH_INPUT_FROM_STRING,
							LispNames.CATCH, LispNames.THROW,
							// a program reporting what nothing caught by its own line
							// reads it in the entry's landing pad
							LispNames.REPORTING_UNCAUGHT_INTERNAL,
							// progv's lowering rides unwind-protect for its restores
							// (LispMacroExpander.expandProgvForCompile), so it needs the
							// EH
							// machinery -- and the host's exception-handling proposal --
							// exactly like a written-out unwind-protect.
							LispNames.PROGV -> {
						return true;
					}
					default -> {
						PackageRegistry.QualifiedName qn = sym.qualifiedName();
						if (qn != null && LispNames.USOCKET_PKG.equals(qn.pkg())) {
							switch (qn.member()) {
								case LispNames.USOCKET_WITH_CLIENT_SOCKET, LispNames.USOCKET_WITH_CONNECTED_SOCKET,
										LispNames.USOCKET_WITH_SERVER_SOCKET, LispNames.USOCKET_WITH_SOCKET_LISTENER,
										LispNames.USOCKET_GUARD -> {
									return true;
								}
								default -> {
								}
							}
						}
						// The --native runner's socket provider signals its host failures
						// through this one site (runner-sockets.lisp): the name is the
						// trigger, as the usocket guard's is, so the signal carries its
						// text and a handler-case can take it, where a bare %error
						// outside EH mode is a trap carrying nothing.
						if (qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg())
								&& LispNames.SOCK_FAIL_INTERNAL.equals(qn.member())) {
							return true;
						}
					}
				}
			}
			if (usesEhForm(cons.car())) {
				return true;
			}
			val = cons.cdr();
		}
		return false;
	}

	// True when the program references any hash-table operator (including (setf (gethash
	// ...)) which contains gethash). Gates the first-class hash wrappers.
	private static boolean programUsesAnyHashOp(List<LispVal> program) {
		return programUsesSymbol(program, LispNames.MAKE_HASH_TABLE) || programUsesSymbol(program, LispNames.GETHASH)
				|| programUsesSymbol(program, LispNames.REMHASH) || programUsesSymbol(program, LispNames.CLRHASH)
				|| programUsesSymbol(program, LispNames.HASH_TABLE_COUNT)
				|| programUsesSymbol(program, LispNames.HASH_TABLE_P) || programUsesSymbol(program, LispNames.MAPHASH);
	}

	// True when the program references any array operator (or contains an array
	// literal), matching the JVM backend's predicate. Gates the first-class
	// fill-pointer wrappers so they are injected only for array-using programs.
	private static boolean programUsesAnyArrayOp(List<LispVal> program) {
		// make-string / (make-sequence 'string|'vector ...) lower to make-array during
		// compileExpr, after this scan runs, so they gate the wrapper group too -- see
		// the JVM twin for the full reasoning.
		return programUsesSymbol(program, LispNames.MAKE_ARRAY) || programUsesSymbol(program, LispNames.MAKE_STRING)
				|| programUsesSymbol(program, LispNames.MAKE_SEQUENCE) || programUsesSymbol(program, LispNames.AREF)
				|| programUsesSymbol(program, LispNames.ASET) || programUsesSymbol(program, LispNames.ARRAY_DIMENSIONS)
				|| programUsesSymbol(program, LispNames.VECTOR) || programUsesSymbol(program, LispNames.SVREF)
				|| programUsesSymbol(program, LispNames.ARRAY_RANK)
				|| programUsesSymbol(program, LispNames.ARRAY_DIMENSION)
				|| programUsesSymbol(program, LispNames.ARRAY_TOTAL_SIZE)
				|| programUsesSymbol(program, LispNames.ROW_MAJOR_AREF)
				|| programUsesSymbol(program, LispNames.ROW_MAJOR_ASET)
				|| programUsesSymbol(program, LispNames.ARRAY_ROW_MAJOR_INDEX)
				|| programUsesSymbol(program, LispNames.FILL_POINTER)
				|| programUsesSymbol(program, LispNames.SET_FILL_POINTER)
				|| programUsesSymbol(program, LispNames.ARRAY_HAS_FILL_POINTER_P)
				|| programUsesSymbol(program, LispNames.ADJUSTABLE_ARRAY_P)
				|| programUsesSymbol(program, LispNames.ARRAY_ELEMENT_TYPE)
				|| programUsesSymbol(program, LispNames.ARRAY_TYPE_P_INTERNAL)
				|| programUsesSymbol(program, LispNames.VECTOR_PUSH) || programUsesSymbol(program, LispNames.VECTOR_POP)
				|| programUsesSymbol(program, LispNames.VECTOR_PUSH_EXTEND)
				|| programUsesSymbol(program, LispNames.ADJUST_ARRAY)
				|| programUsesSymbol(program, LispNames.ARRAY_BECOME)
				|| programUsesSymbol(program, LispNames.ARRAY_BECOME_DISPLACED)
				|| programUsesSymbol(program, LispNames.ARRAY_DISPLACEMENT)
				|| programUsesSymbol(program, LispNames.ARRAY_DISP_TARGET)
				|| programUsesSymbol(program, LispNames.ARRAY_DISP_OFFSET)
				|| programUsesSymbol(program, LispNames.COERCE)
				// fill/read-sequence/write-sequence join the list for the same reason
				// as the JVM twin (LispMacroExpander.usesGeneralArrayOp): their
				// wrapper bodies have an array-typed arm, so the reference that would
				// otherwise leave the wrapper excluded is what has to turn this gate
				// on (BuiltinFunctionWrappers.ARRAY_FILL_POINTER_FUNCTIONS).
				|| programUsesSymbol(program, LispNames.FILL) || programUsesSymbol(program, LispNames.READ_SEQUENCE)
				|| programUsesSymbol(program, LispNames.WRITE_SEQUENCE) || programContainsArrayLiteral(program);
	}

	/**
	 * The operators a program may be built out of while remaining provably free of
	 * mutable CHARACTER VECTORS: control flow, arithmetic, the type predicates and the
	 * cons cell. None of them can answer a string it was not handed, so the only strings
	 * such a program holds are LITERALS -- and a literal is never a character vector
	 * ({@code .kb/string-write-runtime.md}).
	 *
	 * <p>
	 * It is an ALLOWLIST, and that direction is the whole point. Deriving the gate from
	 * the CONSTRUCTOR spellings ({@code make-string}, {@code subseq}, the flipped
	 * producers) reads as the tighter answer and is WRONG: those constructors are
	 * introduced by Pass 2 lowerings, so a program that spells none of them still builds
	 * one -- {@code write-string}'s {@code :start}/{@code :end} becomes a {@code subseq},
	 * and so does a {@code format} directive that groups digits. Both were measured
	 * handing an unrendered character vector to the boundary. An operator missing from
	 * this list costs the normalization a module would have paid anyway; an operator
	 * wrongly ON it is a silent wrong answer, which is why nothing joins it without the
	 * lowering being read.
	 */
	private static final Set<String> CHARVEC_FREE_OPERATORS = Set.of(LispNames.QUOTE, LispNames.UNSPELLED_QUOTE,
			LispNames.FUNCTION, LispNames.DEFUN, LispNames.LAMBDA, LispNames.IF, LispNames.PROGN, LispNames.LET,
			LispNames.LET_STAR, LispNames.SETQ, LispNames.BLOCK, LispNames.RETURN_FROM, LispNames.TAGBODY, LispNames.GO,
			LispNames.THE, LispNames.DECLARE, LispNames.WHEN, LispNames.UNLESS, LispNames.COND, LispNames.AND,
			LispNames.OR, LispNames.NOT, LispNames.NULL, LispNames.ADD, LispNames.SUB, LispNames.MUL, LispNames.DIV,
			LispNames.MOD, LispNames.REM, LispNames.ABS, LispNames.MIN, LispNames.MAX, LispNames.FLOOR,
			LispNames.CEILING, LispNames.TRUNCATE, LispNames.ROUND, LispNames.EXPT, LispNames.SQRT, LispNames.ONE_PLUS,
			LispNames.ONE_MINUS, LispNames.ZEROP, LispNames.PLUSP, LispNames.MINUSP, LispNames.EVENP, LispNames.ODDP,
			LispNames.EQ, LispNames.LT, LispNames.GT, LispNames.LE, LispNames.GE, LispNames.NE, LispNames.EQ_GENERAL,
			LispNames.EQL, LispNames.ATOM, LispNames.CONSP, LispNames.LISTP, LispNames.NUMBERP, LispNames.INTEGERP,
			LispNames.FLOATP, LispNames.SYMBOLP, LispNames.CHARACTERP, LispNames.STRINGP, LispNames.CONS, LispNames.CAR,
			LispNames.CDR, LispNames.FIRST, LispNames.REST, LispNames.LIST, LispNames.NTH, LispNames.LENGTH,
			LispNames.WASM_IMPORT, LispNames.WASM_EXPORT, LispNames.DEFVAR, LispNames.DEFPARAMETER,
			LispNames.DEFCONSTANT, LispNames.DOTIMES, LispNames.DOLIST, LispNames.INCF, LispNames.DECF, LispNames.PSETQ,
			LispNames.VALUES, LispNames.CASE, LispNames.WHILE);

	/**
	 * The function names the program DEFINES: its own defuns (top level and nested) plus
	 * the synthetic defun each {@code wasm-import} became. A call to one of these is a
	 * call into code {@link #charvecFreeProgram} is reading anyway, so the name itself
	 * says nothing -- EXCEPT for a name the backend intercepts as an operator
	 * ({@link ClRedefinitionWarnings#redefinesClFunction}): a call there compiles to the
	 * standard {@code cl} operator, not to the user's body, so trusting the definition
	 * would read code that never runs. Such a name is left out here and falls back to
	 * {@link #charvecFreeName}, which reads it as the operator it actually dispatches to.
	 * @param nestedDefuns the names of the program's nested defuns
	 * @param defuns the declarations collected so far
	 * @return every name the program defines as a function, minus any the backend
	 * intercepts as a {@code cl} operator instead of dispatching to
	 */
	private static Set<String> defunNames(Set<String> nestedDefuns, List<DefunDecl> defuns) {
		Set<String> names = new HashSet<>();
		for (DefunDecl defun : defuns) {
			names.add(defun.name);
		}
		names.addAll(nestedDefuns);
		Set<String> allDefined = Set.copyOf(names);
		names.removeIf(name -> ClRedefinitionWarnings.redefinesClFunction(name, allDefined));
		return names;
	}

	/**
	 * True when NOTHING in the program can be a mutable character vector: every operator
	 * it spells is on {@link #CHARVEC_FREE_OPERATORS} or is one of its own functions. See
	 * that field for why the answer is an allowlist rather than a hunt for the
	 * constructors.
	 * @param program the top-level forms, expanded and with the libraries already pruned
	 * to what the program reaches
	 * @param defined the names the program defines as functions
	 * @return {@code true} when the charvec normalization can be left out entirely
	 */
	private static boolean charvecFreeProgram(List<LispVal> program, Set<String> defined) {
		for (LispVal form : program) {
			if (!charvecFreeForm(form, defined)) {
				return false;
			}
		}
		return true;
	}

	// A name in OPERATOR or DESIGNATOR position: safe when the allowlist knows it, when
	// the program defines it, or when it is a keyword (data, never a call).
	private static boolean charvecFreeName(String name) {
		return CHARVEC_FREE_OPERATORS.contains(name) || CHARVEC_FREE_OPERATORS.contains(LispSymbol.memberName(name))
				|| name.startsWith(":");
	}

	// One form in VALUE position. An atom is a literal or a variable read -- neither can
	// be a character vector in a program built out of the allowlist -- so only the cons
	// shapes have anything to check.
	private static boolean charvecFreeForm(LispVal form, Set<String> defined) {
		if (!(form instanceof LispCons cons)) {
			return true;
		}
		if (!(cons.car() instanceof LispSymbol head)) {
			// ((lambda ...) arg): every element is a form of its own.
			return charvecFreeForms(cons, defined);
		}
		String name = head.name();
		if (!charvecFreeName(name) && !defined.contains(name)) {
			if (Boolean.getBoolean("rontolisp.debug.charvecgate")) {
				System.err.println("[charvec-gate] the charvec normalization stays because of: " + name);
			}
			return false;
		}
		List<LispVal> parts = cons.toList();
		String member = LispSymbol.memberName(name);
		if (LispNames.isQuote(head) || member.equals(LispNames.FUNCTION)) {
			// A quoted or #'-taken symbol is a DESIGNATOR: the program can funcall it,
			// so it is read exactly like an operator.
			return charvecFreeData(cons.cdr(), defined);
		}
		if (member.equals(LispNames.DECLARE)) {
			return true;
		}
		if (member.equals(LispNames.DEFUN)) {
			// (defun name params . body) -- the name binds, the params bind.
			return charvecFreeBindings(parts.size() > 2 ? parts.get(2) : LispNil.INSTANCE, defined)
					&& charvecFreeForms(parts.subList(Math.min(3, parts.size()), parts.size()), defined);
		}
		if (member.equals(LispNames.LAMBDA)) {
			return charvecFreeBindings(parts.size() > 1 ? parts.get(1) : LispNil.INSTANCE, defined)
					&& charvecFreeForms(parts.subList(Math.min(2, parts.size()), parts.size()), defined);
		}
		if (member.equals(LispNames.DOTIMES) || member.equals(LispNames.DOLIST)) {
			// (dotimes (var count [result]) . body) -- the head of the spec binds, the
			// rest of the spec are forms.
			return charvecFreeBindings(
					parts.size() > 1 ? new LispCons(parts.get(1), LispNil.INSTANCE) : LispNil.INSTANCE, defined)
					&& charvecFreeForms(parts.subList(Math.min(2, parts.size()), parts.size()), defined);
		}
		if (member.equals(LispNames.LET) || member.equals(LispNames.LET_STAR)) {
			return charvecFreeBindings(parts.size() > 1 ? parts.get(1) : LispNil.INSTANCE, defined)
					&& charvecFreeForms(parts.subList(Math.min(2, parts.size()), parts.size()), defined);
		}
		if (member.equals(LispNames.SETQ)) {
			// (setq var value ...) -- the odd elements are the values.
			for (int i = 2; i < parts.size(); i += 2) {
				if (!charvecFreeForm(parts.get(i), defined)) {
					return false;
				}
			}
			return true;
		}
		if (member.equals(LispNames.BLOCK) || member.equals(LispNames.RETURN_FROM) || member.equals(LispNames.THE)) {
			// The second element is a NAME or a type specifier, not a form.
			return charvecFreeForms(parts.subList(Math.min(2, parts.size()), parts.size()), defined);
		}
		return charvecFreeForms(cons.cdr(), defined);
	}

	// Every element of a form list.
	private static boolean charvecFreeForms(LispVal list, Set<String> defined) {
		LispVal rest = list;
		while (rest instanceof LispCons cons) {
			if (!charvecFreeForm(cons.car(), defined)) {
				return false;
			}
			rest = cons.cdr();
		}
		return true;
	}

	private static boolean charvecFreeForms(List<LispVal> forms, Set<String> defined) {
		for (LispVal form : forms) {
			if (!charvecFreeForm(form, defined)) {
				return false;
			}
		}
		return true;
	}

	// A lambda list or a let binding list: each element binds a NAME, and a cons element
	// carries an init form beside it.
	private static boolean charvecFreeBindings(LispVal bindings, Set<String> defined) {
		LispVal rest = bindings;
		while (rest instanceof LispCons cons) {
			if (cons.car() instanceof LispCons binding) {
				if (!charvecFreeForms(binding.cdr(), defined)) {
					return false;
				}
			}
			rest = cons.cdr();
		}
		return true;
	}

	// Quoted data: every symbol in it is a designator the program could funcall.
	private static boolean charvecFreeData(LispVal data, Set<String> defined) {
		while (data instanceof LispCons cons) {
			if (!charvecFreeData(cons.car(), defined)) {
				return false;
			}
			data = cons.cdr();
		}
		if (data instanceof LispSymbol sym) {
			return charvecFreeName(sym.name()) || defined.contains(sym.name());
		}
		return true;
	}

	// True when a self-evaluating array literal (#(...)) appears anywhere in the
	// program.
	private static boolean programContainsArrayLiteral(List<LispVal> program) {
		for (LispVal expr : program) {
			if (containsArrayLiteral(expr)) {
				return true;
			}
		}
		return false;
	}

	private static boolean containsArrayLiteral(LispVal val) {
		while (val instanceof LispCons cons) {
			if (containsArrayLiteral(cons.car())) {
				return true;
			}
			val = cons.cdr();
		}
		return val instanceof am.ik.rontolisp.LispArray;
	}

	/**
	 * Whether the layout records take their packed (smaller as written) shape: where the
	 * module's data stays as it is written (a served component), and in a
	 * {@code --no-wasi} module, whose modules too small to pack would otherwise grow by
	 * the wide shape.
	 */
	private boolean packsWrittenShapes() {
		return this.noWasi || this.serve;
	}

	private static void writeLittleEndian32(ByteArrayOutputStream target, int value) {
		target.write(value & 0xFF);
		target.write((value >>> 8) & 0xFF);
		target.write((value >>> 16) & 0xFF);
		target.write((value >>> 24) & 0xFF);
	}

	private static byte[] littleEndian32(int value) {
		return new byte[] { (byte) value, (byte) (value >>> 8), (byte) (value >>> 16), (byte) (value >>> 24) };
	}

	private static DefunDecl extractSetqLambda(LispVal expr, Set<String> specials) {
		List<LispVal> parts = ((LispCons) expr).toList();
		String funcName = ((LispSymbol) parts.get(1)).name();
		List<LispVal> lambdaParts = ((LispCons) parts.get(2)).toList();
		LambdaLists.NativeForm nf = LambdaLists.toNative(lambdaParts.get(1), lambdaParts.subList(2, lambdaParts.size()),
				LambdaLists.MAX_PHYSICAL_PARAMS, funcName, specials);
		return new DefunDecl(funcName, nf.paramNames(), nf.variadic(), nf.optionals(), nf.body());
	}

	/**
	 * What the module carries of the run-time macro table and of the runtimes made beside
	 * it, by name with the index {@code _eval} and {@code _store} call it at.
	 */
	private static Map<String, Integer> evalRuntimeIndices(Map<String, WasmFunctionInfo> functions) {
		Map<String, Integer> carried = new HashMap<>();
		WasmEvalRuntimeBuilder.HOOK_PARAMS.forEach((name, params) -> {
			int index = evalRuntimeIndex(functions, name, params);
			if (index >= 0) {
				carried.put(name, index);
			}
		});
		for (String row : WasmEvalRuntimeBuilder.BINDING_ROWS) {
			WasmFunctionInfo fi = functions.get(row);
			if (fi != null) {
				carried.put(row, fi.funcIndex());
			}
		}
		return carried;
	}

	/**
	 * The {@code (setf name)} functions a {@code defun} the program evaluates can define
	 * and its code names, in a module that makes no symbol at run time: those whose name
	 * is a value of the program beside {@code defun}, and whose own symbol a compiled
	 * body or a table holds.
	 * @param stringTable the strings of every compiled body
	 * @param spelledLiterals the literal spellings those hold as run-time values
	 */
	private static List<WasmEvalRuntimeBuilder.SetfFunction> evaluatedSetfFunctions(StringTable stringTable,
			Set<String> spelledLiterals) {
		List<WasmEvalRuntimeBuilder.SetfFunction> evaluated = new ArrayList<>();
		if (spelledLiterals.contains(LispNames.DEFUN)) {
			for (String name : new java.util.TreeSet<>(spelledLiterals)) {
				StringTable.StringEntry symbol = stringTable.find(LispMacroExpander.setfFunctionName(name));
				if (symbol != null) {
					evaluated.add(new WasmEvalRuntimeBuilder.SetfFunction(stringTable.offsetOrNone(name),
							symbol.offset(), symbol.length()));
				}
			}
		}
		return evaluated;
	}

	/**
	 * The function index of a definition the eval runtime calls with {@code params}
	 * arguments, as {@link LispNames#GLOBAL_ACCESS_RUNTIME} it reaches a variable by name
	 * through, or -1 when the module does not carry it.
	 */
	private static int evalRuntimeIndex(Map<String, WasmFunctionInfo> functions, String name, int params) {
		WasmFunctionInfo fi = functions.get(name);
		if (fi == null) {
			return -1;
		}
		if (fi.paramCount() != params || fi.variadic() || fi.optionals() != 0) {
			throw new IllegalStateException(name + " is not the function the eval runtime calls");
		}
		return fi.funcIndex();
	}

	// The functions of the runtime whose getfs call the shared scan at every level: the
	// wrappers of the built-ins and the implementation's own, where a wrapper the program
	// reaches holds two getfs or more; else those holding as many, so that a scan the
	// shaker keeps has two callers. One alone is the smaller as a loop.
	private static Set<String> getfCallers(List<DefunDecl> defuns, List<LispVal> wrappers,
			java.util.function.Predicate<String> reached) {
		Map<String, Integer> counts = new LinkedHashMap<>();
		for (LispVal wrapper : wrappers) {
			counts.put(((LispSymbol) ((LispCons) ((LispCons) wrapper).cdr()).car()).name(),
					LispMacroExpander.countGetfs(List.of(wrapper)));
		}
		int least = counts.entrySet().stream().anyMatch(e -> e.getValue() >= 2 && reached.test(e.getKey())) ? 1 : 2;
		for (DefunDecl defun : defuns) {
			if (isImplementationName(defun.name)) {
				counts.put(defun.name, LispMacroExpander.countGetfs(defun.bodyExprs));
			}
		}
		counts.values().removeIf(count -> count < least);
		return counts.keySet();
	}

	/**
	 * Whether a function is one of the implementation's, by the {@code %} its name starts
	 * with (.kb/core-representation.md).
	 * @param name the function's name
	 * @return true for the implementation's
	 */
	static boolean isImplementationName(String name) {
		return name.startsWith("%");
	}

	// One injected runtime defun -- a wrapper or a shared sequence helper, a (setq name
	// (lambda ...)) form -- into Pass 1's defuns, named as injected
	// (Ctx.injectedRuntimeBody), its form kept for the dynamically-bound collection.
	private static void inject(LispVal setqLambda, List<DefunDecl> defuns, Set<String> injectedRuntimeDefuns,
			List<LispVal> injectedForms, Set<String> specials) {
		DefunDecl decl = extractSetqLambda(setqLambda, specials);
		injectedRuntimeDefuns.add(decl.name);
		defuns.add(decl);
		injectedForms.add(setqLambda);
	}

	/**
	 * A parsed defun. {@code paramNames} are the physical parameters (when
	 * {@code variadic}, the last one is the {@code &rest} parameter receiving the
	 * remaining arguments as a cons list, and the {@code optionals} names before it are
	 * physical optionals, {@link LambdaLists.NativeForm}).
	 */
	record DefunDecl(String name, List<String> paramNames, boolean variadic, int optionals, List<LispVal> bodyExprs) {

		/** A defun without physical optionals. */
		DefunDecl(String name, List<String> paramNames, boolean variadic, List<LispVal> bodyExprs) {
			this(name, paramNames, variadic, 0, bodyExprs);
		}

		/**
		 * {@return the arguments a call must pass at least}
		 */
		int required() {
			return this.paramNames.size() - (this.variadic ? 1 : 0) - this.optionals;
		}

	}

	/**
	 * A planned host-callable export wrapper: the parsed directive plus the resolved
	 * target function index and the wrapper's own type and function indices.
	 *
	 * @param decl the parsed rontolisp:wasm-export directive
	 * @param targetFuncIndex the WASM function index of the exported defun
	 * @param typeIndex the wrapper's function type index
	 * @param funcIndex the wrapper's own function index
	 */
	record ExportPlan(WasmExportCompiler.Decl decl, int targetFuncIndex, int typeIndex, int funcIndex) {
	}

	/**
	 * Registry entry for a compiled function. {@code paramCount} is the physical WASM
	 * parameter count (excluding the closure env); when {@code variadic}, the last
	 * parameter is the rest list, the {@code optionals} before it are physical optionals
	 * (an argument or the UNSUPPLIED marker, {@link WasmPhysicalArgs}), and the callable
	 * minimum is {@link #required()} arguments. {@code declaredArity} is the wrong-count
	 * report the defun's body declares ({@link DeclaredArityReport}), or {@code null}.
	 * {@code entryIndex} is the named entry of a function with a cell, whose global is
	 * {@code cellGlobal}, each -1 for every other function ({@link WasmFunctionCells}).
	 */
	record WasmFunctionInfo(String name, int paramCount, boolean variadic, int optionals, int funcId, int typeIndex,
			int funcIndex, @Nullable DeclaredArityReport declaredArity, int entryIndex, int cellGlobal) {

		/**
		 * {@return what a call of the function by name calls}: its named entry where a
		 * write by a run-time name can reach it ({@link WasmFunctionCells}), else the
		 * function.
		 */
		int callIndex() {
			return this.entryIndex >= 0 ? this.entryIndex : this.funcIndex;
		}

		/**
		 * {@return the arguments a call must pass at least}
		 */
		int required() {
			return this.paramCount - (this.variadic ? 1 : 0) - this.optionals;
		}

		/**
		 * {@return the parameters before the rest list} -- the required ones and the
		 * physical optionals
		 */
		int positional() {
			return this.paramCount - (this.variadic ? 1 : 0);
		}

	}

	/**
	 * A function compiled in Pass 2c. {@code precompiled} is non-null for an async
	 * entry/resume half ({@code WasmAsyncEmit}), whose body was compiled out of line;
	 * Pass 2c then emits those bytes verbatim.
	 */
	record LambdaInfo(int funcId, String methodName, List<String> paramNames, boolean variadic, int optionals,
			List<LispVal> bodyExprs, List<String> freeVarNames, int funcIndex, byte @Nullable [] precompiled) {

		LambdaInfo(int funcId, String methodName, List<String> paramNames, boolean variadic, List<LispVal> bodyExprs,
				List<String> freeVarNames, int funcIndex, byte @Nullable [] precompiled) {
			this(funcId, methodName, paramNames, variadic, 0, bodyExprs, freeVarNames, funcIndex, precompiled);
		}

		LambdaInfo(int funcId, String methodName, List<String> paramNames, boolean variadic, List<LispVal> bodyExprs,
				List<String> freeVarNames, int funcIndex) {
			this(funcId, methodName, paramNames, variadic, 0, bodyExprs, freeVarNames, funcIndex, null);
		}

		/**
		 * {@return the arguments a call must pass at least}
		 */
		int required() {
			return this.paramNames.size() - (this.variadic ? 1 : 0) - this.optionals;
		}

	}

	/**
	 * Per-resume emission state of the {@code --component} async state machines: the
	 * resume function's own funcId (each suspension registers a
	 * {@code TYPE_CLOSURE{resumeFuncId, frame}} waiter) and the monotonically assigned
	 * suspend-state counter ({@code $rt} dispatch values; 0 = initial entry).
	 */
	static final class AsyncResume {

		final int resumeFuncId;

		int nextState = 1;

		/**
		 * Whether the implicit top-level resume's OUTERMOST body has already been
		 * chunk-outlined ({@code WasmAsyncEmit.compileTopLevelChunkedProgn}); nested
		 * bodies (a top-level {@code let}'s, whose statements may reference its locals)
		 * must never be outlined.
		 */
		boolean topLevelChunked;

		/**
		 * Whether this resume is one piece of a long top level: it stops at its size
		 * budget and leaves the rest to the next piece, instead of sequencing the pieces
		 * itself ({@code WasmAsyncEmit.compileTopLevelPieces}).
		 */
		boolean topLevelPiece;

		/** How many statements of its body this top-level resume compiled. */
		int statementsTaken;

		/**
		 * The locals no suspend site emitted from here on spills, because nothing after
		 * it reads them: those of a finished statement of a guarded sequence, an await's
		 * own temporary once it has landed, and what an exit takes through the cleanups
		 * it runs, written and read between two sites. Locals are never recycled, so a
		 * statement's are read by its own code alone, and a back edge reaching that code
		 * again rebinds them first.
		 */
		final java.util.BitSet deadSlots = new java.util.BitSet();

		/**
		 * The locals some suspend site needs again, the only ones (with the parameters
		 * the entry stored) the prologue has to restore: any other holds the default,
		 * null, in the spill array and in a fresh frame alike.
		 */
		final java.util.BitSet spilledSlots = new java.util.BitSet();

		/**
		 * The suspend sites, each with the locals still read after it: where their stores
		 * go is decided once the body is complete
		 * ({@code am.ik.wasm.WasmMirroredLocals}).
		 */
		final List<am.ik.wasm.WasmMirroredLocals.Site> sites = new ArrayList<>();

		/** What the sites' stores would take if each were made at its site. */
		int siteStoreBytes;

		/**
		 * The local the prologue reads the spill array into; never itself spilled.
		 */
		int spillArraySlot = -1;

		/**
		 * The local every await of the body polls its future in, and a resumed one reads
		 * it back from: one future is in flight at a time.
		 */
		int futureSlot = -1;

		AsyncResume(int resumeFuncId) {
			this.resumeFuncId = resumeFuncId;
		}

	}

	/**
	 * An active unwind scope: the protected region of an {@code unwind-protect} (cleanup
	 * forms), a {@code handler-case} (the {@code %hc-depth-dec} form) or a special
	 * {@code let} (the {@code %dyn-restore} forms of its dynamic bindings, the one scope
	 * kind that exists outside EH mode too, {@code WasmLetCompiler}). {@code blockDepth}
	 * is the block-stack size when the scope was entered -- an exit escapes the scope
	 * when {@code blockDepth >=} the target block's 1-based depth at the exit site (the
	 * scope was entered inside the exit's target block). {@code trampolineDepth} is the
	 * {@code wasmCtrlDepth} marker of the scope's exit-trampoline block, lexically
	 * outside its try_table (so a throw from a cleanup cannot re-enter the scope's own
	 * handler); -1 when the scope has no trampoline (no enclosing plain-{@code return}
	 * boundary, so no {@code return} can escape it). A named {@code return-from} leaving
	 * an {@code unwind-protect} whose protected form holds one branches to the scope's
	 * NAMED trampoline, likewise outside its try_table, with the target named in
	 * {@code selectorSlot}; any other scope it leaves (a handler-case's depth counter, a
	 * special let's restores, which throw nothing) has its cleanups inlined at the exit
	 * like {@code go} (see {@link WasmReturnFromCompiler}).
	 *
	 * @param cleanupForms the cleanup forms to run when a {@code return} exits the scope
	 * @param blockDepth the block-stack size at scope entry
	 * @param trampolineDepth the {@code wasmCtrlDepth} marker of the exit trampoline, or
	 * -1
	 * @param namedTrampolineDepth the {@code wasmCtrlDepth} marker of the named exits'
	 * trampoline, or -1
	 * @param selectorSlot the local naming the target of a named exit on its way through
	 * the named trampoline, or -1
	 * @param namedTargets the blocks the named exits through this scope go to, in the
	 * order first met
	 */
	record UnwindScope(List<LispVal> cleanupForms, int blockDepth, int trampolineDepth, int namedTrampolineDepth,
			int selectorSlot, List<BlockMarker> namedTargets) {

		UnwindScope(List<LispVal> cleanupForms, int blockDepth, int trampolineDepth) {
			this(cleanupForms, blockDepth, trampolineDepth, -1, -1, List.of());
		}

	}

	/**
	 * An active block return boundary during compilation ({@code %block}, a named
	 * {@code block} or the {@code %fn-block} function boundary): the {@code
	 * wasmCtrlDepth} at which the WASM block sits (an exit branches out {@code
	 * wasmCtrlDepth - depth} levels to reach it), the block name a {@code return-from}
	 * matches against ({@code null} for {@code %block} and the {@code nil} block),
	 * whether a plain {@code return} exits it ({@code %block} and {@code (block nil
	 * ...)}), and whether it is the {@code %fn-block} function boundary -- the fallback
	 * target for a {@code return-from} whose name matches no enclosing block.
	 *
	 * @param depth the {@code wasmCtrlDepth} marker of the block
	 * @param name the block name, or {@code null} for the unnamed/nil block
	 * @param catchesPlain whether a plain {@code return} exits this block
	 * @param functionBoundary whether this is the {@code %fn-block} function boundary
	 */
	record BlockMarker(int depth, @Nullable String name, boolean catchesPlain, boolean functionBoundary, boolean tail) {

		/**
		 * A marker for a block that is not in tail position.
		 * @param depth the {@code wasmCtrlDepth} of the WASM block
		 * @param name the block name, null for an unnamed one
		 * @param catchesPlain whether it catches plain {@code return}
		 * @param functionBoundary whether it is the {@code %fn-block} fallback
		 */
		BlockMarker(int depth, @Nullable String name, boolean catchesPlain, boolean functionBoundary) {
			this(depth, name, catchesPlain, functionBoundary, false);
		}

	}

	/**
	 * The size of the {@code _start} GC-heap pre-grow allocation for this module.
	 * <p>
	 * Both scale with how much code the program carries -- the live set a library stack
	 * leaves behind grows with it, and a copying collector that cannot clear the live set
	 * by a wide margin collects every few hundred KB. A command is clamped between
	 * {@link #GC_HEAP_PREGROW_BYTES} (a program with no libraries pre-grows exactly what
	 * it always did) and {@link #GC_HEAP_PREGROW_MAX_BYTES}. A served component pays the
	 * growth on each instance, so it starts from the smaller
	 * {@link #GC_HEAP_PREGROW_SERVE_BYTES}, which a small program keeps, and takes
	 * {@link #GC_HEAP_PREGROW_SERVE_CODE_FACTOR} bytes for each byte of code past
	 * {@link #GC_HEAP_PREGROW_SERVE_FREE_CODE_BYTES}.
	 * @param userFunctionBodies the emitted user function bodies so far (Pass 2a's
	 * output; entries reserved for import wrappers are still {@code null} and count as
	 * nothing)
	 * @return the allocation size in bytes
	 */
	/**
	 * {@return the minimum page count the module's linear memory declares} At least four,
	 * and always the static data plus a bump heap at least as large as that data.
	 * <p>
	 * The headroom follows the program for the same reason the GC pre-grow does
	 * ({@code .kb/wasm-gc-heap-pregrow.md}): what the bump heap above {@code heapBase}
	 * holds is one identity per runtime-created string, so its need scales with how much
	 * a program builds at load time, not with a constant. Three fixed growth pages is
	 * ~192 KB, which cl-unicode -- 68,000 character names plus 11,172 computed Hangul
	 * ones -- exhausts before it finishes loading, trapping out of bounds with no
	 * diagnostic beyond the address. Measured there: 18 to 32 pages needed against the 76
	 * of static data this rule matches. A program with little static data keeps the old
	 * three, which is what leaves a memory-capped host (a Cloudflare Worker reactor) on
	 * the old floor rather than on a large constant.
	 * @param heapBase the first address above the static data and the intern region
	 */
	static int memoryMinPages(int heapBase) {
		int dataPages = (heapBase + 65535) / 65536;
		return Math.max(4, dataPages + Math.max(HEAP_HEADROOM_MIN_PAGES, dataPages));
	}

	private int gcHeapPregrowBytes(List<byte[]> userFunctionBodies) {
		long code = 0;
		for (byte[] body : userFunctionBodies) {
			if (body != null) {
				code += body.length;
			}
		}
		return gcHeapPregrowBytes(this.serve, code);
	}

	/**
	 * Whether this is a component serving requests under its WASI world at
	 * {@code --optimize=closed}, which asks for the smallest module and whose instance
	 * answers one request after another.
	 */
	private boolean closedService() {
		return this.serve && !this.noWasi && this.optimize.assumesOneThread();
	}

	/**
	 * The pre-grow size for a module carrying {@code codeBytes} of user code -- the
	 * formula {@link #gcHeapPregrowBytes(List)} applies, exposed for the pinning test.
	 * <p>
	 * The scaled size is QUANTIZED UP to a power of two, so that the only heap sizes any
	 * program can ask for are the floor, the ceiling and the powers of two between them
	 * -- three values today. An unquantized size is recomputed from the emitted byte
	 * count on every commit: one corpus case added to {@code ci-spec.yaml} moved it onto
	 * a size an engine defect made fatal (wasmtime before 49.0.2) and turned the WASM
	 * {@code --simd} leg red with no change to the compiler at all. Quantized, the size
	 * is a reviewed value that the corpus run covers rather than a fresh draw per build;
	 * the measurements are in {@code .kb/wasm-gc-heap-pregrow.md}.
	 * @param serve whether this is a served component (per-instance, latency-bound)
	 * @param codeBytes the emitted user function bodies' total size
	 * @return the allocation size in bytes
	 */
	static int gcHeapPregrowBytes(boolean serve, long codeBytes) {
		long scaled = serve
				? GC_HEAP_PREGROW_SERVE_CODE_FACTOR * Math.max(0, codeBytes - GC_HEAP_PREGROW_SERVE_FREE_CODE_BYTES)
				: codeBytes * GC_HEAP_PREGROW_CODE_FACTOR;
		long clamped = Math.max(serve ? GC_HEAP_PREGROW_SERVE_BYTES : GC_HEAP_PREGROW_BYTES,
				Math.min(GC_HEAP_PREGROW_MAX_BYTES, scaled));
		// Rounded UP, not to the nearest: the factor above is chosen to leave ~2x the
		// live set, and rounding down would spend exactly that margin. Both bounds are
		// powers of two, so the result never leaves the clamp.
		long quantized = Long.highestOneBit(clamped);
		if (quantized != clamped) {
			quantized <<= 1;
		}
		return (int) quantized;
	}

	/**
	 * Compiles a defun's body forms, leaving the function's value: the statements for
	 * effect, the last form in tail position.
	 */
	private static void compileDefunBody(List<LispVal> bodyExprs, Ctx funcCtx) {
		if (bodyExprs.isEmpty()) {
			// (defun f ()) -- an empty body answers nil, per CL (dissect's no-op
			// interface stubs are this shape).
			WasmExprCompiler.compileExpr(LispNil.INSTANCE, funcCtx);
		}
		for (int i = 0; i < bodyExprs.size(); i++) {
			// Non-tail statements compile for effect: a docstring materializes nothing
			// (it used to _str_build a fresh string per call), and a statement-position
			// aset/setq skips its value box.
			if (i < bodyExprs.size() - 1) {
				WasmExprCompiler.compileForEffect(bodyExprs.get(i), funcCtx);
			}
			else {
				// The last form's value is the function's: a call there is a tail call
				// (Ctx.tailPosition).
				funcCtx.tailPosition = true;
				WasmUncaughtLocations.tailForm(funcCtx, bodyExprs.get(i));
				WasmExprCompiler.compileExpr(bodyExprs.get(i), funcCtx);
			}
		}
	}

	/**
	 * Builds a function body's locals declaration and appends the body, resolving the i64
	 * scratch-local references the fusion compiler emitted as placeholders
	 * ({@link Ctx#writeI64LocalIndex}): the declaration is one {@code (ref null eq)} run
	 * for everything past {@code predeclaredSlots} followed by one {@code i64} run, so an
	 * i64 local's absolute index is {@code ctx.nextLocal + slot}. A body with no i64
	 * locals is byte-identical to the pre-stage-3 emission. A typed scratch local
	 * ({@link Ctx#writeScratchIndex}) is a run of one behind both, and the {@code f64}
	 * locals ({@link Ctx#writeF64LocalIndex}) one run behind those, resolved the same
	 * way, and the unpacked arrays' data ({@link Ctx#writeF64ArrLocalIndex}) one run
	 * behind those.
	 * <p>
	 * The placeholder is SPLICED OUT rather than overwritten in place, so a resolved
	 * reference costs the LEB length its index actually needs (one byte below 128)
	 * instead of the fixed placeholder width. That is what makes the emitted encoding
	 * minimal, and it is why the references must be ascending -- they are, being appended
	 * by one forward emission walk, and the loop says so rather than trusting it.
	 * @param ctx the function's compilation context after its body was emitted
	 * @param predeclaredSlots slots covered by the signature (params, closure env),
	 * excluded from the declared runs
	 * @param funcBody the emitted body instructions (including the terminating END)
	 * @return the complete code-section entry
	 */
	static byte[] buildLocalsAndPatch(Ctx ctx, int predeclaredSlots, ByteArrayOutputStream funcBody) {
		return assembleEntry(ctx, List.of(), ctx.nextLocal - predeclaredSlots, new byte[0], funcBody.toByteArray());
	}

	/**
	 * {@link #buildLocalsAndPatch}'s assembly, for an entry whose declaration may open
	 * with locals ahead of the {@code (ref null eq)} run (an async resume's {@code i32}
	 * state, {@link WasmAsyncEmit}; an export wrapper's scratch,
	 * {@link WasmExportCompiler}) and whose body follows a prologue: a resume body's i64
	 * and typed scratch locals -- a draw of {@code random}, a conversion, held between
	 * two instructions and never across a suspension -- are declared and resolved as any
	 * body's.
	 * @param leading the locals the declaration opens with, one run each, ahead of the
	 * {@code (ref null eq)} run
	 * @param eqLocals the {@code (ref null eq)} locals declared
	 * @param prologue instructions ahead of the body, holding no placeholder
	 * @param body the body instructions, whose placeholders {@code ctx} recorded
	 * @return the complete code-section entry
	 */
	static byte[] assembleEntry(Ctx ctx, List<Type> leading, int eqLocals, byte[] prologue, byte[] body) {
		return assembleEntry(ctx, leading, List.of(), eqLocals, prologue, body);
	}

	/**
	 * {@link #assembleEntry(Ctx, List, int, byte[], byte[])} with typed reference locals
	 * after the leading ones: one {@code (ref null T)} local of each type index given.
	 */
	static byte[] assembleEntry(Ctx ctx, List<Type> leading, List<Integer> leadingRefs, int eqLocals, byte[] prologue,
			byte[] body) {
		int numI64 = ctx.maxI64Locals;
		int numF64 = ctx.maxF64Locals;
		int numF64Arr = ctx.maxF64ArrLocals;
		int packedRuns = 0;
		for (int count : ctx.packedViewLocals) {
			packedRuns += count > 0 ? 1 : 0;
		}
		ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter writer = new WasmWriter(out);
		writer.writeUnsignedLeb128(leading.size() + leadingRefs.size() + (eqLocals > 0 ? 1 : 0) + (numI64 > 0 ? 1 : 0)
				+ ctx.usedScratch.size() + (numF64 > 0 ? 1 : 0) + (numF64Arr > 0 ? 1 : 0) + packedRuns);
		for (Type type : leading) {
			writer.writeUnsignedLeb128(1);
			writer.write(type);
		}
		for (int typeIndex : leadingRefs) {
			writer.writeUnsignedLeb128(1);
			writer.writeRefType(true, typeIndex);
		}
		if (eqLocals > 0) {
			writer.writeUnsignedLeb128(eqLocals);
			writer.writeRefType(true, Type.EQ);
		}
		if (numI64 > 0) {
			writer.writeUnsignedLeb128(numI64);
			writer.write(Type.I64);
		}
		// The typed scratch locals, a run of one each: scratchAt[k] is kind k's index.
		int[] scratchAt = new int[Ctx.Scratch.values().length];
		int nextScratch = ctx.nextLocal + numI64;
		for (Ctx.Scratch scratch : ctx.usedScratch) {
			writer.writeUnsignedLeb128(1);
			writer.writeRefType(true, scratch.type);
			scratchAt[scratch.ordinal()] = nextScratch++;
		}
		// The f64 run last: its slot 0 is the local after the scratch ones.
		int f64At = nextScratch;
		if (numF64 > 0) {
			writer.writeUnsignedLeb128(numF64);
			writer.write(Type.F64);
		}
		// The unpacked arrays' data behind it.
		int f64ArrAt = f64At + numF64;
		if (numF64Arr > 0) {
			writer.writeUnsignedLeb128(numF64Arr);
			writer.writeRefType(true, TYPE_F64ARR);
		}
		// The parameters held as their packed vector behind those, a run a width.
		int[] packedAt = new int[ctx.packedViewLocals.length];
		int nextPacked = f64ArrAt + numF64Arr;
		for (int run = 0; run < packedAt.length; run++) {
			packedAt[run] = nextPacked;
			if (ctx.packedViewLocals[run] > 0) {
				writer.writeUnsignedLeb128(ctx.packedViewLocals[run]);
				writer.writeRefType(true, TYPE_I8ARR + run);
				nextPacked += ctx.packedViewLocals[run];
			}
		}
		writer.write((Object) prologue);
		int cursor = 0;
		for (int[] ref : ctx.i64LocalRefs) {
			if (ref[0] < cursor) {
				throw new IllegalStateException(
						"i64 local placeholders out of order at " + ref[0] + " (cursor " + cursor + ")");
			}
			writer.write((Object) Arrays.copyOfRange(body, cursor, ref[0]));
			writer.writeUnsignedLeb128(ref[1] < 0 ? scratchAt[-1 - ref[1]]
					: ref[1] >= Ctx.PACKED_VIEW_SLOT_BASE
							? packedAt[(ref[1] - Ctx.PACKED_VIEW_SLOT_BASE) >> Ctx.PACKED_VIEW_RUN_SHIFT]
									+ (ref[1] - Ctx.PACKED_VIEW_SLOT_BASE & (1 << Ctx.PACKED_VIEW_RUN_SHIFT) - 1)
							: ref[1] >= Ctx.F64ARR_SLOT_BASE ? f64ArrAt + ref[1] - Ctx.F64ARR_SLOT_BASE
									: ref[1] >= Ctx.F64_SLOT_BASE ? f64At + ref[1] - Ctx.F64_SLOT_BASE
											: ctx.nextLocal + ref[1]);
			cursor = ref[0] + Ctx.I64_LOCAL_PLACEHOLDER_WIDTH;
		}
		writer.write((Object) Arrays.copyOfRange(body, cursor, body.length));
		return out.toByteArray();
	}

	/**
	 * The compilation-wide quoted-datum global allocator (.kb/quoted-data.md): one module
	 * global -- a {@code (mut (ref null eq))} = null, appended after every fixed-index
	 * global so nothing renumbers -- per DISTINCT quoted aggregate datum, filled lazily
	 * by the quote site's first evaluation, so every evaluation of one site answers the
	 * SAME object: the CL-conformant constant reading, and the interpreter's. Keyed by
	 * datum IDENTITY, so a macro expansion splicing one template datum into several sites
	 * shares one constant across them, exactly like the interpreter's shared template
	 * datum. One instance is shared across every context of a compilation,
	 * {@link WasmAsyncEmit}'s fresh contexts included.
	 */
	static final class QuoteGlobals {

		private final int base;

		private final java.util.IdentityHashMap<LispVal, Integer> byDatum = new java.util.IdentityHashMap<>();

		// One stable identity token per funcId with a shared function-value box,
		// so the box allocator below keys the same table the quoted data uses.
		private final java.util.HashMap<Integer, LispVal> funcBoxTokens = new java.util.HashMap<>();

		private final LispVal funcBoxTableToken = new am.ik.rontolisp.LispSymbol("#<function-box-table>");

		private final LispVal lineStartTableToken = new am.ik.rontolisp.LispSymbol("#<line-start-table>");

		private final LispVal symbolNameCacheToken = new am.ik.rontolisp.LispSymbol("#<symbol-name-cache>");

		// A literal's global by its (offset, length), in the order the sites met them:
		// the order _lit_init builds them in.
		private final java.util.LinkedHashMap<Long, Integer> literals = new java.util.LinkedHashMap<>();

		private final Set<Integer> literalGlobalIndices = new java.util.HashSet<>();

		private boolean literalsSealed;

		private am.ik.rontolisp.compiler.@org.jspecify.annotations.Nullable QuotedSharing sharing;

		/**
		 * The builder function index of each unit and large literal, by identity
		 * (WasmQuoteCompiler.builderFunction).
		 */
		private final java.util.IdentityHashMap<Object, Integer> builders = new java.util.IdentityHashMap<>();

		// What the function reading a constant's global is keyed by among the builders
		// (WasmQuoteCompiler.emitSlot): the constant itself keys its build.
		private final java.util.IdentityHashMap<LispVal, Object> readerKeys = new java.util.IdentityHashMap<>();

		QuoteGlobals(int base) {
			this.base = base;
		}

		/**
		 * The function a build was given.
		 * @param key the unit or the literal
		 * @return its function index, null before its first site
		 */
		@org.jspecify.annotations.Nullable
		Integer builder(Object key) {
			return this.builders.get(key);
		}

		/**
		 * Records the function a build was given.
		 * @param key the unit or the literal
		 * @param funcIndex its function index
		 */
		void builder(Object key, int funcIndex) {
			this.builders.put(key, funcIndex);
		}

		/**
		 * The key of the function that reads a constant's global.
		 * @param constant what the global is keyed by
		 * @return an object of the constant's own, the same at every site
		 */
		Object readerKey(LispVal constant) {
			return this.readerKeys.computeIfAbsent(constant, key -> new Object());
		}

		/**
		 * Finds the nodes of a datum a build has to name.
		 * @param datum the datum
		 * @return its graph, or null when it has none
		 */
		am.ik.rontolisp.compiler.@org.jspecify.annotations.Nullable QuotedGraph graphOf(LispVal datum) {
			am.ik.rontolisp.compiler.QuotedSharing current = this.sharing;
			return (current != null) ? current.graphOf(datum) : am.ik.rontolisp.compiler.QuotedGraph.of(datum);
		}

		/**
		 * Sets what {@code QuotedSharing.of} found in the program, before any body
		 * compiles.
		 * @param sharing the program's sharing
		 */
		void sharing(am.ik.rontolisp.compiler.@org.jspecify.annotations.Nullable QuotedSharing sharing) {
			this.sharing = sharing;
		}

		/**
		 * The unit a site reads a node from.
		 * @param node the node
		 * @return the unit, null when the node is no unit's entry
		 */
		am.ik.rontolisp.compiler.@org.jspecify.annotations.Nullable QuotedGraph unitOf(LispVal node) {
			am.ik.rontolisp.compiler.QuotedSharing current = this.sharing;
			return (current != null) ? current.unitOf(node) : null;
		}

		/**
		 * The module global holding this datum, allocating the next index on first sight.
		 * @param datum the quoted datum (keyed by identity)
		 * @return the global index
		 */
		int indexFor(LispVal datum) {
			Integer existing = this.byDatum.get(datum);
			if (existing != null) {
				return existing;
			}
			int index = this.base + this.byDatum.size();
			this.byDatum.put(datum, index);
			return index;
		}

		/**
		 * The stable identity token the canonical function-value box of a named function
		 * is keyed by in the table above: one object per funcId (never a datum the
		 * program quotes, and never inspected -- the table compares by identity), so the
		 * boxes share the quoted-data globals and their section without renumbering
		 * either.
		 * @param funcId the named function's funcId
		 * @return the token to pass to {@link #indexFor}
		 */
		LispVal funcBoxTokenFor(int funcId) {
			LispVal token = this.funcBoxTokens.get(funcId);
			if (token == null) {
				token = new am.ik.rontolisp.LispSymbol("#<function-box " + funcId + ">");
				this.funcBoxTokens.put(funcId, token);
			}
			return token;
		}

		/**
		 * The module global holding {@code _funcref}'s table of canonical function-value
		 * boxes, allocating the next index on first sight.
		 * @return the global index
		 */
		int funcBoxTableIndex() {
			return indexFor(this.funcBoxTableToken);
		}

		/**
		 * The module global holding a byte per descriptor past column 0 of its line, a
		 * {@code $str_bytes} array {@code _line_mark} creates and grows, allocating the
		 * next index on first sight: a compiled {@code _fresh_line_stream} call asks for
		 * it, and that is what gives the writes their bookkeeping.
		 * @return the global index
		 */
		int lineStartTable() {
			return indexFor(this.lineStartTableToken);
		}

		/**
		 * The module global holding {@code _sym_name}'s cache of names, a
		 * {@code TYPE_HASH_BUCKETS} array it creates on its first call, allocating the
		 * next index on first sight.
		 * @return the global index
		 */
		int symbolNameCache() {
			return indexFor(this.symbolNameCacheToken);
		}

		/**
		 * {@return the line table's global, -1 where no {@code _fresh_line_stream} call
		 * compiled}
		 */
		int lineStartTableIfAsked() {
			Integer index = this.byDatum.get(this.lineStartTableToken);
			return (index != null) ? index : -1;
		}

		/**
		 * The module global holding the one object of a literal, which {@code _lit_init}
		 * builds before anything else runs ({@code .kb/wasm-gc-strings.md}, "A literal is
		 * one object"), allocating the next index on first sight.
		 * @param offset the literal's offset in the string data
		 * @param length its byte length
		 * @return the global index, or -1 for a literal first met after
		 * {@link #sealLiterals}: the site builds that one itself
		 */
		int literalGlobal(int offset, int length) {
			long key = ((long) offset << 32) | (length & 0xFFFFFFFFL);
			Integer known = this.literals.get(key);
			if (known != null) {
				return known;
			}
			if (this.literalsSealed) {
				return -1;
			}
			int index = indexFor(new am.ik.rontolisp.LispSymbol("#<literal>"));
			this.literals.put(key, index);
			this.literalGlobalIndices.add(index);
			return index;
		}

		/**
		 * Whether a global holds a literal's object: one {@code _lit_init} assigns before
		 * anything reads it.
		 * @param global a global index
		 * @return whether {@link #literalGlobal} allocated it
		 */
		boolean isLiteralGlobal(int global) {
			return this.literalGlobalIndices.contains(global);
		}

		/** The globals that are literals, as the shaker asks of them. */
		Set<Integer> literalGlobalIndices() {
			return this.literalGlobalIndices;
		}

		/**
		 * Every function body is compiled: the literals with a global are the ones
		 * {@code _lit_init} builds, and no other joins them.
		 * @return whether there is one
		 */
		boolean sealLiterals() {
			this.literalsSealed = true;
			return !this.literals.isEmpty();
		}

		/**
		 * The literals one part of {@code _lit_init} builds: some 160 KB of body, under
		 * what one function may be ({@code .kb/wasm-function-body-size.md}).
		 */
		static final int LITERALS_PER_PART = 16_384;

		/**
		 * The bodies of {@code _lit_init} and the parts it goes on in: each literal built
		 * and stored into its global, {@link #LITERALS_PER_PART} a part (the last one
		 * takes what is left), a part calling the next one that has any.
		 * @param build the function that builds one, {@code (offset, length) -> string}
		 * @param parts the function index of each part, {@code _lit_init} first
		 * @param then a function to call after the last literal, -1 for none
		 * @return the encoded body of each part
		 */
		List<byte[]> literalInitBodies(int build, int[] parts, int then) {
			List<Map.Entry<Long, Integer>> all = new ArrayList<>(this.literals.entrySet());
			List<byte[]> bodies = new ArrayList<>(parts.length);
			for (int part = 0; part < parts.length; part++) {
				int from = Math.min(all.size(), part * LITERALS_PER_PART);
				int to = part == parts.length - 1 ? all.size() : Math.min(all.size(), from + LITERALS_PER_PART);
				ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
				WasmWriter w = new WasmWriter(body);
				w.write(0);
				for (Map.Entry<Long, Integer> literal : all.subList(from, to)) {
					w.write(Instruction.I32_CONST);
					w.writeSignedLeb128((int) (literal.getKey() >> 32));
					w.write(Instruction.I32_CONST);
					w.writeSignedLeb128((int) (long) literal.getKey());
					w.write(Instruction.CALL);
					w.writeUnsignedLeb128(build);
					w.write(Instruction.SET_GLOBAL);
					w.writeUnsignedLeb128(literal.getValue());
				}
				if (to < all.size()) {
					w.write(Instruction.CALL);
					w.writeUnsignedLeb128(parts[part + 1]);
				}
				else if (then >= 0 && (from < to || part == 0)) {
					w.write(Instruction.CALL);
					w.writeUnsignedLeb128(then);
				}
				w.write(Instruction.END);
				bodies.add(body.toByteArray());
			}
			return bodies;
		}

		/**
		 * How many quoted-datum globals the global section must append.
		 * @return the allocated count
		 */
		int count() {
			return this.byDatum.size();
		}

	}

	static final class Ctx {

		final WasmWriter writer;

		/**
		 * How many forms that signal ({@code error}, {@code cerror}, {@code warn},
		 * {@code signal}) enclose the form being compiled: a literal evaluated there is
		 * built at its site ({@code WasmEmitHelper.compileUnspelledLiteral}).
		 */
		int signalling;

		/**
		 * The {@code (char s i)} form a character built-in is about to compile for its
		 * code point alone, and the one {@code WasmCharCompiler.compileChar} left as a
		 * code: the hand-over between the two, by the form's identity.
		 */
		@Nullable LispCons charCodeAsked;

		@Nullable LispCons charCodeLeft;

		final ByteArrayOutputStream bodyStream;

		final StringTable stringTable;

		Map<String, Integer> locals = new HashMap<>();

		Map<String, WasmFunctionInfo> functions;

		/**
		 * Uniquely-defined fixed-arity defuns whose single body expression is a closed
		 * integer-operation tree over the parameters -- the fusion compiler substitutes
		 * their bodies at fused call sites. Empty under {@code --dynamic}.
		 */
		Map<String, DefunDecl> inlinableDefuns = Map.of();

		/**
		 * Uniquely-defined one-parameter defuns whose body is a type test or a slot read
		 * of the parameter -- a {@code defstruct}'s predicates and slot readers -- which
		 * a call site compiles as that primitive ({@link WasmStructAccess}). Empty under
		 * {@code --dynamic}.
		 */
		Map<String, DefunDecl> structAccessDefuns = Map.of();

		/**
		 * Let-bound local functions (the {@code __FLETn_f} lambdas flet lowers to) in
		 * scope whose bodies are closed integer-operation trees -- the fusion compiler
		 * substitutes them at {@code (funcall __FLETn_f ...)} sites. Scoped by
		 * {@link WasmLetCompiler} (registered for the binding's body, restored on exit);
		 * empty under {@code --dynamic}, like {@link #inlinableDefuns}.
		 */
		Map<String, WasmIntFusionCompiler.LocalIntLambda> localIntLambdas = Map.of();

		/**
		 * Unboxed (dual-representation) locals in scope: name to its (i64 slot, boxed
		 * shadow slot) pair -- see {@link WasmIntFusionCompiler.RawLocal}. Scoped by
		 * {@link WasmLetCompiler} exactly like {@link #locals}; a name in this map has NO
		 * entry in {@link #locals}.
		 */
		Map<String, WasmIntFusionCompiler.RawLocal> rawLocals = Map.of();

		/**
		 * The names with a cell this copy of a leaf's body compiles as if they had none
		 * ({@link WasmLeafVersioning}): the copy runs only while each of their cells is
		 * empty, and nothing it runs can fill one.
		 */
		Set<String> uncelled = Set.of();

		/**
		 * Whether an {@code if} over {@code integerp} tests is compiled once here: inside
		 * the copy {@link WasmFixnumVersioning} makes for the values that are no fixnums.
		 */
		boolean declinesFixnumVersions;

		/**
		 * Whether this copy of a leaf's body declines the speed trades, as
		 * {@code --optimize=size} does
		 * ({@link WasmIntFusionCompiler#speedTradesEnabled}): the copy a filled cell runs
		 * ({@link WasmLeafVersioning}), or a defun whose head declares
		 * {@code (optimize (speed 0))} at a speed level.
		 */
		boolean declinesSpeedTrades;

		/**
		 * Under {@code --optimize=size}, which of the fused and the unfused emission each
		 * integer site of this body took, and the trial running now
		 * ({@link WasmSizeChoice}); created by the first such site.
		 */
		WasmSizeChoice.@Nullable State sizeChoice;

		/**
		 * The defun's {@code flet} expansions, one per form, while
		 * {@link WasmLeafVersioning} decides whether to compile its body twice; null
		 * elsewhere.
		 */
		@Nullable IdentityHashMap<LispVal, LispVal> fletExpansions;

		/**
		 * While a leaf's body compiles twice, each {@code lambda} form's registration by
		 * the first copy, which the second reuses ({@link WasmLambdaCompiler}); null
		 * elsewhere.
		 */
		@Nullable IdentityHashMap<LispCons, WasmLambdaCompiler.Registration> lambdaRegistrations;

		/**
		 * The module global holding the raw-local sentinel (a private TYPE_CELL
		 * instance): a shadow slot ref.eq to it means "the raw i64 is authoritative". A
		 * null shadow cannot carry that meaning -- nil IS null, and a local holding nil
		 * must read as nil, not as the stale raw slot. It is also the UNSUPPLIED marker a
		 * caller passes for a physical optional it has no argument for
		 * ({@link WasmPhysicalArgs}), and the UNBOUND marker the module global of a
		 * global in {@link #unboundGlobals} holds while it has no value; the global right
		 * before it caches the symbol {@code t} ({@link #tSymGlobalIndex()}).
		 */
		int rawSentinelGlobalIndex = -1;

		/**
		 * {@return the module global caching the symbol t} -- a mutable
		 * {@code (ref null eq)} that {@code _t_sym} fills on first use, allocated right
		 * before the raw-local sentinel's
		 */
		int tSymGlobalIndex() {
			return this.rawSentinelGlobalIndex - 1;
		}

		/**
		 * Lexical variables in scope whose ARRAY representation a declaration (or an
		 * initializer this compile itself chose a representation for) pins down --
		 * consumed by the single-arm rank-1 {@code aref}/{@code %aset}/{@code length}
		 * emission ({@code WasmArrayCompiler.arrayKindOfExpr},
		 * {@code .kb/declarations-type-checks.md}). Scoped exactly like {@link #locals}:
		 * registered by the defun/lambda body setup and {@link WasmLetCompiler}, shadowed
		 * names removed, restored on scope exit.
		 */
		Map<String, am.ik.rontolisp.compiler.DeclaredArrayTypes.Pin> declaredArrays = Map.of();

		/**
		 * Lexical variables in scope a declaration pins to an interval of i64
		 * ({@link am.ik.rontolisp.compiler.DeclaredIntegerTypes}): a fused site takes
		 * such a variable without the test that would send another value to its fallback,
		 * and a {@code let} keeps it raw ({@link WasmLetCompiler}), checking what its
		 * shape does not prove. Scoped exactly like {@link #declaredArrays}.
		 */
		Map<String, WasmIntFusionCompiler.Range> declaredIntegers = Map.of();

		/**
		 * Lexical variables in scope a declaration makes floats
		 * ({@link am.ik.rontolisp.compiler.DeclaredScalarTypes}), bound and free names
		 * alike: a float site takes such a variable as an {@code f64} with no test, a
		 * false declaration trapping on the cast ({@link WasmDeclaredDoubles}). Scoped
		 * exactly like {@link #declaredIntegers}; empty at top level, under
		 * {@code --dynamic} and in an async body.
		 */
		Set<String> declaredDoubles = Set.of();

		/**
		 * The declared-float bindings kept in an {@code f64} local: name to the local's
		 * slot in the body's {@code f64} run ({@link #writeF64LocalIndex}). The local is
		 * the value at every point -- no shadow -- and a name here has no entry in
		 * {@link #locals}. Each name is in {@link #declaredDoubles} too.
		 */
		Map<String, Integer> f64Locals = Map.of();

		/**
		 * The declared arrays of doubles unpacked where their declaration starts to hold
		 * ({@link WasmDoubleArrayViews}): name to the locals holding the array's data and
		 * dimensions. The variable keeps its {@link #locals} slot. Scoped like
		 * {@link #f64Locals}; empty at top level, under {@code --dynamic} and in an async
		 * body.
		 */
		Map<String, WasmDoubleArrayViews.View> doubleArrayViews = Map.of();

		/**
		 * Lexical variables in scope that provably hold an ARRAY -- the weaker fact
		 * {@link #declaredArrays} does not carry, for an initializer that pins the value
		 * down as an array without pinning its representation ({@code (make-array n
		 * :element-type '(unsigned-byte 8))} with a COMPUTED {@code n}: an integer
		 * {@code n} packs, a dimension LIST would not, so the kind is unknown but
		 * {@code %arrayp} is true either way). Read by
		 * {@code WasmArrayCompiler.provesArrayValue} to route a {@code replace} /
		 * {@code fill} site to the array-arm-only shared runtime; scoped exactly like
		 * {@link #declaredArrays}.
		 */
		Set<String> arrayLocals = Set.of();

		/**
		 * Defun names the program defines MORE than once. A {@code defstruct} accessor's
		 * slot {@code :type} is only trusted at a call site when the accessor's generated
		 * body is the one definition the call can reach; a user redefinition of the name
		 * lands here and turns that trust off.
		 */
		Set<String> duplicatedDefunNames = Set.of();

		/**
		 * The constants whose module global can only hold the packed vector their
		 * definition builds ({@link WasmArrayCompiler#constantArrays}): what a fused read
		 * of one tests for and how long it is.
		 */
		Map<String, WasmArrayCompiler.ConstantArray> constantArrays = Map.of();

		/**
		 * In a program that can name a variable at run time, where
		 * {@link #constantArrays} is empty, the constants its analysis finds: a leaf
		 * reads one as its vector while the module global holds one of its kind and
		 * length, which the leaf tests when it starts ({@link WasmLeafVersioning}). Empty
		 * elsewhere.
		 */
		Map<String, WasmArrayCompiler.ConstantArray> leafConstantArrays = Map.of();

		Map<String, Integer> captures = Map.of();

		Set<String> boxedVars = Set.of();

		/**
		 * The specials a {@code let} of THIS function binds around the code being
		 * compiled: their binding is active here, so a read skips the UNBOUND test
		 * ({@code WasmExprCompiler.compileSymbolRef}). Per body -- a closure's body is a
		 * function of its own, run whenever -- and scoped by {@link WasmLetCompiler}.
		 */
		Set<String> boundSpecials = Set.of();

		int closureEnvSlot = -1;

		/**
		 * The funcId of the lambda body Pass 2c is emitting, or -1 anywhere else. A
		 * bundled lambda's count check ({@code WasmArityBundler.CHECK}) names it for the
		 * shared wrong-count report, so a body-declared report
		 * ({@code DeclaredArityReport}) keeps its words; a defun's check names the defun
		 * instead. Set per lambda body, never inherited: each Pass 2c body gets its own
		 * context, and no check form compiles outside those two.
		 */
		int enclosingLambdaFuncId = -1;

		List<LambdaInfo> lambdaDecls;

		/**
		 * The chunk functions of each top-level GROUP, in run order -- the functions the
		 * top-level emission compiled a spliced component's forms into but {@code _start}
		 * does not call; {@code %run-top-group} does
		 * ({@code compiler.SplicedComponentGroups}). Shared by every context of the
		 * compilation: filled while {@code _start} is built, read by the lambda bodies
		 * Pass 2c compiles.
		 */
		Map<Integer, List<Integer>> topGroupChunks;

		Set<Integer> indirectCallArities;

		/**
		 * The fdlibm functions the emitted bodies call, module-wide and MUTATED during
		 * emission like {@link #indirectCallArities}: the code section gives exactly the
		 * closure of this set real bodies and every other slot a trapping stub. Every
		 * call site goes through {@link #fdlibm}, which is what records it.
		 */
		Set<WasmFdlibmRuntimeBuilder.Fn> fdlibmUsed;

		/**
		 * Records that the body being emitted calls {@code fn} and answers its function
		 * index -- the ONE way a call to the fdlibm runtime is spelled.
		 * @param fn the function
		 * @return its fixed index
		 */
		int fdlibm(WasmFdlibmRuntimeBuilder.Fn fn) {
			this.fdlibmUsed.add(fn);
			return fdlibmFunc(fn);
		}

		/**
		 * What may arrive at the calls through a function value: half of the registry
		 * gate in {@code compile}, the other half being whether the program spells a name
		 * the registry could answer with. Told during emission rather than scanned off
		 * the source because the sequence operators reach their call through a MACRO
		 * expansion no pre-scan sees ({@code (every f l)} becomes a {@code do} loop over
		 * {@code (funcall #pred elem)}). One shared by every {@code Ctx}, like
		 * {@link #valueFuncIds}.
		 */
		WasmDesignatorFlow designatorFlow;

		/** The variables {@link #designatorFlow} knows of the function compiled here. */
		final WasmDesignatorFlow.Scope variables = new WasmDesignatorFlow.Scope();

		/**
		 * Whether a Preview 1 {@code %sleep-ms} call site was emitted, so the module
		 * imports {@code poll_oneoff} and carries the real {@code _sleep_ms}. A
		 * one-element holder shared by every {@code Ctx}, like {@link #valueFuncIds}.
		 */
		boolean[] sleepCompiled;

		/**
		 * Whether a computed {@code symbol-name} site was emitted, so the module carries
		 * the real {@code _intern} its {@code _sym_name} canonicalizes through. Shared by
		 * every {@code Ctx}, like {@link #sleepCompiled}.
		 */
		boolean[] symbolNameCompiled;

		/**
		 * Whether a {@code %string-hash} site was emitted, so a string's hash field holds
		 * that number and the module's {@code _hash} reads it as the site does. Shared by
		 * every {@code Ctx}, like {@link #sleepCompiled}.
		 */
		boolean[] stringHashCompiled;

		/**
		 * Whether a site making a hash table was emitted. A module with none and no JSON
		 * codec holds no table, whatever it asks of one, so its {@code _hash} places
		 * nothing. Shared by every {@code Ctx}, like {@link #sleepCompiled}.
		 */
		boolean[] hashTableMade;

		/**
		 * Whether a {@code vector-push-extend} was emitted whose extension is no literal
		 * in range, so {@code _vec_push} checks the one it gets. Shared by every
		 * {@code Ctx}, like {@link #sleepCompiled}.
		 */
		boolean[] extensionCompiled;

		/**
		 * Whether a {@code %datum-text} site was emitted, so {@code _tilde} renders the
		 * directives of a computed datum. Shared by every {@code Ctx}, like
		 * {@link #sleepCompiled}.
		 */
		boolean[] datumTextCompiled;

		/**
		 * What the array type tests ask of {@code _array_kind}. Shared by every
		 * {@code Ctx}, like {@link #sleepCompiled}.
		 */
		WasmArrayKind.Asked arrayKindsAsked;

		/**
		 * Whether the body being emitted is INJECTED runtime rather than the user's
		 * program -- a {@code BuiltinFunctionWrappers} catalog entry or one of the shared
		 * sequence helpers: what it spells is no name the program holds
		 * ({@link #userSpelledLiterals}).
		 */
		boolean injectedRuntimeBody = false;

		/**
		 * The funcIds of lambdas created while {@link #injectedRuntimeBody} was set --
		 * the comparator {@code stable-sort} builds, {@code complement}'s closure -- so
		 * Pass 2c can re-enter each of those bodies with the same answer. One mutable set
		 * shared by every {@code Ctx}, like {@link #valueFuncIds}.
		 */
		Set<Integer> injectedRuntimeLambdas;

		/**
		 * The defun a context's code is written in -- a defun's own name, the one around
		 * a lambda -- or {@code null} at the top level: a literal form compiled ahead is
		 * left to the compiled {@code eval} when its function fails
		 * ({@code CompiledAheadSite}).
		 */
		@Nullable String writtenIn;

		/**
		 * The {@link #writtenIn} of each lambda's creation site, by funcId. One mutable
		 * map shared by every {@code Ctx}, like {@link #injectedRuntimeLambdas}.
		 */
		Map<Integer, String> lambdaWrittenIn;

		/**
		 * The funcIds this program can reach as a first-class FUNCTION VALUE, recorded as
		 * Pass 2 emits them: every {@code (function name)} closure
		 * ({@link WasmFunctionFormCompiler#compileNamed}) and every {@code (lambda ...)}
		 * value ({@link WasmLambdaCompiler#emitClosureValue}). Shared by every
		 * {@code Ctx} (one mutable set, like {@link #indirectCallArities}) and read after
		 * the last body is emitted to decide which targets need a
		 * {@code buildDispatchBody} case -- see {@code registryFuncIds} in
		 * {@code compile}. A funcId absent here is called only DIRECTLY, so the arity
		 * dispatchers have no reason to name it and {@code --optimize} can shake it out.
		 */
		Set<Integer> valueFuncIds;

		/**
		 * The function each of {@link #valueFuncIds} is made in (one holder shared by
		 * every {@code Ctx}, like {@link #valueFuncIds}); see {@link #noteFunctionValue}.
		 */
		WasmValueMakers valueMakers;

		/**
		 * Whether the finished module numbers its function values anew
		 * ({@link WasmValueNumbers}): a funcId in a body is then a late constant.
		 */
		boolean lateFuncIds;

		/**
		 * Every literal spelling Pass 2 emitted as a runtime VALUE the program can hold
		 * -- a quoted/self-evaluating symbol's name, a string literal's framed form, a
		 * keyword -- recorded where the value is built
		 * ({@link WasmEmitHelper#compileStringLiteral} and the few emitters that build a
		 * literal-derived value directly). Shared by every {@code Ctx} (one mutable set,
		 * like {@link #valueFuncIds}) and read after the last body is emitted by
		 * {@code registryFuncIds}: a runtime symbol designator can only ever BE one of
		 * these (or a builder's product from one), so the name-registry probes read this
		 * set rather than the whole string table -- an entry the compiler interned for a
		 * private table (an instance-layout slot name, a printer piece, a registry row)
		 * is not a name the program spells, and must not arm a dispatch-ladder case.
		 */
		Set<String> spelledLiterals;

		/**
		 * The subset of {@link #spelledLiterals} the USER's program spells -- everything
		 * emitted while {@link #injectedRuntimeBody} was clear. The name-registry gate
		 * reads this rather than the full set: the wrapper catalog quotes {@code 'list},
		 * {@code 'cons}, {@code 'string} and friends as type designators inside its own
		 * bodies, which name wrapper defuns without any of them ever being a function
		 * designator, and reading the full set therefore armed the registry for every
		 * program ever compiled. {@code registryFuncIds} still reads the full set: once
		 * the registry is live, a row is cheap and a spelling anywhere can reach it.
		 */
		Set<String> userSpelledLiterals;

		/**
		 * The {@code cl} function names this compile has already warned about, so an
		 * override that happens at fifty call sites reports once (one mutable set shared
		 * by every {@code Ctx}, like {@link #valueFuncIds}). See
		 * {@link am.ik.rontolisp.compiler.ClRedefinitionWarnings}.
		 */
		Set<String> warnedClRedefinitions = new HashSet<>();

		int[] nextFuncId;

		int nextLocal = 0;

		boolean dynamic = false;

		/**
		 * What this module is being optimized FOR. The emitters ask it exactly one
		 * question -- {@link OptimizeLevel#prefersSizeOverSpeed()} -- at the two places
		 * that deliberately spend bytes on speed: {@link WasmIntFusionCompiler}'s entry
		 * points (a fused site emits its tree twice) and {@link WasmLetCompiler}'s
		 * unboxed-local eligibility. Dead-code elimination is not decided here; it is a
		 * post-pass over the finished module.
		 */
		OptimizeLevel optimize = OptimizeLevel.DEFAULT;

		/**
		 * Whether this body is written for its bytes: every one at the size levels, at
		 * the speed levels one that declines their trades ({@link #declinesSpeedTrades}).
		 * It takes each site's emission "at the size levels", whose calls are of
		 * functions every module has until the shake.
		 */
		boolean prefersSize() {
			return this.optimize.prefersSizeOverSpeed() || this.declinesSpeedTrades;
		}

		/**
		 * True when the wasi:*-binding library splices back this build's I/O primitives
		 * (http.lisp / wait.lisp / sockets.lisp / environment.lisp over their
		 * wit-imported wasi:* surfaces) -- i.e. {@code --component} WITHOUT
		 * {@code --no-wasi}. A {@code --component --no-wasi} reactor deliberately sets
		 * this false: its primitives keep the Preview 1 {@code --no-wasi} contract (print
		 * discards, the rest trap or signal), and only the final wrap differs.
		 */
		boolean component = false;

		/**
		 * True when the program asks {@code file-position} at all (by name, or through an
		 * indexed {@code with-input-from-string}): the operator compiles to the runtime
		 * call rather than the nil constant, and {@code WasmOpenCompiler} starts an
		 * APPENDING stream's position at the end of its file.
		 */
		boolean filePosition = false;

		/**
		 * True under {@code --no-wasi} (Preview 1 reactor or reactor component): the WASI
		 * import slots are internal stubs. Read by the reject sites whose "requires
		 * --component" messages would otherwise mislead a reactor build.
		 */
		boolean noWasi = false;

		/**
		 * True under {@code --component --no-wasi}: the zero-import REACTOR COMPONENT,
		 * which {@link #component} deliberately reports as false (it carries none of the
		 * wasi:*-binding splices). What distinguishes it here is its entry shape: its top
		 * level runs at INSTANTIATION, so the host hooks a core module offers -- and can
		 * be told to call before {@code _initialize} -- do not exist on it.
		 */
		boolean reactorComponent = false;

		/**
		 * True under {@code --no-wasi --host-random}: the {@code random_get} slot
		 * forwards to a host import instead of the module-local stub, so the bytes behind
		 * {@code rontolisp::%random-byte} really are the host's -- and the module-local
		 * generator {@code random} draws from can be seeded from them. Read by that one
		 * site, which must not stand in for a host, and by {@code WasmRandomCompiler},
		 * which emits seeding exactly when there IS a host to ask.
		 */
		boolean hostRandom = false;

		/**
		 * True under {@code --no-wasi --host-fetch} and for a {@code --native} output:
		 * {@code rontolisp:fetch} is a {@code HostFetchLibrary} splice (over the injected
		 * {@code env.fetch} host import, or over the runner's {@code rlhttp} imports), so
		 * the fetch call site falls through to the ordinary defun path instead of the
		 * Preview 1 / no-wasi rejection.
		 */
		boolean hostFetch = false;

		/**
		 * True when a socket dispatch provider is spliced (sockets.lisp under
		 * {@code --component}, runner-sockets.lisp on a {@code --native} module): the
		 * {@code rontolisp:tcp-*} call sites fall through to the spliced defuns instead
		 * of the Preview 1 call-time refusal. Not the function table: a native taken as a
		 * VALUE registers a wrapper under the built-in's own name, whose body is the call
		 * site itself, so a table test sent {@code #'rontolisp:tcp-connect} into a loop.
		 */
		boolean socketsSpliced = false;

		// True in a rontolisp:http-handler (serve-mode) component.
		boolean serve = false;

		/**
		 * True when the program uses {@code handler-case}/{@code ignore-errors}/
		 * {@code unwind-protect}: the module carries the {@code $lisp-cond} exception tag
		 * and {@code %error}/{@code %error-cond} throw it instead of trapping. Requires
		 * the host's exception-handling proposal (default-on since wasmtime 47;
		 * {@code -W exceptions=y} on 37-46).
		 */
		boolean ehMode = false;

		/**
		 * True when the program throws on the block-exit tag -- it lowers a cross-lambda
		 * {@code return-from}, or it uses {@code catch}/{@code throw}, which share the
		 * tag. The tag (index 1) is then emitted and {@code handler-case} is made
		 * block-exit aware (it lets such an unwind through, decrementing the handler
		 * depth). Gated so a program with neither stays byte-identical.
		 */
		boolean blockExitTag = false;

		/**
		 * True when the program uses the restart system
		 * ({@code LispMacroExpander.usesRestartSystem}): the error/warn/signal/cerror
		 * expansions gain the {@code %run-handlers} signal hook and the real
		 * {@code cerror}, matching the restart-runtime defuns
		 * {@code expandTopLevelDefinitions} injected. Off, every signal expansion is
		 * byte-identical to the pre-restart build.
		 */
		boolean restartMode = false;

		/**
		 * True when the program both signals and establishes a {@code handler-case}
		 * ({@code LispMacroExpander.needsSignalClauseMatch}): {@code handler-case} pushes
		 * its clause types on the dynamic {@code %handler-clusters%} stack and
		 * {@code %signal-cond} throws only when an armed clause MATCHES the condition
		 * (through the injected {@code %hc-match-p} defun), so a handler-case whose
		 * clauses do not match is declined and the signal falls through to nil (CLHS
		 * 9.1.4.1). Off, {@code %signal-cond} keeps the historical depth-counter emission
		 * and stays byte-identical.
		 */
		boolean signalClauseMatch = false;

		/**
		 * True when the program establishes a handler landing pad
		 * ({@code LispMacroExpander.establishesLandingPad}): a {@code %program-error}
		 * signal then carries a fresh {@code program-error} instance (whose layout
		 * {@code usedLayoutTags} bakes on the same answer), so a {@code program-error}
		 * clause matches it. Without a pad nothing can observe the class and the signal
		 * takes the plain {@code %error} channel, byte-identically.
		 */
		boolean hasLandingPad = false;

		/**
		 * True when the program MENTIONS a printer-control variable
		 * ({@code LispMacroExpander.usesPrintControls}: {@code *print-case*},
		 * {@code *print-length*}, {@code *print-level*}, {@code *print-gensym*},
		 * {@code *print-base*}, {@code *print-radix*} -- or a {@code write-to-string}
		 * keyword binding one): every printing operator is rewritten onto the
		 * {@code %print-cased} renderer, which applies the variables to each value. Off,
		 * the printing operators compile exactly as they always did.
		 */
		boolean printControls = false;

		/** {@link PackagePrinter#rawPrin1Asks}. */
		boolean rawPrin1Asks() {
			return PackagePrinter.rawPrin1Asks(this.functions::containsKey);
		}

		/**
		 * Whether the printing operators themselves are rewritten: not where the raw
		 * {@code prin1} asks, which they have do so while it converts.
		 */
		boolean routesPrintControls() {
			return this.printControls && !rawPrin1Asks();
		}

		/**
		 * True when the program itself names a printer-control variable
		 * ({@code LispMacroExpander.mentionsPrintControlVariable}) -- as opposed to being
		 * routed through {@code %print-cased} for its {@code *package*} alone -- which is
		 * what decides whether the walk's case-fold and re-basing leaves are compiled in
		 * ({@code LispMacroExpander.expandPrintCasedLeaf}).
		 */
		boolean printControlVariables = false;

		/**
		 * True when the program can build a SYNONYM STREAM ({@code make-synonym-stream}
		 * is the only way to, and it has no read syntax), so every stream-designator
		 * resolution has to run through {@code %SYNONYM-TARGET}. A program that never
		 * spells it keeps its exact bytes.
		 */
		boolean usesSynonymStreams = false;

		/**
		 * True when the program names {@code input-stream-p} or {@code output-stream-p}:
		 * only then do they answer the REAL direction
		 * ({@code LispMacroExpander.expandStreamDirectionP}).
		 */
		boolean asksStreamDirection = false;

		/**
		 * True when the program writes {@code (make-hash-table :test 'equalp)} somewhere,
		 * so a table can carry the FOLD FLAG in its header count and the three table
		 * primitives run a key through {@code _equalp_key} before placing it. A program
		 * that writes none keeps its exact bytes: the count is the plain entry count and
		 * no site emits a fold.
		 */
		boolean usesEqualpHashTables = false;

		/**
		 * True when a Java array of the module may keep its class in the flag slot of its
		 * meta cons ({@link WasmArrayCompiler#compileArrayJavaClass}), which
		 * {@code adjustable-array-p} then tells from a flag.
		 */
		boolean keepsJavaArrayClasses = false;

		/**
		 * Which objects of the module carry the trailing identity-hash slot
		 * ({@code WasmIdentityHashRuntimeBuilder}): every one when the program writes
		 * {@code (make-hash-table :test 'eq)} or {@code (make-hash-table :test 'eql)}
		 * somewhere, whose table can carry the two-bit TEST TAG in its header count, the
		 * table primitives comparing and placing by it, the SAME answer. The type section
		 * declares the slot and every allocation site pushes its 0 through
		 * {@code WasmEmitHelper.emitNewCons/emitNewCell/emitNewInstance} by this one
		 * answer. Carried into each top-level chunk context like the fold flag above, for
		 * the same agreement reason; a program with neither keeps its exact bytes.
		 */
		IdentitySlots identitySlots = IdentitySlots.NONE;

		/**
		 * True when an OPEN stream VALUE ({@code LispLayout.STREAM}) can exist in this
		 * module -- the program spells a stream constructor, or names
		 * {@code *error-output*} whose seeded default is one
		 * ({@code LispMacroExpander.mayCreateStreamValues}). It gates BOTH halves of the
		 * representation: the instance wrap a producer emits and the
		 * {@code %STREAM-TARGET} unwrap a consumer emits, so the two can never disagree
		 * and a program the scan says no about keeps raw handles end to end.
		 */
		boolean usesStreamValues = false;

		/**
		 * True when a stream check answers the stream nil stands for
		 * ({@code StreamOperandChecks.Result.resolvesDesignators}).
		 */
		boolean resolvesStreamDesignators = false;

		/**
		 * The computed open option values the program can pass
		 * ({@link OpenAdmission#of}).
		 */
		OpenAdmission openAdmission = OpenAdmission.LITERAL_ONLY;

		/**
		 * Whether an {@code open} can take a file stream as its filespec
		 * ({@link FileStreamPaths#mayTakeStream}): every {@code open} records its path
		 * then.
		 */
		boolean pathMayTakeStream = false;

		/**
		 * The UPGRADED element types this program's {@code make-array} calls can leave on
		 * a general array, as a bit mask over {@code ArrayElementTypes} codes
		 * ({@link LispMacroExpander#makeArrayElementTypeCodes}); 0 when none does.
		 * {@code array-element-type}'s general arm reads the meta marker word and builds
		 * the answer, and it emits ONLY the arms this mask names -- so a program that
		 * never asks for a specialized element type compiles byte-identically and one
		 * that asks for a single width pays for that width alone.
		 */
		int typedArrayCodes = 0;

		/**
		 * True when the {@code %seq-string} helper is injected for this program, i.e. the
		 * program itself writes a {@code (concatenate 'string ...)} with an argument that
		 * is not a literal string. Only then does the string-family lowering normalize
		 * its arguments through it -- the {@code concatenate 'string} forms the macro
		 * expander produces during codegen already hold strings, so every other program
		 * stays byte-identical.
		 */
		boolean usesSeqString = false;

		/**
		 * True when the program contains a flipped string PRODUCER
		 * ({@code MutableStringProducers.programUsesAny}): only then do the
		 * {@code concatenate 'string} / case-family / {@code format nil} /
		 * string-stream-capture / {@code read-line} sites wrap their fresh result through
		 * {@code _to_mut_str}, giving it a writable identity. The JVM backend wraps under
		 * the SAME scan, which is what keeps the backends agreeing on which results carry
		 * identity.
		 */
		boolean mutableStringProducers = false;

		/**
		 * True when a MUTABLE CHARACTER VECTOR can exist at run time, i.e. when the
		 * program can reach one of this backend's three charvec CONSTRUCTORS -- a
		 * {@code make-array} of a character element type
		 * ({@link WasmArrayCompiler#compileMake}), the {@code subseq} string lane
		 * ({@code _subseq_str}) and the flipped producers' wrap ({@code _to_mut_str}).
		 * When it is false nothing can BE one, so the boundary normalization
		 * ({@code _charvec_to_str}, inserted after every string consumer's operand and at
		 * the entry of {@code _equal}/{@code _hash}/{@code _print_val}/{@code _princ_val}
		 * / {@code _str_to_mem}) is emitted NOWHERE and the six functions behind it are
		 * never rooted -- 1,961 bytes on a module that never makes one
		 * ({@code .kb/wasm-gc-strings.md}).
		 *
		 * <p>
		 * A wrong {@code false} would be a silently WRONG answer at the boundary rather
		 * than a crash, so each of the three constructors carries a compile-time throw
		 * against this flag (the {@code SpecialVarCollector} discipline): an
		 * under-approximating scan fails the build at the constructor site instead of
		 * shipping a module that hands the host a rendered-as-nothing character vector.
		 */
		boolean charvecPossible = true;

		/**
		 * The functions of the runtime whose {@code getf}s are calls of
		 * {@code %getf-runtime} at every level.
		 */
		Set<String> getfCallers;

		/**
		 * The names of the INJECTED runtime defuns -- the built-in wrapper catalog and
		 * the shared sequence helpers. Read only by the charvec gate's guard: those
		 * bodies are compiled as if a character vector were possible, so a call REACHING
		 * one from the program's own code while the gate is closed would be the one way a
		 * charvec could exist after all ({@link WasmEmitHelper#requireNoCharvecHelper}).
		 */
		Set<String> injectedRuntimeDefunNames = Set.of();

		/**
		 * The wasm global index of the handler-depth counter (a {@code (mut i32)} = 0
		 * appended after the user-variable globals), or -1 outside EH mode. The
		 * {@code handler-case} region increments/decrements it (the JVM
		 * {@code _hcDepthTl} parity) so {@code %signal-cond} raises only under an
		 * established handler.
		 */
		int ehDepthGlobalIndex = -1;

		/**
		 * The operator register, a {@code (mut i32)}: a call to the numeric runtime
		 * compiled inside a named operator's form stores the operator's packed report
		 * prefix here for the call's duration, and the {@code _type_err_*} landings read
		 * (and clear) it ({@link WasmOperandTypes}). -1 outside EH mode, where the
		 * landings trap without a message.
		 */
		int operandOpGlobalIndex = -1;

		/** The module's operator table ({@link WasmOperandTypes.Operators}). */
		WasmOperandTypes.Operators operandOperators = WasmOperandTypes.Operators.NONE;

		/**
		 * The {@code --report-locations} state shared by every context of the module, or
		 * {@code null} when the option is off or the module is not in EH mode
		 * ({@link WasmUncaughtLocations}).
		 */
		WasmUncaughtLocations.@Nullable Module uncaughtLocations;

		/**
		 * The frame of the function body compiling into this context, or {@code null}
		 * outside one ({@link WasmUncaughtLocations#open}).
		 */
		WasmUncaughtLocations.@Nullable Frame ucFrame;

		/**
		 * The hop the NEXT lambda registered here is an async body under -- set by
		 * {@code %async-run} over its thunk, consumed by the lambda's registration;
		 * {@code null} for none ({@link WasmUncaughtLocations#hopText}).
		 */
		@Nullable String ucPendingHop;

		/**
		 * The name of the defun whose body compiles into this context, under
		 * {@code --report-locations}: what an async body it runs names its hop after,
		 * whether or not the defun is a frame itself
		 * ({@link WasmUncaughtLocations#hopText}).
		 */
		@Nullable String ucFunctionName;

		/**
		 * Under {@code --report-locations}, the name the program function this context's
		 * code is WRITTEN in was defined under -- a defun's own, the one around a lambda
		 * -- or {@code null} for none (the top level, an async body): what a lambda frame
		 * built here is named ({@link WasmUncaughtLocations#registerLambda}).
		 */
		@Nullable String ucWrittenIn;

		/**
		 * Under {@code -Drontolisp.wasm.debug-func-sizes}, the function this context's
		 * code is written in -- a defun's name, a lambda's label -- which a lambda built
		 * here is labelled with in the dump; {@code null} at the top level.
		 */
		@Nullable String debugOwner;

		/**
		 * The operator of the innermost form being compiled (set by
		 * {@code WasmExprCompiler.compileCons}).
		 */
		@Nullable String operator;

		/**
		 * True under {@code --simd}: the vectorizable {@code vec:} kernels are routed to
		 * the {@link WasmVecSimdRuntimeBuilder} v128 helpers at their call sites, and a
		 * packed float array's {@code TYPE_FARRAY} data field holds a {@code TYPE_VBLOCK}
		 * over an {@code (array (mut v128))} of lane groups rather than a
		 * {@code TYPE_F64ARR}/{@code TYPE_F32ARR}. One module only ever uses one
		 * representation, so every packed reader/writer branches on this flag at COMPILE
		 * time.
		 */
		boolean simd = false;

		/**
		 * {@link WasmLispCompiler#userFuncBase()} -- the index of the first user defun.
		 */
		int userFuncBase = FUNC_USER_BASE;

		/**
		 * {@link WasmLispCompiler#callArityCeiling()} -- the widest {@code funcall} this
		 * module dispatches per arity. A site past it compiles to a call-time signal.
		 */
		int callArityCeiling = MAX_CALLABLE_ARITY;

		/**
		 * The index of {@code _dispatch_11}, the first dispatcher past the fixed block.
		 * Only read for an arity above {@link WasmLispCompiler#MAX_CALLABLE_ARITY}, which
		 * {@link #callArityCeiling} already gates.
		 */
		int extraDispatchFuncBase = FUNC_USER_BASE;

		/**
		 * The module index of {@code _arity_chk}, or {@code -1} when this module carries
		 * no wrong-argument-count guard. A literal {@code (apply #'f ... list)} compiles
		 * to a physical direct call that reaches no dispatcher, so nothing else can
		 * report a wrong count for it (see {@code WasmLispCompiler.arityChkFuncIndex}).
		 */
		int arityChkFuncIndex = -1;

		/**
		 * Whether a guarded call site bakes a built-in callee's funcId into the shape it
		 * hands {@code _arity_chk}, so the report names the operator
		 * ({@code WasmLispCompiler.emitsArityMessage}).
		 */
		boolean namesArityOperators;

		/**
		 * The number of emitted defun bodies -- the defuns LIST size, one module function
		 * per definition. NOT {@link #functions}{@code .size()}: that map holds one entry
		 * per NAME, so a redefined defun (fast-http redefines 11 struct readers) makes it
		 * smaller, and any function index reserved from it (a top-level chunk, a lambda,
		 * an async entry/resume) points below the real lambda region by the number of
		 * redefined entries.
		 */
		int numDefuns = 0;

		/**
		 * True for the single context that compiles top-level forms (the {@code _start}
		 * body), false for defun/lambda bodies. When {@link #usesEval} is also set, a
		 * top-level global variable binding is mirrored into the eval runtime's global
		 * environment ({@code GLOBAL_ENV}) so an eval'd expression can resolve it.
		 */
		boolean topLevel = false;

		/** True when the program uses the embedded {@code eval} runtime. */
		boolean usesEval = false;

		/**
		 * True when a special can lose its value at run time -- the program calls
		 * {@code makunbound} or {@code progv}
		 * ({@code LispMacroExpander.programUnbindsSpecials}) -- so no read skips its
		 * UNBOUND test for a binding of its own frame ({@link #boundSpecials}).
		 */
		boolean unbindsSpecials = false;

		/**
		 * The one statement whose value the emitter is dropping, or {@code null}. Set
		 * immediately before a {@code defvar}/{@code defparameter}/{@code defconstant} at
		 * the top level, or a {@code fresh-line} in any statement position, is compiled;
		 * {@link WasmDefvarCompiler} and {@link WasmFreshLineCompiler} clear it when they
		 * take the offer and leave no value (see {@code compiler/ToplevelStatements},
		 * {@code .kb/toplevel-statement-values.md}). Keyed by the cons IDENTITY, and
		 * cleared on acceptance, so the emitter can tell whether the offer was taken --
		 * an offer the dispatch did not route to those compilers leaves a value on the
		 * stack and still gets its drop -- and so a form nested in this one's arguments
		 * cannot take it.
		 */
		@Nullable LispVal valueDropped;

		Set<String> userDefunNames = Set.of();

		/**
		 * The defuns whose lambda list takes the counts of the built-in they are named
		 * after (compiler/BuiltinCallArity#builtinShapedDefuns): a direct call of one is
		 * judged, and reported, as the built-in rather than by the defun's own check.
		 */
		Set<String> builtinShapedDefuns = Set.of();

		/**
		 * Whether the program calls {@code fmakunbound} anywhere. When it does, a LITERAL
		 * {@code (fboundp 'x)} may no longer be folded to a bare constant: the retired
		 * name must answer nil, so the fold is emitted behind a runtime tombstone probe
		 * of {@code GLOBAL_FENV} ({@link WasmSymbolApiCompiler#compileFboundp}).
		 */
		boolean usesFmakunbound = false;

		/**
		 * The names whose function only {@code GLOBAL_FENV} holds: those with a
		 * {@code (setf (symbol-function 'n) ...)} forwarder defun
		 * ({@link LispMacroExpander#symbolFunctionForwarderNames}) and the nested defuns
		 * a run-time name can reach ({@code compiler/NestedDefunNamespace}). {@code #'n}
		 * and a literal {@code fboundp} read {@code GLOBAL_FENV} for them.
		 */
		Set<String> fenvForwarders = Set.of();

		/**
		 * The global a literal reference reads a name's {@code GLOBAL_FENV} binding from,
		 * in constant time ({@link WasmFunctionCells}): the names a write by a run-time
		 * name can reach and those of {@link #fenvForwarders}.
		 */
		Map<String, Integer> functionCells = Map.of();

		/** The index of {@code _fc_restore}, or -1 in a module with no cell. */
		int functionCellRestore = -1;

		/**
		 * Whether a run can build a {@code (setf place)} list whose place holds the other
		 * number of colons than a {@code (setf place)} function's
		 * ({@code DesignatorSpellings.placeTakesOther}).
		 */
		boolean placesTakeOther = false;

		/**
		 * Whether the program can bind a function name the compile cannot see -- a
		 * runtime {@code eval}'s {@code defun}, {@code load}, or a write through a
		 * computed name ({@link LispMacroExpander#writesComputedFunctionName}). When it
		 * can, a call of a name no definition has, {@code #'name} and a literal
		 * {@code fboundp} of it read {@code GLOBAL_FENV} when they run.
		 */
		boolean bindsRuntimeFunctionNames = false;

		/**
		 * Whether the program can create, delete or rename packages at run time. When it
		 * does, the package lowerings consult the {@code %runtime-packages%} table before
		 * their baked answers (see {@code .kb/packages.md}); read off the resolver after
		 * {@code resolveProgram}. Every other program keeps the baked-only lowerings and
		 * stays byte-identical.
		 */
		boolean usesRuntimePackages = false;

		/**
		 * The package designators the program's {@code defpackage}s and the built-in
		 * registry make resolvable, mapped to the canonical package name -- the table a
		 * COMPUTED {@code (find-package x)} is answered from, since the compiled runtime
		 * has no registry ({@link LispMacroExpander#expandRuntimeFindPackage}).
		 */
		Map<String, String> packageTable = Map.of();

		/**
		 * Every registered package mapped to the packages it uses -- the table
		 * {@code list-all-packages} / {@code package-use-list} /
		 * {@code package-used-by-list} are answered from, for the same reason
		 * {@link #packageTable} exists ({@link LispMacroExpander#expandPackageQuery}).
		 */
		Map<String, java.util.List<String>> packageUseTable = Map.of();

		/**
		 * The registry's answer to which symbol a read/compile-time package reaches under
		 * a name -- what the {@code find-symbol} / {@code intern} lowerings fold a
		 * literal lookup against and route a computed one through {@code %baked-access}
		 * by.
		 */
		am.ik.rontolisp.macro.BakedSymbolAccess bakedSymbolAccess = am.ik.rontolisp.macro.BakedSymbolAccess.NONE;

		/**
		 * The table the printer drops an accessible symbol's package qualifier from
		 * ({@link LispMacroExpander#expandSymbolPrintBareP}), baked from the resolver's
		 * final registry when the program can print under a package other than
		 * {@code cl-user} ({@link LispMacroExpander#printsUnderAPackage}); null
		 * otherwise, which lowers the check to a constant.
		 */
		am.ik.rontolisp.@Nullable SymbolPrintTable symbolPrintTable;

		/**
		 * {@code defstruct} accessor names to their 1-based slot position, collected by
		 * the pre-pass in {@link WasmLispCompiler#compile}; {@code setf} expansion treats
		 * these as places. Shared across every context.
		 */
		Map<String, Integer> structAccessors = Map.of();

		/**
		 * The CLOS registry (classes, generics, slot positions), collected by the
		 * pre-pass in {@link WasmLispCompiler#compile}; {@code make-instance}/
		 * {@code slot-value} expansion resolves through it. Shared across every context.
		 * Assigned in the constructor only: a registry is pre-seeded with the condition
		 * hierarchy, and a context is built per compiled body, so a field initializer
		 * here seeded one per body only for the constructor to discard it.
		 */
		ClosRegistry closRegistry;

		/**
		 * The capture walk's answers so far ({@link FreeVarAnalyzer.CaptureMemo}): every
		 * scope asks, and an enclosing scope's walk has covered a nested one's body.
		 * Shared across every context of one compilation.
		 */
		final FreeVarAnalyzer.CaptureMemo captureMemo;

		/**
		 * Names of top-level global variables; each has a wasm global in
		 * {@link #globalIndices}.
		 */
		Set<String> globals = Set.of();

		/**
		 * Names of the program's NON-top-level {@code defun}s (a subset of
		 * {@link #globals}): each lowers to {@code (setq name (lambda ...))}, so the
		 * function value lives in the global variable and nowhere else. A call site and a
		 * {@code #'name} must therefore dispatch through the variable BEFORE the
		 * late-binding fallback, which under {@code --dynamic} resolves the runtime
		 * FUNCTION namespace -- where a nested defun never appears.
		 */
		Set<String> nestedDefunNames = Set.of();

		/**
		 * Names of special (dynamically bound) variables (a subset of {@link #globals}).
		 * A {@code let}/{@code let*} of one of these names saves its module-level wasm
		 * global, assigns the init value, and restores the global on normal exit -- a
		 * dynamic binding -- instead of allocating a fresh lexical local.
		 */
		Set<String> specialVars = Set.of();

		/**
		 * The globals whose module global carries their bound-ness: a special only a
		 * binding or an assignment gives a value
		 * ({@code SpecialVarCollector.collectValueless}), a global that is no special and
		 * that a read can reach before its first store ({@code ReadBeforeStore}), and in
		 * a module without the eval mirror any global a literal {@code boundp} names and
		 * no definer gives a value ({@code GlobalVarCollector.collectProbedUnbound}) --
		 * each of which {@code _start} seeds with the UNBOUND marker, the raw-local
		 * sentinel ({@link #rawSentinelGlobalIndex}), before any user code -- and in a
		 * program that calls {@code progv} every special but a {@code cl} symbol, which a
		 * {@code progv} short of values binds to the marker
		 * ({@code SpecialVarCollector.collectUnbindable}). A store overwrites the marker;
		 * a binding saves and restores it like any value; a read that finds it signals
		 * the {@code unbound-variable} naming the global
		 * ({@code WasmExprCompiler.emitCheckedRead}) and {@code boundp} answers nil
		 * ({@code WasmSymbolApiCompiler.compileGlobalBoundp}).
		 */
		Set<String> unboundGlobals = Set.of();

		/**
		 * The globals of {@link #unboundGlobals} nothing defines or assigns
		 * ({@code ReadBeforeStore.collectUndefined}): a read of one warns at compile
		 * time.
		 */
		Set<String> undefinedGlobals = Set.of();

		/**
		 * {@return whether the global {@code name} is a variable a {@code setq} can give
		 * a function, which a call of the name and {@code #'name} read} A global nothing
		 * assigns is not: its call is an undefined function's.
		 * @param name the function name
		 */
		boolean globalMayHoldFunction(String name) {
			return this.globalIndices.containsKey(name) && !this.undefinedGlobals.contains(name);
		}

		/**
		 * The globals of {@link #unboundGlobals} a {@code boundp} answers from the
		 * variable ({@code LispMacroExpander.dynamicFirstBoundp}): a probed valueless
		 * special the program binds ({@code SpecialVarCollector.collectProbedValueless})
		 * and the literally probed globals. Every other name's {@code boundp} probes the
		 * eval mirror, which agrees for a global no binding changes. Iteration order is a
		 * computed probe's chain order.
		 */
		Set<String> probedUnboundGlobals = Set.of();

		/**
		 * The globals of {@link #unboundGlobals} whose {@code defvar} stores only while
		 * the variable holds the UNBOUND marker ({@code compiler.DefvarGuards}).
		 */
		Set<String> guardedDefvars = Set.of();

		/**
		 * Maps a top-level global variable name to its module-level wasm global index.
		 */
		Map<String, Integer> globalIndices = Map.of();

		/**
		 * The quoted-datum global allocator ({@link QuoteGlobals}), shared across every
		 * context of a compilation so a quote site compiled anywhere -- a defun body, a
		 * lambda, a top-level chunk, an async resume body -- reaches the one table.
		 */
		QuoteGlobals quoteGlobals = new QuoteGlobals(0);

		/**
		 * Top-level globals already initialized by a defvar/defparameter in this
		 * compilation, for defvar's compile-time idempotence. Only the top-level context
		 * mutates it.
		 * <p>
		 * Shared with every context the top level is outlined into
		 * ({@link WasmToplevelEmit} chunks, {@link WasmAsyncEmit} resume chunks) -- see
		 * {@code WasmAsyncEmit.freshCtx}. Two chunks that each contain a {@code defvar}
		 * of the same name must not both emit an initializer.
		 */
		Set<String> definedGlobals = new HashSet<>();

		/**
		 * The number of currently-open WASM control structures (block/loop/if) that
		 * lexically enclose the form being compiled. Tracked by the {@code if}, {@code
		 * while} and {@code %block} compilers so that {@code return} can compute the
		 * relative {@code br} depth to the nearest enclosing block.
		 */
		int wasmCtrlDepth = 0;

		/**
		 * Stack of active block boundaries ({@code %block}/named {@code block}/
		 * {@code %fn-block}), innermost on top. {@code return} branches out
		 * {@code wasmCtrlDepth - marker.depth()} levels to reach the nearest
		 * plain-catching one; {@code return-from} resolves its name against the stack
		 * lexically.
		 */
		final Deque<BlockMarker> blockMarkers = new ArrayDeque<>();

		/**
		 * Stack of active {@code tagbody} label scopes, innermost on top. A {@code go}
		 * resolves its tag against these lexically -- the compilers do not support the
		 * interpreter's dynamic {@code go} across function boundaries.
		 */
		final Deque<WasmTagbodyCompiler.TagbodyScope> tagbodyScopes = new ArrayDeque<>();

		/**
		 * The {@code TYPE_FUTURE} type index, or -1 outside asyncMode.
		 */
		int futureTypeIndex = -1;

		/**
		 * The {@code TYPE_ASYNC_FRAME} type index, or -1 outside asyncMode.
		 */
		int frameTypeIndex = -1;

		/**
		 * The {@code TYPE_WASI_STREAM} type index, or -1 outside asyncMode.
		 */
		int wasiStreamTypeIndex = -1;

		/**
		 * The {@code TYPE_P1_STREAM} type index, or -1 when no stream value can exist in
		 * this module (asyncMode, or a program that never names {@code %stream-new}).
		 */
		int p1StreamTypeIndex = -1;

		/**
		 * The degenerate tier's stream runtime base function index
		 * ({@code _p1_stream_read}), or -1 when {@link #p1StreamTypeIndex} is.
		 */
		int p1StreamFuncBase = -1;

		/**
		 * The {@code TYPE_INSTANCE} type index, or -1 when the program uses no instance
		 * primitive.
		 */
		int instanceTypeIndex = -1;

		/**
		 * The block type of a protected region's landing pad,
		 * {@code () -> ((ref null eq),
		 * (ref null exn))}; -1 outside EH mode, where nothing catches.
		 */
		int caughtTypeIndex = -1;

		/**
		 * Instance tag to the absolute linear address of its baked layout record (see
		 * {@code WasmInstanceLayouts}); empty when the program uses no instance.
		 */
		Map<String, Integer> layoutAddresses = Map.of();

		/** The addresses of {@link #layoutAddresses}, ascending. */
		int[] layoutRecords = {};

		/**
		 * The addresses of the tables of runs the tests name, by their bytes
		 * ({@link WasmInstanceCompiler#tabulatesRuns}), or null where none does.
		 */
		@Nullable Map<java.nio.ByteBuffer, Integer> runTables;

		/**
		 * The shape of {@link #layoutAddresses}' records ({@code WasmInstanceLayouts}).
		 */
		WasmInstanceLayouts.Format layoutFormat = WasmInstanceLayouts.Format.WIDE;

		/**
		 * The async runtime block's base function index ({@code _future_new}), or -1
		 * outside asyncMode.
		 */
		int asyncFuncBase = -1;

		/**
		 * Names of the top-level {@code rontolisp:async-defun}s (asyncMode): their defuns
		 * compile as entry+resume pairs, and an export wrapper targeting one polls the
		 * returned future.
		 */
		Set<String> asyncDefunNames = Set.of();

		/**
		 * Whether a {@code TYPE_P1_FUTURE} can EXIST in this module: outside asyncMode a
		 * future is the degenerate settled struct, and it has exactly two producers --
		 * the {@code %async-run} the async lowering leaves behind, and a
		 * {@code wasm-import ... :async t} wrapper. Read by the export wrappers, which
		 * resolve such a future at the boundary instead of unboxing it as the declared
		 * scalar; a module with neither producer gains no instruction.
		 */
		boolean p1Futures;

		/**
		 * Whether nothing in this module can read a condition's report: its standard
		 * error is a sink ({@code --no-wasi}), and no program code can hold a condition
		 * ({@code LispMacroExpander.mayHoldConditions}). A throw then carries its class
		 * alone, and a signal renders no message.
		 */
		boolean unreadReports;

		/**
		 * Whether, on top of {@link #unreadReports}, no landing asks what it caught: the
		 * first clause of every {@code handler-case} takes whatever the module can throw
		 * ({@code LispMacroExpander.handlersTakeEveryThrow}).
		 */
		boolean handlersReadNoClass;

		/**
		 * The global index of the CURRENT task record (asyncMode), or -1. Frames store it
		 * as their owner at creation; the callback-task runtime swaps it at every host
		 * entry.
		 */
		int currentTaskGlobalIndex = -1;

		/**
		 * The global index of the waitable-set handle what the program starts joins (a
		 * {@code mut i32}, asyncMode), or -1.
		 */
		int waitSetGlobalIndex = -1;

		/**
		 * The global index of the init-once flag (a {@code mut i32}), or -1 where every
		 * export may assume the top level ran. A component that lifts no {@code run} runs
		 * the top level (_start) under it instead, in the first call that needs it: serve
		 * mode's handle wrapper on the first request, and every export wrapper of a
		 * reactor ({@link #reactor}), since nothing else executes the program's top-level
		 * initializers there.
		 */
		int initOnceGlobalIndex = -1;

		/**
		 * Whether the module is the core of a reactor component
		 * ({@code rontolisp:wit-export
		 * :reactor t} under a plain {@code --component}): it lifts no {@code run}, and
		 * every export wrapper runs the top level under {@link #initOnceGlobalIndex}
		 * before its own body. Unlike {@link #reactorComponent}, whose start section runs
		 * the top level at instantiation, it keeps its WASI imports, which a start
		 * function cannot call.
		 */
		boolean reactor;

		/**
		 * Whether an export wrapper reports what it leaves uncaught before its trap
		 * ({@link WasmUncaughtReportCompiler#emitExportEpilogue}): where the entry
		 * function does ({@link WasmUncaughtReportCompiler#emittedFor}, and standard
		 * error no discarding sink), for the program's exports, not serve's.
		 */
		boolean exportsReportUncaught;

		/**
		 * The program's own report of what nothing caught ({@code %reporting-uncaught}),
		 * or {@code null} for the pipeline's: what {@link #exportsReportUncaught} writes.
		 */
		UncaughtReport.@Nullable Reporter uncaughtReporter;

		/**
		 * The global index of the re-entry guard flag (a {@code mut i32}), or -1 when the
		 * module cannot suspend. A suspending host import ({@code wasm-import :async t},
		 * or {@code --host-fetch}'s {@code env.fetch}) hands control back to the host's
		 * event loop mid-call, so an export can be RE-ENTERED while the first call is
		 * parked -- which the bump-allocator bracket and the shallowly-bound specials
		 * cannot survive. Every export wrapper sets the flag on entry and clears it on
		 * return; a second entry traps at the boundary instead of corrupting both calls.
		 */
		int reentryGuardGlobalIndex = -1;

		/**
		 * The module index of {@code _lit_stage}, the linear-to-linear staging helper a
		 * literal {@code :string} argument reaches a host import through, or {@code -1}
		 * when this module carries none.
		 */
		int litStageFuncIndex = -1;

		/**
		 * The module index of {@code _undefined_function}, or {@code -1} when this module
		 * carries none ({@code WasmLispCompiler.emitsUndefinedFunction}).
		 */
		int undefinedFunctionFuncIndex = -1;

		/**
		 * The module index of {@code _funcref}, or {@code -1} when this module carries
		 * none ({@code WasmLispCompiler.emitsFuncref}).
		 */
		int symfuncrefFuncIndex = -1;

		/**
		 * The module index of the JSON codec's first function, or {@code -1} when this
		 * module carries none ({@code WasmLispCompiler.emitsJsonCodec}).
		 */
		int jsonCodecFuncBase = -1;

		/**
		 * The module index of the JSON span scan's function, or {@code -1} when this
		 * module carries none ({@code WasmLispCompiler.emitsJsonSpan}).
		 */
		int jsonSpanFuncBase = -1;

		/**
		 * The module index of {@code _unbound_variable}, or {@code -1} when this module
		 * carries none ({@code WasmLispCompiler.emitsUnboundVariable}).
		 */
		int unboundVariableFuncIndex = -1;

		/**
		 * The complex block a site hands a complex arriving through a variable to, or
		 * null in a module whose program cannot observe a complex
		 * ({@link WasmLispCompiler#complexCapable}). Also what a site asks whether it
		 * must test for one at all.
		 */
		@Nullable WasmComplexBlock complexBlock;

		/**
		 * The widest literal {@code :string} call site's total staged byte count -- the
		 * size of the reserved block {@code _lit_stage} copies into. A one-element holder
		 * because every context of a compilation shares the answer, like
		 * {@link #sleepCompiled}; zero when nothing lowered, and then the static layout
		 * reserves nothing and the module is byte-identical to a build that never knew
		 * about the lowering.
		 */
		int[] litStageBytes = new int[1];

		/**
		 * The parsed {@code rontolisp:wasm-import} declarations by Lisp name -- what lets
		 * the user-call path see that a callee is a host import and what its parameter
		 * types are. Empty on every module that declares none.
		 */
		Map<String, WasmImportCompiler.Decl> importDecls = Map.of();

		/**
		 * Whether this module is compiled {@code --reentrant}: the guard is retired, the
		 * dynamically-bound specials read/write/bind through the per-call task record
		 * ({@link WasmDynVars}), and cross-park linear staging goes through the
		 * park-block allocator.
		 */
		boolean reentrant;

		/**
		 * {@code --reentrant}: dynamically-bound special name to its slot in the per-call
		 * task record; empty otherwise.
		 */
		Map<String, Integer> dynSlots = Map.of();

		/**
		 * {@code --reentrant}: the global index of the CURRENT task record (a {@code mut
		 * (ref null eq)} holding a {@code TYPE_HASH_BUCKETS}), or -1 when no special is
		 * dynamically bound (or outside reentrant mode).
		 */
		int reentrantTaskGlobalIndex = -1;

		/**
		 * {@code --reentrant}: the {@code _park_alloc} function index, or -1 when the
		 * module has no memory-typed boundary.
		 */
		int parkAllocFuncIndex = -1;

		/** {@code --reentrant}: the {@code _park_free} function index, or -1. */
		int parkFreeFuncIndex = -1;

		/** The host-reference box type ({@code :extern}), or -1 when none is used. */
		int hostRefTypeIndex = -1;

		/** {@code --reentrant}: the {@code _park_str_result} function index, or -1. */
		int parkStrResultFuncIndex = -1;

		/**
		 * Export names (beyond serve's {@code handle}) given the CALLBACK-lift treatment
		 * (the test hook); empty on every CLI path.
		 */
		Set<String> callbackExports = Set.of();

		/**
		 * Non-null while compiling an async resume body (asyncMode): the state-machine
		 * emission mode of the form compilers.
		 */
		@Nullable AsyncResume asyncResume;

		/**
		 * The levels of the chains over integer keys {@link WasmKeyDispatchCompiler}
		 * weighed below their head, by identity: a level is never weighed again as the
		 * head of the rest of its chain.
		 */
		final Set<LispVal> keyChainsWeighed = java.util.Collections.newSetFromMap(new IdentityHashMap<>());

		/**
		 * Transient marker that the NEXT {@code compileExpr} call compiles a spine child
		 * (empty operand stack, so an await there may suspend). Set by the async-aware
		 * form compilers, consumed at {@code compileExpr} entry.
		 */
		boolean asyncSpine;

		/**
		 * Whether the form currently being compiled sits at a spine position (the
		 * consumed {@link #asyncSpine} of the enclosing {@code compileExpr} call).
		 */
		boolean asyncSpineCurrent;

		/**
		 * Transient marker that the NEXT {@code compileExpr} call compiles a form in TAIL
		 * position of the function being built: its value is the function's, and nothing
		 * of this frame runs after it. A call there is emitted as {@code return_call}, so
		 * a tail call through a procedure value, a direct tail call and a {@code labels}
		 * tail call all run in constant stack. Armed by the defun/lambda body loops for
		 * the last body form and re-armed by the tail-transparent forms ({@code if} arms,
		 * a {@code progn}/lexical {@code let}/ {@code block} last form,
		 * {@code let*}/{@code the}/{@code locally}); consumed at {@code compileExpr}
		 * entry, so every other form's sub-forms are non-tail without knowing the flag
		 * exists -- a {@code handler-case} body, an {@code unwind-protect} protected
		 * form, a special {@code let}'s body and a {@code multiple-value-prog1} first
		 * form keep their frame by construction.
		 */
		boolean tailPosition;

		/**
		 * The {@code catch}/{@code %nlx-catch} regions around the form being compiled. A
		 * {@code return_call} would leave the region's {@code try_table} before the
		 * callee runs, so a throw the callee makes would pass the catch by: inside one, a
		 * {@code return-from} or {@code return} to a block in tail position compiles its
		 * value as a plain call.
		 */
		int catchRegions;

		/**
		 * Monotonic counter for the {@code %await$N} hoist bindings
		 * ({@code WasmAwaitNormalizer}); per body, purely for name uniqueness.
		 */
		int asyncHoistCounter;

		/**
		 * Stack of active unwind scopes (EH mode): one per {@code unwind-protect}
		 * protected region (cleanup forms) and per {@code handler-case} protected region
		 * (the {@code %hc-depth-dec} form), innermost on top. A {@code return} whose
		 * target {@code %block} lies outside the innermost scope branches to that scope's
		 * exit trampoline instead of the block (see {@code WasmReturnCompiler}); the
		 * trampolines cascade outward, running each escaped scope's cleanups in unwinding
		 * order.
		 */
		final Deque<UnwindScope> unwindScopes = new ArrayDeque<>();

		private Ctx(Builder builder) {
			this.writer = Objects.requireNonNull(builder.writer);
			this.bodyStream = Objects.requireNonNull(builder.bodyStream);
			this.stringTable = Objects.requireNonNull(builder.stringTable);
			this.functions = builder.functions;
			this.lambdaDecls = builder.lambdaDecls;
			this.topGroupChunks = builder.topGroupChunks;
			this.indirectCallArities = builder.indirectCallArities;
			this.fdlibmUsed = builder.fdlibmUsed;
			this.designatorFlow = builder.designatorFlow;
			this.sleepCompiled = builder.sleepCompiled;
			this.symbolNameCompiled = builder.symbolNameCompiled;
			this.stringHashCompiled = builder.stringHashCompiled;
			this.hashTableMade = builder.hashTableMade;
			this.extensionCompiled = builder.extensionCompiled;
			this.datumTextCompiled = builder.datumTextCompiled;
			this.arrayKindsAsked = builder.arrayKindsAsked;
			this.injectedRuntimeBody = builder.injectedRuntimeBody;
			this.injectedRuntimeLambdas = builder.injectedRuntimeLambdas;
			this.lambdaWrittenIn = builder.lambdaWrittenIn;
			this.valueFuncIds = builder.valueFuncIds;
			this.valueMakers = builder.valueMakers;
			this.lateFuncIds = builder.lateFuncIds;
			this.spelledLiterals = builder.spelledLiterals;
			this.userSpelledLiterals = builder.userSpelledLiterals;
			this.warnedClRedefinitions = builder.warnedClRedefinitions;
			this.nextFuncId = builder.nextFuncId;
			this.dynamic = builder.dynamic;
			this.optimize = builder.optimize;
			this.component = builder.component;
			this.filePosition = builder.filePosition;
			this.noWasi = builder.noWasi;
			this.reactorComponent = builder.reactorComponent;
			this.reactor = builder.reactor;
			this.hostRandom = builder.hostRandom;
			this.hostFetch = builder.hostFetch;
			this.socketsSpliced = builder.socketsSpliced;
			this.serve = builder.serve;
			this.ehMode = builder.ehMode;
			this.blockExitTag = builder.blockExitTag;
			this.restartMode = builder.restartMode;
			this.signalClauseMatch = builder.signalClauseMatch;
			this.hasLandingPad = builder.hasLandingPad;
			this.printControls = builder.printControls;
			this.printControlVariables = builder.printControlVariables;
			this.usesSynonymStreams = builder.usesSynonymStreams;
			this.asksStreamDirection = builder.asksStreamDirection;
			this.usesEqualpHashTables = builder.usesEqualpHashTables;
			this.keepsJavaArrayClasses = builder.keepsJavaArrayClasses;
			this.identitySlots = builder.identitySlots;
			this.usesStreamValues = builder.usesStreamValues;
			this.resolvesStreamDesignators = builder.resolvesStreamDesignators;
			this.openAdmission = builder.openAdmission;
			this.pathMayTakeStream = builder.pathMayTakeStream;
			this.typedArrayCodes = builder.typedArrayCodes;
			this.usesSeqString = builder.usesSeqString;
			this.mutableStringProducers = builder.mutableStringProducers;
			this.charvecPossible = builder.charvecPossible;
			this.getfCallers = builder.getfCallers;
			this.injectedRuntimeDefunNames = builder.injectedRuntimeDefunNames;
			this.ehDepthGlobalIndex = builder.ehDepthGlobalIndex;
			this.operandOpGlobalIndex = builder.operandOpGlobalIndex;
			this.operandOperators = builder.operandOperators;
			this.uncaughtLocations = builder.uncaughtLocations;
			this.rawSentinelGlobalIndex = builder.rawSentinelGlobalIndex;
			this.simd = builder.simd;
			this.userFuncBase = builder.userFuncBase;
			this.callArityCeiling = builder.callArityCeiling;
			this.extraDispatchFuncBase = builder.extraDispatchFuncBase;
			this.arityChkFuncIndex = builder.arityChkFuncIndex;
			this.namesArityOperators = builder.namesArityOperators;
			this.litStageFuncIndex = builder.litStageFuncIndex;
			this.undefinedFunctionFuncIndex = builder.undefinedFunctionFuncIndex;
			this.symfuncrefFuncIndex = builder.symfuncrefFuncIndex;
			this.jsonCodecFuncBase = builder.jsonCodecFuncBase;
			this.jsonSpanFuncBase = builder.jsonSpanFuncBase;
			this.unboundVariableFuncIndex = builder.unboundVariableFuncIndex;
			this.complexBlock = builder.complexBlock;
			this.litStageBytes = builder.litStageBytes;
			this.importDecls = builder.importDecls;
			this.numDefuns = builder.numDefuns;
			this.userDefunNames = builder.userDefunNames;
			this.builtinShapedDefuns = builder.builtinShapedDefuns;
			this.usesFmakunbound = builder.usesFmakunbound;
			this.fenvForwarders = builder.fenvForwarders;
			this.functionCells = builder.functionCells;
			this.functionCellRestore = builder.functionCellRestore;
			this.placesTakeOther = builder.placesTakeOther;
			this.bindsRuntimeFunctionNames = builder.bindsRuntimeFunctionNames;
			this.usesRuntimePackages = builder.usesRuntimePackages;
			this.usesEval = builder.usesEval;
			this.unbindsSpecials = builder.unbindsSpecials;
			this.packageTable = builder.packageTable;
			this.packageUseTable = builder.packageUseTable;
			this.bakedSymbolAccess = builder.bakedSymbolAccess;
			this.symbolPrintTable = builder.symbolPrintTable;
			this.structAccessors = builder.structAccessors;
			this.closRegistry = builder.closRegistry != null ? builder.closRegistry : new ClosRegistry();
			this.captureMemo = builder.captureMemo;
			this.globals = builder.globals;
			this.nestedDefunNames = builder.nestedDefunNames;
			this.specialVars = builder.specialVars;
			this.unboundGlobals = builder.unboundGlobals;
			this.undefinedGlobals = builder.undefinedGlobals;
			this.probedUnboundGlobals = builder.probedUnboundGlobals;
			this.guardedDefvars = builder.guardedDefvars;
			this.globalIndices = builder.globalIndices;
			this.quoteGlobals = builder.quoteGlobals;
			this.futureTypeIndex = builder.futureTypeIndex;
			this.frameTypeIndex = builder.frameTypeIndex;
			this.wasiStreamTypeIndex = builder.wasiStreamTypeIndex;
			this.p1StreamTypeIndex = builder.p1StreamTypeIndex;
			this.p1StreamFuncBase = builder.p1StreamFuncBase;
			this.instanceTypeIndex = builder.instanceTypeIndex;
			this.caughtTypeIndex = builder.caughtTypeIndex;
			this.layoutAddresses = builder.layoutAddresses;
			this.layoutRecords = builder.layoutRecords;
			this.runTables = builder.runTables;
			this.layoutFormat = builder.layoutFormat;
			this.asyncFuncBase = builder.asyncFuncBase;
			this.asyncDefunNames = builder.asyncDefunNames;
			this.p1Futures = builder.p1Futures;
			this.unreadReports = builder.unreadReports;
			this.handlersReadNoClass = builder.handlersReadNoClass;
			this.currentTaskGlobalIndex = builder.currentTaskGlobalIndex;
			this.waitSetGlobalIndex = builder.waitSetGlobalIndex;
			this.initOnceGlobalIndex = builder.initOnceGlobalIndex;
			this.reentryGuardGlobalIndex = builder.reentryGuardGlobalIndex;
			this.reentrant = builder.reentrant;
			this.dynSlots = builder.dynSlots;
			this.reentrantTaskGlobalIndex = builder.reentrantTaskGlobalIndex;
			this.parkAllocFuncIndex = builder.parkAllocFuncIndex;
			this.parkFreeFuncIndex = builder.parkFreeFuncIndex;
			this.hostRefTypeIndex = builder.hostRefTypeIndex;
			this.parkStrResultFuncIndex = builder.parkStrResultFuncIndex;
			this.callbackExports = builder.callbackExports;
			this.inlinableDefuns = builder.inlinableDefuns;
			this.structAccessDefuns = builder.structAccessDefuns;
			this.duplicatedDefunNames = builder.duplicatedDefunNames;
			this.constantArrays = builder.constantArrays;
			this.leafConstantArrays = builder.leafConstantArrays;
		}

		static Builder builder() {
			return new Builder();
		}

		/**
		 * A builder seeded with everything {@code proto} was built from: the module-wide
		 * state every context of one compilation shares. A context built from it differs
		 * from {@code proto} only in what the caller then sets -- its writer and body
		 * stream -- and in the per-body state no builder carries ({@link #locals},
		 * {@link #topLevel}, {@link #boxedVars}, ...), which starts fresh. This is what a
		 * context compiling code OUTSIDE {@code proto}'s body is made from (a top-level
		 * chunk, an async resume body): a field added to {@link Builder} reaches it
		 * without being listed anywhere else, so a form cannot compile differently there
		 * than in a defun because one list forgot the field. {@code CtxBuilderSeedTest}
		 * pins that the copy below misses no field.
		 * @param proto the context to seed from
		 * @return the seeded builder, its writer and body stream still unset
		 */
		static Builder builder(Ctx proto) {
			return new Builder(proto);
		}

		static final class Builder {

			private @Nullable WasmWriter writer;

			private @Nullable ByteArrayOutputStream bodyStream;

			private @Nullable StringTable stringTable;

			private Map<String, WasmFunctionInfo> functions = Map.of();

			private Map<String, DefunDecl> inlinableDefuns = Map.of();

			private Map<String, DefunDecl> structAccessDefuns = Map.of();

			private Set<String> duplicatedDefunNames = Set.of();

			private Map<String, WasmArrayCompiler.ConstantArray> constantArrays = Map.of();

			private Map<String, WasmArrayCompiler.ConstantArray> leafConstantArrays = Map.of();

			private List<LambdaInfo> lambdaDecls = new ArrayList<>();

			private Map<Integer, List<Integer>> topGroupChunks = new HashMap<>();

			private Set<Integer> indirectCallArities = new HashSet<>();

			private Set<WasmFdlibmRuntimeBuilder.Fn> fdlibmUsed = EnumSet.noneOf(WasmFdlibmRuntimeBuilder.Fn.class);

			private WasmDesignatorFlow designatorFlow = new WasmDesignatorFlow();

			private boolean[] sleepCompiled = new boolean[1];

			private boolean[] symbolNameCompiled = new boolean[1];

			private boolean[] stringHashCompiled = new boolean[1];

			private boolean[] hashTableMade = new boolean[1];

			private boolean[] extensionCompiled = new boolean[1];

			private boolean[] datumTextCompiled = new boolean[1];

			private WasmArrayKind.Asked arrayKindsAsked = new WasmArrayKind.Asked();

			private boolean injectedRuntimeBody = false;

			private Set<Integer> injectedRuntimeLambdas = new HashSet<>();

			private Map<Integer, String> lambdaWrittenIn = new HashMap<>();

			private Set<Integer> valueFuncIds = new HashSet<>();

			private WasmValueMakers valueMakers = new WasmValueMakers();

			private boolean lateFuncIds;

			private Set<String> spelledLiterals = new HashSet<>();

			private Set<String> userSpelledLiterals = new HashSet<>();

			private Set<String> warnedClRedefinitions = new HashSet<>();

			private int[] nextFuncId = new int[1];

			private boolean dynamic = false;

			private OptimizeLevel optimize = OptimizeLevel.DEFAULT;

			private boolean component = false;

			private boolean filePosition = false;

			private boolean noWasi = false;

			private boolean reactorComponent = false;

			private boolean reactor = false;

			private boolean hostRandom = false;

			private boolean hostFetch = false;

			private boolean socketsSpliced = false;

			private boolean serve = false;

			private boolean ehMode = false;

			private boolean blockExitTag = false;

			private boolean restartMode = false;

			private boolean signalClauseMatch = false;

			private boolean hasLandingPad = false;

			private boolean printControls = false;

			private boolean printControlVariables = false;

			private boolean usesSynonymStreams = false;

			private boolean asksStreamDirection = false;

			private boolean usesEqualpHashTables = false;

			private boolean keepsJavaArrayClasses = false;

			private IdentitySlots identitySlots = IdentitySlots.NONE;

			private boolean usesStreamValues = false;

			private boolean resolvesStreamDesignators = false;

			private OpenAdmission openAdmission = OpenAdmission.LITERAL_ONLY;

			private boolean pathMayTakeStream = false;

			private int typedArrayCodes = 0;

			private boolean usesSeqString = false;

			private boolean mutableStringProducers = false;

			private boolean charvecPossible = true;

			private Set<String> getfCallers = Set.of();

			private Set<String> injectedRuntimeDefunNames = Set.of();

			private int ehDepthGlobalIndex = -1;

			private int operandOpGlobalIndex = -1;

			private WasmOperandTypes.Operators operandOperators = WasmOperandTypes.Operators.NONE;

			private WasmUncaughtLocations.@Nullable Module uncaughtLocations;

			private int rawSentinelGlobalIndex = -1;

			private boolean simd = false;

			private int userFuncBase = FUNC_USER_BASE;

			private int callArityCeiling = MAX_CALLABLE_ARITY;

			private int extraDispatchFuncBase = FUNC_USER_BASE;

			private int arityChkFuncIndex = -1;

			private boolean namesArityOperators;

			private int litStageFuncIndex = -1;

			private int undefinedFunctionFuncIndex = -1;

			private Map<String, Integer> functionCells = Map.of();

			private int functionCellRestore = -1;

			private boolean placesTakeOther = false;

			private int symfuncrefFuncIndex = -1;

			private int jsonCodecFuncBase = -1;

			private int jsonSpanFuncBase = -1;

			private int unboundVariableFuncIndex = -1;

			private @Nullable WasmComplexBlock complexBlock;

			private int[] litStageBytes = new int[1];

			private Map<String, WasmImportCompiler.Decl> importDecls = Map.of();

			private int numDefuns = 0;

			private Set<String> userDefunNames = Set.of();

			private Set<String> builtinShapedDefuns = Set.of();

			private boolean usesFmakunbound = false;

			private Set<String> fenvForwarders = Set.of();

			private boolean bindsRuntimeFunctionNames = false;

			private boolean usesRuntimePackages = false;

			private boolean usesEval = false;

			private boolean unbindsSpecials = false;

			private Map<String, String> packageTable = Map.of();

			private Map<String, java.util.List<String>> packageUseTable = Map.of();

			private am.ik.rontolisp.macro.BakedSymbolAccess bakedSymbolAccess = am.ik.rontolisp.macro.BakedSymbolAccess.NONE;

			private am.ik.rontolisp.@Nullable SymbolPrintTable symbolPrintTable;

			private Map<String, Integer> structAccessors = Map.of();

			private @Nullable ClosRegistry closRegistry;

			private FreeVarAnalyzer.CaptureMemo captureMemo = new FreeVarAnalyzer.CaptureMemo();

			private Set<String> globals = Set.of();

			private Set<String> nestedDefunNames = Set.of();

			private Set<String> specialVars = Set.of();

			private Set<String> unboundGlobals = Set.of();

			private Set<String> undefinedGlobals = Set.of();

			private Set<String> probedUnboundGlobals = Set.of();

			private Set<String> guardedDefvars = Set.of();

			private Map<String, Integer> globalIndices = Map.of();

			private QuoteGlobals quoteGlobals = new QuoteGlobals(0);

			private int futureTypeIndex = -1;

			private int frameTypeIndex = -1;

			private int wasiStreamTypeIndex = -1;

			private int p1StreamTypeIndex = -1;

			private int p1StreamFuncBase = -1;

			private int instanceTypeIndex = -1;

			private int caughtTypeIndex = -1;

			private Map<String, Integer> layoutAddresses = Map.of();

			private int[] layoutRecords = {};

			private @Nullable Map<java.nio.ByteBuffer, Integer> runTables;

			private WasmInstanceLayouts.Format layoutFormat = WasmInstanceLayouts.Format.WIDE;

			private int asyncFuncBase = -1;

			private Set<String> asyncDefunNames = Set.of();

			private boolean p1Futures;

			private boolean unreadReports;

			private boolean handlersReadNoClass;

			private int currentTaskGlobalIndex = -1;

			private int waitSetGlobalIndex = -1;

			private int initOnceGlobalIndex = -1;

			private int reentryGuardGlobalIndex = -1;

			private boolean reentrant;

			private Map<String, Integer> dynSlots = Map.of();

			private int reentrantTaskGlobalIndex = -1;

			private int parkAllocFuncIndex = -1;

			private int parkFreeFuncIndex = -1;

			private int hostRefTypeIndex = -1;

			private int parkStrResultFuncIndex = -1;

			private Set<String> callbackExports = Set.of();

			Builder() {
			}

			private Builder(Ctx proto) {
				this.stringTable = proto.stringTable;
				this.functions = proto.functions;
				this.lambdaDecls = proto.lambdaDecls;
				this.topGroupChunks = proto.topGroupChunks;
				this.indirectCallArities = proto.indirectCallArities;
				this.fdlibmUsed = proto.fdlibmUsed;
				this.designatorFlow = proto.designatorFlow;
				this.sleepCompiled = proto.sleepCompiled;
				this.symbolNameCompiled = proto.symbolNameCompiled;
				this.stringHashCompiled = proto.stringHashCompiled;
				this.hashTableMade = proto.hashTableMade;
				this.extensionCompiled = proto.extensionCompiled;
				this.datumTextCompiled = proto.datumTextCompiled;
				this.arrayKindsAsked = proto.arrayKindsAsked;
				this.injectedRuntimeBody = proto.injectedRuntimeBody;
				this.injectedRuntimeLambdas = proto.injectedRuntimeLambdas;
				this.lambdaWrittenIn = proto.lambdaWrittenIn;
				this.valueFuncIds = proto.valueFuncIds;
				this.valueMakers = proto.valueMakers;
				this.lateFuncIds = proto.lateFuncIds;
				this.spelledLiterals = proto.spelledLiterals;
				this.userSpelledLiterals = proto.userSpelledLiterals;
				this.warnedClRedefinitions = proto.warnedClRedefinitions;
				this.nextFuncId = proto.nextFuncId;
				this.dynamic = proto.dynamic;
				this.optimize = proto.optimize;
				this.component = proto.component;
				this.filePosition = proto.filePosition;
				this.noWasi = proto.noWasi;
				this.reactorComponent = proto.reactorComponent;
				this.reactor = proto.reactor;
				this.hostRandom = proto.hostRandom;
				this.hostFetch = proto.hostFetch;
				this.socketsSpliced = proto.socketsSpliced;
				this.serve = proto.serve;
				this.ehMode = proto.ehMode;
				this.blockExitTag = proto.blockExitTag;
				this.restartMode = proto.restartMode;
				this.signalClauseMatch = proto.signalClauseMatch;
				this.hasLandingPad = proto.hasLandingPad;
				this.printControls = proto.printControls;
				this.printControlVariables = proto.printControlVariables;
				this.usesSynonymStreams = proto.usesSynonymStreams;
				this.asksStreamDirection = proto.asksStreamDirection;
				this.usesEqualpHashTables = proto.usesEqualpHashTables;
				this.keepsJavaArrayClasses = proto.keepsJavaArrayClasses;
				this.identitySlots = proto.identitySlots;
				this.usesStreamValues = proto.usesStreamValues;
				this.resolvesStreamDesignators = proto.resolvesStreamDesignators;
				this.openAdmission = proto.openAdmission;
				this.pathMayTakeStream = proto.pathMayTakeStream;
				this.typedArrayCodes = proto.typedArrayCodes;
				this.usesSeqString = proto.usesSeqString;
				this.mutableStringProducers = proto.mutableStringProducers;
				this.charvecPossible = proto.charvecPossible;
				this.getfCallers = proto.getfCallers;
				this.injectedRuntimeDefunNames = proto.injectedRuntimeDefunNames;
				this.ehDepthGlobalIndex = proto.ehDepthGlobalIndex;
				this.operandOpGlobalIndex = proto.operandOpGlobalIndex;
				this.operandOperators = proto.operandOperators;
				this.uncaughtLocations = proto.uncaughtLocations;
				this.rawSentinelGlobalIndex = proto.rawSentinelGlobalIndex;
				this.simd = proto.simd;
				this.userFuncBase = proto.userFuncBase;
				this.callArityCeiling = proto.callArityCeiling;
				this.extraDispatchFuncBase = proto.extraDispatchFuncBase;
				this.arityChkFuncIndex = proto.arityChkFuncIndex;
				this.namesArityOperators = proto.namesArityOperators;
				this.litStageFuncIndex = proto.litStageFuncIndex;
				this.undefinedFunctionFuncIndex = proto.undefinedFunctionFuncIndex;
				this.functionCells = proto.functionCells;
				this.functionCellRestore = proto.functionCellRestore;
				this.placesTakeOther = proto.placesTakeOther;
				this.symfuncrefFuncIndex = proto.symfuncrefFuncIndex;
				this.jsonCodecFuncBase = proto.jsonCodecFuncBase;
				this.jsonSpanFuncBase = proto.jsonSpanFuncBase;
				this.unboundVariableFuncIndex = proto.unboundVariableFuncIndex;
				this.complexBlock = proto.complexBlock;
				this.litStageBytes = proto.litStageBytes;
				this.importDecls = proto.importDecls;
				this.numDefuns = proto.numDefuns;
				this.userDefunNames = proto.userDefunNames;
				this.builtinShapedDefuns = proto.builtinShapedDefuns;
				this.usesFmakunbound = proto.usesFmakunbound;
				this.fenvForwarders = proto.fenvForwarders;
				this.bindsRuntimeFunctionNames = proto.bindsRuntimeFunctionNames;
				this.usesRuntimePackages = proto.usesRuntimePackages;
				this.usesEval = proto.usesEval;
				this.unbindsSpecials = proto.unbindsSpecials;
				this.packageTable = proto.packageTable;
				this.packageUseTable = proto.packageUseTable;
				this.bakedSymbolAccess = proto.bakedSymbolAccess;
				this.symbolPrintTable = proto.symbolPrintTable;
				this.structAccessors = proto.structAccessors;
				this.closRegistry = proto.closRegistry;
				this.captureMemo = proto.captureMemo;
				this.globals = proto.globals;
				this.nestedDefunNames = proto.nestedDefunNames;
				this.specialVars = proto.specialVars;
				this.unboundGlobals = proto.unboundGlobals;
				this.undefinedGlobals = proto.undefinedGlobals;
				this.probedUnboundGlobals = proto.probedUnboundGlobals;
				this.guardedDefvars = proto.guardedDefvars;
				this.globalIndices = proto.globalIndices;
				this.quoteGlobals = proto.quoteGlobals;
				this.futureTypeIndex = proto.futureTypeIndex;
				this.frameTypeIndex = proto.frameTypeIndex;
				this.wasiStreamTypeIndex = proto.wasiStreamTypeIndex;
				this.p1StreamTypeIndex = proto.p1StreamTypeIndex;
				this.p1StreamFuncBase = proto.p1StreamFuncBase;
				this.instanceTypeIndex = proto.instanceTypeIndex;
				this.caughtTypeIndex = proto.caughtTypeIndex;
				this.layoutAddresses = proto.layoutAddresses;
				this.layoutRecords = proto.layoutRecords;
				this.runTables = proto.runTables;
				this.layoutFormat = proto.layoutFormat;
				this.asyncFuncBase = proto.asyncFuncBase;
				this.asyncDefunNames = proto.asyncDefunNames;
				this.p1Futures = proto.p1Futures;
				this.unreadReports = proto.unreadReports;
				this.handlersReadNoClass = proto.handlersReadNoClass;
				this.currentTaskGlobalIndex = proto.currentTaskGlobalIndex;
				this.waitSetGlobalIndex = proto.waitSetGlobalIndex;
				this.initOnceGlobalIndex = proto.initOnceGlobalIndex;
				this.reentryGuardGlobalIndex = proto.reentryGuardGlobalIndex;
				this.reentrant = proto.reentrant;
				this.dynSlots = proto.dynSlots;
				this.reentrantTaskGlobalIndex = proto.reentrantTaskGlobalIndex;
				this.parkAllocFuncIndex = proto.parkAllocFuncIndex;
				this.parkFreeFuncIndex = proto.parkFreeFuncIndex;
				this.hostRefTypeIndex = proto.hostRefTypeIndex;
				this.parkStrResultFuncIndex = proto.parkStrResultFuncIndex;
				this.callbackExports = proto.callbackExports;
				this.inlinableDefuns = proto.inlinableDefuns;
				this.structAccessDefuns = proto.structAccessDefuns;
				this.duplicatedDefunNames = proto.duplicatedDefunNames;
				this.constantArrays = proto.constantArrays;
				this.leafConstantArrays = proto.leafConstantArrays;
			}

			Builder writer(WasmWriter writer) {
				this.writer = writer;
				return this;
			}

			Builder bodyStream(ByteArrayOutputStream bodyStream) {
				this.bodyStream = bodyStream;
				return this;
			}

			Builder stringTable(StringTable stringTable) {
				this.stringTable = stringTable;
				return this;
			}

			Builder functions(Map<String, WasmFunctionInfo> functions) {
				this.functions = functions;
				return this;
			}

			Builder inlinableDefuns(Map<String, DefunDecl> inlinableDefuns) {
				this.inlinableDefuns = inlinableDefuns;
				return this;
			}

			Builder structAccessDefuns(Map<String, DefunDecl> structAccessDefuns) {
				this.structAccessDefuns = structAccessDefuns;
				return this;
			}

			Builder duplicatedDefunNames(Set<String> duplicatedDefunNames) {
				this.duplicatedDefunNames = duplicatedDefunNames;
				return this;
			}

			Builder constantArrays(Map<String, WasmArrayCompiler.ConstantArray> constantArrays) {
				this.constantArrays = constantArrays;
				return this;
			}

			Builder leafConstantArrays(Map<String, WasmArrayCompiler.ConstantArray> leafConstantArrays) {
				this.leafConstantArrays = leafConstantArrays;
				return this;
			}

			Builder lambdaDecls(List<LambdaInfo> lambdaDecls) {
				this.lambdaDecls = lambdaDecls;
				return this;
			}

			Builder indirectCallArities(Set<Integer> indirectCallArities) {
				this.indirectCallArities = indirectCallArities;
				return this;
			}

			Builder fdlibmUsed(Set<WasmFdlibmRuntimeBuilder.Fn> fdlibmUsed) {
				this.fdlibmUsed = fdlibmUsed;
				return this;
			}

			Builder designatorFlow(WasmDesignatorFlow designatorFlow) {
				this.designatorFlow = designatorFlow;
				return this;
			}

			Builder sleepCompiled(boolean[] sleepCompiled) {
				this.sleepCompiled = sleepCompiled;
				return this;
			}

			Builder symbolNameCompiled(boolean[] symbolNameCompiled) {
				this.symbolNameCompiled = symbolNameCompiled;
				return this;
			}

			Builder stringHashCompiled(boolean[] stringHashCompiled) {
				this.stringHashCompiled = stringHashCompiled;
				return this;
			}

			Builder hashTableMade(boolean[] hashTableMade) {
				this.hashTableMade = hashTableMade;
				return this;
			}

			Builder extensionCompiled(boolean[] extensionCompiled) {
				this.extensionCompiled = extensionCompiled;
				return this;
			}

			Builder datumTextCompiled(boolean[] datumTextCompiled) {
				this.datumTextCompiled = datumTextCompiled;
				return this;
			}

			Builder arrayKindsAsked(WasmArrayKind.Asked arrayKindsAsked) {
				this.arrayKindsAsked = arrayKindsAsked;
				return this;
			}

			Builder injectedRuntimeBody(boolean injectedRuntimeBody) {
				this.injectedRuntimeBody = injectedRuntimeBody;
				return this;
			}

			Builder injectedRuntimeLambdas(Set<Integer> injectedRuntimeLambdas) {
				this.injectedRuntimeLambdas = injectedRuntimeLambdas;
				return this;
			}

			Builder valueFuncIds(Set<Integer> valueFuncIds) {
				this.valueFuncIds = valueFuncIds;
				return this;
			}

			Builder valueMakers(WasmValueMakers valueMakers) {
				this.valueMakers = valueMakers;
				return this;
			}

			Builder lateFuncIds(boolean lateFuncIds) {
				this.lateFuncIds = lateFuncIds;
				return this;
			}

			Builder spelledLiterals(Set<String> spelledLiterals) {
				this.spelledLiterals = spelledLiterals;
				return this;
			}

			Builder userSpelledLiterals(Set<String> userSpelledLiterals) {
				this.userSpelledLiterals = userSpelledLiterals;
				return this;
			}

			Builder warnedClRedefinitions(Set<String> warnedClRedefinitions) {
				this.warnedClRedefinitions = warnedClRedefinitions;
				return this;
			}

			Builder nextFuncId(int[] nextFuncId) {
				this.nextFuncId = nextFuncId;
				return this;
			}

			Builder dynamic(boolean dynamic) {
				this.dynamic = dynamic;
				return this;
			}

			Builder optimize(OptimizeLevel optimize) {
				this.optimize = optimize;
				return this;
			}

			Builder component(boolean component) {
				this.component = component;
				return this;
			}

			Builder filePosition(boolean filePosition) {
				this.filePosition = filePosition;
				return this;
			}

			Builder noWasi(boolean noWasi) {
				this.noWasi = noWasi;
				return this;
			}

			Builder reactorComponent(boolean reactorComponent) {
				this.reactorComponent = reactorComponent;
				return this;
			}

			Builder reactor(boolean reactor) {
				this.reactor = reactor;
				return this;
			}

			Builder hostRandom(boolean hostRandom) {
				this.hostRandom = hostRandom;
				return this;
			}

			Builder hostFetch(boolean hostFetch) {
				this.hostFetch = hostFetch;
				return this;
			}

			Builder socketsSpliced(boolean socketsSpliced) {
				this.socketsSpliced = socketsSpliced;
				return this;
			}

			Builder serve(boolean serve) {
				this.serve = serve;
				return this;
			}

			Builder ehMode(boolean ehMode) {
				this.ehMode = ehMode;
				return this;
			}

			Builder blockExitTag(boolean blockExitTag) {
				this.blockExitTag = blockExitTag;
				return this;
			}

			Builder usesSeqString(boolean usesSeqString) {
				this.usesSeqString = usesSeqString;
				return this;
			}

			Builder mutableStringProducers(boolean mutableStringProducers) {
				this.mutableStringProducers = mutableStringProducers;
				return this;
			}

			Builder getfCallers(Set<String> getfCallers) {
				this.getfCallers = getfCallers;
				return this;
			}

			Builder charvecPossible(boolean charvecPossible) {
				this.charvecPossible = charvecPossible;
				return this;
			}

			Builder injectedRuntimeDefunNames(Set<String> injectedRuntimeDefunNames) {
				this.injectedRuntimeDefunNames = injectedRuntimeDefunNames;
				return this;
			}

			Builder restartMode(boolean restartMode) {
				this.restartMode = restartMode;
				return this;
			}

			Builder signalClauseMatch(boolean signalClauseMatch) {
				this.signalClauseMatch = signalClauseMatch;
				return this;
			}

			Builder hasLandingPad(boolean hasLandingPad) {
				this.hasLandingPad = hasLandingPad;
				return this;
			}

			Builder printControls(boolean printControls) {
				this.printControls = printControls;
				return this;
			}

			Builder printControlVariables(boolean printControlVariables) {
				this.printControlVariables = printControlVariables;
				return this;
			}

			Builder typedArrayCodes(int typedArrayCodes) {
				this.typedArrayCodes = typedArrayCodes;
				return this;
			}

			Builder usesStreamValues(boolean usesStreamValues) {
				this.usesStreamValues = usesStreamValues;
				return this;
			}

			Builder resolvesStreamDesignators(boolean resolvesStreamDesignators) {
				this.resolvesStreamDesignators = resolvesStreamDesignators;
				return this;
			}

			Builder openAdmission(OpenAdmission openAdmission) {
				this.openAdmission = openAdmission;
				return this;
			}

			Builder pathMayTakeStream(boolean pathMayTakeStream) {
				this.pathMayTakeStream = pathMayTakeStream;
				return this;
			}

			Builder usesSynonymStreams(boolean usesSynonymStreams) {
				this.usesSynonymStreams = usesSynonymStreams;
				return this;
			}

			Builder asksStreamDirection(boolean asksStreamDirection) {
				this.asksStreamDirection = asksStreamDirection;
				return this;
			}

			Builder keepsJavaArrayClasses(boolean keepsJavaArrayClasses) {
				this.keepsJavaArrayClasses = keepsJavaArrayClasses;
				return this;
			}

			Builder usesEqualpHashTables(boolean usesEqualpHashTables) {
				this.usesEqualpHashTables = usesEqualpHashTables;
				return this;
			}

			Builder identitySlots(IdentitySlots identitySlots) {
				this.identitySlots = identitySlots;
				return this;
			}

			Builder rawSentinelGlobalIndex(int rawSentinelGlobalIndex) {
				this.rawSentinelGlobalIndex = rawSentinelGlobalIndex;
				return this;
			}

			Builder ehDepthGlobalIndex(int ehDepthGlobalIndex) {
				this.ehDepthGlobalIndex = ehDepthGlobalIndex;
				return this;
			}

			Builder operandOpGlobalIndex(int operandOpGlobalIndex) {
				this.operandOpGlobalIndex = operandOpGlobalIndex;
				return this;
			}

			Builder operandOperators(WasmOperandTypes.Operators operandOperators) {
				this.operandOperators = operandOperators;
				return this;
			}

			Builder uncaughtLocations(WasmUncaughtLocations.@Nullable Module uncaughtLocations) {
				this.uncaughtLocations = uncaughtLocations;
				return this;
			}

			Builder simd(boolean simd) {
				this.simd = simd;
				return this;
			}

			Builder userFuncBase(int userFuncBase) {
				this.userFuncBase = userFuncBase;
				return this;
			}

			Builder callArityCeiling(int callArityCeiling) {
				this.callArityCeiling = callArityCeiling;
				return this;
			}

			Builder extraDispatchFuncBase(int extraDispatchFuncBase) {
				this.extraDispatchFuncBase = extraDispatchFuncBase;
				return this;
			}

			Builder litStageFuncIndex(int litStageFuncIndex) {
				this.litStageFuncIndex = litStageFuncIndex;
				return this;
			}

			Builder functionCells(Map<String, Integer> functionCells) {
				this.functionCells = functionCells;
				return this;
			}

			Builder functionCellRestore(int functionCellRestore) {
				this.functionCellRestore = functionCellRestore;
				return this;
			}

			Builder placesTakeOther(boolean placesTakeOther) {
				this.placesTakeOther = placesTakeOther;
				return this;
			}

			Builder undefinedFunctionFuncIndex(int undefinedFunctionFuncIndex) {
				this.undefinedFunctionFuncIndex = undefinedFunctionFuncIndex;
				return this;
			}

			Builder symfuncrefFuncIndex(int symfuncrefFuncIndex) {
				this.symfuncrefFuncIndex = symfuncrefFuncIndex;
				return this;
			}

			Builder jsonCodecFuncBase(int jsonCodecFuncBase) {
				this.jsonCodecFuncBase = jsonCodecFuncBase;
				return this;
			}

			Builder jsonSpanFuncBase(int jsonSpanFuncBase) {
				this.jsonSpanFuncBase = jsonSpanFuncBase;
				return this;
			}

			Builder unboundVariableFuncIndex(int unboundVariableFuncIndex) {
				this.unboundVariableFuncIndex = unboundVariableFuncIndex;
				return this;
			}

			Builder complexBlock(@Nullable WasmComplexBlock complexBlock) {
				this.complexBlock = complexBlock;
				return this;
			}

			Builder litStageBytes(int[] litStageBytes) {
				this.litStageBytes = litStageBytes;
				return this;
			}

			Builder importDecls(Map<String, WasmImportCompiler.Decl> importDecls) {
				this.importDecls = importDecls;
				return this;
			}

			Builder namesArityOperators(boolean namesArityOperators) {
				this.namesArityOperators = namesArityOperators;
				return this;
			}

			Builder arityChkFuncIndex(int arityChkFuncIndex) {
				this.arityChkFuncIndex = arityChkFuncIndex;
				return this;
			}

			Builder numDefuns(int numDefuns) {
				this.numDefuns = numDefuns;
				return this;
			}

			Builder userDefunNames(Set<String> userDefunNames) {
				this.userDefunNames = userDefunNames;
				return this;
			}

			Builder builtinShapedDefuns(Set<String> builtinShapedDefuns) {
				this.builtinShapedDefuns = builtinShapedDefuns;
				return this;
			}

			Builder usesEval(boolean usesEval) {
				this.usesEval = usesEval;
				return this;
			}

			Builder unbindsSpecials(boolean unbindsSpecials) {
				this.unbindsSpecials = unbindsSpecials;
				return this;
			}

			Builder usesFmakunbound(boolean usesFmakunbound) {
				this.usesFmakunbound = usesFmakunbound;
				return this;
			}

			Builder fenvForwarders(Set<String> fenvForwarders) {
				this.fenvForwarders = fenvForwarders;
				return this;
			}

			Builder bindsRuntimeFunctionNames(boolean bindsRuntimeFunctionNames) {
				this.bindsRuntimeFunctionNames = bindsRuntimeFunctionNames;
				return this;
			}

			Builder usesRuntimePackages(boolean usesRuntimePackages) {
				this.usesRuntimePackages = usesRuntimePackages;
				return this;
			}

			Builder packageTable(Map<String, String> packageTable) {
				this.packageTable = packageTable;
				return this;
			}

			Builder packageUseTable(Map<String, java.util.List<String>> packageUseTable) {
				this.packageUseTable = packageUseTable;
				return this;
			}

			Builder bakedSymbolAccess(am.ik.rontolisp.macro.BakedSymbolAccess bakedSymbolAccess) {
				this.bakedSymbolAccess = bakedSymbolAccess;
				return this;
			}

			Builder symbolPrintTable(am.ik.rontolisp.@Nullable SymbolPrintTable symbolPrintTable) {
				this.symbolPrintTable = symbolPrintTable;
				return this;
			}

			Builder structAccessors(Map<String, Integer> structAccessors) {
				this.structAccessors = structAccessors;
				return this;
			}

			Builder captureMemo(FreeVarAnalyzer.CaptureMemo captureMemo) {
				this.captureMemo = captureMemo;
				return this;
			}

			Builder closRegistry(ClosRegistry closRegistry) {
				this.closRegistry = closRegistry;
				return this;
			}

			Builder globals(Set<String> globals) {
				this.globals = globals;
				return this;
			}

			Builder nestedDefunNames(Set<String> nestedDefunNames) {
				this.nestedDefunNames = nestedDefunNames;
				return this;
			}

			Builder specialVars(Set<String> specialVars) {
				this.specialVars = specialVars;
				return this;
			}

			Builder undefinedGlobals(Set<String> undefinedGlobals) {
				this.undefinedGlobals = undefinedGlobals;
				return this;
			}

			Builder unboundGlobals(Set<String> unboundGlobals) {
				this.unboundGlobals = unboundGlobals;
				return this;
			}

			Builder probedUnboundGlobals(Set<String> probedUnboundGlobals) {
				this.probedUnboundGlobals = probedUnboundGlobals;
				return this;
			}

			Builder guardedDefvars(Set<String> guardedDefvars) {
				this.guardedDefvars = guardedDefvars;
				return this;
			}

			Builder globalIndices(Map<String, Integer> globalIndices) {
				this.globalIndices = globalIndices;
				return this;
			}

			Builder quoteGlobals(QuoteGlobals quoteGlobals) {
				this.quoteGlobals = quoteGlobals;
				return this;
			}

			Builder futureTypeIndex(int futureTypeIndex) {
				this.futureTypeIndex = futureTypeIndex;
				return this;
			}

			Builder frameTypeIndex(int frameTypeIndex) {
				this.frameTypeIndex = frameTypeIndex;
				return this;
			}

			Builder wasiStreamTypeIndex(int wasiStreamTypeIndex) {
				this.wasiStreamTypeIndex = wasiStreamTypeIndex;
				return this;
			}

			Builder caughtTypeIndex(int caughtTypeIndex) {
				this.caughtTypeIndex = caughtTypeIndex;
				return this;
			}

			Builder instanceTypeIndex(int instanceTypeIndex) {
				this.instanceTypeIndex = instanceTypeIndex;
				return this;
			}

			Builder layoutAddresses(Map<String, Integer> layoutAddresses) {
				this.layoutAddresses = layoutAddresses;
				this.layoutRecords = layoutAddresses.values().stream().mapToInt(Integer::intValue).sorted().toArray();
				return this;
			}

			Builder runTables(@Nullable Map<java.nio.ByteBuffer, Integer> runTables) {
				this.runTables = runTables;
				return this;
			}

			Builder layoutFormat(WasmInstanceLayouts.Format layoutFormat) {
				this.layoutFormat = layoutFormat;
				return this;
			}

			Builder asyncFuncBase(int asyncFuncBase) {
				this.asyncFuncBase = asyncFuncBase;
				return this;
			}

			Builder asyncDefunNames(Set<String> asyncDefunNames) {
				this.asyncDefunNames = asyncDefunNames;
				return this;
			}

			Builder p1StreamTypeIndex(int p1StreamTypeIndex) {
				this.p1StreamTypeIndex = p1StreamTypeIndex;
				return this;
			}

			Builder p1StreamFuncBase(int p1StreamFuncBase) {
				this.p1StreamFuncBase = p1StreamFuncBase;
				return this;
			}

			Builder p1Futures(boolean p1Futures) {
				this.p1Futures = p1Futures;
				return this;
			}

			Builder unreadReports(boolean unreadReports) {
				this.unreadReports = unreadReports;
				return this;
			}

			Builder handlersReadNoClass(boolean handlersReadNoClass) {
				this.handlersReadNoClass = handlersReadNoClass;
				return this;
			}

			Builder currentTaskGlobalIndex(int currentTaskGlobalIndex) {
				this.currentTaskGlobalIndex = currentTaskGlobalIndex;
				return this;
			}

			Builder waitSetGlobalIndex(int waitSetGlobalIndex) {
				this.waitSetGlobalIndex = waitSetGlobalIndex;
				return this;
			}

			Builder initOnceGlobalIndex(int initOnceGlobalIndex) {
				this.initOnceGlobalIndex = initOnceGlobalIndex;
				return this;
			}

			Builder reentryGuardGlobalIndex(int reentryGuardGlobalIndex) {
				this.reentryGuardGlobalIndex = reentryGuardGlobalIndex;
				return this;
			}

			Builder reentrant(boolean reentrant) {
				this.reentrant = reentrant;
				return this;
			}

			Builder dynSlots(Map<String, Integer> dynSlots) {
				this.dynSlots = dynSlots;
				return this;
			}

			Builder reentrantTaskGlobalIndex(int reentrantTaskGlobalIndex) {
				this.reentrantTaskGlobalIndex = reentrantTaskGlobalIndex;
				return this;
			}

			Builder parkAllocFuncIndex(int parkAllocFuncIndex) {
				this.parkAllocFuncIndex = parkAllocFuncIndex;
				return this;
			}

			Builder parkFreeFuncIndex(int parkFreeFuncIndex) {
				this.parkFreeFuncIndex = parkFreeFuncIndex;
				return this;
			}

			Builder hostRefTypeIndex(int hostRefTypeIndex) {
				this.hostRefTypeIndex = hostRefTypeIndex;
				return this;
			}

			Builder parkStrResultFuncIndex(int parkStrResultFuncIndex) {
				this.parkStrResultFuncIndex = parkStrResultFuncIndex;
				return this;
			}

			Builder callbackExports(Set<String> callbackExports) {
				this.callbackExports = callbackExports;
				return this;
			}

			Ctx build() {
				return new Ctx(this);
			}

		}

		/**
		 * Binds a variable to a new local.
		 * @param name the variable
		 * @param value the form of its value, whose names mean what they mean before the
		 * binding, or {@code null} for a value {@link #designatorFlow} does not follow
		 * @return the local
		 */
		int allocLocal(String name, @Nullable LispVal value) {
			int slot = this.nextLocal++;
			bindLocal(name, slot, value);
			return slot;
		}

		/**
		 * Binds a variable to a local holding a value {@link #designatorFlow} does not
		 * follow.
		 * @param name the variable
		 * @param slot the local
		 * @return the local the name was bound to, or {@code null}
		 */
		@Nullable Integer bindLocal(String name, int slot) {
			return bindLocal(name, slot, null);
		}

		/**
		 * As {@link #bindLocal(String, int)}, of the value of a form.
		 * @param name the variable
		 * @param slot the local
		 * @param value the form, as {@link #allocLocal} takes it
		 * @return the local the name was bound to, or {@code null}
		 */
		@Nullable Integer bindLocal(String name, int slot, @Nullable LispVal value) {
			this.designatorFlow.binds(name, value, this);
			return this.locals.put(name, slot);
		}

		/**
		 * Whether a name is a variable of the function being compiled, or one it
		 * captured: what {@code WasmExprCompiler.compileSymbolRef} reads from a local or
		 * the environment.
		 * @param name the name
		 * @return whether it is
		 */
		boolean isLexical(String name) {
			return !this.specialVars.contains(name) && (this.locals.containsKey(name) || this.captures.containsKey(name)
					|| this.rawLocals.containsKey(name) || this.f64Locals.containsKey(name));
		}

		/**
		 * Whether a function the body calls may assign the variable of a name: a special,
		 * a global, a local a closure captures. A local of the body alone is assigned
		 * where the body says.
		 * @param name the name
		 * @return whether it may
		 */
		boolean assignableByCall(String name) {
			return !isLexical(name) || this.boxedVars.contains(name) || this.captures.containsKey(name);
		}

		/**
		 * Records that the body being compiled materializes {@code funcId} as a callable
		 * VALUE: the funcId joins {@link #valueFuncIds}, so the dispatch ladders carry a
		 * case for it, and {@link #valueMakers} credits the function the body belongs to,
		 * so the case lives only while that function does.
		 * @param funcId the funcId the emitted {@code i32.const} names
		 */
		void noteFunctionValue(int funcId) {
			this.valueFuncIds.add(funcId);
			this.valueMakers.note(funcId);
			this.designatorFlow.makes(funcId, this);
		}

		int allocTemp() {
			return this.nextLocal++;
		}

		/**
		 * The graph of the quoted datum being built, when its nodes have to be named
		 * ({@code WasmQuoteCompiler.compileDatum}); the local of the bucket array that
		 * holds them is {@link #quotedNames}.
		 */
		am.ik.rontolisp.compiler.@org.jspecify.annotations.Nullable QuotedGraph quotedGraph;

		/** The local of the named nodes of {@link #quotedGraph}. */
		int quotedNames;

		/** Whether the quoted datum being built is a {@code %unspelled-quote}'s. */
		boolean unspelledQuote;

		/**
		 * The quoted nodes this function's body has built inline so far: past
		 * {@code WasmQuoteCompiler.BUILD_NODES_BUDGET} the next aggregate is built by a
		 * function of its own ({@code WasmQuoteCompiler.builderFunction}).
		 */
		int quotedBuildNodes;

		/**
		 * Count of i64 scratch locals live in the CURRENT fused site (the fusion compiler
		 * unboxes each expression leaf ONCE into an i64 local and re-reads it, instead of
		 * re-running the guard at every occurrence). Sites save/restore this watermark so
		 * slots are reused across sites; {@link #maxI64Locals} keeps the high-water mark
		 * the declaration needs.
		 */
		int nextI64Local = 0;

		int maxI64Locals = 0;

		/**
		 * The current fused site's shared i64 scratch slot for the inline literal-operand
		 * add/sub overflow check (WasmIntFusionCompiler), allocated lazily on first use;
		 * {@code -1} = none allocated yet. Each site emission resets it after its leaves
		 * are evaluated (a nested site inside a leaf has its own), and the site's
		 * watermark restore releases the slot with the rest.
		 */
		int fxLitTempSlot = -1;

		/** The byte width of one {@link #writeI64LocalIndex} placeholder. */
		static final int I64_LOCAL_PLACEHOLDER_WIDTH = 3;

		/**
		 * Patch sites for i64 local references: {bodyStream offset, site-relative slot}.
		 * An i64 local's absolute index is {@code nextLocal + slot}, unknown until the
		 * function body is complete (every eqref local precedes the i64 run), so
		 * references are emitted as fixed-width placeholders and replaced by
		 * {@link WasmLispCompiler#buildLocalsAndPatch}, which splices in the minimal LEB
		 * for the resolved index.
		 */
		List<int[]> i64LocalRefs = new ArrayList<>();

		int allocI64Temp() {
			int slot = this.nextI64Local++;
			this.maxI64Locals = Math.max(this.maxI64Locals, this.nextI64Local);
			return slot;
		}

		/**
		 * The {@code f64} locals a body holds ({@link #f64Locals}): a run declared behind
		 * the typed scratch locals, its references placeholders in {@link #i64LocalRefs}
		 * at {@link #F64_SLOT_BASE} and up, resolved where the i64 ones are. Slots are
		 * reused once the binding's scope ends.
		 */
		int nextF64Local = 0;

		int maxF64Locals = 0;

		/** What {@link #i64LocalRefs} records for {@code f64} slot 0. */
		static final int F64_SLOT_BASE = 1 << 24;

		int allocF64Temp() {
			int slot = this.nextF64Local++;
			this.maxF64Locals = Math.max(this.maxF64Locals, this.nextF64Local);
			return slot;
		}

		/**
		 * Writes a reference to {@code f64} local {@code slot}, a placeholder resolved
		 * like {@link #writeI64LocalIndex}'s.
		 * @param slot the local's slot in the body's {@code f64} run
		 */
		void writeF64LocalIndex(int slot) {
			this.i64LocalRefs.add(new int[] { this.bodyStream.size(), F64_SLOT_BASE + slot });
			this.writer.write(0x80, 0x80, 0x00);
		}

		/**
		 * The {@code (ref null TYPE_F64ARR)} locals a body holds, an unpacked array's
		 * data ({@link #doubleArrayViews}): a run declared behind the {@code f64} one,
		 * its references placeholders in {@link #i64LocalRefs} at
		 * {@link #F64ARR_SLOT_BASE} and up. Slots are reused once the view's scope ends.
		 */
		int nextF64ArrLocal = 0;

		int maxF64ArrLocals = 0;

		/**
		 * What {@link #i64LocalRefs} records for {@code (ref null TYPE_F64ARR)} slot 0.
		 */
		static final int F64ARR_SLOT_BASE = 2 << 24;

		int allocF64ArrTemp() {
			int slot = this.nextF64ArrLocal++;
			this.maxF64ArrLocals = Math.max(this.maxF64ArrLocals, this.nextF64ArrLocal);
			return slot;
		}

		/**
		 * Writes a reference to {@code (ref null TYPE_F64ARR)} local {@code slot}, a
		 * placeholder resolved like {@link #writeI64LocalIndex}'s.
		 * @param slot the local's slot in the body's run
		 */
		void writeF64ArrLocalIndex(int slot) {
			this.i64LocalRefs.add(new int[] { this.bodyStream.size(), F64ARR_SLOT_BASE + slot });
			this.writer.write(0x80, 0x80, 0x00);
		}

		/**
		 * The parameters held as their packed vector in a typed local
		 * ({@link WasmPackedViews}): the parameter's own slot to the vector's type and
		 * its slot in the body's run of that type. Kept by the slot, so a binding that
		 * shadows the parameter's name has none.
		 */
		Map<Integer, int[]> packedViews = Map.of();

		/**
		 * The constants whose packed vector the function read once where it starts
		 * ({@link WasmPackedViews}): the constant's name to the local holding what its
		 * global held then, which {@link #packedViews} gives a typed local, null where
		 * the definition had not run. A function's own, never a nested one's.
		 */
		Map<String, Integer> constantViews = Map.of();

		/**
		 * How many {@code (ref null T)} locals {@link #packedViews} names of each packed
		 * vector type, {@code TYPE_I8ARR} first: a run a type behind the unpacked arrays'
		 * data, its references placeholders in {@link #i64LocalRefs} at
		 * {@link #PACKED_VIEW_SLOT_BASE} and up.
		 */
		final int[] packedViewLocals = new int[3];

		/**
		 * What {@link #i64LocalRefs} records for slot 0 of the first of those runs; a
		 * run's own base is its index shifted by {@link #PACKED_VIEW_RUN_SHIFT} past it.
		 */
		static final int PACKED_VIEW_SLOT_BASE = 3 << 24;

		/** The bits of a packed-view reference that are the slot in its run. */
		static final int PACKED_VIEW_RUN_SHIFT = 16;

		int allocPackedViewLocal(int type) {
			return this.packedViewLocals[type - TYPE_I8ARR]++;
		}

		/**
		 * Two locals of each packed vector type's run that an inline copy holds its two
		 * vectors in between their type test and the copy
		 * ({@code WasmArrayCompiler.tryCompilePackedReplace}), {@code TYPE_I8ARR} first;
		 * null until a site of the body takes them. Never live across a call, so one pair
		 * serves every site of a body.
		 */
		final int[] @org.jspecify.annotations.Nullable [] packedScratch = new int[3][];

		/**
		 * Writes a reference to the {@code slot}th {@code (ref null type)} local of
		 * {@link #packedViews}, a placeholder resolved like
		 * {@link #writeI64LocalIndex}'s.
		 * @param type the packed vector type
		 * @param slot the local's slot in the body's run of that type
		 */
		void writePackedViewIndex(int type, int slot) {
			this.i64LocalRefs.add(new int[] { this.bodyStream.size(),
					PACKED_VIEW_SLOT_BASE + (type - TYPE_I8ARR << PACKED_VIEW_RUN_SHIFT) + slot });
			this.writer.write(0x80, 0x80, 0x00);
		}

		/**
		 * A typed scratch local of a body, declared behind the i64 run in this order and
		 * only when the body names it. An inline arm holds a value in one between a test
		 * and a read, since a {@code (ref null eq)} local would have it cast again -- a
		 * type test, about a nanosecond. Never live across an instruction that can call
		 * or branch away, so one of each serves every site of a body.
		 */
		enum Scratch {

			/** A vector's storage, {@code (ref null TYPE_HASH_BUCKETS)}. */
			STORAGE(TYPE_HASH_BUCKETS),

			/** An array's cell, {@code (ref null TYPE_CELL)}. */
			CELL(TYPE_CELL);

			final int type;

			Scratch(int type) {
				this.type = type;
			}

			/** The slot {@link Ctx#i64LocalRefs} records for this local. */
			int slot() {
				return -1 - ordinal();
			}

		}

		/** The typed scratch locals the body names. */
		final java.util.EnumSet<Scratch> usedScratch = java.util.EnumSet.noneOf(Scratch.class);

		/**
		 * Writes a reference to a typed scratch local, a placeholder resolved like
		 * {@link #writeI64LocalIndex}'s. Only where that one may be written: a body
		 * {@link WasmLispCompiler#buildLocalsAndPatch} finishes.
		 * @param scratch the local
		 */
		void writeScratchIndex(Scratch scratch) {
			this.usedScratch.add(scratch);
			this.i64LocalRefs.add(new int[] { this.bodyStream.size(), scratch.slot() });
			this.writer.write(0x80, 0x80, 0x00);
		}

		/**
		 * Writes a reference to i64 scratch local {@code slot} as a fixed-width
		 * placeholder (three bytes, so it never has to be widened) and records it for
		 * resolution. The placeholder never reaches the output: it is spliced out for the
		 * minimal LEB of the resolved index.
		 */
		void writeI64LocalIndex(int slot) {
			this.i64LocalRefs.add(new int[] { this.bodyStream.size(), slot });
			this.writer.write(0x80, 0x80, 0x00);
		}

	}

	/**
	 * The {@code %class-}/{@code %struct-} layout tags the program can reach, or null
	 * when the set is unknowable and every layout must ship. A layout is reachable only
	 * through a name: an {@code %obj-new}/{@code %obj-is} tag (spelled with its prefix),
	 * or a class/struct designator a later expression expansion turns into one
	 * ({@code (make-instance 'c)}, {@code (error 'c ...)} -- spelled bare). Both
	 * spellings are symbols in the post-definitions program, so keeping every layout
	 * whose tag or bare name occurs as ANY symbol (plus the simple-* tags the
	 * handler-case/signal lowering synthesizes AFTER this scan, inside Pass 2) is a sound
	 * over-approximation. Restart mode adds nothing outside it: the signal hook builds
	 * only the simple-* three. Unknowable when the program embeds the eval runtime
	 * (evaluated code can reach any registered class), under {@code --dynamic}, or when
	 * it enumerates subclasses / resolves classes by computed name -- the same openings
	 * the pruner's class gates bail on.
	 */
	private java.util.@Nullable Set<String> usedLayoutTags(SettledProgram program, ClosRegistry closRegistry,
			boolean open, boolean readsUnboundGlobal, boolean restartMode, Set<String> unforeseenInstances) {
		if (open || this.dynamic) {
			return null;
		}
		java.util.Set<String> symbols = new java.util.HashSet<>();
		for (String name : program.census.get().names()) {
			symbols.add(name);
			symbols.add(LispSymbol.memberName(name));
		}
		for (String bail : LAYOUT_TAG_BAILS) {
			if (symbols.contains(bail)) {
				return null;
			}
		}
		java.util.Set<String> used = new java.util.HashSet<>(unforeseenInstances);
		used.add(LispLayout.CLASS_TAG_PREFIX + "SIMPLE-ERROR");
		used.add(LispLayout.CLASS_TAG_PREFIX + "SIMPLE-CONDITION");
		used.add(LispLayout.CLASS_TAG_PREFIX + "SIMPLE-WARNING");
		// The unbound-slot marker's tag is %class-prefixed but is runtime plumbing.
		used.add(ClosRegistry.UNBOUND_TAG);
		// A read whose end of file SIGNALS constructs the end-of-file condition during
		// the EXPRESSION expansion (expandReadEofSignal) -- after this scan -- so the
		// operators' presence stands in for the tag.
		for (String reader : LispMacroExpander.END_OF_FILE_SITES) {
			if (symbols.contains(reader)) {
				used.add(LispLayout.CLASS_TAG_PREFIX + "END-OF-FILE");
				break;
			}
		}
		// A read-sequence / write-sequence bounds check constructs its type-error
		// condition during the EXPRESSION expansion (sequenceBoundsCheck) -- after
		// this scan -- so the operators' presence stands in for the tag.
		for (String site : LispMacroExpander.TYPE_ERROR_SITES) {
			if (symbols.contains(site)) {
				used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.TYPE_ERROR_CLASS_NAME);
				break;
			}
		}
		// A failed check-type constructs its simple-type-error during the EXPRESSION
		// expansion (expandCheckType) -- after this scan -- so the operator stands in.
		if (symbols.contains(LispNames.CHECK_TYPE)) {
			used.add(LispLayout.CLASS_TAG_PREFIX + "SIMPLE-TYPE-ERROR");
		}
		// A restart-mode ccase/ctypecase signals its no-match type-error during the
		// EXPRESSION expansion (expandCcase/expandCtypecase) -- after this scan.
		if (restartMode && (symbols.contains(LispNames.CCASE) || symbols.contains(LispNames.CTYPECASE))) {
			used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.TYPE_ERROR_CLASS_NAME);
		}
		// So does a literal signal of a name it cannot signal its type-error.
		if (program.typeErrorSignalled.get()) {
			used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.TYPE_ERROR_CLASS_NAME);
		}
		// #'aref / #'array-row-major-index construct a type-error instance in
		// the FUNCTION-VALUE wrapper's fold (BuiltinFunctionWrappers's row-major fold),
		// never in ordinary call position -- whose own bound check is a separate bare
		// backend trap -- so the bare symbol's presence TYPE_ERROR_SITES tests above is
		// the wrong test for these two; take the same function-value reference the
		// REFERENCE_GATED_FUNCTIONS wrapper gate itself keys on. A place (apply #'aref
		// ...) / #'svref reaches the same fold through a (function
		// array-row-major-index) reference injected lazily, after this scan, by the
		// setf place's own expansion -- invisible to a plain symbol scan, so
		// it needs its own check.
		java.util.Set<String> arefFunctionValues = program.functionValues.get();
		if (arefFunctionValues.contains(LispNames.AREF) || arefFunctionValues.contains(LispNames.ARRAY_ROW_MAJOR_INDEX)
				|| program.arrayAccessorApplied.get()) {
			used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.TYPE_ERROR_CLASS_NAME);
		}
		// A %program-error signal constructs its program-error instance during BODY
		// compilation (lowerProgramError) -- after this scan, and only behind a handler
		// landing pad -- so the pad stands in for the tag.
		if (program.landingPad.get() && !this.handlersReadNoClass) {
			used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.PROGRAM_ERROR_CLASS_NAME);
			// The same for a wrong-type operand's type-error, which the fixed
			// _type_err_* landings build (WasmOperandTypes.buildLandingBody).
			used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.TYPE_ERROR_CLASS_NAME);
			// The same for a division by zero's division-by-zero, which the fixed
			// _div_zero landing builds -- only where an operator that can divide by
			// zero is spelled, since nothing else reaches the landing.
			for (String division : DIVISION_OPERATORS) {
				if (symbols.contains(division)) {
					used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.DIVISION_BY_ZERO_CLASS_NAME);
					break;
				}
			}
			// The same for a stream check's closed-stream error, registered where a
			// stream
			// value can exist.
			String closedStream = LispLayout.CLASS_TAG_PREFIX
					+ am.ik.rontolisp.ClosRegistry.CLOSED_STREAM_ERROR_CLASS_NAME;
			if (closRegistry.findLayoutByTag(closedStream) != null) {
				used.add(closedStream);
			}
			// The same for a failed open's / %file-error's file-error (lowerFileError).
			for (String site : LispMacroExpander.FILE_ERROR_SITES) {
				if (symbols.contains(site)) {
					used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.FILE_ERROR_CLASS_NAME);
					break;
				}
			}
			// The same for an intern's / find-symbol's package-error (lowerPackageError).
			for (String site : LispMacroExpander.PACKAGE_ERROR_SITES) {
				if (symbols.contains(site)) {
					used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.PACKAGE_ERROR_CLASS_NAME);
					break;
				}
			}
			// The same for an unbound name's unbound-variable, which _symbol_value's
			// miss and _unbound_variable build
			// (WasmRuntimeBuilder.UnboundVariableReport).
			if (symbols.contains(LispNames.SYMBOL_VALUE) || readsUnboundGlobal) {
				used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.UNBOUND_VARIABLE_CLASS_NAME);
			}
			// The same for a parse-integer's parse-error (lowerParseError).
			for (String site : LispMacroExpander.PARSE_ERROR_SITES) {
				if (symbols.contains(site)) {
					used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.PARSE_ERROR_CLASS_NAME);
					break;
				}
			}
			// The same for an unmatched throw's control-error (lowerControlError).
			for (String site : LispMacroExpander.CONTROL_ERROR_SITES) {
				if (symbols.contains(site)) {
					used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.CONTROL_ERROR_CLASS_NAME);
					break;
				}
			}
			// The same for a read-from-string's end-of-file / reader-error
			// (expandReadFromStringFailure).
			for (String site : LispMacroExpander.READ_FROM_STRING_FAILURE_SITES) {
				if (symbols.contains(site)) {
					used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.END_OF_FILE_CLASS_NAME);
					used.add(LispLayout.CLASS_TAG_PREFIX + am.ik.rontolisp.ClosRegistry.READER_ERROR_CLASS_NAME);
					break;
				}
			}
		}
		for (LispLayout layout : closRegistry.layouts().values()) {
			String tag = layout.tag();
			if (layout.bare()) {
				// no name but its tag's makes an instance of a bare structure, and a test
				// of a tag nothing is made with holds of nothing
				if (program.tagsMade.get().contains(tag)) {
					used.add(tag);
				}
				continue;
			}
			String bare = tag.startsWith(LispLayout.CLASS_TAG_PREFIX)
					? tag.substring(LispLayout.CLASS_TAG_PREFIX.length()) : tag.startsWith(LispLayout.STRUCT_TAG_PREFIX)
							? tag.substring(LispLayout.STRUCT_TAG_PREFIX.length()) : null;
			if (bare == null || symbols.contains(tag) || symbols.contains(bare)
					|| symbols.contains(LispSymbol.memberName(bare))) {
				used.add(tag);
			}
		}
		return used;
	}

	// The readers that can take the standard input (usesStdinBuffer).
	private static final java.util.List<String> STANDARD_INPUT_READERS = java.util.List.of(LispNames.READ_CHAR,
			LispNames.READ_LINE, LispNames.PEEK_CHAR, LispNames.READ_CHAR_NO_HANG, LispNames.READ_BYTE,
			LispNames.READ_SEQUENCE, LispNames.READ, LispNames.READ_PRESERVING_WHITESPACE);

	/**
	 * The operators that can divide by an exact zero (the {@code _div_zero} landing):
	 * {@code /}, the rounding family with a divisor, {@code mod}/{@code rem}, and
	 * {@code expt} of zero to a negative power.
	 */
	private static final java.util.List<String> DIVISION_OPERATORS = java.util.List.of(LispNames.DIV, LispNames.FLOOR,
			LispNames.CEILING, LispNames.TRUNCATE, LispNames.ROUND, LispNames.FFLOOR, LispNames.FCEILING,
			LispNames.FTRUNCATE, LispNames.FROUND, LispNames.MOD, LispNames.REM, LispNames.EXPT);

	/** The operators that compile to {@code _rat_rem}/{@code _rat_mod}. */
	private static final java.util.List<String> REMAINDER_OPERATORS = java.util.List.of(LispNames.MOD, LispNames.REM,
			LispNames.EVENP, LispNames.ODDP);

	/**
	 * Member names whose presence makes the reachable-layout set unknowable: subclass
	 * enumeration reaches classes no name spells, and a class resolved from a computed
	 * name can be any registered one.
	 */
	private static final java.util.Set<String> LAYOUT_TAG_BAILS = java.util.Set.of("CLASS-DIRECT-SUBCLASSES",
			"%CLASS-DIRECT-SUBCLASSES", "FIND-CLASS", "CHANGE-CLASS", "ALLOCATE-INSTANCE", "SYMBOL-FUNCTION",
			"FDEFINITION");

	static final class StringTable {

		/**
		 * The bytes the run time holds a text as: its UTF-8, where a surrogate with no
		 * partner is a character of its own in three bytes, as the run time writes one
		 * ({@code getBytes} would make it {@code ?}).
		 * @param s the text
		 * @return its bytes
		 */
		static byte[] encoded(String s) {
			boolean alone = false;
			for (int i = 0; i < s.length() && !alone; i++) {
				char c = s.charAt(i);
				if (Character.isSurrogate(c)) {
					alone = !(Character.isHighSurrogate(c) && i + 1 < s.length()
							&& Character.isLowSurrogate(s.charAt(i + 1)));
					i += alone ? 0 : 1;
				}
			}
			if (!alone) {
				return s.getBytes(StandardCharsets.UTF_8);
			}
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			s.codePoints().forEach(code -> {
				if (code < 0x80) {
					out.write(code);
				}
				else if (code < 0x800) {
					out.write(0xC0 | (code >> 6));
					out.write(0x80 | (code & 0x3F));
				}
				else if (code < 0x10000) {
					out.write(0xE0 | (code >> 12));
					out.write(0x80 | ((code >> 6) & 0x3F));
					out.write(0x80 | (code & 0x3F));
				}
				else {
					out.write(0xF0 | (code >> 18));
					out.write(0x80 | ((code >> 12) & 0x3F));
					out.write(0x80 | ((code >> 6) & 0x3F));
					out.write(0x80 | (code & 0x3F));
				}
			});
			return out.toByteArray();
		}

		private final ByteArrayOutputStream data = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();

		/** The absolute address of the table's first byte. */
		private final int base;

		/** The bytes {@link #patch} writes over reserved blobs, by absolute address. */
		private final Map<Integer, byte[]> patches = new LinkedHashMap<>();

		private final Map<String, StringEntry> cache = new HashMap<>();

		/** The offset of a string this table holds, -1 for one it does not. */
		int offsetOrNone(String text) {
			StringEntry entry = find(text);
			return entry == null ? -1 : entry.offset();
		}

		/** A string this table holds, null for one it does not. */
		@Nullable StringEntry find(String text) {
			return this.cache.get(text);
		}

		/**
		 * Whether the table holds a spelling {@link LispSymbol#clUserSpelling} qualified,
		 * or the qualifier a run-time build of one starts with.
		 */
		boolean holdsFramedClUserName() {
			for (String text : this.cache.keySet()) {
				if (text.startsWith(LispSymbol.CL_USER_EMPTY_NAME)
						&& (text.length() == LispSymbol.CL_USER_EMPTY_NAME.length()
								|| LispSymbol.framedClUserMember(text) != null)) {
					return true;
				}
			}
			return false;
		}

		/**
		 * The entries a dead function body may take with it: the ones interned ONLY while
		 * {@link #attributing} was on, i.e. while a user function / top level / lambda
		 * body was being emitted (or the printer prologue below, whose every reader is a
		 * runtime body), where the only consumer of the offset is a body's own
		 * {@code i32.const}. Every other {@code addString} caller bakes the offset
		 * somewhere the tree shaker cannot see it -- a word inside the {@code _lookup}
		 * registry blob, the instance-layout blob, the reader tables -- so touching an
		 * entry outside the window pins it for good. See
		 * {@code .kb/optimize-dead-code-elimination.md}.
		 */
		private final Set<String> shakeable = new HashSet<>();

		/**
		 * The function-name table's entries whose only reader outside a body is that
		 * table ({@link #addFunName}): offered to the shaker decided by the table's
		 * readers, kept while any body still cites their bytes. A later closed-window
		 * intern -- another blob reading the same name -- retracts the entry here as it
		 * does from {@link #shakeable}, pinning the bytes for good.
		 */
		private final Set<StringEntry> funNameClaimable = new HashSet<>();

		/**
		 * The instance layouts' records offered to the shaker, by address
		 * ({@link #addLayoutRecord}): one a body's constant names is kept, and one
		 * another blob holds the address of was taken out ({@link #pinLayoutRecord}).
		 */
		private final Map<Integer, LayoutRecord> layoutRecords = new LinkedHashMap<>();

		/**
		 * The records naming each text that is read by no other blob
		 * ({@link #addLayoutText}): it is offered to the shaker as named by them, kept
		 * while one of them is or while a body cites the bytes. A later closed-window
		 * intern retracts the text as it does from {@link #shakeable}.
		 */
		private final Map<StringEntry, List<LayoutRecord>> layoutTexts = new LinkedHashMap<>();

		/** The text a view ({@link #addTailOf}) lies in, by the view. */
		private final Map<StringEntry, StringEntry> viewedIn = new HashMap<>();

		/**
		 * Every {@link #appendShakeableBlob} and reader-owned blob, in append (i.e.
		 * address) order so the emitted range list is deterministic.
		 */
		private final List<ShakeableBlob> shakeableBlobs = new ArrayList<>();

		/** The reader-owned blobs by base address, for {@link #readBlob}. */
		private final Map<Integer, ShakeableBlob> readerOwnedBlobs = new HashMap<>();

		/** Where {@link #appendShakeableBlobOnce} placed each owner's bytes. */
		private final Map<Object, Integer> blobsPlaced = new java.util.IdentityHashMap<>();

		private boolean attributing;

		/**
		 * The most room the constants of the dispatches over keys take: a Spring Boot
		 * Worker's take ten kilobytes of it.
		 */
		private static final int KEYED_CONSTANTS_ROOM = 16 * 1024;

		/** The labels of the dispatches over keys, {@link #addKeyedDispatch}. */
		private int keyedLabels;

		private int nextOffset;

		final StringEntry nil;

		final StringEntry lparen;

		final StringEntry rparen;

		final StringEntry space;

		final StringEntry dot;

		final StringEntry newline;

		// Closure-value printing (see WasmFunctionNames.funNameBody): the helper
		// writes lambdaStr for a funcId with no name row, and funcPrefix + the row's
		// name + hashTableEnd (">") for one with a row.
		final StringEntry lambdaStr;

		final StringEntry funcPrefix;

		final StringEntry futureStr;

		// The quote/function abbreviation marks: emitPrintConsList writes
		// one of these instead of "(QUOTE " / "(FUNCTION " when the cons is a proper
		// 2-element list headed by that symbol.
		final StringEntry quoteMark;

		final StringEntry functionMark;

		// A hash table is the OTHER shape of the TYPE_CELL box the array printer walks
		// (see WasmRuntimeBuilder.emitPrintArray): it prints as this unreadable tag with
		// the header's entry count between the two halves, the same text
		// LispHashTable.print() answers on the interpreter.
		final StringEntry hashTableStr;

		// The same tag for a table whose keys are FOLDED, interned only by a module that
		// can build one -- every other module prints the constant EQUAL tag it always
		// did, and carries these bytes no more than it carries the fold.
		final @Nullable StringEntry hashTableEqualpStr;

		// The same tags for tables whose aggregates key by identity, interned only by
		// a module that can build one -- beside the fold tag above, for the same
		// byte-identical reason.
		final @Nullable StringEntry hashTableEqlStr;

		final @Nullable StringEntry hashTableEqStr;

		final StringEntry hashTableEnd;

		// Vector/array literal printing: the "#(" prefix for rank-1; a rank-n array
		// prints "#", the rank as an integer, then "A" and the opening paren. A RANK-0
		// array stops at the "A" -- #0A<datum> has no parens at all, which is why the
		// "A" and the "(" are separate strings. A packed float array (TYPE_FARRAY)
		// prints "#d(" (double) or "#f(" (single) at every rank >= 1 instead, so its
		// printed form round-trips to a packed array of the same width -- the printer
		// picks fPrefix / sfPrefix by ref.test-ing the data array's width.
		final StringEntry vecPrefix;

		final StringEntry hashPrefix;

		final StringEntry rankA;

		final StringEntry fPrefix;

		final StringEntry sfPrefix;

		// Bit-vector printing: the "#*" prefix. A rank-1 bit-stamped array prints #*
		// when every element is 0/1.
		final StringEntry bitPrefix;

		// Complex printing: the "#C(" prefix of the "#C(re im)" form the printer
		// writes around the two recursively rendered parts (the space between them
		// and the closing paren reuse space/rparen).
		final StringEntry complexPrefix;

		final StringEntry slash;

		// Character printing: the "#\" prefix and the standard names for the non-graphic
		// characters that prin1 spells out (see WasmRuntimeBuilder.emitPrintChar).
		final StringEntry charPrefix;

		final StringEntry charSpace;

		final StringEntry charNewline;

		final StringEntry charTab;

		final StringEntry charReturn;

		final StringEntry charPage;

		final StringEntry charBackspace;

		final StringEntry charNul;

		final StringEntry charRubout;

		StringTable(int baseOffset, boolean equalpTables, boolean identityTables) {
			this.base = baseOffset;
			this.nextOffset = baseOffset;
			// The printer prologue. Every entry below is read by a RUNTIME body -- the
			// generic printer arms (_print_val / _princ_val), the float printer, the
			// character printer, the array printer, the newline writers -- and each of
			// them bakes the offset as its own i32.const, which is exactly the shape the
			// droppable-range scan reads -- so they are interned as body strings and
			// stand or fall with the bodies that address them; a hello world that never
			// reaches the generic printer keeps none of them. A later intern of the same
			// text from a blob-citing caller (the reader's char-name table, the runtime
			// intern blob) retracts the candidacy through the ordinary addString rule.
			this.nil = addBodyString("NIL");
			this.lparen = addBodyString("(");
			this.rparen = addBodyString(")");
			this.space = addBodyString(" ");
			this.dot = addBodyString(" . ");
			this.newline = addBodyString("\n");
			this.lambdaStr = addBodyString("#<lambda>");
			this.funcPrefix = addBodyString("#<function ");
			this.futureStr = addBodyString("#<FUTURE>");
			this.quoteMark = addBodyString("'");
			this.functionMark = addBodyString("#'");
			this.hashTableStr = addBodyString(LispHashTable.HASH_TABLE_PREFIX);
			this.hashTableEqualpStr = equalpTables ? addBodyString(LispHashTable.HASH_TABLE_PREFIX_EQUALP) : null;
			this.hashTableEqlStr = identityTables ? addBodyString(LispHashTable.HASH_TABLE_PREFIX_EQL) : null;
			this.hashTableEqStr = identityTables ? addBodyString(LispHashTable.HASH_TABLE_PREFIX_EQ) : null;
			this.hashTableEnd = addBodyString(">");
			this.vecPrefix = addBodyString("#(");
			this.hashPrefix = addBodyString("#");
			this.rankA = addBodyString("A");
			this.fPrefix = addBodyString("#d(");
			this.sfPrefix = addBodyString("#f(");
			this.bitPrefix = addBodyString("#*");
			this.complexPrefix = addBodyString("#C(");
			this.slash = addBodyString("/");
			this.charPrefix = addBodyString("#\\");
			this.charSpace = addBodyString("Space");
			this.charNewline = addBodyString("Newline");
			this.charTab = addBodyString("Tab");
			this.charReturn = addBodyString("Return");
			this.charPage = addBodyString("Page");
			this.charBackspace = addBodyString("Backspace");
			this.charNul = addBodyString("Nul");
			this.charRubout = addBodyString("Rubout");
		}

		/**
		 * Opens/closes the body-emission window: while it is open, a string first
		 * interned here is a candidate for {@link #shakeableRanges}. Interning the same
		 * string with the window CLOSED retracts the candidacy, whichever came first.
		 * @param on whether a function body is being emitted
		 */
		void attributing(boolean on) {
			this.attributing = on;
		}

		/**
		 * Interns a string whose offset is ONLY ever baked as an {@code i32.const} inside
		 * a function body -- the explicit spelling for a runtime helper built outside the
		 * pass-2 window (the cached {@code T} symbol and the helper bodies that return
		 * it). Candidacy is granted exactly as {@link #addString} inside the window does,
		 * i.e. on the FIRST intern only, so a blob-citing caller that got there first
		 * still pins the entry for good.
		 * @param s the string to intern
		 * @return its entry
		 */
		StringEntry addBodyString(String s) {
			boolean saved = this.attributing;
			this.attributing = true;
			try {
				return addString(s);
			}
			finally {
				this.attributing = saved;
			}
		}

		/** The names only {@link #addEvaluatorName} keeps from being candidates. */
		private final Set<String> evaluatorNames = new LinkedHashSet<>();

		/**
		 * Interns a name a body of the eval runtime compares with. It is no candidate
		 * before {@link #releaseEvaluatorNames}: one a live evaluator does not ask for
		 * would leave zeros between the names it does.
		 * @param s the name
		 * @return its entry
		 */
		StringEntry addEvaluatorName(String s) {
			boolean own = !this.cache.containsKey(s) || this.shakeable.contains(s) || this.evaluatorNames.contains(s);
			StringEntry entry = addString(s);
			if (own) {
				this.evaluatorNames.add(s);
			}
			return entry;
		}

		/** Makes the eval runtime's names candidates: the module evaluates no form. */
		void releaseEvaluatorNames() {
			this.shakeable.addAll(this.evaluatorNames);
		}

		/**
		 * Interns a text an instance layout's record names. Its bytes stay a shake
		 * candidate while their only other readers are bodies: the record is then the one
		 * reader the constant scan cannot see. A text some other blob already pinned
		 * stays pinned.
		 * @param s the text
		 * @return its entry
		 */
		StringEntry addLayoutText(String s) {
			StringEntry existing = this.cache.get(s);
			StringEntry owner = existing == null ? null : this.viewedIn.getOrDefault(existing, existing);
			List<LayoutRecord> records = existing == null || this.shakeable.contains(s) ? new ArrayList<>()
					: this.layoutTexts.get(owner);
			boolean saved = this.attributing;
			this.attributing = false;
			StringEntry entry;
			try {
				entry = addString(s);
			}
			finally {
				this.attributing = saved;
			}
			if (records != null) {
				this.layoutTexts.put(owner == null ? entry : owner, records);
			}
			return entry;
		}

		/**
		 * {@link #addLayoutText} of a text that is the TAIL of another, as a VIEW into
		 * that text's bytes rather than a second copy of them. The one structural pair
		 * worth it is an instance layout's, whose record holds both the
		 * {@code %class-FOO} tag and the {@code FOO} print name it is a prefix of --
		 * around 600 bytes on a library with two dozen classes and structs. The view
		 * stands and falls with the text it lies in: a body citing it cites that one's
		 * bytes, and what pins it pins that one.
		 * @param whole the containing text, interned by this call when it is not already
		 * @param from the char index the tail starts at
		 * @return the tail's entry, overlapping {@code whole}'s bytes when it may
		 */
		StringEntry addTailOf(String whole, int from) {
			String tail = whole.substring(from);
			StringEntry container = addLayoutText(whole);
			if (this.cache.containsKey(tail)) {
				// Already interned on its own; sharing now would strand those bytes.
				return addLayoutText(tail);
			}
			int prefixBytes = encoded(whole.substring(0, from)).length;
			StringEntry entry = new StringEntry(container.offset() + prefixBytes, container.length() - prefixBytes);
			this.cache.put(tail, entry);
			this.viewedIn.put(entry, this.viewedIn.getOrDefault(container, container));
			return entry;
		}

		/**
		 * Offers a layout's record to the shaker: an instance is made by a body that
		 * holds its record's address, so a record no body names is one of no instance,
		 * and nothing reads it. The texts it names go with the last record naming them.
		 * @param from where its bytes start, the padding it alone needed included
		 * @param address the record's address
		 * @param end the address behind it
		 * @param texts the texts it names, each interned by {@link #addLayoutText} or
		 * {@link #addTailOf}
		 */
		void addLayoutRecord(int from, int address, int end, List<StringEntry> texts) {
			LayoutRecord record = new LayoutRecord(from, address, end, texts);
			this.layoutRecords.put(address, record);
			for (StringEntry text : texts) {
				List<LayoutRecord> records = this.layoutTexts.get(this.viewedIn.getOrDefault(text, text));
				if (records != null) {
					records.add(record);
				}
			}
		}

		/**
		 * The layouts another blob holds ({@link #pinLayoutRecord}): records by their
		 * addresses, bare structures by their numbers.
		 */
		private final Set<Integer> heldLayouts = new HashSet<>();

		/** Whether another blob holds the number of a bare structure. */
		boolean holdsLayout(int number) {
			return this.heldLayouts.contains(number);
		}

		/** The layouts another blob holds. */
		Set<Integer> heldLayouts() {
			return Set.copyOf(this.heldLayouts);
		}

		/**
		 * Keeps a layout's record and its texts whatever the bodies name: another blob
		 * holds the record's address, where the shaker does not see it; or a bare
		 * structure's number ({@link WasmInstanceLayouts}).
		 * @param address the record's address, or the number
		 */
		void pinLayoutRecord(int address) {
			this.heldLayouts.add(address);
			LayoutRecord record = this.layoutRecords.remove(address);
			if (record != null) {
				for (StringEntry text : record.texts()) {
					this.layoutTexts.remove(this.viewedIn.getOrDefault(text, text));
				}
			}
		}

		/**
		 * Interns a function name the funcId-to-name table cites. The name's bytes stay a
		 * shake candidate when their only readers so far are bodies (or none): the table
		 * is then the one reader the constant scan cannot see, and the range is offered
		 * decided by the table's reader, kept as well by any body citation
		 * ({@code DroppableDataRange.ownCitationKeeps}). A name some other blob already
		 * pinned stays pinned -- the table adds nothing the shaker could decide on.
		 * @param s the function name
		 * @return its entry
		 */
		StringEntry addFunName(String s) {
			boolean bodiesOnly = !this.cache.containsKey(s) || this.shakeable.contains(s);
			boolean saved = this.attributing;
			this.attributing = false;
			StringEntry entry;
			try {
				entry = addString(s);
			}
			finally {
				this.attributing = saved;
			}
			if (bodiesOnly) {
				this.funNameClaimable.add(entry);
			}
			return entry;
		}

		StringEntry addString(String s) {
			StringEntry existing = this.cache.get(s);
			if (!this.attributing) {
				this.shakeable.remove(s);
				this.evaluatorNames.remove(s);
				if (existing != null) {
					this.funNameClaimable.remove(existing);
					this.layoutTexts.remove(this.viewedIn.getOrDefault(existing, existing));
				}
			}
			if (existing != null) {
				return existing;
			}
			byte[] bytes = encoded(s);
			int offset = this.nextOffset;
			this.data.write(bytes, 0, bytes.length);
			this.nextOffset += bytes.length;
			StringEntry entry = new StringEntry(offset, bytes.length);
			this.cache.put(s, entry);
			if (this.attributing) {
				this.shakeable.add(s);
			}
			return entry;
		}

		/**
		 * The byte ranges (relative to the string data segment's own base) the tree
		 * shaker may cut out when no surviving function body addresses them. Ordered by
		 * offset so the emitted module stays deterministic. The runtime intern table
		 * ({@link #internTable}) names a candidate by its length, not its address: the
		 * byte holding it follows the candidate's range ({@code followedBy}), cut with
		 * it, which is how {@code _intern} tells a cut string from one that is there.
		 * @param segmentIndex the data segment index the string data occupies
		 * @param dataBase the linear-memory address the segment starts at
		 * @param internBase the runtime intern table's absolute base address, or -1 when
		 * the program does not intern
		 * @param nameSpans what the functions' names leave to drop
		 * ({@link WasmFunctionNames#droppable})
		 * @param printed the names the values left print as -- each name
		 * {@code _fun_name} alone reads ({@link #addFunName}) is offered as a range
		 * decided by IT, since it reaches the name through words inside its table, a
		 * citation the constant scan cannot follow, and kept as well while a body still
		 * cites the name itself (a deduplicated symbol): name, table and _fun_name fall
		 * together, never a name something else still reads
		 * @param importShift the host-import count added to every reader's function index
		 * @return the candidate ranges (the shaker orders cuts itself; this order is
		 * fixed so the module is deterministic)
		 */
		List<am.ik.wasm.WasmTreeShaker.DroppableDataRange> shakeableRanges(int segmentIndex, int dataBase,
				int internBase, List<WasmFunctionNames.Span> nameSpans, List<StringEntry> printed, int importShift) {
			List<StringEntry> entries = new ArrayList<>(this.shakeable.size());
			for (String s : this.shakeable) {
				entries.add(this.cache.get(s));
			}
			entries.sort(java.util.Comparator.comparingInt(StringEntry::offset));
			List<am.ik.wasm.WasmTreeShaker.DroppableDataRange> ranges = new ArrayList<>(entries.size());
			for (StringEntry e : entries) {
				int start = e.offset() - dataBase;
				am.ik.wasm.WasmTreeShaker.DroppableDataRange range = new am.ik.wasm.WasmTreeShaker.DroppableDataRange(
						segmentIndex, start, start + e.length());
				ranges.add(range);
				addInternByte(ranges, range, e, internBase - dataBase);
			}
			for (ShakeableBlob blob : this.shakeableBlobs) {
				int start = blob.start() - dataBase;
				List<Integer> readers = blob.readers();
				ranges.add(readers == null
						? new am.ik.wasm.WasmTreeShaker.DroppableDataRange(segmentIndex, start, start + blob.length())
						: am.ik.wasm.WasmTreeShaker.DroppableDataRange.readBy(segmentIndex, start,
								start + blob.length(), readerIndices(readers, importShift), false));
			}
			int[] printer = { FUNC_FUN_NAME + importShift };
			for (WasmFunctionNames.Span span : nameSpans) {
				ranges.add(am.ik.wasm.WasmTreeShaker.DroppableDataRange.readBy(segmentIndex, span.start() - dataBase,
						span.end() - dataBase, span.printed() ? printer : new int[0], false));
			}
			Set<StringEntry> cited = Set.copyOf(printed);
			List<StringEntry> names = new ArrayList<>(this.funNameClaimable);
			names.sort(java.util.Comparator.comparingInt(StringEntry::offset));
			for (StringEntry e : names) {
				int start = e.offset() - dataBase;
				am.ik.wasm.WasmTreeShaker.DroppableDataRange range = am.ik.wasm.WasmTreeShaker.DroppableDataRange
					.readBy(segmentIndex, start, start + e.length(), cited.contains(e) ? printer : new int[0], true);
				ranges.add(range);
				addInternByte(ranges, range, e, internBase - dataBase);
			}
			Map<LayoutRecord, am.ik.wasm.WasmTreeShaker.DroppableDataRange> records = new java.util.IdentityHashMap<>();
			for (LayoutRecord record : this.layoutRecords.values()) {
				am.ik.wasm.WasmTreeShaker.DroppableDataRange range = new am.ik.wasm.WasmTreeShaker.DroppableDataRange(
						segmentIndex, record.from() - dataBase, record.end() - dataBase, record.address() - dataBase,
						record.end() - dataBase);
				ranges.add(range);
				records.put(record, range);
			}
			List<StringEntry> texts = new ArrayList<>(this.layoutTexts.keySet());
			texts.sort(java.util.Comparator.comparingInt(StringEntry::offset));
			for (StringEntry e : texts) {
				int start = e.offset() - dataBase;
				am.ik.wasm.WasmTreeShaker.DroppableDataRange range = am.ik.wasm.WasmTreeShaker.DroppableDataRange
					.namedBy(segmentIndex, start, start + e.length(),
							java.util.Objects.requireNonNull(this.layoutTexts.get(e))
								.stream()
								.map(records::get)
								.toList());
				ranges.add(range);
				addInternByte(ranges, range, e, internBase - dataBase);
			}
			return ranges;
		}

		// The byte the intern table holds for a string that may be cut, as a range that
		// follows the string's.
		private void addInternByte(List<am.ik.wasm.WasmTreeShaker.DroppableDataRange> ranges,
				am.ik.wasm.WasmTreeShaker.DroppableDataRange string, StringEntry entry, int table) {
			Integer at = this.internLengthBytes.get(entry.offset());
			if (at != null) {
				ranges.add(string.followedBy(table + at, table + at + 1));
			}
		}

		/** Where the intern table holds the length of a string it names by it alone. */
		private final Map<Integer, Integer> internLengthBytes = new HashMap<>();

		/**
		 * Builds the compile-time intern table, which the runtime {@code _intern} hashes
		 * on its first call to map a freshly-parsed symbol's bytes to the canonical
		 * string-table offset that the eval runtime compares against: the interned
		 * strings in the order they lie in, each named by where the one before it ended.
		 * <ul>
		 * <li>a byte from 1 to under {@link WasmReadRuntimeBuilder#INTERN_TAIL}: a string
		 * of that many bytes from that end on, the next end its own;</li>
		 * <li>{@link WasmReadRuntimeBuilder#INTERN_TAIL} and a byte: the last so many
		 * bytes up to that end, a view into the string before it ({@link #addTailOf}),
		 * which leaves the end where it was;</li>
		 * <li>{@link WasmReadRuntimeBuilder#INTERN_PLACED}, the address and the length, a
		 * word each: any other string -- the first, one behind bytes that are no string
		 * of the table, one too long for a byte, an empty one, one whose first byte is
		 * zero --, the next end its own.</li>
		 * </ul>
		 * A zero byte is what the tree shaker leaves of the first kind's where it cut the
		 * string ({@link #shakeableRanges}): the strings after it are found from the
		 * first byte that is not zero, which is why that kind's first byte is none. So no
		 * entry holds a string's address but the placed ones, and the table is a quarter
		 * of a row an entry.
		 * @param entries the interned string entries, by offset
		 * @return the blob
		 */
		byte[] internTable(List<StringEntry> entries) {
			byte[] bytes = this.data.toByteArray();
			ByteArrayOutputStream blob = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
			int end = 0;
			for (StringEntry e : entries) {
				if (e.offset() == end && e.length() > 0 && e.length() < WasmReadRuntimeBuilder.INTERN_TAIL
						&& bytes[e.offset() - this.base] != 0) {
					this.internLengthBytes.put(e.offset(), blob.size());
					blob.write(e.length());
					end += e.length();
				}
				else if (e.offset() + e.length() == end && e.length() > 0 && e.length() < 256) {
					blob.write(WasmReadRuntimeBuilder.INTERN_TAIL);
					blob.write(e.length());
				}
				else {
					blob.write(WasmReadRuntimeBuilder.INTERN_PLACED);
					writeLittleEndian32(blob, e.offset());
					writeLittleEndian32(blob, e.length());
					end = e.offset() + e.length();
				}
			}
			return blob.toByteArray();
		}

		private static int[] readerIndices(List<Integer> readers, int importShift) {
			int[] out = new int[readers.size()];
			for (int i = 0; i < out.length; i++) {
				out[i] = readers.get(i) + importShift;
			}
			return out;
		}

		/**
		 * Appends a raw byte blob to the data segment (4-byte aligned) and returns its
		 * absolute memory offset. Used to place the eval function-name registry after the
		 * string data within the single active data segment.
		 * @param blob the bytes to append
		 * @return the absolute offset where the blob was placed
		 */
		int appendBlob(byte[] blob) {
			while (this.nextOffset % 4 != 0) {
				this.data.write(0);
				this.nextOffset++;
			}
			int offset = this.nextOffset;
			this.data.write(blob, 0, blob.length);
			this.nextOffset += blob.length;
			return offset;
		}

		/**
		 * Counts a dispatch over keys, whose arms' constants
		 * {@code am.ik.wasm.WasmKeyedConstants} may write behind the static data.
		 * @param labels its table's labels
		 */
		void addKeyedDispatch(int labels) {
			this.keyedLabels += labels;
		}

		/**
		 * The bytes those constants may take: an entry a label, up to
		 * {@link #KEYED_CONSTANTS_ROOM}.
		 * @return the bytes to leave free behind the static data
		 */
		int keyedConstantsBytes() {
			return Math.min(this.keyedLabels * am.ik.wasm.WasmKeyedConstants.ENTRY_BYTES, KEYED_CONSTANTS_ROOM);
		}

		/**
		 * {@link #appendBlob} for a blob whose ONLY reader is a function body's own
		 * {@code i32.const} -- a baked packed integer-vector literal
		 * ({@code WasmQuoteCompiler.compileIntVectorLiteral}). The bytes join the
		 * {@link #shakeableRanges} candidates on exactly the terms an
		 * {@link #addBodyString} entry does: the shaker keeps the range when a surviving
		 * body still holds a constant inside it, and cuts it when the last reader died.
		 * Unlike a string a blob is never deduplicated, so one append is one range.
		 * @param blob the bytes to place
		 * @return the absolute offset where the blob was placed
		 */
		int appendShakeableBlob(byte[] blob) {
			int offset = appendBlob(blob);
			this.shakeableBlobs.add(new ShakeableBlob(offset, blob.length, null));
			return offset;
		}

		/**
		 * {@link #appendShakeableBlob} for bytes several bodies read at one place: placed
		 * where the first of them asks, by the object they are the bytes of.
		 * @param owner the object the bytes are of, by identity
		 * @param blob the bytes, made where they are placed
		 * @return the absolute offset where the blob was placed
		 */
		int appendShakeableBlobOnce(Object owner, java.util.function.Supplier<byte[]> blob) {
			Integer placed = this.blobsPlaced.get(owner);
			if (placed == null) {
				placed = appendShakeableBlob(blob.get());
				this.blobsPlaced.put(owner, placed);
			}
			return placed;
		}

		/**
		 * {@link #appendShakeableBlob} for a blob whose readers are runtime functions the
		 * compiler builds itself, each registered through {@link #readBlob} as its body
		 * is built: the range is kept exactly while one of them survives the shake, and
		 * cut when none was registered. Observation cannot decide such a blob -- its
		 * readers cite the BASE word and derive interior offsets arithmetically, and
		 * probing that one word let any unrelated live constant equal to it (a user
		 * integer literal) pin the whole blob, at an address that moves with every string
		 * placed in front of it. The {@code appendBlob} alignment padding BEFORE the blob
		 * joins the cut range: padding that exists only because this blob needed it must
		 * not survive as a zero segment when the blob is cut.
		 * @param blob the bytes to place
		 * @return the absolute offset where the blob was placed
		 */
		int appendReaderOwnedBlob(byte[] blob) {
			int beforePadding = this.nextOffset;
			int offset = appendBlob(blob);
			addReaderOwned(offset,
					new ShakeableBlob(beforePadding, offset - beforePadding + blob.length, new ArrayList<>()));
			return offset;
		}

		/**
		 * {@link #appendBlob} WITHOUT the 4-byte alignment. The table of the names
		 * function values print as is its user: its readers load it with plain
		 * {@code i32.load}s, and wasm linear memory defines an access at ANY address, so
		 * the alignment bought nothing while making the padding depend on the phase of
		 * the packed literals placed before it -- one more u16 element in a quoted vector
		 * then cost 4 module bytes instead of its own 2.
		 * @param blob the bytes to place at the next offset
		 */
		void appendUnaligned(byte[] blob) {
			this.data.write(blob, 0, blob.length);
			this.nextOffset += blob.length;
		}

		private void addReaderOwned(int base, ShakeableBlob blob) {
			this.shakeableBlobs.add(blob);
			this.readerOwnedBlobs.put(base, blob);
		}

		/**
		 * Registers a function whose body reads the reader-owned blob at {@code base}.
		 * Every body handed the base must be registered, or the shaker cuts bytes it
		 * still reads. {@code shakeCore} pins each reader against the inliner, since a
		 * moved body would leave the range decided by a function the shake then kills.
		 * @param base the blob's address, as {@link #appendReaderOwnedBlob} returned it
		 * @param funcIndex the reader's function index, without the host-import shift
		 * @return {@code base}, for handing on to the body builder
		 */
		int readBlob(int base, int funcIndex) {
			ShakeableBlob blob = this.readerOwnedBlobs.get(base);
			List<Integer> readers = blob == null ? null : blob.readers();
			if (readers == null) {
				throw new IllegalStateException("no reader-owned blob at " + base);
			}
			readers.add(funcIndex);
			return base;
		}

		/**
		 * The absolute address the next appended byte takes.
		 * @return that address
		 */
		int nextOffset() {
			return this.nextOffset;
		}

		/**
		 * {@link #appendBlob} of zeros whose bytes are written later by {@link #patch}:
		 * for a blob whose address must be known before the offsets it holds are.
		 * @param length the blob's byte count
		 * @return the absolute offset where the blob was placed
		 */
		int reserveBlob(int length) {
			return appendBlob(new byte[length]);
		}

		/**
		 * Writes bytes into a blob {@link #reserveBlob} placed.
		 * @param offset the absolute address of the first byte
		 * @param bytes the bytes
		 */
		void patch(int offset, byte[] bytes) {
			this.patches.put(offset, bytes);
		}

		byte[] toByteArray() {
			byte[] out = this.data.toByteArray();
			for (Map.Entry<Integer, byte[]> patch : this.patches.entrySet()) {
				byte[] bytes = patch.getValue();
				System.arraycopy(bytes, 0, out, patch.getKey() - this.base, bytes.length);
			}
			return out;
		}

		/**
		 * Returns a snapshot of all interned string entries. Used to build the
		 * compile-time intern table hashed by the runtime {@code _intern} so that symbols
		 * parsed by {@code read} resolve to the canonical offset the eval runtime
		 * compares against.
		 * @return the interned entries
		 */
		java.util.Collection<StringEntry> entries() {
			return new java.util.ArrayList<>(this.cache.values());
		}

		/**
		 * The entries of the strings that start with a double quote: the framed string
		 * values.
		 * @return those entries
		 */
		java.util.Collection<StringEntry> framedEntries() {
			java.util.List<StringEntry> out = new java.util.ArrayList<>();
			for (Map.Entry<String, StringEntry> e : this.cache.entrySet()) {
				if (e.getKey().startsWith("\"")) {
					out.add(e.getValue());
				}
			}
			return out;
		}

		record StringEntry(int offset, int length) {
		}

		/**
		 * One shakeable blob: its first cut byte (leading alignment padding included),
		 * its cut length, and -- for a reader-owned blob -- the function indices
		 * registered as reading it; null for a blob decided by observation of its own
		 * bytes.
		 */
		private record ShakeableBlob(int start, int length, @Nullable List<Integer> readers) {
		}

		/**
		 * An instance layout's record: where its bytes start (the padding ahead of it
		 * included), its address, the address behind it, and the texts it names.
		 */
		private record LayoutRecord(int from, int address, int end, List<StringEntry> texts) {
		}

	}

}
