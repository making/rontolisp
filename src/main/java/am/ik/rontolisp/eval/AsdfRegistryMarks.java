package am.ik.rontolisp.eval;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.compiler.SplicedComponentGroups;
import org.jspecify.annotations.Nullable;

/**
 * When a compiled program's ASDF registry gains its systems, and when their loads end
 * ({@code .kb/asdf.md}, "When the registry holds a system"). A compile path bakes every
 * system of the program into one table. {@code LoadInliner} marks where the interpreter
 * registers each and where its load ends; a mark a form ahead of it can observe becomes a
 * call of the runtime, and the table starts without what the mark brings. Every other
 * mark is dropped, and the program is the one it is without them.
 *
 * <p>
 * The reach is by mention on package-less names, as a method's is
 * ({@code macro.MethodGenerations}): a form reaches what it mentions, and what the
 * functions, macros and classes it mentions do. A call this cannot see finds the whole
 * table.
 *
 * <p>
 * {@code asdf:find-system} observes no registration: it finds a system ahead of its load
 * on the interpreter too. An instance it makes of a class loaded code defines, ahead of
 * the forms that define the class, has met none of the class's methods, so the instances
 * of such a system are dropped where the last of its definers has loaded, and the next
 * {@code find-system} makes one again.
 */
public final class AsdfRegistryMarks {

	private static final String REGISTERED = ":REGISTERED";

	private static final String LOADED = ":LOADED";

	private static final String FIND_COMPONENT = "FIND-COMPONENT";

	/** The seams that say which systems are registered. */
	private static final Set<String> REGISTRY_READS = Set.of(LispNames.ASDF_SYSTEM_NAMES_INTERNAL,
			LispNames.ASDF_SYSTEM_RECORD_INTERNAL);

	/**
	 * The functions that register a system they do not find registered, so a caller of
	 * theirs is told nothing. {@code find-component} does unless a program gives it
	 * {@link #REGISTERED}.
	 */
	private static final Set<String> REGISTERING = Set.of(LispNames.FIND_SYSTEM, FIND_COMPONENT);

	/** What asks whether a system's load has ended. */
	private static final Set<String> LOAD_READS = Set.of("COMPONENT-LOADED-P");

	/** Where a system's instance is made. */
	private static final Set<String> INSTANCE_MAKERS = Set.of("%ASDF-BUILD-SYSTEM");

	/**
	 * What a spliced component's own load finds a system through: the one being loaded,
	 * whose definers have loaded by then.
	 */
	private static final Set<String> OWN_SYSTEM_FINDERS = Set.of("%ASDF-PLANNED-COMPONENT", "%ASDF-PERFORM-SYSTEM",
			"COMPONENT-PATHNAME");

	private static final Set<String> DEFINERS = Set.of(LispNames.DEFUN, LispNames.DEFMACRO, LispNames.DEFGENERIC,
			LispNames.DEFMETHOD, LispNames.DEFCLASS, LispNames.DEFINE_CONDITION);

	/** What the reader left of a {@code #.}, which runs where its form is read. */
	private static final Set<String> READ_TIME = Set.of(LispNames.READ_EVAL, LispNames.READ_EVAL_TEMPLATE);

	@Nullable private static volatile Set<String> registryReaders;

	/**
	 * One mark.
	 *
	 * @param position the index in the program of the form it stands ahead of
	 * @param loaded whether the load of its one system ends here; its systems are
	 * registered here otherwise
	 * @param names the systems
	 */
	private record Mark(int position, boolean loaded, List<String> names) {
	}

	/**
	 * A program with its marks lowered.
	 *
	 * @param program the forms
	 * @param unregistered the systems the registry does not hold when the program starts
	 * @param unloaded the systems that are not loaded when it starts
	 * @param dropsInstances whether a call of it drops systems' instances
	 */
	record Lowered(List<LispVal> program, List<String> unregistered, List<String> unloaded, boolean dropsInstances) {
	}

	private final List<LispVal> program;

	private final List<Mark> marks;

	private AsdfRegistryMarks(List<LispVal> program, List<Mark> marks) {
		this.program = program;
		this.marks = marks;
	}

	/**
	 * Marks where the interpreter registers systems.
	 * @param names the systems, in the registry's order
	 * @return the mark
	 */
	public static LispVal registered(List<String> names) {
		return mark(REGISTERED, names);
	}

	/**
	 * Marks where the load of a system ends.
	 * @param name the system
	 * @return the mark
	 */
	public static LispVal loaded(String name) {
		return mark(LOADED, List.of(name));
	}

	private static LispVal mark(String kind, List<String> names) {
		return new LispCons(new LispSymbol(LispNames.ASDF_REGISTRY_MARK),
				new LispCons(new LispSymbol(kind), nameList(names)));
	}

	/** Whether a top-level form is a mark. */
	static boolean isMark(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol op
				&& LispNames.ASDF_REGISTRY_MARK.equals(op.name());
	}

	/** Takes the marks out of a program, remembering where they stood. */
	static AsdfRegistryMarks of(List<LispVal> spliced) {
		List<LispVal> program = new ArrayList<>(spliced.size());
		List<Mark> marks = new ArrayList<>();
		for (LispVal form : spliced) {
			if (!isMark(form)) {
				program.add(form);
				continue;
			}
			List<LispVal> parts = ((LispCons) form).toList();
			marks.add(new Mark(program.size(), LOADED.equals(((LispSymbol) parts.get(1)).name()),
					parts.subList(2, parts.size()).stream().map(name -> ((LispString) name).value()).toList()));
		}
		return new AsdfRegistryMarks(program, marks);
	}

	/** The program without its marks. */
	List<LispVal> program() {
		return this.program;
	}

	/**
	 * Lowers the marks a form ahead of them can observe and drops the others.
	 * @param mentioned the {@code asdf} members the program names
	 * @param systems the registry the program carries
	 * @param instantiated the systems of it an instance is made of with the classes their
	 * definitions name
	 * @return the program
	 */
	Lowered lower(Set<String> mentioned, Map<String, AsdfSystems.LispSystem> systems, Collection<String> instantiated) {
		Map<Mark, List<String>> stale = staleInstances(systems, instantiated);
		boolean readsRegistry = mentioned.contains(FIND_COMPONENT)
				|| mentioned.stream().anyMatch(registryReaders()::contains);
		if (stale.isEmpty() && !readsRegistry) {
			return new Lowered(this.program, List.of(), List.of(), false);
		}
		Mentions mentions = new Mentions();
		mentions.add(AsdfRuntimeLibrary.prunableForms());
		// The runtime hands on what the program said.
		mentions.mentionedBy.remove(REGISTERED);
		mentions.add(this.program);
		Set<String> registryReads = new HashSet<>(REGISTRY_READS);
		if (mentioned.contains(FIND_COMPONENT)) {
			registryReads.add(REGISTERED);
		}
		Set<String> readingRegistry = mentions.reaching(registryReads, REGISTERING);
		int registryRead = firstRunning(readingRegistry, readingRegistry, mentions.macros);
		Set<String> readingLoads = mentions.reaching(LOAD_READS, Set.of());
		int loadRead = firstRunning(readingLoads, readingLoads, mentions.macros);
		int instanceMade = firstRunning(mentions.reaching(INSTANCE_MAKERS, Set.of()),
				mentions.reaching(INSTANCE_MAKERS, OWN_SYSTEM_FINDERS), mentions.macros);
		List<LispVal> out = new ArrayList<>(this.program.size());
		List<String> unregistered = new ArrayList<>();
		List<String> unloaded = new ArrayList<>();
		boolean dropsInstances = false;
		int next = 0;
		for (Mark mark : this.marks) {
			out.addAll(this.program.subList(next, mark.position()));
			next = mark.position();
			// A built-in system has no definition: its load registers it.
			boolean registers = !mark.loaded() || !systems.containsKey(mark.names().getFirst());
			if (registers && registryRead < next) {
				unregistered.addAll(mark.names());
				out.add(call("%ASDF-NOTE-REGISTERED", mark.names()));
			}
			if (mark.loaded() && loadRead < next) {
				unloaded.addAll(mark.names());
				out.add(call("%ASDF-NOTE-LOADED", mark.names()));
			}
			if (stale.containsKey(mark) && instanceMade < next) {
				dropsInstances = true;
				out.add(call("%ASDF-DROP-INSTANCES", stale.get(mark)));
			}
		}
		out.addAll(this.program.subList(next, this.program.size()));
		return new Lowered(out, unregistered, unloaded, dropsInstances);
	}

	/**
	 * The systems whose instance may have been made ahead of its class's methods, by the
	 * mark they exist from: the end of the last definer's load, or the system's own
	 * registration when its classes come from a system that is no
	 * {@code :defsystem-depends-on} of it.
	 */
	private Map<Mark, List<String>> staleInstances(Map<String, AsdfSystems.LispSystem> systems,
			Collection<String> instantiated) {
		Map<String, Mark> registered = new HashMap<>();
		Map<String, Mark> loaded = new HashMap<>();
		for (Mark mark : this.marks) {
			mark.names().forEach(name -> (mark.loaded() ? loaded : registered).put(name, mark));
		}
		Map<Mark, List<String>> stale = new HashMap<>();
		for (AsdfSystems.LispSystem system : systems.values()) {
			if (!instantiated.contains(system.name()) || !AsdfRuntimeLibrary.namesLoadedClasses(system)) {
				continue;
			}
			Mark at = null;
			for (String definer : system.defsystemDependsOn()) {
				Mark end = loaded.get(definer);
				if (end != null && (at == null || end.position() >= at.position())) {
					at = end;
				}
			}
			if (at == null) {
				at = registered.get(system.name());
			}
			if (at != null) {
				stale.computeIfAbsent(at, mark -> new ArrayList<>()).add(system.name());
			}
		}
		return stale;
	}

	/**
	 * The index of the first form that runs one of the functions, the program's size when
	 * none does.
	 * @param functions the names
	 * @param performed the names, for the load of a component, which runs what the
	 * program's {@code perform} methods do
	 * @param macros the names of macros, whose function runs where a form using it is
	 * compiled, a definition too
	 */
	private int firstRunning(Set<String> functions, Set<String> performed, Set<String> macros) {
		Set<String> expanded = new HashSet<>(functions);
		expanded.retainAll(macros);
		boolean performs = SplicedComponentGroups.LOWERING_TARGETS.stream().anyMatch(performed::contains);
		boolean performDefined = false;
		for (int i = 0; i < this.program.size(); i++) {
			LispVal topLevel = this.program.get(i);
			if (SplicedComponentGroups.isComponentMarker(topLevel)) {
				if (performs && performDefined) {
					return i;
				}
				continue;
			}
			for (LispVal form : members(topLevel)) {
				if (mentionsAny(form, defined(form).isEmpty() ? functions : expanded)) {
					return i;
				}
			}
			performDefined |= performs && SplicedComponentGroups.definesPerformMethod(topLevel);
		}
		return this.program.size();
	}

	/** The runtime's names whose answer says which systems are registered. */
	private static Set<String> registryReaders() {
		Set<String> cached = registryReaders;
		if (cached == null) {
			Mentions runtime = new Mentions();
			runtime.add(AsdfRuntimeLibrary.prunableForms());
			cached = Set.copyOf(runtime.reaching(REGISTRY_READS, REGISTERING));
			registryReaders = cached;
		}
		return cached;
	}

	/** Who mentions whom, by the names a definition is reached by. */
	private static final class Mentions {

		private final Map<String, Set<String>> mentionedBy = new HashMap<>();

		private final Set<String> macros = new HashSet<>();

		void add(List<LispVal> program) {
			for (LispVal topLevel : program) {
				for (LispVal form : members(topLevel)) {
					Set<String> defined = defined(form);
					if (!defined.isEmpty()) {
						add((LispCons) form, defined);
					}
				}
			}
		}

		private void add(LispCons definition, Set<String> defined) {
			if (isOperator(definition, LispNames.DEFMACRO)) {
				this.macros.addAll(defined);
			}
			// Behind the name: a method's form is no caller of its generic function.
			Set<String> names = new HashSet<>();
			collectNames(((LispCons) definition.cdr()).cdr(), names);
			names.forEach(name -> this.mentionedBy.computeIfAbsent(name, key -> new HashSet<>()).addAll(defined));
		}

		Set<String> reaching(Set<String> targets, Set<String> barriers) {
			Set<String> reaching = new HashSet<>(targets);
			Deque<String> pending = new ArrayDeque<>(targets);
			while (!pending.isEmpty()) {
				for (String definer : this.mentionedBy.getOrDefault(pending.pop(), Set.of())) {
					if (!barriers.contains(definer) && reaching.add(definer)) {
						pending.push(definer);
					}
				}
			}
			return reaching;
		}

	}

	/** The top-level forms a top-level form is: more than one for a {@code progn}. */
	private static List<LispVal> members(LispVal form) {
		if (!(form instanceof LispCons cons) || !cons.isProperList()) {
			return List.of(form);
		}
		int body = isOperator(cons, LispNames.PROGN) ? 1 : isOperator(cons, LispNames.EVAL_WHEN) ? 2 : 0;
		List<LispVal> items = body == 0 ? List.of() : cons.toList();
		if (items.size() < body || body == 0) {
			return List.of(form);
		}
		return items.subList(body, items.size()).stream().flatMap(member -> members(member).stream()).toList();
	}

	/**
	 * The names a form that only defines something is reached by; empty for any other
	 * form, which runs where it stands. A method is reached by its generic function, and
	 * one on a generic of {@code cl}'s, which the implementation calls, by the classes it
	 * is specialized on. What only {@code cl}'s names reach is taken to run: too many
	 * forms name those.
	 */
	private static Set<String> defined(LispVal form) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol operator)
				|| !DEFINERS.contains(member(operator)) || !(cons.cdr() instanceof LispCons rest)
				|| mentionsAny(rest, READ_TIME)) {
			return Set.of();
		}
		Set<String> names = new HashSet<>();
		collectNames(rest.car(), names);
		names.removeIf(PackageRegistry::isClSymbol);
		if (names.isEmpty() && isOperator(cons, LispNames.DEFMETHOD)) {
			LispVal behindName = rest.cdr();
			while (behindName instanceof LispCons cell && cell.car() instanceof LispSymbol) {
				behindName = cell.cdr();
			}
			for (LispVal at = behindName instanceof LispCons cell ? cell.car()
					: behindName; at instanceof LispCons parameters; at = parameters.cdr()) {
				if (parameters.car() instanceof LispCons parameter) {
					collectNames(parameter.cdr(), names);
				}
			}
			names.removeIf(PackageRegistry::isClSymbol);
		}
		return names;
	}

	private static boolean isOperator(LispCons form, String name) {
		return form.car() instanceof LispSymbol operator && name.equals(member(operator));
	}

	private static String member(LispSymbol symbol) {
		PackageRegistry.QualifiedName qualified = symbol.qualifiedName();
		return qualified == null ? symbol.name() : qualified.member();
	}

	private static void collectNames(LispVal form, Set<String> names) {
		LispVal at = form;
		for (; at instanceof LispCons cons; at = cons.cdr()) {
			collectNames(cons.car(), names);
		}
		if (at instanceof LispSymbol symbol) {
			names.add(member(symbol));
		}
	}

	private static boolean mentionsAny(LispVal form, Set<String> names) {
		LispVal at = form;
		for (; at instanceof LispCons cons; at = cons.cdr()) {
			if (mentionsAny(cons.car(), names)) {
				return true;
			}
		}
		return at instanceof LispSymbol symbol && names.contains(member(symbol));
	}

	/**
	 * A call of the runtime in a mark's place, which the macro-time image makes too: a
	 * macro of the program asks its registry.
	 */
	private static LispVal call(String function, List<String> names) {
		LispVal quoted = list(cl(LispNames.QUOTE), nameList(names));
		return list(cl(LispNames.EVAL_WHEN),
				list(new LispSymbol(":COMPILE-TOPLEVEL"), new LispSymbol(":LOAD-TOPLEVEL"), new LispSymbol(":EXECUTE")),
				list(new LispSymbol(PackageRegistry.qualifyInternal(LispNames.CL_USER_PKG, function)), quoted));
	}

	private static LispSymbol cl(String member) {
		return new LispSymbol(PackageRegistry.qualify(LispNames.CL_PKG, member));
	}

	private static LispVal nameList(List<String> names) {
		return list(names.stream().map(LispString::new).toArray(LispVal[]::new));
	}

	private static LispVal list(LispVal... items) {
		LispVal tail = LispNil.INSTANCE;
		for (int i = items.length - 1; i >= 0; i--) {
			tail = new LispCons(items[i], tail);
		}
		return tail;
	}

}
