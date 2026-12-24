package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import am.ik.rontolisp.codegen.wasm.WasmFunctionNames.Emitted;
import am.ik.rontolisp.codegen.wasm.WasmFunctionNames.Name;
import am.ik.rontolisp.codegen.wasm.WasmFunctionNames.Packing;
import am.ik.rontolisp.codegen.wasm.WasmFunctionNames.Span;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WasmFunctionNamesTest {

	private static final int ROOMS = 100_000;

	@Test
	void theNamesOfTheFunctionsAreInTheShapeOfTheFewestBytes() {
		// A few names: a word for each reader, and the rows where the data is packed by
		// blocks.
		assertThat(bytes(names(10, 9, List.of(), Packing.NONE))).isEqualTo((10 + 10) * 4);
		assertThat(bytes(names(10, 9, List.of(), Packing.BY_BYTES))).isEqualTo((10 + 10) * 4);
		assertThat(bytes(names(10, 9, List.of(), Packing.BY_BLOCKS))).isEqualTo(10 * 12 + 10 * 4);
		for (Packing packing : Packing.values()) {
			// Many: a byte a name, and two more of the one apart that say whose it is.
			// The
			// function no symbol reaches is first, then the one a report names: four
			// bytes
			// in front of a name that is not behind the one before it.
			WasmFunctionNames many = names(100, 9, List.of(50), packing);
			assertThat(bytes(many)).isEqualTo((100 + 1) + 2 + 5 * 4);
			assertThat(IntStream.of(0, 50, 1, 49, 51, 99).map(many.numbers()).toArray()).containsExactly(0, 1, 2, 50,
					51, 99);
			// The rest of the rows goes, in parts that leave no hole of more.
			List<Span> dropped = many.droppable(1000);
			assertThat(dropped).allMatch(span -> span.end() - span.start() <= 1000 && !span.printed());
			assertThat(dropped.stream().mapToInt(span -> span.end() - span.start()).sum())
				.isEqualTo((100 + 100) * 12 - bytes(many) - 2);
			// A length of more than a byte, or a report's callees that have to have the
			// first numbers: the rows.
			assertThat(bytes(names(100, 300, List.of(), packing))).isEqualTo(100 * 12 + 100 * 4);
			assertThat(bytes(names(100, 9, IntStream.range(100, 70_000).boxed().toList(), packing)))
				.isEqualTo(100 * 12 + 100 * 4);
		}
	}

	private static int bytes(WasmFunctionNames names) {
		return names.data().values().stream().mapToInt(bytes -> bytes.length).sum();
	}

	// The names of the functions 0, 1, .., one behind the other: a symbol reaches each
	// but the first, and the third by a second name apart.
	private static WasmFunctionNames names(int count, int length, List<Integer> reported, Packing packing) {
		List<Name> printed = IntStream.range(0, count).mapToObj(i -> new Name(1000 + i * length, length, i)).toList();
		List<Name> found = new ArrayList<>(printed.subList(1, count));
		found.add(new Name(90_000, 8, 2));
		return WasmFunctionNames.least(new Emitted(ROOMS, ROOMS, found, ROOMS + found.size() * 12, printed),
				new BitSet(), printed, true, packing, Set.copyOf(reported), first -> {
					Set<Integer> order = new LinkedHashSet<>(first);
					order.addAll(IntStream.range(0, count).boxed().toList());
					return WasmValueNumbers.of(80_000, order, reported);
				});
	}

}
