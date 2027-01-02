package am.ik.rontolisp.eval;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispFunction;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispIntVector;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLambda;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.cli.CompileFrontendAccess;
import am.ik.rontolisp.cli.WasmSourceCompiler;
import am.ik.rontolisp.compiler.HostBoundary;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;

/**
 * A Java program's start-up run where it is compiled ({@link StartupImage},
 * {@code .kb/startup-image.md}): the program handed on makes again, as it starts, the
 * heap the start-up left -- here run on the interpreter, global by global, against the
 * run of the start-up itself -- and a start-up reading its host is left to run where the
 * module starts.
 */
class StartupImageTest {

	// The directive a WIT import leaves at the top level: an interface of the module's
	// host, whose function has no answer where the program is compiled.
	private static final LispVal HOST_STORE = LispReader.readAllFromString("""
			(rontolisp::%component-import "example:host/store@1.0.0"
			  "package example:host@1.0.0; interface store { get: func(key: string) -> option<string>; }"
			  ("get" "%HOST-STORE-GET"))
			""").get(0);

	// A served program whose start-up leaves something of every kind the image makes
	// again -- a map of strings and one of objects by identity, closures capturing a
	// main's locals and a static field's, arrays of each element type (the lowest long
	// among them), a builder, an enum, a record, one string twice, the text of an object
	// of a class with no toString -- which its handler reads, and a flag the handler
	// tests; it writes on both streams. Of two gates the start-up left the handler
	// passes the open one, and what it calls throws no exception of the class it
	// catches; it asks one function of two names, each a literal, and compares no entry
	// of a map; it makes another of the class of an object it reads, a class object no
	// start-up asked for; it writes through one of more arrays of one place than a value
	// keeps apart, and reads the first. It holds an instance of each of more classes than
	// one function making instances tells apart, more than a dispatch tests one by one.
	// It iterates an object it makes that is its own iterator, whose iterator() answers
	// itself. It compares two strings by reference, and the path of a request interned
	// with a constant. On a long path it calls a function with an argument that never
	// returns, and tests what never returns; so it does a built-in, beside one in a
	// function whose argument returns in one walk of the function and not in another.
	// It tests whether an object is of a class only a start-up given arguments makes. It
	// reads a field of a class no run makes through null. It writes the text of an array
	// it makes, which hands the array out, of the object the array holds, and of a mark
	// it
	// keeps to itself, each taking an identity hash, and asks whether that object is a
	// mark. It asks the class of an array of a mark it makes and of one the start-up
	// made; it copies another mark with
	// a helper it also has copy what that object may be. It holds one of more instances
	// of
	// a class than a value keeps apart, or what was handed out, then another instance of
	// that class or either; and it hands out a chain of three links, then a link to what
	// was handed out, and goes to the chain's end. It calls a function of a long body
	// with more arrays it makes than the function's walks keep apart and with one of more
	// arrays than a value keeps apart, whose text it writes, and asks whether that one is
	// an object those arrays hold. It calls one of more suppliers
	// than a value keeps apart, each made by one place for a call of its own, beside one
	// the start-up made. It calls, as a statement, a function that returns only once the
	// handler has written a field after the call, and catches, in a function throwing
	// more kinds of exception than a walk tells apart, what another throws only once a
	// later write is made. It tests for null a local a try assigns, one whose clause
	// takes nothing the try throws and one whose clause may run. Where the main test
	// asks for them, it makes lambdas of more places than the walk tells instances of
	// one class apart for, and calls one the start-up made.
	private static final String HEAP = """
			import com.sun.net.httpserver.HttpServer;
			import java.net.InetSocketAddress;
			import java.util.ArrayList;
			import java.util.HashMap;
			import java.util.List;
			import java.util.Map;
			import java.util.function.Function;
			import java.util.function.Supplier;
			import java.util.regex.Pattern;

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

			    // kinds

			    static final class Gate {

			        final boolean open;

			        Gate(boolean open) {
			            this.open = open;
			        }

			        String pass() {
			            if (open) {
			                return "open";
			            }
			            return shut();
			        }

			        String shut() {
			            return "shut";
			        }

			    }

			    static final Gate OPEN = new Gate(true);

			    static final Gate SHUT = new Gate(false);

			    static final Object[] PAIRS = new Object[600];

			    static final Map<Integer, String> SPARSE = new HashMap<>(1024);

			    static final class Spare {

			        final String name = "spare";

			    }

			    interface Mark {

			        String name();

			    }

			    static final class Lent implements Mark {

			        public String name() {
			            return "lent";
			        }

			    }

			    static final class Held implements Mark {

			        public String name() {
			            return held();
			        }

			    }

			    static final Object[] LENT = { new Lent() };
			    static final Object CLASSED = new String[] { "classed" };

			    static final class Seldom implements Mark {

			        public String name() {
			            return "seldom";
			        }

			    }

			    static String seldom() {
			        return new Seldom().name();
			    }

			    static final class Kept implements Mark {

			        public String name() {
			            return kept();
			        }

			    }

			    static final Mark KEPT = new Kept();

			    static int begun;

			    static final class Early {

			        static final int AT;

			        static {
			            begun++;
			            AT = begun;
			        }

			    }

			    static final class Later {

			        static final int AT;

			        static {
			            begun++;
			            AT = begun;
			        }

			    }

			    static final class Unseen {

			        final String name;

			        Unseen(String name) {
			            this.name = name;
			        }

			    }

			    static Unseen nobody;

			    static String peek(Unseen unseen) {
			        return unseen.name;
			    }

			    static final class Once implements Iterable<String>, java.util.Iterator<String> {

			        boolean done;

			        public java.util.Iterator<String> iterator() {
			            return this;
			        }

			        public boolean hasNext() {
			            return !done;
			        }

			        public String next() {
			            done = true;
			            return "once";
			        }

			    }

			    static final class Box {

			        final Object[] kept = new Object[1];

			    }

			    static final Mark HELD = new Held();

			    static final Supplier<String> UNSUPPLIED = () -> unsupplied();

			    static Supplier<String> supplied(int n) {
			        return () -> "supplied";
			    }

			    static final class Typed implements Mark {

			        public String name() {
			            return typed();
			        }

			    }

			    static final class Pinned implements Mark {

			        public String name() {
			            return pinned();
			        }

			    }

			    static final class Spread implements Mark {

			        public String name() {
			            return spread();
			        }

			    }

			    static final Spread SPREAD = new Spread();

			    static final class Link {

			        final Object next;

			        final Mark mark;

			        Link(Object next, Mark mark) {
			            this.next = next;
			            this.mark = mark;
			        }

			    }

			    static final class Spreads {

			        final Spreads next;

			        final Spread spread = new Spread();

			        Spreads(Spreads next) {
			            this.next = next;
			        }

			    }

			    static Spreads spreads;

			    static Spread spreadAt(int n) {
			        Spreads at = spreads;
			        for (int i = 0; i < n && at.next != null; i++) {
			            at = at.next;
			        }
			        return at.spread;
			    }

			    static final class Linked implements Mark {

			        public String name() {
			            return linked();
			        }

			    }

			    static final Link CHAIN = new Link(new Link(new Link(null, new Linked()), null), null);

			    static Mark last(Link at) {
			        while (at.next instanceof Link next) {
			            at = next;
			        }
			        return at.mark;
			    }

			    static Object[] firstOf(Object[] from) {
			        Object[] to = new Object[1];
			        to[0] = from[0];
			        return to;
			    }

			    static final Map<String, Integer> COUNTS = new HashMap<>();

			    static final Map<Object, String> BY_IDENTITY = new HashMap<>();

			    static final Object[] KEYS = { new Object(), new Object() };

			    static final List<Supplier<String>> MADE = new ArrayList<>();

			    static final Function<Integer, Integer> TWICE = x -> x * 2;

			    // a pattern whose loop over alternatives the regex engine ties with a cell
			    static final Pattern LOOP = Pattern.compile("(?:[a-z]|ab)+c");

			    static final StringBuilder BUFFER = new StringBuilder("started");

			    static final int[] INTS = { 3, -1 };

			    static final long[] LONGS = { 9_000_000_000L, Long.MIN_VALUE };

			    static final boolean[] FLAGS = { true, false };

			    static final double[] DOUBLES = { 0.5, -0.0 };

			    static final float[] FLOATS = { 1.5f, -0.0f };

			    static final byte[] BYTES = { -128, 127 };

			    static final char[] CHARS = { 'a', '\\u20ac' };

			    static final String SHARED = new String("shared");

			    static final String[] HOLDERS = { SHARED, SHARED };

			    static final String[] NAMES = new String[3];

			    static int identity;

			    static int LISTED;

			    static boolean started;

			    static String risky(int n) {
			        if (n > 100) {
			            throw new IllegalArgumentException("big");
			        }
			        return "ok";
			    }

			    static String rare() {
			        return "rare";
			    }

			    static String rareAgain() {
			        return String.valueOf(started).intern();
			    }

			    static String held() {
			        return "held";
			    }

			    static String kept() {
			        return "kept";
			    }

			    static boolean named(String name) {
			        return name.equals("open");
			    }

			    static String unnamed() {
			        return new Spare().name;
			    }

			    static String through() {
			        return "through";
			    }

			    static String failing() {
			        throw new UnsupportedOperationException("failing");
			    }

			    static String joined(int n, String s) {
			        return n + s;
			    }

			    static int failed() {
			        throw new UnsupportedOperationException("failed");
			    }

			    static int xored() {
			        return 1;
			    }

			    static int mixed(String s) {
			        return (s.equals("fail") ? failed() : 1) ^ xoredKept();
			    }

			    static int xoredKept() {
			        return 2;
			    }

			    static String guarded() {
			        return "guarded";
			    }

			    static final String CODES = "xy";

			    static String charred() {
			        return "charred";
			    }

			    static String charKept() {
			        return "charKept";
			    }

			    static int kindOf(Object o, int k) {
			        switch (k) {
			            case 0:
			                return 1;
			            case 4:
			                return 2;
			            default:
			                return 3;
			        }
			    }

			    static String keyed() {
			        return "keyed";
			    }

			    static String enclosed() {
			        return "enclosed";
			    }

			    static String enclosedKept() {
			        return "enclosedKept";
			    }

			    static final class Unthrown extends RuntimeException {
			    }

			    static String settled() {
			        return "settled";
			    }

			    static String untried() {
			        return "untried";
			    }

			    static String unsupplied() {
			        return "unsupplied";
			    }

			    static final class Bin {

			        Object held;

			    }

			    static final Bin[] FIRST_BINS = new Bin[30];

			    static final Bin[] OTHER_BINS = new Bin[30];

			    static String grouped() {
			        return "grouped";
			    }

			    static String groupKept() {
			        return "groupKept";
			    }

			    static int seven = 7;

			    static final Object LOCKED = new Object();

			    static String numbered() {
			        return "numbered";
			    }

			    static String numberedKept() {
			        return "numberedKept";
			    }

			    static String sized() {
			        return "sized";
			    }

			    static String sizedKept() {
			        return "sizedKept";
			    }

			    static String remmed() {
			        return "remmed";
			    }

			    static String remKept() {
			        return "remKept";
			    }

			    static class Uncast {
			    }

			    static final class Cast implements Mark {

			        public String name() {
			            return "cast";
			        }

			    }

			    static final Object UNCAST = new Uncast();

			    static final Object CAST = new Cast();

			    static String castAway() {
			        return "castAway";
			    }

			    static String castKept() {
			        return "castKept";
			    }

			    static String wordTold() {
			        return "wordTold";
			    }

			    static String binTold() {
			        return "binTold";
			    }

			    static String markTold() {
			        return "markTold";
			    }

			    static String lentKept() {
			        return "lentKept";
			    }

			    static String noneKept() {
			        return "noneKept";
			    }

			    static String anyKept() {
			        return "anyKept";
			    }

			    @SuppressWarnings("unchecked")
			    static <T> T as(Object o) {
			        return (T) o;
			    }

			    static String matchKept() {
			        return "matchKept";
			    }

			    static String matchedKept() {
			        return "matchedKept";
			    }

			    static String matched(String text) {
			        return text == null ? "" : matchedKept();
			    }

			    static final Map<Object, Object> KEYED = table("keyed");

			    static final Map<Object, Object> UNKEYED = table("unkeyed");

			    static Map<Object, Object> table(String key) {
			        Object made = rontolisp.internal.LispValues.out(Map.of(key, "here"));
			        return (Map<Object, Object>) rontolisp.internal.LispValues.in(made);
			    }

			    static String keyedAway() {
			        return "keyedAway";
			    }

			    static String unkeyedKept() {
			        return "unkeyedKept";
			    }

			    static String askedAway() {
			        return "askedAway";
			    }

			    static String anewKept() {
			        return "anewKept";
			    }

			    static String givenAway() {
			        return "givenAway";
			    }

			    static String givenKept() {
			        return "givenKept";
			    }

			    static String pickedAway() {
			        return "pickedAway";
			    }

			    static String thrownAway() {
			        return "thrownAway";
			    }

			    // a view of what it is made with, or of what that is a view of
			    record View(Object of) {

			        Object held() {
			            return of instanceof View view ? view.held() : ((Bin) of).held;
			        }

			        View again(int n) {
			            return n > 0 ? new View(this).again(n - 1) : this;
			        }

			    }

			    static View entries(Object of) {
			        return new View(of);
			    }

			    static View names(Object of) {
			        return new View(of);
			    }

			    static View each(Object of) {
			        return new View(of);
			    }

			    static String viewedAway() {
			        return "viewedAway";
			    }

			    static String viewedKept() {
			        return "viewedKept";
			    }

			    static boolean ofGates(Object context, Class<?> type) {
			        return type == Gate.class;
			    }

			    static String told(String word, Bin bin, Mark mark, Object any) {
			        Object a = word;
			        Object b = bin;
			        Object c = mark;
			        return (a instanceof Mark ? wordTold() : "") + (b instanceof Mark ? binTold() : "")
			                + (c instanceof String ? markTold() : "") + (c instanceof Lent ? lentKept() : "")
			                + (bin == null ? noneKept() : "") + (any instanceof Mark ? anyKept() : "");
			    }

			    // past

			    static String typed() {
			        return "typed";
			    }

			    static String pinned() {
			        return "pinned";
			    }

			    static String spread() {
			        return "spread";
			    }

			    static String linked() {
			        return "linked";
			    }

			    static void longer(StringBuilder out, int length) {
			        if (length > 5) {
			            out.append(joined(INTS[0], failing()));
			        }
			    }

			    static Object late;

			    static String lateThrow() {
			        if (late != null) {
			            throw new IllegalStateException("late");
			        }
			        return "fine";
			    }

			    static String lateCaught() {
			        return "caught";
			    }

			    static String catcher(Object key, int n, String tag) {
			        if (n == 10) {
			            throw new IllegalArgumentException(tag);
			        }
			        if (n == 11) {
			            throw new UnsupportedOperationException(tag);
			        }
			        if (n == 12) {
			            throw new ArithmeticException(tag);
			        }
			        if (n == 13) {
			            throw new IndexOutOfBoundsException(tag);
			        }
			        if (n == 14) {
			            throw new NegativeArraySizeException(tag);
			        }
			        try {
			            return lateThrow();
			        }
			        catch (IllegalStateException e) {
			            return lateCaught();
			        }
			    }

			    // lambdas

			    static Object gate;

			    static void waitFor() {
			        if (gate == null) {
			            throw new IllegalStateException("closed");
			        }
			    }

			    static String afterWait() {
			        return "after";
			    }

			    static String stepper() {
			        waitFor();
			        return afterWait();
			    }

			    public static void main(String[] args) throws Exception {
			        for (String word : "the quick the end".split(" ")) {
			            COUNTS.merge(word, 1, Integer::sum);
			        }
			        for (int i = 0; i < NAMES.length; i++) {
			            NAMES[i] = "of.a.package.that.is.long.Name" + i;
			        }
			        BY_IDENTITY.put(NAMES[2] + "$Inner", "inner");
			        BY_IDENTITY.put(SHUT.toString(), "named");
			        // a number no object of the heap has
			        new Object().hashCode();
			        BY_IDENTITY.put(KEYS[0], "first");
			        BY_IDENTITY.put(KEYS[1], "second");
			        new Object().hashCode();
			        String greeting = "hello";
			        Point point = new Point(3, 4);
			        MADE.add(() -> greeting + " " + point + " " + Shade.DARK.code);
			        identity = System.identityHashCode(KEYS[0]);
			        LISTED = Gate.class.getMethods().length;
			        for (int i = 0; i < PAIRS.length; i += 2) {
			            PAIRS[i] = "pair" + i;
			            PAIRS[i + 1] = i % 4 == 0 ? OPEN : SHUT;
			        }
			        SPARSE.put(1, "one");
			        for (int i = 0; i < 30; i++) {
			            spreads = new Spreads(spreads);
			        }
			        SPARSE.put(2, "two");
			        begun += Early.AT;
			        for (int i = 0; i < FIRST_BINS.length; i++) {
			            FIRST_BINS[i] = new Bin();
			            OTHER_BINS[i] = new Bin();
			        }
			        if (args.length > 5) {
			            BUFFER.append(seldom());
			        }
			        BUFFER.append('!');
			        started = true;
			        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			        server.createContext("/", exchange -> {
			            StringBuilder out = new StringBuilder();
			            if (!started) {
			                out.append("not yet started");
			            }
			            String risk;
			            try {
			                risk = risky(INTS[0]);
			            }
			            catch (IllegalStateException e) {
			                risk = rare();
			            }
			            out.append(OPEN.pass()).append(PAIRS[598]).append(SPARSE.get(2)).append(risk);
			            out.append(named("open") ? "named" : unnamed()).append(named("shut") ? unnamed() : "");
			            Object[] copy = LENT.clone();
			            out.append(((Mark) copy[0]).name()).append(copy[0] instanceof Seldom ? "seldom" : "");
			            Object[] lone = { new Object() };
			            out.append(lone).append(lone[0]).append(KEPT);
			            ArrayList<Object> typedOnes = new ArrayList<>();
			            typedOnes.add(new Typed());
			            Object typedArray = typedOnes.toArray();
			            out.append(typedArray.getClass().getName()).append(CLASSED.getClass().getName());
			            out.append(firstOf(new Object[] { new Pinned() }).length);
			            try {
			                out.append(firstOf((Object[]) lone[0]).length);
			            }
			            catch (ClassCastException e) {
			                out.append("no array");
			            }
			            if (lone[0] instanceof Mark mark) {
			                out.append(mark.name());
			            }
			            // supplied
			            // pasts
			            Object some = MANY[exchange.getRequestURI().getPath().length() % MANY.length];
			            out.append(some);
			            out.append(heavy((Object[]) some));
			            if (some instanceof Hidden hidden) {
			                out.append(hidden.secret());
			            }
			            try {
			                out.append(((Mark) copy[0].getClass().getDeclaredConstructor().newInstance()).name());
			            }
			            catch (ReflectiveOperationException e) {
			                out.append(e);
			            }
			            Box b1 = new Box();
			            Box b2 = new Box();
			            Box b3 = new Box();
			            Box b4 = new Box();
			            Box b5 = new Box();
			            Box b6 = new Box();
			            Box b7 = new Box();
			            Box b8 = new Box();
			            Box b9 = new Box();
			            Object[][] boxes = { b1.kept, b2.kept, b3.kept, b4.kept, b5.kept, b6.kept, b7.kept, b8.kept,
			                    b9.kept };
			            boxes[exchange.getRequestURI().getPath().length() - 1][0] = "put";
			            out.append(b1.kept[0] != null ? through() : "");
			            for (String each : new Once()) {
			                out.append(each);
			            }
			            int length = exchange.getRequestURI().getPath().length();
			            FIRST_BINS[length % FIRST_BINS.length].held = "written";
			            if (OTHER_BINS[0].held != null) {
			                out.append(grouped());
			            }
			            if (FIRST_BINS[1].held != null) {
			                out.append(groupKept());
			            }
			            if (System.identityHashCode(KEYS[0]) != identity) {
			                out.append(numbered());
			            }
			            if (System.identityHashCode(lone[0]) == identity) {
			                out.append(numberedKept());
			            }
			            if (PAIRS.length != 600) {
			                out.append(sized());
			            }
			            if (new Object[length].length == 3) {
			                out.append(sizedKept());
			            }
			            if (seven % 4 != 3) {
			                out.append(remmed());
			            }
			            if (length % 4 == 3) {
			                out.append(remKept());
			            }
			            try {
			                Mark cast = (Mark) (length % 2 == 0 ? UNCAST : CAST);
			                if (cast instanceof Uncast) {
			                    out.append(castAway());
			                }
			                out.append(cast.name());
			            }
			            catch (ClassCastException e) {
			                out.append("no mark");
			            }
			            if ((Mark) (length > 100 ? null : CAST) == null) {
			                out.append(castKept());
			            }
			            if (length > 4000) {
			                Object[] given = (Object[]) some;
			                given[0] = new Lent();
			                out.append(told(as(some), as(some), as(some), some));
			                Object either = length > 4001 ? spreadAt(length) : given[0];
			                Object again = length > 4002 ? SPREAD : either;
			                out.append(either == null).append(again == null);
			                if (given[0] instanceof Mark mark) {
			                    out.append(mark.name());
			                }
			                given[0] = CHAIN;
			                Object chain = given[0];
			                given[0] = new Link(given, null);
			                out.append(last((Link) chain).name());
			            }
			            java.util.regex.Matcher matcher = LOOP.matcher(exchange.getRequestURI().getPath());
			            if (matcher.find()) {
			                Object match = matcher.group();
			                out.append(match instanceof String ? matchKept() : "").append(matched(matcher.group()));
			            }
			            synchronized (LOCKED) {
			                out.append(LOCKED == null);
			            }
			            try {
			                out.append(peek(nobody));
			            }
			            catch (NullPointerException e) {
			                out.append("none");
			            }
			            longer(out, length);
			            if (length > 7) {
			                out.append(failed() ^ xored());
			            }
			            if (length > 8) {
			                out.append(mixed("fail"));
			            }
			            out.append(mixed("pass"));
			            try {
			                out.append(stepper());
			            }
			            catch (IllegalStateException e) {
			                out.append("closed");
			            }
			            gate = "open";
			            out.append(catcher(KEYS[0], length, "a")).append(catcher(KEYS[0], length, "b"));
			            Object settling = null;
			            try {
			                settling = OPEN.pass();
			            }
			            catch (Unthrown e) {
			                settling = null;
			            }
			            if (settling == null) {
			                out.append(settled());
			            }
			            Object tried = null;
			            try {
			                tried = catcher(KEYS[1], length, "c");
			            }
			            catch (IllegalArgumentException e) {
			                out.append("not tried");
			            }
			            if (tried == null) {
			                out.append(untried());
			            }
			            if (CODES.charAt(1) == 'q') {
			                out.append(charred());
			            }
			            if (BUFFER.toString().charAt(0) == 'q') {
			                out.append(charKept());
			            }
			            if (kindOf(OPEN, 4) == 1) {
			                out.append(keyed());
			            }
			            out.append(kindOf(OPEN, 0));
			            if (K3.class.getEnclosingClass() == null) {
			                out.append(enclosed());
			            }
			            if (K3.class.getEnclosingClass() != null) {
			                out.append(enclosedKept());
			            }
			            if (KEYED.get("keyed") == null) {
			                out.append(keyedAway());
			            }
			            if (length > 9) {
			                UNKEYED.remove("unkeyed");
			            }
			            if (UNKEYED.get("unkeyed") == null) {
			                out.append(unkeyedKept());
			            }
			            for (Class<?> each : Lent.class.getInterfaces()) {
			                if (each == null) {
			                    out.append(askedAway());
			                }
			            }
			            if (Lent.class.getInterfaces() != Lent.class.getInterfaces()) {
			                out.append(anewKept());
			            }
			            if (ofGates(OPEN, Point.class)) {
			                out.append(givenAway());
			            }
			            if (ofGates(OPEN, Gate.class)) {
			                out.append(givenKept());
			            }
			            if (PICKED[length % PICKED.length] == Gate.class) {
			                out.append(pickedAway());
			            }
			            try {
			                out.append(catcher(KEYS[1], length, "d"));
			            }
			            catch (IllegalStateException e) {
			                out.append(thrownAway());
			            }
			            Bin binned = new Bin();
			            binned.held = "binned";
			            if (each(names(entries(new Bin()))).held() != null) {
			                out.append(viewedAway());
			            }
			            if (each(names(entries(binned))).again(length).held() != null) {
			                out.append(viewedKept());
			            }
			            late = "set";
			            out.append(Early.AT).append(Later.AT);
			            // lambdas made
			            if (length > 6) {
			                if (failing().isEmpty()) {
			                    out.append(guarded());
			                }
			            }
			            out.append(COUNTS).append(BY_IDENTITY.get(KEYS[0])).append(MADE.get(0).get())
			                .append(TWICE.apply(21)).append(BUFFER).append(INTS[0]).append(LONGS[0]).append(FLAGS[0])
			                .append(DOUBLES[0]).append(FLOATS[0]).append(BYTES[0]).append(CHARS[0])
			                .append(HOLDERS[0] == HOLDERS[1]).append(NAMES[1])
			                .append(exchange.getRequestURI().getPath().intern() == "/")
			                .append(LOOP.matcher("abc").matches()).append(identity).append(KINDS.length);
			            byte[] body = out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
			            exchange.sendResponseHeaders(200, body.length);
			            exchange.getResponseBody().write(body);
			            exchange.close();
			        });
			        server.start();
			        System.err.println("on the error stream");
			        System.out.write(new byte[] { 111, 99, 116, 101, 116, 115 }, 0, 6);
			        System.out.write(10);
			        System.out.println("listening " + server.getAddress().getPort());
			    }

			}
			""".replace("// kinds", kinds(70))
		.replace("// supplied", supplied(30))
		.replace("// pasts", pasts(70))
		.replace("// past", heavy(150));

	// More lambdas, each of a place of its own, than the walk keeps the instances of one
	// class apart for (StartupFold.NEWS): the last ones made are known by their class.
	private static final int LAMBDAS = 601;

	// COUNT functions, each making a lambda of a place of its own, the last of which
	// calls a function only for the argument 1, and one the start-up made
	private static String lambdas(int count) {
		StringBuilder made = new StringBuilder("""
				interface Fn {
				    int apply(int x);
				}
				static final Fn KEEP = x -> x + 1;
				static int rarely() {
				    return 7;
				}
				static int viaAny() {
				    return 8;
				}
				""");
		for (int i = 0; i < count - 1; i++) {
			made.append("static Fn f").append(i).append("() {\n    return x -> x + ").append(i).append(";\n}\n");
		}
		return made.append("static Fn f")
			.append(count - 1)
			.append("() {\n    return x -> viaAny() + (x == 1 ? rarely() : 0);\n}\n")
			.toString();
	}

	// the lambdas made, each called with 2 through the array holding them all, and the
	// one the start-up made called with 1; whether one is a Fn is asked, so that a Fn
	// lambda is an instance of a class of its own
	private static String lambdasMade(int count) {
		StringBuilder made = new StringBuilder("Fn[] fns = {");
		for (int i = 0; i < count; i++) {
			made.append(i == 0 ? " " : ", ").append('f').append(i).append("()");
		}
		return made.append(" };\nout.append(fns[length % fns.length].apply(2)).append(KEEP.apply(1));\n")
			.append("Object fn = fns[length % fns.length];\nout.append(fn instanceof Fn);\n")
			.toString();
	}

	// COUNT suppliers, each made by a call of one maker with an argument of its own, and
	// what one supplies
	private static String supplied(int count) {
		StringBuilder supplied = new StringBuilder("Object[] supplied = {");
		for (int i = 0; i < count; i++) {
			supplied.append(i == 0 ? " " : ", ").append("supplied(").append(i).append(')');
		}
		return supplied.append(" };\nout.append(((Supplier<?>) supplied[exchange.getRequestURI().getPath().length()")
			.append(" % supplied.length]).get());\n")
			.toString();
	}

	// a class whose objects only arrays the handler makes hold, a function of a body of
	// LINES lines, more than a function of a long body keeps walks apart for, and more
	// arrays than a value keeps apart
	private static String heavy(int lines) {
		StringBuilder body = new StringBuilder("static final Object[] MANY = {");
		for (int i = 0; i < 140; i++) {
			body.append(i == 0 ? " " : ", ").append("new Object[0]");
		}
		body.append("""
				 };
				static final class Hidden {
				    String shown() {
				        return "shown";
				    }
				    String secret() {
				        return "secret";
				    }
				}
				static int heavy(Object[] a) {
				    int n = 0;
				""");
		for (int i = 0; i < lines; i++) {
			body.append("if (a.length == ").append(i).append(") { n += ").append(i).append("; }\n");
		}
		return body.append("""
				    if (a[0] instanceof Hidden h) {
				        n += h.shown().length();
				    }
				    return n;
				}
				""").toString();
	}

	// COUNT calls of heavy, each with an array of its own
	private static String pasts(int count) {
		StringBuilder calls = new StringBuilder();
		for (int i = 0; i < count; i++) {
			calls.append("out.append(heavy(new Object[] { new Hidden() }));\n");
		}
		return calls.toString();
	}

	private static String kinds(int count) {
		StringBuilder classes = new StringBuilder();
		StringBuilder instances = new StringBuilder("static final Object[] KINDS = {");
		// the class objects of more of them than a value keeps instances apart
		StringBuilder picked = new StringBuilder("static final Class<?>[] PICKED = {");
		for (int i = 0; i < count; i++) {
			classes.append("record K").append(i).append("(int n) {\n}\n");
			instances.append(i == 0 ? " " : ", ").append("new K").append(i).append('(').append(i).append(')');
			if (i < 30) {
				picked.append(i == 0 ? " " : ", ").append('K').append(i).append(".class");
			}
		}
		return classes.append(instances).append(" };\n").append(picked).append(" };").toString();
	}

	// A program whose handler looks two methods of the JDK's interfaces up by their
	// names, calls each on an object of its own class, and lists the methods of a class.
	// It holds every region of the tz database, for a name its start-up computes; the
	// handler asks for GMT, takes a monitor the start-up took in two regions -- one it
	// may wait in, and one only the start-up could --, and starts a thread nothing
	// interrupts
	private static final String LOOKED = """
			import com.sun.net.httpserver.HttpServer;
			import java.lang.reflect.Method;
			import java.net.InetSocketAddress;
			import java.time.ZoneId;
			import java.util.Iterator;
			import java.util.List;
			import java.util.TimeZone;

			public class Looked {

			    static final class Both implements Iterable<String>, AutoCloseable {

			        public Iterator<String> iterator() {
			            return listed().iterator();
			        }

			        public void close() {
			            shut();
			        }

			    }

			    static final class Other implements AutoCloseable {

			        public void close() {
			        }

			    }

			    static List<String> listed() {
			        return List.of("listed");
			    }

			    static void shut() {
			        System.out.println("shut");
			    }

			    static synchronized void waits(int length) throws InterruptedException {
			        if (length > 7) {
			            Looked.class.wait(1);
			        }
			    }

			    static boolean starting = true;

			    static synchronized int passes(int length) throws InterruptedException {
			        if (starting) {
			            Thread.sleep(0);
			        }
			        return length;
			    }

			    public static void main(String[] args) throws Exception {
			        waits(passes(0));
			        starting = false;
			        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
			        server.createContext("/", exchange -> {
			            StringBuilder out = new StringBuilder();
			            try {
			                waits(passes(exchange.getRequestURI().getPath().length()));
			                Method iterator = Iterable.class.getMethod("iterator");
			                out.append(iterator.invoke(new Both()) != null);
			                Method close = AutoCloseable.class.getMethod("close");
			                close.invoke(new Other());
			                Thread beside = new Thread(() -> out.append("beside"));
			                beside.start();
			                beside.join();
			                out.append(String.class.getMethods().length);
			                out.append(ZoneId.of("GMT")).append(TimeZone.getTimeZone("GMT").getID());
			            }
			            catch (Exception ex) {
			                out.append(ex);
			            }
			            byte[] body = out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
			            exchange.sendResponseHeaders(200, body.length);
			            exchange.getResponseBody().write(body);
			            exchange.close();
			        });
			        server.start();
			        System.out.println("listening in " + ZoneId.of(args.length > 0 ? args[0] : "Europe/Paris"));
			    }

			}
			""";

	@Test
	void theHeapAStartUpLeftIsMadeAgainFromTheImage(@TempDir Path dir) throws Exception {
		CompileFrontendAccess.Program program = closedReactor(dir, "Heap",
				HEAP.replace("// lambdas made", lambdasMade(LAMBDAS)).replace("// lambdas", lambdas(LAMBDAS)));
		// an interface of the host the start-up asks nothing of is imported as it was
		List<LispVal> importing = new ArrayList<>(program.forms());
		importing.add(0, HOST_STORE);
		// a constant that is the backend's is the module's where the start-up runs
		LispVal limit = LispReader.readAllFromString("(defvar |Heap.limit| most-positive-fixnum)").get(0);
		importing.add(1, limit);
		StartupImage.Run constants = new StartupImage.Run(program.features());
		assertThat(constants.evaluate(List.of(limit), 0)).isNull();
		assertThat(constants.valueOf(new LispSymbol("Heap.limit"))).isEqualTo(new LispInteger((1L << 30) - 1));
		StartupImage.Outcome outcome = StartupImage.apply(importing, program.features(), StartupImage.Level.CONFIG,
				null);
		assertThat(outcome.declined()).isNull();
		// the fine walk and the walk without its facts side by side decide what they
		// decide one after the other
		System.setProperty("rontolisp.startup-image.fold.sequential", "true");
		try {
			StartupImage.Outcome oneByOne = StartupImage.apply(importing, program.features(), StartupImage.Level.CONFIG,
					null);
			assertThat(oneByOne.declined()).isNull();
			assertThat(oneByOne.program().stream().map(LispVal::print).toList())
				.isEqualTo(outcome.program().stream().map(LispVal::print).toList());
		}
		finally {
			System.clearProperty("rontolisp.startup-image.fold.sequential");
		}
		// whatever thread the scheduler runs which walk on, the side-by-side walks leave
		// the same program each time
		for (int i = 0; i < 8; i++) {
			StartupImage.Outcome again = StartupImage.apply(importing, program.features(), StartupImage.Level.CONFIG,
					null);
			assertThat(again.declined()).isNull();
			assertThat(again.program().stream().map(LispVal::print).toList())
				.isEqualTo(outcome.program().stream().map(LispVal::print).toList());
		}
		List<String> forms = outcome.program().stream().map(LispVal::print).toList();
		assertThat(forms).contains(HOST_STORE.print());
		// octets written on a standard stream are what the module writes, as text is
		assertThat(forms).anyMatch(form -> form.startsWith("(WRITE-STRING \"octets\nlistening "));
		// the flag the start-up set decides the handler's test: its other arm is a trap,
		// and so is the body of a closure the start-up left that no run calls -- the
		// server's turn, which a module the host calls for each request never takes
		assertThat(forms).anyMatch(form -> form.contains("(IF (NOT |Heap.started|) (RONTOLISP::%STARTUP-UNREACHED))"))
			.anyMatch(form -> form.contains("(LAMBDA (SOONEST) (RONTOLISP::%STARTUP-UNREACHED))"));
		// a method is walked for the object it is called on, an exception thrown is one
		// of its class, an object read back from a copy of an array is one the array was
		// handed out with: what the shut gate, the clause no exception passes and the
		// mark the program kept to itself call is dropped; a function is walked for the
		// literal it is called with too, where it compares it with one, so what neither
		// name's answer leads to is dropped as well; an element read is what its
		// container holds, not what was handed out elsewhere, so no entry is compared;
		// and a class object a run makes where the handler first asks for it is known
		// before, so the constructor asked of it is that class's and the kept mark's is
		// not called. A write through the one container that stands for all of a place
		// may be into each: what reading it back from the first leads to is kept. A
		// method answering its object is no type test: the iterator it answers is
		// iterated. A call one of whose arguments never returns is made by no run, and
		// an if whose test never returns takes neither arm: what only they name is
		// dropped too -- a built-in's call too, but where one walk of its function makes
		// it. So is main, and what only main calls: the image stands for the entry that
		// runs it. An object of a class the program keeps to itself whose text and
		// identity hash are taken beside one handed out is not handed out with it -- the
		// function writing the text is walked for each object, and the run time's table
		// of identities is keyed by both, its keys read nowhere --, so the mark that
		// object may be is none of its class. Nor is it the mark of an array whose class
		// was asked (what an array may hold is no element of it), the one a helper
		// copies where another call of it copies what was handed out (what a container
		// of a place is given joins what another was given only where a walk reads them
		// all), or an instance of the class of the one a value holds beside it (that
		// class stays apart beside what was handed out, and stands for one of it joined
		// after it). A slot that comes to hold what was handed out hands out the instance
		// it held, whose own slot is written to the same: what the last link of the chain
		// calls is kept. A function called with more arrays than its walks keep apart
		// walks the rest together, apart from its walk
		// for what was handed out: what the objects those arrays hold lead to is walked,
		// and none of them is what was handed out. The objects of lambdas of one place,
		// more
		// than a value keeps, are the one standing for each before they are any of their
		// class: what the one the start-up made calls is dropped. What follows a call
		// whose answer is dropped, of a function that returns only after a later write,
		// is kept; so is a clause taking what a function throws only after a later write,
		// though the function holding it throws anything already. A lambda the start-up
		// made calls what it holds, not what lambdas known only by their class were made
		// with: what the last of those calls for the argument only the start-up's is
		// called with is dropped, what it calls for any is kept. A character of a text
		// read at a constant place is the text's where the program is compiled: what a
		// test of it no run passes leads to is dropped, what a test of a string the run
		// makes leads to is kept. A function comparing its argument with an integer by
		// eql, a switch's, is walked for each it is called with: what the answer for
		// another leads to is dropped. A method is entered with an instance of its class,
		// never with nil: of the text of what was handed out, a search over the classes'
		// layouts, the arm of a record no instance of which was handed out is no call a
		// run makes, and the record's toString is dropped. After an assignment a local no
		// closure shares holds what was assigned, after a try that assigns it too where
		// no clause runs: what the null test of one assigned there leads to is dropped,
		// what that of one whose clause may run before the assignment leads to is kept.
		// The objects of an array of the heap, more than a value keeps, are that array's
		// group before they are any of their class: a write through one of them is into
		// each of those, not into those of another array -- what the test of one of the
		// other array's leads to is dropped, what that of one of the written array's
		// leads to is kept. The identity hash of an object the start-up numbered, the
		// length of a vector of the heap and the remainder of known integers are known:
		// what their tests no run passes lead to is dropped, what those of an object or a
		// vector the run makes and of the request's length lead to is kept. A class's
		// place
		// among those a table over the class objects reads off a text is the text's where
		// the program is compiled: what the test of a known class's enclosing class no
		// run passes leads to is dropped, what the other leads to is kept. What a cast
		// lets through is nil or an instance of its type: what the test of a class the
		// type excludes leads to is dropped, what the test of nil leads to is kept. What
		// a method is given is null or of its parameter's type, what was handed out given
		// to it or not (the language throws where an unchecked cast hands it another):
		// what the test of a class a string's, a class's or an interface's parameter
		// excludes leads to is dropped; what the test of null, of a class implementing
		// the interface and of an Object parameter lead to is kept. A copy of what may be
		// a string is one: what the test of a match's text leads to is kept, where it is
		// made and where a method takes it for a String. A key the start-up left in a
		// hash table is there while no code takes one out of it; the interfaces of a
		// class object are those the class answers where the program is compiled, in an
		// array a run makes anew each time; a method of no receiver is walked for each
		// class object it is given; a value keeps more class objects apart than other
		// instances, and a walk every class of exception it ends with: what the tests of
		// them no run passes lead to is dropped; what the test of a key a run may take
		// out, that of two such arrays being one and that of the class object given lead
		// to is kept. Objects a place makes are told apart by the one each is made with
		// first, however many places are between them and what they are views of, until a
		// view is made of one its own place made: what the test of what the empty bin's
		// view holds leads to is dropped, what that of the filled one's leads to is kept.
		// The call a use of a class begins with is none where the start-up
		// initialized the class, and its initializer dropped; that of a class only the
		// handler uses is kept
		assertThat(forms).anyMatch(form -> form.startsWith("(DEFUN |Heap.Gate.pass()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.Lent.name()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.named(String)|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.through()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.Once.next()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.Hidden.shown()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.supplied(int)|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.lateCaught()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.afterWait()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.viaAny()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.charKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.untried()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.groupKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.numberedKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.sizedKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.remKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.enclosedKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.castKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.lentKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.noneKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.anyKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.matchKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.matchedKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.unkeyedKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.anewKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.givenKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.viewedKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.linked()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.mixed(String)|") && form.contains("|Heap.xoredKept()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Heap.Later.<clinit>|"))
			.noneMatch(form -> form.contains("|Heap.Early.<clinit>|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.xored()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.main(String[])|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.seldom()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.Gate.shut()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.rare()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.held()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.kept()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.unnamed()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.joined(int,String)|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.guarded()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.typed()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.pinned()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.spread()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.Hidden.secret()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.unsupplied()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.rarely()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.charred()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.keyed()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.settled()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.grouped()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.numbered()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.sized()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.remmed()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.enclosed()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.castAway()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.wordTold()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.binTold()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.markTold()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.keyedAway()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.askedAway()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.givenAway()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.pickedAway()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.thrownAway()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.viewedAway()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Heap.K17.toString()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |java.util.HashMap.Node.equals(Object)|"))
			// nothing a request reaches waits, so no thread ever finds a monitor held
			.noneMatch(form -> form.contains("(RONTOLISP::%JAVA-MONITOR-ENTER ")
					|| form.contains("(RONTOLISP::%JAVA-MONITOR-PASS "));
		// a text the start-up made is in the image once: the strings beginning with it,
		// and the one that is another and a tail, are made of it; a literal string of
		// the heap no code spells is a piece of one text, the decoder's, and not one of
		// the literals' vector
		assertThat(forms).filteredOn(form -> form.startsWith("(RONTOLISP::%STARTUP-IMAGE "))
			.singleElement(STRING)
			.doesNotContain("of.a.package.that.is.long.Name");
		assertThat(forms).filteredOn(form -> form.startsWith("(SETQ RONTOLISP::%STARTUP-TEXT "))
			.singleElement(STRING)
			.containsOnlyOnce("of.a.package.that.is.long.Name");
		// the decoder is the one of this heap: it makes the kinds the heap holds, no
		// other
		assertThat(forms).filteredOn(form -> form.startsWith("(DEFUN RONTOLISP::%STARTUP-TYPED "))
			.singleElement(STRING)
			.contains("'BIT", "'SINGLE-FLOAT")
			.doesNotContain("DOUBLE-FLOAT");
		// an array of strings between gates names the strings by a cursor of their own
		// and the gates as hot objects, worth the decoder's part reading them; a map's
		// table of empty buckets at its end is filled up to its last entry; the structure
		// of a class only a dropped function makes is not laid out, a kept one's is, nor
		// that of one only the start-up could have made, which the handler tests for, nor
		// that of one no run makes whose field kept code reads: a read of null, the
		// exception a JDK throws
		assertThat(forms).anyMatch(form -> form.startsWith("(DEFUN RONTOLISP::%STARTUP-FAR "));
		assertThat(forms).filteredOn(form -> form.startsWith("(DEFUN RONTOLISP::%STARTUP-FILL-ALL "))
			.singleElement(STRING)
			.contains("(15 (DOTIMES");
		assertThat(forms).anyMatch(form -> form.startsWith("(DEFSTRUCT (|Heap$Gate|"))
			.noneMatch(form -> form.startsWith("(DEFSTRUCT (|Heap$Spare|"))
			.noneMatch(form -> form.startsWith("(DEFSTRUCT (|Heap$Seldom|"))
			.noneMatch(form -> form.startsWith("(DEFSTRUCT (|Heap$Unseen|"));
		assertThat(forms).anyMatch(form -> form
			.equals("(DEFUN |Heap.peek(Heap.Unseen)| (|unseen|) " + "(PROGN |unseen| (RONTOLISP::%JAVA-NPE)))"));
		StartupImage.Run started = new StartupImage.Run(program.features(), null, StartupImage.Level.CONFIG);
		assertThat(started.evaluate(program.forms(), entry(program.forms()))).isNull();
		StartupImage.Run made = new StartupImage.Run(program.features());
		assertThat(made.evaluate(outcome.program(), outcome.program().size() - 1)).isNull();
		assertThat(made.written()).isEqualTo(started.written())
			.isEqualTo("[error] on the error stream\noctets\nlistening 0\n");
		List<String> globals = new ArrayList<>();
		for (LispVal form : program.forms()) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.DEFVAR.equals(head.name()) && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name) {
				globals.add(name.name());
			}
		}
		IdentityHashMap<LispVal, LispVal> pairs = new IdentityHashMap<>();
		List<String> leftOut = new ArrayList<>();
		int forgotten = 0;
		// The program compares two strings by reference, so its constants are interned
		// where it starts: the table intern() answers from holds of them what something
		// else holds -- a constant the handler reads --, not the one of a function the
		// fold dropped
		String interned = "RONTOLISP::%JAVA-INTERNED";
		List<String> pool = texts(started.valueOf(new LispSymbol(interned)));
		List<String> kept = texts(made.valueOf(new LispSymbol(interned)));
		assertThat(pool).contains("open", "rare");
		assertThat(kept).contains("open").doesNotContain("rare");
		assertThat(pool).containsAll(kept);
		globals.remove(interned);
		// the numbers the objects were given are no table of the image's: the module asks
		// for each again, in the order the start-up did, and for one of no object where
		// the image has not the one that had it
		String identities = "RONTOLISP::%JAVA-IDENTITIES";
		assertThat(forms).filteredOn(form -> form.startsWith("(DEFUN RONTOLISP::%STARTUP-MAKE-RARE "))
			.singleElement(STRING)
			.contains("'EQUAL)")
			.doesNotContain("'EQ)");
		globals.remove(identities);
		for (String name : globals) {
			LispVal was = started.valueOf(new LispSymbol(name));
			LispVal is = made.valueOf(new LispSymbol(name));
			if (is == null) {
				// no code kept after the start-up reads it: left unbound
				leftOut.add(name);
			}
			else {
				assertThat(was).as(name).isNotNull();
				forgotten += sameHeap(name, was, is, pairs);
			}
		}
		// the methods Gate's class object listed at the start-up, which the module lists
		// again
		assertThat(forgotten).isPositive();
		List<LispHashTable.Entry> numbered = entries(started.valueOf(new LispSymbol(identities)));
		List<LispHashTable.Entry> again = entries(made.valueOf(new LispSymbol(identities)));
		assertThat(again).hasSameSizeAs(numbered);
		int others = 0;
		for (int i = 0; i < numbered.size(); i++) {
			assertThat(again.get(i).value()).isEqualTo(numbered.get(i).value());
			LispVal pair = pairs.get(numbered.get(i).key());
			if (pair == null) {
				others++;
			}
			else {
				assertThat(again.get(i).key()).isSameAs(pair);
			}
		}
		assertThat(others).isBetween(2, numbered.size() - 2);
		// an array whose vector does not tell its class was given it again
		assertThat(pairs.keySet()).anyMatch(was -> was instanceof LispArray array && array.javaClass() != null);
		assertThat(globals).contains("Heap.COUNTS", "Heap.BY_IDENTITY", "Heap.MADE", "Heap.HOLDERS");
		assertThat(leftOut).isNotEmpty().doesNotContain("Heap.COUNTS", "Heap.BY_IDENTITY", "Heap.MADE", "Heap.HOLDERS");
		// A table over the class objects answering a class's members reads a text where
		// the program runs, so of a class object of the heap it answers what the
		// start-up's interpreter answers: a method looked up by its name in a known class
		// is that method, called through its use alone -- what another method of the
		// object it is called on calls is dropped, what its own calls and what the other
		// lookup's calls are kept. And what a class object keeps of a question a walk
		// asked, the methods the handler lists of a class, is none of the image's: it is
		// made as the start-up left it. A zone whose offset never changes is known by its
		// name alone, compared and begun with as constants are where the program is
		// compiled: no request reads the table of the regions, which is dropped
		CompileFrontendAccess.Program looked = closedReactor(dir, "Looked", LOOKED);
		StartupImage.Outcome told = StartupImage.apply(looked.forms(), looked.features(), StartupImage.Level.CONFIG,
				null);
		assertThat(told.declined()).isNull();
		assertThat(told.program().stream().map(LispVal::print).toList())
			.anyMatch(form -> form.startsWith("(DEFUN |Looked.listed()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |Looked.Other.close()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.ZoneId.named(String)|"))
			.noneMatch(form -> form.startsWith("(DEFUN |Looked.shut()|"))
			.noneMatch(form -> form.contains("America/,Asia/,Europe/"))
			// a request that waits holding a monitor enters it; one another request may
			// find held in a region no request waits in is passed, by a function no other
			// code of the program calls
			.anyMatch(form -> form.startsWith("(DEFUN |Looked.waits(int)|")
					&& form.contains("(RONTOLISP::%JAVA-MONITOR-ENTER '|Looked|)"))
			.anyMatch(form -> form.startsWith("(DEFUN |Looked.passes(int)|")
					&& form.contains("(RONTOLISP::%JAVA-MONITOR-PASS '|Looked|)"))
			// a structure's constructor the run time writes out as a function makes its
			// instance where it is called, each slot what it is given: no slot of a
			// thread's record but the one naming it holds the thread, so none is found
			// interrupted, and the exception that ends its wait is none a request makes
			.noneMatch(form -> form.startsWith("(DEFUN |InterruptedException.new()|"))
			.filteredOn(form -> form.startsWith("(DEFUN RONTOLISP::%JAVA-MONITOR-PASS "))
			.hasSize(1);
		// the monitor the start-up entered is none of the image's: nothing is left of one
		// no thread is in
		StartupImage.Run entered = new StartupImage.Run(looked.features());
		assertThat(entered.evaluate(told.program(), told.program().size() - 1)).isNull();
		assertThat(entered.valueOf(new LispSymbol("RONTOLISP::%JAVA-HOLDS"))).isEqualTo(LispNil.INSTANCE);
	}

	@Test
	void aStartUpReadsTheClockOfTheBuildAndOneReadingItsHostOrNotEndingRunsWhereTheModuleStarts(@TempDir Path dir)
			throws Exception {
		long before = System.currentTimeMillis() / 60_000;
		CompileFrontendAccess.Program clock = closedReactor(dir, "Clock", HEAP.replace("class Heap", "class Clock")
			.replace("static Object late;",
					"static Object late; record Stamp(long at) { } static Stamp stamp; static Object boxed;"
							+ " static int lapsed; static java.time.Instant began; static java.time.Instant beganMillis;"
							+ " static int seeded; static java.util.Calendar calendar;"
							+ " static String restamped() { return \"restamped\"; }")
			.replace("identity = System.identityHashCode(KEYS[0]);",
					"identity = (int) (System.currentTimeMillis() / 1000);"
							+ " stamp = new Stamp(System.currentTimeMillis() + 30_000); boxed = System.nanoTime();"
							+ " lapsed = (int) System.currentTimeMillis(); began = java.time.Instant.now();"
							+ " beganMillis = java.time.Instant.ofEpochMilli(System.currentTimeMillis());"
							+ " long read = System.currentTimeMillis(); seeded = (((int) read) + ((int) (read >>> 32))) | 1;"
							+ " calendar = new java.util.GregorianCalendar(java.util.TimeZone.getTimeZone(\"UTC\"),"
							+ " java.util.Locale.US);")
			.replace("if (PAIRS.length != 600) {",
					"if (stamp.at() != 1_700_000_030_000L || (Long) boxed != 1_700_000_000_000_000_000L"
							+ " || lapsed == 0 || began.getNano() != 0 || beganMillis.getEpochSecond() != 1_700_000_000L"
							+ " || seeded == 7 || calendar.get(java.util.Calendar.YEAR) != 2023)"
							+ " { out.append(restamped()); } if (PAIRS.length != 600) {")
			.replace("exchange.getRequestURI().getPath().intern()", "rareAgain()"));
		// its handler interns but the line of a text table, which the fold knows: the
		// text of a constant only the start-up's table holds
		clock.forms()
			.replaceAll(form -> !form.print().startsWith("(DEFUN |Clock.rareAgain()|") ? form
					: LispReader
						.readAllFromString("(defun |Clock.rareAgain()| nil"
								+ " (rontolisp::%java-intern (rontolisp::%java-text-line \"11rare\n\" 1 1)))")
						.get(0));
		// a start-up that keeps the clock's reading in a unit it gives -- seconds in an
		// int, milliseconds and a deadline in a long field, nanoseconds boxed,
		// milliseconds in an int that wraps, an instant's seconds -- or the nanoseconds
		// of
		// its second at a precision -- an instant's, of the reading's and of its
		// milliseconds -- depends on it only there: a second run at another reading
		// leaves those values apart by the two readings' difference (in 32 bits where the
		// value is an int), or at each run's nanoseconds of its second, so CONFIG (the
		// build's answers) keeps the image and the module writes each again from its own
		// clock as it starts, an instant's two fields of one reading
		StartupImage.Outcome stamped = StartupImage.apply(clock.forms(), clock.features(), StartupImage.Level.CONFIG,
				"1700000000");
		assertThat(stamped.declined()).isNull();
		assertThat(stamped.warning()).isNull();
		// the second run on a thread of its own, beside the first, leaves the program the
		// two runs leave one after the other
		StartupImage.Outcome beside = StartupImage.apply(clock.forms(), clock.features(), StartupImage.Level.CONFIG,
				"1700000000", 16L << 20);
		assertThat(beside.declined()).isNull();
		assertThat(beside.program().stream().map(LispVal::print).toList())
			.isEqualTo(stamped.program().stream().map(LispVal::print).toList());
		StartupImage.Run later = new StartupImage.Run(clock.features(), "1700000000", StartupImage.Level.CONFIG)
			.atAnotherClock();
		assertThat(later.evaluate(stamped.program(), stamped.program().size() - 1)).isNull();
		long laterNanos = StartupImage.otherClockNanos(1_700_000_000_000_000_000L);
		assertThat(later.unixNanos).isEqualTo(laterNanos);
		assertThat(later.valueOf(new LispSymbol("Clock.identity"))).isInstanceOfSatisfying(LispInteger.class,
				seconds -> assertThat(seconds.value()).isEqualTo((int) (laterNanos / 1_000_000_000L)));
		assertThat(later.valueOf(new LispSymbol("Clock.stamp"))).isInstanceOfSatisfying(LispInstance.class,
				made -> assertThat(made.slot(made.layout().slotIndex("at")))
					.isEqualTo(new LispInteger(laterNanos / 1_000_000L + 30_000)));
		assertThat(later.valueOf(new LispSymbol("Clock.boxed"))).isInstanceOfSatisfying(LispCons.class,
				boxed -> assertThat(boxed.car()).isEqualTo(new LispInteger(laterNanos)));
		assertThat(later.valueOf(new LispSymbol("Clock.lapsed")))
			.isEqualTo(new LispInteger((int) (laterNanos / 1_000_000L)));
		for (String instant : List.of("Clock.began", "Clock.beganMillis")) {
			long precision = instant.endsWith("Millis") ? 1_000_000L : 1L;
			assertThat(later.valueOf(new LispSymbol(instant))).as(instant)
				.isInstanceOfSatisfying(LispInstance.class,
						made -> assertThat(List.of(made.slot(made.layout().slotIndex("seconds")),
								made.slot(made.layout().slotIndex("nanos"))))
							.isEqualTo(List.of(new LispInteger(laterNanos / 1_000_000_000L),
									new LispInteger(laterNanos % 1_000_000_000L / precision * precision))));
		}
		// a value the start-up made of a reading by integer operations alone -- the seed
		// of a table of hashes: the reading's two halves added in 32 bits, made odd -- is
		// made again of the instance's reading by the same operations, and a calendar of
		// the reading has the fields of the instance's time: the library's own
		// computation, run again where the instance starts
		long laterMillis = laterNanos / 1_000_000L;
		assertThat(later.valueOf(new LispSymbol("Clock.seeded")))
			.isEqualTo(new LispInteger((((int) laterMillis) + ((int) (laterMillis >>> 32))) | 1));
		assertThat(later.valueOf(new LispSymbol("Clock.calendar"))).isInstanceOfSatisfying(LispInstance.class, made -> {
			java.time.ZonedDateTime at = java.time.Instant.ofEpochMilli(laterMillis).atZone(java.time.ZoneOffset.UTC);
			assertThat(made.slot(made.layout().slotIndex("time"))).isEqualTo(new LispInteger(laterMillis));
			assertThat(made.slot(made.layout().slotIndex("fields"))).isInstanceOfSatisfying(LispIntVector.class,
					fields -> assertThat(List.of(fields.elementAt(java.util.Calendar.YEAR),
							fields.elementAt(java.util.Calendar.MONTH),
							fields.elementAt(java.util.Calendar.DAY_OF_MONTH),
							fields.elementAt(java.util.Calendar.DAY_OF_WEEK),
							fields.elementAt(java.util.Calendar.HOUR_OF_DAY),
							fields.elementAt(java.util.Calendar.MINUTE), fields.elementAt(java.util.Calendar.SECOND),
							fields.elementAt(java.util.Calendar.MILLISECOND)))
						.isEqualTo(List.of((long) at.getYear(), at.getMonthValue() - 1L, (long) at.getDayOfMonth(),
								at.getDayOfWeek().getValue() % 7 + 1L, (long) at.getHour(), (long) at.getMinute(),
								(long) at.getSecond(), at.getNano() / 1_000_000L)));
		});
		// and the fold decided nothing of those values: what a later reading's test calls
		// is kept
		assertThat(stamped.program()).anyMatch(form -> form.print().startsWith("(DEFUN |Clock.restamped()|"));
		// no decision rests on an entry the image's table may hold no more
		assertThat(later.evaluates("Clock.rareAgain()", List.of(), 100_000)).isInstanceOfSatisfying(LispString.class,
				text -> assertThat(text.value()).isEqualTo("rare"));
		// the other reading differs in every calendar field, by more than a year, past
		// what 32 bits count of seconds: the last millisecond of a year too
		long lastOfAYear = java.time.Instant.parse("2026-12-31T23:59:59.999Z").toEpochMilli() * 1_000_000L;
		for (long reading : List.of(lastOfAYear, 1_700_000_000_000_000_000L)) {
			java.time.ZonedDateTime first = java.time.Instant.ofEpochSecond(0, reading)
				.atZone(java.time.ZoneOffset.UTC);
			java.time.ZonedDateTime other = java.time.Instant.ofEpochSecond(0, StartupImage.otherClockNanos(reading))
				.atZone(java.time.ZoneOffset.UTC);
			for (java.time.temporal.ChronoField field : List.of(java.time.temporal.ChronoField.YEAR,
					java.time.temporal.ChronoField.MONTH_OF_YEAR, java.time.temporal.ChronoField.DAY_OF_MONTH,
					java.time.temporal.ChronoField.DAY_OF_WEEK, java.time.temporal.ChronoField.HOUR_OF_DAY,
					java.time.temporal.ChronoField.MINUTE_OF_HOUR, java.time.temporal.ChronoField.SECOND_OF_MINUTE,
					java.time.temporal.ChronoField.MILLI_OF_SECOND)) {
				assertThat(other.get(field)).as(field + " of " + first).isNotEqualTo(first.get(field));
			}
			// and in its microseconds and nanoseconds: an instant's nanoseconds of the
			// reading's own are not those of its milliseconds'
			assertThat(other.getNano() / 1000 % 1000).isNotEqualTo(first.getNano() / 1000 % 1000);
			assertThat(other.getNano() % 1000).isNotEqualTo(first.getNano() % 1000);
			assertThat(java.time.Duration.between(first, other).toDays()).isGreaterThan(366);
			assertThat(other.toEpochSecond()).isGreaterThan(Integer.MAX_VALUE);
		}
		// a reading divided as a floating-point number is no such value, nor any made of
		// it by integer operations: CONFIG declines the image, naming what differs -- the
		// global that holds the minutes
		CompileFrontendAccess.Program minutes = closedReactor(dir, "Minutes",
				HEAP.replace("class Heap", "class Minutes")
					.replace("identity = System.identityHashCode(KEYS[0]);",
							"identity = (int) (System.currentTimeMillis() / 60_000.0);"));
		StartupImage.Outcome declinedClock = StartupImage.apply(minutes.forms(), minutes.features(),
				StartupImage.Level.CONFIG, null);
		assertThat(declinedClock.declined())
			.startsWith("the start-up depends on the clock: Minutes.identity (LispInteger ");
		assertThat(declinedClock.warning()).isEqualTo(declinedClock.declined());
		assertThat(declinedClock.program()).isSameAs(minutes.forms());
		// so does one keeping the reading's digits in a vector of characters
		CompileFrontendAccess.Program digits = closedReactor(dir, "Digits",
				HEAP.replace("class Heap", "class Digits")
					.replace("identity = System.identityHashCode(KEYS[0]);",
							"KEYS[1] = Long.toString(System.currentTimeMillis()).toCharArray();"));
		assertThat(StartupImage.apply(digits.forms(), digits.features(), StartupImage.Level.CONFIG, null).declined())
			.startsWith("the start-up depends on the clock: Digits.KEYS -> [1] -> [");
		// and one keeping an instant half a second on: its nanoseconds are no reading's
		// own, and a constant added to them would carry into its seconds
		CompileFrontendAccess.Program ahead = closedReactor(dir, "Ahead",
				HEAP.replace("class Heap", "class Ahead")
					.replace("identity = System.identityHashCode(KEYS[0]);",
							"KEYS[1] = java.time.Instant.now().plusMillis(500);"));
		assertThat(StartupImage.apply(ahead.forms(), ahead.features(), StartupImage.Level.CONFIG, null).declined())
			.startsWith("the start-up depends on the clock: Ahead.KEYS -> [1] -> Instant.");
		// one keeping a value it made of the reading and then compared: what the time
		// decided is no arithmetic of the reading
		CompileFrontendAccess.Program compared = closedReactor(dir, "Compared",
				HEAP.replace("class Heap", "class Compared")
					.replace("identity = System.identityHashCode(KEYS[0]);",
							"long read = System.currentTimeMillis(); int seed = (int) (read ^ (read >>> 32));"
									+ " if (seed == 0) { seed = 1; } identity = seed;"));
		assertThat(StartupImage.apply(compared.forms(), compared.features(), StartupImage.Level.CONFIG, "1700000000")
			.declined()).startsWith("the start-up depends on the clock: Compared.identity (LispInteger ");
		// and one keeping a calendar it set a field of: its fields are not its time's
		CompileFrontendAccess.Program midnight = closedReactor(dir, "Midnight", HEAP
			.replace("class Heap", "class Midnight")
			.replace("identity = System.identityHashCode(KEYS[0]);",
					"java.util.Calendar day = new java.util.GregorianCalendar(java.util.TimeZone.getTimeZone(\"UTC\"),"
							+ " java.util.Locale.US); day.set(java.util.Calendar.HOUR_OF_DAY, 0); KEYS[1] = day;"));
		assertThat(
				StartupImage.apply(midnight.forms(), midnight.features(), StartupImage.Level.CONFIG, null).declined())
			.startsWith("the start-up depends on the clock: Midnight.KEYS -> [1] -> GregorianCalendar.fields -> [");
		// a function object the heap holds -- here the last continuation of a compiled
		// regex, a defun's lambda -- closes over the global environment: the walk does
		// not go on through it, so a global is not met under another global's name and
		// is re-stamped at its own place (the pattern's declared ahead)
		String regex = """
				import com.sun.net.httpserver.HttpServer;
				import java.net.InetSocketAddress;
				import java.util.regex.Pattern;

				public class Regex {
				    static final Pattern P = Pattern.compile("[a-z][0-9]");
				    static final long started = System.currentTimeMillis();

				    public static void main(String[] args) throws Exception {
				        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);
				        server.createContext("/", exchange -> {
				            byte[] body = Long.toString(started).getBytes();
				            exchange.sendResponseHeaders(200, body.length);
				            exchange.getResponseBody().write(body);
				            exchange.close();
				        });
				        server.start();
				    }
				}
				""";
		CompileFrontendAccess.Program pattern = closedReactor(dir, "Regex", regex);
		StartupImage.Outcome clocked = StartupImage.apply(pattern.forms(), pattern.features(),
				StartupImage.Level.CONFIG, "1700000000");
		assertThat(clocked.declined()).isNull();
		assertThat(clocked.warning()).isNull();
		StartupImage.Run laterPattern = new StartupImage.Run(pattern.features(), "1700000000",
				StartupImage.Level.CONFIG)
			.atAnotherClock();
		assertThat(laterPattern.evaluate(clocked.program(), clocked.program().size() - 1)).isNull();
		assertThat(laterPattern.valueOf(new LispSymbol("Regex.started")))
			.isEqualTo(new LispInteger(laterNanos / 1_000_000L));
		CompileFrontendAccess.Program shadow = closedReactor(dir, "Shadow",
				regex.replace("class Regex", "class Shadow")
					.replace("static final long started",
							"static final long[] ARR = { System.currentTimeMillis() };" + " static final long started")
					.replace("Long.toString(started)", "Long.toString(started + ARR[0])"));
		assertThat(StartupImage.apply(shadow.forms(), shadow.features(), StartupImage.Level.CONFIG, "1700000000")
			.declined())
			.isEqualTo("the start-up depends on the clock: Shadow.ARR -> [0] (LispInteger 1700000000000 vs LispInteger "
					+ laterNanos / 1_000_000L + ")");
		// a compile told the clock (the Maven plugin's project.build.outputTimestamp)
		// reads that, whatever the environment's -- and what ALL keeps of such a value is
		// the build's clock
		StartupImage.Outcome dated = StartupImage.apply(minutes.forms(), minutes.features(), StartupImage.Level.ALL,
				"1700000000");
		assertThat(dated.declined()).isNull();
		assertThat(dated.warning()).startsWith("the start-up depends on the clock: Minutes.identity (LispInteger ");
		StartupImage.Run datedRun = new StartupImage.Run(minutes.features());
		assertThat(datedRun.evaluate(dated.program(), dated.program().size() - 1)).isNull();
		assertThat(datedRun.valueOf(new LispSymbol("Minutes.identity"))).isInstanceOfSatisfying(LispInteger.class,
				counted -> assertThat(counted.value()).isEqualTo(1_700_000_000L / 60));
		// ALL keeps the image the start-up run left, with the warning; the default rule's
		// clock is the build machine's, at one reading
		StartupImage.Outcome all = StartupImage.apply(minutes.forms(), minutes.features(), StartupImage.Level.ALL,
				null);
		long after = System.currentTimeMillis() / 60_000;
		assertThat(all.declined()).isNull();
		assertThat(all.warning()).startsWith("the start-up depends on the clock: Minutes.identity (LispInteger ");
		StartupImage.Run made = new StartupImage.Run(minutes.features());
		assertThat(made.evaluate(all.program(), all.program().size() - 1)).isNull();
		assertThat(made.valueOf(new LispSymbol("Minutes.identity"))).isInstanceOfSatisfying(LispInteger.class,
				counted -> assertThat(counted.value()).isBetween(before, after));
		// a start-up the clock reaches only through what it writes: the two runs differ
		// in
		// the recorded output alone, so the heap is equal and AUTO keeps the image
		String loggingSource = HEAP.replace("class Heap", "class Logging")
			.replace("args.length > 5", "KEYS.length > 5000")
			.replace("identity = System.identityHashCode(KEYS[0]);",
					"System.out.println(\"started \" + System.currentTimeMillis()); identity = 7;");
		CompileFrontendAccess.Program logging = closedReactor(dir, "Logging", loggingSource);
		StartupImage.Outcome logged = StartupImage.apply(logging.forms(), logging.features(), StartupImage.Level.AUTO,
				"1700000000");
		assertThat(logged.declined()).isNull();
		assertThat(logged.warning()).isNull();
		StartupImage.Run loggedRun = new StartupImage.Run(logging.features(), "1700000000", StartupImage.Level.AUTO);
		assertThat(loggedRun.evaluate(logged.program(), logged.program().size() - 1)).isNull();
		assertThat(loggedRun.written()).contains("started 1700000000000");
		// SOURCE_DATE_EPOCH, where it is set, is the build's clock, so two builds are one
		// module; a value that is no count of seconds fails the build
		assertThat(StartupImage.buildClockMillis("1700000000", 5)).isEqualTo(1_700_000_000_000L);
		assertThat(StartupImage.buildClockMillis(null, 5)).isEqualTo(5);
		assertThatThrownBy(() -> StartupImage.buildClockMillis("-1", 5)).isInstanceOf(IllegalArgumentException.class)
			.hasMessage("SOURCE_DATE_EPOCH is no count of seconds since the epoch: -1");
		// the levels: the names, and the old switch's true and false as all and off
		assertThat(StartupImage.Level.parse("auto")).isEqualTo(StartupImage.Level.AUTO);
		assertThat(StartupImage.Level.parse("config")).isEqualTo(StartupImage.Level.CONFIG);
		assertThat(StartupImage.Level.parse(" true ")).isEqualTo(StartupImage.Level.ALL);
		assertThat(StartupImage.Level.parse("false")).isEqualTo(StartupImage.Level.OFF);
		assertThatThrownBy(() -> StartupImage.Level.parse("maybe")).isInstanceOf(IllegalArgumentException.class)
			.hasMessage("startup image level: expected auto, config, all or off (or true / false): maybe");
		// the size rule under auto and config; all keeps the start-up run's module
		assertThat(StartupImage.sized(StartupImage.Level.AUTO)).isTrue();
		assertThat(StartupImage.sized(StartupImage.Level.CONFIG)).isTrue();
		assertThat(StartupImage.sized(StartupImage.Level.ALL)).isFalse();
		// a start-up registering something for the program's end has another entry form,
		// and what it registered does not run while the program serves; one asking
		// whether a file is there or for the working directory is answered what its
		// module answers -- nothing is there, no directory --, and its default zone is
		// GMT, whatever the machine compiling it has (the pom.xml of the directory this
		// test runs in)
		CompileFrontendAccess.Program ending = closedReactor(dir, "Ending", HEAP.replace("class Heap", "class Ending")
			.replace("identity = System.identityHashCode(KEYS[0]);",
					"Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println(\"ended\")));"
							+ " identity = (new java.io.File(\"pom.xml\").exists() ? 1 : 2)"
							+ " + (System.getProperty(\"user.dir\") == null ? 10 : 20)"
							+ " + (java.time.ZoneId.systemDefault().equals(java.time.ZoneId.of(\"Europe/Paris\")) ? 200"
							+ " : (java.time.ZoneId.systemDefault() + \" \" + new java.util.Date(0))"
							+ ".equals(\"GMT Thu Jan 01 00:00:00 GMT 1970\") ? 100 : 300);"));
		// CONFIG answers the files and the zone as the build's, whatever the machine has
		StartupImage.Outcome hooked = StartupImage.apply(ending.forms(), ending.features(), StartupImage.Level.CONFIG,
				null);
		assertThat(hooked.declined()).isNull();
		// it reads no clock: the second run started beside it is left to end, and the
		// program is the one run's
		assertThat(StartupImage.apply(ending.forms(), ending.features(), StartupImage.Level.CONFIG, null, 16L << 20)
			.program()
			.stream()
			.map(LispVal::print)
			.toList()).isEqualTo(hooked.program().stream().map(LispVal::print).toList());
		StartupImage.Run ended = new StartupImage.Run(ending.features());
		assertThat(ended.evaluate(hooked.program(), hooked.program().size() - 1)).isNull();
		assertThat(ended.valueOf(new LispSymbol("Ending.identity"))).isInstanceOfSatisfying(LispInteger.class,
				answered -> assertThat(answered.value()).isEqualTo(112));
		assertThat(ended.written()).doesNotContain("ended");
		// the printer's fast path asks the package a symbol is read under, and writes
		// the raw text: both read the heap alone, as the module's lowering of them does;
		// so does what makes the string of a mapped sequence, called by no form of the
		// program: the run expands a macro where it meets one
		List<LispVal> printing = new ArrayList<>(ending.forms());
		printing.addAll(0,
				LispReader
					.readAllFromString("(defvar *printed* (list (if (%print-package-raw-p) (%pc-raw \"text\") \"none\")"
							+ " (map 'string #'char-upcase \"text\")))"));
		assertThat(StartupImage.apply(printing, ending.features(), StartupImage.Level.CONFIG, null).declined())
			.isNull();
		// an internal built-in, which any macro's expansion may call, and one the Java
		// run time names is on the run's list or on this one: barred unseen, it costs
		// each program whose start-up calls it the image
		Set<String> named = new HashSet<>();
		try (InputStream runtime = StartupImage.class.getResourceAsStream("java.lisp")) {
			LispReader.readAllFromString(new String(runtime.readAllBytes(), StandardCharsets.UTF_8))
				.forEach(form -> symbols(form, named));
		}
		Environment interpreter = new LispEvaluator(new PrintStream(OutputStream.nullOutputStream()),
				InputStream.nullInputStream())
			.globalEnvironment();
		assertThat(interpreter.functionNames()
			.stream()
			.filter(name -> name.startsWith("%") || name.contains(":%") || named.contains(name))
			.filter(name -> interpreter.lookupFunctionOrNull(name) instanceof LispFunction)
			.filter(name -> !StartupBuiltins.same(name))).as("built-ins not in StartupBuiltins.SAME")
			.containsExactlyInAnyOrderElementsOf(
					Files.readAllLines(Path.of("src/test/resources/startup-barred-builtins.txt"))
						.stream()
						.filter(line -> !line.startsWith("#"))
						.toList());
		CompileFrontendAccess.Program entropy = closedReactor(dir, "Entropy",
				HEAP.replace("class Heap", "class Entropy")
					.replace("identity = System.identityHashCode(KEYS[0]);",
							"identity = (int) (System.currentTimeMillis() % 2 + Math.random() * 8);"));
		// (its second run, started beside the first, is left)
		StartupImage.Outcome declined = StartupImage.apply(entropy.forms(), entropy.features(),
				StartupImage.Level.CONFIG, null, 16L << 20);
		assertThat(declined.declined()).contains(LispNames.RANDOM);
		assertThat(declined.program()).isSameAs(entropy.forms());
		// so is one calling any built-in not known to answer where the program is
		// compiled
		// what the module answers: the host's entropy would be one draw for every
		// instance
		Map<String, String> entropic = Map.of("new java.security.SecureRandom().generateSeed(1)[0]",
				LispNames.RANDOM_BYTE_INTERNAL, "java.util.UUID.randomUUID().hashCode()",
				LispNames.RANDOM_LONG_INTERNAL);
		for (Map.Entry<String, String> drawn : entropic.entrySet()) {
			CompileFrontendAccess.Program secret = closedReactor(dir, "Secret",
					HEAP.replace("class Heap", "class Secret")
						.replace("identity = System.identityHashCode(KEYS[0]);", "identity = " + drawn.getKey() + ";"));
			assertThat(
					StartupImage.apply(secret.forms(), secret.features(), StartupImage.Level.CONFIG, null).declined())
				.as(drawn.getKey())
				.contains(drawn.getValue());
		}
		// and one making a Random of no seed, which only reads the clock
		CompileFrontendAccess.Program unseeded = closedReactor(dir, "Unseeded",
				HEAP.replace("class Heap", "class Unseeded")
					.replace("identity = System.identityHashCode(KEYS[0]);",
							"identity = new java.util.Random().nextInt();"));
		assertThat(
				StartupImage.apply(unseeded.forms(), unseeded.features(), StartupImage.Level.CONFIG, null).declined())
			.contains("a Random of no seed");
		// AUTO is strict on a component's arguments, environment, files and zone: a
		// start-up asking for none of them runs here, one asking for one ends there
		String quiet = HEAP.replace("args.length > 5", "KEYS.length > 5000");
		String asks = "identity = System.identityHashCode(KEYS[0]);";
		Map<String, String> questions = new java.util.LinkedHashMap<>();
		questions.put(asks, "");
		questions.put("identity = args.length;", "%ENVIRON:get-arguments, which the module's host answers");
		questions.put("identity = System.getenv(\"PORT\") == null ? 1 : 2;",
				"%ENVIRON:get-environment, which the module's host answers");
		questions.put("identity = new java.io.File(\"pom.xml\").exists() ? 1 : 2;",
				"%FILE-STAT, which the host answers");
		for (Map.Entry<String, String> question : questions.entrySet()) {
			CompileFrontendAccess.Program component = closedComponent(dir, "Heap",
					quiet.replace(asks, question.getKey()));
			StartupImage.Outcome strict = StartupImage.apply(component.forms(), component.features());
			if (question.getValue().isEmpty()) {
				assertThat(strict.declined()).isNull();
			}
			else {
				assertThat(strict.declined()).isEqualTo("the start-up calls " + question.getValue());
				assertThat(strict.program()).isSameAs(component.forms());
			}
		}
		// a --no-wasi module's are its own, none, whatever its host: AUTO answers them as
		// its module does and runs the start-up here
		Map<String, Long> moduleQuestions = new java.util.LinkedHashMap<>();
		moduleQuestions.put("identity = System.getenv(\"PORT\") == null ? 1 : 2;", 1L);
		moduleQuestions.put("identity = new java.io.File(\"pom.xml\").exists() ? 1 : 2;", 2L);
		for (Map.Entry<String, Long> question : moduleQuestions.entrySet()) {
			CompileFrontendAccess.Program module = closedReactor(dir, "Heap", quiet.replace(asks, question.getKey()));
			StartupImage.Outcome answered = StartupImage.apply(module.forms(), module.features());
			assertThat(answered.declined()).as(question.getKey()).isNull();
			StartupImage.Run run = new StartupImage.Run(module.features());
			assertThat(run.evaluate(answered.program(), answered.program().size() - 1)).isNull();
			assertThat(run.valueOf(new LispSymbol("Heap.identity"))).isEqualTo(new LispInteger(question.getValue()));
		}
		// the clock is read under AUTO too (a component's nanoTime is 1, the earliest),
		// and a start-up that keeps its minutes, divided as a floating-point number,
		// depends on it
		CompileFrontendAccess.Program ticking = closedComponent(dir, "Heap",
				quiet.replace(asks, "identity = (int) (System.nanoTime() / 60_000_000_000.0);"));
		StartupImage.Outcome ticked = StartupImage.apply(ticking.forms(), ticking.features());
		assertThat(ticked.declined()).startsWith("the start-up depends on the clock: Heap.identity (LispInteger ");
		assertThat(ticked.warning()).isEqualTo(ticked.declined());
		// one that keeps 32 bits of its nanoseconds is the module's own reading of its
		// monotonic clock where it starts; an instant of its epoch clock's milliseconds
		// beside it is that clock's alone, though both clocks are read
		CompileFrontendAccess.Program uptime = closedComponent(dir, "Heap", quiet.replace(asks,
				"identity = (int) System.nanoTime(); KEYS[1] = java.time.Instant.ofEpochMilli(System.currentTimeMillis());"));
		StartupImage.Outcome sinceStart = StartupImage.apply(uptime.forms(), uptime.features(), StartupImage.Level.AUTO,
				"1700000000");
		assertThat(sinceStart.declined()).isNull();
		StartupImage.Run restarted = new StartupImage.Run(uptime.features(), "1700000000", StartupImage.Level.AUTO)
			.atAnotherClock();
		assertThat(restarted.evaluate(sinceStart.program(), sinceStart.program().size() - 1)).isNull();
		assertThat(restarted.valueOf(new LispSymbol("Heap.identity")))
			.isEqualTo(new LispInteger((int) restarted.monoNanos));
		assertThat(((LispArray) Objects.requireNonNull(restarted.valueOf(new LispSymbol("Heap.KEYS")))).data()[1])
			.isInstanceOfSatisfying(LispInstance.class,
					instant -> assertThat(instant.slot(instant.layout().slotIndex("nanos")))
						.isEqualTo(new LispInteger(restarted.unixNanos / 1_000_000L % 1000 * 1_000_000L)));
		// CONFIG and ALL have the start-up run as under a host granting nothing, at the
		// clock of the build, the reading of nanoTime() one no host's later reading is
		// before; what it keeps of the clock declines the image under CONFIG and is kept
		// under ALL with a warning naming it
		CompileFrontendAccess.Program granting = closedComponent(dir, "Heap",
				HEAP.replace(asks,
						"identity = args.length + (System.getenv(\"PORT\") == null ? 1 : 2)"
								+ " + (new java.io.File(\"pom.xml\").exists() ? 10 : 20)"
								+ " + (java.time.ZoneId.systemDefault().getId().equals(\"Z\") ? 100 : 300)"
								+ " + (System.nanoTime() == 1 ? 1000 : 3000)"
								+ " + (System.currentTimeMillis() == 1_700_000_000_000L ? 10000 : 30000);"));
		StartupImage.Outcome grantingConfig = StartupImage.apply(granting.forms(), granting.features(),
				StartupImage.Level.CONFIG, "1700000000");
		assertThat(grantingConfig.declined())
			.startsWith("the start-up depends on the clock: Heap.identity (LispInteger ");
		assertThat(grantingConfig.warning()).isEqualTo(grantingConfig.declined());
		StartupImage.Outcome asked = StartupImage.apply(granting.forms(), granting.features(), StartupImage.Level.ALL,
				"1700000000");
		assertThat(asked.declined()).isNull();
		assertThat(asked.warning()).startsWith("the start-up depends on the clock: Heap.identity (LispInteger ");
		StartupImage.Run granted = new StartupImage.Run(granting.features(), "1700000000", StartupImage.Level.CONFIG);
		assertThat(granted.evaluate(asked.program(), asked.program().size() - 1)).isNull();
		assertThat(granted.valueOf(new LispSymbol("Heap.identity"))).isInstanceOfSatisfying(LispInteger.class,
				answered -> assertThat(answered.value()).isEqualTo(11121));
		// one that sleeps is left to its module whoever asks: no time passes here
		CompileFrontendAccess.Program sleeping = closedComponent(dir, "Heap",
				quiet.replace(asks, "identity = 1; Thread.sleep(5);"));
		assertThat(
				StartupImage.apply(sleeping.forms(), sleeping.features(), StartupImage.Level.CONFIG, null).declined())
			.contains("%WAIT-SET-SWAP");
		// an interface of the host the start-up asks is read too, the failure caught or
		// not
		List<LispVal> asking = new ArrayList<>(clock.forms());
		asking.add(0, HOST_STORE);
		asking.addAll(1, LispReader
			.readAllFromString("(let ((port (handler-case (%host-store-get \"PORT\") (error () nil)))) port)"));
		assertThat(StartupImage.apply(asking, clock.features(), StartupImage.Level.CONFIG, null).declined())
			.contains("%HOST-STORE-GET");
		// and a program Common Lisp enters, whatever of Java's it loads: what it calls a
		// Java method with is no value of its parameters' types, which the fold takes it
		// to be
		assertThat(StartupImage
			.apply(clock.forms().stream().filter(form -> !form.print().contains("%JAVA-THREAD-MAIN")).toList(),
					clock.features())
			.declined()).contains("no Java entry form");
		// a served component reaches a socket: sockets.lisp ends the program in a flush
		// of what was buffered, and the start-up may still run here where it makes no
		// socket -- the flush form stays -- while a start-up that makes one is left to
		// its instance, the connection its own
		String reachSource = """
				import com.sun.net.httpserver.HttpServer;
				import java.io.OutputStream;
				import java.net.InetSocketAddress;
				import java.net.Socket;

				public class Reach {
				    static String told = "none";

				    public static void main(String[] args) throws Exception {
				        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8080), 0);
				        server.createContext("/", e -> {
				            String said;
				            try (Socket s = new Socket("127.0.0.1", 12345)) {
				                said = told + s.isConnected();
				            }
				            catch (Exception ex) {
				                said = "failed";
				            }
				            byte[] body = said.getBytes();
				            e.sendResponseHeaders(200, body.length);
				            try (OutputStream out = e.getResponseBody()) {
				                out.write(body);
				            }
				        });
				        server.start();
				        System.out.println("listening " + server.getAddress().getPort());
				    }
				}
				""";
		CompileFrontendAccess.Program reach = closedComponent(dir, "Reach", reachSource);
		assertThat(reach.forms().getLast().print()).isEqualTo("(RONTOLISP::%SOCK-FLUSH-ALL)");
		StartupImage.Outcome reached = StartupImage.apply(reach.forms(), reach.features(), StartupImage.Level.CONFIG,
				"1700000000");
		assertThat(reached.declined()).isNull();
		assertThat(reached.program().getLast().print()).isEqualTo("(RONTOLISP::%SOCK-FLUSH-ALL)");
		assertThat(reached.program()).anyMatch(form -> form.print().startsWith("(RONTOLISP::%STARTUP-IMAGE "));
		// the fold walks the socket run time as code called by anything: no branch of it
		// is cut to the trap a request would take
		assertThat(reached.program())
			.filteredOn(form -> form.print().startsWith("(DEFUN RONTOLISP::%SOCK-")
					|| form.print().startsWith("(RONTOLISP:ASYNC-DEFUN RONTOLISP::%SOCK-")
					|| form.print().startsWith("(DEFUN RONTOLISP::%TCP-")
					|| form.print().startsWith("(RONTOLISP:ASYNC-DEFUN RONTOLISP::%TCP-"))
			.isNotEmpty()
			.allMatch(form -> !form.print().contains("%STARTUP-UNREACHED"));
		StartupImage.Run replayed = new StartupImage.Run(reach.features(), "1700000000", StartupImage.Level.CONFIG);
		assertThat(replayed.evaluate(reached.program(), reached.program().size() - 1)).isNull();
		assertThat(replayed.written()).isEqualTo("listening 8080\n");
		CompileFrontendAccess.Program opening = closedComponent(dir, "Opening",
				reachSource.replace("class Reach", "class Opening")
					.replace("HttpServer server = HttpServer.create(",
							"new Socket(\"127.0.0.1\", 1).close();\n        HttpServer server = HttpServer.create("));
		StartupImage.Outcome opened = StartupImage.apply(opening.forms(), opening.features(), StartupImage.Level.CONFIG,
				null);
		assertThat(opened.declined()).contains("%WAIT-SET-SWAP");
		assertThat(opened.program()).isSameAs(opening.forms());
		// a socket the start-up registers without waiting ends the run too: no connection
		// is an image's
		StartupImage.Run registering = new StartupImage.Run(reach.features(), "1700000000", StartupImage.Level.CONFIG);
		List<LispVal> socketMaking = new ArrayList<>(reach.forms());
		int openingEntry = entry(reach.forms());
		socketMaking.add(openingEntry,
				LispReader.readAllFromString("(rontolisp::%sock-register :unmade 3 nil nil)", reach.features())
					.getFirst());
		assertThat(registering.evaluate(socketMaking, openingEntry + 1)).contains("%SOCK-REGISTER");
		// one whose heap is more of the module than the code that made it, a table a loop
		// filled, runs here as any other, and the compiler keeps the module it is left
		// to, the smaller one; the first program's is the one of its start-up run here
		String filled = HEAP.replace("class Heap", "class Table")
			.replace("identity = System.identityHashCode(KEYS[0]);",
					"int[] filled = new int[90000]; for (int i = 0; i < filled.length; i++) { "
							+ "filled[i] = i * 31 + 7; } KEYS[1] = filled;");
		CompileFrontendAccess.Program table = closedReactor(dir, "Table", filled);
		assertThat(StartupImage.apply(table.forms(), table.features(), StartupImage.Level.CONFIG, null).declined())
			.isNull();
		WasmSourceCompiler closed = new WasmSourceCompiler().noWasi(true)
			.optimize(OptimizeLevel.CLOSED)
			.startupImage(StartupImage.Level.CONFIG);
		String tableFile = dir.resolve("Table.java").toString();
		byte[] left = CompileFrontendAccess.closedModuleWithItsStartUp(filled, tableFile);
		List<String> said = new ArrayList<>();
		assertThat(closed.warnings(said::add).compile(filled, tableFile).module()).isEqualTo(left);
		// asked to run the start-up here whatever its module's size (the build's
		// startupImage), the compiler keeps that module, the larger of this program's two
		int kept = new WasmSourceCompiler().noWasi(true)
			.optimize(OptimizeLevel.CLOSED)
			.startupImage(StartupImage.Level.ALL)
			.compile(filled, tableFile)
			.module().length;
		assertThat(kept).isGreaterThan(left.length);
		// a build that names a level asks for the start-up to run here: one left to its
		// module is said, whatever left it there (the module's size, what the start-up
		// did, the program's language, the flags), where the rule leaves it in silence
		String leftThere = "warning: the start-up runs where the module starts, not where it is compiled: ";
		assertThat(said).filteredOn(line -> line.contains("start-up"))
			.containsExactly(leftThere + "that module is the smaller one, " + left.length + " bytes for " + kept);
		String relay = """
				import com.sun.net.httpserver.HttpServer;
				import java.net.InetSocketAddress;
				import java.net.URI;
				import java.net.http.HttpClient;
				import java.net.http.HttpRequest;
				import java.net.http.HttpResponse;

				public class Relay {
				    static final HttpClient CLIENT = HttpClient.newHttpClient();
				    static double asked = 1;

				    public static void main(String[] args) throws Exception {
				        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);
				        server.createContext("/", exchange -> {
				            byte[] body = Double.toString(asked).getBytes();
				            try {
				                body = CLIENT.send(HttpRequest.newBuilder(URI.create("http://origin.test/")).build(),
				                        HttpResponse.BodyHandlers.ofByteArray()).body();
				            }
				            catch (InterruptedException ex) {
				                Thread.currentThread().interrupt();
				            }
				            exchange.sendResponseHeaders(200, body.length);
				            exchange.getResponseBody().write(body);
				            exchange.close();
				        });
				        server.start();
				    }
				}
				""";
		String drawing = relay.replace("asked = 1", "asked = Math.random()");
		java.util.function.Supplier<WasmSourceCompiler> fetching = () -> new WasmSourceCompiler().noWasi(true)
			.hostFetch(true)
			.optimize(OptimizeLevel.CLOSED)
			.startupImage(StartupImage.Level.ALL);
		record Build(WasmSourceCompiler flags, String file, String source, String left) {
		}
		for (Build build : List.of(
				// a module that fetches keeps its image on either boundary of the bodies
				new Build(fetching.get().hostBoundary(HostBoundary.STREAMING), "Relay.java", relay, ""),
				new Build(fetching.get().hostBoundary(HostBoundary.ENVELOPE), "Relay.java", relay, ""),
				new Build(fetching.get(), "Relay.java", drawing, leftThere + "the start-up calls RANDOM, "),
				new Build(fetching.get().startupImage(StartupImage.Level.CONFIG), "Relay.java",
						relay.replace("asked = 1", "asked = System.currentTimeMillis() / 3.0"),
						leftThere + "the start-up depends on the clock: Relay.asked "),
				new Build(fetching.get().startupImage(StartupImage.Level.AUTO), "Relay.java", drawing, ""),
				new Build(
						new WasmSourceCompiler().component(true)
							.optimize(OptimizeLevel.CLOSED)
							.startupImage(StartupImage.Level.CONFIG),
						"Relay.java", drawing,
						leftThere.replace("module", "component") + "the start-up calls RANDOM, "),
				new Build(fetching.get().optimize(OptimizeLevel.SIZE), "Relay.java", relay,
						leftThere + "it runs there at --optimize=closed alone"),
				new Build(fetching.get().hostTimer(true), "Relay.java", relay,
						leftThere + "it runs there where the program has one thread, which --host-timer does not"),
				new Build(new WasmSourceCompiler().optimize(OptimizeLevel.CLOSED).startupImage(StartupImage.Level.ALL),
						"Relay.java", relay, leftThere + "only a --no-wasi module's or a component's runs there"),
				new Build(fetching.get(), "relay.lisp", "(defun relay () 1)",
						leftThere + "only a Java program's runs there"))) {
			said.clear();
			CompileFrontendAccess.Program program = CompileFrontendAccess.frontEndOf(build.flags(), build.source(),
					dir.resolve(build.file()).toString(), said::add);
			assertThat(said.stream().filter(line -> line.contains("start-up")).toList()).as(build.toString())
				.hasSize(build.left().isEmpty() ? 0 : 1)
				.allMatch(line -> line.startsWith(build.left()));
			if (build.left().isEmpty() && build.source().equals(relay)) {
				assertThat(program.forms()).anyMatch(form -> form.print().startsWith("(RONTOLISP::%STARTUP-IMAGE "));
			}
		}
		String clockFile = dir.resolve("Clock.java").toString();
		String clockSource = Files.readString(Path.of(clockFile));
		assertThat(new WasmSourceCompiler().noWasi(true)
			.optimize(OptimizeLevel.CLOSED)
			.startupImage(StartupImage.Level.ALL)
			.compile(clockSource, clockFile)
			.module().length)
			.isLessThan(CompileFrontendAccess.closedModuleWithItsStartUp(clockSource, clockFile).length);
		// the measure is the module as it is stored: the smaller one so is kept, deflate
		// it to more or not, and of two the same size the one its start-up is left to
		byte[] dense = new byte[900];
		new java.util.Random(7).nextBytes(dense);
		assertThat(CompileFrontendAccess.keepsTheStartUpRunHere(dense, new byte[1000])).isTrue();
		assertThat(CompileFrontendAccess.keepsTheStartUpRunHere(new byte[1000], new byte[1000])).isFalse();
		CompileFrontendAccess.Program endless = closedReactor(dir, "Endless",
				HEAP.replace("class Heap", "class Endless")
					.replace("args.length > 5", "KEYS.length > 5000")
					.replace("identity = System.identityHashCode(KEYS[0]);", "while (identity == 0) { }"));
		// a budget of calls and loop steps, which a loaded machine spends as a quiet one
		// does
		StartupImage.Outcome stopped = StartupImage.apply(endless.forms(), endless.features(), 100_000);
		assertThat(stopped.declined()).contains("within 100000 calls and loop steps");
		assertThat(stopped.program()).isSameAs(endless.forms());
	}

	private static CompileFrontendAccess.Program closedReactor(Path dir, String name, String source) throws Exception {
		Path file = dir.resolve(name + ".java");
		Files.writeString(file, source);
		return CompileFrontendAccess.closedReactorFile(source, file.toString());
	}

	private static CompileFrontendAccess.Program closedComponent(Path dir, String name, String source)
			throws Exception {
		Path file = dir.resolve(name + ".java");
		Files.writeString(file, source);
		return CompileFrontendAccess.closedComponentFile(source, file.toString());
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
	 * Whether made code is the code it was made of, but where a form the fold found no
	 * run reaches is the trap, a call no run makes or an if whose test never returns is
	 * what a run evaluates of it, then the trap, a test of a structure no run makes is
	 * nil or tests the other tags, and a read or a write of its field is the object and
	 * the value, then {@code %java-npe}.
	 */
	private static boolean sameCode(LispVal was, LispVal is) {
		if (isTrap(is)) {
			return true;
		}
		if (was instanceof LispCons a && is instanceof LispCons b) {
			if (b.car() instanceof LispSymbol head && LispNames.PROGN.equals(head.name())
					&& !(a.car() instanceof LispSymbol same && LispNames.PROGN.equals(same.name()))) {
				List<LispVal> evaluated = b.toList();
				List<LispVal> arguments = a.toList();
				if (evaluated.size() == 3 && evaluated.getLast() instanceof LispNil) {
					// a test no instance passes: its operand, then nil
					return sameCode(arguments.get(1), evaluated.get(1));
				}
				if (evaluated.getLast() instanceof LispCons thrown && thrown.car() instanceof LispSymbol npe
						&& "RONTOLISP::%JAVA-NPE".equals(npe.name())) {
					// a read of a field of what no run makes, or a write: the object, the
					// value, then what a read through null throws
					List<LispVal> read = arguments.getFirst() instanceof LispSymbol setf
							&& LispNames.SETF.equals(setf.name())
									? List.of(((LispCons) arguments.get(1)).toList().get(1), arguments.get(2))
									: arguments.subList(1, arguments.size());
					if (read.size() != evaluated.size() - 2) {
						return false;
					}
					for (int i = 0; i < read.size(); i++) {
						if (!sameCode(read.get(i), evaluated.get(i + 1))) {
							return false;
						}
					}
					return true;
				}
				if (!isTrap(evaluated.getLast()) || evaluated.size() - 2 > arguments.size() - 1) {
					return false;
				}
				for (int i = 1; i < evaluated.size() - 1; i++) {
					if (!sameCode(arguments.get(i), evaluated.get(i))) {
						return false;
					}
				}
				return true;
			}
			if (a.car() instanceof LispSymbol head && b.car() == head
					&& ("%OBJ-WHICH".equals(head.name()) || "%OBJ-IS".equals(head.name()))) {
				// the tags of what no run makes left out of the lists
				List<LispVal> lists = a.toList();
				List<LispVal> left = b.toList();
				return sameCode(lists.get(1), left.get(1))
						&& tagsIn(lists.subList(2, lists.size())).containsAll(tagsIn(left.subList(2, left.size())));
			}
			return sameCode(a.car(), b.car()) && sameCode(a.cdr(), b.cdr());
		}
		return was.print().equals(is.print());
	}

	/** The tags of quoted tags and lists of them. */
	private static List<String> tagsIn(List<LispVal> quoted) {
		List<String> tags = new ArrayList<>();
		for (LispVal each : quoted) {
			LispVal datum = ((LispCons) ((LispCons) each).cdr()).car();
			for (LispVal tag = datum instanceof LispSymbol ? new LispCons(datum, LispNil.INSTANCE)
					: datum; tag instanceof LispCons t; tag = t.cdr()) {
				tags.add(t.car().print());
			}
		}
		return tags;
	}

	/** The names a form holds, at any depth. */
	private static void symbols(LispVal form, Set<String> names) {
		for (LispVal at = form; at instanceof LispCons cons; at = cons.cdr()) {
			if (cons.car() instanceof LispSymbol symbol) {
				names.add(symbol.name());
			}
			symbols(cons.car(), names);
		}
	}

	private static boolean isTrap(LispVal form) {
		return form instanceof LispCons trap && trap.car() instanceof LispSymbol head
				&& "RONTOLISP::%STARTUP-UNREACHED".equals(head.name());
	}

	/** The texts of a table's keys, strings each. */
	private static List<String> texts(@Nullable LispVal table) {
		return entries(table).stream().map(entry -> ((LispString) entry.key()).value()).toList();
	}

	private static List<LispHashTable.Entry> entries(@Nullable LispVal table) {
		assertThat(table).isInstanceOf(LispHashTable.class);
		return ((LispHashTable) Objects.requireNonNull(table)).entries();
	}

	/**
	 * Two heaps hold the same values: the same shapes, the same atoms, one object of one
	 * for each object of the other, a closure the same code over the same captured
	 * values.
	 */
	private static int sameHeap(String path, LispVal was, LispVal is, IdentityHashMap<LispVal, LispVal> pairs) {
		int forgotten = 0;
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
					if (array.javaClass() != null) {
						work.add(new Object[] { at + "'s class", array.javaClass(), other.javaClass() });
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
						String slot = at + "." + instance.layout().slotNames().get(i);
						if ((slot.endsWith(".publicMethods") || slot.endsWith(".declaredMethods"))
								&& "%struct-java.lang.Class".equals(instance.layout().tag())) {
							// what a class object kept of a question is the start-up's
							// alone
							assertThat(other.slot(i)).as(slot).isIn(null, LispNil.INSTANCE);
							forgotten += instance.slot(i) instanceof LispArray ? 1 : 0;
							continue;
						}
						work.add(new Object[] { slot, instance.slot(i), other.slot(i) });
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
					assertThat(other.body()).as(at).hasSameSizeAs(closure.body());
					for (int i = 0; i < closure.body().size(); i++) {
						assertThat(sameCode(closure.body().get(i), other.body().get(i)))
							.as(at + ": " + other.body().get(i).print())
							.isTrue();
					}
				}
				default -> {
				}
			}
		}
		return forgotten;
	}

}
