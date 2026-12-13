package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import am.ik.rontolisp.java.JavaType.ArrayType;
import am.ik.rontolisp.java.JavaType.ClassType;
import am.ik.rontolisp.java.JavaType.Primitive;
import am.ik.rontolisp.java.JavaType.TypeParameter;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * The proxy classes of a program ({@code java.lang.reflect.Proxy}): one a list of
 * interfaces, written as Java source where the program is compiled, declared like a file
 * of a library and lowered as far as the program reaches it. A proxy class is under
 * {@code Proxy} and implements the list in its order; each method it has -- one a
 * signature the interfaces and those above them declare, static and private ones left out
 * -- hands its call to the handler with the {@code Method} of the foremost interface's
 * method of the signature, which the class finds once, and answers the handler's answer
 * cast to what the method returns. {@code hashCode}, {@code equals} and {@code toString}
 * are {@code Proxy}'s, the library's, one for every proxy class. A default method of the
 * interfaces is run by {@code InvocationHandler.invokeDefault} through the class's
 * {@code $defaulted}, which calls it as the class can ({@code I.super.m(..)}). What the
 * API specification says of a proxy class and JDK 25's answers to probes decide each of
 * these ({@code .kb/java-frontend.md}, "Proxies").
 */
final class JavaProxies {

	/**
	 * What a list of interfaces has: its proxy class, the words a JDK refuses the list
	 * with, or those the subset refuses it with.
	 *
	 * @param declaration the class
	 * @param refused the message of the {@code IllegalArgumentException}
	 * @param unsupported the message of the {@code UnsupportedOperationException}
	 */
	record Made(@Nullable JavaClass declaration, @Nullable String refused, @Nullable String unsupported) {

		Made(@Nullable JavaClass declaration, @Nullable String refused) {
			this(declaration, refused, null);
		}

	}

	/**
	 * A default method of the interfaces of a proxy class, which
	 * {@code InvocationHandler.invokeDefault} runs on a proxy.
	 *
	 * @param method the method
	 * @param found the types reflection finds it by in its interface
	 * @param through the listed interface the class calls it through
	 * ({@code through.super.m(..)}), or {@code null} where every listed interface that
	 * has it overrides it
	 * @param parameters what it takes, erased, as {@code through} has it
	 * @param returns what it returns, erased, as {@code through} has it
	 */
	private record Defaulted(JavaClass.Method method, List<JavaType> found, @Nullable JavaClass through,
			List<JavaType> parameters, JavaType returns) {
	}

	/**
	 * A method of a proxy class.
	 */
	private static final class Handed {

		/** The method whose {@code Method} the handler is handed. */
		final JavaClass.Method first;

		/** The types reflection finds it by in its class. */
		final List<JavaType> found;

		/**
		 * What it takes, erased, as the listed interface it is reached through has it.
		 */
		final List<JavaType> parameters;

		/** What each method of the signature returns, erased. */
		final List<JavaType> returns = new ArrayList<>();

		/** What each method of the signature throws, erased. */
		final List<List<JavaType>> thrown = new ArrayList<>();

		Handed(JavaClass.Method first, List<JavaType> found, List<JavaType> parameters) {
			this.first = first;
			this.found = found;
			this.parameters = parameters;
		}

	}

	/** The package of a proxy class whose interfaces are all public, as a JDK's. */
	private static final String PACKAGE = "jdk.proxy1";

	private static final String PROXY = "java.lang.reflect.Proxy";

	private static final String METHOD = "java.lang.reflect.Method";

	private static final Set<String> OF_OBJECT = Set.of("hashCode()", "equals(java.lang.Object)", "toString()");

	private final JavaClasses classes;

	/** What each list asked for so far has; none where no class can be written for it. */
	private final Map<List<JavaClass>, Optional<Made>> made = new HashMap<>();

	/**
	 * What each annotation interface asked for so far has as the class of the list it
	 * alone is ({@link #ofAnnotation}).
	 */
	private final Map<JavaClass, Optional<Made>> annotations = new HashMap<>();

	/** The proxy classes written. */
	private final Set<JavaClass> written = new HashSet<>();

	/** The files of the proxy classes written. */
	private final Set<String> files = new HashSet<>();

	/**
	 * The lists a call of {@code newProxyInstance} writes as class literals, which need
	 * no metadata, as GraalVM's native image knows the proxy class of such a call.
	 */
	final Set<List<JavaClass>> literal = new LinkedHashSet<>();

	/**
	 * The classes declaring the methods the proxy classes hand their handlers: each
	 * answers its members, one of reflection's own too.
	 */
	final Set<JavaClass> declaring = new HashSet<>();

	/**
	 * The proxy classes that answer their members by reflection: those of a list whose
	 * metadata entry declares members, and every one where the program asks
	 * {@code Proxy.getProxyClass}, whose class is made an instance of by its constructor.
	 * Any other answers its own members as a library's class no entry declares:
	 * describing them costs each program reflecting over the classes it holds, as a
	 * framework does (measured), and {@code native-image} answers none but the
	 * constructor either.
	 */
	final Set<JavaClass> membered = new HashSet<>();

	/**
	 * Whether a call of {@code newProxyInstance} or {@code getProxyClass} gives a list
	 * that is not written as class literals: one computed where the program runs, which
	 * can be the list of an annotation interface ({@link #ofAnnotation}).
	 */
	boolean computed;

	/**
	 * Whether a program giving a computed list holds the class object of an annotation
	 * interface whose list has a proxy class with no entry: found once the class objects
	 * are made, so the lowering asks for the proxy classes again.
	 */
	boolean annotated;

	JavaProxies(JavaClasses classes) {
		this.classes = classes;
	}

	/** Whether the program has a proxy class. */
	boolean any() {
		return !this.written.isEmpty();
	}

	/** Whether a class is a proxy class. */
	boolean isProxy(JavaClass declaration) {
		return this.written.contains(declaration);
	}

	/**
	 * Whether a file is a proxy class's, whose text names any class whatever its access.
	 */
	boolean wrote(@Nullable String file) {
		return file != null && this.files.contains(file);
	}

	/**
	 * The proxy class of a list of interfaces, written the first time it is asked for,
	 * what a JDK refuses the list with, or the refusal of a list holding a local
	 * interface, which no source names; {@code null} for a list no class can be written
	 * for otherwise: one naming a class nobody has.
	 */
	@Nullable Made of(List<JavaClass> interfaces, JavaTypes types,
			Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		Optional<Made> known = this.made.get(interfaces);
		if (known == null) {
			known = Optional.ofNullable(write(List.copyOf(interfaces), false, types, reflected));
			this.made.put(List.copyOf(interfaces), known);
		}
		return known.orElse(null);
	}

	/**
	 * The proxy class of the list an annotation interface alone is, where the program
	 * neither writes the list nor declares it: the class a framework synthesizing an
	 * annotation asks for by a list it computes, which GraalVM's native image has of an
	 * annotation it keeps with no entry (measured). A program has one for each annotation
	 * interface it could give, so the class is written to cost as little as it can: it
	 * holds no {@code Method} of its own, each of its methods -- an element's and
	 * {@code annotationType()}, none taking anything or letting a checked exception
	 * through -- asking the library for the handler's answer by the interface and the
	 * name ({@code Proxy.asked}, {@code askedString} where it answers a {@code String},
	 * whose cast is then the library's), and it answers no member of its own for the
	 * program asking {@code getProxyClass}.
	 */
	@Nullable Made ofAnnotation(JavaClass type, JavaTypes types, Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		Optional<Made> known = this.annotations.get(type);
		if (known == null) {
			known = Optional.ofNullable(write(List.of(type), true, types, reflected));
			this.annotations.put(type, known);
		}
		return known.orElse(null);
	}

	/**
	 * @param asking whether the class's methods ask the library by a name
	 * ({@link #ofAnnotation})
	 */
	private @Nullable Made write(List<JavaClass> interfaces, boolean asking, JavaTypes types,
			Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		// what a JDK refuses of each interface, in the list's order
		for (int index = 0; index < interfaces.size(); index++) {
			JavaClass each = interfaces.get(index);
			if (each.absent != null) {
				return null;
			}
			if (!nameable(each)) {
				return new Made(null, null, "a proxy class of the interfaces " + binaryNames(interfaces)
						+ ", one of them local, is not supported by the experimental Java subset yet");
			}
			if (!each.isInterface) {
				return new Made(null, each.binaryName + " is not an interface");
			}
			if (each.isSealed) {
				return new Made(null, each.binaryName + " is a sealed interface");
			}
			if (interfaces.indexOf(each) < index) {
				return new Made(null, "repeated interface: " + each.binaryName);
			}
		}
		// the class is in the package of an interface that is not public, and is not
		// public then
		JavaClass hidden = null;
		for (JavaClass each : interfaces) {
			if (isPublic(each)) {
				continue;
			}
			if (hidden != null && !Objects.equals(this.classes.packageOf(hidden), this.classes.packageOf(each))) {
				return new Made(null, "cannot have non-public interfaces in different packages");
			}
			hidden = each;
		}
		Map<String, Handed> methods = new LinkedHashMap<>();
		Set<JavaClass> seen = new HashSet<>();
		List<Defaulted> defaults;
		try {
			for (JavaClass each : interfaces) {
				collect(each, each, seen, methods, types, reflected);
			}
			defaults = defaults(interfaces, types, reflected);
		}
		catch (LispReadException | JavaClass.Absent ex) {
			return null;
		}
		for (Defaulted each : defaults) {
			List<JavaType> all = new ArrayList<>(each.parameters());
			all.addAll(each.found());
			all.add(each.returns());
			if (!all.stream().allMatch(JavaProxies::nameable)) {
				return null;
			}
		}
		Map<Handed, JavaType> returned = new HashMap<>();
		for (Map.Entry<String, Handed> method : methods.entrySet()) {
			Handed handed = method.getValue();
			List<JavaType> all = new ArrayList<>(handed.parameters);
			all.addAll(handed.found);
			all.addAll(handed.returns);
			handed.thrown.forEach(all::addAll);
			if (!all.stream().allMatch(JavaProxies::nameable)) {
				return null;
			}
			Object fits = returned(handed.returns, types);
			if (fits instanceof String others) {
				return new Made(null,
						"methods with same signature " + method.getKey() + " but incompatible return types: " + others);
			}
			returned.put(handed, (JavaType) fits);
		}
		String packageName = hidden == null ? PACKAGE : this.classes.packageOf(hidden);
		String simple = "$Proxy" + this.files.size();
		String name = packageName == null ? simple : packageName + "." + simple;
		// a method taking something or letting a checked exception through, which no
		// annotation interface a compiler accepts has, is handed as any other class's
		boolean byName = asking && defaults.isEmpty()
				&& methods.values()
					.stream()
					.allMatch(handed -> handed.parameters.isEmpty() && passed(handed.thrown, types).isEmpty());
		String text = text(packageName, simple, hidden == null, interfaces, methods, returned, defaults, byName, types);
		this.files.add(name.replace('.', '/') + ".java");
		try {
			this.classes.declareGenerated(name, simple, text);
		}
		catch (LispReadException | JavaClass.Absent ex) {
			return null;
		}
		JavaClass declaration = this.classes.qualified(name);
		if (declaration == null) {
			return null;
		}
		this.written.add(declaration);
		for (Handed handed : methods.values()) {
			this.declaring.add(handed.first.owner);
		}
		this.classes.changed();
		return new Made(declaration, null);
	}

	/**
	 * Adds the methods a proxy class has of an interface and of those above it, the
	 * interface's own first, then each interface it extends in turn: the first met of a
	 * signature is the one whose {@code Method} the handler is handed, as a JDK picks it
	 * (measured). A signature is the name and what the method takes as the listed
	 * interface has it, erased: what a class implementing the interface would declare.
	 * @param reflected the types reflection finds a method by in its class
	 * ({@code getDeclaredMethod}), or {@code null}: a method the library's interface has
	 * and a JDK's does not is no method of the proxy class
	 */
	private void collect(JavaClass listed, JavaClass type, Set<JavaClass> seen, Map<String, Handed> into,
			JavaTypes types, Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		if (!seen.add(type.present())) {
			return;
		}
		ClassType view = types.asSuper(listed.self(), type);
		Map<TypeParameter, JavaType> bindings = view == null ? Map.of() : types.bindings(view);
		for (JavaClass.Method method : type.methods) {
			if (method.isStatic || method.isPrivate || method.isConstructor()) {
				continue;
			}
			List<JavaType> found = reflected.apply(method);
			if (found == null) {
				continue;
			}
			List<JavaType> parameters = new ArrayList<>();
			String key = key(method, bindings, types, parameters);
			if (OF_OBJECT.contains(key)) {
				// Object's, whatever interface declares it again
				continue;
			}
			Handed handed = into.computeIfAbsent(key, signed -> new Handed(method, found, List.copyOf(parameters)));
			handed.returns.add(types.erased(JavaTypes.substitute(method.returnType, bindings)));
			List<JavaType> thrown = new ArrayList<>();
			for (JavaType each : method.thrown) {
				thrown.add(types.erased(JavaTypes.substitute(each, bindings)));
			}
			for (String each : method.raises) {
				thrown.add(new ClassType(this.classes.library(each), List.of()));
			}
			handed.thrown.add(thrown);
		}
		for (JavaClass above : type.interfaces) {
			collect(listed, above, seen, into, types, reflected);
		}
	}

	/**
	 * The default methods of the interfaces of a list and of those above them, each once,
	 * in the order met: each through the first listed interface that has it and does not
	 * override it -- an interface overrides it where it or one between it and the
	 * method's declares the signature --, as a JDK runs one (measured: of {@code [P, Q]},
	 * {@code Q} overriding {@code P}'s, {@code P}'s runs; of {@code [Q]} it is refused).
	 * @param reflected the types reflection finds a method by in its class, or
	 * {@code null}: one the library's interface has and a JDK's does not is left out
	 */
	private List<Defaulted> defaults(List<JavaClass> interfaces, JavaTypes types,
			Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		Map<JavaClass.Method, Defaulted> found = new LinkedHashMap<>();
		for (JavaClass listed : interfaces) {
			List<JavaClass> above = new ArrayList<>();
			closure(listed, above);
			// the signatures each declares, as the listed interface has them
			Map<JavaClass, Set<String>> declared = new HashMap<>();
			for (JavaClass type : above) {
				Set<String> keys = new HashSet<>();
				Map<TypeParameter, JavaType> bindings = bindings(listed, type, types);
				for (JavaClass.Method method : type.methods) {
					if (!method.isStatic && !method.isPrivate && !method.isConstructor()) {
						keys.add(key(method, bindings, types, null));
					}
				}
				declared.put(type, keys);
			}
			for (JavaClass type : above) {
				Map<TypeParameter, JavaType> bindings = bindings(listed, type, types);
				for (JavaClass.Method method : type.methods) {
					if (method.isStatic || method.isPrivate || method.isAbstract || method.isConstructor()
							|| method.declaration == null) {
						continue;
					}
					Defaulted known = found.get(method);
					if (known != null && known.through() != null) {
						continue;
					}
					List<JavaType> lookup = reflected.apply(method);
					if (lookup == null) {
						continue;
					}
					List<JavaType> parameters = new ArrayList<>();
					String key = key(method, bindings, types, parameters);
					boolean overridden = above.stream()
						.anyMatch(other -> other != type && types.asSuper(other.self(), type) != null
								&& declared.getOrDefault(other, Set.of()).contains(key));
					found.put(method, new Defaulted(method, lookup, overridden ? null : listed, List.copyOf(parameters),
							types.erased(JavaTypes.substitute(method.returnType, bindings))));
				}
			}
		}
		return List.copyOf(found.values());
	}

	/** An interface and those above it, each once, the interface first. */
	private static void closure(JavaClass type, List<JavaClass> into) {
		if (into.contains(type.present())) {
			return;
		}
		into.add(type);
		for (JavaClass above : type.interfaces) {
			closure(above, into);
		}
	}

	/** The bindings of the type parameters of an interface above a listed one. */
	private static Map<TypeParameter, JavaType> bindings(JavaClass listed, JavaClass type, JavaTypes types) {
		ClassType view = types.asSuper(listed.self(), type);
		return view == null ? Map.of() : types.bindings(view);
	}

	/**
	 * A method's signature, its name and what it takes erased under some bindings;
	 * {@code into}, if any, gets the erased types.
	 */
	private static String key(JavaClass.Method method, Map<TypeParameter, JavaType> bindings, JavaTypes types,
			@Nullable List<JavaType> into) {
		StringBuilder signature = new StringBuilder(method.name).append('(');
		boolean first = true;
		for (JavaType parameter : method.parameters.subList(method.hidden, method.parameters.size())) {
			JavaType erased = types.erased(JavaTypes.substitute(parameter, bindings));
			signature.append(first ? "" : ",").append(typeName(erased));
			first = false;
			if (into != null) {
				into.add(erased);
			}
		}
		return signature.append(')').toString();
	}

	/** The binary names of a list of classes, as a refusal names them. */
	private static String binaryNames(List<JavaClass> interfaces) {
		StringBuilder names = new StringBuilder("[");
		for (JavaClass each : interfaces) {
			names.append(names.length() == 1 ? "\"" : ", \"").append(each.binaryName).append('"');
		}
		return names.append(']').toString();
	}

	/**
	 * What a method of a signature returns: the one type each method's is or is above;
	 * or, where there is none, what a JDK's refusal names (measured): the first primitive
	 * type or {@code void} "and others", else the classes none of which is above another.
	 */
	private static Object returned(List<JavaType> returns, JavaTypes types) {
		Set<JavaType> distinct = new LinkedHashSet<>(returns);
		if (distinct.size() == 1) {
			return returns.get(0);
		}
		for (JavaType each : returns) {
			if (each instanceof Primitive) {
				return each + " and others";
			}
		}
		List<JavaType> least = new ArrayList<>();
		for (JavaType each : distinct) {
			if (distinct.stream().noneMatch(other -> !other.equals(each) && types.isSubtype(other, each))) {
				least.add(each);
			}
		}
		if (least.size() == 1) {
			return least.get(0);
		}
		List<String> texts = new ArrayList<>();
		for (JavaType each : least) {
			texts.add((each instanceof ClassType named && named.declaration().isInterface ? "interface " : "class ")
					+ className(each));
		}
		return texts.toString();
	}

	/**
	 * The checked exceptions a method of a signature lets through: those every method of
	 * the signature declares, or declares a class above, none under another.
	 */
	private static List<JavaType> passed(List<List<JavaType>> thrown, JavaTypes types) {
		List<JavaType> passed = new ArrayList<>();
		for (List<JavaType> clause : thrown) {
			for (JavaType each : clause) {
				if (JavaTypes.isChecked(each) && !passed.contains(each) && thrown.stream()
					.allMatch(other -> other.stream().anyMatch(above -> types.isSubtype(each, above)))) {
					passed.add(each);
				}
			}
		}
		return topmost(passed, types);
	}

	/** The types none of which is under another of them, each once. */
	private static List<JavaType> topmost(List<JavaType> all, JavaTypes types) {
		List<JavaType> kept = new ArrayList<>();
		for (JavaType each : all) {
			if (!kept.contains(each)
					&& all.stream().noneMatch(other -> !other.equals(each) && types.isSubtype(each, other))) {
				kept.add(each);
			}
		}
		return kept;
	}

	/**
	 * @param byName whether each method asks the library for the handler's answer by its
	 * interface and name, the class holding no {@code Method} ({@link #ofAnnotation})
	 */
	private String text(@Nullable String packageName, String simple, boolean isPublic, List<JavaClass> interfaces,
			Map<String, Handed> methods, Map<Handed, JavaType> returned, List<Defaulted> defaults, boolean byName,
			JavaTypes types) {
		// a class of no package is named from another one by an import alone
		Set<String> unpackaged = new LinkedHashSet<>();
		StringBuilder found = new StringBuilder();
		StringBuilder members = new StringBuilder();
		JavaClass object = this.classes.library("java.lang.Object");
		int index = 0;
		ClassType runtime = new ClassType(this.classes.library("java.lang.RuntimeException"), List.of());
		ClassType error = new ClassType(this.classes.library("java.lang.Error"), List.of());
		for (Handed handed : methods.values()) {
			JavaClass.Method first = handed.first;
			if (!byName) {
				lookup(found, first.owner, first.name, handed.found, unpackaged);
			}
			JavaType returns = Objects.requireNonNull(returned.get(handed));
			List<JavaType> passed = passed(handed.thrown, types);
			members.append("    public final ")
				.append(name(returns, unpackaged))
				.append(' ')
				.append(first.name)
				.append('(');
			StringBuilder given = new StringBuilder();
			for (int i = 0; i < handed.parameters.size(); i++) {
				JavaType parameter = handed.parameters.get(i);
				boolean rest = first.varargs && i == handed.parameters.size() - 1 && parameter instanceof ArrayType;
				members.append(i == 0 ? "" : ", ")
					.append(rest ? name(((ArrayType) parameter).element(), unpackaged) + "..."
							: name(parameter, unpackaged))
					.append(" p")
					.append(i);
				given.append(i == 0 ? "p" : ", p").append(i);
			}
			members.append(')');
			for (int i = 0; i < passed.size(); i++) {
				members.append(i == 0 ? " throws " : ", ").append(name(passed.get(i), unpackaged));
			}
			String arguments = handed.parameters.isEmpty() ? "null" : "new java.lang.Object[] { " + given + " }";
			String call = "(this, $M[" + index++ + "], " + arguments + ")";
			String answer = returns == Primitive.VOID ? ""
					: "return " + (returns.equals(new ClassType(object, List.of())) ? "" : "("
							+ (returns instanceof Primitive primitive ? boxed(primitive) : name(returns, unpackaged))
							+ ") ");
			members.append(" {\n");
			if (byName) {
				boolean text = returns instanceof ClassType named
						&& named.declaration().name.equals("java.lang.String");
				members.append("        ")
					.append(text ? "return " : answer)
					.append(PROXY)
					.append(text ? ".askedString(this, " : ".asked(this, ")
					.append(name(new ClassType(first.owner, List.of()), unpackaged))
					.append(".class, \"")
					.append(first.name)
					.append("\");\n");
			}
			else if (passed.isEmpty()) {
				members.append("        ").append(answer).append(PROXY).append(".handed").append(call).append(";\n");
			}
			else {
				// what is unchecked or let through as it is, any other wrapped
				List<JavaType> through = new ArrayList<>(List.of(runtime, error));
				through.addAll(passed);
				through = topmost(through, types);
				boolean all = through.stream()
					.anyMatch(each -> each instanceof ClassType named
							&& named.declaration().name.equals("java.lang.Throwable"));
				if (all) {
					members.append("        ")
						.append(answer)
						.append(PROXY)
						.append(".passed")
						.append(call)
						.append(";\n");
				}
				else {
					members.append("        try {\n            ")
						.append(answer)
						.append(PROXY)
						.append(".passed")
						.append(call)
						.append(";\n        }\n        catch (");
					for (int i = 0; i < through.size(); i++) {
						members.append(i == 0 ? "" : " | ").append(name(through.get(i), unpackaged));
					}
					members.append(" thrown) {\n            throw thrown;\n        }\n")
						.append("        catch (java.lang.Throwable thrown) {\n")
						.append("            throw new java.lang.reflect.UndeclaredThrowableException(thrown);\n")
						.append("        }\n");
				}
			}
			members.append("    }\n");
		}
		StringBuilder text = new StringBuilder();
		if (packageName != null) {
			text.append("package ").append(packageName).append(";\n");
		}
		StringBuilder implemented = new StringBuilder();
		for (JavaClass each : interfaces) {
			implemented.append(implemented.isEmpty() ? " implements " : ", ")
				.append(name(new ClassType(each, List.of()), unpackaged));
		}
		if (packageName != null) {
			for (String each : unpackaged) {
				text.append("import ").append(each).append(";\n");
			}
		}
		text.append(isPublic ? "public " : "")
			.append("final class ")
			.append(simple)
			.append(" extends ")
			.append(PROXY)
			.append(implemented)
			.append(" {\n");
		if (!found.isEmpty()) {
			text.append("    private static final ")
				.append(METHOD)
				.append("[] $M = $methods();\n    private static ")
				.append(METHOD)
				.append("[] $methods() {\n        try {\n            return new ")
				.append(METHOD)
				.append("[] {\n")
				.append(found)
				.append("\n            };\n        }\n        catch (java.lang.NoSuchMethodException missing) {\n")
				.append("            throw new java.lang.IllegalStateException(missing);\n        }\n    }\n");
		}
		return text.append("    public ")
			.append(simple)
			.append("(java.lang.reflect.InvocationHandler h) {\n        super(h, true);\n    }\n")
			.append(members)
			.append(defaulted(defaults, unpackaged))
			.append("}\n")
			.toString();
	}

	/**
	 * The method {@code InvocationHandler.invokeDefault} runs a default method of the
	 * class's interfaces by, none where they have none: the method found by constants as
	 * the handler is handed it, then called through the listed interface with the
	 * arguments as its parameters take them, or refused where the interfaces override it.
	 * The program has it only where it reaches {@code invokeDefault}.
	 */
	private static String defaulted(List<Defaulted> defaults, Set<String> unpackaged) {
		if (defaults.isEmpty()) {
			return "";
		}
		StringBuilder text = new StringBuilder("    protected java.lang.Object $defaulted(").append(METHOD)
			.append(" m, java.lang.Object[] a) throws java.lang.Throwable {\n");
		StringBuilder overridden = new StringBuilder();
		for (Defaulted each : defaults) {
			StringBuilder found = new StringBuilder();
			lookup(found, each.method().owner, each.method().name, each.found(), unpackaged);
			if (each.through() == null) {
				overridden.append(overridden.isEmpty() ? "" : " || ")
					.append("m.equals(")
					.append(found.toString().strip())
					.append(')');
				continue;
			}
			text.append("        if (m.equals(").append(found.toString().strip()).append(")) {\n");
			StringBuilder given = new StringBuilder();
			for (int i = 0; i < each.parameters().size(); i++) {
				JavaType parameter = each.parameters().get(i);
				given.append(i == 0 ? "" : ", ")
					.append('(')
					.append(parameter instanceof Primitive primitive ? boxed(primitive) : name(parameter, unpackaged))
					.append(") t[")
					.append(i)
					.append(']');
			}
			if (!each.parameters().isEmpty()) {
				text.append("            java.lang.Object[] t = $taken(m, a);\n");
			}
			else {
				text.append("            $taken(m, a);\n");
			}
			String call = name(new ClassType(Objects.requireNonNull(each.through()), List.of()), unpackaged) + ".super."
					+ each.method().name + "(" + given + ")";
			text.append(each.returns() == Primitive.VOID ? "            " + call + ";\n            return null;\n"
					: "            return " + call + ";\n")
				.append("        }\n");
		}
		if (!overridden.isEmpty()) {
			text.append("        if (")
				.append(overridden)
				.append(") {\n            throw $overridden(m);\n        }\n");
		}
		return text.append("        return super.$defaulted(m, a);\n    }\n").toString();
	}

	/**
	 * The lookup of a method by constants, which keeps the method in the program as a
	 * lookup the program writes does.
	 */
	private static void lookup(StringBuilder found, JavaClass owner, String method, List<JavaType> parameters,
			Set<String> unpackaged) {
		found.append(found.isEmpty() ? "                " : ",\n                ")
			.append(name(new ClassType(owner, List.of()), unpackaged))
			.append(".class.getDeclaredMethod(\"")
			.append(method)
			.append('"');
		for (JavaType parameter : parameters) {
			found.append(", ").append(name(parameter, unpackaged)).append(".class");
		}
		found.append(')');
	}

	private static String boxed(Primitive primitive) {
		return switch (primitive) {
			case BOOLEAN -> "java.lang.Boolean";
			case BYTE -> "java.lang.Byte";
			case SHORT -> "java.lang.Short";
			case CHAR -> "java.lang.Character";
			case INT -> "java.lang.Integer";
			case LONG -> "java.lang.Long";
			case FLOAT -> "java.lang.Float";
			case DOUBLE -> "java.lang.Double";
			case VOID -> "java.lang.Void";
		};
	}

	/** Whether an interface is public: a member of an interface is. */
	private static boolean isPublic(JavaClass declaration) {
		return declaration.declaration == null || declaration.declaration.modifiers().contains("public")
				|| (declaration.outer != null && declaration.outer.isInterface);
	}

	/** Whether Java source can name a type: a local class's has no name. */
	private static boolean nameable(JavaType type) {
		return switch (type) {
			case ArrayType array -> nameable(array.element());
			case ClassType named -> nameable(named.declaration());
			default -> true;
		};
	}

	private static boolean nameable(JavaClass declaration) {
		for (JavaClass around = declaration; around != null; around = around.outer) {
			if (around.isLocal || around.absent != null) {
				return false;
			}
		}
		return true;
	}

	/**
	 * An erased type as Java source names it from any file, the top-level classes of no
	 * package it names noted.
	 */
	private static String name(JavaType type, Set<String> unpackaged) {
		return switch (type) {
			case ArrayType array -> name(array.element(), unpackaged) + "[]";
			case ClassType named -> {
				String name = named.declaration().name;
				JavaClass top = named.declaration().topLevel();
				if (!top.intrinsic && top.name.indexOf('.') < 0) {
					unpackaged.add(top.name);
				}
				yield name;
			}
			default -> type.toString();
		};
	}

	/** An erased type as {@code Class.getTypeName()} answers it. */
	private static String typeName(JavaType type) {
		return switch (type) {
			case ArrayType array -> typeName(array.element()) + "[]";
			case ClassType named -> named.declaration().binaryName;
			default -> type.toString();
		};
	}

	/** An erased reference type as {@code Class.getName()} answers it. */
	private static String className(JavaType type) {
		if (!(type instanceof ArrayType)) {
			return typeName(type);
		}
		StringBuilder name = new StringBuilder();
		JavaType element = type;
		while (element instanceof ArrayType array) {
			name.append('[');
			element = array.element();
		}
		return name.append(switch (element) {
			case Primitive.BOOLEAN -> "Z";
			case Primitive.BYTE -> "B";
			case Primitive.CHAR -> "C";
			case Primitive.SHORT -> "S";
			case Primitive.INT -> "I";
			case Primitive.LONG -> "J";
			case Primitive.FLOAT -> "F";
			case Primitive.DOUBLE -> "D";
			default -> "L" + typeName(element) + ";";
		}).toString();
	}

}
