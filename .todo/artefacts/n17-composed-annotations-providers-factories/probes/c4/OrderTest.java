package p;

import java.lang.annotation.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.*;
import org.junit.jupiter.params.provider.*;

@Retention(RetentionPolicy.RUNTIME) @CsvSource("m") @interface CsvM { }
@Retention(RetentionPolicy.RUNTIME) @NullSource @interface Nulls { }
@Retention(RetentionPolicy.RUNTIME) @NullSource @interface Nulls2 { }
@Retention(RetentionPolicy.RUNTIME) @ValueSource(strings = "w") @CsvSource("n") @interface WN { }
@Retention(RetentionPolicy.RUNTIME) @ValueSource(strings = "u") @interface U { }
@Retention(RetentionPolicy.RUNTIME) @U @CsvSource("k") @interface UK { }

@TestMethodOrder(MethodOrderer.MethodName.class)
class OrderTest {
	@ParameterizedTest
	@CsvM
	@ValueSource(strings = "v")
	@CsvSource("c")
	void a01(String x) {
		System.out.println("  a01 " + x);
	}

	@ParameterizedTest
	@Nulls
	@Nulls2
	void a02(String x) {
		System.out.println("  a02 " + x);
	}

	@ParameterizedTest
	@Nulls
	@NullSource
	void a03(String x) {
		System.out.println("  a03 " + x);
	}

	@ParameterizedTest
	@CsvSource("c")
	@WN
	@ValueSource(strings = "v")
	void a04(String x) {
		System.out.println("  a04 " + x);
	}

	@ParameterizedTest
	@UK
	@CsvSource("c")
	void a05(String x) {
		System.out.println("  a05 " + x);
	}

	@ParameterizedTest
	@NullSource
	@CsvSource("c")
	@Nulls
	void a06(String x) {
		System.out.println("  a06 " + x);
	}
}
