package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;

import am.ik.wasm.WasmSections.ImportEntry;
import am.ik.wasm.WasmSections.IntList;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import am.ik.wasm.WasmSections.TypeEntry;
import org.jspecify.annotations.Nullable;

/**
 * Language-independent dead-code eliminator (tree shaker) for a core WebAssembly module.
 * <p>
 * The rontolisp code generators emit every runtime helper unconditionally and hold
 * function indices fixed (see the index-stability invariant in {@code CLAUDE.md}), so a
 * compiled module embeds the whole runtime even when the program uses almost none of it.
 * This pass removes that bloat: it builds a call graph from the actual {@code call} (and
 * {@code ref.func}) immediates in every function body, computes the set of functions
 * reachable from the module's roots (its exported functions and an optional start
 * function), drops the rest, and renumbers every surviving function reference so the
 * module stays valid. {@code WasmBodyFolder} then folds survivors whose declared type and
 * code bytes are identical down to one body each.
 * <p>
 * The same walk collects every <strong>type</strong> index the survivors still mention
 * (function signatures, GC-op immediates, block types, locals, globals, tags, imports,
 * plus the type-to-type edges inside the type section itself), so unreferenced type
 * definitions are dropped and the rest renumbered as well. A {@code rec} group is kept or
 * dropped atomically: its members occupy consecutive indices and its structural identity
 * under wasm-GC canonicalization is a property of the whole group.
 * <p>
 * The pass is purely additive: it is a separate call over a finished module, so emission
 * itself never runs it and a caller that does not ask keeps the deterministic output byte
 * for byte (rontolisp asks at every {@code --optimize} level but {@code off}). The
 * module's section order is preserved.
 * <p>
 * Correctness rests on two properties of the rontolisp output that this class verifies by
 * construction: the only function references are {@code call} immediates (the backend
 * uses dispatch functions with direct calls rather than {@code call_indirect}/element
 * segments), and the instruction encoding is the finite subset enumerated in
 * {@code WasmSections.scanInstr}. An unrecognized opcode makes the pass throw rather than
 * silently emit a corrupt module.
 */
public final class WasmTreeShaker {

	private WasmTreeShaker() {
	}

	// Section ids.
	private static final int SEC_CUSTOM = 0;

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int SEC_TAG = 13;

	/**
	 * A data segment whose bytes are referenced EXCLUSIVELY by the given functions, so it
	 * may be dropped whenever every one of those functions is unreachable. The claim of
	 * exclusivity is the caller's: this pass cannot see linear-memory references (they
	 * are indistinguishable {@code i32.const} immediates), so it drops the segment purely
	 * on the owners' reachability. Dropping leaves an uninitialized (all-zero) hole in
	 * linear memory at the segment's offset -- sound precisely because nothing reachable
	 * reads it. Segment indices are the positions in the data section; the backend emits
	 * no bulk-memory instructions ({@code memory.init}/{@code data.drop}), so removing a
	 * segment never breaks a {@code dataidx} reference.
	 *
	 * @param segmentIndex index of the segment within the data section
	 * @param ownerFuncIndices global function indices (pre-shake) that own the segment
	 */
	public record OwnedDataSegment(int segmentIndex, int[] ownerFuncIndices) {
	}

	/**
	 * A byte range WITHIN one active data segment that may be dropped when no surviving
	 * function body still addresses it -- the sub-segment counterpart of
	 * {@link OwnedDataSegment}, for a segment holding many independently-referenced
	 * pieces (the string blob). Where {@code OwnedDataSegment} takes the caller's word
	 * for who owns the bytes, this form is decided by OBSERVATION: the pass keeps the
	 * range when any surviving body holds an {@code i32.const} addressing into it -- its
	 * span half-open, so a start or interior pointer keeps it but a bare one-past-the-end
	 * address does not (no emitter produces one, and treating it as a citation pinned
	 * every dead range whose end abutted a live neighbour's start). A linear-memory
	 * reference is an indistinguishable {@code i32.const}, which makes the test
	 * conservative in the safe direction: an unrelated constant that happens to land
	 * inside a range only KEEPS bytes.
	 * <p>
	 * The observed interval may differ from the cut one: a range built with the
	 * five-argument form is cut when {@code [probeStart, probeEnd)} is uncited, which is
	 * how a caller ties a RECORD to the bytes it describes (a table's row of an address
	 * falls with the string it points at). That form is a caller CLAIM in the
	 * {@code OwnedDataSegment} sense: the only reader of the cut bytes must tolerate them
	 * reading as zeros once the probed interval is dead -- citations of the cut interval
	 * itself do not keep it.
	 * <p>
	 * What the caller still owes: a range must not be cited from anywhere the scan cannot
	 * see -- notably a word inside another DATA blob. Dropping cuts the range out and
	 * re-emits the segment as one active segment per surviving run, each at the absolute
	 * address it already had, so no surviving reference moves.
	 *
	 * <p>
	 * {@code ownCitationKeeps} is for bytes with TWO kinds of reader: the probed
	 * structure (a table whose words point at them, invisible to the scan) and, possibly,
	 * bodies of their own. Such a range is cut only when the probed interval AND its own
	 * bytes are both uncited -- the table's reader died and nothing else addresses the
	 * bytes. A deduplicated string is the case: a function name in a name table that is
	 * also the symbol a live body builds.
	 *
	 * <p>
	 * {@code readerFuncIndices}, when non-null, replaces the probe with the caller's word
	 * for WHO reads the bytes, in the {@link OwnedDataSegment} sense: the range is kept
	 * while one of those functions is reachable (or, with {@code ownCitationKeeps}, while
	 * its own bytes are cited) and the probed interval is ignored. It is for a blob whose
	 * readers are known functions citing its BASE word: probing that one word by
	 * observation let any unrelated live constant equal to it -- an integer literal in
	 * user code -- pin the whole blob, and which constant that was moved with every
	 * string placed in front of it. An empty array means no function reads the bytes. The
	 * readers must keep their own bodies: a pass that moves one into its caller (the
	 * single-call-site inliner) must pin it, as for an {@code OwnedDataSegment} owner.
	 *
	 * <p>
	 * A range that {@code follows} others is cut only where every one of them is,
	 * whatever cites those: a byte a table holds for a string, which its reader must find
	 * zero where the string's bytes are ({@link #followedBy}), and the texts a record
	 * points at, cut with the last record naming them ({@link #namedBy}).
	 *
	 * <p>
	 * A cut of fewer bytes than the segment it would open costs is not a cut of the
	 * segment: the run before it goes on through it, the cut bytes written as the zeros
	 * they read as.
	 *
	 * @param segmentIndex index of the segment within the data section
	 * @param start offset of the range within that segment's bytes
	 * @param end end offset (exclusive) of the range within that segment's bytes
	 * @param probeStart offset within the segment's bytes whose citations decide the fate
	 * @param probeEnd end offset (exclusive) of the decided interval
	 * @param ownCitationKeeps whether a citation of the range's own bytes keeps it as
	 * well
	 * @param readerFuncIndices global function indices (pre-shake) whose reachability
	 * decides the range in place of the probe, or null to decide it by observation
	 * @param follows the ranges this one is cut with the last of, each ahead of it in the
	 * list the shake is given; empty for a range decided on its own
	 */
	public record DroppableDataRange(int segmentIndex, int start, int end, int probeStart, int probeEnd,
			boolean ownCitationKeeps, int @Nullable [] readerFuncIndices, List<DroppableDataRange> follows) {

		/**
		 * A range decided on its own.
		 * @param segmentIndex index of the segment within the data section
		 * @param start offset of the range within that segment's bytes
		 * @param end end offset (exclusive) of the range within that segment's bytes
		 * @param probeStart offset within the segment's bytes whose citations decide the
		 * fate
		 * @param probeEnd end offset (exclusive) of the decided interval
		 * @param ownCitationKeeps whether a citation of the range's own bytes keeps it as
		 * well
		 * @param readerFuncIndices global function indices (pre-shake) whose reachability
		 * decides the range in place of the probe, or null to decide it by observation
		 */
		public DroppableDataRange(int segmentIndex, int start, int end, int probeStart, int probeEnd,
				boolean ownCitationKeeps, int @Nullable [] readerFuncIndices) {
			this(segmentIndex, start, end, probeStart, probeEnd, ownCitationKeeps, readerFuncIndices, List.of());
		}

		/**
		 * The following form: bytes of this range's segment cut exactly when it is.
		 * @param start offset of the following range within the segment's bytes
		 * @param end end offset (exclusive) of the following range
		 * @return the range
		 */
		public DroppableDataRange followedBy(int start, int end) {
			return new DroppableDataRange(this.segmentIndex, start, end, start, end, false, null, List.of(this));
		}

		/**
		 * The named form: bytes the words of other ranges point at, where the scan sees
		 * no citation. They are cut when every one of those ranges is and no body cites
		 * the bytes themselves.
		 * @param segmentIndex index of the segment within the data section
		 * @param start offset of the range within that segment's bytes
		 * @param end end offset (exclusive) of the range within that segment's bytes
		 * @param records the ranges whose words point at the bytes, at least one
		 * @return the range
		 */
		public static DroppableDataRange namedBy(int segmentIndex, int start, int end,
				List<DroppableDataRange> records) {
			return new DroppableDataRange(segmentIndex, start, end, start, end, true, null, List.copyOf(records));
		}

		/**
		 * The observed form, probed on {@code [probeStart, probeEnd)}.
		 * @param segmentIndex index of the segment within the data section
		 * @param start offset of the range within that segment's bytes
		 * @param end end offset (exclusive) of the range within that segment's bytes
		 * @param probeStart offset within the segment's bytes whose citations decide the
		 * fate
		 * @param probeEnd end offset (exclusive) of the decided interval
		 * @param ownCitationKeeps whether a citation of the range's own bytes keeps it as
		 * well
		 */
		public DroppableDataRange(int segmentIndex, int start, int end, int probeStart, int probeEnd,
				boolean ownCitationKeeps) {
			this(segmentIndex, start, end, probeStart, probeEnd, ownCitationKeeps, null);
		}

		/**
		 * The self-probed form: the range is cut exactly when its own bytes are uncited.
		 * @param segmentIndex index of the segment within the data section
		 * @param start offset of the range within that segment's bytes
		 * @param end end offset (exclusive) of the range within that segment's bytes
		 */
		public DroppableDataRange(int segmentIndex, int start, int end) {
			this(segmentIndex, start, end, start, end, true);
		}

		/**
		 * The reader-decided form: the range is cut exactly when none of the given
		 * functions survives (and, with {@code ownCitationKeeps}, nothing cites its bytes
		 * either).
		 * @param segmentIndex index of the segment within the data section
		 * @param start offset of the range within that segment's bytes
		 * @param end end offset (exclusive) of the range within that segment's bytes
		 * @param readerFuncIndices global function indices (pre-shake) of every function
		 * that reads the bytes
		 * @param ownCitationKeeps whether a citation of the range's own bytes keeps it as
		 * well
		 * @return the range
		 */
		public static DroppableDataRange readBy(int segmentIndex, int start, int end, int[] readerFuncIndices,
				boolean ownCitationKeeps) {
			return new DroppableDataRange(segmentIndex, start, end, start, end, ownCitationKeeps,
					readerFuncIndices.clone());
		}

		/**
		 * The ranges of a module whose functions were renumbered since, each decided as
		 * before.
		 * @param ranges the ranges, one that follows others behind them
		 * @param renumbered the readers of a range as the module numbers them now, the
		 * ones it no longer has left out
		 * @return the ranges, in their order
		 */
		public static List<DroppableDataRange> renumbered(List<DroppableDataRange> ranges,
				UnaryOperator<int[]> renumbered) {
			Map<DroppableDataRange, DroppableDataRange> now = new IdentityHashMap<>();
			List<DroppableDataRange> out = new ArrayList<>(ranges.size());
			for (DroppableDataRange r : ranges) {
				int @Nullable [] readers = r.readerFuncIndices();
				DroppableDataRange range = readers == null && r.follows().isEmpty() ? r
						: new DroppableDataRange(r.segmentIndex(), r.start(), r.end(), r.probeStart(), r.probeEnd(),
								r.ownCitationKeeps(), readers == null ? null : renumbered.apply(readers),
								r.follows().stream().map(now::get).toList());
				now.put(r, range);
				out.add(range);
			}
			return out;
		}

		/**
		 * The probed-elsewhere form: the range is cut exactly when the probed interval is
		 * uncited, whatever cites the range itself (a record whose only reader is the
		 * structure the probe stands for).
		 * @param segmentIndex index of the segment within the data section
		 * @param start offset of the range within that segment's bytes
		 * @param end end offset (exclusive) of the range within that segment's bytes
		 * @param probeStart offset within the segment's bytes whose citations decide the
		 * fate
		 * @param probeEnd end offset (exclusive) of the decided interval
		 */
		public DroppableDataRange(int segmentIndex, int start, int end, int probeStart, int probeEnd) {
			this(segmentIndex, start, end, probeStart, probeEnd, false);
		}
	}

	/**
	 * An export that exists only to let a HOST write one linear-memory cell, kept only
	 * while some other surviving function still reads that cell.
	 * <p>
	 * A module with no imports cannot ask its host for entropy or for the time, so it
	 * exports a setter instead and the host calls it before the module runs. The setter
	 * is an export, hence a root, hence immortal -- and on a module that never draws a
	 * random number or reads a clock it writes a cell nothing will ever read. Its name,
	 * its body, its function-section entry and its export entry are then pure overhead
	 * (65 bytes on a 1.7 KB module, 4%).
	 * <p>
	 * Whether the cell is read is decided by OBSERVATION, in the sense of
	 * {@link DroppableDataRange}: the hook is kept when a function that survives the
	 * shake WITHOUT it -- any function but the hook's own body, which necessarily names
	 * the cell it writes -- holds an {@code i32.const} equal to the address where it may
	 * be one. It is a number where it is given last ({@link WasmLateConstants}) and where
	 * the next instruction is numeric or boxes it: a cell's address is never computed
	 * with, and small integers are everywhere (224 is the lead byte of a three-byte UTF-8
	 * character). Anywhere else -- in front of a load, but of a call or a
	 * {@code local.set} too, where a pass may have moved it -- it may be the address, so
	 * an unrelated constant only KEEPS the hook, never drops one a reader needs. The
	 * reader need not be a call away from the hook, and usually is not: nothing calls a
	 * setter, the cell is the whole channel.
	 *
	 * @param exportName the export's name
	 * @param cellAddress the linear-memory address the hook writes
	 */
	public record HostCellHook(String exportName, int cellAddress) {
	}

	/**
	 * Removes functions unreachable from the module's roots and renumbers the survivors.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return an equivalent module with dead functions removed; the input is returned
	 * unchanged when nothing is dropped
	 */
	public static byte[] shake(byte[] module) {
		return shake(module, List.of());
	}

	/**
	 * Removes functions unreachable from the module's roots and renumbers the survivors,
	 * then drops every {@link OwnedDataSegment} whose owners all died with them.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param ownedDataSegments data segments to drop when their owning functions are all
	 * unreachable
	 * @return an equivalent module with dead functions and orphaned data segments
	 * removed; the input is returned unchanged when nothing is dropped
	 */
	public static byte[] shake(byte[] module, List<OwnedDataSegment> ownedDataSegments) {
		return shake(module, ownedDataSegments, List.of());
	}

	/**
	 * Removes functions unreachable from the module's roots and renumbers the survivors,
	 * drops every {@link OwnedDataSegment} whose owners all died with them and every
	 * {@link DroppableDataRange} no survivor still addresses, and drops every type
	 * definition the survivors no longer name.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param ownedDataSegments data segments to drop when their owning functions are all
	 * unreachable
	 * @param droppableDataRanges byte ranges within a data segment to cut out when no
	 * surviving body holds an {@code i32.const} addressing into them
	 * @return an equivalent module with dead functions, orphaned data and unreferenced
	 * types removed; the input is returned unchanged when nothing is dropped
	 */
	public static byte[] shake(byte[] module, List<OwnedDataSegment> ownedDataSegments,
			List<DroppableDataRange> droppableDataRanges) {
		return shake(module, ownedDataSegments, droppableDataRanges, List.of());
	}

	/**
	 * {@link #shake(byte[], List, List)}, additionally dropping every
	 * {@link HostCellHook} export whose cell no survivor reads.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param ownedDataSegments data segments to drop when their owning functions are all
	 * unreachable
	 * @param droppableDataRanges byte ranges within a data segment to cut out when no
	 * surviving body holds an {@code i32.const} addressing into them
	 * @param hostCellHooks host-setter exports to drop when nothing else reads the cell
	 * they write
	 * @return an equivalent module with dead functions, orphaned data, unreferenced
	 * types, unread globals and unread host hooks removed
	 */
	public static byte[] shake(byte[] module, List<OwnedDataSegment> ownedDataSegments,
			List<DroppableDataRange> droppableDataRanges, List<HostCellHook> hostCellHooks) {
		return shakeWithRemap(module, ownedDataSegments, droppableDataRanges, hostCellHooks).module();
	}

	/**
	 * The result of a {@link #shakeWithRemap} run, carrying the renumbering alongside the
	 * shaken bytes so a caller can correlate the output's function indices with the
	 * input's (a debug dump naming each surviving function is the consumer).
	 *
	 * @param module the shaken module (the input unchanged when nothing was dropped)
	 * @param importedFunctionCount the INPUT module's imported-function count (imports
	 * precede defined functions in the index space)
	 * @param funcRemap old global function index to new global function index, {@code -1}
	 * for a dropped function; a function whose body {@code WasmBodyFolder} folded into an
	 * identical survivor maps to the survivor's index (so several old indices may share
	 * one new index); {@code null} when nothing was dropped (identity)
	 */
	public record ShakeResult(byte[] module, int importedFunctionCount, int @Nullable [] funcRemap) {
	}

	/**
	 * {@link #shake(byte[], List, List)}, additionally reporting the function
	 * renumbering.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param ownedDataSegments data segments to drop when their owning functions are all
	 * unreachable
	 * @param droppableDataRanges byte ranges within a data segment to cut out when no
	 * surviving body holds an {@code i32.const} addressing into them
	 * @return the shaken module plus the old-to-new function index mapping
	 */
	public static ShakeResult shakeWithRemap(byte[] module, List<OwnedDataSegment> ownedDataSegments,
			List<DroppableDataRange> droppableDataRanges) {
		return shakeWithRemap(module, ownedDataSegments, droppableDataRanges, List.of());
	}

	/**
	 * {@link #shake(byte[], List, List, List)}, additionally reporting the function
	 * renumbering.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param ownedDataSegments data segments to drop when their owning functions are all
	 * unreachable
	 * @param droppableDataRanges byte ranges within a data segment to cut out when no
	 * surviving body holds an {@code i32.const} addressing into them
	 * @param hostCellHooks host-setter exports to drop when nothing else reads the cell
	 * they write
	 * @return the shaken module plus the old-to-new function index mapping
	 */
	public static ShakeResult shakeWithRemap(byte[] module, List<OwnedDataSegment> ownedDataSegments,
			List<DroppableDataRange> droppableDataRanges, List<HostCellHook> hostCellHooks) {
		ShakeResult shaken = dropUnreachable(module, ownedDataSegments, droppableDataRanges, hostCellHooks);
		WasmBodyFolder.@Nullable Fold fold = WasmBodyFolder.fold(shaken.module());
		if (fold == null) {
			return shaken;
		}
		// Compose the fold's renumbering into the shake's remap so the result still maps
		// the INPUT module's function indices to the emitted ones (a folded function maps
		// to its survivor's index, not to -1).
		int[] foldedRemap;
		if (shaken.funcRemap() == null) {
			foldedRemap = fold.remap();
		}
		else {
			foldedRemap = new int[shaken.funcRemap().length];
			for (int i = 0; i < foldedRemap.length; i++) {
				int base = shaken.funcRemap()[i];
				foldedRemap[i] = base < 0 ? -1 : fold.remap()[base];
			}
		}
		ShakeResult folded = new ShakeResult(fold.module(), shaken.importedFunctionCount(), foldedRemap);
		// A fold can orphan a type entry (a backend that declares one entry per
		// function); re-running the reachability half collects it. Every function is
		// still live -- the fold redirects references, it never removes an edge -- so
		// this only drops types, and the segment/range claims (already applied, and
		// speaking in the ORIGINAL module's indices) must not be re-applied.
		ShakeResult cleaned = dropUnreachable(folded.module(), List.of(), List.of(), List.of());
		if (cleaned.funcRemap() == null) {
			return new ShakeResult(cleaned.module(), folded.importedFunctionCount(), folded.funcRemap());
		}
		int[] foldRemap = Objects.requireNonNull(folded.funcRemap());
		int[] remap = new int[foldRemap.length];
		for (int i = 0; i < remap.length; i++) {
			remap[i] = foldRemap[i] < 0 ? -1 : cleaned.funcRemap()[foldRemap[i]];
		}
		return new ShakeResult(cleaned.module(), folded.importedFunctionCount(), remap);
	}

	// The reachability half of the pass; shakeWithRemap then folds duplicate bodies
	// among the survivors and composes the fold's renumbering into the remap.
	private static ShakeResult dropUnreachable(byte[] module, List<OwnedDataSegment> ownedDataSegments,
			List<DroppableDataRange> droppableDataRanges, List<HostCellHook> hostCellHooks) {
		List<Section> sections = WasmSections.parseSections(module);

		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section importSec = WasmSections.find(sections, SEC_IMPORT);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section globalSec = WasmSections.find(sections, SEC_GLOBAL);
		@Nullable Section tagSec = WasmSections.find(sections, SEC_TAG);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		@Nullable Section dataSec = WasmSections.find(sections, SEC_DATA);
		@Nullable Section exportSec = WasmSections.find(sections, SEC_EXPORT);
		@Nullable Section startSec = WasmSections.find(sections, SEC_START);
		// A table would carry function references this pass does not follow; the
		// backend emits none. A declarative element segment is the list of functions
		// `ref.func` may name: its entries are rewritten with the functions they name
		// (and an entry whose function dies is dropped -- nothing executes them).
		for (Section s : sections) {
			if (s.id() == SEC_TABLE) {
				throw new IllegalStateException("WasmTreeShaker: unhandled section id " + s.id());
			}
		}
		@Nullable Section elementSec = WasmSections.find(sections, SEC_ELEMENT);
		int[] declaredFuncs = elementSec == null ? new int[0]
				: WasmSections.scanDeclarativeElementSection(elementSec.payload());

		// Imports: record each entry's raw span and, for function imports, their order.
		List<ImportEntry> imports = importSec == null ? List.of() : WasmSections.parseImports(importSec.payload());
		int numImportedFuncs = 0;
		for (ImportEntry e : imports) {
			if (e.kind() == WasmSections.KIND_FUNC) {
				numImportedFuncs++;
			}
		}

		// Defined functions: type indices (function section) aligned with bodies (code
		// section).
		int[] defTypeIdx = functionSec == null ? new int[0] : WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> codeEntries = codeSec == null ? new ArrayList<>()
				: WasmSections.parseCodeEntries(codeSec.payload());
		int numDefined = codeEntries.size();
		int totalFuncs = numImportedFuncs + numDefined;
		// A start function with nothing in it -- an initializer whose every store an
		// earlier pass deleted -- is no root, and its section goes.
		boolean emptyStart = false;
		if (startSec != null) {
			int start = WasmSections.readU(startSec.payload(), new int[] { 0 }) - numImportedFuncs;
			emptyStart = start >= 0 && start < numDefined
					&& Arrays.equals(codeEntries.get(start), new byte[] { 0, (byte) Instruction.END });
		}

		// Call graph, type references and -- only when a droppable range makes them
		// matter -- the i32.const immediates: one forward walk per defined function.
		List<List<Ref>> bodyRefs = new ArrayList<>(numDefined);
		List<@Nullable IntList> bodyConstants = new ArrayList<>(numDefined);
		boolean needConstants = !droppableDataRanges.isEmpty() || !hostCellHooks.isEmpty();
		for (byte[] entry : codeEntries) {
			@Nullable IntList constants = needConstants ? new IntList() : null;
			bodyRefs.add(WasmSections.scanBody(entry, constants));
			bodyConstants.add(constants);
		}

		// Roots: exported functions plus an optional start function -- minus, for now,
		// the host-cell hooks, whose own reachability is what the module's other
		// survivors decide (see HostCellHook).
		int[] hookFuncs = hookFunctions(hostCellHooks, exportSec);
		boolean[] hookLive = new boolean[hostCellHooks.size()];
		boolean[] reachable;
		// A hook kept in one round can only widen the survivor set, so the fixpoint is
		// monotone and settles in at most one round per hook.
		while (true) {
			reachable = new boolean[totalFuncs];
			Deque<Integer> work = new ArrayDeque<>();
			for (int root : exportFuncRoots(exportSec)) {
				if (root >= 0 && root < totalFuncs && !reachable[root] && !suppressedHook(root, hookFuncs, hookLive)) {
					reachable[root] = true;
					work.push(root);
				}
			}
			if (startSec != null && !emptyStart) {
				int[] p = { 0 };
				int root = WasmSections.readU(startSec.payload(), p);
				if (root >= 0 && root < totalFuncs && !reachable[root]) {
					reachable[root] = true;
					work.push(root);
				}
			}
			while (!work.isEmpty()) {
				int fn = work.pop();
				int defIndex = fn - numImportedFuncs;
				if (defIndex < 0) {
					continue; // imported function: no body, no out-edges
				}
				for (Ref r : bodyRefs.get(defIndex)) {
					if (r.kind() == RefKind.FUNC && r.index() >= 0 && r.index() < totalFuncs && !reachable[r.index()]) {
						reachable[r.index()] = true;
						work.push(r.index());
					}
				}
			}
			boolean grew = false;
			for (int i = 0; i < hostCellHooks.size(); i++) {
				if (!hookLive[i] && hookFuncs[i] >= 0 && cellRead(hostCellHooks.get(i).cellAddress(), hookFuncs[i],
						reachable, numImportedFuncs, bodyConstants, codeEntries)) {
					hookLive[i] = true;
					grew = true;
				}
			}
			if (!grew) {
				break;
			}
		}
		// The export entries the dead hooks own go with their bodies: an export naming a
		// dropped function is not a module.
		java.util.Set<String> droppedExports = new java.util.HashSet<>();
		for (int i = 0; i < hostCellHooks.size(); i++) {
			// A hook the module does not export (hookFuncs -1) is not a hook to drop:
			// the caller may offer the same list for every build shape.
			if (!hookLive[i] && hookFuncs[i] >= 0) {
				droppedExports.add(hostCellHooks.get(i).exportName());
			}
		}

		// Old global function index -> new global function index (kept functions only),
		// preserving order (kept imports first, then kept defined functions).
		int[] funcRemap = new int[totalFuncs];
		int next = 0;
		for (int i = 0; i < totalFuncs; i++) {
			funcRemap[i] = reachable[i] ? next++ : -1;
		}

		// Globals the survivors still read or write, closed over the initializer
		// expressions of the globals that keeps alive.
		List<WasmSections.GlobalEntry> globalEntries = globalSec == null ? List.of()
				: WasmSections.scanGlobalEntries(globalSec.payload());
		int numImportedGlobals = 0;
		for (ImportEntry e : imports) {
			if (e.kind() == WasmSections.KIND_GLOBAL) {
				numImportedGlobals++;
			}
		}
		int totalGlobals = numImportedGlobals + globalEntries.size();
		boolean[] globalLive = markLiveGlobals(globalEntries, numImportedGlobals, totalGlobals, reachable,
				numImportedFuncs, bodyRefs, exportSec);
		int[] globalRemap = new int[totalGlobals];
		int nextGlobal = 0;
		for (int i = 0; i < totalGlobals; i++) {
			globalRemap[i] = globalLive[i] ? nextGlobal++ : -1;
		}

		// Types still named by the survivors, closed over the type section's own edges.
		List<TypeEntry> typeEntries = typeSec == null ? List.of() : WasmSections.parseTypeSection(typeSec.payload());
		int totalTypes = 0;
		for (TypeEntry e : typeEntries) {
			totalTypes += e.typeCount();
		}
		List<Ref> globalRefs = new ArrayList<>();
		for (int i = 0; i < globalEntries.size(); i++) {
			if (globalLive[numImportedGlobals + i]) {
				globalRefs.addAll(globalEntries.get(i).refs());
			}
		}
		List<Ref> tagRefs = tagSec == null ? List.of() : WasmSections.scanTagSection(tagSec.payload());
		boolean[] typeUsed = markUsedTypes(typeEntries, totalTypes, imports, reachable, numImportedFuncs, defTypeIdx,
				bodyRefs, globalRefs, tagRefs);
		int[] typeRemap = new int[totalTypes];
		int nextType = 0;
		for (TypeEntry e : typeEntries) {
			for (int k = 0; k < e.typeCount(); k++) {
				typeRemap[e.firstTypeIndex() + k] = typeUsed[e.firstTypeIndex()] ? nextType++ : -1;
			}
		}

		// Data segments whose owners all died go with them.
		List<Integer> deadSegments = new ArrayList<>();
		for (OwnedDataSegment owned : ownedDataSegments) {
			if (!anyOwnerAlive(owned.ownerFuncIndices(), reachable, totalFuncs)) {
				deadSegments.add(owned.segmentIndex());
			}
		}
		// ... and so do the ranges inside a surviving segment that no survivor addresses.
		List<DataSegment> dataSegments = dataSec == null ? List.of() : parseDataSection(dataSec.payload());
		List<DroppableDataRange> deadRanges = deadRanges(droppableDataRanges, dataSegments, deadSegments, reachable,
				numImportedFuncs, bodyConstants, globalSec == null ? new IntList()
						: globalConstants(globalSec.payload(), globalEntries, globalLive, numImportedGlobals));

		if (next == totalFuncs && nextType == totalTypes && nextGlobal == totalGlobals && deadSegments.isEmpty()
				&& deadRanges.isEmpty() && droppedExports.isEmpty()) {
			return new ShakeResult(module, numImportedFuncs, null); // nothing to drop
		}

		// Rebuild the affected sections in place, preserving section order. A rebuilt
		// section the pass emptied is DROPPED rather than written back as a zero-entry
		// vector: an absent section and an empty one mean the same thing, and a module
		// this pass shook down to nothing would otherwise still carry three bytes of
		// `type`, `function` and `code` saying so.
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_TYPE -> addVector(rebuilt, SEC_TYPE,
						rebuildTypeSection(s.payload(), typeEntries, typeUsed, funcRemap, typeRemap, globalRemap));
				case SEC_IMPORT -> addVector(rebuilt, SEC_IMPORT,
						rebuildImports(imports, reachable, funcRemap, typeRemap, globalRemap));
				case SEC_FUNCTION -> addVector(rebuilt, SEC_FUNCTION,
						rebuildFunctionSection(defTypeIdx, numImportedFuncs, reachable, typeRemap));
				case SEC_GLOBAL -> addVector(rebuilt, SEC_GLOBAL, rebuildGlobalSection(s.payload(), globalEntries,
						globalLive, numImportedGlobals, funcRemap, typeRemap, globalRemap));
				case SEC_TAG ->
					addVector(rebuilt, SEC_TAG, applyRefs(s.payload(), tagRefs, funcRemap, typeRemap, globalRemap));
				case SEC_CODE -> addVector(rebuilt, SEC_CODE, rebuildCodeSection(codeEntries, bodyRefs,
						numImportedFuncs, reachable, funcRemap, typeRemap, globalRemap));
				case SEC_EXPORT -> addVector(rebuilt, SEC_EXPORT,
						WasmSections.rebuildExportSection(s.payload(), funcRemap, globalRemap, droppedExports));
				case SEC_ELEMENT -> addVector(rebuilt, SEC_ELEMENT,
						WasmSections.rebuildDeclarativeElementSection(declaredFuncs, funcRemap));
				case SEC_START -> {
					if (!emptyStart) {
						rebuilt.add(new Section(SEC_START, WasmSections.rebuildStartSection(s.payload(), funcRemap)));
					}
				}
				case SEC_DATA -> {
					if (deadSegments.isEmpty() && deadRanges.isEmpty()) {
						rebuilt.add(s);
					}
					else {
						addVector(rebuilt, SEC_DATA, rebuildDataSection(dataSegments, deadSegments, deadRanges));
					}
				}
				case SEC_CUSTOM -> {
					// The `name` section maps FUNCTION AND TYPE INDICES to names, and
					// this
					// pass has just renumbered both -- keeping it would describe the
					// module's old shape, which is worse than describing nothing. A
					// hand-written helper module (a WASI adapter assembled from .wat) is
					// where this actually bites: its name section is most of its bytes.
					// Every other custom section is index-free and is copied through.
					if (!"name".equals(WasmSections.customSectionName(s.payload()))) {
						rebuilt.add(s);
					}
				}
				default -> rebuilt.add(s);
			}
		}
		return new ShakeResult(WasmSections.assemble(rebuilt), numImportedFuncs, funcRemap);
	}

	// Keeps a rebuilt vector-shaped section unless it came out empty, in which case the
	// section is dropped: `00` (zero entries) says exactly what no section at all says.
	private static void addVector(List<Section> sections, int id, byte[] payload) {
		if (payload.length == 1 && payload[0] == 0) {
			return;
		}
		sections.add(new Section(id, payload));
	}

	private static boolean anyOwnerAlive(int[] owners, boolean[] reachable, int totalFuncs) {
		for (int owner : owners) {
			if (owner >= 0 && owner < totalFuncs && reachable[owner]) {
				return true;
			}
		}
		return false;
	}

	// Splices a buffer, replacing each recorded immediate with its remapped value. The
	// refs must be ascending and non-overlapping (they come from one forward walk), and
	// the replacement's LEB length may differ from the original's -- exactly as the
	// function renumbering already relies on.
	private static byte[] applyRefs(byte[] buf, List<Ref> refs, int[] funcRemap, int[] typeRemap, int[] globalRemap) {
		if (refs.isEmpty()) {
			return buf;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		int cursor = 0;
		for (Ref r : refs) {
			WasmSections.writeRaw(out, WasmSections.slice(buf, cursor, r.start()));
			int[] remap = switch (r.kind()) {
				case FUNC -> funcRemap;
				case TYPE_U, TYPE_S -> typeRemap;
				case GLOBAL -> globalRemap;
				case DATA -> throw new IllegalStateException("WasmTreeShaker: a data segment reference to renumber");
			};
			// A kept site naming a dropped definition means the reachability walk missed
			// an edge; -1 would encode as a five-byte index and validate as nothing.
			if (remap[r.index()] < 0) {
				throw new IllegalStateException(
						"WasmTreeShaker: surviving " + r.kind() + " reference to dropped index " + r.index());
			}
			switch (r.kind()) {
				case FUNC, TYPE_U, GLOBAL -> WasmSections.writeU(out, remap[r.index()]);
				case TYPE_S -> WasmSections.writeS(out, remap[r.index()]);
			}
			cursor = r.end();
		}
		WasmSections.writeRaw(out, WasmSections.slice(buf, cursor, buf.length));
		return out.toByteArray();
	}

	// --- Host cell hooks ---

	// The function index each hook export names, or -1 when the module does not export
	// that name at all (nothing to decide).
	private static int[] hookFunctions(List<HostCellHook> hooks, @Nullable Section exportSec) {
		int[] funcs = new int[hooks.size()];
		java.util.Arrays.fill(funcs, -1);
		if (exportSec == null || hooks.isEmpty()) {
			return funcs;
		}
		byte[] payload = exportSec.payload();
		int[] p = { 0 };
		int count = WasmSections.readU(payload, p);
		for (int i = 0; i < count; i++) {
			String name = WasmSections.readName(payload, p);
			int kind = payload[p[0]++] & 0xff;
			int index = WasmSections.readU(payload, p);
			if (kind != WasmSections.KIND_FUNC) {
				continue;
			}
			for (int h = 0; h < hooks.size(); h++) {
				if (hooks.get(h).exportName().equals(name)) {
					funcs[h] = index;
				}
			}
		}
		return funcs;
	}

	// Whether this export root is a hook not yet shown to be needed, so this round of
	// the fixpoint must not root it.
	private static boolean suppressedHook(int funcIndex, int[] hookFuncs, boolean[] hookLive) {
		for (int i = 0; i < hookFuncs.length; i++) {
			if (hookFuncs[i] == funcIndex && !hookLive[i]) {
				return true;
			}
		}
		return false;
	}

	// Whether any reachable function OTHER than the hook's own body may read the cell.
	private static boolean cellRead(int address, int hookFunc, boolean[] reachable, int numImportedFuncs,
			List<@Nullable IntList> bodyConstants, List<byte[]> codeEntries) {
		for (int i = 0; i < bodyConstants.size(); i++) {
			int funcIndex = numImportedFuncs + i;
			if (funcIndex == hookFunc || !reachable[funcIndex]) {
				continue;
			}
			@Nullable IntList constants = bodyConstants.get(i);
			if (constants != null && constants.contains(address) && mayAddress(codeEntries.get(i), address)) {
				return true;
			}
		}
		return false;
	}

	// Whether the body pushes the constant where it may be the address: not given last
	// (WasmLateConstants), nor in front of an instruction that takes a number.
	private static boolean mayAddress(byte[] entry, int address) {
		int[] p = { 0 };
		int localGroups = WasmSections.readU(entry, p);
		for (int i = 0; i < localGroups; i++) {
			WasmSections.readU(entry, p); // run length
			WasmSections.skipValType(entry, p);
		}
		int[] starts = WasmSections.instructionStarts(entry, p[0]);
		for (int i = 0; i + 2 < starts.length; i++) {
			int at = starts[i];
			int next = starts[i + 1];
			if (entry[at] == Instruction.I32_CONST && WasmSections.readS(entry, new int[] { at + 1 }) == address
					&& !WasmLateConstants.isLate(entry, at, next) && !WasmSections.isNumeric(entry[next] & 0xff)
					&& !WasmSections.isBoxing(entry, next)) {
				return true;
			}
		}
		return false;
	}

	// --- Global section ---

	// The globals the shaken module still needs: every imported one (dropping an import
	// changes the host contract, and its index is part of it), every exported one, every
	// one a SURVIVING body reads or writes, and -- transitively -- every one those
	// globals' initializer expressions name. Everything else is a definition nothing can
	// observe: the backends emit one global per top-level Lisp variable whether or not
	// the program has a reader, and a runtime whose functions the shake just dropped
	// leaves its own behind.
	private static boolean[] markLiveGlobals(List<WasmSections.GlobalEntry> globalEntries, int numImportedGlobals,
			int totalGlobals, boolean[] reachable, int numImportedFuncs, List<List<Ref>> bodyRefs,
			@Nullable Section exportSec) {
		boolean[] live = new boolean[totalGlobals];
		Deque<Integer> work = new ArrayDeque<>();
		for (int i = 0; i < numImportedGlobals; i++) {
			live[i] = true;
		}
		for (int root : exportGlobalRoots(exportSec)) {
			if (root >= 0 && root < totalGlobals && !live[root]) {
				live[root] = true;
				work.push(root);
			}
		}
		for (int i = 0; i < bodyRefs.size(); i++) {
			if (!reachable[numImportedFuncs + i]) {
				continue;
			}
			for (Ref r : bodyRefs.get(i)) {
				if (r.kind() == RefKind.GLOBAL && r.index() >= 0 && r.index() < totalGlobals && !live[r.index()]) {
					live[r.index()] = true;
					work.push(r.index());
				}
			}
		}
		while (!work.isEmpty()) {
			int g = work.pop();
			int defIndex = g - numImportedGlobals;
			if (defIndex < 0 || defIndex >= globalEntries.size()) {
				continue; // imported global: its initializer lives on the host side
			}
			for (Ref r : globalEntries.get(defIndex).refs()) {
				if (r.kind() == RefKind.GLOBAL && r.index() >= 0 && r.index() < totalGlobals && !live[r.index()]) {
					live[r.index()] = true;
					work.push(r.index());
				}
			}
		}
		return live;
	}

	private static byte[] rebuildGlobalSection(byte[] payload, List<WasmSections.GlobalEntry> entries,
			boolean[] globalLive, int numImportedGlobals, int[] funcRemap, int[] typeRemap, int[] globalRemap) {
		List<byte[]> kept = new ArrayList<>();
		for (int i = 0; i < entries.size(); i++) {
			if (!globalLive[numImportedGlobals + i]) {
				continue;
			}
			WasmSections.GlobalEntry e = entries.get(i);
			byte[] raw = WasmSections.slice(payload, e.start(), e.end());
			List<Ref> refs = new ArrayList<>(e.refs().size());
			for (Ref r : e.refs()) {
				refs.add(new Ref(r.start() - e.start(), r.end() - e.start(), r.index(), r.kind()));
			}
			kept.add(applyRefs(raw, refs, funcRemap, typeRemap, globalRemap));
		}
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(body, kept.size());
		for (byte[] entry : kept) {
			WasmSections.writeRaw(body, entry);
		}
		return body.toByteArray();
	}

	// --- Type section ---

	// Marks every type index the surviving module still names, closed over the type
	// section's own edges. A rec group is atomic: naming one member keeps them all (their
	// indices are consecutive and their structural identity is a property of the group),
	// and every member's own references are then live too.
	private static boolean[] markUsedTypes(List<TypeEntry> typeEntries, int totalTypes, List<ImportEntry> imports,
			boolean[] reachable, int numImportedFuncs, int[] defTypeIdx, List<List<Ref>> bodyRefs, List<Ref> globalRefs,
			List<Ref> tagRefs) {
		boolean[] used = new boolean[totalTypes];
		Deque<Integer> work = new ArrayDeque<>();
		// entryOf[t] = the index of the rectype entry defining type t.
		int[] entryOf = new int[totalTypes];
		for (int i = 0; i < typeEntries.size(); i++) {
			TypeEntry e = typeEntries.get(i);
			for (int k = 0; k < e.typeCount(); k++) {
				entryOf[e.firstTypeIndex() + k] = i;
			}
		}
		int funcOrdinal = 0;
		for (ImportEntry e : imports) {
			boolean kept = e.kind() != WasmSections.KIND_FUNC || reachable[funcOrdinal];
			if (e.kind() == WasmSections.KIND_FUNC) {
				funcOrdinal++;
			}
			if (kept) {
				seed(e.refs(), used, work, totalTypes);
			}
		}
		for (int i = 0; i < defTypeIdx.length; i++) {
			if (reachable[numImportedFuncs + i]) {
				seedIndex(defTypeIdx[i], used, work, totalTypes);
			}
		}
		for (int i = 0; i < bodyRefs.size(); i++) {
			if (reachable[numImportedFuncs + i]) {
				seed(bodyRefs.get(i), used, work, totalTypes);
			}
		}
		seed(globalRefs, used, work, totalTypes);
		seed(tagRefs, used, work, totalTypes);
		while (!work.isEmpty()) {
			TypeEntry e = typeEntries.get(entryOf[work.pop()]);
			for (int k = 0; k < e.typeCount(); k++) {
				used[e.firstTypeIndex() + k] = true;
			}
			for (Ref r : e.refs()) {
				seedIndex(r.index(), used, work, totalTypes);
			}
		}
		return used;
	}

	private static void seed(List<Ref> refs, boolean[] used, Deque<Integer> work, int totalTypes) {
		for (Ref r : refs) {
			if (r.kind() == RefKind.TYPE_U || r.kind() == RefKind.TYPE_S) {
				seedIndex(r.index(), used, work, totalTypes);
			}
		}
	}

	private static void seedIndex(int index, boolean[] used, Deque<Integer> work, int totalTypes) {
		if (index >= 0 && index < totalTypes && !used[index]) {
			used[index] = true;
			work.push(index);
		}
	}

	private static byte[] rebuildTypeSection(byte[] payload, List<TypeEntry> entries, boolean[] typeUsed,
			int[] funcRemap, int[] typeRemap, int[] globalRemap) {
		List<byte[]> kept = new ArrayList<>();
		for (TypeEntry e : entries) {
			if (!typeUsed[e.firstTypeIndex()]) {
				continue;
			}
			byte[] raw = WasmSections.slice(payload, e.start(), e.end());
			List<Ref> refs = new ArrayList<>(e.refs().size());
			for (Ref r : e.refs()) {
				refs.add(new Ref(r.start() - e.start(), r.end() - e.start(), r.index(), r.kind()));
			}
			kept.add(applyRefs(raw, refs, funcRemap, typeRemap, globalRemap));
		}
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(body, kept.size());
		for (byte[] entry : kept) {
			WasmSections.writeRaw(body, entry);
		}
		return body.toByteArray();
	}

	// --- Import section ---

	private static byte[] rebuildImports(List<ImportEntry> imports, boolean[] reachable, int[] funcRemap,
			int[] typeRemap, int[] globalRemap) {
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		List<ImportEntry> kept = new ArrayList<>();
		int funcOrdinal = 0;
		for (ImportEntry e : imports) {
			if (e.kind() == WasmSections.KIND_FUNC) {
				if (reachable[funcOrdinal]) {
					kept.add(e);
				}
				funcOrdinal++;
			}
			else {
				kept.add(e);
			}
		}
		WasmSections.writeU(body, kept.size());
		for (ImportEntry e : kept) {
			WasmSections.writeRaw(body, applyRefs(e.raw(), e.refs(), funcRemap, typeRemap, globalRemap));
		}
		return body.toByteArray();
	}

	// --- Function section ---

	private static byte[] rebuildFunctionSection(int[] defTypeIdx, int numImportedFuncs, boolean[] reachable,
			int[] typeRemap) {
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		List<Integer> kept = new ArrayList<>();
		for (int i = 0; i < defTypeIdx.length; i++) {
			if (reachable[numImportedFuncs + i]) {
				kept.add(typeRemap[defTypeIdx[i]]);
			}
		}
		WasmSections.writeU(body, kept.size());
		for (int t : kept) {
			WasmSections.writeU(body, t);
		}
		return body.toByteArray();
	}

	// --- Code section ---

	private static byte[] rebuildCodeSection(List<byte[]> codeEntries, List<List<Ref>> bodyRefs, int numImportedFuncs,
			boolean[] reachable, int[] funcRemap, int[] typeRemap, int[] globalRemap) {
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		List<byte[]> kept = new ArrayList<>();
		for (int i = 0; i < codeEntries.size(); i++) {
			if (reachable[numImportedFuncs + i]) {
				kept.add(applyRefs(codeEntries.get(i), bodyRefs.get(i), funcRemap, typeRemap, globalRemap));
			}
		}
		WasmSections.writeU(body, kept.size());
		for (byte[] entry : kept) {
			WasmSections.writeU(body, entry.length);
			WasmSections.writeRaw(body, entry);
		}
		return body.toByteArray();
	}

	// --- Data section ---

	/**
	 * One active data segment: its linear-memory address, its bytes, and its raw span.
	 */
	private record DataSegment(int offset, byte[] bytes, byte[] raw) {
	}

	// Only active mode-0 segments (flags 0: memory 0, i32.const offset expression) are
	// understood; anything else throws rather than risk mis-framing a segment.
	private static List<DataSegment> parseDataSection(byte[] payload) {
		int[] p = { 0 };
		int count = WasmSections.readU(payload, p);
		List<DataSegment> segments = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			int start = p[0];
			int flags = WasmSections.readU(payload, p);
			if (flags != 0) {
				throw new IllegalStateException("WasmTreeShaker: unhandled data segment flags " + flags);
			}
			int op = payload[p[0]++] & 0xff;
			if (op != 0x41) { // i32.const
				throw new IllegalStateException(
						String.format("WasmTreeShaker: unhandled data offset opcode 0x%02X", op));
			}
			int offset = WasmSections.readS(payload, p);
			int end = payload[p[0]++] & 0xff;
			if (end != 0x0B) {
				throw new IllegalStateException(
						String.format("WasmTreeShaker: unterminated data offset expression 0x%02X", end));
			}
			int len = WasmSections.readU(payload, p);
			byte[] bytes = WasmSections.slice(payload, p[0], p[0] + len);
			p[0] += len;
			segments.add(new DataSegment(offset, bytes, WasmSections.slice(payload, start, p[0])));
		}
		return segments;
	}

	// The droppable ranges no survivor -- a function body, a global's initializer --
	// still addresses. A range survives when some live i32.const lands in its PROBED
	// interval [address, address + length) -- the HALF-OPEN interval: a start or interior
	// pointer keeps its range, a bare one-past-the-end pointer does not. A body cannot
	// use a range from its end alone (it needs the base to read from), so every real
	// consumer holds a const inside the range as well, and an end pointer that is also
	// the next range's start would otherwise pin a genuinely dead neighbour -- which is
	// what kept the printer prologue's " . " alive behind "\n", and a dead
	// builtin-wrapper literal alive behind the one the program actually prints. The
	// probed interval is the range's own bytes unless the caller tied it to another, and
	// a range that names its reader functions is decided by their reachability instead
	// (see DroppableDataRange).
	private static List<DroppableDataRange> deadRanges(List<DroppableDataRange> candidates, List<DataSegment> segments,
			List<Integer> deadSegments, boolean[] reachable, int numImportedFuncs,
			List<@Nullable IntList> bodyConstants, IntList globalConstants) {
		if (candidates.isEmpty()) {
			return List.of();
		}
		IntList live = new IntList();
		live.addAll(globalConstants);
		for (int i = 0; i < bodyConstants.size(); i++) {
			@Nullable IntList constants = bodyConstants.get(i);
			if (constants != null && reachable[numImportedFuncs + i]) {
				live.addAll(constants);
			}
		}
		int[] sorted = live.toSortedArray();
		List<DroppableDataRange> dead = new ArrayList<>();
		Set<DroppableDataRange> cut = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		for (DroppableDataRange r : candidates) {
			if (r.end() <= r.start() || r.probeEnd() <= r.probeStart() || deadSegments.contains(r.segmentIndex())) {
				continue;
			}
			int base = segments.get(r.segmentIndex()).offset();
			int address = base + r.probeStart();
			int @Nullable [] readers = r.readerFuncIndices();
			boolean read = !r.follows().isEmpty() ? !cut.containsAll(r.follows())
					: readers != null ? anyOwnerAlive(readers, reachable, reachable.length)
							: containsInRange(sorted, address, address + (r.probeEnd() - r.probeStart()) - 1);
			if (!read && !(r.ownCitationKeeps() && containsInRange(sorted, base + r.start(), base + r.end() - 1))) {
				dead.add(r);
				cut.add(r);
			}
		}
		return dead;
	}

	// Whether the sorted array holds a value in [lo, hi] (both inclusive).
	private static boolean containsInRange(int[] sorted, int lo, int hi) {
		int at = java.util.Arrays.binarySearch(sorted, lo);
		int from = at >= 0 ? at : -at - 1;
		return from < sorted.length && sorted[from] <= hi;
	}

	private static IntList globalConstants(byte[] payload, List<WasmSections.GlobalEntry> globals, boolean[] live,
			int numImportedGlobals) {
		IntList constants = new IntList();
		for (int i = 0; i < globals.size(); i++) {
			if (live[numImportedGlobals + i]) {
				WasmSections.scanConstExpr(payload, new int[] { WasmSections.initializer(payload, globals.get(i)) },
						new ArrayList<>(), constants);
			}
		}
		return constants;
	}

	// Rebuilds the data section without the segments listed in deadSegments and without
	// the byte ranges listed in deadRanges (a segment carrying one keeps its surviving
	// runs, each re-emitted as its own active segment at the address it already had).
	private static byte[] rebuildDataSection(List<DataSegment> segments, List<Integer> deadSegments,
			List<DroppableDataRange> deadRanges) {
		List<byte[]> kept = new ArrayList<>();
		for (int i = 0; i < segments.size(); i++) {
			DataSegment segment = segments.get(i);
			if (deadSegments.contains(i)) {
				continue;
			}
			List<DroppableDataRange> cuts = new ArrayList<>();
			for (DroppableDataRange r : deadRanges) {
				if (r.segmentIndex() == i) {
					cuts.add(r);
				}
			}
			if (cuts.isEmpty()) {
				kept.add(segment.raw());
				continue;
			}
			cuts.sort((a, b) -> Integer.compare(a.start(), b.start()));
			int len = segment.bytes().length;
			// The runs that stay, each {start, end}.
			List<int[]> runs = new ArrayList<>();
			int cursor = 0;
			for (DroppableDataRange cut : cuts) {
				if (cut.start() > cursor) {
					runs.add(new int[] { cursor, cut.start() });
				}
				cursor = Math.max(cursor, cut.end());
			}
			if (cursor < len) {
				runs.add(new int[] { cursor, len });
			}
			// A cut of fewer bytes than the segment it would open costs is written as
			// the zeros it reads as: the run before it goes on through it.
			byte[] bytes = segment.bytes().clone();
			for (DroppableDataRange cut : cuts) {
				java.util.Arrays.fill(bytes, Math.max(0, cut.start()), Math.min(len, cut.end()), (byte) 0);
			}
			int from = -1;
			int to = -1;
			for (int[] run : runs) {
				if (from >= 0 && activeSegmentSize(segment.offset() + from,
						run[1] - from) < activeSegmentSize(segment.offset() + from, to - from)
								+ activeSegmentSize(segment.offset() + run[0], run[1] - run[0])) {
					to = run[1];
					continue;
				}
				if (from >= 0) {
					kept.add(activeSegment(segment.offset() + from, WasmSections.slice(bytes, from, to)));
				}
				from = run[0];
				to = run[1];
			}
			if (from >= 0) {
				kept.add(activeSegment(segment.offset() + from, WasmSections.slice(bytes, from, to)));
			}
		}
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(body, kept.size());
		for (byte[] segment : kept) {
			WasmSections.writeRaw(body, segment);
		}
		return body.toByteArray();
	}

	// The bytes of an active mode-0 data segment of so many bytes at an offset.
	private static int activeSegmentSize(int offset, int length) {
		return activeSegment(offset, new byte[0]).length - 1 + unsignedLebSize(length) + length;
	}

	private static int unsignedLebSize(int value) {
		int size = 1;
		while ((value >>>= 7) != 0) {
			size++;
		}
		return size;
	}

	// One active mode-0 data segment: flags 0, an i32.const offset expression, then the
	// bytes.
	private static byte[] activeSegment(int offset, byte[] bytes) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(out, 0); // flags: active, memory 0
		out.write(0x41); // i32.const
		WasmSections.writeS(out, offset);
		out.write(0x0B); // end
		WasmSections.writeU(out, bytes.length);
		WasmSections.writeRaw(out, bytes);
		return out.toByteArray();
	}

	/**
	 * The defined functions any export or the start function reaches through call edges,
	 * indexed by DEFINED ordinal. A superset of what {@link #shake} keeps: the shake
	 * roots the same set minus the host-cell hooks it proves dead, so a function outside
	 * this set is dropped whatever its body says. That is what lets a pass that runs in
	 * front of the shake, rewrites a body only in isolation and never adds a call
	 * ({@link WasmLocalSink}) leave the others as they are.
	 * @param sections the module's parsed sections
	 * @param bodies the code entries, as {@link WasmSections#parseCodeEntries} returns
	 * them
	 * @return one flag per code entry
	 */
	static boolean[] reachableBodies(List<Section> sections, List<byte[]> bodies) {
		@Nullable Section importSec = WasmSections.find(sections, SEC_IMPORT);
		int numImportedFuncs = 0;
		if (importSec != null) {
			for (ImportEntry e : WasmSections.parseImports(importSec.payload())) {
				if (e.kind() == WasmSections.KIND_FUNC) {
					numImportedFuncs++;
				}
			}
		}
		int totalFuncs = numImportedFuncs + bodies.size();
		boolean[] reachable = new boolean[totalFuncs];
		Deque<Integer> work = new ArrayDeque<>();
		for (int root : exportFuncRoots(WasmSections.find(sections, SEC_EXPORT))) {
			if (root >= 0 && root < totalFuncs && !reachable[root]) {
				reachable[root] = true;
				work.push(root);
			}
		}
		@Nullable Section startSec = WasmSections.find(sections, SEC_START);
		if (startSec != null) {
			int root = WasmSections.readU(startSec.payload(), new int[] { 0 });
			if (root >= 0 && root < totalFuncs && !reachable[root]) {
				reachable[root] = true;
				work.push(root);
			}
		}
		while (!work.isEmpty()) {
			int defIndex = work.pop() - numImportedFuncs;
			if (defIndex < 0) {
				continue;
			}
			for (Ref r : WasmSections.scanBody(bodies.get(defIndex))) {
				if (r.kind() == RefKind.FUNC && r.index() >= 0 && r.index() < totalFuncs && !reachable[r.index()]) {
					reachable[r.index()] = true;
					work.push(r.index());
				}
			}
		}
		return Arrays.copyOfRange(reachable, numImportedFuncs, totalFuncs);
	}

	/**
	 * The calls a module makes through a function VALUE, and who makes the values -- the
	 * edge a plain call graph cannot see. A dispatcher's {@code call} to a valued target
	 * is followed only once a reachable function makes that value: a closure created only
	 * in a function nothing reaches can never arrive at the dispatcher, so its arm keeps
	 * nothing alive.
	 *
	 * @param dispatchers the functions whose calls to a target in {@code targetValues}
	 * are calls through a value; every other call in them is an ordinary edge
	 * @param targetValues module function index to the value a dispatcher call of it
	 * serves
	 * @param makers module function index to the values its body makes
	 * @param alwaysMade the values made whatever the module keeps
	 */
	public record ValueCalls(Set<Integer> dispatchers, Map<Integer, Integer> targetValues,
			Map<Integer, Set<Integer>> makers, Set<Integer> alwaysMade) {
	}

	/**
	 * What {@link #valueReach} answers.
	 *
	 * @param made the values the module can make
	 * @param reached the functions the module can reach
	 */
	public record ValueReach(Set<Integer> made, Set<Integer> reached) {
	}

	/**
	 * The values a module can make, and the functions it can reach: those of
	 * {@link ValueCalls#alwaysMade()} and every value a function makes that the roots
	 * reach (exports and the start function, as {@link #shake} roots them), where a
	 * dispatcher's call through a value is followed only once that value is made. A
	 * dispatcher arm whose value is absent from the answer can never be taken; the caller
	 * rebuilds the dispatchers without it, since a {@code call} left in a body would keep
	 * its target whatever this says.
	 * @param module a core WASM module
	 * @param replaced code entries to read in place of the module's own, by module
	 * function index
	 * @param calls the value edges and their makers
	 * @return the made values and the reached functions
	 */
	public static ValueReach valueReach(byte[] module, Map<Integer, byte[]> replaced, ValueCalls calls) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section importSec = WasmSections.find(sections, SEC_IMPORT);
		int numImportedFuncs = 0;
		if (importSec != null) {
			for (ImportEntry e : WasmSections.parseImports(importSec.payload())) {
				if (e.kind() == WasmSections.KIND_FUNC) {
					numImportedFuncs++;
				}
			}
		}
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		List<byte[]> bodies = codeSec == null ? List.of() : WasmSections.parseCodeEntries(codeSec.payload());
		int totalFuncs = numImportedFuncs + bodies.size();
		Set<Integer> made = new HashSet<>(calls.alwaysMade());
		// value -> the targets a reached dispatcher calls through it, waiting for it.
		Map<Integer, List<Integer>> waiting = new HashMap<>();
		boolean[] reachable = new boolean[totalFuncs];
		Deque<Integer> work = new ArrayDeque<>();
		List<Integer> roots = new ArrayList<>();
		for (int root : exportFuncRoots(WasmSections.find(sections, SEC_EXPORT))) {
			roots.add(root);
		}
		@Nullable Section startSec = WasmSections.find(sections, SEC_START);
		if (startSec != null) {
			roots.add(WasmSections.readU(startSec.payload(), new int[] { 0 }));
		}
		for (int root : roots) {
			reach(root, reachable, work);
		}
		while (!work.isEmpty()) {
			int fn = work.pop();
			for (int value : calls.makers().getOrDefault(fn, Set.of())) {
				if (made.add(value)) {
					for (int target : waiting.getOrDefault(value, List.of())) {
						reach(target, reachable, work);
					}
				}
			}
			int defIndex = fn - numImportedFuncs;
			if (defIndex < 0) {
				continue;
			}
			boolean dispatcher = calls.dispatchers().contains(fn);
			for (Ref r : WasmSections.scanBody(replaced.getOrDefault(fn, bodies.get(defIndex)))) {
				if (r.kind() != RefKind.FUNC) {
					continue;
				}
				@Nullable Integer value = dispatcher ? calls.targetValues().get(r.index()) : null;
				if (value != null && !made.contains(value)) {
					waiting.computeIfAbsent(value, k -> new ArrayList<>()).add(r.index());
				}
				else {
					reach(r.index(), reachable, work);
				}
			}
		}
		Set<Integer> reached = new HashSet<>();
		for (int fn = 0; fn < totalFuncs; fn++) {
			if (reachable[fn]) {
				reached.add(fn);
			}
		}
		return new ValueReach(made, reached);
	}

	private static void reach(int fn, boolean[] reachable, Deque<Integer> work) {
		if (fn >= 0 && fn < reachable.length && !reachable[fn]) {
			reachable[fn] = true;
			work.push(fn);
		}
	}

	// --- Export / start sections ---

	static int[] exportGlobalRoots(@Nullable Section exportSec) {
		return WasmSections.exported(exportSec, WasmSections.KIND_GLOBAL);
	}

	private static int[] exportFuncRoots(@Nullable Section exportSec) {
		return WasmSections.exportedFunctions(exportSec);
	}

}
