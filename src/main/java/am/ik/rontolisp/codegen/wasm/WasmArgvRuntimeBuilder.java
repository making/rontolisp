package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;

/**
 * Builds the {@code _argv} runtime helper for WASM Preview 1: {@code () -> (ref null eq)}
 * -- the program's argument vector as a Lisp list of strings, argv0 first (WASI's own
 * {@code args[0]}, which is what the host put on the command line). It conses the strings
 * {@code args_sizes_get} / {@code args_get} hand over, as the listing arm of
 * {@code _getenv} does the environment's ({@link WasmHostStrings}).
 *
 * <p>
 * The two WASI functions are APPENDED USER IMPORTS
 * ({@code am.ik.wasm.WasmImportInjector}), not fixed slots: the body calls them through
 * {@code WasmImportCompiler.PLACEHOLDER_FUNC_BASE + ordinal} the way
 * {@code --host-random}'s entropy import does, so the twelve index-pinned preview1 slots
 * -- and with them every existing module's bytes and the {@code --component} adapter's
 * export list -- are untouched. A program that never reads its command line imports
 * nothing new, and {@code --optimize} shakes the pair away with the helper.
 *
 * <p>
 * Under {@code --component} this helper is never called: {@code %host-argv} is the
 * spliced {@code environment.lisp} defun over wit-imported {@code wasi:cli/environment}'s
 * {@code get-arguments} there, the sibling of the {@code get-environment} binding beside
 * it.
 */
final class WasmArgvRuntimeBuilder {

	private static final int PTRS = 0;

	private static final int END = 1;

	private static final int AT = 2;

	private static final int NUL = 3;

	private static final int ACC = 4; // the list built so far

	private WasmArgvRuntimeBuilder() {
	}

	/**
	 * The helper's body.
	 * @param argsSizesGetFunc the function index to call for {@code args_sizes_get}
	 * (placeholder-encoded)
	 * @param argsGetFunc the function index to call for {@code args_get}
	 * (placeholder-encoded)
	 * @param identityHash whether the module's conses carry the identity-hash slot
	 * @return the encoded function body
	 */
	static byte[] build(int argsSizesGetFunc, int argsGetFunc, boolean identityHash) {
		final ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		final WasmWriter w = new WasmWriter(body);

		// 4 i32 locals (0..3) + one (ref null eq) accumulator (4).
		w.write(2);
		w.writeUnsignedLeb128(4);
		w.write(Type.I32);
		w.writeUnsignedLeb128(1);
		w.writeRefType(true, Type.EQ.code());

		WasmHostStrings.emitFetch(w, argsSizesGetFunc, argsGetFunc, PTRS, END, AT);
		WasmHostStrings.emitList(w, PTRS, END, AT, NUL, ACC, identityHash);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(ACC);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	/**
	 * The body emitted when the program never reads its command line: the helper's index
	 * is fixed, so it must exist, but it imports nothing and answers nil.
	 * @return the encoded stub body
	 */
	static byte[] buildStub() {
		final ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		final WasmWriter w = new WasmWriter(body);
		w.write(0); // no locals
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ.code());
		w.write(Instruction.END);
		return body.toByteArray();
	}

}
