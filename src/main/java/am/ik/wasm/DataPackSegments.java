package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * The data-segment reading, span choice and rewriting {@code WasmDataPack} and
 * {@code WasmHuffmanDataPack} share: which active segments are packed, how their codes
 * name them afterwards, and the passive bytes that stay.
 */
final class DataPackSegments {

	/**
	 * The least a pack must save (raw bytes, decoder included). A floor of 16 KiB made
	 * any shrink of the data that left a module just under it stop packing and grow the
	 * module by the whole unpacked image (httpbin 2026-12-22).
	 */
	static final int MIN_SAVING = 1024;

	/** A gap of this many bytes between active segments splits them into runs. */
	static final int CLUSTER_GAP = 65536;

	private DataPackSegments() {
	}

	/** One data segment: its mode, where an active one is written, and its bytes. */
	record Segment(boolean active, int offset, byte[] bytes) {
	}

	/**
	 * The span packed: the run of active segments no gap of {@link #CLUSTER_GAP} or more
	 * interrupts holding the most bytes. A gap inside it is written as the zeros it held;
	 * one outside it is never written, so the decoder touches no byte another module
	 * sharing an imported memory may have written meanwhile (a component's adapter keeps
	 * its own in the pages below the program's data).
	 * @return {lo, hi}, or null when no segment is active
	 */
	static int @Nullable [] cluster(List<Segment> segments) {
		List<int[]> ranges = new ArrayList<>();
		for (Segment s : segments) {
			if (s.active() && s.bytes().length > 0) {
				ranges.add(new int[] { s.offset(), s.offset() + s.bytes().length });
			}
		}
		if (ranges.isEmpty()) {
			return null;
		}
		ranges.sort((a, b) -> Integer.compare(a[0], b[0]));
		int[] best = null;
		long bestBytes = -1;
		int lo = ranges.get(0)[0];
		int hi = ranges.get(0)[1];
		long bytes = 0;
		for (int[] r : ranges) {
			if (r[0] - hi >= CLUSTER_GAP) {
				if (bytes > bestBytes) {
					best = new int[] { lo, hi };
					bestBytes = bytes;
				}
				lo = r[0];
				hi = r[1];
				bytes = 0;
			}
			hi = Math.max(hi, r[1]);
			bytes += r[1] - r[0];
		}
		if (bytes > bestBytes) {
			best = new int[] { lo, hi };
		}
		return best;
	}

	static boolean inside(Segment s, int lo, int hi) {
		return s.active() && s.offset() >= lo && s.offset() + s.bytes().length <= hi;
	}

	static byte[] active(Segment s) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(out, 0);
		out.write(0x41);
		WasmSections.writeS(out, s.offset());
		out.write(0x0B);
		WasmSections.writeU(out, s.bytes().length);
		WasmSections.writeRaw(out, s.bytes());
		return out.toByteArray();
	}

	// Active mode-0 segments with an i32.const offset and passive ones; anything else is
	// left alone (null).
	static @Nullable List<Segment> parseData(byte[] payload) {
		int[] p = { 0 };
		int count = WasmSections.readU(payload, p);
		List<Segment> segments = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			int flags = WasmSections.readU(payload, p);
			int offset = 0;
			if (flags == 0) {
				if ((payload[p[0]++] & 0xff) != 0x41) {
					return null;
				}
				offset = WasmSections.readS(payload, p);
				if ((payload[p[0]++] & 0xff) != 0x0B) {
					return null;
				}
			}
			else if (flags != 1) {
				return null;
			}
			int len = WasmSections.readU(payload, p);
			segments.add(new Segment(flags == 0, offset, WasmSections.slice(payload, p[0], p[0] + len)));
			p[0] += len;
		}
		return segments;
	}

	// One code entry with every data index it names rewritten; the entry itself when it
	// names none, null when one names something outside the remapped passive segments.
	static byte @Nullable [] remapData(byte[] entry, int[] remap) {
		List<WasmSections.Ref> refs = WasmSections.scanFinishedBody(entry);
		boolean any = false;
		for (WasmSections.Ref r : refs) {
			if (r.kind() != WasmSections.RefKind.DATA) {
				continue;
			}
			if (r.index() < 0 || r.index() >= remap.length || remap[r.index()] < 0) {
				return null;
			}
			any = true;
		}
		if (!any) {
			return entry;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		int copied = 0;
		for (WasmSections.Ref r : refs) {
			if (r.kind() != WasmSections.RefKind.DATA) {
				continue;
			}
			WasmSections.writeRaw(out, WasmSections.slice(entry, copied, r.start()));
			WasmSections.writeU(out, remap[r.index()]);
			copied = r.end();
		}
		WasmSections.writeRaw(out, WasmSections.slice(entry, copied, entry.length));
		return out.toByteArray();
	}

	static byte[] passive(byte[] bytes) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(out, 1);
		WasmSections.writeU(out, bytes.length);
		WasmSections.writeRaw(out, bytes);
		return out.toByteArray();
	}

}
