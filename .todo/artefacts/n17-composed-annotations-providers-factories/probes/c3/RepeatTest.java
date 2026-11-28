package p;

import java.lang.annotation.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.*;
import org.junit.jupiter.params.provider.*;

@Retention(RetentionPolicy.RUNTIME) @Repeatable(RVs.class) @ValueSource(ints = 1) @interface RV { }
@Retention(RetentionPolicy.RUNTIME) @interface RVs { RV[] value(); }
@Retention(RetentionPolicy.RUNTIME) @Repeatable(RTs.class) @Test @DisplayName("through") @interface RT { }
@Retention(RetentionPolicy.RUNTIME) @interface RTs { RT[] value(); }
@Retention(RetentionPolicy.RUNTIME) @ValueSource(ints = 7) @interface Seven { }
@Retention(RetentionPolicy.RUNTIME) @Seven @ValueSource(ints = 8) @interface SevenEight { }

@TestMethodOrder(MethodOrderer.MethodName.class)
class RepeatTest {
	@ParameterizedTest
	@RV
	@RV
	void a01(int x) {
		System.out.println("  a01 " + x);
	}

	@RT
	@RT
	void a02(TestInfo info) {
		System.out.println("  a02 " + info.getDisplayName());
	}

	@ParameterizedTest
	@RV
	@ValueSource(ints = 2)
	@RV
	void a03(int x) {
		System.out.println("  a03 " + x);
	}

	@ParameterizedTest
	@SevenEight
	@Seven
	void a04(int x) {
		System.out.println("  a04 " + x);
	}
}
