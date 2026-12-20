package am.ik.rontolisp.java;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import am.ik.rontolisp.java.JavaClass.Field;
import am.ik.rontolisp.java.JavaClass.Method;
import org.jspecify.annotations.Nullable;

/**
 * When each class's static initialization runs. The language initializes a class at its
 * first use; a lowered program does the same -- a class is LAZY -- unless nothing the
 * program does can tell the difference, and then the class is EAGER: initialized before
 * {@code main}, with no test where it is used. A class is eager when its initialization,
 * with every method and constructor it can run, prints nothing, throws nothing, writes no
 * static field of another class and reads of another class only a final field holding a
 * value nothing can change; when every class it needs initialized first is eager; and
 * when no two such classes need each other. The decision is made after a lowering pass
 * from what the pass recorded ({@link Effects}), and the next pass is lowered with it
 * ({@code .kb/java-frontend.md}, "Static initialization").
 */
final class JavaInitOrder {

	/**
	 * What a function does that the order of static initialization depends on: recorded
	 * by the lowering as it lowers the function.
	 */
	static final class Effects {

		/** Whether it does what a program can see: it prints, or it throws. */
		boolean visible;

		/**
		 * Whether it throws an object: a static initialization that can is the one whose
		 * exception is wrapped and whose class says so at a later use.
		 */
		boolean thrown;

		final Set<Field> reads = new LinkedHashSet<>();

		final Set<Field> writes = new LinkedHashSet<>();

		/**
		 * The static fields an initializer reads ahead of their own, by a qualified name.
		 */
		final Set<Field> forward = new LinkedHashSet<>();

		final Set<Method> calls = new LinkedHashSet<>();

		/** The classes it initializes: one it makes, calls a static method of, reads. */
		final Set<JavaClass> uses = new LinkedHashSet<>();

	}

	private Set<JavaClass> lazy = Set.of();

	/**
	 * Whether every class is initialized at its first use: a session's, whose buffers
	 * have no {@code main} to initialize a class before.
	 */
	boolean allLazy;

	private List<JavaClass> eager = List.of();

	/** Whether a class's static initialization runs at its first use. */
	boolean isLazy(JavaClass declaration) {
		return this.lazy.contains(declaration);
	}

	/**
	 * Whether the initialization of some class initialized at its first use can end
	 * otherwise than by its end: the run time then raises what such an end makes of an
	 * error, and what a later use of the class throws. Told by a pass, read by the next.
	 */
	private boolean failing;

	boolean failing() {
		return this.failing;
	}

	/** Tells whether some initialization can fail; answers whether that changed. */
	boolean failing(boolean failing) {
		boolean changed = failing != this.failing;
		this.failing = failing;
		return changed;
	}

	/**
	 * Whether an error of the run time that ends such an initialization passes out of it
	 * as itself in a program that reports what nothing caught: the end then marks it, a
	 * {@code finally} puts the mark aside while it runs, and the report reads it. Told by
	 * a pass, read by the next.
	 */
	private boolean marking;

	boolean marking() {
		return this.marking;
	}

	/** Tells whether such an error is marked; answers whether that changed. */
	boolean marking(boolean marking) {
		boolean changed = marking != this.marking;
		this.marking = marking;
		return changed;
	}

	/** The classes initialized before {@code main}, each after the ones it needs. */
	List<JavaClass> eager() {
		return this.eager;
	}

	/**
	 * Decides from a pass's records.
	 * @param inits what each class's static initialization does itself
	 * @param above the interfaces a class's initialization initializes after its
	 * superclass's: the ones declaring a default method (JLS 12.4.1). A class with no
	 * initializer of its own has no initialization to decide: a use of it runs theirs
	 * @param reached what an initialization does with everything it can call, its sets in
	 * any order ({@link Closures}), which the pass asks again of the lazy classes
	 * @param walked the same in the order of a walk ({@link #reached}): the classes a
	 * class nothing makes lazy uses, in that order, are the ones initialized before it
	 * @param immutable whether nothing can change a value of a type
	 * @return whether the lazy classes are other ones than the pass was lowered with
	 */
	boolean decide(Map<JavaClass, Effects> inits, Function<JavaClass, List<JavaClass>> above,
			Function<Effects, Effects> reached, Function<Effects, Effects> walked, Predicate<JavaType> immutable) {
		Map<JavaClass, Set<JavaClass>> needs = new LinkedHashMap<>();
		// the interfaces each initialization initializes and reads nothing of: they
		// make it lazy as what it needs does, and stand in no order before it
		Map<JavaClass, Set<JavaClass>> starts = new HashMap<>();
		Set<JavaClass> lazy = new LinkedHashSet<>();
		for (Map.Entry<JavaClass, Effects> init : inits.entrySet()) {
			JavaClass declaration = init.getKey();
			Effects all = reached.apply(init.getValue());
			boolean shows = all.visible || this.allLazy;
			for (Field written : all.writes) {
				if (written.owner != declaration) {
					shows = true;
					break;
				}
			}
			if (!shows) {
				// one read that shows is enough: the others are not asked
				for (Field read : all.reads) {
					if (read.owner != declaration && !(read.isFinal && (read.frozen || immutable.test(read.type)))) {
						shows = true;
						break;
					}
				}
			}
			if (shows) {
				// lazy whatever it needs: what it needs is asked only of a class that may
				// be eager -- whether it waits for a lazy one, or for itself, which a
				// class needing a lazy one on the way does too -- and where an eager one
				// is placed
				lazy.add(declaration);
				needs.put(declaration, Set.of());
				continue;
			}
			Set<JavaClass> first = new LinkedHashSet<>();
			Set<JavaClass> started = new LinkedHashSet<>();
			Set<JavaClass> used = new LinkedHashSet<>(walked.apply(init.getValue()).uses);
			if (declaration.superclass != null) {
				used.add(declaration.superclass);
			}
			for (JavaClass use : used) {
				for (JavaClass type = use; type != null; type = type.superclass) {
					if (type != declaration && inits.containsKey(type)) {
						first.add(type);
					}
					// a use of a class runs theirs, as the class's own initialization
					// does
					for (JavaClass implemented : above.apply(type)) {
						if (implemented != declaration && inits.containsKey(implemented)) {
							started.add(implemented);
						}
					}
				}
			}
			for (JavaClass implemented : above.apply(declaration)) {
				if (inits.containsKey(implemented)) {
					started.add(implemented);
				}
			}
			needs.put(declaration, first);
			if (!started.isEmpty()) {
				starts.put(declaration, started);
			}
		}
		// a class needing a lazy one is lazy, as is one initializing a lazy interface; so
		// are classes needing each other
		boolean moved = true;
		while (moved) {
			moved = false;
			for (JavaClass declaration : needs.keySet()) {
				if (lazy.contains(declaration)) {
					continue;
				}
				boolean waits = needs.getOrDefault(declaration, Set.of()).stream().anyMatch(lazy::contains)
						|| starts.getOrDefault(declaration, Set.of()).stream().anyMatch(lazy::contains);
				if (waits || needsItself(declaration, needs, starts)) {
					lazy.add(declaration);
					moved = true;
				}
			}
		}
		List<JavaClass> eager = new ArrayList<>();
		Set<JavaClass> placed = new HashSet<>();
		for (JavaClass declaration : needs.keySet()) {
			place(declaration, needs, lazy, placed, eager);
		}
		boolean changed = !lazy.equals(this.lazy);
		this.lazy = lazy;
		this.eager = eager;
		return changed;
	}

	private static void place(JavaClass declaration, Map<JavaClass, Set<JavaClass>> needs, Set<JavaClass> lazy,
			Set<JavaClass> placed, List<JavaClass> into) {
		if (lazy.contains(declaration) || !placed.add(declaration)) {
			return;
		}
		for (JavaClass first : needs.getOrDefault(declaration, Set.of())) {
			place(first, needs, lazy, placed, into);
		}
		into.add(declaration);
	}

	private static boolean needsItself(JavaClass declaration, Map<JavaClass, Set<JavaClass>> needs,
			Map<JavaClass, Set<JavaClass>> starts) {
		Set<JavaClass> seen = new HashSet<>();
		Deque<JavaClass> pending = new ArrayDeque<>(needs.getOrDefault(declaration, Set.of()));
		pending.addAll(starts.getOrDefault(declaration, Set.of()));
		while (!pending.isEmpty()) {
			JavaClass next = pending.pop();
			if (next == declaration) {
				return true;
			}
			if (seen.add(next)) {
				pending.addAll(needs.getOrDefault(next, Set.of()));
				pending.addAll(starts.getOrDefault(next, Set.of()));
			}
		}
		return false;
	}

	/** What a function does with everything it can call. */
	static Effects reached(Effects from, Map<Method, Effects> methods) {
		Effects all = new Effects();
		Set<Method> seen = new HashSet<>();
		Deque<Effects> pending = new ArrayDeque<>();
		pending.push(from);
		while (!pending.isEmpty()) {
			Effects next = pending.pop();
			all.visible |= next.visible;
			all.thrown |= next.thrown;
			all.reads.addAll(next.reads);
			all.writes.addAll(next.writes);
			all.forward.addAll(next.forward);
			all.uses.addAll(next.uses);
			for (Method called : next.calls) {
				Effects body = methods.get(called);
				if (seen.add(called) && body != null) {
					pending.push(body);
				}
			}
		}
		return all;
	}

	/**
	 * What each initialization does with everything it can call ({@link #reached}), its
	 * sets in the order their members were first met: each method's effects with all it
	 * reaches made once, a closure each strongly connected component of the calls
	 * (Tarjan's algorithm, iterative), as bit sets. A walk of each initialization's calls
	 * again was 11 % of a compile of examples/java/spring-di (2026-12-01): its lazy
	 * classes' initializations reach much of Spring, each walked anew.
	 */
	static final class Closures {

		private final Map<Method, Effects> methods;

		private final List<Field> fields = new ArrayList<>();

		private final Map<Field, Integer> fieldPlaces = new HashMap<>();

		private final List<JavaClass> classes = new ArrayList<>();

		private final Map<JavaClass, Integer> classPlaces = new HashMap<>();

		/** Each method's component's closure, once made. */
		private final Map<Method, Closure> closures = new HashMap<>();

		Closures(Map<Method, Effects> methods) {
			this.methods = methods;
		}

		/** What a function does with everything it can call. */
		Effects of(Effects from) {
			Closure all = new Closure();
			all.add(from, this);
			for (Method called : from.calls) {
				Closure reached = closure(called);
				if (reached != null) {
					all.add(reached);
				}
			}
			Effects made = new Effects();
			made.visible = all.visible;
			made.thrown = all.thrown;
			fields(all.reads, made.reads);
			fields(all.writes, made.writes);
			fields(all.forward, made.forward);
			for (int at = all.uses.nextSetBit(0); at >= 0; at = all.uses.nextSetBit(at + 1)) {
				made.uses.add(this.classes.get(at));
			}
			return made;
		}

		private void fields(BitSet places, Set<Field> into) {
			for (int at = places.nextSetBit(0); at >= 0; at = places.nextSetBit(at + 1)) {
				into.add(this.fields.get(at));
			}
		}

		int field(Field field) {
			return this.fieldPlaces.computeIfAbsent(field, added -> {
				this.fields.add(added);
				return this.fields.size() - 1;
			});
		}

		int type(JavaClass type) {
			return this.classPlaces.computeIfAbsent(type, added -> {
				this.classes.add(added);
				return this.classes.size() - 1;
			});
		}

		/** The closure of a method's component, {@code null} for one with no records. */
		private @Nullable Closure closure(Method start) {
			if (this.methods.get(start) == null) {
				return null;
			}
			Closure known = this.closures.get(start);
			if (known != null) {
				return known;
			}
			Map<Method, Integer> order = new HashMap<>();
			Map<Method, Integer> low = new HashMap<>();
			Deque<Method> stack = new ArrayDeque<>();
			Set<Method> stacked = new HashSet<>();
			Deque<Frame> frames = new ArrayDeque<>();
			enter(start, order, low, stack, stacked, frames);
			while (!frames.isEmpty()) {
				Frame frame = frames.peek();
				if (frame.calls.hasNext()) {
					Method next = frame.calls.next();
					if (this.methods.get(next) == null || this.closures.containsKey(next)) {
						continue;
					}
					Integer seen = order.get(next);
					if (seen == null) {
						enter(next, order, low, stack, stacked, frames);
					}
					else if (stacked.contains(next)) {
						low.merge(frame.method, seen, Math::min);
					}
					continue;
				}
				frames.pop();
				Frame above = frames.peek();
				int lowest = Objects.requireNonNull(low.get(frame.method));
				if (above != null) {
					low.merge(above.method, lowest, Math::min);
				}
				if (lowest == Objects.requireNonNull(order.get(frame.method))) {
					component(frame.method, stack, stacked);
				}
			}
			return this.closures.get(start);
		}

		private void enter(Method method, Map<Method, Integer> order, Map<Method, Integer> low, Deque<Method> stack,
				Set<Method> stacked, Deque<Frame> frames) {
			order.put(method, order.size());
			low.put(method, order.size() - 1);
			stack.push(method);
			stacked.add(method);
			frames.push(new Frame(method, Objects.requireNonNull(this.methods.get(method)).calls.iterator()));
		}

		/** Makes the closure of the component a root heads on the stack. */
		private void component(Method root, Deque<Method> stack, Set<Method> stacked) {
			List<Method> members = new ArrayList<>();
			Method member;
			do {
				member = stack.pop();
				stacked.remove(member);
				members.add(member);
			}
			while (member != root);
			Closure made = new Closure();
			for (Method each : members) {
				made.add(Objects.requireNonNull(this.methods.get(each)), this);
			}
			Set<Method> inside = new HashSet<>(members);
			for (Method each : members) {
				for (Method called : Objects.requireNonNull(this.methods.get(each)).calls) {
					Closure below = inside.contains(called) ? null : this.closures.get(called);
					if (below != null) {
						made.add(below);
					}
				}
			}
			for (Method each : members) {
				this.closures.put(each, made);
			}
		}

		private record Frame(Method method, Iterator<Method> calls) {
		}

	}

	/** The effects of everything a component of the calls reaches, as bit sets. */
	private static final class Closure {

		boolean visible;

		boolean thrown;

		final BitSet reads = new BitSet();

		final BitSet writes = new BitSet();

		final BitSet forward = new BitSet();

		final BitSet uses = new BitSet();

		void add(Effects effects, Closures places) {
			this.visible |= effects.visible;
			this.thrown |= effects.thrown;
			for (Field field : effects.reads) {
				this.reads.set(places.field(field));
			}
			for (Field field : effects.writes) {
				this.writes.set(places.field(field));
			}
			for (Field field : effects.forward) {
				this.forward.set(places.field(field));
			}
			for (JavaClass type : effects.uses) {
				this.uses.set(places.type(type));
			}
		}

		void add(Closure other) {
			this.visible |= other.visible;
			this.thrown |= other.thrown;
			this.reads.or(other.reads);
			this.writes.or(other.writes);
			this.forward.or(other.forward);
			this.uses.or(other.uses);
		}

	}

}
