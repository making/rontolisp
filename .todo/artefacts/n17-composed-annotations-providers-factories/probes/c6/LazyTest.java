package p;

import java.lang.annotation.*;
import java.util.stream.Stream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.*;
import org.junit.jupiter.params.*;
import org.junit.jupiter.params.provider.*;
import org.junit.jupiter.params.support.*;

class Boom implements ArgumentsProvider {
	@Override
	public Stream<? extends Arguments> provideArguments(ParameterDeclarations ps, ExtensionContext c) {
		System.out.println("  boom called");
		throw new IllegalStateException("boom");
	}
}

class Peek implements ArgumentsProvider {
	@Override
	public Stream<? extends Arguments> provideArguments(ParameterDeclarations ps, ExtensionContext c) {
		System.out.println("  peek called");
		return Stream.of(5, 6).peek(i -> System.out.println("  peek " + i)).map(Arguments::of);
	}
}

@Retention(RetentionPolicy.RUNTIME)
@Repeatable(WordsList.class)
@ArgumentsSource(Consuming.class)
@interface Words {
	String[] value();
}

@Retention(RetentionPolicy.RUNTIME)
@interface WordsList {
	Words[] value();
}

@Retention(RetentionPolicy.RUNTIME)
@Words("meta")
@interface MetaWords {
}

class Consuming implements ArgumentsProvider, AnnotationConsumer<Words> {
	String[] words;

	Consuming() {
		System.out.println("  new Consuming");
	}

	@Override
	public void accept(Words words) {
		System.out.println("  accept " + java.util.Arrays.toString(words.value()));
		this.words = words.value();
	}

	@Override
	public Stream<? extends Arguments> provideArguments(ParameterDeclarations ps, ExtensionContext c) {
		return Stream.of(words).map(w -> Arguments.of(w));
	}
}

class Based extends AnnotationBasedArgumentsProvider<Words> {
	@Override
	protected Stream<? extends Arguments> provideArguments(ParameterDeclarations ps, ExtensionContext c, Words words) {
		System.out.println("  based " + java.util.Arrays.toString(words.value()));
		return Stream.of(words.value()).map(Arguments::of);
	}
}

@Retention(RetentionPolicy.RUNTIME)
@Repeatable(BasedList.class)
@ArgumentsSource(Based.class)
@interface BasedWords {
	String[] value();
}

@Retention(RetentionPolicy.RUNTIME)
@interface BasedList {
	BasedWords[] value();
}

@TestMethodOrder(MethodOrderer.MethodName.class)
class LazyTest {
	static Stream<Integer> printing() {
		System.out.println("  printing called");
		return Stream.of(3, 4).peek(i -> System.out.println("  printing " + i));
	}

	static Stream<Integer> boom() {
		System.out.println("  boom method called");
		throw new IllegalStateException("boom method");
	}

	@ParameterizedTest
	@ValueSource(ints = 1)
	@MethodSource("boom")
	void a01(int n) {
		System.out.println("  a01 " + n);
	}

	@ParameterizedTest
	@MethodSource("printing")
	@ValueSource(ints = 2)
	void a02(int n) {
		System.out.println("  a02 " + n);
	}

	@ParameterizedTest
	@ArgumentsSource(Peek.class)
	@ArgumentsSource(Boom.class)
	void a03(int n) {
		System.out.println("  a03 " + n);
	}

	@ParameterizedTest
	@Words("x")
	@Words("y")
	void a04(String s) {
		System.out.println("  a04 " + s);
	}

	@ParameterizedTest
	@MetaWords
	@Words("direct")
	void a05(String s) {
		System.out.println("  a05 " + s);
	}

	@ParameterizedTest
	@BasedWords("x")
	@BasedWords("y")
	void a06(String s) {
		System.out.println("  a06 " + s);
	}

	@ParameterizedTest
	@ArgumentsSource(Boom.class)
	void a07(String s) {
		System.out.println("  a07 " + s);
	}
}
