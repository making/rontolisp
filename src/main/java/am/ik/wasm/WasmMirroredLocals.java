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
 * the write runs, so a write a loop repeats would buy bytes with time.
 * <p>
 * Every branch names a label rather than an offset, so inserting instructions moves no
 * branch; the caller moves the byte offsets it holds into the code through the
 * placement's map. The emitter this serves and what it is worth: rontolisp's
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
	 * @param moved where a byte of the old code went, by its offset
	 */
	public record Placement(byte[] code, BitSet writeThrough, IntUnaryOperator moved) {
	}

	/**
	 * Decides where each local of a site is stored, and inserts the stores.
	 * @param code a function's instructions, its {@code end} included, without the locals
	 * vector
	 * @param sites the points where it may leave, in any order
	 * @param writesElsewhere per local, the writes the caller makes of it outside the
	 * code (shorter than the highest local means none past its end)
	 * @param store the instructions that store a local in its slot, which leave the stack
	 * as they found it
	 * @return the placement
	 */
	public static Placement place(byte[] code, List<Site> sites, int[] writesElsewhere, IntFunction<byte[]> store) {
		if (sites.isEmpty()) {
			return new Placement(code, new BitSet(), offset -> offset);
		}
		// The decoder reads a code entry: an empty locals vector in front, so every
		// decoded offset is one past the code's own.
		byte[] entry = new byte[code.length + 1];
		System.arraycopy(code, 0, entry, 1, code.length);
		List<Instr> instrs = WasmCodeModel.decodeStructure(entry).code();
		int[] sitesOf = new int[0];
		for (Site site : sites) {
			for (int local : site.locals()) {
				if (local >= sitesOf.length) {
					sitesOf = Arrays.copyOf(sitesOf, Math.max(local + 1, sitesOf.length * 2));
				}
				sitesOf[local]++;
			}
		}
		Writes writes = Writes.of(instrs, sitesOf.length);
		BitSet writeThrough = new BitSet();
		for (int local = 0; local < sitesOf.length; local++) {
			int elsewhere = local < writesElsewhere.length ? writesElsewhere[local] : 0;
			if (sitesOf[local] > 0 && !writes.repeated.get(local) && writes.count[local] + elsewhere < sitesOf[local]) {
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
		return new Placement(out.toByteArray(), writeThrough, offset -> offset + before[upperBound(at, offset)]);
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

	/**
	 * The writes of the code -- every {@code local.set} and {@code local.tee}, each with
	 * where a store behind it goes; per local, how many, and whether a loop repeats one.
	 */
	private static final class Writes {

		/** Per write, its local and the offset a store behind it goes to. */
		private final List<int[]> found = new ArrayList<>();

		final int[] count;

		/** The locals with a write inside a loop. */
		final BitSet repeated = new BitSet();

		private Writes(int locals) {
			this.count = new int[locals];
		}

		static Writes of(List<Instr> instrs, int locals) {
			Writes writes = new Writes(locals);
			int loops = 0;
			int[] openers = new int[16];
			int depth = 0;
			for (Instr in : instrs) {
				if (in.isOpener()) {
					if (depth == openers.length) {
						openers = Arrays.copyOf(openers, depth * 2);
					}
					openers[depth++] = in.op;
					if (in.op == Instruction.LOOP) {
						loops++;
					}
				}
				else if (in.op == Instruction.END && depth > 0) {
					if (openers[--depth] == Instruction.LOOP) {
						loops--;
					}
				}
				else if (in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL) {
					int local = (int) in.a;
					if (local < locals) {
						writes.count[local]++;
						if (loops > 0) {
							writes.repeated.set(local);
						}
						writes.found.add(new int[] { local, in.end - 1 });
					}
				}
			}
			return writes;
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

	}

}
