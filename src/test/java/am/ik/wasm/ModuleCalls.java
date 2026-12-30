package am.ik.wasm;

import java.util.Objects;

import am.ik.wasm.WasmSections.CallSite;

/**
 * The calls of one function in a core module, read instruction by instruction: the bytes
 * of a {@code call} also stand across two neighbours of other kinds.
 */
public final class ModuleCalls {

	private static final int SEC_CODE = 10;

	private ModuleCalls() {
	}

	/**
	 * How often the module's bodies name a function.
	 * @param module a core module
	 * @param function a function index
	 * @return the {@code call} and {@code ref.func} sites that name it
	 */
	public static int of(byte[] module, int function) {
		int calls = 0;
		byte[] code = Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), SEC_CODE)).payload();
		for (byte[] entry : WasmSections.parseCodeEntries(code)) {
			for (CallSite site : WasmSections.scanCallSites(entry)) {
				calls += site.target() == function ? 1 : 0;
			}
		}
		return calls;
	}

}
