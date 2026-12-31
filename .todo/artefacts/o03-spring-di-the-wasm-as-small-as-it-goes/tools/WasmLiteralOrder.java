package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntPredicate;

import am.ik.wasm.DataPackSegments.Segment;
import am.ik.wasm.WasmSections.Section;
import am.ik.wasm.WasmTreeShaker.DroppableDataRange;
import org.jspecify.annotations.Nullable;

/**
 * The short texts of a module's memory in the order of their characters, for the pack of
 * the memory behind this ({@link WasmDataPack}): neighbours that begin alike are a match
 * of the one in front, a few bytes away.
 * <p>
 * A text moves where all that names it are the places that build a string of it,
 * {@code i32.const off; i32.const len; call B}: each says where it is then. The room is
 * what the texts leave and what the shake cut of their kind.
 */
public final class WasmLiteralOrder {

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int SEC_DATA_COUNT = 12;

	/** The texts of as many bytes or more keep their order, in front of the others. */
	private static final int LONG = 200;

	/** The bytes a segment of its own costs: fewer zeros are written. */
	private static final int SEGMENT = 8;

	/** Bytes of the memory, {@code end} behind the last. */
	private record Span(int start, int end) {

		int length() {
			return this.end - this.start;
		}

	}

	/** The {@code i32.const} immediate of a body that says where a text is. */
	private record Site(int at, int end, int address) {
	}

	/** A body's addresses: the ones of texts to build, and any other. */
	private record Scan(List<Site> sites, int[] cited) {
	}

	private WasmLiteralOrder() {
	}

	/**
	 * Orders the texts.
	 * @param module a shaken module
	 * @param offered the module the shake was given
	 * @param ranges what of its data that was offered to cut
	 * @param builders whether a function reads the text whose offset and length it is
	 * handed and keeps neither
	 * @return the module, the input itself where no text moves
	 */
	public static byte[] sort(byte[] module, byte[] offered, List<DroppableDataRange> ranges, IntPredicate builders) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		@Nullable List<Segment> segments = segments(sections);
		@Nullable List<Segment> before = segments(WasmSections.parseSections(offered));
		if (codeSec == null || segments == null || before == null
				|| WasmSections.find(sections, SEC_DATA_COUNT) != null) {
			return module;
		}
		Memory memory = new Memory(segments);
		@Nullable List<Span> texts = texts(ranges, before, memory);
		if (texts == null || texts.isEmpty()) {
			return module;
		}
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		Object[] scans = new Object[entries.size()];
		WasmParallel.forEach(entries.size(), WasmParallel.threads(), d -> scans[d] = scan(entries.get(d), builders));
		BitSet stays = new BitSet();
		BitSet read = new BitSet();
		for (Object scanned : scans) {
			Scan scan = (Scan) scanned;
			for (int address : scan.cited()) {
				int t = at(texts, address);
				if (t >= 0) {
					stays.set(t);
				}
			}
			for (Site site : scan.sites()) {
				int t = at(texts, site.address());
				if (t >= 0) {
					read.set(t);
				}
			}
		}
		String variant = System.getProperty("tail.variant", "sort");
		int lim = LONG;
		int small = 0;
		for (String q : variant.split(":")) {
			if (q.startsWith("lim=")) lim = Integer.parseInt(q.substring(4));
			if (q.startsWith("min=")) small = Integer.parseInt(q.substring(4));
		}
		int limit = lim;
		if (variant.contains("pin")) {
			for (int t = 0; t < texts.size(); t++) {
				if (texts.get(t).length() >= limit) stays.set(t);
			}
		}
		List<Span> room = new ArrayList<>();
		if (variant.contains("holes")) {
			// what the shake cut, of any kind but a table's byte
			for (DroppableDataRange r : ranges) {
				int base = before.get(r.segmentIndex()).offset();
				if (!r.follows().isEmpty() || r.end() <= r.start() || memory.holds(base + r.start(), base + r.end())) continue;
				boolean had = false;
				byte[] was = before.get(r.segmentIndex()).bytes();
				for (int a = r.start(); a < Math.min(r.end(), was.length); a++) had |= was[a] != 0;
				if (had) room.add(new Span(base + r.start(), base + r.end()));
			}
		}
		List<Integer> moving = new ArrayList<>();
		for (int t = stays.nextClearBit(0); t < texts.size(); t = stays.nextClearBit(t + 1)) {
			room.add(texts.get(t));
			if (read.get(t)) {
				moving.add(t);
			}
		}
		room.sort(Comparator.comparingInt(Span::start).thenComparingInt(Span::end));
		int kept = 0;
		for (Span r : room) {
			if (kept > 0 && room.get(kept - 1).end() >= r.start()) {
				room.set(kept - 1, new Span(room.get(kept - 1).start(), Math.max(room.get(kept - 1).end(), r.end())));
			}
			else {
				room.set(kept++, r);
			}
		}
		room.subList(kept, room.size()).clear();
		moving.sort(Comparator.<Integer>comparingInt(t -> texts.get(t).length() >= limit ? 0 : 1)
			.thenComparing((a, b) -> texts.get(a).length() >= limit ? 0
					: Arrays.compareUnsigned(memory.bytes(texts.get(a)), memory.bytes(texts.get(b))))
			.thenComparing(Comparator.naturalOrder()));
		int @Nullable [] places = variant.contains("keep") ? null : places(room, moving.stream().map(texts::get).toList());
		if (System.getProperty("lit.dump") != null) {
			StringBuilder sb = new StringBuilder();
			for (Span r : room) sb.append("room ").append(r.start()).append(' ').append(r.end()).append('\n');
			for (int t : moving) sb.append("text ").append(texts.get(t).start()).append(' ').append(texts.get(t).end()).append('\n');
			for (int t = 0; t < texts.size(); t++) if (stays.get(t)) sb.append("stay ").append(texts.get(t).start()).append(' ').append(texts.get(t).end()).append('\n');
			try { java.nio.file.Files.writeString(java.nio.file.Path.of(System.getProperty("lit.dump")), sb.toString()); } catch (java.io.IOException e) { throw new RuntimeException(e); }
		}
		if (System.getProperty("lit.debug") != null) {
			System.err.println("[lit] texts " + texts.size() + " stay " + stays.cardinality() + " move " + moving.size() + " of " + moving.stream().mapToInt(t -> texts.get(t).length()).sum() + " B, longs " + moving.stream().filter(t -> texts.get(t).length() >= limit).count()
				+ " room runs " + room.size() + " of " + room.stream().mapToInt(Span::length).sum() + " B, largest " + room.stream().mapToInt(Span::length).boxed().sorted(Comparator.reverseOrder()).limit(12).toList() + " placed " + (places != null));
			if (places != null) {
				int breaks = 0;
				for (int i = 1; i < places.length; i++) if (places[i] != places[i - 1] + texts.get(moving.get(i - 1)).length()) breaks++;
				System.err.println("[lit] breaks " + breaks);
			}
		}
		if (places == null) {
			return module;
		}
		int[] to = new int[texts.size()];
		for (int i = 0; i < places.length; i++) {
			to[moving.get(i)] = places[i];
		}
		memory.move(moving.stream().map(texts::get).toList(), places);
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, entries.size());
		for (int d = 0; d < scans.length; d++) {
			byte[] entry = entries.get(d);
			ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
			int copied = 0;
			for (Site site : ((Scan) scans[d]).sites()) {
				int t = at(texts, site.address());
				if (t >= 0 && !stays.get(t)) {
					body.write(entry, copied, site.at() - copied);
					WasmSections.writeS(body, to[t] + site.address() - texts.get(t).start());
					copied = site.end();
				}
			}
			body.write(entry, copied, entry.length - copied);
			WasmSections.writeU(code, body.size());
			WasmSections.writeRaw(code, body.toByteArray());
		}
		List<Section> out = new ArrayList<>(sections.size());
		for (Section s : sections) {
			out.add(s.id() == SEC_CODE ? new Section(SEC_CODE, code.toByteArray())
					: s.id() == SEC_DATA ? new Section(SEC_DATA, memory.data()) : s);
		}
		return WasmSections.assemble(out);
	}

	/** The data segments of a module, or null where one is not active. */
	private static @Nullable List<Segment> segments(List<Section> sections) {
		@Nullable Section data = WasmSections.find(sections, SEC_DATA);
		@Nullable List<Segment> segments = data == null ? null : DataPackSegments.parseData(data.payload());
		return segments == null || !segments.stream().allMatch(Segment::active) ? null : segments;
	}

	/**
	 * The texts nothing but a body names, by where they start, the ones that overlap
	 * another left out; null where a table names them by where they lie.
	 */
	private static @Nullable List<Span> texts(List<DroppableDataRange> ranges, List<Segment> segments, Memory memory) {
		Set<DroppableDataRange> followed = Collections.newSetFromMap(new IdentityHashMap<>());
		for (DroppableDataRange r : ranges) {
			int base = segments.get(r.segmentIndex()).offset();
			if (!r.follows().isEmpty() && memory.holds(base + r.start(), base + r.end())) {
				followed.addAll(r.follows());
			}
		}
		List<Span> texts = new ArrayList<>();
		for (DroppableDataRange r : ranges) {
			if (r.readerFuncIndices() == null && r.follows().isEmpty() && r.ownCitationKeeps()
					&& r.probeStart() == r.start() && r.probeEnd() == r.end() && r.end() > r.start()) {
				if (followed.contains(r)) {
					return null;
				}
				int base = segments.get(r.segmentIndex()).offset();
				texts.add(new Span(base + r.start(), base + r.end()));
			}
		}
		texts.sort(Comparator.comparingInt(Span::start).thenComparingInt(Span::end));
		List<Span> apart = new ArrayList<>(texts.size());
		int end = -1;
		for (int t = 0; t < texts.size(); t++) {
			Span text = texts.get(t);
			if (text.start() >= end && (t + 1 == texts.size() || texts.get(t + 1).start() >= text.end())) {
				apart.add(text);
			}
			end = Math.max(end, text.end());
		}
		return apart;
	}

	/** The text an address is in, or -1. */
	private static int at(List<Span> texts, int address) {
		int lo = 0;
		int hi = texts.size() - 1;
		while (lo <= hi) {
			int mid = lo + hi >>> 1;
			Span text = texts.get(mid);
			if (address < text.start()) {
				hi = mid - 1;
			}
			else if (address >= text.end()) {
				lo = mid + 1;
			}
			else {
				return mid;
			}
		}
		return -1;
	}

	private static Scan scan(byte[] entry, IntPredicate builders) {
		int[] starts = WasmSections.instructionStarts(entry, WasmCodeModel.readLocals(entry, new ArrayList<>()));
		List<Site> sites = new ArrayList<>();
		int[] cited = new int[8];
		int count = 0;
		for (int k = 0; k + 1 < starts.length; k++) {
			if ((entry[starts[k]] & 0xff) != Instruction.I32_CONST) {
				continue;
			}
			int[] p = { starts[k] + 1 };
			int address = WasmSections.readS(entry, p);
			if (k + 3 < starts.length && (entry[starts[k + 1]] & 0xff) == Instruction.I32_CONST
					&& (entry[starts[k + 2]] & 0xff) == Instruction.CALL
					&& builders.test(WasmSections.readU(entry, new int[] { starts[k + 2] + 1 }))) {
				sites.add(new Site(starts[k] + 1, p[0], address));
				k++;
				continue;
			}
			cited = count == cited.length ? Arrays.copyOf(cited, count * 2) : cited;
			cited[count++] = address;
		}
		return new Scan(sites, Arrays.copyOf(cited, count));
	}

	/**
	 * Where the texts go, one behind another in their order: into the fewest runs that
	 * hold them, the longest ones, what is left at a run's end taking the longest of the
	 * later ones that fits there. Null where no runs hold them.
	 */
	private static int @Nullable [] places(List<Span> room, List<Span> texts) {
		List<Span> longest = new ArrayList<>(room);
		longest.sort(Comparator.comparingInt(Span::length).reversed());
		long left = texts.stream().mapToLong(Span::length).sum();
		for (int n = 1; n <= longest.size(); n++) {
			left -= longest.get(n - 1).length();
			if (left <= 0) {
				List<Span> taken = new ArrayList<>(longest.subList(0, n));
				taken.sort(Comparator.comparingInt(Span::start));
				int @Nullable [] places = beside(taken, texts);
				if (places == null && n == longest.size()) {
					places = filled(taken, texts);
				}
				if (places != null) {
					if (System.getProperty("lit.debug") != null) System.err.println("[lit] taken " + n + " of " + longest.size());
					return places;
				}
			}
		}
		return null;
	}

	private static int @Nullable [] beside(List<Span> runs, List<Span> texts) {
		int[] places = new int[texts.size()];
		int placed = 0;
		for (Span run : runs) {
			for (int at = run.start(); placed < places.length && texts.get(placed).length() <= run.end() - at; placed++) {
				places[placed] = at;
				at += texts.get(placed).length();
			}
		}
		return placed == places.length ? places : null;
	}

	private static int @Nullable [] filled(List<Span> runs, List<Span> texts) {
		int[] places = new int[texts.size()];
		Arrays.fill(places, -1);
		// the texts of each length not placed yet, in their order
		TreeMap<Integer, ArrayDeque<Integer>> byLength = new TreeMap<>();
		for (int t = 0; t < places.length; t++) {
			byLength.computeIfAbsent(texts.get(t).length(), length -> new ArrayDeque<>()).add(t);
		}
		int next = 0;
		for (Span run : runs) {
			for (int at = run.start(); next < places.length;) {
				int text = next;
				if (texts.get(next).length() > run.end() - at) {
					Map.@Nullable Entry<Integer, ArrayDeque<Integer>> fits = byLength.floorEntry(run.end() - at);
					if (fits == null) {
						break;
					}
					text = fits.getValue().peek();
				}
				int length = texts.get(text).length();
				places[text] = at;
				at += length;
				ArrayDeque<Integer> alike = Objects.requireNonNull(byLength.get(length));
				alike.remove(text);
				if (alike.isEmpty()) {
					byLength.remove(length);
				}
				while (next < places.length && places[next] >= 0) {
					next++;
				}
			}
		}
		return next == places.length ? places : null;
	}

	/** What the active segments write. */
	private static final class Memory {

		private final int start;

		private final byte[] bytes;

		private final BitSet written = new BitSet();

		Memory(List<Segment> segments) {
			int from = Integer.MAX_VALUE;
			int to = 0;
			for (Segment s : segments) {
				from = Math.min(from, s.offset());
				to = Math.max(to, s.offset() + s.bytes().length);
			}
			this.start = Math.min(from, to);
			this.bytes = new byte[to - this.start];
			for (Segment s : segments) {
				System.arraycopy(s.bytes(), 0, this.bytes, s.offset() - this.start, s.bytes().length);
				this.written.set(s.offset() - this.start, s.offset() - this.start + s.bytes().length);
			}
		}

		/** Whether anything but zeros is written between two addresses. */
		boolean holds(int from, int to) {
			for (int a = Math.max(from - this.start, 0); a < Math.min(to - this.start, this.bytes.length); a++) {
				if (this.bytes[a] != 0) {
					return true;
				}
			}
			return false;
		}

		byte[] bytes(Span text) {
			return Arrays.copyOfRange(this.bytes, text.start() - this.start, text.end() - this.start);
		}

		void move(List<Span> texts, int[] places) {
			List<byte[]> moved = texts.stream().map(this::bytes).toList();
			for (Span text : texts) {
				Arrays.fill(this.bytes, text.start() - this.start, text.end() - this.start, (byte) 0);
				this.written.clear(text.start() - this.start, text.end() - this.start);
			}
			for (int i = 0; i < places.length; i++) {
				int at = places[i] - this.start;
				System.arraycopy(moved.get(i), 0, this.bytes, at, moved.get(i).length);
				this.written.set(at, at + moved.get(i).length);
			}
		}

		/** The data section's payload. */
		byte[] data() {
			List<byte[]> segments = new ArrayList<>();
			for (int from = this.written.nextSetBit(0); from >= 0;) {
				int to = this.written.nextClearBit(from);
				int next = this.written.nextSetBit(to);
				while (next >= 0 && next - to < SEGMENT) {
					to = this.written.nextClearBit(next);
					next = this.written.nextSetBit(to);
				}
				segments.add(DataPackSegments
					.active(new Segment(true, this.start + from, Arrays.copyOfRange(this.bytes, from, to))));
				from = next;
			}
			ByteArrayOutputStream data = new UnsynchronizedByteArrayOutputStream();
			WasmSections.writeU(data, segments.size());
			segments.forEach(s -> WasmSections.writeRaw(data, s));
			return data.toByteArray();
		}

	}

}
