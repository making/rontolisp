package am.ik.rontolisp.java;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Measurement only: writes shells of the JDK classes a library names and the subset
 * lacks -- names and signatures read by reflection, every body a throw -- so that a
 * census can go on past them. Nothing it writes is shipped.
 *
 * usage: StubGen OUT-DIR SEEDS-FILE
 */
public final class StubGen {

	static JavaClasses table = new JavaClasses(JavaIntrinsics.LIBRARY, JavaFiles.NONE, null, "", JavaTypes::new);

	static Map<String, Boolean> hasCache = new LinkedHashMap<>();

	/** Whether the library has the class of a canonical name. */
	static boolean has(Class<?> c) {
		String name = c.getCanonicalName();
		Boolean known = hasCache.get(name);
		if (known != null) {
			return known;
		}
		boolean answer;
		try {
			if (c.getDeclaringClass() != null) {
				JavaClass outer = has(c.getDeclaringClass()) ? find(c.getDeclaringClass()) : null;
				answer = outer != null && outer.members.containsKey(c.getSimpleName());
			}
			else {
				answer = table.qualified(name) != null;
			}
		}
		catch (RuntimeException ex) {
			answer = false;
		}
		hasCache.put(name, answer);
		return answer;
	}

	static JavaClass find(Class<?> c) {
		if (c.getDeclaringClass() != null) {
			JavaClass outer = find(c.getDeclaringClass());
			return outer == null ? null : outer.members.get(c.getSimpleName());
		}
		return table.qualified(c.getCanonicalName());
	}

	/** Classes the library has as names only. */
	static final Set<String> FORCED = Set.of("java.util.Calendar", "java.util.logging.Logger");

	static Set<Class<?>> needed = new LinkedHashSet<>();

	static Map<Class<?>, Integer> depth = new LinkedHashMap<>();

	static List<String> report = new ArrayList<>();

	static final int MAX_DEPTH = Integer.getInteger("stub.depth", 1);

	static boolean visible(Class<?> c) {
		while (c.isArray()) {
			c = c.getComponentType();
		}
		if (c.isPrimitive()) {
			return true;
		}
		String name = c.getName();
		if (name.startsWith("java.lang.constant.") || name.startsWith("java.lang.invoke.TypeDescriptor")) {
			return false;
		}
		if (name.startsWith("sun.") || name.startsWith("jdk.internal.") || name.startsWith("com.sun.")) {
			return false;
		}
		for (Class<?> at = c; at != null; at = at.getDeclaringClass()) {
			if (!Modifier.isPublic(at.getModifiers()) && !Modifier.isProtected(at.getModifiers())) {
				return false;
			}
		}
		return c.getCanonicalName() != null;
	}

	/** Whether a type may be written in a stub at a depth; notes the classes to stub. */
	static boolean usable(Type type, int at, boolean note) {
		switch (type) {
			case Class<?> c -> {
				while (c.isArray()) {
					c = c.getComponentType();
				}
				if (c.isPrimitive()) {
					return true;
				}
				if (!visible(c)) {
					return false;
				}
				if (has(c) || depth.containsKey(c)) {
					return true;
				}
				if (at >= MAX_DEPTH) {
					return false;
				}
				if (note) {
					need(c, at + 1);
				}
				return true;
			}
			case ParameterizedType p -> {
				if (!usable(p.getRawType(), at, note)) {
					return false;
				}
				for (Type argument : p.getActualTypeArguments()) {
					if (!usable(argument, at, note)) {
						return false;
					}
				}
				return true;
			}
			case GenericArrayType a -> {
				return usable(a.getGenericComponentType(), at, note);
			}
			case WildcardType w -> {
				for (Type bound : w.getUpperBounds()) {
					if (!usable(bound, at, note)) {
						return false;
					}
				}
				for (Type bound : w.getLowerBounds()) {
					if (!usable(bound, at, note)) {
						return false;
					}
				}
				return true;
			}
			case TypeVariable<?> v -> {
				return true;
			}
			default -> {
				return false;
			}
		}
	}

	static void need(Class<?> c, int at) {
		if (depth.containsKey(c) || has(c)) {
			return;
		}
		depth.put(c, at);
		// its outer classes: a nested class of a class the library has cannot be added
		Class<?> top = c;
		while (top.getDeclaringClass() != null) {
			top = top.getDeclaringClass();
		}
		if (top != c) {
			if (has(top)) {
				report.add("NESTED-IN-EXISTING " + c.getCanonicalName());
				return;
			}
			need(top, at);
		}
		needed.add(c);
		// what it extends has to be there whatever the depth
		if (c.getSuperclass() != null && c.getSuperclass() != Object.class) {
			forced(c.getGenericSuperclass(), at);
		}
		for (Type implemented : c.getGenericInterfaces()) {
			Class<?> raw = (Class<?>) (implemented instanceof ParameterizedType p ? p.getRawType() : implemented);
			if (visible(raw)) {
				forced(implemented, at);
			}
		}
	}

	static void forced(Type type, int at) {
		switch (type) {
			case Class<?> c -> {
				if (visible(c)) {
					need(c, at);
				}
			}
			case ParameterizedType p -> {
				forced(p.getRawType(), at);
				for (Type argument : p.getActualTypeArguments()) {
					forced(argument, at);
				}
			}
			default -> {
			}
		}
	}

	static String name(Type type) {
		return switch (type) {
			case Class<?> c -> c.isArray() ? name(c.getComponentType()) + "[]" : c.getCanonicalName();
			case ParameterizedType p -> {
				StringBuilder text = new StringBuilder();
				if (p.getOwnerType() instanceof ParameterizedType owner) {
					text.append(name(owner)).append('.').append(((Class<?>) p.getRawType()).getSimpleName());
				}
				else {
					text.append(name(p.getRawType()));
				}
				text.append('<');
				Type[] arguments = p.getActualTypeArguments();
				for (int i = 0; i < arguments.length; i++) {
					text.append(i > 0 ? ", " : "").append(name(arguments[i]));
				}
				yield text.append('>').toString();
			}
			case GenericArrayType a -> name(a.getGenericComponentType()) + "[]";
			case WildcardType w -> {
				if (w.getLowerBounds().length > 0) {
					yield "? super " + name(w.getLowerBounds()[0]);
				}
				if (w.getUpperBounds().length > 0 && w.getUpperBounds()[0] != Object.class) {
					yield "? extends " + name(w.getUpperBounds()[0]);
				}
				yield "?";
			}
			case TypeVariable<?> v -> v.getName();
			default -> throw new IllegalStateException(type.toString());
		};
	}

	static String parameters(TypeVariable<?>[] variables) {
		if (variables.length == 0) {
			return "";
		}
		StringBuilder text = new StringBuilder("<");
		for (int i = 0; i < variables.length; i++) {
			text.append(i > 0 ? ", " : "").append(variables[i].getName());
			Type[] bounds = variables[i].getBounds();
			if (bounds.length > 0 && !(bounds.length == 1 && bounds[0] == Object.class)) {
				text.append(" extends ");
				for (int j = 0; j < bounds.length; j++) {
					text.append(j > 0 ? " & " : "").append(name(bounds[j]));
				}
			}
		}
		return text.append("> ").toString();
	}

	static String zero(Class<?> type) {
		if (type == boolean.class) {
			return "false";
		}
		if (type == void.class) {
			return "";
		}
		if (type.isPrimitive()) {
			return "(" + type.getName() + ") 0";
		}
		return "(" + type.getCanonicalName() + ") null";
	}

	static boolean signatureUsable(Executable member, int at, boolean note) {
		for (TypeVariable<?> variable : member.getTypeParameters()) {
			for (Type bound : variable.getBounds()) {
				if (!usable(bound, at, false)) {
					return false;
				}
			}
		}
		for (Type parameter : member.getGenericParameterTypes()) {
			if (!usable(parameter, at, false)) {
				return false;
			}
		}
		for (Type thrown : member.getGenericExceptionTypes()) {
			if (!usable(thrown, at, false)) {
				return false;
			}
		}
		if (member instanceof Method method && !usable(method.getGenericReturnType(), at, false)) {
			return false;
		}
		if (note) {
			for (TypeVariable<?> variable : member.getTypeParameters()) {
				for (Type bound : variable.getBounds()) {
					usable(bound, at, true);
				}
			}
			for (Type parameter : member.getGenericParameterTypes()) {
				usable(parameter, at, true);
			}
			for (Type thrown : member.getGenericExceptionTypes()) {
				usable(thrown, at, true);
			}
			if (member instanceof Method method) {
				usable(method.getGenericReturnType(), at, true);
			}
		}
		return true;
	}

	static String signature(Executable member) {
		StringBuilder text = new StringBuilder("(");
		Type[] types = member.getGenericParameterTypes();
		// an inner class's constructor may list its outer instance in one array only
		int skip = member.getParameterCount() - types.length;
		for (int i = 0; i < types.length; i++) {
			String type = name(types[i]);
			if (member.isVarArgs() && i == types.length - 1) {
				type = type.substring(0, type.length() - 2) + "...";
			}
			text.append(i > 0 ? ", " : "").append(type).append(" p").append(i + skip);
		}
		text.append(')');
		Type[] thrown = member.getGenericExceptionTypes();
		for (int i = 0; i < thrown.length; i++) {
			text.append(i == 0 ? " throws " : ", ").append(name(thrown[i]));
		}
		return text.toString();
	}

	static String access(int modifiers) {
		return Modifier.isPublic(modifiers) ? "public " : Modifier.isProtected(modifiers) ? "protected " : "";
	}

	static void write(Class<?> c, StringBuilder out, String indent, int at) {
		int modifiers = c.getModifiers();
		String kind = c.isEnum() ? "enum" : c.isInterface() ? "interface" : "class";
		out.append(indent).append(access(modifiers));
		if (c.getDeclaringClass() != null && Modifier.isStatic(modifiers) && !c.isInterface() && !c.isEnum()) {
			out.append("static ");
		}
		if (Modifier.isAbstract(modifiers) && !c.isInterface() && !c.isEnum()) {
			out.append("abstract ");
		}
		out.append(kind).append(' ').append(c.getSimpleName());
		String variables = parameters(c.getTypeParameters());
		out.append(variables.isEmpty() ? "" : variables.trim());
		if (!c.isInterface() && !c.isEnum() && c.getSuperclass() != null && c.getSuperclass() != Object.class) {
			out.append(" extends ").append(name(c.getGenericSuperclass()));
		}
		List<String> implemented = new ArrayList<>();
		for (Type one : c.getGenericInterfaces()) {
			Class<?> raw = (Class<?>) (one instanceof ParameterizedType p ? p.getRawType() : one);
			if (visible(raw)) {
				implemented.add(name(one));
			}
		}
		if (!implemented.isEmpty()) {
			out.append(c.isInterface() ? " extends " : " implements ").append(String.join(", ", implemented));
		}
		out.append(" {\n");
		String inner = indent + "    ";
		String stub = " { throw new UnsupportedOperationException(\"STUB " + c.getCanonicalName() + ".";
		if (c.isEnum()) {
			List<String> constants = new ArrayList<>();
			for (Object constant : c.getEnumConstants()) {
				constants.add(((Enum<?>) constant).name());
			}
			out.append(inner).append(String.join(", ", constants)).append(";\n");
		}
		for (Field field : c.getDeclaredFields()) {
			int m = field.getModifiers();
			if (field.isSynthetic() || field.isEnumConstant() || !(Modifier.isPublic(m) || Modifier.isProtected(m))
					|| !usable(field.getGenericType(), at, false)) {
				continue;
			}
			usable(field.getGenericType(), at, true);
			out.append(inner).append(c.isInterface() ? "" : access(m));
			if (Modifier.isStatic(m) && !c.isInterface()) {
				out.append("static ");
			}
			if (Modifier.isFinal(m) && !c.isInterface() && Modifier.isStatic(m)) {
				out.append("final ");
			}
			out.append(name(field.getGenericType())).append(' ').append(field.getName());
			if (Modifier.isStatic(m) && Modifier.isFinal(m)) {
				String value = zero(field.getType());
				try {
					field.setAccessible(true);
					Object held = field.get(null);
					if (held instanceof String text) {
						value = '"' + text.replace("\\", "\\\\")
							.replace("\"", "\\\"")
							.replace("\n", "\\n")
							.replace("\r", "\\r")
							.replace("\t", "\\t") + '"';
					}
					else if (held instanceof Character ch) {
						value = "(char) " + (int) ch;
					}
					else if (held instanceof Long number) {
						value = number + "L";
					}
					else if (held instanceof Float number) {
						value = Float.isNaN(number) ? "0f / 0f" : number + "f";
					}
					else if (held instanceof Double number) {
						value = Double.isNaN(number) ? "0d / 0d" : Double.isInfinite(number) ? (number > 0 ? "1d / 0d" : "-1d / 0d") : number.toString();
					}
					else if (held instanceof Number || held instanceof Boolean) {
						value = held.toString();
						if (field.getType() == byte.class || field.getType() == short.class) {
							value = "(" + field.getType().getName() + ") " + value;
						}
					}
				}
				catch (Throwable ex) {
					// the default stands
				}
				out.append(" = ").append(value);
			}
			out.append(";\n");
		}
		boolean constructed = false;
		if (!c.isInterface() && !c.isEnum()) {
			String above = "";
			Class<?> parent = c.getSuperclass();
			if (parent != null && parent != Object.class) {
				Constructor<?> picked = null;
				for (Constructor<?> candidate : parent.getDeclaredConstructors()) {
					int m = candidate.getModifiers();
					if ((Modifier.isPublic(m) || Modifier.isProtected(m)) && signatureUsable(candidate, depth.getOrDefault(parent, at), false)
							&& (picked == null || candidate.getParameterCount() < picked.getParameterCount())) {
						picked = candidate;
					}
				}
				if (picked != null && picked.getParameterCount() > 0) {
					List<String> arguments = new ArrayList<>();
					for (Class<?> type : picked.getParameterTypes()) {
						arguments.add(zero(type));
					}
					above = " super(" + String.join(", ", arguments) + ");";
				}
			}
			for (Constructor<?> constructor : c.getDeclaredConstructors()) {
				int m = constructor.getModifiers();
				if (constructor.isSynthetic() || !(Modifier.isPublic(m) || Modifier.isProtected(m))
						|| !signatureUsable(constructor, at, true)) {
					continue;
				}
				constructed = true;
				out.append(inner)
					.append(access(m))
					.append(parameters(constructor.getTypeParameters()))
					.append(c.getSimpleName())
					.append(signature(constructor))
					.append(" {")
					.append(above)
					.append(" throw new UnsupportedOperationException(\"STUB ")
					.append(c.getCanonicalName())
					.append(".<init>\"); }\n");
			}
			if (!constructed) {
				out.append(inner).append(c.getSimpleName()).append("() {").append(above).append(" }\n");
			}
		}
		Set<String> written = new LinkedHashSet<>();
		for (Method method : c.getDeclaredMethods()) {
			int m = method.getModifiers();
			if (method.isSynthetic() || method.isBridge() || !(Modifier.isPublic(m) || Modifier.isProtected(m))
					|| !signatureUsable(method, at, true)) {
				continue;
			}
			if (c.isEnum() && (method.getName().equals("values") || method.getName().equals("valueOf"))) {
				continue;
			}
			if (!written.add(method.getName() + List.of(method.getParameterTypes()))) {
				continue;
			}
			out.append(inner).append(c.isInterface() ? "" : access(m));
			boolean body;
			if (c.isInterface()) {
				body = method.isDefault() || Modifier.isStatic(m);
				out.append(method.isDefault() ? "default " : Modifier.isStatic(m) ? "static " : "");
			}
			else {
				body = !Modifier.isAbstract(m);
				out.append(Modifier.isStatic(m) ? "static " : "").append(Modifier.isAbstract(m) ? "abstract " : "");
				if (Modifier.isFinal(m) && !Modifier.isStatic(m)) {
					out.append("final ");
				}
			}
			out.append(parameters(method.getTypeParameters()))
				.append(name(method.getGenericReturnType()))
				.append(' ')
				.append(method.getName())
				.append(signature(method));
			out.append(body ? stub + method.getName() + "\"); }\n" : ";\n");
		}
		for (Class<?> member : c.getDeclaredClasses()) {
			if (needed.contains(member)) {
				write(member, out, inner, depth.get(member));
			}
		}
		out.append(indent).append("}\n");
	}

	public static void main(String[] args) throws IOException {
		Path out = Path.of(args[0]);
		Set<String> missing = new TreeSet<>();
		for (String line : Files.readAllLines(Path.of(args[1]))) {
			String seed = line.trim();
			if (seed.isEmpty()) {
				continue;
			}
			Class<?> found = null;
			// a.b.C.D: the longest prefix that is a class, the rest nested
			String name = seed;
			while (found == null) {
				try {
					found = Class.forName(name, false, StubGen.class.getClassLoader());
				}
				catch (ClassNotFoundException | LinkageError ex) {
					int dot = name.lastIndexOf('.');
					if (dot < 0) {
						break;
					}
					name = name.substring(0, dot) + "$" + name.substring(dot + 1);
					if (!name.contains(".")) {
						break;
					}
				}
			}
			if (found == null) {
				report.add("NOT-A-JDK-CLASS " + seed);
				continue;
			}
			if (!visible(found)) {
				report.add("NOT-VISIBLE " + seed);
				continue;
			}
			if (found.isAnnotation()) {
				continue;
			}
			if (FORCED.contains(found.getCanonicalName())) {
				hasCache.put(found.getCanonicalName(), false);
			}
			if (!has(found)) {
				missing.add(found.getCanonicalName());
				need(found, 0);
			}
		}
		// the closure: writing a class notes what its members name
		Set<Class<?>> done = new LinkedHashSet<>();
		Map<Class<?>, String> texts = new LinkedHashMap<>();
		boolean more = true;
		while (more) {
			more = false;
			for (Class<?> c : List.copyOf(needed)) {
				if (c.getDeclaringClass() != null || !done.add(c)) {
					continue;
				}
				more = true;
				write(c, new StringBuilder(), "", depth.get(c));
			}
		}
		// written again now that every nested class needed is known
		int files = 0;
		for (Class<?> c : needed) {
			if (c.getDeclaringClass() != null) {
				continue;
			}
			StringBuilder text = new StringBuilder("// STUB: measurement only, not shipped\npackage ")
				.append(c.getPackageName())
				.append(";\n\n");
			write(c, text, "", depth.get(c));
			Path file = out.resolve("am/ik/rontolisp/java/library/" + c.getCanonicalName().replace('.', '/') + ".java");
			Files.createDirectories(file.getParent());
			Files.writeString(file, text);
			files++;
		}
		System.out.println("seeds missing from the library: " + missing.size());
		missing.forEach(one -> System.out.println("MISSING " + one));
		System.out.println("stubbed classes: " + needed.size() + " in " + files + " files");
		for (Map.Entry<Class<?>, Integer> entry : depth.entrySet()) {
			if (entry.getValue() > 0 && needed.contains(entry.getKey())) {
				System.out.println("CLOSURE " + entry.getValue() + " " + entry.getKey().getCanonicalName());
			}
		}
		report.forEach(System.out::println);
	}

}
