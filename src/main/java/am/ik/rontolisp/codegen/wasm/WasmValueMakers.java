package am.ik.rontolisp.codegen.wasm;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Which emitted function MAKES each function value: the funcIds Pass 2 materializes as a
 * closure ({@code Ctx.valueFuncIds}), each with the module function whose body was being
 * compiled when its {@code i32.const funcId; ...; struct.new $closure} was written.
 *
 * <p>
 * A funcId joins the dispatch ladders wherever its {@code (lambda ...)} / {@code #'name}
 * is compiled -- a body the tree shaker then drops included -- and the ladder's
 * {@code call} would keep the callee, and everything it reaches, for a value nothing can
 * make. This is the half of the answer only the compiler knows: the shake asks it
 * ({@code WasmTreeShaker.valueReach}) which values a KEPT function makes, and the ladders
 * are rebuilt over those ({@code .kb/optimize-dead-code-elimination.md}, "A ladder arm
 * lives while a kept function makes its value").
 *
 * <p>
 * The unit is the function a Pass 2 driver is compiling: a defun (Pass 2a),
 * {@code _start} (Pass 2b, its top-level chunks included -- each is called from
 * {@code _start} directly), a lambda (Pass 2c). A body compiled while one of those is
 * open -- an async lambda's resume halves, a top-level chunk -- is reached only through
 * code that unit emitted, so crediting the unit is never later than the truth. A function
 * several sites call and the first to ask compiles (a quoted datum's builder) is a unit
 * of its own ({@link #enter}): the first to ask may be the one nothing reaches. A value
 * made while no unit is open is {@link #UNATTRIBUTED}: made unconditionally.
 */
final class WasmValueMakers {

	/** The maker of a value no unit was open for: every module makes it. */
	static final int UNATTRIBUTED = -1;

	private int unit = UNATTRIBUTED;

	private final Map<Integer, Set<Integer>> makers = new HashMap<>();

	private final Map<String, Set<Integer>> spellers = new HashMap<>();

	private final Map<String, Set<Integer>> testers = new HashMap<>();

	private final Set<Integer> evaluators = new HashSet<>();

	private final Map<Integer, Set<Integer>> reporters = new HashMap<>();

	private Set<String> walked = Set.of();

	private Set<Integer> tableReaders = Set.of();

	/**
	 * Opens the unit every value noted until {@link #close} is credited to.
	 * @param funcIndex the module index (before host-import injection) of the function
	 * being compiled
	 */
	void open(int funcIndex) {
		this.unit = funcIndex;
	}

	/**
	 * Opens a unit within the open one, for a body compiled while that one is.
	 * @param funcIndex the module index of the function being compiled
	 * @return the unit open so far, which {@link #open} takes back
	 */
	int enter(int funcIndex) {
		int outer = this.unit;
		this.unit = funcIndex;
		return outer;
	}

	/** Closes the open unit: a value noted now is {@link #UNATTRIBUTED}. */
	void close() {
		this.unit = UNATTRIBUTED;
	}

	/**
	 * Records that the open unit makes {@code funcId}'s value.
	 * @param funcId the funcId just materialized as a closure
	 */
	void note(int funcId) {
		this.makers.computeIfAbsent(funcId, k -> new HashSet<>()).add(this.unit);
	}

	/**
	 * Records that the open unit checks a count of arguments in the name of
	 * {@code funcId}'s function: the shape it checks by carries the funcId, whether or
	 * not anything makes that function's value.
	 * @param funcId the funcId a wrong count's report is to name
	 */
	void noteReported(int funcId) {
		this.reporters.computeIfAbsent(funcId, k -> new HashSet<>()).add(this.unit);
	}

	/**
	 * The functions some unit checks a count in the name of.
	 * @return their funcIds
	 */
	Set<Integer> reported() {
		return this.reporters.keySet();
	}

	/**
	 * The functions a function that is left checks a count in the name of.
	 * @param kept the functions left, by module index
	 * @return their funcIds
	 */
	Set<Integer> reported(IntPredicate kept) {
		Set<Integer> reported = new HashSet<>();
		this.reporters.forEach((funcId, units) -> {
			if (units.stream().anyMatch(unit -> unit == UNATTRIBUTED || kept.test(unit))) {
				reported.add(funcId);
			}
		});
		return reported;
	}

	/**
	 * Records that the open unit spells a literal a run-time designator can carry.
	 * @param spelling the literal's spelling
	 */
	void noteSpelling(String spelling) {
		this.spellers.computeIfAbsent(spelling, k -> new HashSet<>()).add(this.unit);
	}

	/**
	 * Records the spellings a package walk makes at run time. No literal holds one.
	 * @param spellings the spellings
	 * @param readers the functions that take a symbol out of the table that packs them
	 */
	void noteWalked(Set<String> spellings, Set<Integer> readers) {
		this.walked = spellings;
		this.tableReaders = readers;
	}

	/**
	 * Records that the open unit compares a run-time name with {@code name}, which it
	 * hands to nothing (a {@code %symbol-is} test).
	 * @param name the name compared with
	 */
	void noteTested(String name) {
		this.testers.computeIfAbsent(name, k -> new HashSet<>()).add(this.unit);
	}

	/**
	 * Records that the open unit evaluates a form: the call of {@code _eval} a program
	 * writes, where {@code _store}'s own is of a variable's name alone.
	 */
	void noteEvaluation() {
		this.evaluators.add(this.unit);
	}

	/**
	 * The functions that evaluate a form.
	 * @return the functions whose bodies hold an {@code eval} ({@link #UNATTRIBUTED} for
	 * one outside any unit)
	 */
	Set<Integer> evaluators() {
		return this.evaluators;
	}

	/**
	 * Whether a function holds a symbol, as a literal or to compare a run-time name with.
	 * @param symbol the spellings asked about
	 * @param kept the functions asked, by module index
	 * @return whether one of them, or code outside any unit, holds one
	 */
	boolean holdsSymbol(Predicate<String> symbol, IntPredicate kept) {
		return Stream.of(this.spellers, this.testers)
			.flatMap(holders -> holders.entrySet().stream())
			.anyMatch(held -> symbol.test(held.getKey())
					&& held.getValue().stream().anyMatch(unit -> unit == UNATTRIBUTED || kept.test(unit)));
	}

	/**
	 * The functions that hand out a spelling.
	 * @param spelling the spelling
	 * @return the functions whose bodies hold it ({@link #UNATTRIBUTED} for a literal
	 * spelled outside any unit), and the readers of the package table for one it packs
	 */
	Set<Integer> spellers(String spelling) {
		Set<Integer> literal = this.spellers.getOrDefault(spelling, Set.of());
		if (!this.walked.contains(spelling)) {
			return literal;
		}
		Set<Integer> all = new HashSet<>(literal);
		all.addAll(this.tableReaders);
		return all;
	}

	/**
	 * Every value and the functions that make it.
	 * @return funcId to maker function indices ({@link #UNATTRIBUTED} among them for a
	 * value made outside any unit)
	 */
	Map<Integer, Set<Integer>> makers() {
		return this.makers;
	}

}
