import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

// What the JDK answers for the members the Spring program's path runs.
public class Path1 {

	@Retention(RetentionPolicy.RUNTIME)
	@interface Marked {

		String value() default "v";

		int count();

		String[] names() default {};

		Class<?> type() default Object.class;

	}

	interface Plain {

		int size();

	}

	enum Kind {

		ONE

	}

	record Pair(int a) {
	}

	static class Outer {

		class Inner {
		}

		static class Nested {
		}

		interface Face {
		}

		enum Mode {

			A

		}

		record Rec() {
		}

		Object local() {
			class Local {
			}
			return new Local();
		}

		Object anonymous() {
			return new Object() {
			};
		}

	}

	static String tried(Supplier<Object> made) {
		try {
			return String.valueOf(made.get());
		}
		catch (RuntimeException e) {
			return e.getClass().getName() + ": " + e.getMessage();
		}
	}

	public static void main(String[] args) throws Exception {
		// Class.isAnnotation and the modifiers' annotation bit
		for (Class<?> c : new Class<?>[] { Marked.class, Retention.class, Plain.class, Kind.class, Pair.class,
				Path1.class, Object.class, int.class, int[].class, Marked[].class, Override.class }) {
			System.out.println("isAnnotation " + c.getName() + " " + c.isAnnotation() + " "
					+ ((c.getModifiers() & 0x2000) != 0));
		}
		// Method.getDefaultValue
		for (String name : new String[] { "value", "count", "names", "type" }) {
			Object value = Marked.class.getDeclaredMethod(name).getDefaultValue();
			System.out.println("default " + name + " " + (value instanceof Object[] array ? Arrays.toString(array)
					: value instanceof String[] strings ? Arrays.toString(strings) : value)
					+ (value == null ? "" : " " + value.getClass().getName()));
		}
		Object names = Marked.class.getDeclaredMethod("names").getDefaultValue();
		Object again = Marked.class.getDeclaredMethod("names").getDefaultValue();
		System.out.println("default names same " + (names == again) + " " + ((String[]) names).length);
		System.out.println("default of a plain method " + Plain.class.getDeclaredMethod("size").getDefaultValue() + " "
				+ Object.class.getDeclaredMethod("hashCode").getDefaultValue() + " "
				+ Retention.class.getDeclaredMethod("value").getDefaultValue());
		// Class.getEnclosingClass, getDeclaringClass, isMemberClass, getDeclaredClasses
		Object local = new Outer().local();
		Object anonymous = new Outer().anonymous();
		for (Class<?> c : new Class<?>[] { Outer.class, Outer.Inner.class, Outer.Nested.class, Outer.Face.class,
				Outer.Mode.class, Outer.Rec.class, local.getClass(), anonymous.getClass(), Path1.class, int.class,
				Outer[].class, Thread.State.class, Object.class }) {
			System.out.println("enclosing " + c.getName() + " " + c.getEnclosingClass() + " " + c.getDeclaringClass()
					+ " " + c.isMemberClass() + " " + c.isLocalClass() + " " + c.isAnonymousClass());
		}
		for (Class<?> c : new Class<?>[] { Outer.class, Path1.class, Outer.Inner.class, int.class, Outer[].class,
				Thread.class, Object.class }) {
			System.out.println("declared classes " + c.getName() + " " + Arrays.toString(c.getDeclaredClasses()));
		}
		Class<?>[] first = Outer.class.getDeclaredClasses();
		System.out.println("declared classes fresh " + (first != Outer.class.getDeclaredClasses()));
		// Proxy.isProxyClass and getInvocationHandler of what is no proxy
		System.out.println("proxy " + Proxy.isProxyClass(Object.class) + " " + Proxy.isProxyClass(Path1.class) + " "
				+ Proxy.isProxyClass(Plain.class) + " " + tried(() -> Proxy.isProxyClass(null)));
		System.out.println("handler " + tried(() -> Proxy.getInvocationHandler("text")) + " | "
				+ tried(() -> Proxy.getInvocationHandler(null)));
		Marked marked = Holder.class.getAnnotation(Marked.class);
		System.out.println("annotation's class is a proxy class " + Proxy.isProxyClass(marked.getClass()));
		// new HashSet(int, float)
		Set<String> set = new HashSet<>(16, 0.75f);
		set.add("b");
		set.add("a");
		System.out.println("set " + new TreeSet<>(set) + " " + set.size());
		System.out.println("set refusals " + tried(() -> new HashSet<String>(-1, 0.75f)) + " | "
				+ tried(() -> new HashSet<String>(1, 0f)) + " | " + tried(() -> new HashSet<String>(1, -1f)) + " | "
				+ tried(() -> new HashSet<String>(1, Float.NaN)) + " | " + tried(() -> new HashSet<String>(0, 1f))
				+ " | " + tried(() -> new HashSet<String>(1, Float.POSITIVE_INFINITY)));
		// System.getProperties
		Properties properties = System.getProperties();
		System.out.println("properties same " + (properties == System.getProperties()) + " "
				+ properties.getClass().getName() + " " + properties.getProperty("line.separator").length() + " "
				+ properties.getProperty("file.separator") + " " + properties.getProperty("path.separator") + " "
				+ properties.getProperty("file.encoding"));
		properties.setProperty("probe.key", "set");
		System.out.println("properties written " + System.getProperty("probe.key"));
		// ModuleFinder.ofSystem
		Set<ModuleReference> modules = ModuleFinder.ofSystem().findAll();
		System.out.println("system modules " + (modules.size() > 1) + " "
				+ modules.stream().anyMatch(module -> module.descriptor().name().equals("java.base")) + " "
				+ (ModuleFinder.ofSystem() == ModuleFinder.ofSystem()) + " " + (modules == ModuleFinder.ofSystem().findAll()));
		System.out.println("find " + ModuleFinder.ofSystem().find("java.base").isPresent() + " "
				+ ModuleFinder.ofSystem().find("no.such").isPresent());
	}

	@Marked(count = 1)
	static class Holder {
	}

}
