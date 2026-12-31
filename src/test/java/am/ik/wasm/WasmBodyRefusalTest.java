package am.ik.wasm;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import am.ik.wasm.WasmBodyCases.Case;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A pass leaves a body the code model does not read as it is and hides nothing else.
 * Every test but the assertions-off one has assertions on, so whichever compiles the body
 * a pass fails on fails with it; the one without loads its own copy of the class with no
 * assertions.
 */
class WasmBodyRefusalTest {

	private static final List<Case> CASES = List.of(Case.stays("answers whether the number is five",
			"local.get 0; ref.i31", "local.get 1; i64.const 5; i64.eq", 1));

	@Test
	void onlyARefusalLeavesABodyAsItIsWhereAssertionsAreOn() {
		assertThat(WasmBodyRefusal.attempt("kept", () -> "made")).isEqualTo("made");
		assertThat(WasmBodyRefusal.attempt("kept", () -> {
			throw new WasmBodyRefusal("an instruction the model does not read");
		})).isEqualTo("kept");
		RuntimeException defect = new IndexOutOfBoundsException();
		assertThatThrownBy(() -> WasmBodyRefusal.attempt("kept", () -> {
			throw defect;
		})).isInstanceOf(AssertionError.class).hasCause(defect);
	}

	@Test
	void aPassThatThrowsFailsWhereAssertionsAreOn() {
		RuntimeException defect = new IndexOutOfBoundsException("a pass's defect");
		assertThatThrownBy(() -> WasmBodyRefusal.pass(new byte[0], m -> {
			throw defect;
		})).isInstanceOf(AssertionError.class).hasCause(defect);
	}

	@Test
	void aPassThatThrowsLeavesTheModuleItWasGivenWhereAssertionsAreOff(@TempDir Path dir) throws Exception {
		byte[] module = WasmBodyCases.module(CASES, false);
		Class<?> refusal = new NoAssertions().loadClass(WasmBodyRefusal.class.getName());
		Method pass = refusal.getMethod("pass", byte[].class, UnaryOperator.class);
		Object kept = pass.invoke(null, module, (UnaryOperator<byte[]>) m -> {
			throw new IndexOutOfBoundsException("a pass's defect");
		});

		assertThat(kept).isSameAs(module);
		WasmBodyCases.check(dir, CASES, module, (byte[]) kept);
	}

	@Test
	void noPassCatchesWhatItsOwnDefectThrows() throws IOException {
		Pattern broad = Pattern.compile("catch \\([^)]*\\b(Runtime|IllegalState)?Exception\\b");
		List<String> catching;
		try (Stream<Path> files = Files.list(Path.of("src", "main", "java", "am", "ik", "wasm"))) {
			catching = files.filter(file -> broad.matcher(read(file)).find())
				.map(file -> file.getFileName().toString())
				.toList();
		}

		assertThat(catching).containsExactly("WasmBodyRefusal.java");
	}

	private static String read(Path file) {
		try {
			return Files.readString(file);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** Loads a copy of {@link WasmBodyRefusal} whose assertions the JVM leaves off. */
	private static final class NoAssertions extends ClassLoader {

		NoAssertions() {
			super(WasmBodyRefusalTest.class.getClassLoader());
			clearAssertionStatus();
		}

		@Override
		public Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
			if (name.equals(WasmBodyRefusal.class.getName())) {
				Class<?> loaded = findLoadedClass(name);
				if (loaded == null) {
					byte[] bytes = read(getResourceAsStream(name.replace('.', '/') + ".class"));
					loaded = defineClass(name, bytes, 0, bytes.length);
				}
				return loaded;
			}
			return super.loadClass(name, resolve);
		}

		private static byte[] read(@Nullable InputStream in) throws ClassNotFoundException {
			if (in == null) {
				throw new ClassNotFoundException(WasmBodyRefusal.class.getName());
			}
			try (InputStream stream = in) {
				return stream.readAllBytes();
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}

	}

}
