package am.ik.wasm;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A pass leaves a body the code model does not read as it is and hides nothing else.
 * Every test has assertions on, so whichever compiles the body a pass fails on fails with
 * it.
 */
class WasmBodyRefusalTest {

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

}
