package am.ik.wasm;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import am.ik.wasm.WasmSections.ElementSegment;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The room an instance of a module has left for functions named by reference. The pooling
 * allocator {@code wasmtime serve} runs on gives an instance 1 MiB by default, whatever
 * the module's bytes, and refuses a module that needs more. wasmtime 51 counts 32 bytes a
 * function the module imports or names by anything but a call (a {@code ref.func}, a
 * table's slot, an export, a global's initializer) and 16 a global; of a Spring Boot
 * component it refused, 789,952 bytes for 24,686 functions, 335,808 for 20,988 globals
 * and 2,896 for the rest.
 */
final class WasmInstanceRoom {

	/** What the allocator gives an instance. */
	private static final int INSTANCE_BYTES = 1 << 20;

	/**
	 * What an instance takes beside its functions and globals, with room to spare for the
	 * globals {@link WasmSharedConstants#settle} makes behind the passes that ask.
	 */
	private static final int REST_BYTES = 8192;

	private static final int FUNCTION_BYTES = 32;

	private static final int GLOBAL_BYTES = 16;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	private WasmInstanceRoom() {
	}

	/**
	 * How many functions more a module can name by reference.
	 * @param globals the globals it defines
	 * @param referenced the functions it imports or names by reference
	 * @return the functions left, negative where it is past the room already
	 */
	static int left(int globals, int referenced) {
		return (INSTANCE_BYTES - REST_BYTES - GLOBAL_BYTES * globals) / FUNCTION_BYTES - referenced;
	}

	/**
	 * The globals a module defines.
	 * @param sections the module's sections
	 * @return their count
	 */
	static int globals(List<Section> sections) {
		@Nullable Section globals = WasmSections.find(sections, SEC_GLOBAL);
		return globals == null ? 0 : WasmSections.readU(globals.payload(), new int[] { 0 });
	}

	/**
	 * The functions a finished module imports or names by anything but a call.
	 * @param sections the module's sections
	 * @return their indices
	 */
	static BitSet referenced(List<Section> sections) {
		BitSet referenced = new BitSet();
		@Nullable Section imports = WasmSections.find(sections, SEC_IMPORT);
		if (imports != null) {
			referenced.set(0,
					(int) WasmSections.parseImports(imports.payload())
						.stream()
						.filter(e -> e.kind() == WasmSections.KIND_FUNC)
						.count());
		}
		Arrays.stream(WasmSections.exportedFunctions(WasmSections.find(sections, SEC_EXPORT))).forEach(referenced::set);
		@Nullable Section elements = WasmSections.find(sections, SEC_ELEMENT);
		@Nullable List<ElementSegment> segments = elements == null ? null : WasmSections.parseElements(elements.payload());
		if (segments != null) {
			segments.forEach(segment -> Arrays.stream(segment.funcs()).forEach(referenced::set));
		}
		@Nullable Section globals = WasmSections.find(sections, SEC_GLOBAL);
		if (globals != null) {
			WasmSections.scanGlobalSection(globals.payload())
				.stream()
				.filter(r -> r.kind() == RefKind.FUNC)
				.forEach(r -> referenced.set(r.index()));
		}
		@Nullable Section code = WasmSections.find(sections, SEC_CODE);
		for (byte[] entry : code == null ? List.<byte[]>of() : WasmSections.parseCodeEntries(code.payload())) {
			for (Ref r : WasmSections.scanFinishedBody(entry)) {
				if (r.kind() == RefKind.FUNC) {
					int op = entry[r.start() - 1] & 0xff;
					if (op != Instruction.CALL && op != Instruction.RETURN_CALL) {
						referenced.set(r.index());
					}
				}
			}
		}
		return referenced;
	}

}
