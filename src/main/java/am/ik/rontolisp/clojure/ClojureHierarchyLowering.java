package am.ik.rontolisp.clojure;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceLocation;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * Hierarchy forms of the Clojure lowering: the derivation runtime and its operators.
 *
 * <p>
 * One slice of {@link ClojureLowering}: every method takes the hub as its first argument
 * and re-enters it for subforms.
 */
final class ClojureHierarchyLowering {

	private ClojureHierarchyLowering() {
	}

	/**
	 * The global hierarchy value: a map of {@code :parents}, {@code :ancestors} and
	 * {@code :descendants} tables, rebound by every global {@code derive}/
	 * {@code underive}. A lone {@code %} no mangled identifier spells, so no user
	 * definition can collide with it (like the multimethod helpers).
	 */
	static final String HIERARCHY_GLOBAL = "C%H-GLOBAL";

	static final String HIERARCHY_DISPATCH = "C%H-DISPATCH";

	/** The method a dispatch value reaches past an exact miss, or nil. */
	static final String HIERARCHY_FIND = "C%H-FIND";

	/** {@code MultiFn.getMethod} of a run-time dispatch value, or nil. */
	static final String HIERARCHY_GET_METHOD = "C%H-GET-METHOD";

	/** The stored key {@code =} to a lookup key ({@code clojure.lisp}). */
	private static final String TABLE_KEY = "RONTOLISP::%CLOJURE-TABLE-KEY";

	/** The preference store ({@code clojure.lisp}): under the pair's structural key. */
	static final String PREFER_ADD = "RONTOLISP::%CLOJURE-PREFER-ADD";

	/** The global hierarchy value as a form. */
	static LispVal hierarchyGlobal() {
		return new LispSymbol(HIERARCHY_GLOBAL);
	}

	/**
	 * A raw call over already-built forms: the hierarchy runtime is Common Lisp, so its
	 * heads name core operations directly (never mangled, never re-lowered).
	 */
	static LispVal hfn(String head, LispVal... args) {
		List<LispVal> out = new ArrayList<>();
		out.add(new LispSymbol(head));
		out.addAll(List.of(args));
		return ClojureLowerUtil.list(out);
	}

	/** A hierarchy map key: the keyword wrapper over its spelling. */
	static LispVal hkey(String spelling) {
		return ClojureCollectionLowering.keywordForm(spelling);
	}

	static LispVal hdefun(String name, List<LispVal> params, LispVal... body) {
		List<LispVal> form = new ArrayList<>();
		form.add(ClojureLowerUtil.sym("defun"));
		form.add(new LispSymbol(name));
		form.add(ClojureLowerUtil.list(params));
		form.addAll(List.of(body));
		return ClojureLowerUtil.list(form);
	}

	/**
	 * A labels binding: {@code (name (params) body)} as one binding form.
	 */
	static LispVal hfnDef(String name, List<LispVal> params, LispVal body) {
		return ClojureLowerUtil.list(new LispSymbol(name), ClojureLowerUtil.list(params), body);
	}

	/**
	 * A labels form over prebuilt bindings: no inline nesting, so the parentheses stay
	 * countable.
	 */
	static LispVal hlabels(List<LispVal> fns, LispVal... body) {
		List<LispVal> form = new ArrayList<>();
		form.add(ClojureLowerUtil.sym("labels"));
		form.add(ClojureLowerUtil.list(fns));
		form.addAll(List.of(body));
		return ClojureLowerUtil.list(form);
	}

	/**
	 * A let over prebuilt bindings (sequential, like the rest of the lowering).
	 */
	static LispVal hlet(List<LispVal> bindings, LispVal... body) {
		List<LispVal> form = new ArrayList<>();
		form.add(ClojureLowerUtil.sym("let*"));
		form.add(ClojureLowerUtil.list(bindings));
		form.addAll(List.of(body));
		return ClojureLowerUtil.list(form);
	}

	static LispVal hmiss(LispSymbol miss) {
		return ClojureLowerUtil.list(miss, hfn("LIST", ClojureLowering.NIL_CONST));
	}

	/**
	 * The hierarchy runtime, spliced once behind the false binding when the program uses
	 * hierarchies: set helpers over the wrapped-set shape, the global hierarchy value,
	 * the transitive {@code isa?}, and the multimethod miss search (candidates through
	 * {@code isa?}, the strictly most specific, {@code prefer-method} ties). Pure
	 * lowering over the shared table runtime, so every backend runs it unchanged.
	 */
	static List<LispVal> hierarchyRuntime(ClojureLowering ctx) {
		List<LispVal> runtime = new ArrayList<>();
		LispSymbol table = new LispSymbol("table");
		LispSymbol key = new LispSymbol("key");
		LispSymbol setv = new LispSymbol("setv");
		LispSymbol member = new LispSymbol("member");
		LispSymbol members = new LispSymbol("members");
		LispSymbol nt = new LispSymbol("nt");
		LispSymbol miss = new LispSymbol("miss");
		LispSymbol found = new LispSymbol("found");
		LispSymbol pl = new LispSymbol("pl");
		LispSymbol p = new LispSymbol("p");
		LispSymbol acc = new LispSymbol("acc");
		LispSymbol x = new LispSymbol("x");
		LispSymbol lst = new LispSymbol("lst");
		LispSymbol h = new LispSymbol("h");
		LispSymbol child = new LispSymbol("child");
		LispSymbol parent = new LispSymbol("parent");
		LispSymbol parents = new LispSymbol("parents");
		LispSymbol anc = new LispSymbol("anc");
		LispSymbol desc = new LispSymbol("desc");
		LispSymbol done = new LispSymbol("done");
		LispSymbol c = new LispSymbol("c");
		LispSymbol c0 = new LispSymbol("c0");
		LispSymbol as = new LispSymbol("as");
		LispSymbol stack = new LispSymbol("stack");
		LispSymbol ps = new LispSymbol("ps");
		LispSymbol parts = new LispSymbol("parts");
		LispSymbol pc = new LispSymbol("pc");
		LispSymbol d = new LispSymbol("d");
		LispSymbol i = new LispSymbol("i");
		LispSymbol n = new LispSymbol("n");
		LispSymbol m = new LispSymbol("m");
		LispSymbol y = new LispSymbol("y");
		LispSymbol others = new LispSymbol("others");
		LispSymbol cs = new LispSymbol("cs");
		LispSymbol cands = new LispSymbol("cands");
		LispSymbol hier = new LispSymbol("hier");
		LispSymbol prefers = new LispSymbol("prefers");
		LispSymbol methods = new LispSymbol("methods");
		LispSymbol dv = new LispSymbol("dv");
		LispSymbol args = new LispSymbol("args");
		LispSymbol name = new LispSymbol("name");
		LispSymbol def = new LispSymbol("default");
		LispSymbol meth = new LispSymbol("meth");
		LispSymbol surv = new LispSymbol("surv");
		LispSymbol pick = new LispSymbol("pick");
		LispSymbol object = new LispSymbol("object");
		LispSymbol ss = new LispSymbol("ss");
		LispSymbol s = new LispSymbol("s");
		// (defun c%h-copy-table (table) ...)
		runtime.add(hdefun("C%H-COPY-TABLE", List.of(table), ClojureCollectionLowering.copyTable(table)));
		// (defun c%h-empty-set () (list :c%set (make-hash-table ...)))
		runtime.add(hdefun("C%H-EMPTY-SET", List.of(),
				hfn("LIST", ClojureCollectionLowering.SET_TAG, ClojureCollectionLowering.makeTable())));
		// (defun c%h-get-set (table key) ...) with a nil-table guard
		runtime
			.add(hdefun("C%H-GET-SET", List.of(table, key),
					hfn("IF", hfn("NULL", table), hfn("C%H-EMPTY-SET"),
							ClojureLowerUtil.letForm(List.of(hmiss(miss)), List.of(ClojureLowerUtil.letForm(
									List.of(ClojureLowerUtil.list(found, hfn("GETHASH", key, table, miss))),
									List.of(hfn("IF", hfn("EQ", found, miss), hfn("C%H-EMPTY-SET"), found))))))));
		// (defun c%h-set-add (setv member) ...)
		runtime.add(hdefun("C%H-SET-ADD", List.of(setv, member),
				ClojureLowerUtil.letForm(List.of(ClojureLowerUtil.list(nt, hfn("C%H-COPY-TABLE", hfn("CADR", setv)))),
						List.of(hfn("SETF", hfn("GETHASH", member, nt), member),
								hfn("LIST", ClojureCollectionLowering.SET_TAG, nt)))));
		// (defun c%h-add-all (setv members) ...)
		LispVal addAllWalk = hfnDef("WALK", List.of(p),
				hfn("IF", hfn("NULL", p), ClojureLowering.NIL_CONST, hfn("PROGN",
						hfn("SETF", hfn("GETHASH", hfn("CAR", p), nt), hfn("CAR", p)), hfn("WALK", hfn("CDR", p)))));
		runtime.add(hdefun("C%H-ADD-ALL", List.of(setv, members),
				hlet(List.of(ClojureLowerUtil.list(nt, hfn("C%H-COPY-TABLE", hfn("CADR", setv)))),
						hlabels(List.of(addAllWalk), hfn("WALK", members)),
						hfn("LIST", ClojureCollectionLowering.SET_TAG, nt))));
		// (defun c%h-set-list (setv) ...): the members of a set wrapper
		LispVal setListWalk = hfnDef("WALK", List.of(p, acc), hfn("IF", hfn("NULL", p), acc,
				hfn("WALK", hfn("CDR", hfn("CDR", p)), hfn("CONS", hfn("CAR", p), acc))));
		runtime.add(hdefun("C%H-SET-LIST", List.of(setv),
				hlet(List.of(ClojureLowerUtil.list(pl, ClojureCollectionLowering.tablePlist(hfn("CADR", setv)))),
						hlabels(List.of(setListWalk), hfn("WALK", pl, ClojureLowering.NIL_CONST)))));
		// (defun c%h-mem? (x lst) ...): equal membership, t-or-nil
		LispVal memWalk = hfnDef("WALK", List.of(p), hfn("IF", hfn("NULL", p), ClojureLowering.NIL_CONST,
				hfn("IF", hfn("EQUAL", hfn("CAR", p), x), ClojureLowering.TRUE_CONST, hfn("WALK", hfn("CDR", p)))));
		runtime.add(hdefun("C%H-MEM?", List.of(x, lst), hlabels(List.of(memWalk), hfn("WALK", lst))));
		// (defun c%h-rebuild (parents) ...): transitive ancestors and descendants
		LispVal rebuildEach = hfnDef("EACH", List.of(ps),
				hfn("IF", hfn("NULL", ps), ClojureLowering.NIL_CONST,
						hfn("PROGN", hfn("SETF", acc, hfn("C%H-ADD-ALL", acc,
								hfn("CONS", hfn("CAR", ps),
										hfn("C%H-SET-LIST", hfn("WALK", hfn("CAR", ps), hfn("CONS", c, stack)))))),
								hfn("EACH", hfn("CDR", ps)))));
		LispVal walkFn = hfnDef("WALK", List.of(c, stack),
				hfn("IF", hfn("EQ", hfn("GETHASH", c, done, miss), miss),
						hfn("IF", hfn("C%H-MEM?", c, stack), hfn("C%H-EMPTY-SET"),
								hlet(List.of(ClojureLowerUtil.list(acc, hfn("C%H-EMPTY-SET"))),
										hlabels(List.of(rebuildEach),
												hfn("EACH", hfn("C%H-SET-LIST", hfn("C%H-GET-SET", parents, c)))),
										hfn("SETF", hfn("GETHASH", c, done), ClojureLowering.TRUE_CONST),
										hfn("SETF", hfn("GETHASH", c, anc), acc), acc)),
						hfn("C%H-GET-SET", anc, c)));
		LispVal driveFn = hfnDef("DRIVE", List.of(p), hfn("IF", hfn("NULL", p), ClojureLowering.NIL_CONST, hfn("PROGN",
				hfn("WALK", hfn("CAR", p), ClojureLowering.NIL_CONST), hfn("DRIVE", hfn("CDR", hfn("CDR", p))))));
		LispVal invEach = hfnDef("EACH2", List.of(as, c0),
				hfn("IF", hfn("NULL", as), ClojureLowering.NIL_CONST,
						hfn("PROGN",
								hfn("SETF", hfn("GETHASH", hfn("CAR", as), desc),
										hfn("C%H-SET-ADD", hfn("C%H-GET-SET", desc, hfn("CAR", as)), c0)),
								hfn("EACH2", hfn("CDR", as), c0))));
		LispVal invFn = hfnDef("INV", List.of(p), hfn("IF", hfn("NULL", p), ClojureLowering.NIL_CONST,
				hfn("PROGN",
						hlabels(List.of(invEach), hfn("EACH2", hfn("C%H-SET-LIST", hfn("CADR", p)), hfn("CAR", p))),
						hfn("INV", hfn("CDR", hfn("CDR", p))))));
		runtime.add(hdefun("C%H-REBUILD", List.of(parents),
				hlet(List.of(ClojureLowerUtil.list(anc, ClojureCollectionLowering.makeTable()),
						ClojureLowerUtil.list(desc, ClojureCollectionLowering.makeTable()),
						ClojureLowerUtil.list(done, ClojureCollectionLowering.makeTable()), hmiss(miss)),
						hlabels(List.of(walkFn, driveFn, invFn),
								hfn("DRIVE", ClojureCollectionLowering.tablePlist(parents)),
								hfn("INV", ClojureCollectionLowering.tablePlist(anc))),
						hfn("LIST", anc, desc))));
		// (defun c%h-new-map (parents anc desc) ...): the three tables as a hierarchy
		// value
		LispSymbol newParents = new LispSymbol("new-parents");
		LispSymbol newAnc = new LispSymbol("new-anc");
		LispSymbol newDesc = new LispSymbol("new-desc");
		LispVal newMap = ClojureCollectionLowering.tableFromPlist(
				hfn("LIST", hkey("parents"), newParents, hkey("ancestors"), newAnc, hkey("descendants"), newDesc));
		runtime.add(hdefun("C%H-NEW-MAP", List.of(newParents, newAnc, newDesc), newMap));
		runtime.addAll(deriveDefuns(ctx));
		// (defun c%h-vec-isa? (h c p i n m) ...): element-wise vector derivation
		runtime.add(hdefun("C%H-VEC-ISA?", List.of(h, c, p, i, n, m),
				hfn("IF", hfn("NOT", hfn("EQL", n, m)), ClojureLowering.NIL_CONST,
						hfn("IF", hfn(">=", i, n), ClojureLowering.TRUE_CONST,
								hfn("IF", hfn("C%H-ISA?", h, hfn("AREF", c, i), hfn("AREF", p, i)),
										hfn("C%H-VEC-ISA?", h, c, p, hfn("+", i, new LispInteger(1)), n, m),
										ClojureLowering.NIL_CONST)))));
		// (defun c%h-not-empty (setv) ...): the oracle's not-empty over a reader's set
		runtime.add(hdefun("C%H-NOT-EMPTY", List.of(setv),
				hfn("IF", hfn("EQL", hfn("HASH-TABLE-COUNT", hfn("CADR", setv)), new LispInteger(0)),
						ClojureLowering.NIL_CONST, setv)));
		// isa? and the parents/ancestors/descendants reads, the class rows' versions
		// where a class is spelled
		List<LispVal> rows = ctx.usedClassChains ? classRowForms(ctx, false) : List.of();
		if (!rows.isEmpty()) {
			runtime.addAll(classChainRuntime(ctx));
			runtime.addAll(rows);
		}
		else {
			runtime.add(basicIsaDefun(ctx));
			runtime.addAll(readerDefuns(false, false, false));
		}
		runtime.add(hdefun("C%H-EMPTY", List.of(),
				ClojureCollectionLowering.tableFromPlist(hfn("LIST", hkey("parents"),
						ClojureCollectionLowering.makeTable(), hkey("ancestors"), ClojureCollectionLowering.makeTable(),
						hkey("descendants"), ClojureCollectionLowering.makeTable()))));
		// (defun c%h-pref-key (v) ...): what a preference keeps V under -- a class
		// value its name, anything else itself -- so a prefer-method of a class and a
		// defmethod a library stores under the class itself meet; a class spelling is
		// kept under its keyword too (preferKeys)
		runtime.add(hdefun("C%H-PREF-KEY", List.of(x), hfn("OR", hfn("RONTOLISP::%CLOJURE-EXTENDS-CLASS-NAME", x), x)));
		// (defun c%h-preferred? (x y prefers) ...)
		LispVal prefPair = hfn("LIST", hfn("C%H-PREF-KEY", x), hfn("C%H-PREF-KEY", y));
		if (ctx.structuralPrefers) {
			// a preference keyed by a vector, a class value or a computed value: the
			// pair is found by its structural representative
			prefPair = hfn(ClojureHierarchyLowering.TABLE_KEY, prefPair, prefers);
		}
		runtime.add(hdefun("C%H-PREFERRED?", List.of(x, y, prefers),
				hlet(List.of(hmiss(miss)), hfn("IF", hfn("EQ", hfn("GETHASH", prefPair, prefers, miss), miss),
						ClojureLowering.NIL_CONST, ClojureLowering.TRUE_CONST))));
		// (defun c%h-more-specific? (c d hier) ...): c descends from d, not vice versa
		runtime.add(hdefun("C%H-MORE-SPECIFIC?", List.of(c, d, hier),
				hfn("IF", hfn("C%H-ISA?", hier, c, d),
						hfn("IF", hfn("C%H-ISA?", hier, d, c), ClojureLowering.NIL_CONST, ClojureLowering.TRUE_CONST),
						ClojureLowering.NIL_CONST)));
		// (defun c%h-survivors (cands hier prefers) ...): undominated candidates
		LispVal badFn = hfnDef("BAD?", List.of(d, others),
				hfn("IF", hfn("NULL", others), ClojureLowering.NIL_CONST,
						hfn("IF",
								hfn("AND", hfn("C%H-MORE-SPECIFIC?", hfn("CAR", others), d, hier),
										hfn("NOT", hfn("EQUAL", hfn("CAR", others), d)),
										hfn("NOT", hfn("C%H-PREFERRED?", d, hfn("CAR", others), prefers))),
								ClojureLowering.TRUE_CONST, hfn("BAD?", d, hfn("CDR", others)))));
		LispVal keepFn = hfnDef("KEEP", List.of(cs, acc), hfn("IF", hfn("NULL", cs), acc, hfn("KEEP", hfn("CDR", cs),
				hfn("IF", hfn("BAD?", hfn("CAR", cs), cands), acc, hfn("CONS", hfn("CAR", cs), acc)))));
		runtime.add(hdefun("C%H-SURVIVORS", List.of(cands, hier, prefers),
				hlabels(List.of(badFn, keepFn), hfn("KEEP", cands, ClojureLowering.NIL_CONST))));
		// (defun c%h-candidates (methods hier dv) ...): methods the value descends from
		LispVal candWalk = hfnDef("WALK", List.of(p, acc),
				hfn("IF", hfn("NULL", p), acc, hfn("WALK", hfn("CDR", hfn("CDR", p)),
						hfn("IF", hfn("C%H-ISA?", hier, dv, hfn("CAR", p)), hfn("CONS", hfn("CAR", p), acc), acc))));
		runtime.add(hdefun("C%H-CANDIDATES", List.of(methods, hier, dv),
				hlet(List.of(ClojureLowerUtil.list(pl, ClojureCollectionLowering.tablePlist(methods))),
						hlabels(List.of(candWalk), hfn("WALK", pl, ClojureLowering.NIL_CONST)))));
		// (defun c%h-pick (surv prefers) ...): the survivor preferred over every other
		LispVal beatsFn = hfnDef("BEATS-ALL?", List.of(s, others),
				hfn("IF", hfn("NULL", others), ClojureLowering.TRUE_CONST,
						hfn("IF", hfn("EQUAL", hfn("CAR", others), s), hfn("BEATS-ALL?", s, hfn("CDR", others)),
								hfn("IF", hfn("C%H-PREFERRED?", s, hfn("CAR", others), prefers),
										hfn("BEATS-ALL?", s, hfn("CDR", others)), ClojureLowering.NIL_CONST))));
		LispVal findFn = hfnDef("FIND", List.of(ss), hfn("IF", hfn("NULL", ss), ClojureLowering.NIL_CONST,
				hfn("IF", hfn("BEATS-ALL?", hfn("CAR", ss), surv), hfn("CAR", ss), hfn("FIND", hfn("CDR", ss)))));
		runtime.add(hdefun("C%H-PICK", List.of(surv, prefers), hlabels(List.of(beatsFn, findFn), hfn("FIND", surv))));
		// (defun c%h-dispatch (name methods prefers hier default dv args) ...)
		LispVal nilMarker = hfn("AND", hfn("CONSP", dv), hfn("EQ", hfn("CAR", dv), ClojureCollectionLowering.NIL_TAG));
		LispVal shown = hfn("IF", nilMarker, LispString.literal("null"),
				hfn("RONTOLISP::%CLOJURE-STR-OF", dv, LispString.literal("nil"), ClojureLowering.NIL_CONST));
		LispVal noMethod = hfn(ClojureRefusals.ILLEGAL_ARGUMENT,
				hfn("CONCATENATE", ClojureLowerUtil.quoted("string"), LispString.literal("No method in multimethod '"),
						name, LispString.literal("' for dispatch value: "), shown));
		runtime.add(findDefun(ctx));
		// (defun c%h-dispatch (name methods prefers hier default object dv args) ...)
		runtime.add(hdefun(HIERARCHY_DISPATCH, List.of(name, methods, prefers, hier, def, object, dv, args),
				hlet(List.of(ClojureLowerUtil.list(meth,
						hfn(HIERARCHY_FIND, name, methods, prefers, hier, def, object, dv))),
						hfn("IF", meth, hfn("APPLY", meth, args), noMethod))));
		// (defun c%h-get-method (name methods prefers hier default object raw) ...):
		// MultiFn.getMethod of a run-time dispatch value -- the row the dispatcher
		// reads for it, else the row a class spelling of it stores (a class object
		// or designator to its kind or name keyword), else the dispatcher's search
		LispSymbol raw = new LispSymbol("raw");
		LispSymbol spelled = new LispSymbol("spelled");
		LispVal canon = hfn("IF", hfn("NULL", raw), ClojureCollectionLowering.nilMarkerForm(),
				hfn(ClojureDispatchLowering.DISPATCH_KIND, raw));
		runtime.add(
				hdefun(HIERARCHY_GET_METHOD, List.of(name, methods, prefers, hier, def, object, raw),
						hlet(List.of(hmiss(miss), ClojureLowerUtil.list(dv, canon),
								ClojureLowerUtil.list(found,
										hfn("GETHASH", hfn(TABLE_KEY, dv, methods), methods, miss))),
								hfn("IF", hfn("EQ", found, miss), hlet(
										List.of(ClojureLowerUtil.list(spelled,
												hfn("GETHASH",
														hfn(TABLE_KEY, hfn(ClojureDispatchLowering.DISPATCH_VALUE, raw),
																methods),
														methods, miss))),
										hfn("IF", hfn("EQ", spelled, miss),
												hfn(HIERARCHY_FIND, name, methods, prefers, hier, def, object, dv),
												spelled)),
										found))));
		// the global hierarchy value, bound after its builders
		runtime.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), hierarchyGlobal(), hfn("C%H-EMPTY")));
		return runtime;
	}

	/**
	 * {@code (defun c%h-find (name methods prefers hier default object dv) ...)}: the
	 * method past an exact miss, {@code MultiFn.getMethod}'s search -- the {@code Object}
	 * slot where no row's key is an ancestor (never for nil, which {@code isa?} no
	 * class), the strictly most specific candidate, a preferred one among ties (an
	 * unbroken tie refused), else the default's row, else nil. The dispatcher and every
	 * {@code get-method} read share it. Where a dispatch value may hold a class value
	 * ({@link ClojureLowering#meetsClassValues}) the row of its tags is the first asked:
	 * a sequence is {@code =} to a vector, which no {@code isa?} reads element by
	 * element. The default's row is one of an {@code equal} key, but for a default that
	 * is a vector or computed ({@link ClojureLowering#structuralDefaults}).
	 */
	static LispVal findDefun(ClojureLowering ctx) {
		LispSymbol name = new LispSymbol("name");
		LispSymbol methods = new LispSymbol("methods");
		LispSymbol prefers = new LispSymbol("prefers");
		LispSymbol hier = new LispSymbol("hier");
		LispSymbol def = new LispSymbol("default");
		LispSymbol object = new LispSymbol("object");
		LispSymbol dv = new LispSymbol("dv");
		LispSymbol cands = new LispSymbol("cands");
		LispSymbol surv = new LispSymbol("surv");
		LispSymbol pick = new LispSymbol("pick");
		LispSymbol miss = new LispSymbol("miss");
		LispSymbol found = new LispSymbol("found");
		LispVal ambiguous = hfn(ClojureRefusals.ILLEGAL_ARGUMENT,
				hfn("CONCATENATE", ClojureLowerUtil.quoted("string"),
						LispString.literal("Multiple methods in multimethod '"), name,
						LispString.literal("' match dispatch value: "),
						hfn("RONTOLISP::%CLOJURE-STR-OF", dv, LispString.literal("nil"), ClojureLowering.NIL_CONST),
						LispString.literal(", and neither is preferred")));
		LispVal nilMarker = hfn("AND", hfn("CONSP", dv), hfn("EQ", hfn("CAR", dv), ClojureCollectionLowering.NIL_TAG));
		LispVal defaultKey = ctx.structuralDefaults ? hfn(TABLE_KEY, def, methods) : def;
		LispVal preferred = hlet(List.of(ClojureLowerUtil.list(pick, hfn("C%H-PICK", surv, prefers))),
				hfn("IF", hfn("NULL", pick), ambiguous, hfn("GETHASH", pick, methods)));
		LispVal specific = hlet(List.of(ClojureLowerUtil.list(surv, hfn("C%H-SURVIVORS", cands, hier, prefers))),
				hfn("IF", hfn("NULL", surv), ambiguous, preferred));
		LispVal search = hlet(List.of(ClojureLowerUtil.list(cands, hfn("C%H-CANDIDATES", methods, hier, dv))), hfn("IF",
				hfn("NULL", cands),
				hfn("IF", hfn("AND", object, hfn("NOT", nilMarker)), object, hfn("GETHASH", defaultKey, methods)),
				hfn("IF", hfn("NULL", hfn("CDR", cands)), hfn("GETHASH", hfn("CAR", cands), methods), specific)));
		if (ctx.meetsClassValues()) {
			search = hlet(
					List.of(hmiss(miss), ClojureLowerUtil.list(found, hfn("GETHASH",
							hfn(TABLE_KEY, hfn(ClojureDispatchLowering.CLASS_TAGS, dv), methods), methods, miss))),
					hfn("IF", hfn("EQ", found, miss), search, found));
		}
		return hdefun(HIERARCHY_FIND, List.of(name, methods, prefers, hier, def, object, dv), search);
	}

	/**
	 * The class table: a class name to the names of its bases
	 * ({@link ClojureClassBases}), {@code t} for a class whose bases are unknown (a
	 * record's or deftype's).
	 */
	static final String CLASS_SUPERS = "C%H-SUPERS";

	/** {@code clojure.lisp}'s class keywords to host class objects ("Class values"). */
	private static final String HOST_VALUES = "RONTOLISP::%CLOJURE-CLASS-HOST-VALUES";

	/** {@code clojure.lisp}'s class keywords to designators ("Class values"). */
	private static final String DESIGNATOR_VALUES = "RONTOLISP::%CLOJURE-CLASS-DESIGNATOR-VALUES";

	/**
	 * {@code clojure.lisp}'s class value of a class the table holds to its keyword
	 * ("Class values").
	 */
	private static final String DESIGNATOR_KEY = "RONTOLISP::%CLOJURE-CLASS-DESIGNATOR-KEY";

	/**
	 * Whether a record's or deftype's class derives from a protocol interface's class
	 * value ({@code clojure.lisp}): its body names the protocol.
	 */
	static final String INTERFACE_ISA = "RONTOLISP::%CLOJURE-PROTOCOL-INTERFACE-ISA-P";

	/**
	 * {@code (defun c%h-isa? (h child parent) ...)}: equal, vector-wise, an ancestor
	 * walk, a type's class on a protocol interface its body implements
	 * ({@link #INTERFACE_ISA}) -- and, with {@code classes}, the class rows' walk
	 * ({@code clojure.lisp}, {@code %clojure-class-isa}), with {@code host} a host class
	 * object's too ({@code %clojure-host-class-isa}).
	 */
	static LispVal isaDefun(boolean classes, boolean host) {
		return isaDefun(classes, host, List.of());
	}

	/**
	 * {@code c%h-isa?} where no class is walked: a dispatch value that is a class value
	 * reads as its tag first where the program can hand the search one
	 * ({@link ClojureLowering#meetsClassValues}), which every row holds -- a kind's alone
	 * where no row was stored for a class value
	 * ({@link ClojureLowering#computesClasses}).
	 */
	static LispVal basicIsaDefun(ClojureLowering ctx) {
		LispSymbol child = new LispSymbol("child");
		return isaDefun(false, false, !ctx.meetsClassValues() ? List.of() : List.of(ClojureLowerUtil.list(child,
				hfn(ctx.computesClasses() ? ClojureDispatchLowering.CLASS_TAG : ClojureDispatchLowering.DISPATCH_KIND,
						child))));
	}

	/**
	 * {@link #isaDefun(boolean, boolean)}, its arguments rebound first as
	 * {@code readings} says: a class value to the key the rows are read by.
	 */
	private static LispVal isaDefun(boolean classes, boolean host, List<LispVal> readings) {
		LispSymbol h = new LispSymbol("h");
		LispSymbol child = new LispSymbol("child");
		LispSymbol parent = new LispSymbol("parent");
		LispSymbol rows = new LispSymbol(CLASS_SUPERS);
		LispVal classArm = host ? hfn("RONTOLISP::%CLOJURE-HOST-CLASS-ISA", h, child, parent, rows)
				: hfn("RONTOLISP::%CLOJURE-CLASS-ISA", h, child, parent, rows);
		// a record's or deftype's class isa a protocol interface its body implements:
		// an arm a program making no interface value sheds
		// (ClojureArms.Family.PROTOCOL_INTERFACE)
		LispVal interfaceArm = hfn("IF", hfn(INTERFACE_ISA, child, parent), ClojureLowering.TRUE_CONST,
				classes ? classArm : ClojureLowering.NIL_CONST);
		LispVal body = hfn("IF", hfn("EQUAL", child, parent), ClojureLowering.TRUE_CONST, hfn("IF",
				hfn("AND", hfn("VECTORP", child), hfn("VECTORP", parent)),
				hfn("C%H-VEC-ISA?", h, child, parent, new LispInteger(0), hfn("LENGTH", child), hfn("LENGTH", parent)),
				hfn("IF",
						hfn("C%H-MEM?", parent,
								hfn("C%H-SET-LIST", hfn("C%H-GET-SET", hfn("GETHASH", hkey("ancestors"), h), child))),
						ClojureLowering.TRUE_CONST, interfaceArm)));
		return hdefun("C%H-ISA?", List.of(h, child, parent), readings.isEmpty() ? body : hlet(readings, body));
	}

	/**
	 * A hierarchy verb's argument as the key a class value stands under: the class
	 * keyword of a class the table holds, a kind's keyword of its values' class
	 * ({@link #DESIGNATOR_KEY}).
	 */
	private static LispVal classKey(LispSymbol argument) {
		return hfn(DESIGNATOR_KEY, argument, new LispSymbol(CLASS_SUPERS));
	}

	/**
	 * {@link #classKey(LispSymbol)}, or where the program stores a row or a derived child
	 * for a class value, whose class the table need not hold, the tag {@code class}
	 * answers for it in a dispatch function.
	 */
	private static LispVal classKey(ClojureLowering ctx, LispSymbol argument) {
		return ctx.computesClasses() ? hfn(ClojureDispatchLowering.CLASS_TAG, argument) : classKey(argument);
	}

	/**
	 * {@code (defun c%h-derive (h child parent) ...)} and {@code c%h-underive}: a new
	 * hierarchy value with the pair added or taken out. A class value is derived under
	 * the keyword a spelling of its class lowers to ({@link #classKey}), which the host's
	 * walk reads beside the class object, and noted ({@link #DERIVED_KEY}).
	 */
	private static List<LispVal> deriveDefuns(ClojureLowering ctx) {
		LispSymbol h = new LispSymbol("h");
		LispSymbol child = new LispSymbol("child");
		LispSymbol parent = new LispSymbol("parent");
		LispSymbol parents = new LispSymbol("parents");
		LispSymbol parts = new LispSymbol("parts");
		LispSymbol miss = new LispSymbol("miss");
		LispSymbol pc = new LispSymbol("pc");
		LispSymbol nt = new LispSymbol("nt");
		LispVal remake = hfn("C%H-NEW-MAP", parents, hfn("CAR", parts), hfn("CAR", hfn("CDR", parts)));
		LispVal copied = ClojureLowerUtil.list(parents, hfn("C%H-COPY-TABLE", hfn("GETHASH", hkey("parents"), h)));
		LispVal rebuilt = hlet(List.of(ClojureLowerUtil.list(parts, hfn("C%H-REBUILD", parents))), remake);
		List<LispVal> derive = new ArrayList<>(List.of(copied));
		List<LispVal> underive = new ArrayList<>(List.of(copied, hmiss(miss)));
		if (ctx.usedClassChains && ctx.classObjects || ctx.computesClasses()) {
			derive.add(ClojureLowerUtil.list(child, hfn(DERIVED_KEY, classKey(ctx, child), child)));
			underive.add(ClojureLowerUtil.list(child, classKey(ctx, child)));
		}
		return List.of(
				hdefun("C%H-DERIVE", List.of(h, child, parent),
						hlet(derive,
								hfn("SETF", hfn("GETHASH", child, parents),
										hfn("C%H-SET-ADD", hfn("C%H-GET-SET", parents, child), parent)),
								rebuilt)),
				hdefun("C%H-UNDERIVE", List.of(h, child, parent),
						hlet(underive, hlet(List.of(ClojureLowerUtil.list(pc, hfn("GETHASH", child, parents, miss))),
								hfn("IF", hfn("EQ", pc, miss), ClojureLowering.NIL_CONST,
										hlet(List.of(ClojureLowerUtil.list(nt, hfn("C%H-COPY-TABLE", hfn("CADR", pc)))),
												hfn("REMHASH", parent, nt),
												hfn("SETF", hfn("GETHASH", child, parents),
														hfn("LIST", ClojureCollectionLowering.SET_TAG, nt))))),
								rebuilt)));
	}

	/**
	 * The {@code parents}/{@code ancestors}/{@code descendants} reads: the hierarchy's
	 * sets, nil when empty like the oracle's {@code not-empty}. With {@code classes} a
	 * class keyword adds what its rows say ({@code clojure.lisp}, "Class chains"):
	 * {@code parents} its bases, {@code ancestors} its supers and their ancestors, and
	 * {@code descendants} of one is the oracle's refusal where {@code refuses} (the
	 * program reads {@code descendants}: the refusal is an exception of its exception
	 * runtime, which a program reading none need not carry). With {@code host} a host
	 * class object is one too ({@code clojure.lisp}, "Host classes").
	 */
	static List<LispVal> readerDefuns(boolean classes, boolean host, boolean refuses) {
		return readerDefuns(classes, host, refuses, false, false);
	}

	/**
	 * {@link #readerDefuns(boolean, boolean, boolean)}, with {@code objects} answering
	 * the class keyword of each class the table holds as the class value its name reads
	 * as: the host's class object with {@code host}, else its designator, which a reader
	 * reads as the class keyword. With {@code derived} a class the program derived is one
	 * {@code descendants} may answer ({@link #DERIVED_VALUES}).
	 */
	private static List<LispVal> readerDefuns(boolean classes, boolean host, boolean refuses, boolean objects,
			boolean derived) {
		LispSymbol h = new LispSymbol("h");
		LispSymbol child = new LispSymbol("child");
		LispSymbol rows = new LispSymbol(CLASS_SUPERS);
		LispVal parents = hfn("C%H-GET-SET", hfn("GETHASH", hkey("parents"), h), child);
		LispVal ancestors = hfn("C%H-GET-SET", hfn("GETHASH", hkey("ancestors"), h), child);
		LispVal descendants = hfn("C%H-NOT-EMPTY", hfn("C%H-GET-SET", hfn("GETHASH", hkey("descendants"), h), child));
		if (host) {
			parents = hfn("C%H-ADD-ALL", parents, hfn("RONTOLISP::%CLOJURE-HOST-CLASS-PARENTS", h, child, rows));
			ancestors = hfn("C%H-ADD-ALL", ancestors, hfn("RONTOLISP::%CLOJURE-HOST-CLASS-ANCESTORS", h, child, rows));
			if (refuses) {
				descendants = hfn("IF", hfn("RONTOLISP::%CLOJURE-HOST-NAMES-CLASS-P", child, rows),
						hfn("RONTOLISP::%CLOJURE-CLASS-DESCENDANTS-REFUSAL"), descendants);
			}
		}
		else if (classes) {
			parents = hfn("C%H-ADD-ALL", parents, hfn("RONTOLISP::%CLOJURE-CLASS-PARENTS", child, rows));
			ancestors = hfn("C%H-ADD-ALL", ancestors, hfn("RONTOLISP::%CLOJURE-CLASS-ANCESTORS", h, child, rows));
			if (refuses) {
				descendants = hfn("IF", hfn("RONTOLISP::%CLOJURE-NAMES-CLASS-P", child, rows),
						hfn("RONTOLISP::%CLOJURE-CLASS-DESCENDANTS-REFUSAL"), descendants);
			}
		}
		if (objects) {
			String values = host ? HOST_VALUES : DESIGNATOR_VALUES;
			parents = hfn("C%H-ADD-ALL", hfn("C%H-EMPTY-SET"), hfn(values, hfn("C%H-SET-LIST", parents), rows));
			ancestors = hfn("C%H-ADD-ALL", hfn("C%H-EMPTY-SET"), hfn(values, hfn("C%H-SET-LIST", ancestors), rows));
			if (!derived) {
				descendants = descendantValues(descendants, members -> hfn(values, members, rows));
			}
		}
		if (derived) {
			descendants = descendantValues(descendants, members -> hfn(DERIVED_VALUES, members));
		}
		LispVal parentsBody = hfn("C%H-NOT-EMPTY", parents);
		LispVal ancestorsBody = hfn("C%H-NOT-EMPTY", ancestors);
		if (objects && !host) {
			// where the walk is not the host's, a class value of a class the table holds
			// reads as its keyword
			LispVal key = ClojureLowerUtil.list(child, classKey(child));
			parentsBody = hlet(List.of(key), parentsBody);
			ancestorsBody = hlet(List.of(key), ancestorsBody);
			descendants = hlet(List.of(key), descendants);
		}
		return List.of(hdefun("C%H-PARENTS", List.of(h, child), parentsBody),
				hdefun("C%H-ANCESTORS", List.of(h, child), ancestorsBody),
				hdefun("C%H-DESCENDANTS", List.of(h, child), descendants));
	}

	/** The set {@code descendants} answers with its members read, nil for nil. */
	private static LispVal descendantValues(LispVal descendants, UnaryOperator<LispVal> reading) {
		LispSymbol found = new LispSymbol("found");
		return hlet(List.of(ClojureLowerUtil.list(found, descendants)),
				hfn("IF", found, hfn("C%H-ADD-ALL", hfn("C%H-EMPTY-SET"), reading.apply(hfn("C%H-SET-LIST", found))),
						ClojureLowering.NIL_CONST));
	}

	/**
	 * The key a hierarchy holds a derived class under, noted for {@code descendants}
	 * ({@code clojure.lisp}): a view of {@link ClojureArms.Family#DERIVED_CLASS}.
	 */
	static final String DERIVED_KEY = "RONTOLISP::%CLOJURE-DERIVED-KEY";

	/** The class values {@link #DERIVED_KEY} noted for the members of a set. */
	static final String DERIVED_VALUES = "RONTOLISP::%CLOJURE-DERIVED-VALUES";

	/**
	 * The class rows' versions of {@code c%h-isa?} and the readers, which a session's
	 * earlier hierarchy runtime takes on when a later buffer first spells a class; with
	 * {@code host} the versions that walk a host class object too, and the kinds they
	 * read, which it takes on when a later buffer first names the host. A session's
	 * {@code descendants} refuses a class whether or not a buffer read it yet.
	 */
	static List<LispVal> classChainRuntime(ClojureLowering ctx) {
		boolean host = ctx.hostClassWalk;
		// a class value answers the class value its name reads as (the host's object
		// where the walk is the host's), which a walk that is not the host's reads as
		// the class keyword: a designator, and on the interpreter a host class object of
		// a program naming no java: operator
		boolean objects = ctx.classObjects;
		List<LispVal> runtime = new ArrayList<>();
		LispSymbol child = new LispSymbol("child");
		LispSymbol parent = new LispSymbol("parent");
		runtime.add(isaDefun(true, host, objects && !host ? List.of(ClojureLowerUtil.list(child, classKey(ctx, child)),
				ClojureLowerUtil.list(parent, classKey(ctx, parent))) : List.of()));
		runtime.addAll(readerDefuns(true, host, ctx.readsDescendants || ctx.open, objects, ctx.readsDerivedClasses()));
		return runtime;
	}

	/**
	 * What a session's earlier hierarchy runtime takes on when a later buffer first
	 * spells a class, holds a class value or names the host: {@link #classChainRuntime},
	 * and the {@code derive} pair and the search, which read a class value as its key.
	 * @param ctx the hub
	 * @return the forms
	 */
	static List<LispVal> joiningClassRuntime(ClojureLowering ctx) {
		List<LispVal> runtime = new ArrayList<>(deriveDefuns(ctx));
		runtime.addAll(classChainRuntime(ctx));
		runtime.add(findDefun(ctx));
		return runtime;
	}

	/**
	 * What a session's earlier hierarchy runtime that walks no class takes on when a
	 * later buffer changes what it reads a class value as
	 * ({@link ClojureLowering#meetsClassValues}).
	 * @param ctx the hub
	 * @return the forms
	 */
	static List<LispVal> joiningClassReadings(ClojureLowering ctx) {
		List<LispVal> runtime = new ArrayList<>(deriveDefuns(ctx));
		runtime.add(basicIsaDefun(ctx));
		runtime.add(findDefun(ctx));
		return runtime;
	}

	/** What hands a program a class it may never have named, read off the class graph. */
	private static final Set<String> CLASS_GRAPH_READERS = Set.of("C%H-PARENTS", "C%H-ANCESTORS", "C%H-DESCENDANTS",
			ClojureCoreLowering.SUPERS, ClojureCoreLowering.SUPERS_V, ClojureCoreLowering.BASES,
			ClojureCoreLowering.BASES_V);

	/** Whether the forms read the class graph itself. */
	static boolean readsClassGraph(List<LispVal> forms) {
		return names(forms, CLASS_GRAPH_READERS);
	}

	/**
	 * Whether the forms name a {@code java:} operator, the only way a host object -- a
	 * host class object among them -- comes to exist (the criterion the library's host
	 * arms are spliced by).
	 */
	static boolean namesHost(List<LispVal> forms) {
		return names(forms, LispNames.JAVA_OPERATORS_QUALIFIED);
	}

	/** Whether the forms hold a symbol of one of the names. */
	private static boolean names(List<LispVal> forms, Collection<String> names) {
		for (LispVal form : forms) {
			if (names(form, names)) {
				return true;
			}
		}
		return false;
	}

	private static boolean names(LispVal form, Collection<String> names) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (names(cons.car(), names)) {
				return true;
			}
			rest = cons.cdr();
		}
		return rest instanceof LispSymbol symbol && names.contains(symbol.name());
	}

	/**
	 * The class rows not yet emitted as the forms noting them in the class table, which
	 * {@code extend} says an earlier buffer of the session made: the program's own rows,
	 * and each family's as a statement a program making no value of the family sheds
	 * ({@link ClojureArms#NOTE_VALUE_CLASSES}).
	 * @param ctx the hub
	 * @param extend whether the table exists
	 * @return the forms, none where no class can meet a hierarchy verb
	 */
	static List<LispVal> classRowForms(ClojureLowering ctx, boolean extend) {
		LispSymbol table = new LispSymbol(CLASS_SUPERS);
		List<LispVal> forms = new ArrayList<>();
		List<LispVal> rows = ctx.pendingClassRows();
		Map<ClojureArms.Family, List<LispVal>> values = ctx.pendingValueClassRows();
		if (rows.isEmpty() && values.isEmpty() && ctx.rowsHoldEveryClass()) {
			return forms;
		}
		if (!extend) {
			forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), table,
					hfn(NOTE_CLASSES, quotedRows(rows), ClojureCollectionLowering.makeTable())));
		}
		else if (!rows.isEmpty()) {
			forms.add(hfn(NOTE_CLASSES, quotedRows(rows), table));
		}
		values.forEach((family, classes) -> forms
			.add(hfn(ClojureArms.NOTE_VALUE_CLASSES, LispString.literal(family.label()), quotedRows(classes), table)));
		return forms;
	}

	/** {@code clojure.lisp}'s class rows into a class table ("Class chains"). */
	private static final String NOTE_CLASSES = "RONTOLISP::%CLOJURE-NOTE-CLASS-BASES";

	private static LispVal quotedRows(List<LispVal> rows) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), ClojureLowerUtil.list(rows));
	}

	/**
	 * A hierarchy call: {@code derive}/{@code underive} (two forms on the global
	 * hierarchy, three returning an updated hierarchy value), {@code isa?} (two or three,
	 * answering {@code T}-or-false), {@code parents}/{@code ancestors}/
	 * {@code descendants} (one or two, answering sets) and {@code make-hierarchy} (none,
	 * a fresh hierarchy value).
	 */
	static LispVal hierarchyOp(ClojureLowering ctx, List<LispVal> items) {
		String name = ((LispSymbol) items.get(0)).name();
		int n = items.size() - 1;
		ctx.usedHierarchy = true;
		return switch (name) {
			case "derive" -> {
				if (n == 2) {
					yield ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), hierarchyGlobal(),
									ClojureLowerUtil.list(new LispSymbol("C%H-DERIVE"), hierarchyGlobal(),
											derivedChild(ctx, items.get(1)), ctx.lower(items.get(2)))),
							ClojureLowering.NIL_CONST);
				}
				ClojureLowerUtil.isTrue(n == 3, "derive takes a child and a parent, or a hierarchy and both");
				yield ClojureLowerUtil.list(new LispSymbol("C%H-DERIVE"), ctx.lower(items.get(1)),
						derivedChild(ctx, items.get(2)), ctx.lower(items.get(3)));
			}
			case "underive" -> {
				if (n == 2) {
					yield ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), hierarchyGlobal(),
									ClojureLowerUtil.list(new LispSymbol("C%H-UNDERIVE"), hierarchyGlobal(),
											underivedChild(ctx, items.get(1)), ctx.lower(items.get(2)))),
							ClojureLowering.NIL_CONST);
				}
				ClojureLowerUtil.isTrue(n == 3, "underive takes a child and a parent, or a hierarchy and both");
				yield ClojureLowerUtil.list(new LispSymbol("C%H-UNDERIVE"), ctx.lower(items.get(1)),
						underivedChild(ctx, items.get(2)), ctx.lower(items.get(3)));
			}
			case "isa?" -> {
				ClojureLowerUtil.isTrue(n == 2 || n == 3, "isa? takes a child and a parent, or a hierarchy and both");
				LispVal hier = n == 3 ? ctx.lower(items.get(1)) : hierarchyGlobal();
				LispVal child = ClojureDispatchLowering.hierarchyArg(ctx, items.get(n == 3 ? 2 : 1));
				LispVal parent = ClojureDispatchLowering.hierarchyArg(ctx, items.get(n == 3 ? 3 : 2));
				// a class keyword may be the child -- a (class ...) call, a kind keyword
				// or a kind spelling -- so the walk reads the class rows (g29)
				ctx.usedClassChains = true;
				ctx.allClassRows = true;
				yield ctx.booleanAnswer(ClojureLowerUtil.list(new LispSymbol("C%H-ISA?"), hier, child, parent));
			}
			case "parents", "ancestors", "descendants" -> {
				ClojureLowerUtil.isTrue(n == 1 || n == 2, name + " takes a child, or a hierarchy and a child");
				LispVal hier = n == 2 ? ctx.lower(items.get(1)) : hierarchyGlobal();
				LispVal child = ClojureDispatchLowering.hierarchyArg(ctx, items.get(n == 2 ? 2 : 1));
				// a class keyword may reach the read: every class class answers has its
				// row, so the walk reads them (g29)
				ctx.usedClassChains = true;
				ctx.allClassRows = true;
				ctx.readsDescendants |= name.equals("descendants");
				yield ClojureLowerUtil.list(new LispSymbol("C%H-" + name.toUpperCase(java.util.Locale.ROOT)), hier,
						child);
			}
			case "make-hierarchy" -> {
				ClojureLowerUtil.isTrue(n == 0, "make-hierarchy takes no arguments");
				yield ClojureLowerUtil.list(new LispSymbol("C%H-EMPTY"));
			}
			default -> throw new LispReadException("unknown name: " + name);
		};
	}

	/**
	 * The child of a {@code derive}, noting a computed one: the key of a class spelling
	 * is noted for {@code descendants} ({@link #DERIVED_KEY}).
	 */
	private static LispVal derivedChild(ClojureLowering ctx, LispVal datum) {
		ctx.computedChildren |= ClojureDispatchLowering.isComputedKey(ctx, datum);
		return ClojureDispatchLowering.hierarchyArg(ctx, datum, (key, name) -> {
			ctx.spelledChildren = true;
			return hfn(DERIVED_KEY, key, LispString.literal(name));
		});
	}

	/** The child of an {@code underive}, noting a computed one. */
	private static LispVal underivedChild(ClojureLowering ctx, LispVal datum) {
		ctx.computedChildren |= ClojureDispatchLowering.isComputedKey(ctx, datum);
		return ClojureDispatchLowering.hierarchyArg(ctx, datum);
	}

	/**
	 * {@code derive}/{@code underive} as a value: over a child and a parent, or a
	 * hierarchy and both, like the call (qbits.ex swaps one into an atom). Any other
	 * count signals, like a call's arity refusal.
	 * @param ctx the hub
	 * @param name {@code derive} or {@code underive}
	 * @return the value form
	 */
	static LispVal valueOf(ClojureLowering ctx, String name) {
		ctx.usedHierarchy = true;
		return switch (name) {
			case "derive", "underive" -> deriveValue(ctx, name);
			case "isa?" -> isaValue(ctx);
			case "parents", "ancestors", "descendants" -> readersValue(ctx, name);
			case "make-hierarchy" -> ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(),
					ClojureLowerUtil.list(new LispSymbol("C%H-EMPTY")));
			default -> throw new LispReadException("unknown name: " + name);
		};
	}

	/**
	 * {@code derive}/{@code underive} as a value: over a child and a parent, or a
	 * hierarchy and both, like the call (qbits.ex swaps one into an atom). Any other
	 * count signals, like a call's arity refusal.
	 * @param ctx the hub
	 * @param name {@code derive} or {@code underive}
	 * @return the value form
	 */
	private static LispVal deriveValue(ClojureLowering ctx, String name) {
		ctx.computedChildren = true;
		String op = name.equals("derive") ? "C%H-DERIVE" : "C%H-UNDERIVE";
		LispSymbol args = new LispSymbol(ClojureLowering.mangle(name + "-args"));
		LispVal one = ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args);
		LispVal two = ClojureLowerUtil.list(ClojureLowerUtil.sym("car"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args));
		LispVal three = ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), ClojureLowerUtil
			.list(ClojureLowerUtil.sym("cdr"), ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args)));
		LispVal arity = ClojureRefusals.refusal(ClojureRefusals.ARITY,
				LispString.literal(name + " takes a child and a parent, or a hierarchy and both"));
		LispVal pair = ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), hierarchyGlobal(),
						ClojureLowerUtil.list(new LispSymbol(op), hierarchyGlobal(), two, three)),
				ClojureLowering.NIL_CONST);
		LispVal triple = ClojureLowerUtil.list(new LispSymbol(op), one, two, three);
		LispVal body = ClojureLowerUtil
			.list(ClojureLowerUtil.sym("cond"),
					ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), args), arity),
					ClojureLowerUtil
						.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("null"),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args)), arity),
					ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("null"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"),
									ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args))),
							pair),
					ClojureLowerUtil.list(
							ClojureLowerUtil.list(ClojureLowerUtil.sym("null"),
									ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"),
											ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"),
													ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args)))),
							triple),
					ClojureLowerUtil.list(ClojureLowering.TRUE_CONST, arity));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(ClojureLowering.AMPERSAND_REST, args), body);
	}

	/**
	 * {@code isa?} as a value: over a child and a parent, or a hierarchy and both, like
	 * the call -- the global hierarchy answering the two-argument shape, and the class
	 * rows read like the call's, so a class keyword still walks them (g29). Any other
	 * count signals, like a call's arity refusal.
	 * @param ctx the hub
	 * @return the value form
	 */
	private static LispVal isaValue(ClojureLowering ctx) {
		ctx.usedClassChains = true;
		ctx.allClassRows = true;
		LispSymbol args = new LispSymbol(ClojureLowering.mangle("isa-args"));
		LispVal one = ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args);
		LispVal two = ClojureLowerUtil.list(ClojureLowerUtil.sym("car"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args));
		LispVal three = ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), ClojureLowerUtil
			.list(ClojureLowerUtil.sym("cdr"), ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args)));
		LispVal arity = ClojureRefusals.refusal(ClojureRefusals.ARITY,
				LispString.literal("isa? takes a child and a parent, or a hierarchy and both"));
		LispVal pair = ctx
			.booleanAnswer(ClojureLowerUtil.list(new LispSymbol("C%H-ISA?"), hierarchyGlobal(), one, two));
		LispVal triple = ctx.booleanAnswer(ClojureLowerUtil.list(new LispSymbol("C%H-ISA?"), one, two, three));
		LispVal body = ClojureLowerUtil
			.list(ClojureLowerUtil.sym("cond"),
					ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), args), arity),
					ClojureLowerUtil
						.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("null"),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args)), arity),
					ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("null"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"),
									ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args))),
							pair),
					ClojureLowerUtil.list(
							ClojureLowerUtil.list(ClojureLowerUtil.sym("null"),
									ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"),
											ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"),
													ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args)))),
							triple),
					ClojureLowerUtil.list(ClojureLowering.TRUE_CONST, arity));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(ClojureLowering.AMPERSAND_REST, args), body);
	}

	/**
	 * {@code parents}/{@code ancestors}/{@code descendants} as a value: over a child, or
	 * a hierarchy and a child, like the call -- the global hierarchy answering the
	 * one-argument shape, and the class rows read like the call's, so a class keyword
	 * still walks them (g29). Any other count signals, like a call's arity refusal.
	 * @param ctx the hub
	 * @param name {@code parents}, {@code ancestors} or {@code descendants}
	 * @return the value form
	 */
	private static LispVal readersValue(ClojureLowering ctx, String name) {
		ctx.usedClassChains = true;
		ctx.allClassRows = true;
		if (name.equals("descendants")) {
			ctx.readsDescendants = true;
		}
		LispSymbol op = new LispSymbol("C%H-" + name.toUpperCase(java.util.Locale.ROOT));
		LispSymbol args = new LispSymbol(ClojureLowering.mangle(name + "-args"));
		LispVal one = ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args);
		LispVal two = ClojureLowerUtil.list(ClojureLowerUtil.sym("car"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args));
		LispVal arity = ClojureRefusals.refusal(ClojureRefusals.ARITY,
				LispString.literal(name + " takes a child, or a hierarchy and a child"));
		LispVal single = ClojureLowerUtil.list(op, hierarchyGlobal(), one);
		LispVal withHier = ClojureLowerUtil.list(op, one, two);
		LispVal body = ClojureLowerUtil.list(ClojureLowerUtil.sym("cond"),
				ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), args), arity),
				ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("null"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args)), single),
				ClojureLowerUtil.list(ClojureLowerUtil.list(ClojureLowerUtil.sym("null"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"), args))),
						withHier),
				ClojureLowerUtil.list(ClojureLowering.TRUE_CONST, arity));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(ClojureLowering.AMPERSAND_REST, args), body);
	}

	/**
	 * {@code prefer-method} as a value: over a multimethod and two dispatch values, like
	 * the call -- the preference stored under the same key the call's shape stores (nil
	 * to the marker, a class object or designator to the keyword a class spelling stores,
	 * then both through {@code C%H-PREF-KEY} like the lookup), answering the multimethod.
	 * {@code print-method}'s value, which the registry holds no tables for, stores the
	 * printer's preference like the call of its name (an arm a program naming no
	 * {@code print-method} value sheds, {@link ClojureArms.Family#PRINT_METHOD_VALUE}:
	 * schema's {@code (doseq [m
	 * [print-method ...]] (prefer-method m ...))}). Any other function the registry holds
	 * no tables for refuses at run time, like before. The count is checked first, in the
	 * call's words.
	 * @return the value form
	 */
	static LispVal preferMethodValue(ClojureLowering ctx) {
		ctx.structuralPrefers = true;
		LispSymbol args = new LispSymbol(ClojureLowering.mangle("prefer-method-args"));
		LispSymbol multi = new LispSymbol(ClojureLowering.mangle("prefer-method-multi"));
		LispSymbol record = new LispSymbol(ClojureLowering.mangle("prefer-method-record"));
		LispVal prefers = ClojureDispatchLowering.recordGetter(record, "cadr");
		LispVal xKey = ClojureLowerUtil.list(new LispSymbol("C%H-PREF-KEY"),
				ClojureLowerUtil.list(new LispSymbol(ClojureDispatchLowering.DISPATCH_VALUE),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("cadr"), args)));
		LispVal yKey = ClojureLowerUtil.list(new LispSymbol("C%H-PREF-KEY"),
				ClojureLowerUtil.list(new LispSymbol(ClojureDispatchLowering.DISPATCH_VALUE),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("caddr"), args)));
		LispVal store = ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
				ClojureLowerUtil.list(new LispSymbol(PREFER_ADD), prefers, xKey, yKey,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("cadr"), args),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("caddr"), args)),
				multi);
		LispVal read = ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
				ClojureLowerUtil.list(ClojureLowerUtil.list(record,
						ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), multi,
								new LispSymbol(ClojureDispatchLowering.MULTI_REGISTRY)))),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), ClojureLowerUtil.list(ClojureLowerUtil
					.sym("null"), record), ClojureRefusals.refusal(
							ClojureRefusals.UNSUPPORTED_OPERATION,
							LispString.literal("prefer-method of a computed multimethod is not supported"
									+ " at run time: only a literal multimethod name prefers, where the call stands")),
						store));
		LispVal printer = ClojureLowerUtil.list(new LispSymbol(ClojureDispatchLowering.PRINT_METHOD_PREFER),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("cadr"), args),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("caddr"), args));
		LispVal arms = ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
				ClojureLowerUtil.list(new LispSymbol(ClojureDispatchLowering.PRINT_METHOD_MULTI_P), multi), printer,
				read);
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"),
				ClojureLowerUtil.list(ClojureLowering.AMPERSAND_REST, args),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("="),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("length"), args), new LispInteger(3)),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
								ClojureLowerUtil.list(ClojureLowerUtil.list(multi,
										ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), args))),
								arms),
						ClojureRefusals.refusal(ClojureRefusals.ARITY,
								LispString.literal("prefer-method takes a multimethod and two dispatch values"))));
	}

	/**
	 * {@code (prefer-method name x y)}: {@code x} wins over {@code y} when both match a
	 * dispatch of {@code name}. The multimethod must be defined -- forward order aside,
	 * the pre-scan declares every {@code defmulti} first -- and answers itself, like
	 * {@code remove-method}.
	 */
	static LispVal preferMethodOf(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 4, "prefer-method takes a multimethod and two dispatch values");
		if (ClojureDispatchLowering.isComputedMultimethod(ctx, items.get(1))) {
			return ClojureDispatchLowering.computedCall(ctx, "prefer-method", items);
		}
		String name = ClojureLowerUtil.plainName(items.get(1), "prefer-method");
		if (ClojureDispatchLowering.isPrintMethod(ctx, name)) {
			// the printer's preference, read by its walk over protocol interfaces by
			// class name, answering print-method
			return ClojureLowerUtil.list(new LispSymbol(ClojureDispatchLowering.PRINT_METHOD_PREFER),
					ctx.lower(items.get(2)), ctx.lower(items.get(3)));
		}
		String key = ClojureDispatchLowering.multimethodKey(ctx, name);
		LispSymbol prefers = ClojureDispatchLowering.tableGlobal(key, "%prefers");
		ctx.usedHierarchy = true;
		List<LispVal> bindings = new ArrayList<>();
		PreferKey x = preferKey(ctx, items.get(2), bindings);
		PreferKey y = preferKey(ctx, items.get(3), bindings);
		for (LispVal kx : x.keys()) {
			if (!ClojureCollectionLowering.isScalarKeyForm(kx)) {
				ctx.structuralPrefers = true;
			}
			for (LispVal ky : y.keys()) {
				if (!ClojureCollectionLowering.isScalarKeyForm(ky)) {
					ctx.structuralPrefers = true;
				}
			}
		}
		List<LispVal> adds = new ArrayList<>();
		for (LispVal kx : x.keys()) {
			for (LispVal ky : y.keys()) {
				adds.add(ClojureLowerUtil.list(new LispSymbol(PREFER_ADD), prefers, preferKeyForm(kx),
						preferKeyForm(ky), x.display(), y.display()));
			}
		}
		adds.add(0, ClojureLowerUtil.sym("progn"));
		LispVal body = ClojureLowerUtil.list(adds);
		if (!bindings.isEmpty()) {
			body = ClojureLowerUtil.list(ClojureLowerUtil.sym("let"), ClojureLowerUtil.list(bindings), body);
		}
		List<LispVal> forms = new ArrayList<>();
		forms.add(ClojureLowerUtil.sym("progn"));
		forms.add(body);
		forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), ClojureLowering.varSym(key)));
		return ClojureLowerUtil.list(forms);
	}

	/**
	 * One {@code prefer-method} dispatch value: its stored keys and the value {@code
	 * prefers} answers it by. A value the program computes is bound once, in {@code
	 * bindings}, and not evaluated again for the key and the answer.
	 */
	private record PreferKey(List<LispVal> keys, LispVal display) {
	}

	private static PreferKey preferKey(ClojureLowering ctx, LispVal datum, List<LispVal> bindings) {
		if (ClojureDispatchLowering.isComputedKey(ctx, datum)) {
			LispSymbol value = ctx.freshTemp();
			bindings.add(ClojureLowerUtil.list(value, ctx.lower(datum)));
			return new PreferKey(
					List.of(ClojureLowerUtil.list(new LispSymbol(ClojureDispatchLowering.VALUE_KEY), value)), value);
		}
		return new PreferKey(preferKeys(ctx, datum), ctx.lower(datum));
	}

	/**
	 * The shapes a {@code prefer-method} dispatch value's key may have in a method table:
	 * the lowered key ({@link ClojureDispatchLowering#storedKeyForm}) and, for a class
	 * spelling, the class value itself -- a library's {@code defmethod} stores the class
	 * where a lowered one stores the keyword {@code class} answers. Each is kept under
	 * its spelling ({@link #preferKeyForm}), so the two meet.
	 */
	private static List<LispVal> preferKeys(ClojureLowering ctx, LispVal datum) {
		LispVal lowered = ClojureDispatchLowering.storedKeyForm(ctx, datum);
		List<LispVal> keys = new ArrayList<>();
		keys.add(lowered);
		if (datum instanceof LispSymbol s && !s.name().startsWith(":") && !ctx.isLocal(s.name())
				&& ctx.lookupVar(s.name()) == null && ctx.typeDefOf(s.name()) == null
				&& ClojureNamespaceLowering.isClasslike(ctx, s.name())) {
			keys.add(ctx.lower(datum));
		}
		return keys;
	}

	/**
	 * A {@code prefer-method} dispatch value as the preference table keeps it
	 * ({@link #hierarchyRuntime}'s {@code C%H-PREF-KEY}), so it meets the method table's
	 * key whatever shape that one has: a class spelling, a class keyword and the class
	 * value itself read alike.
	 */
	private static LispVal preferKeyForm(LispVal key) {
		return hfn("C%H-PREF-KEY", key);
	}

	// platform: Java interop over the java: surface

}
