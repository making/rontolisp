package p;

import java.lang.annotation.*;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.*;
import org.junit.jupiter.params.provider.*;

@Retention(RetentionPolicy.RUNTIME) @Test @Tag("fast") @interface Fast { }
@Retention(RetentionPolicy.RUNTIME) @ValueSource(ints = { 10, 11 }) @interface Tens { }
@Retention(RetentionPolicy.RUNTIME) @ParameterizedTest(name = "p {0}") @ValueSource(ints = 20) @interface Twenty { }
@Retention(RetentionPolicy.RUNTIME) @CsvSource("m") @interface CsvM { }
@Retention(RetentionPolicy.RUNTIME) @CsvSource("m1") @CsvSource("m2") @interface CsvMM { }
@Retention(RetentionPolicy.RUNTIME) @Fast @Tag("deep") @interface Deeper { }
@Retention(RetentionPolicy.RUNTIME) @DisplayName("meta name") @interface Named { }
@Retention(RetentionPolicy.RUNTIME) @DisplayName("other meta name") @interface Named2 { }
@Retention(RetentionPolicy.RUNTIME) @Tag("classy") @interface Classy { }
@Retention(RetentionPolicy.RUNTIME) @Tag("t1") @Tag("t2") @interface TwoTags { }
@Retention(RetentionPolicy.RUNTIME) @Tag("x1") @interface X1 { }
@Retention(RetentionPolicy.RUNTIME) @Disabled("meta disabled") @interface Off { }
@Retention(RetentionPolicy.RUNTIME) @Timeout(value = 10, unit = TimeUnit.MILLISECONDS) @interface Quick { }
@Retention(RetentionPolicy.RUNTIME) @TempDir @interface Temp { }
@Retention(RetentionPolicy.RUNTIME) @BeforeEach @interface Before { }
@Retention(RetentionPolicy.RUNTIME) @RepeatedTest(2) @interface Twice { }
@Retention(RetentionPolicy.RUNTIME) @Order(1) @interface First { }
@Retention(RetentionPolicy.RUNTIME) @MethodSource("rows") @interface Rows { }
@Retention(RetentionPolicy.RUNTIME) @NullSource @interface Nulls { }
@Retention(RetentionPolicy.RUNTIME) @Tag("deepest") @interface Deepest { }
@Retention(RetentionPolicy.RUNTIME) @Deepest @Tag("mid") @interface Mid { }

@TestMethodOrder(MethodOrderer.MethodName.class)
@Classy
@Tag("own")
class ComposedTest {

	static java.util.stream.Stream<String> rows() {
		return java.util.stream.Stream.of("r1");
	}

	@Before
	void before(TestInfo info) {
		System.out.println("  before " + info.getDisplayName());
	}

	@Fast
	void a01(TestInfo info) {
		System.out.println("  a01 " + info.getDisplayName() + " " + info.getTags());
	}

	@Deeper
	void a02(TestInfo info) {
		System.out.println("  a02 " + info.getTags());
	}

	@ParameterizedTest
	@Tens
	void a03(int x) {
		System.out.println("  a03 " + x);
	}

	@Twenty
	void a04(int x, TestInfo info) {
		System.out.println("  a04 " + x + " " + info.getDisplayName());
	}

	@ParameterizedTest
	@ValueSource(ints = 1)
	@Tens
	@ValueSource(ints = 2)
	void a05(int x) {
		System.out.println("  a05 " + x);
	}

	@ParameterizedTest
	@Tens
	@ValueSource(ints = 1)
	void a06(int x) {
		System.out.println("  a06 " + x);
	}

	@ParameterizedTest
	@CsvSource("a")
	@CsvM
	@CsvSource("c")
	void a07(String s) {
		System.out.println("  a07 " + s);
	}

	@Test
	@Named
	@DisplayName("direct name")
	void a08(TestInfo info) {
		System.out.println("  a08 " + info.getDisplayName());
	}

	@Test
	@Named
	@Named2
	void a09(TestInfo info) {
		System.out.println("  a09 " + info.getDisplayName());
	}

	@Test
	@Tag("d1")
	@TwoTags
	@Tag("d2")
	@X1
	void a10(TestInfo info) {
		System.out.println("  a10 " + info.getTags());
	}

	@Fast
	@Test
	void a11() {
		System.out.println("  a11");
	}

	@Test
	@Off
	void a12() {
		System.out.println("  a12 ran");
	}

	@Test
	@Quick
	void a13() throws Exception {
		Thread.sleep(200);
	}

	@Test
	void a14(@Temp Path dir) {
		System.out.println("  a14 " + (dir != null));
	}

	@Twice
	void a15(RepetitionInfo info) {
		System.out.println("  a15 " + info.getCurrentRepetition());
	}

	@ParameterizedTest
	@CsvM
	@CsvSource("a")
	@CsvMM
	@ValueSource(strings = "v")
	@CsvSource("c")
	void a16(String s) {
		System.out.println("  a16 " + s);
	}

	@ParameterizedTest
	@Rows
	@Nulls
	void a17(String s) {
		System.out.println("  a17 " + s);
	}

	@Test
	@Mid
	@Tag("m0")
	@Deepest
	void a18(TestInfo info) {
		System.out.println("  a18 " + info.getTags());
	}

	@Test
	@Tag("dup")
	@Tag("dup")
	@X1
	@Tag("x1")
	void a19(TestInfo info) {
		System.out.println("  a19 " + info.getTags());
	}
}
