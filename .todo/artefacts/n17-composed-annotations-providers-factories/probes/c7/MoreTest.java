package p;

import java.io.IOException;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.stream.Stream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.*;
import org.junit.jupiter.api.io.*;
import org.junit.jupiter.params.*;
import org.junit.jupiter.params.provider.*;
import org.junit.jupiter.params.support.*;

class Short {
	static void context(String who, ExtensionContext c) {
		System.out.println("  " + who + " displayName=" + c.getDisplayName() + " uniqueId=" + c.getUniqueId());
		System.out.println("  " + who + " instance=" + c.getTestInstance().map(i -> i.getClass().getName())
				+ " method=" + c.getTestMethod() + " enclosing=" + c.getEnclosingTestClasses());
		for (ExtensionContext p = c.getParent().orElse(null); p != null; p = p.getParent().orElse(null)) {
			System.out.println("  " + who + "   parent " + p.getDisplayName() + " " + p.getUniqueId() + " "
					+ p.getTestClass() + " " + p.getTestMethod() + " " + p.getElement() + " " + p.getTags()
					+ " " + p.getTestInstanceLifecycle() + " " + p.getTestInstance().isPresent());
		}
	}
}

class Provider implements ArgumentsProvider {
	@Override
	public Stream<? extends Arguments> provideArguments(ParameterDeclarations ps, ExtensionContext c) {
		Short.context("provider", c);
		System.out.println("  provider all=" + ps.getAll().size());
		for (ParameterDeclaration d : ps.getAll()) {
			System.out.println("  provider decl " + d.getParameterIndex() + " " + d.getParameterType() + " "
					+ d.getAnnotatedElement());
		}
		return Stream.of(Arguments.of(new String[] { "x" }, 1));
	}
}

class Factory implements TempDirFactory {
	static int made;

	final int number = ++made;

	Path dir;

	@Override
	public Path createTempDirectory(AnnotatedElementContext e, ExtensionContext c) throws IOException {
		System.out.println("  factory#" + number + " element=" + e.getAnnotatedElement());
		Short.context("factory#" + number, c);
		dir = Files.createTempDirectory("mine");
		return dir;
	}

	@Override
	public void close() {
		System.out.println("  close factory#" + number + " exists=" + Files.exists(dir));
	}
}

class Failing implements TempDirFactory {
	@Override
	public Path createTempDirectory(AnnotatedElementContext e, ExtensionContext c) throws IOException {
		throw new IOException("no directory");
	}

	@Override
	public void close() {
		System.out.println("  close failing");
	}
}

class Nulling implements TempDirFactory {
	@Override
	public Path createTempDirectory(AnnotatedElementContext e, ExtensionContext c) {
		return null;
	}
}

class Closing implements TempDirFactory {
	@Override
	public Path createTempDirectory(AnnotatedElementContext e, ExtensionContext c) throws IOException {
		return Files.createTempDirectory("mine");
	}

	@Override
	public void close() throws IOException {
		throw new IOException("close failed");
	}
}

@TestMethodOrder(MethodOrderer.MethodName.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MoreTest {
	@TempDir(factory = Factory.class)
	static Path shared;

	@ParameterizedTest
	@ArgumentsSource(Provider.class)
	void a01(String[] words, int n, TestInfo info) {
		System.out.println("  a01 " + words.length + " " + n);
	}

	@Test
	void a02(@TempDir(factory = Failing.class) Path dir) {
		System.out.println("  a02 ran");
	}

	@Test
	void a03(@TempDir(factory = Nulling.class) Path dir) {
		System.out.println("  a03 ran");
	}

	@Test
	void a04(@TempDir(factory = Closing.class) Path dir) {
		System.out.println("  a04 ran");
	}

	@Nested
	class Inner {
		@Test
		void i01(@TempDir(factory = Factory.class) java.io.File dir) {
			System.out.println("  i01 " + dir.isDirectory());
		}

		@RepeatedTest(1)
		void i02(@TempDir(factory = Factory.class) Path dir) {
		}

		@TestFactory
		Stream<DynamicTest> i03(@TempDir(factory = Factory.class) Path dir) {
			return Stream.of(DynamicTest.dynamicTest("d", () -> { }));
		}
	}
}
