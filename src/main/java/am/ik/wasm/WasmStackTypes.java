package am.ik.wasm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.ArrayType;
import am.ik.wasm.WasmCodeModel.CastBranch;
import am.ik.wasm.WasmCodeModel.FieldType;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.GlobalType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.StructType;
import am.ik.wasm.WasmCodeModel.TypeDef;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;

/**
 * The types an instruction that names no block takes off the operand stack and leaves on
 * it, the topmost last: what a validator asks of an operand, not the narrower type the
 * one there has. {@link #UNKNOWN} where the instruction does not tell: it takes a
 * reference of any type, or leaves what it took.
 */
final class WasmStackTypes {

	/** A type the instruction alone does not tell. */
	static final ValType UNKNOWN = new ValType(0, 0, false);

	private static final ValType EQREF = nullable(WasmCodeModel.HEAP_EQ);

	private final TypeSection types;

	private final int[] functionTypes;

	private final List<GlobalType> globals;

	/**
	 * @param types the module's types
	 * @param functionTypes the type index of every function, the imported ones first
	 * @param globals the module's globals
	 */
	WasmStackTypes(TypeSection types, int[] functionTypes, List<GlobalType> globals) {
		this.types = types;
		this.functionTypes = functionTypes;
		this.globals = globals;
	}

	private static ValType nullable(int heap) {
		return new ValType(0x63, heap, true);
	}

	private static ValType exact(int type) {
		return new ValType(0x64, type, false);
	}

	/** What a packed field is on the stack; any other is what it is. */
	static ValType unpacked(FieldType field) {
		int code = field.storage().code();
		return code == 0x77 || code == 0x78 ? ValType.I32 : field.storage();
	}

	/** What a numeric instruction ({@code 0x45-0xC4}) leaves. */
	static ValType numericResult(int op) {
		if (op <= 0x78) {
			// the tests and comparisons of every type, i32's arithmetic
			return ValType.I32;
		}
		if (op <= 0x8A) {
			return ValType.I64;
		}
		if (op <= 0x98) {
			return ValType.F32;
		}
		if (op <= 0xA6) {
			return ValType.F64;
		}
		return switch (op) {
			case 0xA7, 0xA8, 0xA9, 0xAA, 0xAB, 0xBC, 0xC0, 0xC1 -> ValType.I32;
			case 0xAC, 0xAD, 0xAE, 0xAF, 0xB0, 0xB1, 0xBD, 0xC2, 0xC3, 0xC4 -> ValType.I64;
			case 0xB2, 0xB3, 0xB4, 0xB5, 0xB6, 0xBE -> ValType.F32;
			default -> ValType.F64; // 0xB7-0xBB, 0xBF
		};
	}

	/** What a numeric instruction takes, each operand of the one type. */
	static ValType numericOperand(int op) {
		if (op <= 0x4F || op >= 0x67 && op <= 0x78) {
			return ValType.I32;
		}
		if (op <= 0x5A || op >= 0x79 && op <= 0x8A) {
			return ValType.I64;
		}
		if (op <= 0x60 || op >= 0x8B && op <= 0x98) {
			return ValType.F32;
		}
		if (op <= 0x66 || op >= 0x99 && op <= 0xA6) {
			return ValType.F64;
		}
		return switch (op) {
			case 0xAC, 0xAD, 0xB2, 0xB3, 0xB7, 0xB8, 0xBE, 0xC0, 0xC1 -> ValType.I32;
			case 0xA7, 0xB4, 0xB5, 0xB9, 0xBA, 0xBF, 0xC2, 0xC3, 0xC4 -> ValType.I64;
			case 0xA8, 0xA9, 0xAE, 0xAF, 0xBB, 0xBC -> ValType.F32;
			default -> ValType.F64; // 0xAA, 0xAB, 0xB0, 0xB1, 0xB6, 0xBD
		};
	}

	/**
	 * What an instruction takes.
	 * @param in an instruction that opens no block and names none
	 * @return a type an operand
	 */
	List<ValType> takes(Instr in) {
		int op = in.op;
		if (op >= 0x45 && op <= 0xC4) {
			return Collections.nCopies(WasmCodeModel.numericPops(op), numericOperand(op));
		}
		if (op >= 0x28 && op <= 0x35) { // the loads
			return List.of(ValType.I32);
		}
		if (op >= 0x36 && op <= 0x3E) { // the stores
			return List.of(ValType.I32, switch (op) {
				case 0x36, 0x3A, 0x3B -> ValType.I32;
				case 0x38 -> ValType.F32;
				case 0x39 -> ValType.F64;
				default -> ValType.I64;
			});
		}
		return switch (op) {
			case Instruction.CALL -> this.types.func(this.functionTypes[(int) in.a]).params();
			case Instruction.CALL_REF -> with(this.types.func((int) in.a), nullable((int) in.a));
			case Instruction.CALL_INDIRECT -> with(this.types.func((int) in.a), ValType.I32);
			case Instruction.SET_GLOBAL -> List.of(this.globals.get((int) in.a).type());
			case Instruction.TABLE_GET, Instruction.GROW_MEMORY -> List.of(ValType.I32);
			case Instruction.SELECT -> List.of(UNKNOWN, UNKNOWN, ValType.I32);
			case Instruction.REF_EQ -> List.of(EQREF, EQREF);
			case Instruction.MISC_PREFIX -> switch (in.sub) {
				case 0x00, 0x01, 0x04, 0x05 -> List.of(ValType.F32); // trunc_sat
				case 0x02, 0x03, 0x06, 0x07 -> List.of(ValType.F64);
				default -> List.of(ValType.I32, ValType.I32, ValType.I32); // memory.copy,
																			// fill
			};
			case Instruction.GC_PREFIX -> gcTakes(in);
			default -> {
				int[] effect = Objects.requireNonNull(WasmStackHeights.effect(in, this.types, this.functionTypes));
				yield Collections.nCopies(effect[0], UNKNOWN);
			}
		};
	}

	private List<ValType> gcTakes(Instr in) {
		ValType on = nullable((int) in.a);
		return switch (in.sub) {
			case 0x00 -> fields(in).stream().map(WasmStackTypes::unpacked).toList(); // struct.new
			case 0x01 -> List.of(); // struct.new_default
			case 0x02, 0x03, 0x04 -> List.of(on); // struct.get
			case 0x05 -> List.of(on, unpacked(fields(in).get((int) in.b))); // struct.set
			case 0x06 -> List.of(element(in), ValType.I32); // array.new
			case 0x07 -> List.of(ValType.I32); // array.new_default
			case 0x08 -> Collections.nCopies((int) in.b, element(in)); // array.new_fixed
			case 0x0B, 0x0C, 0x0D -> List.of(on, ValType.I32); // array.get
			case 0x0E -> List.of(on, ValType.I32, element(in)); // array.set
			case 0x0F -> List.of(nullable(WasmCodeModel.HEAP_ARRAY)); // array.len
			case 0x10 -> List.of(on, ValType.I32, element(in), ValType.I32); // array.fill
			case 0x11 -> List.of(on, ValType.I32, nullable((int) in.b), ValType.I32, ValType.I32); // array.copy
			case 0x1C -> List.of(ValType.I32); // ref.i31
			case 0x1D, 0x1E -> List.of(nullable(WasmCodeModel.HEAP_I31)); // i31.get
			default -> List.of(UNKNOWN); // ref.test, ref.cast
		};
	}

	/**
	 * What an instruction leaves.
	 * @param in an instruction that opens no block and names none
	 * @return a type a value
	 */
	List<ValType> gives(Instr in) {
		int op = in.op;
		if (op >= 0x45 && op <= 0xC4) {
			return List.of(numericResult(op));
		}
		if (op >= 0x28 && op <= 0x35) { // the loads
			return List.of(op == 0x28 || op >= 0x2C && op <= 0x2F ? ValType.I32
					: op == 0x2A ? ValType.F32 : op == 0x2B ? ValType.F64 : ValType.I64);
		}
		return switch (op) {
			case Instruction.CALL -> this.types.func(this.functionTypes[(int) in.a]).results();
			case Instruction.CALL_REF, Instruction.CALL_INDIRECT -> this.types.func((int) in.a).results();
			case Instruction.GET_GLOBAL -> List.of(this.globals.get((int) in.a).type());
			case Instruction.I32_CONST, Instruction.CURRENT_MEMORY, Instruction.GROW_MEMORY, Instruction.REF_IS_NULL,
					Instruction.REF_EQ ->
				List.of(ValType.I32);
			case Instruction.I64_CONST -> List.of(ValType.I64);
			case Instruction.F32_CONST -> List.of(ValType.F32);
			case Instruction.F64_CONST -> List.of(ValType.F64);
			case Instruction.REF_NULL -> List.of(nullable((int) in.a));
			case Instruction.REF_FUNC -> List.of(exact(this.functionTypes[(int) in.a]));
			case Instruction.MISC_PREFIX ->
				in.sub <= 0x03 ? List.of(ValType.I32) : in.sub <= 0x07 ? List.of(ValType.I64) : List.of();
			case Instruction.GC_PREFIX -> gcGives(in);
			default -> {
				int[] effect = Objects.requireNonNull(WasmStackHeights.effect(in, this.types, this.functionTypes));
				yield Collections.nCopies(effect[1], UNKNOWN);
			}
		};
	}

	private List<ValType> gcGives(Instr in) {
		return switch (in.sub) {
			case 0x00, 0x01, 0x06, 0x07, 0x08, 0x16 -> List.of(exact((int) in.a)); // struct.new,
																					// array.new,
																					// ref.cast
			case 0x02, 0x03, 0x04 -> List.of(unpacked(fields(in).get((int) in.b))); // struct.get
			case 0x05, 0x0E, 0x10, 0x11 -> List.of(); // struct.set, array.set, fill, copy
			case 0x0B, 0x0C, 0x0D -> List.of(element(in)); // array.get
			case 0x0F, 0x14, 0x15, 0x1D, 0x1E -> List.of(ValType.I32); // array.len,
																		// ref.test,
																		// i31.get
			case 0x17 -> List.of(nullable((int) in.a)); // ref.cast null
			case 0x1C -> List.of(exact(WasmCodeModel.HEAP_I31)); // ref.i31
			default -> List.of(UNKNOWN);
		};
	}

	private static List<ValType> with(FuncType callee, ValType last) {
		List<ValType> takes = new ArrayList<>(callee.params());
		takes.add(last);
		return takes;
	}

	private List<FieldType> fields(Instr in) {
		TypeDef def = this.types.types().get((int) in.a);
		if (def instanceof StructType struct) {
			return struct.fields();
		}
		throw new IllegalStateException("WasmStackTypes: type " + in.a + " is not a struct");
	}

	private ValType element(Instr in) {
		TypeDef def = this.types.types().get((int) in.a);
		if (def instanceof ArrayType array) {
			return unpacked(array.elem());
		}
		throw new IllegalStateException("WasmStackTypes: type " + in.a + " is not an array");
	}

}
