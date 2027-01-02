import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.text.DecimalFormat;
import java.text.MessageFormat;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntUnaryOperator;

/**
 * What the library marks @Cold and what runs beside it, each in a loop: a line of its
 * name, its hash and its milliseconds. The arguments are how often each runs and, for one
 * alone, its name.
 */
public class ColdBench {

	@Retention(RetentionPolicy.RUNTIME)
	@interface Named {

		String value();

		int order() default 0;

	}

	interface Shape {

		int area(int scale);

		default String label() {
			return "shape";
		}

	}

	@Named("box")
	public static class Box implements Shape {

		public int width;

		public String name = "b";

		public Box() {
		}

		public Box(int width, String name) {
			this.width = width;
			this.name = name;
		}

		@Override
		@Named(value = "area", order = 3)
		public int area(int scale) {
			return this.width * scale;
		}

		public String join(String a, int b) {
			return a + b;
		}

		public static int twice(int x) {
			return x * 2;
		}

	}

	static class Refused extends RuntimeException {

		final int code;

		Refused(String message, int code) {
			super(message);
			this.code = code;
		}

	}

	static String only;

	static int each(String name, int rounds, IntUnaryOperator body) {
		if (only != null && !only.equals(name)) {
			return 0;
		}
		long from = System.nanoTime();
		int h = 7;
		for (int r = 0; r < rounds; r++) {
			h = h * 31 + body.applyAsInt(r);
		}
		long spent = System.nanoTime() - from;
		System.out.println(name + " " + h + " " + spent / 1000000 + "." + String.valueOf(1000 + spent / 1000 % 1000).substring(1));
		return h;
	}

	static Object sink;

	static int depth(int d, int code) {
		if (d == 0) {
			throw new Refused("no " + code, code);
		}
		return depth(d - 1, code) + 1;
	}

	static void reflection(int n) throws Exception {
		Class<?> type = Class.forName("ColdBench$Box");
		Box box = new Box(3, "box");
		Method area = type.getMethod("area", int.class);
		Method join = type.getMethod("join", String.class, int.class);
		Method twice = type.getMethod("twice", int.class);
		Field width = type.getField("width");
		Field named = type.getField("name");
		Constructor<?> made = type.getConstructor(int.class, String.class);
		each("invoke", 300 * n, r -> {
			try {
				return (Integer) area.invoke(box, r) + ((String) join.invoke(box, "x", r)).length()
						+ (Integer) twice.invoke(null, r);
			}
			catch (ReflectiveOperationException e) {
				return -1;
			}
		});
		each("field", 600 * n, r -> {
			try {
				width.set(box, r);
				named.set(box, "n");
				return (Integer) width.get(box) + ((String) named.get(box)).length() + width.getInt(box);
			}
			catch (ReflectiveOperationException e) {
				return -1;
			}
		});
		each("construct", 200 * n, r -> {
			try {
				return ((Box) made.newInstance(r, "q")).width;
			}
			catch (ReflectiveOperationException e) {
				return -1;
			}
		});
		each("method lookup", 20 * n, r -> {
			try {
				return type.getMethod("area", int.class).getName().length()
						+ type.getDeclaredMethod("join", String.class, int.class).getParameterCount();
			}
			catch (ReflectiveOperationException e) {
				return -1;
			}
		});
		each("field lookup", 40 * n, r -> {
			try {
				return type.getDeclaredField("width").getName().length() + type.getField("name").getModifiers();
			}
			catch (ReflectiveOperationException e) {
				return -1;
			}
		});
		each("constructor lookup", 40 * n, r -> {
			try {
				return type.getDeclaredConstructor(int.class, String.class).getParameterCount();
			}
			catch (ReflectiveOperationException e) {
				return -1;
			}
		});
		each("members", 10 * n, r -> {
			int count = 0;
			for (Method each : type.getDeclaredMethods()) {
				count += Modifier.isPublic(each.getModifiers()) ? each.getParameterTypes().length : 0;
			}
			return count + type.getDeclaredFields().length + type.getInterfaces().length;
		});
		each("class", 200 * n, r -> {
			Object it = (r & 1) == 0 ? box : "text";
			return it.getClass().getName().length() + it.getClass().getSimpleName().length()
					+ it.getClass().getModifiers() + (type.isInstance(it) ? 1 : 0)
					+ (Shape.class.isAssignableFrom(it.getClass()) ? 2 : 0);
		});
		each("forName", 100 * n, r -> {
			try {
				return Class.forName((r & 1) == 0 ? "ColdBench$Box" : "java.lang.String").getSimpleName().length();
			}
			catch (ClassNotFoundException e) {
				return -1;
			}
		});
		each("annotation", 100 * n, r -> type.getAnnotation(Named.class).value().length()
				+ area.getAnnotation(Named.class).order() + (join.isAnnotationPresent(Named.class) ? 1 : 0));
		Shape proxied = (Shape) Proxy.newProxyInstance(ColdBench.class.getClassLoader(), new Class<?>[] { Shape.class },
				(self, method, given) -> method.getName().equals("area") ? (Object) ((Integer) given[0] + 1) : "p");
		each("proxy call", 200 * n, r -> proxied.area(r) + proxied.label().length());
		each("proxy made", 20 * n, r -> {
			Shape one = (Shape) Proxy.newProxyInstance(ColdBench.class.getClassLoader(), new Class<?>[] { Shape.class },
					(self, method, given) -> r);
			return one.area(1);
		});
		each("array made", 100 * n, r -> {
			int[] numbers = (int[]) Array.newInstance(int.class, r & 15);
			String[] texts = (String[]) Array.newInstance(String.class, 3);
			int[][] rows = (int[][]) Array.newInstance(int.class, 2, 3);
			return numbers.length + texts.length + rows[1].length;
		});
	}

	static void exceptions(int n) {
		each("throw", 100 * n, r -> {
			try {
				return depth(3, r);
			}
			catch (Refused e) {
				return e.code + e.getMessage().length();
			}
		});
		each("divide", 100 * n, r -> {
			try {
				return r / (r & 1);
			}
			catch (ArithmeticException e) {
				return e.getMessage().length();
			}
		});
		int[] three = new int[3];
		each("index", 100 * n, r -> {
			try {
				return three[r & 7];
			}
			catch (ArrayIndexOutOfBoundsException e) {
				return e.getMessage().length();
			}
		});
		each("no number", 50 * n, r -> {
			try {
				return Integer.parseInt((r & 1) == 0 ? "12" : "x1");
			}
			catch (NumberFormatException e) {
				return e.getMessage().length();
			}
		});
	}

	static void formats(int n) {
		DecimalFormat kept = new DecimalFormat("#,##0.00");
		each("decimal kept", 20 * n, r -> kept.format(r * 1234.5).length());
		each("decimal made", 10 * n, r -> new DecimalFormat("#,##0.00").format(r * 1234.5).length());
		each("message", 20 * n, r -> MessageFormat.format("{0} of {1}: {2}", "a", r, "c").length());
		each("printf", 20 * n, r -> String.format("%d %s %5.2f %08x", r, "s", r * 0.5, r).length());
		each("printf locale", 20 * n, r -> String.format(Locale.US, "%,d %s", r * 1000, "s").length());
		each("locale", 50 * n, r -> Locale.forLanguageTag((r & 1) == 0 ? "en-US" : "ja").getLanguage().length()
				+ Locale.getDefault().toString().length() + (Locale.US.equals(Locale.UK) ? 1 : 2));
	}

	static void times(int n) {
		ZoneId york = ZoneId.of("America/New_York");
		each("zone offset", 100 * n,
				r -> york.getRules().getOffset(Instant.ofEpochSecond(r * 40000L % 4000000000L)).getTotalSeconds());
		each("zone wall", 50 * n, r -> Instant.ofEpochSecond(r * 40000L % 4000000000L).atZone(york).getHour());
		each("zone of", 50 * n, r -> ZoneOffset.of((r & 1) == 0 ? "+09:00" : "-05:30").getTotalSeconds());
		DateTimeFormatter pattern = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
		LocalDateTime start = LocalDateTime.of(2027, 1, 2, 3, 4, 5);
		each("time format", 20 * n, r -> start.plusSeconds(r).format(pattern).length());
		each("time parse", 20 * n, r -> LocalDateTime.parse("2027-01-02 03:04:05", pattern).getSecond());
		each("pattern made", 10 * n, r -> DateTimeFormatter.ofPattern("yyyy/MM/dd").format(start).length());
	}

	static void others(int n) {
		each("map of ten", 50 * n, r -> Map.of("a", r, "b", 2, "c", 3, "d", 4, "e", 5, "f", 6, "g", 7, "h", 8, "i", 9,
				"j", 10).get("a"));
		List<Integer> held = new CopyOnWriteArrayList<>();
		for (int i = 0; i < 20; i++) {
			held.add(i);
		}
		each("copied on write", 50 * n, r -> {
			held.set(r % 20, r);
			int sum = 0;
			for (int each : held) {
				sum += each;
			}
			return sum + held.subList(2, 9).get(3);
		});
		each("path", 50 * n, r -> Path.of("a", "b", "c.txt").getFileName().toString().length()
				+ Path.of("/x/y").resolve("z").toString().length());
		each("to array", 50 * n, r -> List.of("a", "b", "c").toArray(new String[0]).length
				+ new ArrayList<>(List.of(1, 2, 3)).toArray(new Integer[0])[1]);
		each("error output", 10 * n, r -> {
			System.err.print('.');
			return 1;
		});
	}

	public static void main(String[] args) throws Exception {
		int n = args.length > 0 ? Integer.parseInt(args[0]) : 1;
		only = args.length > 1 ? args[1] : null;
		reflection(n);
		exceptions(n);
		formats(n);
		times(n);
		others(n);
	}

}
