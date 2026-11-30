package app;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;

import marks.Marked;
import marks.Meta;
import marks.Plain;

// What reflection answers of a library's annotation types and of a library's class, with
// no reachability metadata: under a JDK, and under native-image.
public class Main {

	@Marked(flag = false)
	static class Target {
	}

	static String methods(Class<?> type) {
		Method[] methods = type.getDeclaredMethods();
		Arrays.sort(methods, Comparator.comparing(Method::getName));
		StringBuilder text = new StringBuilder();
		for (Method method : methods) {
			text.append(method.getName()).append('=').append(method.getDefaultValue()).append(' ');
		}
		return text.toString().trim();
	}

	public static void main(String[] args) throws Exception {
		Marked marked = Target.class.getAnnotation(Marked.class);
		System.out.println("annotation " + marked.value() + " " + marked.flag());
		Class<?> type = marked.annotationType();
		System.out.println("annotation type " + type.getName() + " " + type.isAnnotation());
		System.out.println("Marked methods: " + methods(Marked.class));
		System.out.println("Meta methods: " + methods(Meta.class));
		System.out.println("meta-annotation " + Arrays.toString(Marked.class.getDeclaredAnnotations()));
		Method flag = Marked.class.getDeclaredMethod("flag");
		System.out.println("invoked " + flag.invoke(marked));
		System.out.println("Plain methods: " + Arrays.toString(Plain.class.getDeclaredMethods()));
		System.out.println("Plain modifiers " + Plain.class.getModifiers() + " " + Marked.class.getModifiers() + " "
				+ java.lang.reflect.Modifier.toString(Plain.class.getModifiers()));
		java.lang.reflect.Constructor<?> constructor = Plain.class.getDeclaredConstructor();
		System.out.println("Plain constructor " + constructor.getModifiers() + " " + constructor.getParameterCount()
				+ " " + ((Plain) constructor.newInstance()).name());
		String name = args.length > 0 ? args[0] : "value";
		System.out.println("computed " + Marked.class.getDeclaredMethod(name).invoke(marked));
	}

}
