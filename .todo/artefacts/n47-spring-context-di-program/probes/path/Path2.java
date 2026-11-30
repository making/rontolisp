import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

// Path1's members as the subset answers them too, the lines JDK 25 and the subset print
// alike: what Path1 shows the subset answers otherwise is left out (Path2.md).
public class Path2 {

	@Retention(RetentionPolicy.RUNTIME)
	@interface Marked {

		String value() default "v";

		int count();

		String[] names() default {};

		Class<?> type() default Object.class;

		char letter() default 'x';

		long big() default 1L << 40;

		RetentionPolicy policy() default RetentionPolicy.CLASS;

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
		for (Class<?> c : new Class<?>[] { Marked.class, Retention.class, Plain.class, Kind.class, Pair.class,
				Path2.class, Object.class, int.class, int[].class, Marked[].class }) {
			System.out.println("isAnnotation " + c.getName() + " " + c.isAnnotation());
		}
		for (String name : new String[] { "value", "count", "names", "type", "letter", "big", "policy" }) {
			Object value = Marked.class.getDeclaredMethod(name).getDefaultValue();
			System.out.println("default " + name + " " + (value instanceof String[] strings ? Arrays.toString(strings)
					: value) + (value == null ? "" : " " + value.getClass().getName()));
		}
		Object names = Marked.class.getDeclaredMethod("names").getDefaultValue();
		Object again = Marked.class.getDeclaredMethod("names").getDefaultValue();
		System.out.println("default names same " + (names == again) + " " + ((String[]) names).length);
		System.out.println("default of a plain method " + Plain.class.getDeclaredMethod("size").getDefaultValue()
				+ " " + Retention.class.getDeclaredMethod("value").getDefaultValue());
		Object local = new Outer().local();
		for (Class<?> c : new Class<?>[] { Outer.class, Outer.Inner.class, Outer.Nested.class, Outer.Face.class,
				Outer.Mode.class, Outer.Rec.class, local.getClass(), new Outer().anonymous().getClass(), Path2.class,
				int.class, Outer[].class,
				Thread.State.class, Object.class }) {
			System.out.println("enclosing " + c.getName() + " " + c.getEnclosingClass() + " " + c.getDeclaringClass()
					+ " " + c.isMemberClass());
		}
		for (Class<?> c : new Class<?>[] { Outer.Inner.class, int.class, Outer[].class, Outer.class }) {
			System.out.println("declared classes " + c.getName() + " " + Arrays.toString(c.getDeclaredClasses()));
		}
		Class<?>[] first = Outer.class.getDeclaredClasses();
		System.out.println("declared classes fresh " + (first != Outer.class.getDeclaredClasses()) + " "
				+ Arrays.toString(Outer.Rec.class.getDeclaredClasses()));
		System.out.println("proxy " + Proxy.isProxyClass(Object.class) + " " + Proxy.isProxyClass(Path2.class) + " "
				+ Proxy.isProxyClass(Plain.class) + " " + tried(() -> Proxy.isProxyClass(null)));
		System.out.println("handler " + tried(() -> Proxy.getInvocationHandler("text")));
		Set<String> set = new HashSet<>(16, 0.75f);
		set.add("b");
		set.add("a");
		System.out.println("set " + new TreeSet<>(set) + " " + set.size());
		System.out.println("set refusals " + tried(() -> new HashSet<String>(-1, 0.75f)) + " | "
				+ tried(() -> new HashSet<String>(1, 0f)) + " | " + tried(() -> new HashSet<String>(1, -1f)) + " | "
				+ tried(() -> new HashSet<String>(1, Float.NaN)) + " | " + tried(() -> new HashSet<String>(0, 1f))
				+ " | " + tried(() -> new HashSet<String>(-1, Float.NaN)));
		Properties properties = System.getProperties();
		System.out.println("properties same " + (properties == System.getProperties()) + " "
				+ properties.getClass().getName() + " " + properties.getProperty("line.separator").length() + " "
				+ properties.getProperty("file.separator") + " " + properties.getProperty("path.separator") + " "
				+ properties.getProperty("file.encoding"));
		Set<ModuleReference> modules = ModuleFinder.ofSystem().findAll();
		System.out.println("system modules "
				+ modules.stream().anyMatch(module -> module.descriptor().name().equals("java.base")) + " "
				+ (ModuleFinder.ofSystem() == ModuleFinder.ofSystem()) + " "
				+ (modules == ModuleFinder.ofSystem().findAll()));
		System.out.println("find " + ModuleFinder.ofSystem().find("java.base").isPresent() + " "
				+ ModuleFinder.ofSystem().find("no.such").isPresent() + " "
				+ tried(() -> ModuleFinder.ofSystem().find(null)));
	}

}
