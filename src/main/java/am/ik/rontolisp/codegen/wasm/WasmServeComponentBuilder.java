package am.ik.rontolisp.codegen.wasm;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.wasm.ComponentImportBlock;
import am.ik.wasm.ComponentWriter;
import am.ik.wasm.WasmImports;

/**
 * Assembles the serve-variant WASI component for {@code rontolisp:http-handler} on
 * <strong>wasi:http@0.3.0</strong>. The HTTP glue is Lisp -- {@code http.lisp} (spliced
 * by {@code eval/HttpLibrary}) over a wit-imported {@code wasi:http@0.3.0} surface -- so
 * there is no hand-written serve adapter. The core module (compiled in serve mode)
 * exports http.lisp's {@code %serve-handle} as {@code handle}; {@link #build} lifts it as
 * a <strong>callback async</strong> export of {@code wasi:http/handler@0.3.0}
 * ({@code handle: async func(request) -> result<response, error-code>}) against the
 * core's REAL callback {@code async_cb}: a pending handler returns the packed
 * {@code WAIT | (set << 4)} code and the host delivers the task's events through the
 * callback, while the result is delivered mid-task through the {@code task-return}
 * built-in http.lisp binds (0.3's replacement for 0.2's {@code response-outparam.set}).
 *
 * <p>
 * ONE shape serves plain serve AND serve+fetch: the import block
 * ({@code import-block-http-server.bin}) declares the 0.3 {@code service} world's
 * interfaces, {@code client} among them, and a component imports of them what its core
 * module reaches ({@link WasmComponentBuilder#fixedSurface}), so a handler that never
 * fetches imports no {@code client}.
 *
 * <p>
 * The preview1 bridge ({@code adapter-http-server-p1.wasm}: random / clocks /
 * stdout-stderr over the 0.3 service-world interfaces and the stream/future built-ins)
 * satisfies the core's {@code wasi_snapshot_preview1} imports and is instantiated before
 * the core: the counterpart of the base variant's adapter, wired by the same
 * {@link WasmComponentBuilder#wireFixed}. The fixed block-declared interfaces http.lisp /
 * wait.lisp bind are lowered FROM the block
 * ({@link WasmComponentBuilder#lowerFixedFromBlock}); anything else in the import list is
 * a genuine {@code rontolisp:wit-import} (e.g. {@code wasi:keyvalue}) and rides
 * {@link WasmComponentBuilder#appendUserImports}. Run under {@code wasmtime
 * serve} -- the handle export is a CALLBACK async lift over the {@code $sched} built-ins
 * this builder synthesizes (context slot 0, the u64 doorbell stream, a waitable-set
 * new/join pair), and every stream/future built-in is the asynchronous variant, all base
 * component-model-async.
 */
final class WasmServeComponentBuilder {

	private static final String RES = "component/";

	/** The memory pages the preview1 bridge imports. */
	private static final int BRIDGE_MEMORY_PAGES = 16;

	/**
	 * The service world, and the preview1 bridge over it: the bridge implements the
	 * core's {@code wasi_snapshot_preview1} imports (random_get / clock_time_get /
	 * fd_write to stdout-stderr; graceful stubs for the rest) over wasi:random /
	 * wasi:clocks / wasi:cli plus the stream/future built-ins.
	 */
	private static final WasmComponentBuilder.Variant SERVICE = new WasmComponentBuilder.Variant(
			ComponentImportBlock.parse(resource("import-block-http-server.bin")),
			resource("adapter-http-server-p1.wasm"), false, WasmComponentBuilder.T_HANDLE_FUNC);

	// The interfaces http.lisp / wait.lisp bind that ARE part of the component's fixed
	// WASI surface (declared by the import block), lowered FROM the block rather than
	// as user imports.
	private static final Set<String> SERVE_FIXED_IFACES = Set.of("wasi:http/types@0.3.0", "wasi:http/client@0.3.0",
			"wasi:clocks/monotonic-clock@0.3.0");

	private WasmServeComponentBuilder() {
	}

	/**
	 * Assemble the serve component, importing the given interfaces alongside the fixed
	 * wasi:http surface.
	 * @param coreModule the rontolisp core module compiled in serve mode
	 * @param imports the interface imports -- http.lisp's fixed wasi:http (lowered from
	 * the block) plus any genuine {@code rontolisp:wit-import} (e.g. wasi:keyvalue, wired
	 * by {@code appendUserImports}). Empty for none.
	 * @param shake whether to narrow the fixed surface to what the core module reaches
	 * @return the wasi:http@0.3.0 handler component binary
	 */
	static byte[] build(byte[] coreModule, List<WasmComponentImportCompiler.Import> imports, boolean shake) {
		final List<WasmComponentImportCompiler.Import> serveFixed = boundFromBlock(coreModule, imports);
		final List<WasmComponentImportCompiler.Import> userImports = WasmComponentBuilder.importedBy(coreModule,
				additionalImports(imports));
		final int userIfaces = userImports.size();
		final WasmComponentBuilder.FixedSurface surface = surface(coreModule, serveFixed, shake);
		final int blockInstances = surface.block().instanceOf().size();
		final ComponentWriter c = new ComponentWriter();
		// The handler function IS the core's `handle` wasm-export (http.lisp), lifted
		// directly.
		final WasmComponentBuilder.Wired wired = WasmComponentBuilder.wireFixed(c, surface,
				WasmComponentBuilder.memModuleFor(BRIDGE_MEMORY_PAGES, coreModule,
						WasmComponentBuilder.answersStageMemory(serveFixed)
								|| WasmComponentBuilder.answersStageMemory(userImports)),
				coreModule, true);
		// The fixed block-declared interfaces http.lisp / wait.lisp bind, one synthesized
		// core instance per interface: appendUserImports MINUS the instance-type /
		// importInstance emission, because the block already declared these interfaces.
		final WasmComponentBuilder.AnswerRealloc answers = new WasmComponentBuilder.AnswerRealloc();
		final WasmComponentBuilder.FixedIo io = WasmComponentBuilder.lowerFixedFromBlock(c, serveFixed, wired, answers);
		// Additional user imports (rontolisp:wit-import): component types / import
		// instances / component funcs / core funcs / core instances continue right after
		// the fixed serve surface. Emits nothing when there are none.
		final WasmComponentBuilder.Appended user = WasmComponentBuilder.appendUserImports(c, userImports, io.nextType(),
				blockInstances, io.nextComponentFunc(), io.nextCoreFunc(), answers);
		// --- the $sched core instance: the callback-task built-ins the core imports (the
		// context slot, the u64 doorbell stream, and its own waitable-set new/join where
		// no interface's serve), grouped into one synthesized core instance. ---
		int coreFunc = io.nextCoreFunc() + user.coreFuncs();
		final Set<String> imported = WasmImports.functionFields(coreModule, WasmComponentImportCompiler.SCHED_MODULE);
		final List<String> schedFields = WasmComponentImportCompiler.SCHED_FIELDS.stream()
			.filter(imported::contains)
			.toList();
		final int tDoorbell = io.nextType() + user.types();
		final List<byte[]> schedCanons = new ArrayList<>();
		final List<Integer> schedIndices = new ArrayList<>();
		for (String field : schedFields) {
			schedCanons.add(schedCanon(field, tDoorbell));
			schedIndices.add(coreFunc++);
		}
		c.rawSection(ComponentWriter.SEC_TYPE,
				ComponentWriter.vec(List.of(ComponentWriter.definedStream(ComponentWriter.VT_U64))));
		c.rawSection(ComponentWriter.SEC_CANON, ComponentWriter.vec(schedCanons));
		c.rawSection(ComponentWriter.SEC_CORE_INSTANCE,
				ComponentWriter.vec(List.of(ComponentWriter.coreInstanceFromFuncs(schedFields, schedIndices))));
		final int schedInst = io.nextCoreInstance() + userIfaces;
		// Instantiate the rontolisp core: mem = 0, wasi_snapshot_preview1 = the bridge
		// (instance 2), then one argument per fixed serve interface, then each user
		// interface's canon-lowered core instance, then $sched. The core exports handle
		// and its real callback async_cb.
		final List<String> coreNames = new ArrayList<>(List.of("mem", "wasi_snapshot_preview1"));
		final List<Integer> coreInstances = new ArrayList<>(List.of(0, 2));
		io.coreInstanceOf().forEach((ifaceId, instance) -> {
			coreNames.add(ifaceId);
			coreInstances.add(instance);
		});
		coreNames.add(WasmComponentImportCompiler.SCHED_MODULE);
		coreInstances.add(schedInst);
		c.rawSection(ComponentWriter.SEC_CORE_INSTANCE, ComponentWriter.vec(List.of(WasmComponentBuilder
			.rontolispInstantiate(2, coreNames, coreInstances, userImports, io.nextCoreInstance()))));
		final int coreInst = schedInst + 1;
		// --- the handler export ---
		// Alias the core's `handle` wasm-export plus its REAL callback (async_cb, the
		// _async_cb runtime function), and lift handle with the CALLBACK async ABI
		// (base component-model-async; no stackful-lift feature): the core signature
		// is [i32 request] -> [i32 code], the result arrives via task.return, and a
		// pending handler returns WAIT | (set << 4) -- the host then delivers each of
		// the task's events through the callback instead of the task blocking inside
		// the export call.
		c.rawSection(ComponentWriter.SEC_ALIAS,
				ComponentWriter.vec(List.of(ComponentWriter.aliasCoreFunc(coreInst, "handle"),
						ComponentWriter.aliasCoreFunc(coreInst, "async_cb"))));
		c.rawSection(ComponentWriter.SEC_CANON,
				ComponentWriter.vec(List.of(ComponentWriter.canonLiftMemoryUtf8AsyncCallback(coreFunc,
						Objects.requireNonNull(wired.types().get(WasmComponentBuilder.T_HANDLE_FUNC)), 0,
						coreFunc + 1))));
		c.rawSection(ComponentWriter.SEC_INSTANCE, ComponentWriter.vec(List
			.of(ComponentWriter.componentInstanceFromFunc("handle", io.nextComponentFunc() + user.componentFuncs()))));
		c.rawSection(ComponentWriter.SEC_EXPORT, ComponentWriter
			.vec(List.of(ComponentWriter.exportInstance("wasi:http/handler@0.3.0", blockInstances + userIfaces))));
		return c.toByteArray();
	}

	private static byte[] schedCanon(String field, int doorbell) {
		return switch (field) {
			case WasmComponentImportCompiler.FIELD_CONTEXT_GET_0 -> ComponentWriter.canonContextGet(0);
			case WasmComponentImportCompiler.FIELD_CONTEXT_SET_0 -> ComponentWriter.canonContextSet(0);
			case WasmComponentImportCompiler.FIELD_DOORBELL_NEW -> ComponentWriter.canonStreamNew(doorbell);
			case WasmComponentImportCompiler.FIELD_DOORBELL_READ -> ComponentWriter.canonStreamReadAsync(doorbell, 0);
			case WasmComponentImportCompiler.FIELD_DOORBELL_WRITE -> ComponentWriter.canonStreamWriteAsync(doorbell, 0);
			default -> WasmComponentBuilder.waitableCanon(WasmComponentImportCompiler.waitableOf(field));
		};
	}

	/**
	 * The members the serve component's import block declares, by interface: what
	 * {@code --emit-wit} prints of the fixed surface.
	 * @param coreModule the rontolisp core module compiled in serve mode
	 * @param imports the full import list
	 * @param shake whether the fixed surface is narrowed to what the core module reaches
	 * @return the interface ids mapped to the names their instance types export
	 */
	static Map<String, LinkedHashSet<String>> wasiMembers(byte[] coreModule,
			List<WasmComponentImportCompiler.Import> imports, boolean shake) {
		return surface(coreModule, boundFromBlock(coreModule, imports), shake).block().members();
	}

	private static WasmComponentBuilder.FixedSurface surface(byte[] coreModule,
			List<WasmComponentImportCompiler.Import> serveFixed, boolean shake) {
		return WasmComponentBuilder.fixedSurface(SERVICE, coreModule, serveFixed,
				new WasmComponentBuilder.Narrowing(shake, true, true));
	}

	// What the core module imports of the interfaces the block declares. The
	// monotonic-clock binding (wait.lisp) may only bind what the block declares, as the
	// block declares it; the http.lisp surface carries no such check (it owns the block).
	private static List<WasmComponentImportCompiler.Import> boundFromBlock(byte[] coreModule,
			List<WasmComponentImportCompiler.Import> imports) {
		final List<WasmComponentImportCompiler.Import> serveFixed = new ArrayList<>();
		for (WasmComponentImportCompiler.Import imported : imports) {
			if (!SERVE_FIXED_IFACES.contains(imported.ifaceId())) {
				continue;
			}
			if (!imported.ifaceId().startsWith("wasi:http/")) {
				WasiSurfaceBindings.check(imported, WitEmitter.VARIANT_HTTP_SERVER);
			}
			serveFixed.add(imported);
		}
		return WasmComponentBuilder.importedBy(coreModule, serveFixed);
	}

	/**
	 * The imports that are NOT part of the fixed wasi:http surface -- the genuine
	 * additional {@code rontolisp:wit-import} interfaces (e.g. wasi:keyvalue), which are
	 * the only ones a double-import collision check applies to, and the only ones the
	 * emitted WIT describes on top of the fixed surface.
	 * @param imports the full import list
	 * @return the additional user imports
	 */
	static List<WasmComponentImportCompiler.Import> additionalImports(
			List<WasmComponentImportCompiler.Import> imports) {
		final List<WasmComponentImportCompiler.Import> out = new ArrayList<>();
		for (WasmComponentImportCompiler.Import imported : imports) {
			if (!SERVE_FIXED_IFACES.contains(imported.ifaceId())) {
				out.add(imported);
			}
		}
		return out;
	}

	private static byte[] resource(String name) {
		try (InputStream in = WasmServeComponentBuilder.class.getResourceAsStream(RES + name)) {
			if (in == null) {
				throw new IllegalStateException("Missing component resource: " + RES + name);
			}
			return in.readAllBytes();
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Failed to read component resource: " + RES + name, ex);
		}
	}

}
