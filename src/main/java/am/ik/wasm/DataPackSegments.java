package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

import am.ik.wasm.WasmCodeModel.TypeDef;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The data-segment reading, span choice and rewriting {@code WasmDataPack} and
 * {@code WasmHuffmanDataPack} share: which active segments are packed, how their codes
 * name them afterwards, and the passive bytes that stay.
 */
final class DataPackSegments {

	/**
	 * The least a pack must save (raw bytes, decoder included): what the decoder and a
	 * stream no compressor gains on make a small module larger under gzip. A module whose
	 * data shrinks to just under it stops packing and is larger by as much, so no higher.
	 */
	static final int MIN_SAVING = 256;

	/** A gap of this many bytes between active segments splits them into runs. */
	static final int CLUSTER_GAP = 65536;

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int SEC_DATA_COUNT = 12;

	private DataPackSegments() {
	}

	/**
	 * The memory a module's active segments of the packed span make: the segments applied
	 * in order over the span, a gap between them the zeros the memory held.
	 *
	 * @param module the module
	 * @param sections its sections
	 * @param segments its data segments
	 * @param lo the span's first address
	 * @param hi the address behind its last
	 * @param bytes the span's bytes
	 */
	record Image(byte[] module, List<Section> sections, List<Segment> segments, int lo, int hi, byte[] bytes) {

		/**
		 * The module to make of this one with the span's segments gone and {@code packed}
		 * a passive segment, the last.
		 */
		Rebuild rebuild(byte[] packed) {
			return new Rebuild(this, packed);
		}

	}

	/**
	 * The image a pack of the module packs.
	 * @param module a finished core module
	 * @return the image, or null where the module has no code, no active segment or a
	 * segment of a kind no pack reads
	 */
	static @Nullable Image image(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section dataSec = WasmSections.find(sections, SEC_DATA);
		if (WasmSections.find(sections, SEC_TYPE) == null || WasmSections.find(sections, SEC_FUNCTION) == null
				|| WasmSections.find(sections, SEC_CODE) == null || dataSec == null) {
			return null;
		}
		@Nullable List<Segment> segments = parseData(dataSec.payload());
		if (segments == null) {
			return null;
		}
		int @Nullable [] span = cluster(segments);
		if (span == null) {
			return null;
		}
		byte[] bytes = new byte[span[1] - span[0]];
		for (Segment s : segments) {
			if (inside(s, span[0], span[1])) {
				System.arraycopy(s.bytes(), 0, bytes, s.offset() - span[0], s.bytes().length);
			}
		}
		return new Image(module, sections, segments, span[0], span[1], bytes);
	}

	/**
	 * A packed module being made: the passive segments keep their order, compacted to the
	 * front, the active segments outside the span follow them and the packed one is last;
	 * every data index a body names is renumbered. The decoder's types are added behind
	 * the module's and its functions behind the module's, the first of them the start
	 * function.
	 */
	static final class Rebuild {

		private final Image image;

		private final List<byte[]> kept = new ArrayList<>();

		private final int[] remap;

		private final int types;

		private final TypeSection typeSection;

		private final List<byte[]> addedTypes = new ArrayList<>();

		private final int[] definedTypes;

		private final int imported;

		private final List<Integer> functionTypes = new ArrayList<>();

		private final List<byte[]> bodies = new ArrayList<>();

		private Rebuild(Image image, byte[] packed) {
			this.image = image;
			List<Segment> segments = image.segments();
			this.remap = new int[segments.size()];
			Arrays.fill(this.remap, -1);
			for (int i = 0; i < segments.size(); i++) {
				Segment s = segments.get(i);
				if (!s.active()) {
					this.remap[i] = this.kept.size();
					this.kept.add(passive(s.bytes()));
				}
			}
			for (Segment s : segments) {
				if (s.active() && !inside(s, image.lo(), image.hi())) {
					this.kept.add(active(s));
				}
			}
			this.kept.add(passive(packed));
			this.typeSection = WasmCodeModel.parseTypeSection(section(SEC_TYPE).payload());
			this.types = this.typeSection.count();
			this.definedTypes = WasmSections.parseFunctionSection(section(SEC_FUNCTION).payload());
			this.imported = WasmSections.importedFunctionCount(image.module());
		}

		private Section section(int id) {
			return java.util.Objects.requireNonNull(WasmSections.find(this.image.sections(), id));
		}

		/** The index of the packed segment. */
		int segment() {
			return this.kept.size() - 1;
		}

		/** The index the first function added takes. */
		int firstFunction() {
			return this.imported + this.definedTypes.length;
		}

		/** The start function the module has, or -1. */
		int start() {
			@Nullable Section startSec = WasmSections.find(this.image.sections(), SEC_START);
			return startSec == null ? -1 : WasmSections.readU(startSec.payload(), new int[] { 0 });
		}

		/**
		 * The first of the module's types the test takes, or the entry added.
		 * @param entry a type section entry, whole
		 * @param same whether a type of the module is that type
		 * @return the type's index
		 */
		int type(byte[] entry, Predicate<TypeDef> same) {
			for (int t = 0; t < this.types; t++) {
				if (same.test(this.typeSection.types().get(t))) {
					return t;
				}
			}
			return type(entry);
		}

		/** The index of a type added. */
		int type(byte[] entry) {
			this.addedTypes.add(entry);
			return this.types + this.addedTypes.size() - 1;
		}

		/** A function added behind the ones before. */
		void function(int type, byte[] body) {
			this.functionTypes.add(type);
			this.bodies.add(body);
		}

		/**
		 * The packed module, {@code start} its start function.
		 * @return the module, or the one packed where the pack saves less than
		 * {@link #MIN_SAVING} or a body names a segment of the span
		 */
		byte[] module(int start) {
			ByteArrayOutputStream data = new UnsynchronizedByteArrayOutputStream();
			WasmSections.writeU(data, this.kept.size());
			for (byte[] k : this.kept) {
				WasmSections.writeRaw(data, k);
			}
			int before = section(SEC_DATA).payload().length;
			int after = data.size() + 4 + this.bodies.stream().mapToInt(b -> b.length + 4).sum()
					+ this.addedTypes.stream().mapToInt(b -> b.length).sum();
			if (before - after < MIN_SAVING) {
				return this.image.module();
			}
			ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
			WasmSections.writeU(functions, this.definedTypes.length + this.bodies.size());
			for (int t : this.definedTypes) {
				WasmSections.writeU(functions, t);
			}
			for (int t : this.functionTypes) {
				WasmSections.writeU(functions, t);
			}
			ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
			List<byte[]> entries = WasmSections.parseCodeEntries(section(SEC_CODE).payload());
			WasmSections.writeU(code, entries.size() + this.bodies.size());
			for (byte[] entry : entries) {
				byte @Nullable [] rewritten = remapData(entry, this.remap);
				if (rewritten == null) {
					return this.image.module();
				}
				WasmSections.writeU(code, rewritten.length);
				WasmSections.writeRaw(code, rewritten);
			}
			for (byte[] body : this.bodies) {
				WasmSections.writeU(code, body.length);
				WasmSections.writeRaw(code, body);
			}
			ByteArrayOutputStream startPayload = new UnsynchronizedByteArrayOutputStream();
			WasmSections.writeU(startPayload, start);
			ByteArrayOutputStream dataCount = new UnsynchronizedByteArrayOutputStream();
			WasmSections.writeU(dataCount, this.kept.size());

			List<Section> rebuilt = new ArrayList<>();
			boolean startWritten = false;
			boolean countWritten = false;
			for (Section s : this.image.sections()) {
				int id = s.id();
				// The sections that follow the start section's slot, in the order the
				// binary format fixes: element (9), data count (12), code (10), data
				// (11).
				if (!startWritten && (id == SEC_ELEMENT || id == SEC_DATA_COUNT || id == SEC_CODE || id == SEC_DATA)) {
					rebuilt.add(new Section(SEC_START, startPayload.toByteArray()));
					startWritten = true;
				}
				if (!countWritten && (id == SEC_CODE || id == SEC_DATA)) {
					rebuilt.add(new Section(SEC_DATA_COUNT, dataCount.toByteArray()));
					countWritten = true;
				}
				switch (id) {
					case SEC_TYPE ->
						rebuilt.add(new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), this.addedTypes)));
					case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
					case SEC_START, SEC_DATA_COUNT -> {
						// Rewritten in their place above.
					}
					case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, code.toByteArray()));
					case SEC_DATA -> rebuilt.add(new Section(SEC_DATA, data.toByteArray()));
					default -> rebuilt.add(s);
				}
			}
			return WasmSections.assemble(rebuilt);
		}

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
