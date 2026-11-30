package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

import am.ik.wasm.WasmCodeModel.Instr;

/**
 * Language-independent placement of the stores that keep locals MIRRORED. A function that
 * can leave in the middle of its body and be entered again where it left -- a resumable
 * body's suspension -- keeps the locals it must find again in slots outside its frame,
 * one per local, and reads them back when it is entered. A mirrored local's slot must
 * hold the local's value at every point where the function may leave in the middle: its
 * SITES, each with the locals still read after it. There are two ways to keep it so:
 * store the local at each of its sites, or after each of its writes, after which its slot
 * holds its value wherever it is. Which takes fewer bytes is a matter of how many sites
 * need the local against how many writes it has, which only the complete body answers; so
 * the emitter claims the sites and the store, and this pass decides per local and inserts
 * the stores.
 * <p>
 * A local is stored after its writes when it has fewer writes than sites and none of them
 * is inside a loop: a site's store runs when the function leaves, a write's every time
 * the write runs, so a write a loop repeats would buy bytes with time. Nor when a write
 * of it is inside the block of a carry ({@link WasmCarriedLocals}) that carries it: a
 * carry's write-back is no write -- it puts back the value its push took, which the slot
 * holds as long as the block writes the local nowhere -- so a write inside would leave
 * the slot ahead of the local. The store after the write that takes a carried block's
 * result goes behind the write-back, which has to follow that write directly.
 * <p>
 * Every branch names a label rather than an offset, so inserting instructions moves no
 * branch; the caller moves the byte offsets it holds into the code through the
 * placement's two maps. The emitter this serves and what it is worth: rontolisp's
 * {@code .kb/async-await.md}, "What a suspend site costs".
 */
public final class WasmMirroredLocals {

	private WasmMirroredLocals() {
	}

	/**
	 * A point where the function may leave in the middle.
	 *
	 * @param offset the byte offset in the code where the site's stores go: an
	 * instruction boundary
	 * @param locals the locals whose slots must hold their values there
	 */
	public record Site(int offset, int[] locals) {
	}

	/**
	 * Where the stores went.
	 *
	 * @param code the code with its stores
	 * @param writeThrough the locals stored after their writes, so never at a site; a
	 * write the caller makes outside the code must be followed by the store too
	 * @param start where the first byte of an instruction of the old code went: behind
	 * the stores inserted in front of it
	 * @param end where the first byte after an instruction of the old code went: in front
	 * of the stores inserted behind it
	 */
	public record Placement(byte[] code, BitSet writeThrough, IntUnaryOperator start, IntUnaryOperator end) {
	}

	/**
	 * Decides where each local of a site is stored, and inserts the stores.
	 * @param code a function's instructions, its {@code end} included, without the locals
	 * vector
	 * @param sites the points where it may leave, in any order
	 * @param carries the code's carries, as byte offsets in {@code code}
	 * @param writesElsewhere per local, the writes the caller makes of it outside the
	 * code (shorter than the highest local means none past its end)
	 * @param store the instructions that store a local in its slot, which leave the stack
	 * as they found it
	 * @return the placement
	 */
	public static Placement place(byte[] code, List<Site> sites, List<WasmCarriedLocals.Carry> carries,
			int[] writesElsewhere, IntFunction<byte[]> store) {
		if (sites.isEmpty()) {
			return new Placement(code, new BitSet(), offset -> offset, offset -> offset);
		}
		// The decoder reads a code entry: an empty locals vector in front, so every
		// decoded offset is one past the code's own.
		byte[] entry = new byte[code.length + 1];
		System.arraycopy(code, 0, entry, 1, code.length);
		List<Instr> instrs = WasmCodeModel.decodeStructure(entry).code();
		int[] starts = new int[instrs.size()];
		for (int i = 0; i < starts.length; i++) {
			starts[i] = instrs.get(i).start - 1;
		}
		int[] sitesOf = new int[0];
		for (Site site : sites) {
			for (int local : site.locals()) {
				if (local >= sitesOf.length) {
					sitesOf = Arrays.copyOf(sitesOf, Math.max(local + 1, sitesOf.length * 2));
				}
				sitesOf[local]++;
			}
		}
		Writes writes = Writes.of(instrs, starts, carries, sitesOf.length);
		BitSet writeThrough = new BitSet();
		for (int local = 0; local < sitesOf.length; local++) {
			int elsewhere = local < writesElsewhere.length ? writesElsewhere[local] : 0;
			if (sitesOf[local] > 0 && !writes.atSites.get(local) && writes.count[local] + elsewhere < sitesOf[local]) {
				writeThrough.set(local);
			}
		}
		List<Insertion> insertions = new ArrayList<>();
		for (Site site : sites) {
			ByteArrayOutputStream stores = new UnsynchronizedByteArrayOutputStream();
			for (int local : site.locals()) {
				if (!writeThrough.get(local)) {
					stores.writeBytes(store.apply(local));
				}
			}
			if (stores.size() > 0) {
				insertions.add(new Insertion(site.offset(), stores.toByteArray()));
			}
		}
		for (int w = 0; w < writes.size(); w++) {
			int local = writes.local(w);
			if (writeThrough.get(local)) {
				insertions.add(new Insertion(writes.storeAt(w), store.apply(local)));
			}
		}
		return insert(code, insertions, writeThrough);
	}

	/** Bytes to insert at an offset of the code. */
	private record Insertion(int offset, byte[] bytes) {
	}

	private static Placement insert(byte[] code, List<Insertion> insertions, BitSet writeThrough) {
		insertions.sort(Comparator.comparingInt(Insertion::offset));
		int count = insertions.size();
		int[] at = new int[count];
		// before[i]: the bytes inserted ahead of insertion i.
		int[] before = new int[count + 1];
		int total = 0;
		for (int i = 0; i < count; i++) {
			at[i] = insertions.get(i).offset();
			before[i] = total;
			total += insertions.get(i).bytes().length;
		}
		before[count] = total;
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(code.length + total);
		int copied = 0;
		for (Insertion insertion : insertions) {
			out.write(code, copied, insertion.offset() - copied);
			out.writeBytes(insertion.bytes());
			copied = insertion.offset();
		}
		out.write(code, copied, code.length - copied);
		IntUnaryOperator start = offset -> offset + before[upperBound(at, offset)];
		IntUnaryOperator end = offset -> offset + before[lowerBound(at, offset)];
		return new Placement(out.toByteArray(), writeThrough, start, end);
	}

	// The number of points at or below the offset.
	private static int upperBound(int[] at, int offset) {
		int lo = 0;
		int hi = at.length;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (at[mid] <= offset) {
				lo = mid + 1;
			}
			else {
				hi = mid;
			}
		}
		return lo;
	}

	// The number of points below the offset.
	private static int lowerBound(int[] at, int offset) {
		int lo = 0;
		int hi = at.length;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (at[mid] < offset) {
				lo = mid + 1;
			}
			else {
				hi = mid;
			}
		}
		return lo;
	}

	/**
	 * The writes of the code that count: every {@code local.set} and {@code local.tee}
	 * but a carry's write-back, each with where a store behind it goes; per local, how
	 * many, and whether one of them keeps the local's stores at its sites.
	 */
	private static final class Writes {

		/** Per write, its local and the offset a store behind it goes to. */
		private final List<int[]> found = new ArrayList<>();

		final int[] count;

		/**
		 * The locals with a write inside a loop or inside a block that carries them.
		 */
		final BitSet atSites = new BitSet();

		private Writes(int locals) {
			this.count = new int[locals];
		}

		static Writes of(List<Instr> instrs, int[] starts, List<WasmCarriedLocals.Carry> carries, int locals) {
			Writes writes = new Writes(locals);
			int n = instrs.size();
			boolean[] writeBack = new boolean[n];
			// A store behind the write that ends where a write-back begins goes behind
			// the write-back: the write-back's first instruction to its end.
			int[] behind = new int[n];
			Arrays.fill(behind, -1);
			// Per carried block's opener, the carry whose push is in front of it.
			int[] carryAt = new int[n];
			Arrays.fill(carryAt, -1);
			int[] pushFrom = new int[carries.size()];
			int[] blockOf = new int[carries.size()];
			for (int k = 0; k < carries.size(); k++) {
				WasmCarriedLocals.Carry carry = carries.get(k);
				int push = index(starts, carry.pushStart());
				int block = index(starts, carry.pushEnd());
				int pop = index(starts, carry.popStart());
				int popEnd = index(starts, carry.popEnd());
				if (push < 0 || block < 0 || pop < 0 || popEnd < 0) {
					throw new IllegalStateException(
							"WasmMirroredLocals: " + carry + " does not start and end at instruction boundaries");
				}
				for (int i = pop; i < popEnd; i++) {
					writeBack[i] = true;
				}
				behind[pop] = carry.popEnd();
				pushFrom[k] = push;
				blockOf[k] = block;
				carryAt[block] = k;
			}
			// Per local, how many open blocks carry it; per open construct, the carry
			// whose block it is, or -1.
			int[] carried = new int[locals];
			int loops = 0;
			int[] openers = new int[16];
			int[] openCarries = new int[16];
			int depth = 0;
			for (int i = 0; i < n; i++) {
				Instr in = instrs.get(i);
				if (in.isOpener()) {
					if (depth == openers.length) {
						openers = Arrays.copyOf(openers, depth * 2);
						openCarries = Arrays.copyOf(openCarries, depth * 2);
					}
					openers[depth] = in.op;
					openCarries[depth++] = carryAt[i];
					if (in.op == Instruction.LOOP) {
						loops++;
					}
					if (carryAt[i] >= 0) {
						carry(instrs, pushFrom[carryAt[i]], i, carried, 1);
					}
				}
				else if (in.op == Instruction.END && depth > 0) {
					depth--;
					if (openers[depth] == Instruction.LOOP) {
						loops--;
					}
					int k = openCarries[depth];
					if (k >= 0) {
						carry(instrs, pushFrom[k], blockOf[k], carried, -1);
					}
				}
				// A write-back puts back what the push took, which the slot holds.
				if (!isWrite(in) || writeBack[i]) {
					continue;
				}
				int local = (int) in.a;
				if (local >= locals) {
					continue;
				}
				writes.count[local]++;
				if (loops > 0 || carried[local] > 0) {
					writes.atSites.set(local);
				}
				int storeAt = i + 1 < n && behind[i + 1] >= 0 ? behind[i + 1] : in.end - 1;
				writes.found.add(new int[] { local, storeAt });
			}
			return writes;
		}

		// Counts the locals a push takes in front of its block as carried, or no longer.
		private static void carry(List<Instr> instrs, int push, int block, int[] carried, int delta) {
			for (int i = push; i < block; i++) {
				int local = (int) instrs.get(i).a;
				if (local < carried.length) {
					carried[local] += delta;
				}
			}
		}

		int size() {
			return this.found.size();
		}

		int local(int write) {
			return this.found.get(write)[0];
		}

		int storeAt(int write) {
			return this.found.get(write)[1];
		}

		private static boolean isWrite(Instr in) {
			return in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL;
		}

		// The instruction starting at this offset, or -1 when none does.
		private static int index(int[] starts, int offset) {
			int i = Arrays.binarySearch(starts, offset);
			return i >= 0 ? i : -1;
		}

	}

}
