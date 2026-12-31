package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.rontolisp.java.JavaType.ClassType;
import am.ik.rontolisp.java.JavaType.Primitive;
import am.ik.rontolisp.java.JavaType.TypeParameter;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * The class under each assertion class a program's own AssertJ makes softly, written as
 * Java source where the program is compiled as a mock's is ({@link JavaMocks}), and
 * lowered as far as the program reaches it. It stands for the class AssertJ's
 * {@code SoftProxies} makes by Byte Buddy: extends the assertion class, every check it
 * carries hands its call to {@code rontolisp.internal.SoftProxy.checked} -- which
 * collects a failure and answers the assertion or its type's default -- and a method
 * changing the object under test answers a proxied assertion through AssertJ's
 * {@code ProxifyMethodChangingTheObjectUnderTest}. Which methods are which is AssertJ
 * 3.27's ({@code .kb/java-frontend.md}, "Soft assertions").
 */
final class JavaSoftProxies {

	/**
	 * The library's class standing for AssertJ's, read where the program's is its own.
	 */
	static final String SOFT_PROXIES = "org.assertj.core.api.SoftProxies";

	private static final String ABSTRACT_ASSERT = "org.assertj.core.api.AbstractAssert";

	private static final String PROXY_SETUP = "rontolisp.internal.SoftProxy";

	/**
	 * The methods AssertJ's proxies take their failure for, changing the object under
	 * test.
	 */
	private static final Set<String> CHANGING = Set.of("asBase64Decoded", "asBase64Encoded", "asBoolean", "asByte",
			"asDouble", "asFloat", "asInstanceOf", "asInt", "asLong", "asShort", "asString", "asHexString",
			"binaryContent", "cause", "content", "extracting", "extractingByKey", "extractingByKeys",
			"extractingFromEntries", "extractingResultOf", "filteredOn", "filteredOnAssertions", "filteredOnNull",
			"flatExtracting", "flatMap", "get", "getCause", "getRootCause", "map", "message",
			"newAbstractIterableAssert", "rootCause", "scale", "size", "succeedsWithin", "toAssert",
			"usingRecursiveComparison");

	/** The methods AssertJ's proxies leave to the assertion class alone. */
	private static final Set<String> UNPROXIED = Set.of("as", "clone", "describedAs", "descriptionText",
			"getWritableAssertionInfo", "inBinary", "inHexadecimal", "newAbstractIterableAssert",
			"newObjectArrayAssert", "overridingErrorMessage", "removeCustomAssertRelatedElementsFromStackTraceIfNeeded",
			"succeedsWithin", "failsWithin", "usingComparator", "usingDefaultComparator", "usingElementComparator",
			"withAssertionInfo", "withAssertionState", "withComparatorsForElementPropertyOrFieldNames",
			"withComparatorsForElementPropertyOrFieldTypes", "withFailMessage", "withIterables", "withRepresentation",
			"withThreadDumpOnError", "withTypeComparators");

	/** What a method of the proxy does. */
	private enum Kind {

		/** A check: a failure is collected and the chain goes on. */
		CHECK,

		/** A method changing the object under test: it answers a proxied assertion. */
		CHANGING

	}

	/** A method of a proxy class. */
	private static final class Handed {

		final JavaClass.Method method;

		final List<JavaType> parameters;

		final JavaType returns;

		final Kind kind;

		/** Whether the assertion the proxy is stands for what the method answers. */
		final boolean answersSelf;

		Handed(JavaClass.Method method, List<JavaType> parameters, JavaType returns, Kind kind, boolean answersSelf) {
			this.method = method;
			this.parameters = parameters;
			this.returns = returns;
			this.kind = kind;
			this.answersSelf = answersSelf;
		}

	}

	private final JavaClasses classes;

	/** The assertion classes the program makes softly, in the order met. */
	final Set<JavaClass> asked = new LinkedHashSet<>();

	/** The proxy classes written, by the assertion class each stands under. */
	private final Map<JavaClass, JavaClass> written = new LinkedHashMap<>();

	/** The assertion classes a proxy class was looked for and none written for. */
	private final Set<JavaClass> refused = new LinkedHashSet<>();

	/** The files of the proxy classes written. */
	private final Set<String> files = new LinkedHashSet<>();

	JavaSoftProxies(JavaClasses classes) {
		this.classes = classes;
	}

	/**
	 * Notes the assertion classes the program can make softly: those whose class object
	 * it holds, and those it makes instances of.
	 */
	void gather() {
		List<JavaClass> candidates = new ArrayList<>();
		for (JavaType value : List.copyOf(this.classes.classValues)) {
			if (value instanceof ClassType named) {
				candidates.add(named.declaration());
			}
		}
		for (JavaType value : List.copyOf(this.classes.classValues)) {
			if (value instanceof ClassType named) {
				ask(named.declaration());
			}
		}
		for (JavaClass type : List.copyOf(this.classes.made)) {
			ask(type);
		}
	}

	private void ask(JavaClass type) {
		if (type.absent != null || type.isInterface || type.isAbstract || type.isEnum || !JavaProxies.nameable(type)
				|| !isAssertion(type) || this.asked.contains(type) || this.written.containsValue(type)
				|| this.refused.contains(type)) {
			return;
		}
		if (this.asked.add(type)) {
			this.classes.changed();
		}
	}

	/** Whether a class is AssertJ's {@code AbstractAssert} or one under it. */
	private static boolean isAssertion(JavaClass type) {
		for (JavaClass each = type; each != null; each = each.superclass) {
			if (each.name.equals(ABSTRACT_ASSERT)) {
				return true;
			}
		}
		return false;
	}

	/** Whether a class is a proxy class written here. */
	boolean isProxy(JavaClass declaration) {
		return this.written.containsValue(declaration);
	}

	/**
	 * Whether a file is a proxy class's, whose text names any class or member whatever
	 * its access.
	 */
	boolean wrote(@Nullable String file) {
		return file != null && this.files.contains(file);
	}

	/**
	 * The class written for the soft assertions of an assertion class, written the first
	 * time it is asked for; {@code null} where no class can be written for it.
	 */
	@Nullable JavaClass of(JavaClass type, JavaTypes types) {
		JavaClass known = this.written.get(type);
		if (known != null || this.refused.contains(type)) {
			return known;
		}
		JavaClass made = write(type, types);
		if (made == null) {
			this.refused.add(type);
			return null;
		}
		this.written.put(type, made);
		return made;
	}

	private @Nullable JavaClass write(JavaClass type, JavaTypes types) {
		Map<String, Handed> methods = new LinkedHashMap<>();
		try {
			for (JavaClass each = type; each != null && !each.name.equals("java.lang.Object"); each = each.superclass) {
				if (each.absent != null || each.intrinsic) {
					continue;
				}
				ClassType at = types.asSuper(type.self(), each);
				Map<TypeParameter, JavaType> bound = at == null ? Map.of() : types.bindings(at);
				for (JavaClass.Method method : each.methods) {
					if (method.isStatic || method.isPrivate || method.isConstructor() || isFinal(method)) {
						continue;
					}
					if (each != type && isPackagePrivate(method)
							&& !Objects.equals(this.classes.packageOf(each), this.classes.packageOf(type))) {
						continue;
					}
					List<JavaType> parameters = new ArrayList<>();
					String key = JavaProxies.key(method, bound, types, parameters);
					if (methods.containsKey(key)) {
						continue;
					}
					Kind kind = kind(method);
					if (kind == null) {
						continue;
					}
					if (!parameters.stream().allMatch(JavaProxies::nameable)) {
						continue;
					}
					JavaType returns = types.erased(JavaTypes.substitute(method.returnType, bound));
					if (!JavaProxies.nameable(returns)) {
						continue;
					}
					methods.put(key, new Handed(method, parameters, returns, kind, answersSelf(type, returns)));
				}
			}
		}
		catch (LispReadException | JavaClass.Absent ex) {
			return null;
		}
		String packageName = this.classes.packageOf(type);
		String binary = type.binaryName;
		String simple = (packageName == null ? binary : binary.substring(packageName.length() + 1)) + "$SoftProxies$0";
		String name = packageName == null ? simple : packageName + "." + simple;
		this.files.add(name.replace('.', '/') + ".java");
		try {
			this.classes.declareGenerated(name, simple, text(packageName, simple, type, methods, types));
		}
		catch (LispReadException | JavaClass.Absent ex) {
			return null;
		}
		JavaClass declaration = this.classes.qualified(name);
		if (declaration == null) {
			return null;
		}
		this.classes.grown();
		return declaration;
	}

	/**
	 * Whether an assertion of a type is what a method answering a reference type hands
	 * back on a failure: the type is Object or one above the assertion.
	 */
	private static boolean answersSelf(JavaClass type, JavaType returns) {
		if (returns instanceof ClassType named) {
			try {
				return named.declaration().name.equals("java.lang.Object") || type.isSubclassOf(named.declaration());
			}
			catch (JavaClass.Absent ex) {
				return false;
			}
		}
		return false;
	}

	private static boolean isFinal(JavaClass.Method method) {
		return method.isFinal || (method.declaration != null && method.declaration.modifiers().contains("final"));
	}

	private static boolean isPublic(JavaClass.Method method) {
		return method.declaration != null && method.declaration.modifiers().contains("public");
	}

	private static boolean isProtected(JavaClass.Method method) {
		return method.isProtected
				|| (method.declaration != null && method.declaration.modifiers().contains("protected"));
	}

	private static boolean isPackagePrivate(JavaClass.Method method) {
		return !isPublic(method) && !isProtected(method);
	}

	/**
	 * What a proxy's method of an assertion's does, or {@code null} for one it leaves
	 * alone.
	 */
	private static @Nullable Kind kind(JavaClass.Method method) {
		if (isPublic(method) && CHANGING.contains(method.name)) {
			return Kind.CHANGING;
		}
		if (isProtected(method) && method.name.endsWith("ForProxy")
				&& CHANGING.contains(method.name.substring(0, method.name.length() - "ForProxy".length()))) {
			return Kind.CHANGING;
		}
		if (UNPROXIED.contains(method.name)) {
			return null;
		}
		return Kind.CHECK;
	}

	/**
	 * The source of a proxy class. It names every class in full, so each parameter and
	 * local of it is of a name no package has: a variable obscures one (JLS 6.4.2).
	 */
	private String text(@Nullable String packageName, String simple, JavaClass type, Map<String, Handed> methods,
			JavaTypes types) {
		Set<String> unpackaged = new LinkedHashSet<>();
		String superName = JavaProxies.name(new ClassType(type, List.of()), unpackaged);
		String collector = "org.assertj.core.api.AssertionErrorCollector";
		String dispatcher = "org.assertj.core.api.ProxifyMethodChangingTheObjectUnderTest";
		StringBuilder text = new StringBuilder();
		if (packageName != null) {
			text.append("package ").append(packageName).append(";\n");
			for (String each : unpackaged) {
				text.append("import ").append(each).append(";\n");
			}
		}
		text.append("public class ")
			.append(simple)
			.append(" extends ")
			.append(superName)
			.append(" implements ")
			.append(PROXY_SETUP)
			.append(".Made {\n    private ")
			.append(collector)
			.append(" $collector;\n    private ")
			.append(dispatcher)
			.append(" $dispatcher;\n");
		constructors(text, simple, type, types, unpackaged);
		text.append("    public void $softSetup(java.lang.Object $c, java.lang.Object $d) {\n        $collector = (")
			.append(collector)
			.append(") $c;\n        $dispatcher = (")
			.append(dispatcher)
			.append(") $d;\n    }\n");
		for (Handed handed : methods.values()) {
			method(text, handed, unpackaged);
		}
		return text.append("}\n").toString();
	}

	private void constructors(StringBuilder text, String simple, JavaClass type, JavaTypes types,
			Set<String> unpackaged) {
		ClassType view = types.asSuper(type.self(), type);
		Map<TypeParameter, JavaType> bindings = view == null ? Map.of() : types.bindings(view);
		boolean declared = false;
		Set<String> seen = new LinkedHashSet<>();
		for (JavaClass.Method constructor : type.methods) {
			if (!constructor.isConstructor() || constructor.owner != type || constructor.isPrivate) {
				continue;
			}
			StringBuilder taken = new StringBuilder();
			StringBuilder given = new StringBuilder();
			Set<String> names = new LinkedHashSet<>();
			if (type.hasOuterInstance()) {
				taken.append(JavaProxies.name(new ClassType(Objects.requireNonNull(type.outer), List.of()), unpackaged))
					.append(" $o");
				given.append("$o");
				names.add(type.outer.binaryName);
			}
			int index = 0;
			for (JavaType parameter : constructor.parameters.subList(constructor.hidden,
					constructor.parameters.size())) {
				JavaType erased = types.erased(JavaTypes.substitute(parameter, bindings));
				String name = JavaProxies.name(erased, unpackaged);
				taken.append(taken.isEmpty() ? "" : ", ").append(name).append(" $p").append(index);
				given.append(given.isEmpty() ? "" : ", ").append("$p").append(index);
				names.add(erased.toString());
				index++;
			}
			if (!seen.add(String.join(",", names))) {
				continue;
			}
			declared = true;
			text.append("    public ")
				.append(simple)
				.append('(')
				.append(taken)
				.append(") {\n        ")
				.append(type.hasOuterInstance() ? "$o.super(" : "super(")
				.append(given)
				.append(");\n    }\n");
		}
		if (!declared) {
			text.append("    public ").append(simple).append("() {\n        super();\n    }\n");
		}
	}

	private void method(StringBuilder text, Handed handed, Set<String> unpackaged) {
		JavaClass.Method method = handed.method;
		String returns = JavaProxies.name(handed.returns, unpackaged);
		text.append("    public ").append(returns).append(' ').append(method.name).append('(');
		StringBuilder given = new StringBuilder();
		for (int i = 0; i < handed.parameters.size(); i++) {
			text.append(i == 0 ? "" : ", ")
				.append(JavaProxies.name(handed.parameters.get(i), unpackaged))
				.append(" $p")
				.append(i);
			given.append(i == 0 ? "$p" : ", $p").append(i);
		}
		text.append(") {\n");
		String call = "super." + method.name + "(" + given + ")";
		if (handed.kind == Kind.CHANGING) {
			text.append("        try {\n            return (")
				.append(returns)
				.append(") org.assertj.core.api.ProxifyMethodChangingTheObjectUnderTest.intercept($dispatcher, () -> ")
				.append(call)
				.append(", this);\n        }\n        catch (java.lang.Throwable $e) {\n            throw ")
				.append(PROXY_SETUP)
				.append(".unchecked($e);\n        }\n");
		}
		else if (handed.returns == Primitive.VOID) {
			text.append("        try {\n            ")
				.append(PROXY_SETUP)
				.append(".checkedVoid($collector, () -> ")
				.append(call)
				.append(");\n        }\n        catch (java.lang.Throwable $e) {\n            throw ")
				.append(PROXY_SETUP)
				.append(".unchecked($e);\n        }\n");
		}
		else if (handed.returns instanceof Primitive primitive) {
			text.append("        try {\n            java.lang.Object $r = ")
				.append(PROXY_SETUP)
				.append(".checked($collector, () -> ")
				.append(call)
				.append(", null);\n            return $r == null ? ")
				.append(primitive == Primitive.BOOLEAN ? "false" : "(" + primitive + ") 0")
				.append(" : (")
				.append(JavaProxies.boxed(primitive))
				.append(") $r;\n        }\n        catch (java.lang.Throwable $e) {\n            throw ")
				.append(PROXY_SETUP)
				.append(".unchecked($e);\n        }\n");
		}
		else {
			text.append("        try {\n            java.lang.Object $r = ")
				.append(PROXY_SETUP)
				.append(".checked($collector, () -> ")
				.append(call)
				.append(handed.answersSelf ? ", this);\n            return (" : ", null);\n            return (")
				.append(returns)
				.append(") $r;\n        }\n        catch (java.lang.Throwable $e) {\n            throw ")
				.append(PROXY_SETUP)
				.append(".unchecked($e);\n        }\n");
		}
		text.append("    }\n");
	}

}
