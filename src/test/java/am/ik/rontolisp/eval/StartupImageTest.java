package am.ik.rontolisp.eval;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispIntVector;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLambda;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.cli.CompileFrontendAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A Java program's start-up run where it is compiled ({@link StartupImage},
 * {@code .kb/startup-image.md}): the program handed on makes again, as it starts, the
 * heap the start-up left -- here run on the interpreter, global by global, against the
 * run of the start-up itself -- and a start-up reading its host is left to run where the
 * module starts.
 */
class StartupImageTest {

	// A served program whose start-up leaves something of every kind the image makes
	// again:
	// a map of strings and one of objects by identity, closures capturing a main's locals
	// and a static field's, arrays of each element type, a builder, an enum, a record,
	// one
	// string twice; it writes on both streams.
	private static final String HEAP = """
			import com.sun.net.httpserver.HttpServer;
			import java.net.InetSocketAddress;
			import java.util.ArrayList;
			import java.util.HashMap;
			import java.util.List;
			import java.util.Map;
			import java.util.function.Function;
			import java.util.function.Supplier;

			public class Heap {

			    enum Shade {

			        LIGHT("l"), DARK("d");

			        final String code;

			        Shade(String code) {
			            this.code = code;
			        }

			    }

			    record Point(int x, int y) {
			    }

			    static final Map<String, Integer> COUNTS = new HashMap<>();

			    static final Map<Object, String> BY_IDENTITY = new HashMap<>();

			    static final Object[] KEYS = { new Object(), new Object() };

			    static final List<Supplier<String>> MADE = new ArrayList<>();

			    static final Function<Integer, Integer> TWICE = x -> x * 2;

			    static final StringBuilder BUFFER = new StringBuilder("started");

			    static final int[] INTS = { 3, -1 };

			    static final long[] LONGS = { 9_000_000_000L };

			    static final boolean[] FLAGS = { true, false };

			    static final double[] DOUBLES = { 0.5, -0.0 };

			    static final byte[] BYTES = { -128, 127 };

			    static final char[] CHARS = { 'a', '\\u20ac' };

			    static final String SHARED = new String("shared");

			    static final String[] HOLDERS = { SHARED, SHARED };

			    static int identity;

			    public static void main(String[] args) throws Exception {
			        for (String word : "the quick the end".split(" ")) {
			            COUNTS.merge(word, 1, Integer::sum);
			        }
			        BY_IDENTITY.put(KEYS[0], "first");
			        BY_IDENTITY.put(KEYS[1], "second");
			        String greeting = "hello";
			        Point point = new Point(3, 4);
			        MADE.add(() -> greeting + " " + point + " " + Shade.DARK.code);
			        identity = System.identityHashCode(KEYS[0]);
			        BUFFER.append('!');
			        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			        server.createContext("/", exchange -> exchange.sendResponseHeaders(204, -1));
			        server.start();
			        System.err.println("on the error stream");
			        System.out.println("listening " + server.getAddress().getPort());
			    }

			}
			""";

	@Test
	void theHeapAStartUpLeftIsMadeAgainFromTheImage(@TempDir Path dir) throws Exception {
		CompileFrontendAccess.Program program = closedReactor(dir, "Heap", HEAP);
		StartupImage.Outcome outcome = StartupImage.apply(program.forms(), program.features());
		assertThat(outcome.declined()).isNull();
		StartupImage.Run started = new StartupImage.Run(program.features());
		assertThat(started.evaluate(program.forms(), entry(program.forms()))).isNull();
		StartupImage.Run made = new StartupImage.Run(program.features());
		assertThat(made.evaluate(outcome.program(), outcome.program().size() - 1)).isNull();
		assertThat(made.written()).isEqualTo(started.written()).isEqualTo("[error] on the error stream\nlistening 0\n");
		List<String> globals = new ArrayList<>();
		for (LispVal form : program.forms()) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.DEFVAR.equals(head.name()) && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name) {
				globals.add(name.name());
			}
		}
		assertThat(globals).contains("Heap.COUNTS", "Heap.BY_IDENTITY", "Heap.MADE", "Heap.HOLDERS");
		IdentityHashMap<LispVal, LispVal> pairs = new IdentityHashMap<>();
		for (String name : globals) {
			LispVal was = started.valueOf(new LispSymbol(name));
			LispVal is = made.valueOf(new LispSymbol(name));
			assertThat(is == null).as(name).isEqualTo(was == null);
			if (was != null && is != null) {
				sameHeap(name, was, is, pairs);
			}
		}
	}

	@Test
	void aStartUpReadsTheClockOfTheBuildAndOneDrawingEntropyRunsWhereTheModuleStarts(@TempDir Path dir)
			throws Exception {
		long before = System.currentTimeMillis() / 1000;
		CompileFrontendAccess.Program clock = closedReactor(dir, "Clock",
				HEAP.replace("class Heap", "class Clock")
					.replace("identity = System.identityHashCode(KEYS[0]);",
							"identity = (int) (System.currentTimeMillis() / 1000);"));
		StartupImage.Outcome outcome = StartupImage.apply(clock.forms(), clock.features());
		long after = System.currentTimeMillis() / 1000;
		assertThat(outcome.declined()).isNull();
		StartupImage.Run made = new StartupImage.Run(clock.features());
		assertThat(made.evaluate(outcome.program(), outcome.program().size() - 1)).isNull();
		assertThat(made.valueOf(new LispSymbol("Clock.identity"))).isInstanceOfSatisfying(LispInteger.class,
				seconds -> assertThat(seconds.value()).isBetween(before, after));
		CompileFrontendAccess.Program entropy = closedReactor(dir, "Entropy",
				HEAP.replace("class Heap", "class Entropy")
					.replace("identity = System.identityHashCode(KEYS[0]);", "identity = (int) (Math.random() * 8);"));
		StartupImage.Outcome declined = StartupImage.apply(entropy.forms(), entropy.features());
		assertThat(declined.declined()).contains(LispNames.RANDOM);
		assertThat(declined.program()).isSameAs(entropy.forms());
	}

	private static CompileFrontendAccess.Program closedReactor(Path dir, String name, String source) throws Exception {
		Path file = dir.resolve(name + ".java");
		Files.writeString(file, source);
		return CompileFrontendAccess.closedReactorFile(source, file.toString());
	}

	private static int entry(List<LispVal> program) {
		for (int i = program.size() - 1; i >= 0; i--) {
			if (program.get(i) instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& head.name().endsWith("%JAVA-THREAD-MAIN")) {
				return i;
			}
		}
		throw new AssertionError("no entry");
	}

	/**
	 * Two heaps hold the same values: the same shapes, the same atoms, one object of one
	 * for each object of the other, a closure the same code over the same captured
	 * values.
	 */
	private static void sameHeap(String path, LispVal was, LispVal is, IdentityHashMap<LispVal, LispVal> pairs) {
		List<Object[]> work = new ArrayList<>();
		work.add(new Object[] { path, was, is });
		while (!work.isEmpty()) {
			Object[] next = work.removeLast();
			String at = (String) next[0];
			LispVal a = (LispVal) next[1];
			LispVal b = (LispVal) next[2];
			assertThat(b).as(at).isNotNull();
			assertThat(b.getClass()).as(at).isEqualTo(a.getClass());
			boolean aggregate = a instanceof LispCons || a instanceof LispArray || a instanceof LispInstance
					|| a instanceof LispHashTable || a instanceof LispString || a instanceof LispLambda
					|| a instanceof LispIntVector;
			if (!aggregate) {
				assertThat(b.print()).as(at).isEqualTo(a.print());
				continue;
			}
			LispVal paired = pairs.get(a);
			if (paired != null) {
				assertThat(paired).as(at + " is one object").isSameAs(b);
				continue;
			}
			pairs.put(a, b);
			switch (a) {
				case LispCons cons -> {
					work.add(new Object[] { at + ".car", cons.car(), ((LispCons) b).car() });
					work.add(new Object[] { at + ".cdr", cons.cdr(), ((LispCons) b).cdr() });
				}
				case LispString string -> {
					LispString other = (LispString) b;
					assertThat(other.value()).as(at).isEqualTo(string.value());
					assertThat(other.fillPointer() >= 0).as(at).isEqualTo(string.fillPointer() >= 0);
					assertThat(other.adjustable()).as(at).isEqualTo(string.adjustable());
				}
				case LispArray array -> {
					LispArray other = (LispArray) b;
					assertThat(other.elementTypeCode()).as(at).isEqualTo(array.elementTypeCode());
					assertThat(other.data()).as(at).hasSameSizeAs(array.data());
					for (int i = 0; i < array.data().length; i++) {
						work.add(new Object[] { at + "[" + i + "]", array.data()[i], other.data()[i] });
					}
				}
				case LispIntVector vector -> {
					LispIntVector other = (LispIntVector) b;
					assertThat(other.width()).as(at).isEqualTo(vector.width());
					assertThat(other.length()).as(at).isEqualTo(vector.length());
					for (int i = 0; i < vector.length(); i++) {
						assertThat(other.elementAt(i)).as(at + "[" + i + "]").isEqualTo(vector.elementAt(i));
					}
				}
				case LispInstance instance -> {
					LispInstance other = (LispInstance) b;
					assertThat(other.layout().tag()).as(at).isEqualTo(instance.layout().tag());
					for (int i = 0; i < instance.slotCount(); i++) {
						work.add(new Object[] { at + "." + instance.layout().slotNames().get(i), instance.slot(i),
								other.slot(i) });
					}
				}
				case LispHashTable table -> {
					LispHashTable other = (LispHashTable) b;
					assertThat(other.testCode()).as(at).isEqualTo(table.testCode());
					assertThat(other.entries()).as(at).hasSameSizeAs(table.entries());
					for (int i = 0; i < table.entries().size(); i++) {
						work.add(new Object[] { at + "{key " + i + "}", table.entries().get(i).key(),
								other.entries().get(i).key() });
						work.add(new Object[] { at + "{value " + i + "}", table.entries().get(i).value(),
								other.entries().get(i).value() });
					}
				}
				case LispLambda closure -> {
					LispLambda other = (LispLambda) b;
					assertThat(other.name()).as(at).isEqualTo(closure.name());
					assertThat(other.body().stream().map(LispVal::print).toList()).as(at)
						.isEqualTo(closure.body().stream().map(LispVal::print).toList());
				}
				default -> {
				}
			}
		}
	}

}
