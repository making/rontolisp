package am.ik.rontolisp.codegen.wasm;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * When a dispatcher is paged, the radix depth it is built to, and the funcId range it
 * accepts.
 *
 * <p>
 * Both exist because an unreachable bound must fail rather than hang: counting the depth
 * by shifting the funcId 8 more bits per round never terminates for an id of {@code 2^24}
 * or more, since Java takes a shift distance mod 32 -- the fourth round shifts by 0 and
 * reads the id straight back. A full {@code ./mvnw test} lost two workers to that loop
 * for 2223 s of CPU each before the count was closed-form
 * ({@code .kb/wasm-function-body-size.md}).
 */
class WasmDispatchPagingTest {

	@Test
	void levelCountTerminatesForEveryFuncId() {
		assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
			assertThat(WasmRuntimeBuilder.dispatchLevels(0)).isEqualTo(1);
			assertThat(WasmRuntimeBuilder.dispatchLevels(255)).isEqualTo(1);
			assertThat(WasmRuntimeBuilder.dispatchLevels(256)).isEqualTo(2);
			assertThat(WasmRuntimeBuilder.dispatchLevels(2978)).isEqualTo(2);
			assertThat(WasmRuntimeBuilder.dispatchLevels((1 << 16) - 1)).isEqualTo(2);
			assertThat(WasmRuntimeBuilder.dispatchLevels(1 << 16)).isEqualTo(3);
			// The two that used to spin: a funcId needing a fourth 8-bit digit.
			assertThat(WasmRuntimeBuilder.dispatchLevels(1 << 24)).isEqualTo(4);
			assertThat(WasmRuntimeBuilder.dispatchLevels(Integer.MAX_VALUE)).isEqualTo(4);
		});
	}

	@Test
	void aNegativeFuncIdCannotBePagedAndSaysSo() {
		assertTimeoutPreemptively(Duration.ofSeconds(10),
				() -> assertThatThrownBy(() -> WasmRuntimeBuilder.dispatchLevels(-1))
					.isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("-1"));
	}

	@Test
	void aSparseLadderSelectsByComparisonAndADenseOneByTable() {
		// 417 lambdas of which one or two have arity 1, at the far end of the id space,
		// so the arity-1 ladder is sparse: a br_table over [0, 416] would spend a label
		// on every hole (zlib's arity-0 ladder: 517 bytes for one callable). One live id
		// is a one-label table biased to it; two ids 316 apart are a comparison chain;
		// six lambdas at 0..5 keep the plain six-label table. Ids are i64 constants, so
		// the tree shaker cannot read one as an address into the string blob.
		WasmLispCompiler.StringTable st = new WasmLispCompiler.StringTable(0, false, false);
		byte[] one = WasmRuntimeBuilder.buildDispatchBody(1, List.of(), lambdas(417, java.util.Set.of(416)), 0, st,
				false, 0, false);
		byte[] two = WasmRuntimeBuilder.buildDispatchBody(1, List.of(), lambdas(417, java.util.Set.of(100, 416)), 0, st,
				false, 0, false);
		byte[] dense = WasmRuntimeBuilder.buildDispatchBody(1, List.of(),
				lambdas(6, java.util.Set.of(0, 1, 2, 3, 4, 5)), 0, st, false, 0, false);
		// 42 live ids in four 256-id pages of 2,000: the page digit selects a page and
		// the page's own selector the case, where a table would spend a label on each of
		// the 2,000 ids and a chain some 7 bytes on each live one (a Java program's
		// ladders: some 4,000 live ids of 37,000, 37 KB a table).
		java.util.Set<Integer> clustered = new java.util.HashSet<>(java.util.Set.of(3, 1999));
		for (int id = 1000; id < 1040; id++) {
			clustered.add(id);
		}
		byte[] wide = WasmRuntimeBuilder.buildDispatchBody(1, List.of(), lambdas(2000, clustered), 0, st, false, 0,
				false);

		// i64.extend_i32_u; i64.const 416; i64.sub; i32.wrap_i64; br_table 1
		assertThat(indexOf(one, new byte[] { (byte) 0xAD, 0x42, (byte) 0xA0, 0x03, 0x7D, (byte) 0xA7, 0x0E, 1 }))
			.as("a one-label table biased to the id")
			.isNotNegative();
		assertThat(one.length).isLessThan(128);
		// i64.extend_i32_u; i64.const 100; i64.eq; br_if ... i64.const 416; i64.eq
		assertThat(indexOf(two, new byte[] { (byte) 0xAD, 0x42, (byte) 0xE4, 0x00, 0x51, 0x0D }))
			.as("the first id compared as i64")
			.isNotNegative();
		assertThat(indexOf(two, new byte[] { 0x42, (byte) 0xA0, 0x03, 0x51 })).as("the second id compared as i64")
			.isNotNegative();
		assertThat(indexOf(two, new byte[] { 0x0E })).as("no br_table in the chain").isNegative();
		assertThat(indexOf(dense, new byte[] { 0x0E, 6 })).as("a six-label br_table").isNotNegative();
		// i32.const 8; i32.shr_u; ... br_table 8 (the digits 0..7); a page's slot:
		// local.get; i32.const 255; i32.and
		assertThat(indexOf(wide, new byte[] { 0x41, 0x08, 0x76 })).as("the page digit").isNotNegative();
		assertThat(indexOf(wide, new byte[] { 0x0E, 8 })).as("a table over the eight digits").isNotNegative();
		assertThat(indexOf(wide, new byte[] { 0x41, (byte) 0xFF, 0x01, 0x71 })).as("a page's slot").isNotNegative();
		assertThat(wide.length).as("the 42-id chain's body was 1,163 bytes").isLessThan(900);
	}

	@Test
	void aLadderIsFlatUpToItsCaseBound() {
		// Cranelift compiles a function on one thread, and a flat ladder's time grows
		// faster than its cases, so one of more cases than the bound would be the longest
		// compile of a no-cache start-up, however far under the byte gate its body is. A
		// spread case walks the argument list and costs several times an arity one.
		assertThat(ladder(1024, false).pages()).as("at the bound, flat").isEmpty();
		assertThat(ladder(1025, false).pages()).as("past it, paged").hasSize(5);
		assertThat(ladder(512, true).pages()).as("the spread one at half the bound, flat").isEmpty();
		assertThat(ladder(513, true).pages()).as("past it, paged").hasSize(3);
		// Where the finished module calls the callees of a fixed count through a table
		// their funcId indexes (the size levels), they are no case of the finished body:
		// 1,025 callees of one parameter stay one body beside 64 variadic ones, which
		// the dispatcher still selects, and are paged beside 65.
		assertThat(tabled(1025, 64).pages()).as("tabled, flat").isEmpty();
		assertThat(tabled(1025, 65).pages()).as("too many left to select, paged").hasSize(5);
		// The table is planned where the funcIds taken as values fit its 20,000 slots:
		// a key a slot up to 12,000 funcIds, past them the values in a few runs, which
		// 12,500 values every other funcId of 25,000 are not.
		java.util.Set<Integer> even = new java.util.HashSet<>();
		for (int id = 0; id < 25_000; id += 2) {
			even.add(id);
		}
		List<WasmLispCompiler.LambdaInfo> many = lambdas(25_000, java.util.Set.of());
		assertThat(WasmRuntimeBuilder.calleesFitTable(List.of(), many.subList(0, 12_000), even)).isTrue();
		assertThat(WasmRuntimeBuilder.calleesFitTable(List.of(), many, even)).isFalse();
		assertThat(WasmRuntimeBuilder.calleesFitTable(List.of(), many, java.util.Set.of(3, 4, 24_000, 24_999)))
			.isTrue();
		// Where a wrong count is reported, the spread one hands a list of one to the
		// arity-1 dispatcher (return_call _dispatch_1) and keeps no case of a callable
		// that dispatcher serves: the 513 are misses _arity_chk reports, one arm, flat.
		java.util.Set<Integer> all = new java.util.HashSet<>();
		for (int id = 0; id < 513; id++) {
			all.add(id);
		}
		WasmLispCompiler.StringTable st = new WasmLispCompiler.StringTable(0, false, false);
		WasmRuntimeBuilder.ArityReport report = new WasmRuntimeBuilder.ArityReport(st, 0, 0, 8, 0, false,
				new java.util.TreeMap<>(), new java.util.TreeMap<>(), new java.util.TreeMap<>(), 4242, false);
		WasmRuntimeBuilder.DispatchFunctions routed = WasmRuntimeBuilder.buildDispatch(1, List.of(), lambdas(513, all),
				0, st, false, false, 0, true, null, 1_000_000, report, 77, false, null, false, -1, null,
				new java.util.TreeSet<>(java.util.Set.of(1)), -1);
		assertThat(routed.pages()).as("routed, flat").isEmpty();
		assertThat(indexOf(routed.body(), returnCall(WasmLispCompiler.FUNC_DISPATCH_BASE + 1)))
			.as("return_call _dispatch_1")
			.isNotNegative();
		// Where the spread one answers for the per-arity ones (the size levels, an apply
		// reached), it is one arm for the 513 as well, and a per-arity dispatcher
		// selects the callees of its count alone, of the 40 of a rest list too up to two
		// arguments: no report, any other call handed over with its arguments in a list
		// -- to _apply where a function value may be an interpreted closure.
		List<WasmLispCompiler.LambdaInfo> lambdas = new java.util.ArrayList<>(lambdas(513, all));
		for (int id = 513; id < 553; id++) {
			lambdas.add(
					new WasmLispCompiler.LambdaInfo(id, "_lambda_" + id, List.of("x"), true, List.of(), List.of(), id));
			all.add(id);
		}
		WasmRuntimeBuilder.DispatchFunctions spread = central(1, lambdas, all, true, false, st, report);
		assertThat(spread.pages()).as("central, flat").isEmpty();
		assertThat(indexOf(spread.body(), returnCall(WasmLispCompiler.FUNC_DISPATCH_BASE + 1)))
			.as("return_call _dispatch_1")
			.isNotNegative();
		byte[] handingOver = returnCall(WasmLispCompiler.FUNC_DISPATCH_SPREAD);
		for (int arity = 0; arity <= 3; arity++) {
			byte[] body = central(arity, lambdas, all, false, false, st, report).body();
			assertThat(java.util.Arrays.copyOfRange(body, body.length - handingOver.length - 1, body.length - 1))
				.as("arity %d hands over", arity)
				.isEqualTo(handingOver);
			assertThat(count(body, (byte) 0x12)).as("the calls of arity %d", arity)
				.isGreaterThanOrEqualTo(arity == 1 ? 554 : arity == 2 ? 41 : 1);
			assertThat(body.length).as("the bytes of arity %d", arity)
				.isLessThan(arity == 1 ? 14_000 : arity == 2 ? 1_500 : 40);
		}
		assertThat(indexOf(central(1, lambdas, all, false, true, st, report).body(),
				returnCall(WasmLispCompiler.FUNC_APPLY)))
			.as("return_call _apply")
			.isNotNegative();
	}

	private static WasmRuntimeBuilder.DispatchFunctions central(int arity, List<WasmLispCompiler.LambdaInfo> lambdas,
			java.util.Set<Integer> ids, boolean spread, boolean usesEval, WasmLispCompiler.StringTable st,
			WasmRuntimeBuilder.ArityReport report) {
		return WasmRuntimeBuilder.buildDispatch(arity, List.of(), lambdas, 0, st, usesEval, false, 0, spread, ids,
				1_000_000, report, 77, false, null, false, -1, null,
				new java.util.TreeSet<>(java.util.Set.of(0, 1, 2, 3)), -1, true, true);
	}

	private static byte[] returnCall(int function) {
		java.io.ByteArrayOutputStream returnCall = new java.io.ByteArrayOutputStream();
		returnCall.write(0x12);
		for (int index = function;; index >>>= 7) {
			returnCall.write(index < 0x80 ? index : index & 0x7F | 0x80);
			if (index < 0x80) {
				return returnCall.toByteArray();
			}
		}
	}

	private static int count(byte[] bytes, byte wanted) {
		int count = 0;
		for (byte b : bytes) {
			count += b == wanted ? 1 : 0;
		}
		return count;
	}

	// A ladder over count lambdas of arity 1: the arity-1 one, or the spread one.
	private static WasmRuntimeBuilder.DispatchFunctions ladder(int count, boolean spread) {
		java.util.Set<Integer> all = new java.util.HashSet<>();
		for (int id = 0; id < count; id++) {
			all.add(id);
		}
		return WasmRuntimeBuilder.buildDispatch(1, List.of(), lambdas(count, all), 0,
				new WasmLispCompiler.StringTable(0, false, false), false, false, 0, spread, null, 1_000_000, null, -1,
				false, null, false, -1);
	}

	// The arity-1 ladder over count lambdas of one parameter and, behind them, some of a
	// rest list alone, for a module that tables the callees of a fixed count.
	private static WasmRuntimeBuilder.DispatchFunctions tabled(int count, int variadic) {
		List<WasmLispCompiler.LambdaInfo> lambdas = new java.util.ArrayList<>();
		for (int id = 0; id < count + variadic; id++) {
			lambdas.add(new WasmLispCompiler.LambdaInfo(id, "_lambda_" + id, List.of("x"), id >= count, List.of(),
					List.of(), id));
		}
		return WasmRuntimeBuilder.buildDispatch(1, List.of(), lambdas, 0,
				new WasmLispCompiler.StringTable(0, false, false), false, false, 0, false, null, 1_000_000, null, -1,
				false, null, false, -1, null, null, -1, true);
	}

	// count lambdas, funcIds 0..count-1; those in arityOne take one parameter, the rest
	// two, so only they join the arity-1 ladder.
	private static List<WasmLispCompiler.LambdaInfo> lambdas(int count, java.util.Set<Integer> arityOne) {
		List<WasmLispCompiler.LambdaInfo> out = new java.util.ArrayList<>();
		for (int id = 0; id < count; id++) {
			out.add(new WasmLispCompiler.LambdaInfo(id, "_lambda_" + id,
					arityOne.contains(id) ? List.of("x") : List.of("x", "y"), false, List.of(), List.of(), id));
		}
		return out;
	}

	private static int indexOf(byte[] haystack, byte[] needle) {
		for (int i = 0; i + needle.length <= haystack.length; i++) {
			if (java.util.Arrays.equals(haystack, i, i + needle.length, needle, 0, needle.length)) {
				return i;
			}
		}
		return -1;
	}

	@Test
	void aFuncIdFromNoCounterIsRejectedRatherThanEmitted() {
		// One lambda, so the only funcId this compile could have handed out is 0; 2^24
		// is the value that used to reach the level count and hang there.
		WasmLispCompiler.LambdaInfo corrupt = new WasmLispCompiler.LambdaInfo(1 << 24, "_lambda_corrupt", List.of("x"),
				false, List.of(), List.of(), 0);
		assertTimeoutPreemptively(Duration.ofSeconds(30),
				() -> assertThatThrownBy(() -> WasmRuntimeBuilder.buildDispatchBody(1, List.of(), List.of(corrupt), 0,
						new WasmLispCompiler.StringTable(0, false, false), false, 0, false))
					.isInstanceOf(IllegalStateException.class)
					.hasMessageContaining(String.valueOf(1 << 24))
					.hasMessageContaining("outside [0, 1)"));
	}

}
