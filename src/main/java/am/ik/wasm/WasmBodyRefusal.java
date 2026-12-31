package am.ik.wasm;

import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

/**
 * The refusal of a function body that holds what {@link WasmCodeModel} and
 * {@link WasmSections} do not read: an instruction or a type outside the finite set the
 * rontolisp backends emit. A pass leaves such a body as it is: it reads one inside
 * {@link #attempt}, the one place that says what becomes of a throw. A pass of a whole
 * module is read there too, with the module it was given for what stands for one it
 * leaves as it was.
 */
public final class WasmBodyRefusal extends IllegalStateException {

	private static final long serialVersionUID = 1L;

	WasmBodyRefusal(String message) {
		super(message);
	}

	/**
	 * What a pass makes of a body or a module, or what stands for one it leaves as it is.
	 * <p>
	 * Anything thrown but a refusal is a defect of the pass. It ends the compile where
	 * assertions are on, which every test has. Where they are off the body or module
	 * stays as it is then too: a program compiles to a longer module rather than not at
	 * all.
	 * @param kept what stands for a body, or a module, left as it is
	 * @param work reads the body or module and answers what the pass makes of it
	 * @return the work's answer, or {@code kept}
	 */
	public static <T extends @Nullable Object> T attempt(T kept, Supplier<? extends T> work) {
		try {
			return work.get();
		}
		catch (RuntimeException ex) {
			assert ex instanceof WasmBodyRefusal : ex;
			return kept;
		}
	}

	/**
	 * What a pass makes of a module, or the module it was given where the pass throws a
	 * defect.
	 * @param module the module the pass is given
	 * @param work the pass, one module for another
	 * @return the pass's module, or {@code module}
	 */
	public static byte[] pass(byte[] module, java.util.function.UnaryOperator<byte[]> work) {
		return attempt(module, () -> work.apply(module));
	}

}
