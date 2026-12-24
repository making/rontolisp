package am.ik.rontolisp.java;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.java.JavaClass.Method;
import am.ik.rontolisp.java.JavaSyntax.Binary;
import am.ik.rontolisp.java.JavaSyntax.Cast;
import am.ik.rontolisp.java.JavaSyntax.Conditional;
import am.ik.rontolisp.java.JavaSyntax.Expression;
import am.ik.rontolisp.java.JavaSyntax.IntLiteral;
import am.ik.rontolisp.java.JavaSyntax.Lambda;
import am.ik.rontolisp.java.JavaSyntax.Unary;
import org.jspecify.annotations.Nullable;

/**
 * Whether the program can tell which pairs its comparators are asked about: one of its
 * own source prints, counts or stores, or answers no order, whose sort comes out by the
 * pairs asked. The library asks it ({@code java.util.Arrays.asked()}) and asks a
 * comparator what a JDK's does only in such a program: any other sorts to the same end in
 * fewer bytes ({@code .kb/java-frontend.md}, "The collections of Collections, a bridge's
 * cast and PriorityQueue").
 *
 * <p>
 * The lowering tells what each method, lambda and method reference of the program's own
 * source calls and stores while it lowers it. A comparator is a function made for
 * {@code java.util.Comparator}, one given to a member of it, the {@code compare} of a
 * class under it and the {@code compareTo} of a {@code Comparable} one; it is read with
 * the methods of the program it calls. Where a member of {@code Comparator} is given a
 * value that is no function written in place (a variable, a field, a parameter, what a
 * method answers), every function the program writes for that parameter's interface
 * counts as one a comparator is made of: which of them the value holds is not followed.
 * What a library's comparator does is not found.
 */
final class JavaComparisons {

	static final String COMPARATOR = "java.util.Comparator";

	private static final String COMPARABLE = "java.lang.Comparable";

	/** What a body of the program's own source does. */
	static final class Body {

		/** Whether it leaves what can be read once it ran. */
		private boolean traced;

		private final Set<Method> calls = new HashSet<>();

	}

	/**
	 * The members of a library that change what they are called on, or answer by chance,
	 * and answer a value; one that answers none is called for what it does.
	 */
	private static final Set<String> CHANGING = Set.of("add", "addAll", "append", "compareAndSet", "compute", "insert",
			"merge", "offer", "offerFirst", "offerLast", "poll", "pollFirst", "pollLast", "pop", "put", "random",
			"remove", "removeFirst", "removeLast", "set");

	private static final int NEGATIVE = 1;

	private static final int ZERO = 2;

	private static final int POSITIVE = 4;

	private static final int ANY = NEGATIVE | ZERO | POSITIVE;

	/** A result cut to an {@code int}: two that differ by a fraction are equal. */
	private static final int CUT = 8;

	private final Map<Method, Body> methods = new HashMap<>();

	private final Map<Expression, Body> functions = new IdentityHashMap<>();

	private final List<Body> comparators = new ArrayList<>();

	/** A function with the interface it is written for. */
	private record Made(JavaClass target, Body body) {
	}

	/** The functions of the program's own source that are written for an interface. */
	private final List<Made> made = new ArrayList<>();

	/**
	 * The interfaces a member of {@code Comparator} takes a value of that is no function
	 * written in place.
	 */
	private final Set<String> held = new HashSet<>();

	private boolean unordered;

	/** The body being lowered, or {@code null} outside the program's own source. */
	private @Nullable Body current;

	/**
	 * Starts a method or a constructor: only one of the program's own source is read.
	 * @return the body around it, which {@link #left} is given back
	 */
	@Nullable Body entered(Method method) {
		Body around = this.current;
		this.current = null;
		if (method.owner.isProgram()) {
			this.current = new Body();
			this.methods.put(method, this.current);
			if (method.name.equals("compare") && method.parameters.size() == 2 && method.owner.isUnder(COMPARATOR)
					|| method.name.equals("compareTo") && method.parameters.size() == 1
							&& method.owner.isUnder(COMPARABLE)) {
				this.comparators.add(this.current);
				this.unordered |= unordered(method);
			}
		}
		return around;
	}

	/** Starts a lambda or a method reference of the program's own source. */
	@Nullable Body entered(Expression function) {
		Body around = this.current;
		this.current = new Body();
		this.functions.put(function, this.current);
		return around;
	}

	/** Ends a method: the body around it goes on. */
	void left(@Nullable Body around) {
		this.current = around;
	}

	/** Ends a function, which the body around it may call. */
	void left(Expression function, @Nullable Body around) {
		Body own = this.functions.get(function);
		if (around != null && own != null) {
			around.traced |= own.traced;
			around.calls.addAll(own.calls);
		}
		this.current = around;
	}

	/** Notes a method the body being lowered can run. */
	void calls(Method method) {
		if (this.current != null) {
			this.current.calls.add(method);
		}
	}

	/**
	 * Notes the method a call names and what it is given: a library's changes what it is
	 * called on by what it is called, and a member of {@code Comparator} makes a
	 * comparator of a function.
	 */
	void names(Method method, List<Expression> arguments) {
		if (method.owner.name.equals(COMPARATOR)) {
			// in a field's initializer too, which is no body of the program's
			for (int i = 0; i < arguments.size(); i++) {
				if (this.functions.containsKey(arguments.get(i))) {
					compares(arguments.get(i));
				}
				else if (i < method.parameters.size() && method.parameters.get(i) instanceof JavaType.ClassType taken) {
					this.held.add(taken.declaration().name);
				}
			}
		}
		if (this.current != null && !method.owner.isProgram()
				&& (method.returnType == JavaType.Primitive.VOID || CHANGING.contains(method.name)
						|| method.name.startsWith("getAnd") || method.name.endsWith("AndGet")
						|| method.name.startsWith("next") && !method.owner.name.endsWith("Iterator"))) {
			this.current.traced = true;
		}
	}

	/** Notes that the body being lowered stores into a field or an element. */
	void stores() {
		if (this.current != null) {
			this.current.traced = true;
		}
	}

	/**
	 * Notes that a comparator is made of a function: by the type it is written for, or by
	 * a member of {@code Comparator} it is given to.
	 */
	void compares(Expression function) {
		Body own = this.functions.get(function);
		if (own == null) {
			return;
		}
		this.comparators.add(own);
		if (function instanceof Lambda lambda) {
			this.unordered |= unordered(
					lambda.expression() != null ? List.of(lambda.expression()) : JavaFlow.returned(lambda.block()));
		}
		else {
			// the method a reference names
			this.unordered |= own.calls.stream().anyMatch(JavaComparisons::unordered);
		}
	}

	/** Notes the interface a function of the program's own source is written for. */
	void writtenFor(Expression function, JavaClass target) {
		Body own = this.functions.get(function);
		if (own != null) {
			this.made.add(new Made(target, own));
		}
	}

	/** Whether the program can tell what a comparator it wrote is asked. */
	boolean told() {
		if (this.unordered) {
			return true;
		}
		Set<Method> seen = new HashSet<>();
		Deque<Body> open = new ArrayDeque<>(this.comparators);
		for (Made function : this.made) {
			if (this.held.stream().anyMatch(function.target()::isUnder)) {
				open.push(function.body());
			}
		}
		while (!open.isEmpty()) {
			Body body = open.pop();
			if (body.traced) {
				return true;
			}
			for (Method called : body.calls) {
				Body below = this.methods.get(called);
				if (below != null && seen.add(called)) {
					open.push(below);
				}
			}
		}
		return false;
	}

	private static boolean unordered(Method method) {
		return method.declaration != null && method.returnType == JavaType.Primitive.INT
				&& unordered(JavaFlow.returned(method.declaration.body()));
	}

	/**
	 * Whether what a comparator answers can be no order: constants of one or two signs
	 * ({@code a > b ? 1 : -1}), or a result cut to an {@code int}
	 * ({@code (int) (a - b)}).
	 */
	private static boolean unordered(List<Expression> answers) {
		int signs = 0;
		for (Expression answer : answers) {
			signs |= signs(answer);
		}
		return (signs & CUT) != 0 || signs != 0 && signs != ZERO && signs != ANY;
	}

	private static int signs(Expression answer) {
		return switch (answer) {
			case IntLiteral literal -> literal.value() == 0 ? ZERO : literal.value() < 0 ? NEGATIVE : POSITIVE;
			case Unary unary when unary.operator().equals("-") && unary.operand() instanceof IntLiteral literal ->
				literal.value() == 0 ? ZERO : NEGATIVE;
			case Conditional choice -> signs(choice.whenTrue()) | signs(choice.whenFalse());
			case Cast cast when cast.type().name().equals("int") && cast.operand() instanceof Binary -> ANY | CUT;
			default -> ANY;
		};
	}

}
