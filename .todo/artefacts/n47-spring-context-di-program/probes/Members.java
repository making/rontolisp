import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.Collectors;

/**
 * The public and protected members a JDK declares for each class named: what a class
 * of the library has to declare, names and signatures only.
 * usage: java Members.java CLASS...
 */
public class Members {

	public static void main(String[] args) throws Exception {
		for (String name : args) {
			Class<?> type = Class.forName(name);
			System.out.println(Modifier.toString(type.getModifiers()) + " " + type.toGenericString() + " extends "
					+ type.getGenericSuperclass() + " implements " + Arrays.toString(type.getGenericInterfaces()));
			Arrays.stream(type.getDeclaredFields())
				.filter(f -> (f.getModifiers() & (Modifier.PUBLIC | Modifier.PROTECTED)) != 0)
				.sorted(Comparator.comparing(Field::getName))
				.forEach(f -> System.out.println("  field " + f.toGenericString()));
			Arrays.stream(type.getDeclaredConstructors())
				.filter(c -> (c.getModifiers() & (Modifier.PUBLIC | Modifier.PROTECTED)) != 0)
				.sorted(Comparator.comparing(Constructor::toGenericString))
				.forEach(c -> System.out.println("  constructor " + c.toGenericString()));
			Arrays.stream(type.getDeclaredMethods())
				.filter(m -> (m.getModifiers() & (Modifier.PUBLIC | Modifier.PROTECTED)) != 0)
				.sorted(Comparator.comparing(Method::toGenericString))
				.forEach(m -> System.out.println("  method " + m.toGenericString()
						+ (m.isDefault() ? " (default)" : "")));
		}
	}

}
