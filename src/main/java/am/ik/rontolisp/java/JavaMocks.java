package am.ik.rontolisp.java;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import am.ik.rontolisp.java.JavaType.ArrayType;
import am.ik.rontolisp.java.JavaType.ClassType;
import am.ik.rontolisp.java.JavaType.Primitive;
import am.ik.rontolisp.java.JavaType.TypeParameter;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * The classes of a program's mocks (Mockito's): one a mocked type, written as Java source
 * where the program is compiled, declared like a file of a library and lowered as far as
 * the program reaches it. It is under the type -- extends the class, or implements the
 * interface --, in the type's package, and each method a call can reach on a mock hands
 * the call to the mock's handler with the {@code Method} of the most specific method of
 * its signature, which the class finds once, and answers the handler's answer cast to
 * what the method returns, a primitive type's zero for {@code null}. {@code equals} and
 * {@code hashCode} are of the object alone; a private or a static method is the type's
 * own. An instance is made with no constructor of the type run. Mockito's own sources are
 * the program's as any library's: they reach these classes by its public interface of
 * what makes mocks, {@code org.mockito.plugins.MockMaker}, which the library's
 * {@code rontolisp.internal.Mocks} implements. What Mockito's API documentation says and
 * its answers to probes on JDK 25 decide each of these ({@code .kb/java-frontend.md},
 * "Mocks").
 */
final class JavaMocks {

	/**
	 * What a mocked type has: the class of its mocks, or why it has none.
	 *
	 * @param declaration the class
	 * @param unsupported why the subset makes none
	 */
	record Made(@Nullable JavaClass declaration, @Nullable String unsupported) {
	}

	/** What the program asks a mock of, where it names a type for one. */
	enum Kind {

		/** Objects of the type, made with no constructor of it run. */
		OBJECT,

		/** Objects of the type, made by a constructor of it. */
		CONSTRUCTED,

		/** The type's static methods. */
		STATICS,

		/** The construction of the type's objects. */
		CONSTRUCTION

	}

	/**
	 * What a mock of a type's static methods, or of the construction of its objects, is
	 * told by: a class written beside the type, whose methods the type's own ask first.
	 *
	 * @param told answers whether the thread has such a mock
	 * @param handing by the method or constructor of the type, what hands a call of it to
	 * the mock and answers what the mock does
	 */
	record Bound(JavaClass.Method told, Map<JavaClass.Method, JavaClass.Method> handing) {
	}

	/**
	 * What the emitter instance methods of a class are told by: a class written beside
	 * it, whose static methods take the object first and test whether it is a mock, the
	 * method of the class each call goes to, and its place among the real calls.
	 *
	 * @param declaration the class written beside the class
	 * @param handing the method of it each method of the class hands a call to
	 * @param natives the place of each method among the real calls
	 */
	record Instance(JavaClass declaration, Map<JavaClass.Method, JavaClass.Method> handing,
			Map<JavaClass.Method, Integer> natives) {
	}

	/**
	 * The real call of an emitter method of a mock: the class written beside its class
	 * and its place there.
	 */
	private record NativeCall(JavaClass declaration, int index) {
	}

	/** A method of a mock's class. */
	private static final class Handed {

		/** The method whose {@code Method} the handler is told of. */
		final JavaClass.Method first;

		/** The types reflection finds it by in its class. */
		final List<JavaType> found;

		/** What it takes, erased, as the mocked type has it. */
		final List<JavaType> parameters;

		/** What each method of the signature returns, erased. */
		final List<JavaType> returns = new ArrayList<>();

		Handed(JavaClass.Method first, List<JavaType> found, List<JavaType> parameters) {
			this.first = first;
			this.found = found;
			this.parameters = parameters;
		}

	}

	/** The directory of the resources Mockito finds its plugins by. */
	private static final String EXTENSIONS = "mockito-extensions/";

	/** The packages of Mockito's sources. */
	static final String MOCKITO = "org.mockito.";

	/** The class of Mockito whose static methods make mocks. */
	static final String FACTORY = MOCKITO + "Mockito";

	private static final String MOCKED = "rontolisp.internal.Mocked";

	private static final String MOCKING = "rontolisp.internal.Mocking";

	/**
	 * The library's class that makes mocks: of the program's dependencies, whose
	 * constructors reflection runs where metadata declares them, as Mockito makes it by
	 * its name.
	 */
	static final String MOCKS = "rontolisp.internal.Mocks";

	/**
	 * The resources Mockito finds its plugins by, answered before any other place's: a
	 * line naming the plugin's class each.
	 */
	static final Map<String, String> PLUGINS = Map.of(EXTENSIONS + "org.mockito.plugins.MockMaker", MOCKS + "\n",
			EXTENSIONS + "org.mockito.plugins.MemberAccessor", MOCKS + "$Members\n");

	/**
	 * The classes Mockito makes by a name it holds: the library's plugins, and its own
	 * default of each other plugin, by {@code MockitoPlugins.getDefaultPlugin}
	 * (measured).
	 */
	static final List<String> BY_NAME = List.of(MOCKS, MOCKS + "$Members",
			MOCKITO + "internal.configuration.InjectingAnnotationEngine",
			MOCKITO + "internal.configuration.DefaultDoNotMockEnforcer",
			MOCKITO + "internal.creation.instance.DefaultInstantiatorProvider",
			MOCKITO + "internal.util.ConsoleMockitoLogger",
			MOCKITO + "internal.configuration.plugins.DefaultPluginSwitch",
			MOCKITO + "internal.exceptions.stacktrace.DefaultStackTraceCleanerProvider");

	private static final String METHOD = "java.lang.reflect.Method";

	private static final String TO_STRING = "toString()";

	private static final String EQUALS = "equals(java.lang.Object)";

	private static final String HASH_CODE = "hashCode()";

	private final JavaClasses classes;

	/** The types the program asks a mock of, in the order met. */
	final Set<JavaClass> asked = new LinkedHashSet<>();

	/**
	 * The types an object of which a mock is made a copy of: those asked of are the
	 * classes of the objects.
	 */
	final Set<JavaClass> spied = new LinkedHashSet<>();

	/**
	 * The types of which the program makes a mock by a constructor of theirs, which the
	 * class of their mocks has every one of.
	 */
	final Set<JavaClass> constructed = new LinkedHashSet<>();

	/** The types the program mocks the static methods of. */
	final Set<JavaClass> statics = new LinkedHashSet<>();

	/** The types the program mocks the construction of the objects of. */
	final Set<JavaClass> constructions = new LinkedHashSet<>();

	private final Map<JavaClass, Optional<Bound>> boundStatics = new HashMap<>();

	private final Map<JavaClass, Optional<Bound>> boundConstructions = new HashMap<>();

	/**
	 * What the emitter instance methods of a class are told by, by the class, once
	 * written.
	 */
	private final Map<JavaClass, Optional<Instance>> instances = new HashMap<>();

	/** The types spied whose objects are of any class under them the program makes. */
	private final Set<JavaClass> spiedUnder = new LinkedHashSet<>();

	/** The types whose objects the program asks mocks to be injected into. */
	private final Set<JavaClass> injected = new LinkedHashSet<>();

	/**
	 * The class Mockito calls {@code addReads} of by reflection, on the module of the
	 * class of a plugin it made: found by the type of a method {@code Class} has.
	 */
	static final String MODULE = "java.lang.Module";

	/** The classes of the program whose annotations {@link #gather} read. */
	private final Set<JavaClass> gathered = Collections.newSetFromMap(new IdentityHashMap<>());

	private final Map<JavaClass, Optional<Made>> made = new HashMap<>();

	/** The classes written, by the type each is under. */
	private final Map<JavaClass, JavaClass> written = new LinkedHashMap<>();

	/** The files of the classes written. */
	private final Set<String> files = new HashSet<>();

	JavaMocks(JavaClasses classes) {
		this.classes = classes;
	}

	/**
	 * Whether the program can have mocks: Mockito's sources are on the source path, and a
	 * file of the program's tree names Mockito, or one of a library that such a file
	 * imports or that is of its package.
	 */
	boolean any() {
		Boolean known = this.any;
		if (known == null) {
			known = this.classes.onSourcePath(FACTORY) != null && named();
			this.any = known;
		}
		return known;
	}

	private @Nullable Boolean any;

	/**
	 * Whether Mockito's sources are on the source path of a program with no mocks, as
	 * Spring Boot's starter puts them on every test's: what a library names of them is
	 * refused where it runs, as a class nobody has, and compiled in no program.
	 */
	boolean idle() {
		Boolean known = this.idle;
		if (known == null) {
			known = !any() && this.classes.onSourcePath(FACTORY) != null;
			this.idle = known;
		}
		return known;
	}

	private @Nullable Boolean idle;

	/** How a file of the program names Mockito, or a library's annotation for mocks. */
	private static final Pattern NAMED = Pattern.compile("[Mm]ockito");

	/** What a file imports, and the package it is of. */
	private static final Pattern IMPORTED = Pattern
		.compile("(?m)(?:^|;)\\s*(package|import)\\s+(?:static\\s+)?([\\w.]+)");

	/** The text of the file the program starts at, which may be in no tree. */
	String entry = "";

	private boolean named() {
		Set<String> packages = new HashSet<>();
		List<String> texts = Stream
			.concat(Stream.of(this.entry), this.classes.treeSources().values().stream().map(JavaFiles.Source::text))
			.toList();
		for (String text : texts) {
			if (NAMED.matcher(text).find()) {
				return true;
			}
			Matcher names = IMPORTED.matcher(text);
			while (names.find()) {
				String name = names.group(2);
				if (name.endsWith(".") || names.group(1).equals("package")) {
					packages.add((name.endsWith(".") ? name : name + ".").replace('.', '/'));
					continue;
				}
				JavaFiles.Source library = null;
				while (library == null && name.indexOf('.') >= 0) {
					library = this.classes.onSourcePath(name);
					name = name.substring(0, name.lastIndexOf('.'));
				}
				if (library != null && library.text().contains(MOCKITO)) {
					return true;
				}
			}
		}
		return packages.stream()
			.flatMap(each -> this.classes.files.libraryPackage(each).stream())
			.anyMatch(each -> each.text().contains(MOCKITO));
	}

	/**
	 * The octets of a resource Mockito finds a plugin by, answered before any other
	 * place's; {@code null} for any other name, or in a program without Mockito.
	 */
	byte @Nullable [] plugin(String name) {
		String text = PLUGINS.get(name);
		return text == null || !any() ? null : text.getBytes(StandardCharsets.UTF_8);
	}

	/** The entries of a directory of those resources. */
	static @Nullable List<String> plugins(String directory) {
		Set<String> entries = new TreeSet<>();
		for (String path : PLUGINS.keySet()) {
			if (path.startsWith(directory)) {
				String below = path.substring(directory.length());
				entries.add(below.substring(0, below.indexOf('/') + 1).isEmpty() ? below
						: below.substring(0, below.indexOf('/') + 1));
			}
		}
		return entries.isEmpty() ? null : List.copyOf(entries);
	}

	/**
	 * What Mockito finds its plugins by, as resource entries of reachability metadata
	 * would declare it for a program that reaches Mockito.
	 */
	List<JavaReachabilityMetadata.Resource> resources() {
		return any() ? List
			.of(new JavaReachabilityMetadata.Resource(new JavaReachabilityMetadata.Glob(EXTENSIONS + "*"), FACTORY))
				: List.of();
	}

	/**
	 * The classes Mockito makes by a name it holds or one of its plugins' files names, as
	 * entries of reachability metadata would declare them for a program that reaches it.
	 */
	List<JavaReachabilityMetadata.Entry> metadata() {
		List<JavaReachabilityMetadata.Entry> entries = new ArrayList<>();
		int constructors = JavaReachabilityMetadata.PUBLIC_CONSTRUCTORS
				| JavaReachabilityMetadata.DECLARED_CONSTRUCTORS;
		if (any()) {
			for (String name : byName()) {
				entries.add(new JavaReachabilityMetadata.Entry(name, FACTORY, constructors, List.of(), List.of()));
			}
			entries.add(new JavaReachabilityMetadata.Entry("java.lang.Class", FACTORY, 0,
					List.of(JavaReachabilityMetadata.member("getModule", List.of())), List.of()));
			entries.add(new JavaReachabilityMetadata.Entry(MODULE, FACTORY, 0,
					List.of(JavaReachabilityMetadata.member("addReads", List.of(MODULE))), List.of()));
			for (JavaClass type : this.asked) {
				if (type.name.startsWith("java.lang.reflect.")) {
					// Mockito asks the annotations of the type of each mock
					entries.add(new JavaReachabilityMetadata.Entry(type.binaryName, null, 0, List.of(), List.of()));
				}
			}
		}
		for (JavaClass type : this.injected) {
			for (JavaClass each = type; each != null; each = each.superclass) {
				entries.add(new JavaReachabilityMetadata.Entry(each.binaryName, null,
						constructors | JavaReachabilityMetadata.DECLARED_FIELDS
								| JavaReachabilityMetadata.DECLARED_METHODS | JavaReachabilityMetadata.PUBLIC_METHODS,
						List.of(), List.of()));
			}
		}
		for (JavaClass type : this.constructed) {
			JavaClass mock = this.written.get(type);
			if (mock != null) {
				entries
					.add(new JavaReachabilityMetadata.Entry(mock.binaryName, null, constructors, List.of(), List.of()));
			}
		}
		return entries;
	}

	/** Mockito's {@code ArgumentMatcher}, or {@code null} where the program has none. */
	@Nullable JavaClass matcher() {
		return any() ? this.classes.inTable(MOCKITO + "ArgumentMatcher") : null;
	}

	private List<String> byName() {
		List<String> known = this.byName;
		if (known == null) {
			known = Stream.concat(BY_NAME.stream(), this.classes.lines(EXTENSIONS).stream()).distinct().toList();
			this.byName = known;
		}
		return known;
	}

	private @Nullable List<String> byName;

	/**
	 * The classes of a library's argument matchers the program makes, whose method
	 * {@code matches} Mockito looks for to tell what each takes (measured), and the
	 * interface, which the class of its lambdas answers by.
	 */
	List<JavaClass> matchers() {
		JavaClass matcher = matcher();
		if (matcher == null) {
			return List.of();
		}
		return List.copyOf(this.classes.all())
			.stream()
			.filter(each -> each.absent == null && each.source != null && each.source.dependency()
					&& (each == matcher || (this.classes.made.contains(each) && each.isSubclassOf(matcher))))
			.toList();
	}

	/**
	 * Whether a value of a class can be a mock: it is of a type the program asks a mock
	 * of, or of one above such a type other than {@code Object}.
	 */
	boolean mocked(JavaClass type) {
		if (this.asked.isEmpty() || type.name.equals("java.lang.Object")) {
			return false;
		}
		for (JavaClass each : this.asked) {
			if (each == type || each.isSubclassOf(type)) {
				return true;
			}
		}
		return false;
	}

	/** Whether a class is one of Mockito's. */
	boolean ofMockito(JavaClass declaration) {
		return declaration.name.startsWith(MOCKITO);
	}

	/**
	 * Whether a file of the program names an answer of Mockito's that answers a call by a
	 * mock of the type the call answers.
	 */
	boolean deep() {
		return this.deep;
	}

	private boolean deep;

	private static final Pattern DEEP = Pattern.compile("\\bRETURNS_(?:DEEP_STUBS|MOCKS|SMART_NULLS)\\b");

	/**
	 * The classes Mockito asks no mock of, as its maker says of each
	 * ({@code Mocks.isTypeMockable}).
	 */
	private static final Set<String> UNMOCKABLE = Set.of("java.lang.String", "java.lang.Class", "java.lang.Boolean",
			"java.lang.Byte", "java.lang.Short", "java.lang.Character", "java.lang.Integer", "java.lang.Long",
			"java.lang.Float", "java.lang.Double");

	/** Notes a type the program asks a mock of. */
	void ask(JavaClass type) {
		if (type.absent == null && !type.name.startsWith(MOCKITO) && !UNMOCKABLE.contains(type.name)
				&& this.asked.add(type)) {
			this.classes.changed();
		}
	}

	/**
	 * Notes the type of what a call answers, made on a value of a type that can be a
	 * mock's: where a mock answers by mocks ({@link #deep}), one of it is asked, if one
	 * can be.
	 * @param in the type of the value, or {@code null} for a static method of a type
	 * whose static methods are mocked
	 */
	void askAnswered(@Nullable JavaClass in, JavaClass type) {
		if (this.asked.contains(type) || type.isEnum || type.isSealed || type.name.equals("java.lang.Object")) {
			return;
		}
		if (in == null) {
			ask(type);
			return;
		}
		for (JavaClass each : this.asked) {
			if (!this.spied.contains(each) && (each == in || each.isSubclassOf(in))) {
				ask(type);
				return;
			}
		}
	}

	/**
	 * The methods of the program that hand a parameter on for the type of a mock, by the
	 * parameter's index, and what each asks a mock of.
	 */
	final Map<JavaClass.Method, Map<Integer, Set<Kind>>> passed = new IdentityHashMap<>();

	/** Notes such a method, and answers whether it was not known. */
	boolean passes(JavaClass.Method method, int parameter, Kind kind) {
		boolean news = this.passed.computeIfAbsent(method, key -> new HashMap<>())
			.computeIfAbsent(parameter, key -> EnumSet.noneOf(Kind.class))
			.add(kind);
		if (news) {
			this.classes.changed();
		}
		return news;
	}

	/** Notes a type the program asks a mock of. */
	void ask(Kind kind, JavaClass type) {
		switch (kind) {
			case OBJECT -> ask(type);
			case CONSTRUCTED -> askConstructed(type);
			case STATICS -> {
				if (type.absent == null && this.statics.add(type)) {
					this.classes.changed();
				}
			}
			case CONSTRUCTION -> {
				if (type.absent == null && !type.isAbstract && !type.isInterface) {
					ask(type);
					if (this.constructions.add(type)) {
						this.classes.changed();
					}
				}
			}
		}
	}

	/** Notes a type the program makes a mock of by a constructor of the type's. */
	void askConstructed(JavaClass type) {
		ask(type);
		if (type.absent == null && this.constructed.add(type)) {
			this.classes.changed();
		}
	}

	/** Notes the class of an object the program makes a copy of that is a mock. */
	void askSpied(JavaClass type) {
		ask(type);
		if (type.absent == null && this.spied.add(type)) {
			this.classes.changed();
		}
	}

	/**
	 * Notes the static type of an object the program makes a copy of that is a mock: its
	 * class is one under the type the program makes an instance of.
	 */
	void askSpiedUnder(JavaClass type) {
		if (type.absent == null && this.spiedUnder.add(type)) {
			this.classes.changed();
		}
	}

	/**
	 * What the annotations of the program's classes ask mocks of, and of what type each
	 * object a mock is made a copy of can be: called on each pass, whose classes are more
	 * than those of the one before.
	 * @param made whether the program makes an instance of a class
	 */
	void gather(Predicate<JavaClass> made) {
		if (!any()) {
			return;
		}
		for (JavaClass each : List.copyOf(this.classes.all())) {
			if (each.source != null && each.source.program() && each.absent == null && this.gathered.add(each)) {
				annotated(each);
				if (!this.deep && each.outer == null && DEEP.matcher(each.source.text()).find()) {
					this.deep = true;
					this.classes.changed();
				}
			}
		}
		for (JavaClass type : List.copyOf(this.spiedUnder)) {
			for (JavaClass each : List.copyOf(this.classes.all())) {
				if (each.absent == null && !each.isInterface && !each.isAbstract && !isMock(each) && made.test(each)
						&& each.isSubclassOf(type)) {
					askSpied(each);
				}
			}
		}
	}

	/**
	 * Notes what the annotations of a class of the program ask: a field or a parameter
	 * under one of Mockito's {@code @Mock} and {@code @Spy}, or of a library's that asks
	 * for a mock ({@link #asks}), is of a type mocked; so is a type such an annotation
	 * names, on a class too. What is under {@code @InjectMocks} answers its members by
	 * reflection.
	 */
	private void annotated(JavaClass declaration) {
		for (JavaClasses.Carried on : this.classes.annotations(declaration)) {
			if (asks(on.type())) {
				named(on, declaration);
			}
		}
		for (JavaClass.Field field : declaration.fields) {
			if (field.declaration != null) {
				annotated(declaration, field.pos, "FIELD", field.type, field.initializer != null);
			}
		}
		for (JavaClass.Method method : declaration.methods) {
			JavaSyntax.Method written = method.declaration;
			for (int i = 0; written != null && i < written.parameters().size(); i++) {
				int at = method.parameters.size() - written.parameters().size() + i;
				if (at >= 0) {
					annotated(declaration, written.parameters().get(i).pos(), "PARAMETER", method.parameters.get(at),
							false);
				}
			}
		}
	}

	private void annotated(JavaClass declaration, int pos, String context, JavaType type, boolean initialized) {
		for (JavaClasses.Carried on : this.classes.carriedAt(declaration, pos, context)) {
			String name = on.type().name;
			if (name.equals(MOCKITO + "InjectMocks") && type instanceof ClassType named) {
				if (this.injected.add(named.declaration())) {
					this.classes.changed();
				}
			}
			else if (asks(on.type())) {
				named(on, declaration);
				if (!(type instanceof ClassType named)) {
					continue;
				}
				Kind scoped = switch (named.declaration().name) {
					case MOCKITO + "MockedStatic" -> Kind.STATICS;
					case MOCKITO + "MockedConstruction" -> Kind.CONSTRUCTION;
					default -> null;
				};
				if (scoped != null) {
					if (named.arguments().size() == 1 && named.arguments().get(0) instanceof ClassType of) {
						ask(scoped, of.declaration());
					}
					continue;
				}
				if (name.equals(MOCKITO + "Spy") && !initialized) {
					askConstructed(named.declaration());
				}
				else if (name.endsWith("Spy") || name.endsWith("SpyBean")) {
					askSpiedUnder(named.declaration());
				}
				else {
					ask(named.declaration());
				}
			}
		}
	}

	/**
	 * Whether an annotation type asks for a mock: Mockito's {@code @Mock} or
	 * {@code @Spy}, or one of a library whose file, or the one of the type of an element
	 * of it, imports a class of Mockito's.
	 */
	boolean asks(JavaClass annotation) {
		if (annotation.name.startsWith(MOCKITO)) {
			return annotation.name.equals(MOCKITO + "Mock") || annotation.name.equals(MOCKITO + "Spy");
		}
		if (this.classes.imports(annotation, MOCKITO)) {
			return true;
		}
		for (JavaClass.Method element : annotation.methods) {
			JavaType type = element.returnType;
			while (type instanceof ArrayType array) {
				type = array.element();
			}
			if (type instanceof ClassType named && this.classes.imports(named.declaration(), MOCKITO)) {
				return true;
			}
		}
		return false;
	}

	private static final Pattern CLASS_LITERAL = Pattern.compile("([\\w.]+)\\s*\\.\\s*class\\b");

	/** Asks a mock of each type an annotation's elements name. */
	private void named(JavaClasses.Carried on, JavaClass declaration) {
		for (JavaSyntax.ElementPair pair : on.written().pairs()) {
			named(pair.value(), declaration);
		}
	}

	private void named(JavaSyntax.ElementValue value, JavaClass declaration) {
		switch (value) {
			case JavaSyntax.ElementText text -> {
				JavaClasses.Unit unit = this.classes.unit(declaration);
				Matcher literals = CLASS_LITERAL.matcher(unit.source().text().substring(text.from(), text.to()));
				while (literals.find()) {
					JavaClass type = this.classes.find(literals.group(1), declaration, unit, text.from());
					if (type != null) {
						ask(type);
					}
				}
			}
			case JavaSyntax.ElementArray array -> array.values().forEach(each -> named(each, declaration));
			case JavaSyntax.Annotation annotation ->
				annotation.pairs().forEach(pair -> named(pair.value(), declaration));
		}
	}

	/** Whether a class is a mock's. */
	boolean isMock(JavaClass declaration) {
		return this.written.containsValue(declaration);
	}

	/**
	 * The class an object's {@code getClass()} answers with: of an instance of a mock's
	 * class of a concrete class, the class the mock is of (measured: on a JDK with
	 * Mockito's inline maker it is that class, of a mock, a spy, one made by a
	 * constructor and one a construction made); any other object's own class.
	 */
	JavaClass reported(JavaClass declaration) {
		for (Map.Entry<JavaClass, JavaClass> each : this.written.entrySet()) {
			JavaClass mocked = each.getKey();
			if (each.getValue() == declaration && !mocked.isAbstract && !mocked.isInterface) {
				return mocked;
			}
		}
		return declaration;
	}

	/**
	 * Whether a constructor is the one of a mock's class that makes an instance and runs
	 * no constructor of the mocked type.
	 */
	boolean allocates(JavaClass.Method constructor) {
		return isMock(constructor.owner) && constructor.parameters.size() == 1
				&& constructor.parameters.get(0) instanceof ClassType named && named.declaration().name.equals(MOCKED);
	}

	/**
	 * Whether the program can hold a mock of a class or of one under it, whose fields no
	 * constructor set.
	 */
	boolean unset(JavaClass declaration) {
		for (JavaClass type : this.written.keySet()) {
			if (type == declaration || type.isSubclassOf(declaration)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a file is a mock's class's, whose text names any class or member whatever
	 * its access.
	 */
	boolean wrote(@Nullable String file) {
		return file != null && this.files.contains(file);
	}

	/**
	 * The class of a type's mocks, written the first time it is asked for, or why the
	 * type has none; {@code null} where a class it names is one nobody has.
	 * @param reflected the types reflection finds a method by in its class
	 * ({@code getDeclaredMethod}), or {@code null}: a method the library's class has and
	 * a JDK's does not stays the type's own
	 */
	@Nullable Made of(JavaClass type, JavaTypes types, Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		Optional<Made> known = this.made.get(type);
		if (known == null) {
			known = Optional.ofNullable(write(type, types, reflected));
			this.made.put(type, known);
		}
		return known.orElse(null);
	}

	private @Nullable Made write(JavaClass type, JavaTypes types,
			Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		if (type.absent != null) {
			return null;
		}
		if (!JavaProxies.nameable(type)) {
			return new Made(null, "a mock of the local class " + type.binaryName);
		}
		if (type.isEnum) {
			return new Made(null, "a mock of the enum " + type.binaryName);
		}
		if (type.isSealed && (type.isInterface || type.isAbstract)) {
			return new Made(null,
					"a mock of the sealed " + (type.isInterface ? "interface " : "abstract class ") + type.binaryName);
		}
		Map<String, Handed> methods = new LinkedHashMap<>();
		try {
			collect(type, methods, types, reflected);
		}
		catch (LispReadException | JavaClass.Absent ex) {
			return null;
		}
		for (Handed handed : methods.values()) {
			List<JavaType> all = new ArrayList<>(handed.parameters);
			all.addAll(handed.found);
			all.addAll(handed.returns);
			if (!all.stream().allMatch(JavaProxies::nameable)) {
				return null;
			}
		}
		// the library classes whose emitter instance methods a call of a mock's goes to a
		// class written beside them instead ({@link #instance})
		Map<JavaClass, List<Handed>> emitters = new LinkedHashMap<>();
		for (Handed handed : methods.values()) {
			JavaClass.Method first = handed.first;
			if (first.emitter != null && !first.owner.intrinsic) {
				emitters.computeIfAbsent(first.owner, key -> new ArrayList<>()).add(handed);
			}
		}
		Map<JavaClass.Method, NativeCall> natives = new HashMap<>();
		try {
			for (Map.Entry<JavaClass, List<Handed>> each : emitters.entrySet()) {
				Instance instance = this.instances.get(each.getKey()) instanceof Optional<Instance> known
						? known.orElse(null) : null;
				if (instance == null) {
					instance = writeInstance(each.getKey(), each.getValue());
					this.instances.put(each.getKey(), Optional.of(instance));
				}
				for (Handed handed : each.getValue()) {
					Integer index = instance.natives().get(handed.first);
					if (index != null) {
						natives.put(handed.first, new NativeCall(instance.declaration(), index));
					}
				}
			}
			String packageName = this.classes.packageOf(type);
			String binary = type.binaryName;
			String simple = (packageName == null ? binary : binary.substring(packageName.length() + 1))
					+ "$MockitoMock$0";
			String name = packageName == null ? simple : packageName + "." + simple;
			this.files.add(name.replace('.', '/') + ".java");
			this.classes.declareGenerated(name, simple, text(packageName, simple, type, methods, types, natives));
			JavaClass declaration = this.classes.qualified(name);
			if (declaration == null) {
				return null;
			}
			this.written.put(type, declaration);
			for (Handed handed : methods.values()) {
				this.classes.proxies.declaring.add(handed.first.owner);
			}
			this.classes.grown();
			return new Made(declaration, null);
		}
		catch (LispReadException | JavaClass.Absent ex) {
			return null;
		}
	}

	/**
	 * The method a call of an emitter instance method of a class goes to where a mock of
	 * the class, or of one under it, is made: the static method written beside the class
	 * ({@link #writeInstance}), which tests whether the object is a mock; {@code null}
	 * for any other method.
	 */
	JavaClass.@Nullable Method instance(JavaClass.Method method, JavaTypes types,
			Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		if (method.isStatic || method.emitter == null || method.owner.intrinsic) {
			return null;
		}
		Optional<Instance> known = this.instances.get(method.owner);
		if (known == null) {
			for (JavaClass type : List.copyOf(this.asked)) {
				if (type == method.owner || type.isSubclassOf(method.owner)) {
					of(type, types, reflected);
					known = this.instances.get(method.owner);
					if (known != null && known.isPresent()) {
						break;
					}
				}
			}
		}
		return known == null || known.isEmpty() ? null : known.get().handing().get(method);
	}

	/**
	 * Writes the class of a class's emitter instance methods ({@link #instance}): each
	 * method takes the object first and hands a call of a mock to its handler, the real
	 * method being the call that emits the native, which no {@code super} call does.
	 */
	private Instance writeInstance(JavaClass owner, List<Handed> methods) {
		String packageName = this.classes.packageOf(owner);
		String binary = owner.binaryName;
		String simple = (packageName == null ? binary : binary.substring(packageName.length() + 1))
				+ "$MockitoInstance$0";
		String name = packageName == null ? simple : packageName + "." + simple;
		this.files.add(name.replace('.', '/') + ".java");
		this.classes.declareGenerated(name, simple, instanceText(packageName, simple, owner, methods));
		JavaClass declaration = Objects.requireNonNull(this.classes.qualified(name));
		Map<String, JavaClass.Method> made = new HashMap<>();
		for (JavaClass.Method method : declaration.methods) {
			made.put(method.name, method);
		}
		Map<JavaClass.Method, JavaClass.Method> handing = new IdentityHashMap<>();
		Map<JavaClass.Method, Integer> natives = new IdentityHashMap<>();
		int index = 0;
		for (Handed handed : methods) {
			handing.put(handed.first, Objects.requireNonNull(made.get("$" + index)));
			natives.put(handed.first, index);
			index++;
		}
		this.classes.grown();
		return new Instance(declaration, handing, natives);
	}

	/**
	 * The source of what {@link #writeInstance} writes: a method of each emitter method
	 * taking the object first and its arguments, handing the call to the handler; the
	 * call site tests whether the object is a mock, the real call being emitted there,
	 * and the native of the handler's real method is the case of {@code $native}.
	 */
	private static String instanceText(@Nullable String packageName, String simple, JavaClass owner,
			List<Handed> methods) {
		Set<String> unpackaged = new LinkedHashSet<>();
		String of = JavaProxies.name(new ClassType(owner, List.of()), unpackaged);
		StringBuilder found = new StringBuilder();
		StringBuilder members = new StringBuilder();
		StringBuilder real = new StringBuilder();
		int index = 0;
		for (Handed handed : methods) {
			JavaClass.Method method = handed.first;
			JavaProxies.lookup(found, method.owner, method.name, handed.found, unpackaged);
			JavaType returns = handed.returns.get(0);
			String returned = JavaProxies.name(returns, unpackaged);
			StringBuilder taken = new StringBuilder();
			StringBuilder given = new StringBuilder();
			StringBuilder read = new StringBuilder();
			for (int i = 0; i < handed.parameters.size(); i++) {
				JavaType parameter = handed.parameters.get(i);
				String type = JavaProxies.name(parameter, unpackaged);
				taken.append(", ").append(type).append(" $p").append(i);
				given.append(i == 0 ? "" : ", ").append("$p").append(i);
				read.append("                    ")
					.append(type)
					.append(" $p")
					.append(i)
					.append(" = (")
					.append(parameter instanceof Primitive primitive ? JavaProxies.boxed(primitive) : type)
					.append(") $a[")
					.append(i)
					.append("];\n");
			}
			real.append("            case ")
				.append(index)
				.append(": {\n")
				.append(read)
				.append("                ")
				.append(returns == Primitive.VOID ? "" : "return ")
				.append("$self.")
				.append(method.name)
				.append('(')
				.append(given)
				.append(");\n")
				.append(returns == Primitive.VOID ? "                return null;\n" : "")
				.append("            }\n");
			members.append("    public static ")
				.append(returned)
				.append(" $")
				.append(index)
				.append('(')
				.append(of)
				.append(" $self")
				.append(taken)
				.append(") throws java.lang.Throwable {\n")
				.append("        java.lang.Object[] $a = new java.lang.Object[] { ")
				.append(given)
				.append(" };\n        ")
				.append(returns == Primitive.VOID ? "" : "java.lang.Object $r = ")
				.append("rontolisp.internal.Mocking.handedReal($self, $M[")
				.append(index)
				.append("], () -> $native(")
				.append(index)
				.append(", $self, $a), $a);\n")
				.append(answered(returns, unpackaged))
				.append("    }\n");
			index++;
		}
		StringBuilder text = new StringBuilder();
		if (packageName != null) {
			text.append("package ").append(packageName).append(";\n");
			unpackaged.forEach(each -> text.append("import ").append(each).append(";\n"));
		}
		return text.append("public final class ")
			.append(simple)
			.append(" {\n    private static final ")
			.append(METHOD)
			.append("[] $M = $members();\n    private static ")
			.append(METHOD)
			.append("[] $members() {\n        try {\n            return new ")
			.append(METHOD)
			.append("[] {\n")
			.append(found)
			.append("\n            };\n        }\n        catch (java.lang.NoSuchMethodException missing) {\n")
			.append("            throw new java.lang.IllegalStateException(missing);\n        }\n    }\n")
			.append(members)
			.append("    public static java.lang.Object $native(int $m, ")
			.append(of)
			.append(" $self, java.lang.Object[] $a) throws java.lang.Throwable {\n        switch ($m) {\n")
			.append(real)
			.append("        }\n        throw new java.lang.IllegalStateException();\n    }\n}\n")
			.toString();
	}

	/**
	 * What a mock of a type's static methods is told by, written the first time it is
	 * asked for: {@code null} for a type whose static methods ask for none -- a local
	 * class, which no source names, a class whose values are Lisp values, and
	 * {@code Thread}, which what tells the mock asks. A static method the compiler
	 * answers in its place is one no body of asks: a call of it is one of what hands it.
	 * @param reflected as of {@link #of}
	 */
	@Nullable Bound statics(JavaClass type, JavaTypes types, Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		return bound(type, false, this.boundStatics, types, reflected);
	}

	/**
	 * What a mock of the construction of a type's objects is told by, as
	 * {@link #statics}: {@code null} for a type no mock is of, for an inner class
	 * extending an inner one, and for an enum.
	 */
	@Nullable Bound constructions(JavaClass type, JavaTypes types,
			Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		return bound(type, true, this.boundConstructions, types, reflected);
	}

	private @Nullable Bound bound(JavaClass type, boolean construction, Map<JavaClass, Optional<Bound>> written,
			JavaTypes types, Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		Optional<Bound> known = written.get(type);
		if (known == null) {
			known = Optional.ofNullable(bind(type, construction, types, reflected));
			written.put(type, known);
		}
		return known.orElse(null);
	}

	private @Nullable Bound bind(JavaClass type, boolean construction, JavaTypes types,
			Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		if (type.absent != null || type.intrinsic || !JavaProxies.nameable(type) || type.name.equals("java.lang.Thread")
				|| (construction && (type.isEnum || type.superOuterGiven))) {
			return null;
		}
		Made mock = construction ? of(type, types, reflected) : null;
		if (construction && (mock == null || mock.declaration() == null)) {
			return null;
		}
		Map<JavaClass.Method, Handed> methods = new LinkedHashMap<>();
		for (JavaClass.Method method : type.methods) {
			if (method.owner != type || method.isConstructor() != construction
					|| (!construction && (!method.isStatic || method.isPrivate))) {
				continue;
			}
			List<JavaType> parameters = new ArrayList<>();
			JavaProxies.key(method, Map.of(), types, parameters);
			List<JavaType> found = reflected.apply(method);
			if (found == null || (!construction && method.emitter == null && method.declaration == null)) {
				// a member the library's class has and a JDK's does not, and a method of
				// an
				// enum a compiler writes
				continue;
			}
			if (construction && type.hasOuterInstance()) {
				// an inner class's constructor takes the instance around it first, which
				// the type's maker is given first too
				JavaType outer = types.erased(new ClassType(Objects.requireNonNull(type.outer), List.of()));
				parameters.add(0, outer);
				List<JavaType> enclosing = new ArrayList<>();
				enclosing.add(outer);
				enclosing.addAll(found);
				found = enclosing;
			}
			if ((construction && method.emitter != null)
					|| !Stream.concat(parameters.stream(), found.stream()).allMatch(JavaProxies::nameable)) {
				return null;
			}
			Handed handed = new Handed(method, found, parameters);
			handed.returns.add(types.erased(method.returnType));
			methods.put(method, handed);
		}
		String packageName = this.classes.packageOf(type);
		String binary = type.binaryName;
		String simple = (packageName == null ? binary : binary.substring(packageName.length() + 1))
				+ (construction ? "$MockitoConstruction$0" : "$MockitoStatic$0");
		String name = packageName == null ? simple : packageName + "." + simple;
		this.files.add(name.replace('.', '/') + ".java");
		this.classes.declareGenerated(name, simple,
				bindingText(packageName, simple, type, construction, methods.values()));
		JavaClass declaration = Objects.requireNonNull(this.classes.qualified(name));
		Map<String, JavaClass.Method> made = new HashMap<>();
		for (JavaClass.Method method : declaration.methods) {
			made.put(method.name, method);
		}
		Map<JavaClass.Method, JavaClass.Method> handing = new IdentityHashMap<>();
		int index = 0;
		for (JavaClass.Method method : methods.keySet()) {
			handing.put(method, Objects.requireNonNull(made.get("$" + index++)));
		}
		this.classes.grown();
		return new Bound(Objects.requireNonNull(made.get("$told")), handing);
	}

	/**
	 * The source of what {@link #statics} or {@link #constructions} tells: a method
	 * {@code $told()}, and for each method or constructor one of a number, which takes
	 * what it does and hands the mock's handler its {@code Method}, or the
	 * {@code Constructor}, and that.
	 */
	private static String bindingText(@Nullable String packageName, String simple, JavaClass type, boolean construction,
			Iterable<Handed> methods) {
		Set<String> unpackaged = new LinkedHashSet<>();
		String of = JavaProxies.name(new ClassType(type, List.of()), unpackaged);
		StringBuilder found = new StringBuilder();
		StringBuilder members = new StringBuilder();
		StringBuilder real = new StringBuilder();
		int index = 0;
		for (Handed handed : methods) {
			JavaType returns = construction ? new ClassType(type, List.of()) : handed.returns.get(0);
			StringBuilder taken = new StringBuilder();
			StringBuilder given = new StringBuilder();
			StringBuilder read = new StringBuilder();
			for (int i = 0; i < handed.parameters.size(); i++) {
				String parameter = JavaProxies.name(handed.parameters.get(i), unpackaged);
				String comma = i == 0 ? "" : ", ";
				taken.append(comma).append(parameter).append(" $p").append(i);
				given.append(comma).append("$p").append(i);
				read.append("                    ")
					.append(parameter)
					.append(" $p")
					.append(i)
					.append(" = (")
					.append(handed.parameters.get(i) instanceof Primitive primitive ? JavaProxies.boxed(primitive)
							: parameter)
					.append(") $a[")
					.append(i)
					.append("];\n");
			}
			if (construction) {
				found.append(found.isEmpty() ? "                " : ",\n                ")
					.append(of)
					.append(".class.getDeclaredConstructor(");
				for (int i = 0; i < handed.found.size(); i++) {
					found.append(i == 0 ? "" : ", ")
						.append(JavaProxies.name(handed.found.get(i), unpackaged))
						.append(".class");
				}
				found.append(')');
			}
			else {
				JavaProxies.lookup(found, type, handed.first.name, handed.found, unpackaged);
				real.append("                case ")
					.append(index)
					.append(": {\n")
					.append(read)
					.append("                    ")
					.append(handed.first.emitter != null ? ""
							: MOCKING + ".pass(" + of + ".class);\n                    ")
					.append(returns == Primitive.VOID ? "" : "return ")
					.append(of)
					.append('.')
					.append(handed.first.name)
					.append('(')
					.append(given)
					.append(");\n")
					.append(returns == Primitive.VOID ? "                    return null;\n" : "")
					.append("                }\n");
			}
			members.append("    static ")
				.append(JavaProxies.name(returns, unpackaged))
				.append(" $")
				.append(index)
				.append('(')
				.append(taken)
				.append(") {\n        ")
				.append(handed.first.emitter == null ? ""
						: "if (!$told()) {\n            " + (returns == Primitive.VOID ? "" : "return ") + of + '.'
								+ handed.first.name + '(' + given + ");\n"
								+ (returns == Primitive.VOID ? "            return;\n" : "") + "        }\n        ")
				.append("java.lang.Object[] $a = new java.lang.Object[] { ")
				.append(given)
				.append(" };\n        ")
				.append(returns == Primitive.VOID ? "" : "java.lang.Object $r = ")
				.append(MOCKING)
				.append(construction ? ".constructed(" : ".handed(")
				.append(of)
				.append(".class, $M[")
				.append(index)
				.append(construction ? "], $a);\n" : "], () -> $real(" + index + ", $a), $a);\n")
				.append(answered(returns, unpackaged))
				.append("    }\n");
			index++;
		}
		StringBuilder text = new StringBuilder();
		if (packageName != null) {
			text.append("package ").append(packageName).append(";\n");
			unpackaged.forEach(each -> text.append("import ").append(each).append(";\n"));
		}
		String member = construction ? "java.lang.reflect.Constructor<?>" : METHOD;
		return text.append("final class ")
			.append(simple)
			.append(" {\n    private static final ")
			.append(member)
			.append("[] $M = $members();\n    private static ")
			.append(member)
			.append("[] $members() {\n        try {\n            return new ")
			.append(member)
			.append("[] {\n")
			.append(found)
			.append("\n            };\n        }\n        catch (java.lang.NoSuchMethodException missing) {\n")
			.append("            throw new java.lang.IllegalStateException(missing);\n        }\n    }\n")
			.append("    static boolean $told() {\n        return ")
			.append(MOCKING)
			.append(construction ? ".making(" : ".told(")
			.append(of)
			.append(".class);\n    }\n")
			.append(members)
			.append(construction ? ""
					: "    private static java.lang.Object $real(int $m, java.lang.Object[] $a)"
							+ " throws java.lang.Throwable {\n            switch ($m) {\n" + real
							+ "            }\n        throw new java.lang.IllegalStateException();\n    }\n")
			.append("}\n")
			.toString();
	}

	/**
	 * Whether a class is what the static methods or the construction of a type are told
	 * by.
	 */
	boolean binds(JavaClass declaration) {
		return declaration.source != null && wrote(declaration.source.file()) && !isMock(declaration);
	}

	/** Answers {@code $r} as a type: a primitive one's zero for {@code null}. */
	private static String answered(JavaType returns, Set<String> unpackaged) {
		if (returns == Primitive.VOID) {
			return "";
		}
		if (returns instanceof Primitive primitive) {
			return "        return $r == null ? " + (primitive == Primitive.BOOLEAN ? "false" : "(" + primitive + ") 0")
					+ " : (" + JavaProxies.boxed(primitive) + ") $r;\n";
		}
		return "        return (" + JavaProxies.name(returns, unpackaged) + ") $r;\n";
	}

	/**
	 * The methods a mock of a type hands its handler: every one of the type's, of the
	 * classes above it and of the interfaces of each that a call can find on an object of
	 * a class under the type, one a signature -- the name and what the method takes as
	 * the mocked type has it, erased: what a class under the type would declare --, the
	 * most specific one's {@code Method} told.
	 */
	private void collect(JavaClass type, Map<String, Handed> into, JavaTypes types,
			Function<JavaClass.Method, @Nullable List<JavaType>> reflected) {
		List<JavaClass> above = new ArrayList<>();
		for (JavaClass each = type; each != null; each = each.superclass) {
			above.add(each);
		}
		for (JavaClass each : List.copyOf(above)) {
			for (JavaClass listed : each.interfaces) {
				closure(listed, above);
			}
		}
		for (JavaClass each : above) {
			ClassType view = types.asSuper(type.self(), each);
			Map<TypeParameter, JavaType> bindings = view == null ? Map.of() : types.bindings(view);
			for (JavaClass.Method method : each.methods) {
				if (method.isStatic || method.isPrivate || method.isConstructor()) {
					continue;
				}
				List<JavaType> parameters = new ArrayList<>();
				String key = JavaProxies.key(method, bindings, types, parameters);
				if (key.equals(EQUALS) || key.equals(HASH_CODE) || key.equals("finalize()")) {
					continue;
				}
				List<JavaType> found = reflected.apply(method);
				if (found == null) {
					continue;
				}
				Handed handed = into.computeIfAbsent(key, signed -> new Handed(method, found, List.copyOf(parameters)));
				handed.returns.add(types.erased(JavaTypes.substitute(method.returnType, bindings)));
			}
		}
	}

	/** An interface and those above it, each once, one before those it extends. */
	private static void closure(JavaClass type, List<JavaClass> into) {
		if (into.contains(type.present())) {
			return;
		}
		into.add(type);
		for (JavaClass above : type.interfaces) {
			closure(above, into);
		}
	}

	/**
	 * The constructors a mock can be made by, each handing what it is given to the one of
	 * the mocked type with its parameters, to an inner class's behind the instance around
	 * it.
	 */
	private static String constructors(String simple, JavaClass type, JavaTypes types, Set<String> unpackaged) {
		StringBuilder text = new StringBuilder();
		boolean declared = false;
		for (JavaClass.Method constructor : type.isInterface ? List.<JavaClass.Method>of() : type.methods) {
			if (!constructor.isConstructor()) {
				continue;
			}
			declared = true;
			List<JavaType> parameters = new ArrayList<>();
			for (JavaType parameter : constructor.parameters.subList(constructor.hidden,
					constructor.parameters.size())) {
				parameters.add(types.erased(parameter));
			}
			if (!parameters.stream().allMatch(JavaProxies::nameable)) {
				continue;
			}
			StringBuilder taken = new StringBuilder();
			StringBuilder given = new StringBuilder();
			if (type.hasOuterInstance()) {
				taken.append(JavaProxies.name(new ClassType(Objects.requireNonNull(type.outer), List.of()), unpackaged))
					.append(" $o");
			}
			for (int i = 0; i < parameters.size(); i++) {
				taken.append(taken.isEmpty() ? "" : ", ")
					.append(JavaProxies.name(parameters.get(i), unpackaged))
					.append(" $p")
					.append(i);
				given.append(i == 0 ? "$p" : ", $p").append(i);
			}
			constructor(text, simple, taken.toString(),
					(type.hasOuterInstance() ? "$o.super(" : "super(") + given + ");");
		}
		if (!declared) {
			constructor(text, simple, "", "");
		}
		return text.toString();
	}

	private static void constructor(StringBuilder text, String simple, String taken, String body) {
		text.append("    ")
			.append(simple)
			.append('(')
			.append(taken)
			.append(") throws java.lang.Throwable {\n        ")
			.append(body)
			.append("\n    }\n");
	}

	/**
	 * The source of a mock's class. It names every class in full, so each parameter and
	 * local of it is of a name no package has: a variable obscures one (JLS 6.4.2).
	 */
	private String text(@Nullable String packageName, String simple, JavaClass type, Map<String, Handed> methods,
			JavaTypes types, Map<JavaClass.Method, NativeCall> natives) {
		// a class of no package is named from another one by an import alone
		Set<String> unpackaged = new LinkedHashSet<>();
		String mocked = JavaProxies.name(new ClassType(type, List.of()), unpackaged);
		String object = "java.lang.Object";
		StringBuilder found = new StringBuilder();
		StringBuilder members = new StringBuilder();
		StringBuilder real = new StringBuilder();
		int index = 0;
		for (Handed handed : methods.values()) {
			JavaClass.Method first = handed.first;
			JavaProxies.lookup(found, first.owner, first.name, handed.found, unpackaged);
			Object fits = JavaProxies.returned(handed.returns, types);
			JavaType returns = fits instanceof JavaType one ? one : handed.returns.get(0);
			String returned = JavaProxies.name(returns, unpackaged);
			members.append("    public ").append(returned).append(' ').append(first.name).append('(');
			StringBuilder given = new StringBuilder();
			StringBuilder taken = new StringBuilder();
			for (int i = 0; i < handed.parameters.size(); i++) {
				JavaType parameter = handed.parameters.get(i);
				boolean rest = first.varargs && i == handed.parameters.size() - 1 && parameter instanceof ArrayType;
				members.append(i == 0 ? "" : ", ")
					.append(rest ? JavaProxies.name(((ArrayType) parameter).element(), unpackaged) + "..."
							: JavaProxies.name(parameter, unpackaged))
					.append(" $p")
					.append(i);
				given.append(i == 0 ? "$p" : ", $p").append(i);
				taken.append(i == 0 ? "" : ", ")
					.append('(')
					.append(parameter instanceof Primitive primitive ? JavaProxies.boxed(primitive)
							: JavaProxies.name(parameter, unpackaged))
					.append(") $a[")
					.append(i)
					.append(']');
			}
			String call = MOCKING + ".handed(this, " + index + ", $M[" + index + "], new java.lang.Object[] { " + given
					+ " })";
			members.append(") {\n");
			if (returns == Primitive.VOID) {
				members.append("        ").append(call).append(";\n");
			}
			else if (returns instanceof Primitive primitive) {
				members.append("        java.lang.Object $r = ")
					.append(call)
					.append(";\n        return $r == null ? ")
					.append(primitive == Primitive.BOOLEAN ? "false" : "(" + primitive + ") 0")
					.append(" : (")
					.append(JavaProxies.boxed(primitive))
					.append(") $r;\n");
			}
			else {
				members.append("        return ")
					.append(returned.equals(object) ? "" : "(" + returned + ") ")
					.append(call)
					.append(";\n");
			}
			members.append("    }\n");
			NativeCall realCall = natives.get(first);
			if (realCall != null) {
				String nativeCall = realCall.declaration().name + ".$native(" + realCall.index() + ", this, $a)";
				real.append("            case ").append(index).append(":\n");
				real.append(returns == Primitive.VOID
						? "                " + nativeCall + ";\n                return null;\n"
						: "                return " + nativeCall + ";\n");
			}
			else if (!first.isAbstract) {
				String through = (type.isInterface ? mocked + ".super." : "super.") + first.name + "(" + taken + ")";
				real.append("            case ").append(index).append(":\n");
				real.append(
						returns == Primitive.VOID ? "                " + through + ";\n                return null;\n"
								: "                return " + through + ";\n");
			}
			index++;
		}
		if (!methods.containsKey(TO_STRING)) {
			found.append(found.isEmpty() ? "                " : ",\n                ")
				.append(object)
				.append(".class.getDeclaredMethod(\"toString\")");
			members.append("    public java.lang.String toString() {\n        return (java.lang.String) ")
				.append(MOCKING)
				.append(".handed(this, ")
				.append(index)
				.append(", $M[")
				.append(index)
				.append("], new java.lang.Object[0]);\n    }\n");
			real.append("            case ").append(index).append(":\n                return super.toString();\n");
		}
		String constructors = constructors(simple, type, types, unpackaged);
		StringBuilder text = new StringBuilder();
		if (packageName != null) {
			text.append("package ").append(packageName).append(";\n");
			for (String each : unpackaged) {
				text.append("import ").append(each).append(";\n");
			}
		}
		return text.append("class ")
			.append(simple)
			.append(type.isInterface ? " implements " : " extends ")
			.append(mocked)
			.append(type.isInterface ? ", " : " implements ")
			.append(MOCKED)
			.append(" {\n    private static final ")
			.append(METHOD)
			.append("[] $M = $methods();\n    private static ")
			.append(METHOD)
			.append("[] $methods() {\n        try {\n            return new ")
			.append(METHOD)
			.append("[] {\n")
			.append(found)
			.append("\n            };\n        }\n        catch (java.lang.NoSuchMethodException missing) {\n")
			.append("            throw new java.lang.IllegalStateException(missing);\n        }\n    }\n")
			.append("    private ")
			.append(MOCKING)
			.append(" $mocking;\n    ")
			.append(simple)
			.append("(")
			.append(MOCKED)
			.append(" $none) {\n    }\n")
			.append(constructors)
			.append("    public ")
			.append(MOCKING)
			.append(" $mocking() {\n        return $mocking;\n    }\n    public void $mocking(")
			.append(MOCKING)
			.append(" $m) {\n        $mocking = $m;\n    }\n")
			.append("    public boolean equals(java.lang.Object $o) {\n        return this == $o;\n    }\n")
			.append("    public int hashCode() {\n        return java.lang.System.identityHashCode(this);\n    }\n")
			.append(members)
			.append("    public java.lang.Object $real(int $m, java.lang.Object[] $a) throws java.lang.Throwable {\n")
			.append("        switch ($m) {\n")
			.append(real)
			.append("        }\n        throw ")
			.append(MOCKING)
			.append(".unreal();\n    }\n}\n")
			.toString();
	}

}
