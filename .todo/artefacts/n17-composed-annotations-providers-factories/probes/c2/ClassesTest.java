package p;

import java.lang.annotation.*;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

@Retention(RetentionPolicy.RUNTIME) @DisplayName("deep") @interface Deep { }
@Retention(RetentionPolicy.RUNTIME) @Deep @interface ViaDeep { }
@Retention(RetentionPolicy.RUNTIME) @DisplayName("shallow") @interface Shallow { }
@Retention(RetentionPolicy.RUNTIME) @Nested @interface Inner { }
@Retention(RetentionPolicy.RUNTIME) @TestInstance(TestInstance.Lifecycle.PER_CLASS) @interface PerClass { }
@Retention(RetentionPolicy.RUNTIME) @TestMethodOrder(MethodOrderer.MethodName.class) @interface ByName { }
@Retention(RetentionPolicy.RUNTIME) @TestMethodOrder(MethodOrderer.OrderAnnotation.class) @interface ByOrder { }
@Retention(RetentionPolicy.RUNTIME) @Disabled("class off") @interface Off { }
@Retention(RetentionPolicy.RUNTIME) @Timeout(value = 10, unit = TimeUnit.MILLISECONDS) @interface Quick { }
@Retention(RetentionPolicy.RUNTIME) @DisplayName("class meta") @interface ClassName { }
@Retention(RetentionPolicy.RUNTIME) @Tag("sup") @interface SupTag { }
@Retention(RetentionPolicy.RUNTIME) @Inherited @Tag("inh") @interface InhTag { }
@Retention(RetentionPolicy.RUNTIME) @Order(1) @interface First { }
@Retention(RetentionPolicy.RUNTIME) @Order(9) @interface Last { }
@Retention(RetentionPolicy.RUNTIME) @TempDir @interface Temp { }
@Retention(RetentionPolicy.RUNTIME) @BeforeAll @interface Start { }
@Retention(RetentionPolicy.RUNTIME) @AfterAll @interface End { }
@Retention(RetentionPolicy.RUNTIME) @AfterEach @interface After { }
@Retention(RetentionPolicy.RUNTIME) @TestFactory @interface Factory { }
@Retention(RetentionPolicy.RUNTIME) @Repeatable(Rs.class) @Tag("r") @interface R { }
@Retention(RetentionPolicy.RUNTIME) @interface Rs { R[] value(); }
@Retention(RetentionPolicy.RUNTIME) @Test @interface T1 { }

@ByName
@ClassName
class ClassesTest {

	@Temp
	Path dir;

	@Start
	static void start() {
		System.out.println("  start");
	}

	@End
	static void end() {
		System.out.println("  end");
	}

	@After
	void after() {
		System.out.println("  after " + (dir != null));
	}

	@Test
	@ViaDeep
	@Shallow
	void a01(TestInfo info) {
		System.out.println("  a01 " + info.getDisplayName());
	}

	@Factory
	java.util.stream.Stream<DynamicTest> a02() {
		return java.util.stream.Stream.of(DynamicTest.dynamicTest("dyn", () -> System.out.println("  dyn")));
	}

	@T1
	@R
	@R
	void a03(TestInfo info) {
		System.out.println("  a03 " + info.getTags());
	}

	@Inner
	class InnerTest {
		@Test
		void i01() {
			System.out.println("  i01");
		}
	}

	@Nested
	@PerClass
	class Shared {
		int count;
		@Test
		void s01() {
			System.out.println("  s01 " + (++count));
		}
		@Test
		void s02() {
			System.out.println("  s02 " + (++count));
		}
	}

	@Nested
	@ByOrder
	class Ordered {
		@Test
		@Last
		void o01() {
			System.out.println("  o01");
		}
		@Test
		@First
		void o02() {
			System.out.println("  o02");
		}
	}

	@Nested
	@Off
	class Disabled1 {
		@Test
		void d01() {
		}
	}

	@Nested
	@Quick
	class Timed {
		@Test
		void q01() throws Exception {
			Thread.sleep(200);
		}
	}
}

@SupTag
@InhTag
@PerClass
@Quick
abstract class Above {
	int count;
}

class BelowTest extends Above {
	@Test
	void b01(TestInfo info) throws Exception {
		System.out.println("  b01 " + info.getTags() + " " + (++count));
		Thread.sleep(100);
	}
	@Test
	void b02(TestInfo info) {
		System.out.println("  b02 " + info.getTags() + " " + (++count));
	}
}
