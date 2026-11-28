package p;

import java.io.IOException;
import java.nio.file.*;
import java.util.stream.Stream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.*;
import org.junit.jupiter.api.io.*;
import org.junit.jupiter.params.*;
import org.junit.jupiter.params.provider.*;
import org.junit.jupiter.params.support.*;

class Provider implements ArgumentsProvider {
	@Override
	public Stream<? extends Arguments> provideArguments(ParameterDeclarations ps, ExtensionContext c) {
		System.out.println("  " + c.getUniqueId() + " tags=" + c.getTags() + " parentTags=" + c.getParent().get().getTags());
		return Stream.empty();
	}
}

class Failing implements TempDirFactory {
	@Override
	public Path createTempDirectory(AnnotatedElementContext e, ExtensionContext c) throws IOException {
		throw new IOException("no directory");
	}
}

@Tag("c")
class EncodedTest {
	static class In$ner {
	}

	enum E { A }

	@ParameterizedTest
	@Tag("m")
	@ArgumentsSource(Provider.class)
	void a01(int[] a, In$ner b, E e, java.util.List<String> l, String[][] s) {
	}

	@Nested
	@Tag("n")
	class Fields {
		@TempDir(factory = Failing.class)
		Path dir;

		@Test
		void f01() {
			System.out.println("  f01 ran");
		}
	}
}
