import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

/**
 * Lists, per library class, the public or protected methods the running JDK's class declares
 * (getDeclaredMethods, no bridge, no synthetic) that override a method of a supertype with the
 * same name and parameter types but another return type, and whether the library's source of
 * the class declares a method of that name. Run: java CovariantProbe.java LIBRARY_DIR
 */
public class CovariantProbe {
	static boolean api(int m) { return (m & (Modifier.PUBLIC | Modifier.PROTECTED)) != 0; }

	static void supers(Class<?> c, Set<Class<?>> out) {
		if (c == null || !out.add(c)) return;
		supers(c.getSuperclass(), out);
		for (Class<?> i : c.getInterfaces()) supers(i, out);
	}

	public static void main(String[] a) throws Exception {
		Path root = Path.of(a[0]);
		Pattern declared = Pattern.compile("\\b(?:class|interface|enum|record)\\s+([A-Z]\\w*)");
		List<Path> files;
		try (Stream<Path> s = Files.walk(root)) { files = s.filter(p -> p.toString().endsWith(".java")).sorted().toList(); }
		int total = 0, missing = 0;
		for (Path f : files) {
			String rel = root.relativize(f).toString();
			String pkg = rel.contains("/") ? rel.substring(0, rel.lastIndexOf('/')).replace('/', '.') + "." : "";
			String top = rel.substring(rel.lastIndexOf('/') + 1, rel.length() - 5);
			String text = Files.readString(f);
			Set<String> names = new LinkedHashSet<>();
			names.add(pkg + top);
			Matcher m = declared.matcher(text);
			while (m.find()) if (!m.group(1).equals(top)) names.add(pkg + top + "$" + m.group(1));
			for (String n : names) {
				Class<?> c;
				try { c = Class.forName(n, false, CovariantProbe.class.getClassLoader()); } catch (Throwable t) { continue; }
				if (!Modifier.isPublic(c.getModifiers()) && !Modifier.isProtected(c.getModifiers())) continue;
				Set<Class<?>> up = new LinkedHashSet<>();
				supers(c, up);
				up.remove(c);
				for (Method d : c.getDeclaredMethods()) {
					if (d.isBridge() || d.isSynthetic() || !api(d.getModifiers()) || Modifier.isStatic(d.getModifiers())) continue;
					for (Class<?> u : up) {
						Method o;
						try { o = u.getDeclaredMethod(d.getName(), d.getParameterTypes()); } catch (NoSuchMethodException e) { continue; }
						if (Modifier.isStatic(o.getModifiers()) || o.getReturnType() == d.getReturnType() || !api(o.getModifiers())) continue;
						total++;
						Matcher dm = Pattern.compile("([\\w.]+(?:<[^()]*?>)?(?:\\[\\])*)\\s+" + Pattern.quote(d.getName()) + "\\s*\\(").matcher(text);
						boolean has = false, same = false;
						while (dm.find()) {
							has = true;
							String raw = dm.group(1).replaceAll("<.*>", "");
							raw = raw.substring(raw.lastIndexOf('.') + 1);
							if (raw.equals(d.getReturnType().getSimpleName())) same = true;
						}
						if (!has || !same) missing++;
						System.out.println((!has ? "MISSING  " : same ? "declared " : "OTHERTYPE") + n + "." + d.getName() + Arrays.toString(d.getParameterTypes()) + " : " + d.getReturnType().getName() + " (was " + o.getReturnType().getName() + " in " + u.getName() + ")");
						break;
					}
				}
			}
		}
		System.out.println("covariant methods of library classes: " + total + ", name not declared by the library file: " + missing);
	}
}
