package p;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.*;
import org.junit.jupiter.params.provider.*;

@TestMethodOrder(MethodOrderer.MethodName.class)
class CsvLazyTest {
	@ParameterizedTest
	@CsvSource({ "a", "\"b\" x", "c" })
	void a01(String s) {
		System.out.println("  a01 " + s);
	}

	@ParameterizedTest
	@CsvSource(textBlock = """
			a
			"b" x
			c
			""")
	void a02(String s) {
		System.out.println("  a02 " + s);
	}

	@ParameterizedTest
	@CsvSource(value = { "a", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" }, maxCharsPerColumn = 10)
	void a03(String s) {
		System.out.println("  a03 " + s);
	}
}
