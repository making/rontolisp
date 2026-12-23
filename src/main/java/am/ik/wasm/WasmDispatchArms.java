package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import org.jspecify.annotations.Nullable;

/**
 * The arms of a body's dispatches that are the same but for one operand, one arm that
 * reads the operand by the key: what {@link WasmKeyedConstants} and
 * {@link WasmKeyedFunctions} do, each with its table.
 * <p>
 * An arm is taken where the table's labels alone come to it, so that the index is one of
 * its keys, where it runs straight to a transfer, and where another arm differs from it
 * in that operand alone. In place of the arms gone stands a trap; their blocks, which no
 * branch names, are {@link WasmUntargetedBlocks}' to take. A table left with one arm but
 * the default's is a comparison.
 */
final class WasmDispatchArms {

	/** The most instructions of an arm that is compared. */
	private static final int MAX_ARM = 32;

	/** An arm's block and end, which go with it. */
	private static final int BLOCK_BYTES = 3;

	/** The operands a table can hold. */
	interface Operands {

		/**
		 * What an instruction is but for its operand.
		 * @param in the instruction
		 * @return the rest of it, or null where a table holds no operand of it
		 */
		@Nullable String without(Instr in);

		/**
		 * The bytes reading the operand by the key makes an instruction.
		 * @param in the instruction
		 * @return their count
		 */
		int readBytes(Instr in);

	}

	/** What writes an instruction whose operand a table holds. */
	interface Read {

		/**
		 * @param in the instruction as it stood
		 * @param index the local holding the key
		 * @return its bytes
		 */
		byte[] written(Instr in, int index);

	}

	/** An arm: its block, the instructions behind that block's end, its keys. */
	record Arm(int block, int from, int to, List<Integer> keys) {
	}

	/** An arm's operand, by its instruction. */
	private record Operand(Arm arm, int at) {
	}

	/**
	 * A dispatch, the arms the same but for an operand one.
	 *
	 * @param branch the {@code br_table}'s instruction
	 * @param labels its labels, each arm gone the one kept of its kind
	 * @param gone the arms gone
	 * @param kept the instructions whose operand is read, one an arm kept
	 * @param operands the operand of every key of the arms taken
	 * @param arms how many arms that is
	 * @param of how many the dispatch has
	 * @param saved the bytes fewer, beside what the table takes
	 */
	record Site(int branch, int[] labels, List<Arm> gone, Set<Integer> kept, NavigableMap<Integer, Integer> operands,
			int arms, int of, int saved) {
	}

	private final byte[] entry;

	private final Operands operands;

	private final List<Instr> code;

	private final int[] parents;

	// The one instruction naming a block, -1 for none and -2 for several.
	private final int[] namers;

	private WasmDispatchArms(byte[] entry, TypeSection types, Operands operands) {
		this.entry = entry;
		this.operands = operands;
		this.code = WasmCodeModel.decode(entry, types).code();
		this.parents = WasmCodeModel.parents(this.code);
		this.namers = new int[this.code.size()];
		Arrays.fill(this.namers, -1);
		for (int i = 0; i < this.code.size(); i++) {
			Instr in = this.code.get(i);
			if (in.op == Instruction.BR || in.op == Instruction.BR_IF || in.isCastBranch()) {
				named((int) in.a, i);
			}
			else if (in.op == Instruction.BR_TABLE) {
				for (int label : Objects.requireNonNull(in.labels)) {
					named(label, i);
				}
			}
			else if (in.op == Instruction.TRY_TABLE) {
				for (WasmCodeModel.Catch each : Objects.requireNonNull(in.catches)) {
					named(each.label(), i);
				}
			}
		}
	}

	private void named(int label, int by) {
		int block = WasmCodeModel.target(this.parents, by, label);
		if (block >= 0) {
			this.namers[block] = this.namers[block] == -1 || this.namers[block] == by ? by : -2;
		}
	}

	/**
	 * The dispatches with arms to make one.
	 * @param entries the module's bodies
	 * @param types its types
	 * @param operands what a table can hold
	 * @return a body's each, in order
	 */
	static List<List<Site>> sites(List<byte[]> entries, TypeSection types, Operands operands) {
		List<List<Site>> sites = new ArrayList<>(Collections.nCopies(entries.size(), List.of()));
		WasmParallel.forEach(entries.size(), WasmParallel.threads(), d -> {
			if (WasmTabledArms.mayDispatch(entries.get(d))) {
				try {
					sites.set(d, new WasmDispatchArms(entries.get(d), types, operands).sites());
				}
				catch (RuntimeException ex) {
					// A body outside the code model's subset stays as it is.
				}
			}
		});
		return sites;
	}

	/**
	 * A body with the arms of its dispatches one, each dispatch's index in a local of its
	 * own.
	 * @param entry the body
	 * @param types the module's types
	 * @param params how many parameters the function has
	 * @param sites the dispatches, each with what reads its operands
	 * @return the body
	 */
	static byte[] rewritten(byte[] entry, TypeSection types, int params, Map<Site, Read> sites) {
		Body body = WasmCodeModel.decode(entry, types);
		List<Instr> code = body.code();
		List<ValType> locals = new ArrayList<>(body.locals());
		byte @Nullable [][] instead = new byte @Nullable [code.size()][];
		sites.forEach((site, read) -> {
			int index = params + locals.size();
			locals.add(ValType.I32);
			instead[site.branch()] = selector(index, site.labels());
			site.kept().forEach(at -> instead[at] = read.written(code.get(at), index));
			// a trap where an arm went: its transfer ended the block around it
			site.gone().forEach(arm -> {
				Arrays.fill(instead, arm.from(), arm.to(), new byte[0]);
				instead[arm.from()] = new byte[] { Instruction.UNREACHABLE };
			});
		});
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmCodeModel.writeLocals(out, locals);
		for (int i = 0; i < instead.length; i++) {
			byte @Nullable [] other = instead[i];
			if (other != null) {
				WasmSections.writeRaw(out, other);
			}
			else {
				out.write(entry, code.get(i).start, code.get(i).end - code.get(i).start);
			}
		}
		return out.toByteArray();
	}

	// The table over the index a local keeps, a comparison where it has one arm but the
	// default's.
	private static byte[] selector(int index, int[] labels) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(Instruction.TEE_LOCAL);
		WasmSections.writeU(out, index);
		int n = labels.length - 1;
		if (Arrays.stream(labels, 0, n).allMatch(label -> label == labels[0])) {
			out.write(Instruction.I32_CONST);
			WasmSections.writeS(out, n);
			out.write(Instruction.I32_LT_U);
			out.write(Instruction.BR_IF);
			WasmSections.writeU(out, labels[0]);
			out.write(Instruction.BR);
			WasmSections.writeU(out, labels[n]);
		}
		else {
			out.write(Instruction.BR_TABLE);
			WasmSections.writeU(out, n);
			for (int label : labels) {
				WasmSections.writeU(out, label);
			}
		}
		return out.toByteArray();
	}

	private List<Site> sites() {
		List<Site> sites = new ArrayList<>();
		for (int i = 0; i < this.code.size(); i++) {
			@Nullable Site site = this.code.get(i).op == Instruction.BR_TABLE ? site(i) : null;
			if (site != null) {
				sites.add(site);
			}
		}
		return sites;
	}

	private @Nullable Site site(int branch) {
		int[] labels = Objects.requireNonNull(this.code.get(branch).labels);
		int n = labels.length - 1;
		if (n < WasmTabledArms.MIN_LABELS) {
			return null;
		}
		int otherwise = WasmCodeModel.target(this.parents, branch, labels[n]);
		Map<Integer, List<Integer>> keys = new LinkedHashMap<>();
		for (int key = 0; key < n; key++) {
			keys.computeIfAbsent(WasmCodeModel.target(this.parents, branch, labels[key]), x -> new ArrayList<>())
				.add(key);
		}
		// The arms' operands by what the arm is but for it.
		Map<String, List<Operand>> kinds = new LinkedHashMap<>();
		keys.forEach((block, of) -> {
			@Nullable Arm arm = block < 0 || block == otherwise || this.namers[block] != branch ? null : arm(block, of);
			for (int i = arm == null ? 0 : arm.from(); arm != null && i < arm.to(); i++) {
				@Nullable String kind = spelledWithout(arm, i);
				if (kind != null) {
					kinds.computeIfAbsent(kind, x -> new ArrayList<>()).add(new Operand(arm, i));
				}
			}
		});
		// An arm of several operands is of the kind of the most arms.
		List<List<Operand>> ordered = new ArrayList<>(kinds.values());
		ordered.sort(Comparator.comparingInt((List<Operand> kind) -> -kind.size()));
		Set<Integer> chosen = new HashSet<>();
		List<List<Operand>> taken = new ArrayList<>();
		int saved = 0;
		for (List<Operand> kind : ordered) {
			List<Operand> members = kind.stream().filter(o -> !chosen.contains(o.arm().block())).toList();
			int saves = saves(members);
			if (saves > 0 && members.stream().anyMatch(o -> beginsBare(o.arm()))) {
				saved += saves;
				taken.add(members);
				members.forEach(o -> chosen.add(o.arm().block()));
			}
		}
		if (taken.isEmpty()) {
			return null;
		}
		int[] renamed = labels.clone();
		List<Arm> gone = new ArrayList<>();
		Set<Integer> kept = new HashSet<>();
		NavigableMap<Integer, Integer> held = new TreeMap<>();
		for (List<Operand> kind : taken) {
			// The innermost arm is the one kept, its label the shortest.
			Operand one = Collections.max(kind, Comparator.comparingInt(o -> o.arm().block()));
			kept.add(one.at());
			int label = WasmCodeModel.label(this.parents, branch, one.arm().block());
			for (Operand operand : kind) {
				if (operand != one) {
					gone.add(operand.arm());
				}
				for (int key : operand.arm().keys()) {
					renamed[key] = label;
					held.put(key, value(operand));
				}
			}
		}
		return new Site(branch, renamed, gone, kept, held, chosen.size(), keys.size(), saved);
	}

	private int value(Operand operand) {
		return (int) this.code.get(operand.at()).a;
	}

	// Whether an arm begins with nothing on the stack of the frame it stands in but what
	// its block hands on, so that what its kind does reads nothing else.
	private boolean beginsBare(Arm arm) {
		int frame = this.parents[arm.block()];
		return frame == arm.block() - 1
				&& (frame < 0 ? List.of() : type(frame).params()).equals(type(arm.block()).params());
	}

	private BlockType type(int opener) {
		return Objects.requireNonNull(this.code.get(opener).blockType);
	}

	// What the arms of one kind are fewer bytes by where they are one: arms of one
	// operand are one as they stand.
	private int saves(List<Operand> members) {
		Set<Integer> values = new HashSet<>();
		int saves = 0;
		for (Operand operand : members) {
			if (values.add(value(operand))) {
				saves += bytes(operand.arm()) + BLOCK_BYTES;
			}
		}
		if (values.size() < 2) {
			return 0;
		}
		Instr one = this.code.get(members.get(0).at());
		return saves
				- (bytes(members.get(0).arm()) - (one.end - one.start) + this.operands.readBytes(one) + BLOCK_BYTES);
	}

	private int bytes(Arm arm) {
		return this.code.get(arm.to() - 1).end - this.code.get(arm.from()).start;
	}

	// The arm behind a block, where branches alone come to it, its block hands on what it
	// takes, and it runs straight to a transfer.
	private @Nullable Arm arm(int block, List<Integer> keys) {
		Instr opener = this.code.get(block);
		if (opener.op != Instruction.BLOCK || !type(block).params().equals(type(block).results())
				|| !this.code.get(opener.match - 1).transfers()) {
			return null;
		}
		int from = opener.match + 1;
		int to = from;
		while (to < this.code.size() && !this.code.get(to).transfers()) {
			Instr in = this.code.get(to);
			if (in.isOpener() || in.op == Instruction.END || in.op == Instruction.ELSE || to - from == MAX_ARM) {
				return null;
			}
			to++;
		}
		int behind = this.code.get(to + 1).op;
		return behind == Instruction.END || behind == Instruction.ELSE ? new Arm(block, from, to + 1, keys) : null;
	}

	// What an arm is but for one operand, a branch by the block it names; null where that
	// is no operand of a table's or the arm names blocks another way.
	private @Nullable String spelledWithout(Arm arm, int operand) {
		@Nullable String without = this.operands.without(this.code.get(operand));
		if (without == null) {
			return null;
		}
		StringBuilder key = new StringBuilder();
		// what the arms find on the stack
		key.append(type(arm.block()).results());
		for (int i = arm.from(); i < arm.to(); i++) {
			Instr in = this.code.get(i);
			if (i == operand) {
				key.append('o').append((char) without.length()).append(without);
			}
			else if (in.op == Instruction.BR || in.op == Instruction.BR_IF) {
				int target = WasmCodeModel.target(this.parents, i, (int) in.a);
				key.append('b').append((char) in.op).append((char) (target >>> 16)).append((char) target);
			}
			else if (in.op == Instruction.BR_TABLE || in.isCastBranch()) {
				return null;
			}
			else {
				// an instruction's length in front of its bytes: no two spellings read
				// alike
				key.append('n')
					.append((char) (in.end - in.start))
					.append(new String(this.entry, in.start, in.end - in.start, StandardCharsets.ISO_8859_1));
			}
		}
		return key.toString();
	}

}
