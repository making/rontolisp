package p;

import java.io.IOException;
import java.lang.annotation.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.stream.Stream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.*;
import org.junit.jupiter.api.io.*;
import org.junit.jupiter.params.*;
import org.junit.jupiter.params.provider.*;
import org.junit.jupiter.params.support.*;

class Show {
	static void context(String who, ExtensionContext c) {
		System.out.println("  " + who + " displayName=" + c.getDisplayName());
		System.out.println("  " + who + " uniqueId=" + c.getUniqueId());
		System.out.println("  " + who + " testClass=" + c.getTestClass());
		System.out.println("  " + who + " testMethod=" + c.getTestMethod());
		System.out.println("  " + who + " element=" + c.getElement());
		System.out.println("  " + who + " tags=" + c.getTags());
		System.out.println("  " + who + " instance=" + c.getTestInstance().map(i -> i.getClass().getName()));
		System.out.println("  " + who + " lifecycle=" + c.getTestInstanceLifecycle());
		System.out.println("  " + who + " parent=" + c.getParent().map(ExtensionContext::getDisplayName));
		System.out.println("  " + who + " root=" + c.getRoot().getDisplayName());
		System.out.println("  " + who + " exception=" + c.getExecutionException());
		System.out.println("  " + who + " enclosing=" + c.getEnclosingTestClasses());
		System.out.println("  " + who + " mode=" + c.getExecutionMode());
		System.out.println("  " + who + " param=" + c.getConfigurationParameter("x"));
	}
}

class Provider implements ArgumentsProvider {
	Provider() {
		System.out.println("  new Provider");
	}

	@Override
	public Stream<? extends Arguments> provideArguments(ParameterDeclarations ps, ExtensionContext c) {
		Show.context("provider", c);
		System.out.println("  provider all=" + ps.getAll().size() + " desc=" + ps.getSourceElementDescription()
				+ " source=" + ps.getSourceElement());
		for (ParameterDeclaration d : ps.getAll()) {
			System.out.println("  provider decl " + d.getParameterIndex() + " " + d.getParameterType() + " "
					+ d.getParameterName() + " " + d.getAnnotatedElement());
		}
		System.out.println("  provider first=" + ps.getFirst().map(ParameterDeclaration::getParameterIndex) + " get5="
				+ ps.get(5));
		return Stream.of(Arguments.of(1, "one"), Arguments.of(2, "two"));
	}
}

class Old implements ArgumentsProvider {
	@Override
	public Stream<? extends Arguments> provideArguments(ExtensionContext c) {
		System.out.println("  old " + c.getDisplayName());
		return Stream.of(Arguments.of(3, "three"));
	}
}

class Consuming implements ArgumentsProvider, org.junit.jupiter.params.support.AnnotationConsumer<Words> {
	String[] words;

	@Override
	public void accept(Words words) {
		System.out.println("  accept " + java.util.Arrays.toString(words.value()));
		this.words = words.value();
	}

	@Override
	public Stream<? extends Arguments> provideArguments(ParameterDeclarations ps, ExtensionContext c) {
		return Stream.of(words).map(w -> Arguments.of(w.length(), w));
	}
}

@Retention(RetentionPolicy.RUNTIME)
@ArgumentsSource(Consuming.class)
@interface Words {
	String[] value();
}

class Factory implements TempDirFactory {
	static int made;

	final int number = ++made;

	@Override
	public Path createTempDirectory(AnnotatedElementContext e, ExtensionContext c) throws IOException {
		System.out.println("  factory#" + number + " element=" + e.getAnnotatedElement() + " "
				+ e.getAnnotatedElement().getClass().getSimpleName() + " annotated=" + e.isAnnotated(TempDir.class));
		Show.context("factory#" + number, c);
		return Files.createTempDirectory("mine");
	}

	@Override
	public void close() {
		System.out.println("  close factory#" + number);
	}
}

@TestMethodOrder(MethodOrderer.MethodName.class)
@Tag("cls")
class ProvidedTest {
	static Path seen;

	@TempDir(factory = Factory.class)
	Path field;

	@AfterEach
	void after() {
		System.out.println("  after exists=" + Files.exists(field));
		seen = field;
	}

	@AfterAll
	static void end() {
		System.out.println("  end exists=" + Files.exists(seen));
	}

	@ParameterizedTest
	@Tag("m")
	@ArgumentsSource(Provider.class)
	void a01(int n, String s) {
		System.out.println("  a01 " + n + " " + s);
	}

	@ParameterizedTest
	@ArgumentsSource(Old.class)
	@ArgumentsSource(Provider.class)
	@ValueSource(ints = 9)
	@ArgumentsSource(Old.class)
	void a02(int n) {
		System.out.println("  a02 " + n);
	}

	@ParameterizedTest
	@Words({ "a", "bb" })
	void a03(int n, String s) {
		System.out.println("  a03 " + n + " " + s);
	}

	@Test
	void a04(@TempDir(factory = Factory.class) Path dir) {
		System.out.println("  a04 " + Files.isDirectory(dir));
	}
}
