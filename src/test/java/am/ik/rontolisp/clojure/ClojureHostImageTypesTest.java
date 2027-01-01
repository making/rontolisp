package am.ik.rontolisp.clojure;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import am.ik.rontolisp.compiler.JavaImplementation;
import am.ik.rontolisp.runtime.RontoJavaValue;
import org.junit.jupiter.api.Test;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The JDK classes a native image without a JDK's class files lowers a Clojure host form
 * from ({@code .kb/clojure-frontend.md}, "Host classes"): every one the front end names
 * in its own code -- the {@code ClojureThrowables.PARENTS} throwables,
 * {@code ClojureInteropLowering.HOSTLESS_RECEIVERS},
 * {@code ClojureInteropLowering.HOST_STATIC_CLASSES} (whose invoked members are
 * registered too, so macro-time evaluation runs them),
 * {@code ClojureValueMethodLowering}'s host kinds, {@code ClojureTimeValueLowering}'s
 * kinds, the decimal's {@code BigDecimal}, {@code ClojureClassBases.STREAM_SUPERS},
 * {@code ClojureIoLowering}'s API types, {@code Object} and {@code Throwable}, the
 * members a future's runtime reaches ({@code ClojureFutureLowering.HOST_MEMBERS}) -- is
 * registered as a type in {@code reachability-metadata.json}, so the image answers every
 * member query of it as a JVM does. A class a program names outside them stays partial
 * without a JDK.
 * <p>
 * Each entry registers its public constructors and fields too, and the types a program
 * makes or calls ({@code HOST_CALLABLE_CLASSES}) their public methods: a program builds a
 * host class and calls it through the bridge's reflection, which answered no constructor
 * of a type registered without them ({@code java.util.HashMap}), refused one it answered
 * ({@code java.util.GregorianCalendar}), and refused the call of a member it resolved
 * ({@code Integer.parseInt}, {@code HashMap.put}, measured 2026-11-28). The interfaces
 * those methods answer an object by ({@code HOST_VIEW_INTERFACES}) register theirs, the
 * object's own class being one the image holds no member of.
 * <p>
 * The one proxy registered is the object a function is where Java expects a
 * {@code Runnable}, a {@code Callable} or a {@code Comparator}: an image defines no proxy
 * class while it runs, and a future's {@code FutureTask} takes its body as one.
 */
class ClojureHostImageTypesTest {

	private static final Path NATIVE_IMAGE = Path.of("src", "main", "resources", "META-INF", "native-image",
			"am.ik.rontolisp");

	/**
	 * The binary reads both; {@code java.lang.Thread}'s file is apart because the
	 * playground's Web Image build excludes it (svm-wasm has no thread parker).
	 */
	private static final List<Path> METADATA = List.of(
			NATIVE_IMAGE.resolve(Path.of("rontolisp", "reachability-metadata.json")),
			NATIVE_IMAGE.resolve(Path.of("rontolisp-thread", "reachability-metadata.json")));

	@Test
	void theImageRegistersEveryJdkClassTheFrontendNames() throws Exception {
		List<JsonNode> entries = new ArrayList<>();
		List<List<String>> proxies = new ArrayList<>();
		for (Path file : METADATA) {
			JsonNode reflection = JsonMapper.builder()
				.build()
				.readTree(Files.readString(file, StandardCharsets.UTF_8))
				.path("reflection");
			assertThat(reflection.isMissingNode()).as("reflection in %s", file).isFalse();
			List<String> types = new ArrayList<>();
			for (JsonNode entry : reflection) {
				JsonNode proxy = entry.path("type").path("proxy");
				if (!proxy.isMissingNode()) {
					List<String> interfaces = new ArrayList<>();
					proxy.forEach(name -> interfaces.add(name.asString()));
					proxies.add(interfaces);
					continue;
				}
				entries.add(entry);
				types.add(entry.path("type").asString(""));
			}
			assertThat(types).as("reflection types in %s", file).isSorted();
		}
		List<String> registered = new ArrayList<>();
		List<String> callable = new ArrayList<>();
		for (JsonNode entry : entries) {
			String type = entry.path("type").asString(null);
			assertThat(type).as("type of %s", entry).isNotNull();
			registered.add(type);
			assertThat(entry.path("allPublicConstructors").asBoolean(false))
				.as("constructors of %s: the bridge constructs a host class reflectively", entry)
				.isTrue();
			assertThat(entry.path("allPublicFields").asBoolean(false)).as("fields of %s", entry).isTrue();
			if (entry.path("allPublicMethods").asBoolean(false)) {
				callable.add(type);
			}
			List<String> members = ClojureInteropLowering.HOST_STATIC_CLASSES.getOrDefault(type,
					ClojureFutureLowering.HOST_MEMBERS.get(type));
			if (members == null || members.isEmpty()) {
				assertThat(entry.path("methods").isMissingNode()).as("methods of %s", entry).isTrue();
			}
			else {
				List<String> methods = new ArrayList<>();
				for (JsonNode method : entry.path("methods")) {
					methods.add(method.path("name").asString(null));
				}
				assertThat(methods).as("methods of %s", entry).containsExactlyElementsOf(members);
			}
		}
		List<String> called = new ArrayList<>(ClojureInteropLowering.HOST_CALLABLE_CLASSES);
		called.addAll(ClojureInteropLowering.HOST_VIEW_INTERFACES);
		assertThat(callable).as("the types registered with their members, in %s", METADATA)
			.containsExactlyInAnyOrderElementsOf(called);
		assertThat(ClojureInteropLowering.HOST_VIEW_INTERFACES)
			.as("the java.util interfaces a method of a callable class answers an object by")
			.containsExactlyElementsOf(answeredInterfaces());
		assertThat(registered).as("reflection types in %s", METADATA)
			.containsExactlyInAnyOrderElementsOf(expectedHostTypes())
			.doesNotHaveDuplicates();
		for (String type : registered) {
			assertThat(jdkClass(type)).as(type).isNotNull();
		}
		List<String> functionObject = new ArrayList<>(JavaImplementation.FUNCTION_INTERFACES);
		functionObject.add(RontoJavaValue.class.getName());
		assertThat(proxies).as("the proxies in %s: the object a function is, in its interfaces' order", METADATA)
			.containsExactly(functionObject);
	}

	/**
	 * The JDK classes the front end's lowering decisions read, on every target: the
	 * {@code PARENTS} throwables and their parents, the hostless receivers, the host
	 * statics macro-time evaluation invokes, the value methods' host kinds, the time
	 * values' kinds, the stream classes a value's {@code class} and its supers answer,
	 * the io values' API types, {@code Object} and {@code Throwable}, and the types a
	 * program makes or calls ({@code HOST_CALLABLE_CLASSES}) with the interfaces they
	 * answer objects by ({@code HOST_VIEW_INTERFACES}). The {@code clojure.lang}
	 * throwables of {@code PARENTS} are no JDK classes, so they stay out: the image holds
	 * none of them.
	 * @return the binary names, in name order
	 */
	private static List<String> expectedHostTypes() {
		TreeSet<String> expected = new TreeSet<>();
		for (Map.Entry<String, String> row : ClojureThrowables.PARENTS.entrySet()) {
			expected.add(row.getKey());
			expected.add(row.getValue());
		}
		expected.addAll(ClojureInteropLowering.HOSTLESS_RECEIVERS);
		expected.addAll(ClojureInteropLowering.HOST_STATIC_CLASSES.keySet());
		expected.addAll(ClojureInteropLowering.HOST_CALLABLE_CLASSES);
		expected.addAll(ClojureInteropLowering.HOST_VIEW_INTERFACES);
		expected.addAll(ClojureFutureLowering.HOST_MEMBERS.keySet());
		expected.addAll(ClojureValueMethodLowering.hostKindTypes());
		expected.addAll(ClojureTimeValueLowering.kindHosts());
		expected.add(ClojureDecimalLowering.HOST);
		expected.addAll(ClojureClassBases.STREAM_SUPERS.keySet());
		expected.addAll(ClojureClassBases.STREAM_SUPERS.values());
		expected.addAll(ClojureIoLowering.hostApiTypes());
		expected.add("java.lang.Object");
		expected.add(ClojureThrowables.THROWABLE);
		expected.removeIf(name -> !name.startsWith("java."));
		return List.copyOf(expected);
	}

	/** The list's own rule: {@code java.util}'s, but for the spliterators. */
	private static List<String> answeredInterfaces() {
		TreeSet<String> answered = new TreeSet<>();
		for (String type : ClojureInteropLowering.HOST_CALLABLE_CLASSES) {
			for (Method method : java.util.Objects.requireNonNull(jdkClass(type)).getMethods()) {
				Class<?> result = method.getReturnType();
				if (result.isInterface() && result.getPackageName().equals("java.util")
						&& !result.getName().startsWith("java.util.Spliterator")) {
					answered.add(result.getName());
				}
			}
		}
		return List.copyOf(answered);
	}

	private static @Nullable Class<?> jdkClass(String name) {
		try {
			return Class.forName(name, false, ClojureHostImageTypesTest.class.getClassLoader());
		}
		catch (ClassNotFoundException | LinkageError ex) {
			return null;
		}
	}

}
