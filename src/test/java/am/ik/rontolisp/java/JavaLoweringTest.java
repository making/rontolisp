package am.ik.rontolisp.java;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.compiler.WitExportDirective;
import am.ik.rontolisp.eval.ExitLibrary;
import am.ik.rontolisp.eval.JavaLibrary;
import am.ik.rontolisp.eval.LispPreludeLibrary;
import am.ik.rontolisp.eval.LocalTimeLibrary;
import am.ik.rontolisp.eval.RegexLibrary;
import am.ik.rontolisp.eval.SourceLanguage;
import am.ik.rontolisp.eval.SourceLoader;
import am.ik.rontolisp.eval.SourceStandards;
import am.ik.rontolisp.eval.UnicodeNormalizationLibrary;
import am.ik.rontolisp.eval.UriLibrary;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The lowering table of the EXPERIMENTAL front end for a subset of the Java language
 * ({@code .kb/java-frontend.md}) as emitted forms, and what the front end refuses: a
 * construct the subset does not have by name, an error a compiler reports that the
 * lowering depends on in its wording, each at its position. What the forms PRINT is
 * {@code JavaSpecE2eTest}'s, on four backends against the JDK.
 */
class JavaLoweringTest {

	/** What a function written for its bytes declares. */
	private static final String COLD = "(DECLARE (OPTIMIZE (SPEED 0))) ";

	private static String runtimeLibrary() {
		try (InputStream in = JavaLoweringTest.class.getResourceAsStream("/am/ik/rontolisp/eval/java.lisp")) {
			return new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static List<String> lower(String source, String file) {
		return Java.read(source, file, JavaFiles.NONE).stream().map(LispVal::print).toList();
	}

	/** In how many runs the names of a kind stand among the others. */
	private static long runs(List<? extends String> names, Predicate<String> kind) {
		return IntStream.range(0, names.size())
			.filter(i -> kind.test(names.get(i)) && (i == 0 || !kind.test(names.get(i - 1))))
			.count();
	}

	/**
	 * A class's line of the text of the JDK's generic signatures, as the form setting it
	 * prints: the count of digits a number is written with, the places of a group and
	 * where the lines of each group behind the first begin, in digits of a base of 64
	 * from {@code 0}, then each line and a newline.
	 */
	private static String jdkGenericLine(String form, List<String> placed, String type) {
		String text = form.substring(form.indexOf('"') + 1, form.lastIndexOf('"')).replace("\\\\", "\\");
		int width = text.charAt(0) - '0';
		int group = 0;
		for (int at = 1; at <= width; at++) {
			group = group * 64 + text.charAt(at) - '0';
		}
		int numbers = 1 + (placed.size() - 1) / group;
		return text.substring(1 + numbers * width).split("\n", -1)[placed.indexOf(type)];
	}

	@Test
	void aFewMergedArmsKeepTheirClausePlaces() {
		// two classes of seventy whose toString() lower alike: too few merges to renumber
		// the clauses (which would move most tags' clause indices), so every clause keeps
		// its place and the merged class's tag still stands in its own clause
		StringBuilder source = new StringBuilder();
		for (int i = 0; i < 70; i++) {
			source.append("static class C")
				.append(i)
				.append(" { public String toString() { return \"")
				.append(i == 5 || i == 6 ? "same" : "s" + i)
				.append("\"; } }\n");
		}
		// two more whose synchronized toString()s lower alike but for their temporary's
		// name
		for (int i = 70; i < 72; i++) {
			source.append("static class C")
				.append(i)
				.append(" { public synchronized String toString() { return \"sync\"; } }\n");
		}
		source.append("Class<?>[] all = {");
		for (int i = 0; i < 72; i++) {
			source.append("C").append(i).append(".class,");
		}
		source.append("};\nvoid main() { Object o = new C0(); IO.println(o.toString()); IO.println(all.length); }");
		List<String> forms = lower(source.toString(), "Main.java");
		assertThat(forms).anyMatch(
				form -> form.startsWith("(DEFUN |%string| (|%o|) ") && form.contains("(|Main.C5.toString()| |%o|)")
						&& !form.contains("(|Main.C6.toString()|)") && form.contains("'(|%struct-Main$C6|)")
						&& form.contains("(|Main.C70.toString()| |%o|)") && !form.contains("(|Main.C71.toString()|)"));
	}

	@Test
	void aTableOverManyClassObjectsIsCutIntoFunctionsOfBoundedArms() {
		// the compile passes recurse once per clause of a cond chain: the function making
		// an instance by getDeclaredConstructor's constructor is one function a few
		// hundred clauses long, never one a class. It asks a class object its kind, which
		// holds the object's place among those the tables test above its eight bits: a
		// literal integer, not a class object, each arm compares. A table answering a
		// literal of each is a text read where the program runs, a line a place:
		// getDeclaredConstructor's constructors (a nested class's top-level class the
		// length of its name's head), getDeclaredMethods' names, and Array.newInstance's
		// names of an array of each class, the object's own names read off it and its
		// supertypes' arrays by their places. The table of the annotations tests the
		// classes that carry some (a class of the JDK's, a line of numbers) and those
		// refused, and answers none past them: the program makes the library's own
		// classes (an annotation's), which carry none, and the classes of no annotation
		// are no test of it. getClass() read as
		// an Object, or as a class of more than one class under it, finds the class
		// object by the tag of the object's structure. A class and the classes under it
		// are structures one after another, and a test of a class with classes under it,
		// a dispatch over many classes and a test of an interface many implement are
		// each one search over their structures (%obj-which). On a target of one stack
		// each class object is made where it is first asked for, of a record of a text
		// and its name (as many names as these are one text: the packages, then each
		// name's package number and rest), by its place: no variable holds one. The
		// objects' classes have the first places, in the order of their structures, so
		// that which structure an object is of is its class's place, and its name's: no
		// tag is read. A class object whose instances are structures
		// alone holds no test of an instance: isInstance reads the value's class off the
		// table and walks the classes above it. The class of an array is found by its
		// name among those of the array types' places, a text where they are 32 or more
		StringBuilder source = new StringBuilder("interface I {}\n");
		for (int i = 0; i < 600; i++) {
			source.append("static class C")
				.append(i)
				.append(i > 0 ? " extends C0" : "")
				.append(i > 0 && i < 6 ? " implements I" : "")
				.append(" { void m() { IO.println(")
				.append(i)
				.append("); } public String toString() { return \"s\"; } }\n");
		}
		source.append("Class<?>[] all = {");
		for (int i = 0; i < 600; i++) {
			source.append("C").append(i).append(".class,");
		}
		source.append("};\nvoid main() throws Exception { Object made = all[4].getDeclaredConstructor().newInstance();"
				+ " Object text = made; IO.println(text.toString());"
				+ " ((C0) made).m(); IO.println(all[0].getDeclaredMethods().length + \" \""
				+ " + all[1].getDeclaredConstructor().newInstance().getClass().getName()"
				+ " + all[3].getDeclaredConstructor().newInstance().getClass()"
				+ " + java.lang.reflect.Array.newInstance(all[2], 1).getClass().getName() + (made instanceof I)"
				+ " + ((C0) made).getClass() + ((I) made).getClass() + all[5].getAnnotations().length"
				+ " + Integer.class.getAnnotations().length + all[6].isInstance(made) + I.class.isInstance(made)"
				+ " + I.class.isAssignableFrom(all[2])); Object[] arrays = {");
		for (int i = 0; i < 32; i++) {
			source.append("new C").append(i).append("[0],");
		}
		source.append("}; }");
		List<String> forms = lower(source.toString(), "Main.java");
		assertThat(forms)
			.anyMatch(form -> form.startsWith("(DEFUN |Main.C0?| (|%o|) (IF (%OBJ-WHICH |%o| '(|%struct-Main$C0| ")
					&& form.endsWith(") T NIL))") && form.split("\\|%struct-Main\\$C", -1).length == 601)
			.anyMatch(form -> form.startsWith("(DEFUN |Main.C0.m()%v| (|%o|) (LET ((|%w| (%OBJ-WHICH |%o| '(|")
					&& form.contains("'(|%struct-Main$C1|) '(|%struct-Main$C2|) ")
					&& form.contains(
							"(IF |%w| (LET ((|%i| |%w|)) (DECLARE (TYPE (INTEGER 0 599) |%i|)) " + "(IF (EQL |%i| 0) ")
					&& form.contains("(IF (EQL |%i| 1) ") && !form.contains("(IF (< |%i| "))
			// methods with the same lowered body are one arm: the 600 classes' toString()
			// share one clause and one call, so there is no search over them
			.anyMatch(form -> form.startsWith("(DEFUN |%string| (|%o|) ")
					&& form.contains(" |%struct-Main$C1| |%struct-Main$C2| ")
					&& form.split("\\(\\|Main\\.C\\d+\\.toString\\(\\)\\| ", -1).length == 2)
			.contains("(DEFUN |Main.I%is| (|%o|) (OR (IF (%OBJ-WHICH |%o| '(|%struct-Main$C1| |%struct-Main$C2| "
					+ "|%struct-Main$C3| |%struct-Main$C4| |%struct-Main$C5|)) T NIL)))")
			.anyMatch(form -> form.startsWith("(DEFSTRUCT (|Main$C0| ") && form.contains("(:PREDICATE NIL)"));
		// The structures stand in an order of the program's own, whatever order its
		// classes are written and met in: those a search answers alike together (the
		// classes implementing K, each third by its name), the others by their names,
		// each class ahead of those under it
		List<List<String>> orders = new ArrayList<>();
		for (boolean reversed : new boolean[] { false, true }) {
			List<String> classes = new ArrayList<>();
			for (int i = 10; i < 80; i++) {
				classes.add("static class D%d extends %s%s { }".formatted(i, i < 50 ? "Object" : "A",
						i % 3 == 0 ? " implements K" : ""));
			}
			List<String> made = IntStream.range(10, 80).mapToObj("new D%d()"::formatted).toList();
			orders.add(lower("interface K {}\nstatic abstract class A {}\n"
					+ String.join("\n", reversed ? classes.reversed() : classes)
					+ "\nvoid main() { int n = 0; for (Object o : new Object[] {"
					+ String.join(", ", reversed ? made.reversed() : made)
					+ "}) { if (o instanceof K) { n++; } } IO.println(n); }", "Main.java")
				.stream()
				.filter(form -> form.startsWith("(DEFSTRUCT (|Main$"))
				.map(form -> form.substring(18, form.indexOf('|', 18)))
				.toList());
		}
		assertThat(orders.get(1)).isEqualTo(orders.get(0)).hasSize(71).satisfies(order -> {
			assertThat(order.indexOf("A")).isLessThan(order.indexOf("D50"));
			assertThat(runs(order, name -> !name.equals("A") && Integer.parseInt(name.substring(1)) % 3 == 0))
				.isLessThanOrEqualTo(2);
			assertThat(runs(order, name -> !name.equals("A") && Integer.parseInt(name.substring(1)) < 50))
				.isLessThanOrEqualTo(2);
		});
		assertThat(forms)
			.contains("(DEFUN |%class-constructor| (|%o|) (|%class-constructor%placed| |%o| (|Class.kind| |%o|)))");
		// the makers test the place, so that a segment's arms are a range a backend
		// selects in by a table
		String table = forms.stream()
			.filter(form -> form.startsWith("(DEFUN |%class-constructor%placed%make| (|%p|) "))
			.findFirst()
			.orElseThrow();
		assertThat(table.split("\\(EQL \\|%p\\| ", -1).length - 1).isBetween(2, 257);
		assertThat(table).doesNotContain("|%kind|");
		assertThat(table).doesNotContain("(EQ |%o| ");
		// a run of arms ends sooner where it passes the nodes a function's body holds,
		// which a backend would cut by compiling the whole program again: of large arms
		// (16,002 nodes) a few, of small ones as many as a segment holds
		LispVal large = JavaForms.list(java.util.Collections.nCopies(4_000, (LispVal) new LispSymbol("x")));
		LispVal small = JavaForms.list(new LispSymbol("x"));
		assertThat(JavaLowering.segments(java.util.Collections.nCopies(60, JavaForms.list(large, large)), 256))
			.extracting(List::size)
			.containsOnly(6)
			.hasSize(10);
		assertThat(JavaLowering.segments(java.util.Collections.nCopies(600, JavaForms.list(small, small)), 256))
			.extracting(List::size)
			.containsExactly(256, 256, 88);
		// Class.forName's arms of eight classes or more are one text of each name and the
		// place of its object, searched where the program runs, where the level prefers
		// size over speed; at the default level (and on the JVM, which never passes the
		// flag) they stay arms, the smaller of the two; fewer stay arms either way
		LispSymbol receiver = new LispSymbol("%o");
		List<LispVal> named = new ArrayList<>(List.of(JavaForms.cl("cond")));
		Map<String, Long> placed = new java.util.HashMap<>();
		for (int i = 0; i < 8; i++) {
			named.add(JavaForms.list(JavaForms.call("equal", receiver, JavaForms.string("p.C" + i)),
					new LispSymbol("C" + i + "%class")));
			placed.put("C" + i + "%class", 50L + i);
		}
		LispVal namedDefun = JavaForms.list(JavaForms.cl("defun"), new LispSymbol("%class-named"),
				JavaForms.list(receiver), JavaForms.list(named));
		List<LispVal> arms = new ArrayList<>(List.of(JavaForms.list(JavaForms.cl("defun"),
				new LispSymbol("%class-named"), JavaForms.list(receiver), JavaForms.list(named))));
		List<LispVal> armsKept = List.copyOf(arms);
		JavaLowering.classNamedText(arms, placed, false);
		assertThat(arms).isEqualTo(armsKept);
		List<LispVal> searched = new ArrayList<>(List.of(namedDefun));
		JavaLowering.classNamedText(searched, placed, true);
		assertThat(searched).extracting(LispVal::print)
			.containsExactly("(DEFUN |%class-named| (|%o|) (LET ((|%p| (RONTOLISP::%JAVA-TEXT-NAMED "
					+ "\"1 p.C0!b p.C1!c p.C2!d p.C3!e p.C4!f p.C5!g p.C6!h p.C7!i\" |%o|))) "
					+ "(IF |%p| (|%class-object| |%p|) NIL)))");
		List<LispVal> fewer = new ArrayList<>(List.of(JavaForms.list(JavaForms.cl("defun"),
				new LispSymbol("%class-named"), JavaForms.list(receiver), JavaForms.list(named.subList(0, 8)))));
		List<LispVal> kept = List.copyOf(fewer);
		JavaLowering.classNamedText(fewer, placed, true);
		assertThat(fewer).isEqualTo(kept);
		// arms testing a few of many places read the arm's number off a text of those
		// places alone, each with its number, where it and its reader are fewer bytes
		// than
		// the tests (an or of 60 of 4,000 places for one body); what that saves pays for
		// the largest arms, each a function of its own taking the parameters it names,
		// which an engine compiling a function at its first call compiles only where its
		// class is asked
		LispSymbol kind = new LispSymbol("%kind");
		List<LispVal> some = new ArrayList<>(List.of(JavaForms.cl("or")));
		for (long place = 61; place <= 3_660; place += 61) {
			some.add(JavaForms.call("eql", kind, JavaForms.integer(place << 8 | 1)));
		}
		LispVal vector = JavaForms.form(JavaForms.cl("vector"),
				java.util.Collections.nCopies(40, JavaForms.list(new LispSymbol("f"), new LispSymbol("%k"))));
		LispVal few = JavaForms.call("cond",
				JavaForms.list(JavaForms.list(some), JavaForms.list(new LispSymbol("one"))),
				JavaForms.list(JavaForms.call("eql", kind, JavaForms.integer(4_000L << 8)), vector),
				JavaForms.list(JavaForms.T, JavaForms.NIL));
		JavaLowering.Saved saved = new JavaLowering.Saved();
		LispVal read = JavaLowering.dispatched(few, 4_000, saved);
		assertThat(read.print()).startsWith("(LET ((|%arm| (RONTOLISP::%JAVA-TEXT-SPARSE \"210m11j1")
			.endsWith("nP2\" (ASH |%kind| -8)))) (COND ((EQL |%arm| 1) (|one|)) ((EQL |%arm| 2) " + vector.print()
					+ ") (T NIL)))");
		LispVal defun = JavaForms.list(JavaForms.cl("defun"), new LispSymbol("t%placed"),
				JavaForms.list(new LispSymbol("%o"), new LispSymbol("%k"), kind), read);
		List<LispVal> unpaid = new ArrayList<>(List.of(defun));
		JavaLowering.armFunctions(unpaid, List.of(0), 0);
		assertThat(unpaid).containsExactly(defun);
		assertThat(saved.bytes).isPositive();
		List<LispVal> paid = new ArrayList<>(List.of(defun));
		JavaLowering.armFunctions(paid, List.of(0), saved.bytes);
		assertThat(paid).extracting(LispVal::print)
			.containsExactly(defun.print().replace(vector.print(), "(|t%placed%a2| |%k|)"),
					"(DEFUN |t%placed%a2| (|%k|) " + vector.print() + ")");
		assertThat(forms).anyMatch(form -> form.startsWith("(DEFUN |%class-constructor%placed%make%2| "))
			.anyMatch(form -> form
				.startsWith("(DEFUN |%class-constructor%placed| (|%o| |%kind|) " + COLD + "(LET ((|%line| "
						+ "(RONTOLISP::%JAVA-TEXT-LINE \"")
					&& form.contains("(|java.lang.reflect.Constructor.lined(Class,String,Object)| |%o| |%line| "
							+ "(LAMBDA NIL (|%class-constructor%placed%make| (ASH |%kind| -8))))")
					&& form.contains("0|||4\n0|||4\n0|||4\n") && !form.contains("|Main")
					&& !form.contains("(EQL |%kind| "))
			.anyMatch(form -> form.startsWith("(SETQ |Main.C0%class| ") && form.matches(
					".* \"Main\\$C0\" \"C0\" \"Main\\.C0\" \\d+ \\|Object%class\\| \\(VECTOR\\) NIL NIL NIL\\)\\)"))
			.anyMatch(form -> form.startsWith("(DEFUN |%declared-methods%placed| (|%o| |%kind|) " + COLD
					+ "(LET ((|%line| (RONTOLISP::%JAVA-TEXT-LINE \"") && !form.contains("(EQL |%kind| "))
			.noneMatch(form -> form.startsWith("(DEFUN |%declared-methods%placed%2| "))
			.anyMatch(form -> form.startsWith(
					"(DEFUN |%array-of%placed| (|%o| |%kind|) " + COLD + "(OR (RONTOLISP::%JAVA-ARRAY-RECORD \"")
					&& !form.contains("(EQL |%kind| "))
			.anyMatch(form -> form.startsWith("(SETQ |%class-objects| (VECTOR NIL |"))
			.contains("(DEFUN |Object%class-of%instance| (|%o|) "
					+ "(RONTOLISP::%JAVA-CLASS-OF-TAG (%OBJ-TAG |%o|) |%classes-by-tag|))")
			.anyMatch(form -> form.startsWith("(DEFUN |Main.C0%class-of| (|%o|) (COND "
					+ "((RONTOLISP::%JAVA-CLASS-OF-TAG (%OBJ-TAG |%o|) |%classes-by-tag|)) "))
			.anyMatch(form -> form.startsWith("(DEFUN |Main.I%class-of| (|%o|) (COND "
					+ "((RONTOLISP::%JAVA-CLASS-OF-TAG (%OBJ-TAG |%o|) |%classes-by-tag|)) "))
			.anyMatch(form -> form.startsWith("(SETQ |%classes-by-tag| (RONTOLISP::%JAVA-CLASSES-BY-TAG (VECTOR |")
					&& form.contains(" |Main.C599%class|") && form.endsWith(") #'|Class.name| NIL))"))
			.anyMatch(form -> form
				.startsWith("(DEFUN |%class-annotations%placed| (|%o| |%m| |%w| |%kind|) " + COLD + "(COND ")
					&& form.contains("(RONTOLISP::%JAVA-JDK-ANNOTATIONS \";_=0;-1=1;")
					&& form.endsWith(" (|java.lang.reflect.Types.unknownAnnotations(Class)| |%o|)) (T NIL)))")
					&& form.split("\\(EQL \\|%kind\\| ", -1).length - 1 < 64)
			.anyMatch(form -> form.startsWith("(DEFUN |%jdk-annotation| (|%n|) (COND ((EQL |%n| 0) ")
					&& form.contains("\"@jdk.internal.ValueBased()\""));
		// a cond of more than 256 bodies may still be a sparse text, its dispatch over
		// the number cut into functions of at most 256 clauses
		List<LispVal> longArms = new ArrayList<>(List.of(JavaForms.cl("cond")));
		for (int i = 0; i < 300; i++) {
			long first = 2L * i + 1;
			longArms.add(JavaForms.list(
					JavaForms.call("or", JavaForms.call("eql", kind, JavaForms.integer(first << 8 | 1)),
							JavaForms.call("eql", kind, JavaForms.integer((first + 1) << 8 | 1))),
					JavaForms.call("f" + i)));
		}
		longArms.add(JavaForms.list(JavaForms.T, JavaForms.NIL));
		JavaLowering.Saved many = new JavaLowering.Saved();
		assertThat(JavaLowering.dispatched(JavaForms.list(longArms), 4_000, many).print())
			.startsWith("(LET ((|%arm| (RONTOLISP::%JAVA-TEXT-SPARSE \"");
		assertThat(many.bytes).isPositive();
		LispVal numbered = JavaLowering.dispatched(JavaForms.list(longArms), 4_000, new JavaLowering.Saved());
		List<LispVal> whole = new ArrayList<>(
				List.of(JavaForms.cl("defun"), new LispSymbol("t%placed"), JavaForms.list(kind), numbered));
		for (String declared : List.of("", COLD)) {
			if (!declared.isEmpty()) {
				whole.add(3, JavaForms.call("declare",
						JavaForms.call("optimize", JavaForms.call("speed", JavaForms.integer(0)))));
			}
			assertThat(JavaLowering.segmented(List.of(JavaForms.list(whole)), 301)).hasSize(1);
			List<LispVal> split = JavaLowering.segmented(List.of(JavaForms.list(whole)), 256);
			assertThat(split).hasSize(2);
			assertThat(split.get(0).print()).startsWith("(DEFUN |t%placed| (|%kind|) " + declared + "(LET ((|%arm| ")
				.contains("(|t%placed%2| |%kind|)");
			assertThat(split.get(1).print()).startsWith("(DEFUN |t%placed%2| (|%kind|) " + declared + "(LET ((|%arm| ");
		}
		// a method's defaults of 64 classes or more test the class's kind once and the
		// element's name in the arm
		StringBuilder defaults = new StringBuilder();
		for (int i = 0; i < 64; i++) {
			defaults.append("@interface D").append(i).append(" { int v() default 1; String n() default \"x\"; }\n");
		}
		defaults.append("void main() { Class<?>[] all = {");
		for (int i = 0; i < 64; i++) {
			defaults.append("D").append(i).append(".class,");
		}
		defaults.append("}; for (Class<?> c : all) { IO.println(c.getDeclaredMethods()[0].getDefaultValue()); } }");
		assertThat(lower(defaults.toString(), "Main.java")).anyMatch(
				form -> form.startsWith("(DEFUN |%method-default%placed| ") && form.contains("(COND ((EQL |%kind| ")
						&& form.contains("(EQUAL |%n| \"n\")") && !form.contains("(AND (EQL |%kind|"));
		assertThat(lower(
				"@interface D { int v() default 1; String n() default \"x\"; }\n"
						+ "void main() { IO.println(D.class.getDeclaredMethods()[0].getDefaultValue()); }",
				"Main.java"))
			.anyMatch(
					form -> form.startsWith("(DEFUN |%method-default%placed| ") && form.contains("(AND (EQL |%kind| "));
		List<String> asked = Java.read(source.toString(), "Main.java", JavaFiles.NONE, null, true)
			.stream()
			.map(LispVal::print)
			.toList();
		assertThat(asked)
			.noneMatch(form -> form.startsWith("(SETQ |Main.C0%class| ") || form.startsWith("(DEFVAR |Main.C0%class| "))
			.anyMatch(form -> form
				.startsWith("(DEFUN |Main.<init>()| (|this|) (SETF (|Main.all| |this|) " + "(VECTOR (|%class-object| ")
					&& form.split("\\(\\|%class-object\\| \\d+\\)", -1).length == 601)
			.anyMatch(form -> form.startsWith("(DEFUN |%class-object| (|%p|) (OR (SVREF |%class-objects| |%p|) "
					+ "(|Class.made(int,Class[],String,String[],Object[][],Object[])| |%p| |%class-objects| \""))
			.anyMatch(form -> form.startsWith("(SETQ |%class-objects| (MAKE-ARRAY "))
			.anyMatch(form -> form.startsWith("(SETQ |%class-names| (RONTOLISP::%JAVA-CLASS-NAMES \"1")
					&& form.contains(" java.lang.reflect. ") && form.contains(". 0") && form.contains("0000000")
					&& form.contains(" Main$C1 Main$C2 Main$C3 ") && form.contains(" Comparable "))
			.contains("(DEFUN |Object%class-of%instance| (|%o|) (|%structure-class| |%o|))",
					"(DEFUN |%structure-class| (|%o|) (LET ((|%p| (|%structure-place| |%o|))) "
							+ "(IF |%p| (|%class-object| |%p|) NIL)))",
					"(DEFUN RONTOLISP::%JAVA-STRUCTURE-NAME (|%o|) " + COLD
							+ "(LET ((|%p| (|%structure-place| |%o|))) (SVREF |%class-names| |%p|)))")
			.anyMatch(form -> form.startsWith("(DEFUN |%structure-place| (|%o|) (%OBJ-WHICH |%o| 'NIL '(|%struct-")
					&& form.contains(" '(|%struct-Main$C1|) '(|%struct-Main$C2|) '(|%struct-Main$C3|) "))
			.noneMatch(form -> form.contains("(%OBJ-TAG "))
			.noneMatch(form -> form.contains("(LAMBDA (|%o|) (|Main.C0?| |%o|))")
					|| form.contains("(LAMBDA (|%o|) (|Main.I%is| |%o|))"))
			.anyMatch(form -> form.startsWith("(DEFUN |Class.isInstance(Object)| (|this| |value|) ")
					&& form.contains("(|Class.structureUnder(Class,Object)| |this| |value|)"))
			.anyMatch(form -> form
				.startsWith("(DEFUN |%array-class| (|%o| |%f|) (LET ((|%n| "
						+ "(RONTOLISP::%JAVA-ARRAY-CLASS-NAME |%o| |%f| T))) (LET ((|%p| "
						+ "(RONTOLISP::%JAVA-TEXT-PLACED-NAME \"2")
					&& form.endsWith("\" |%n| |%class-names|))) (IF (> |%p| 0) (|%class-object| |%p|) "
							+ "(OR (RONTOLISP::%JAVA-ARRAY-TYPE |%n| NIL) (RONTOLISP::%JAVA-NO-CLASS |%o|))))))"));
		// a form whose read of a class object became a read of its place is a form made
		// anew, and what the lowering told of the one it wrote is told of it: a lambda
		// naming a class is one of its interface still, awaited where a thread can wait
		// in
		// it -- not one the run time calls, which refuses that wait
		String waiting = source.toString()
			.replace("void main() throws Exception {",
					"String waited(Class<?> named) throws InterruptedException {"
							+ " synchronized (this) { wait(1); } return named.getName(); }\n"
							+ "void main() throws Exception { Thread turn = new Thread(() -> { }); turn.start();"
							+ " java.util.concurrent.Callable<String> named = () -> waited(Integer.class);"
							+ " IO.println(named.call()); turn.join();");
		assertThat(Java.read(waiting, "Main.java", JavaFiles.NONE, null, true).stream().map(LispVal::print).toList())
			.anyMatch(form -> form.startsWith("(RONTOLISP:ASYNC-DEFUN |Main.main()| (|this|) ") && form
				.replaceFirst("\\(\\|%class-object\\| \\d+\\)", "|the place's|")
				.contains("(LET ((|named| (LAMBDA NIL (|Main.waited(Class)| |this| |the place's|)))) "
						+ "(LET* ((|%w0| (OR (RONTOLISP:AWAIT (FUNCALL (OR |named| (RONTOLISP::%JAVA-NPE)))) \"null\"))) "
						+ "(WRITE-LINE |%w0|))"));
	}

	@Test
	void theSameSourceLoweredTwiceGivesTheSameForms() {
		// classes that need no other are initialized before main in an order the language
		// leaves open; the order is the declaration's, never an object's identity
		StringBuilder source = new StringBuilder();
		for (int i = 0; i < 40; i++) {
			source.append("class C").append(i).append(" { static int n = ").append(i).append("; }\n");
		}
		source.append("void main() { IO.println(C0.n); }");
		List<String> first = lower(source.toString(), "Main.java");
		assertThat(lower(source.toString(), "Main.java")).isEqualTo(first);
		// the order of the static initializations is decided once where what the first
		// decision read did not move until the second: the same forms as deciding again
		String lazy = """
				class Lazy { static { System.out.println("lazy"); } static int n = 1; }
				class Main { static void main(String[] a) { IO.println(Lazy.n); } }
				""";
		JavaLowering.Lowered lowered = JavaLowering.lowered(JavaParser.parse(lazy, "Main.java", "Main"), lazy,
				"Main.java", JavaFiles.NONE);
		JavaLowering.Lowered every = with("rontolisp.java.order-always", () -> JavaLowering
			.lowered(JavaParser.parse(lazy, "Main.java", "Main"), lazy, "Main.java", JavaFiles.NONE));
		assertThat(lowered.orderDecisions()).isLessThan(every.orderDecisions());
		assertThat(lowered.forms().stream().map(LispVal::print).toList())
			.isEqualTo(every.forms().stream().map(LispVal::print).toList());
		// a pass whose forms are thrown away makes fewer of them and finds the same: a
		// body it left unreached would take a pass more
		String printed = """
				import java.util.*;
				void main() { Object o = new TreeMap<>(Map.of("a", List.of(1))); IO.println(o); }
				""";
		java.util.function.Supplier<JavaLowering.Lowered> read = () -> JavaLowering
			.lowered(JavaParser.parse(printed, "Main.java", "Main"), printed, "Main.java", JavaFiles.NONE);
		JavaLowering.Lowered all = with("rontolisp.java.forms-always", read);
		JavaLowering.Lowered fewer = read.get();
		assertThat(fewer.passes()).isEqualTo(all.passes()).isEqualTo(2);
		assertThat(fewer.forms().stream().map(LispVal::print).toList())
			.isEqualTo(all.forms().stream().map(LispVal::print).toList());
		// nor makes an answer of a class object again while nothing it reads moved: a
		// member's object names a class that names another
		String reflecting = """
				import java.lang.annotation.*;
				import java.lang.reflect.*;
				@Retention(RetentionPolicy.RUNTIME) @interface Named { String value() default "n"; }
				interface Shape { default Side side() { return new Side(1); } }
				@Named("side") record Side(int length) { Corner corner() { return new Corner(this); } }
				record Corner(Side of) { List<Side> sides() { return List.of(this.of); } }
				static class Square implements Shape { public int area(int by) { return by * side().length(); } }
				void main() throws Exception {
				    for (Class<?> type : List.of(Square.class, Shape.class, ArrayList.class)) {
				        for (Method method : type.getMethods()) { IO.println(method + " " + method.getGenericReturnType()); }
				        for (Field field : type.getDeclaredFields()) { IO.println(field.getName()); }
				    }
				    Object square = Square.class.getDeclaredConstructor().newInstance();
				    IO.println(Square.class.getMethod("area", int.class).invoke(square, 3));
				    IO.println(Side.class.getAnnotation(Named.class));
				    IO.println(square.getClass().getInterfaces()[0]);
				}
				""";
		java.util.function.Supplier<JavaLowering.Lowered> reflected = () -> JavaLowering
			.lowered(JavaParser.parse(reflecting, "Main.java", "Main"), reflecting, "Main.java", JavaFiles.NONE);
		JavaLowering.Lowered again = with("rontolisp.java.arms-always", reflected);
		JavaLowering.Lowered standing = reflected.get();
		assertThat(standing.arms()).isLessThan(again.arms());
		assertThat(standing.passes()).isEqualTo(again.passes());
		assertThat(standing.forms().stream().map(LispVal::print).toList())
			.isEqualTo(again.forms().stream().map(LispVal::print).toList());
	}

	/** What a system property set while it is made gives. */
	private static <T> T with(String property, java.util.function.Supplier<T> made) {
		String saved = System.getProperty(property);
		System.setProperty(property, "true");
		try {
			return made.get();
		}
		finally {
			if (saved == null) {
				System.clearProperty(property);
			}
			else {
				System.setProperty(property, saved);
			}
		}
	}

	@Test
	void theLoweringTable() {
		// A class is a structure, extends its :include, a field a slot with its type's
		// default, one whose allocator no constructor's function calls has none, a static
		// field a global set before main; a method's function has
		// its signature in its name; a call is direct with one body and a function
		// over the structure predicates with several, a funcall where the receiver can
		// only be a lambda; + is by the operands' static types; an unboxing tests for
		// null, and so does a call straight to a body through a reference that can be
		// null; a library class is read where the program first names it, here inside
		// method bodies; a catch makes the exceptions of the run time's it takes from
		// the condition; the program runs inside the handler of what nothing caught.
		assertThat(
				lower("""
						interface Shape { double area(); }
						interface Op { int apply(int x); }
						abstract class Base implements Shape {
						    static int count;
						    static final int LIMIT = 10;
						    protected String label = "b";
						    Base(String label) { this.label = label; count++; }
						    public String toString() { return label + area(); }
						}
						class Circle extends Base {
						    double r;
						    Circle(double r) { super("circle"); this.r = r; }
						    public double area() { return 3 * r * r; }
						}
						class Rect extends Base {
						    Rect() { super("rect"); }
						    public double area() { float one = 1; return one; }
						}
						class L1 {
						    static int twice(int x) { return x * 2; }
						    static long wide(long x, int y) { return x + y << 3; }
						    static String show(Shape s, Object o, char c, boolean b) { return "s=" + s + o + c + b + s.area(); }
						    static int loop(int[] xs) {
						        int sum = 0;
						        for (int i = 0; i < xs.length; i++) { if (xs[i] < 0) continue; if (xs[i] > 99) break; sum += xs[i]; }
						        return sum;
						    }
						    static int guarded(Object o, int d) {
						        try { Circle c = (Circle) o; return (int) c.r / d; }
						        catch (ArithmeticException e) { return -1; }
						        finally { Base.count = Base.LIMIT; }
						    }
						    static Op adder(int n) { return x -> x + n; }
						    public static void main(String[] args) {
						        Shape s = new Circle(1.5);
						        Integer boxed = twice(3);
						        Boolean flag = boxed > 3;
						        System.out.println(show(s, boxed, 'c', flag) + adder(1).apply(2) + (s instanceof Rect) + (s instanceof Shape));
						        if (loop(new int[] {1, -2}) == 3) throw new IllegalStateException("x");
						    }
						}
						""",
						"L1.java"))
			.contains(
					"(DEFSTRUCT (|Base| (:CONC-NAME |Base.|) (:CONSTRUCTOR NIL) (:PREDICATE |Base?|) "
							+ "(:COPIER NIL) (:%UNNAMED-MISS) (:%BARE)) (|label| NIL))",
					"(DEFSTRUCT (|Circle| (:INCLUDE |Base|) (:CONC-NAME |Circle.|) (:CONSTRUCTOR |%make-Circle| "
							+ "NIL) (:PREDICATE |Circle?|) (:COPIER NIL) (:%UNNAMED-MISS) (:%BARE)) (|r| 0.0))",
					"(DEFSTRUCT (|j%L1| (:CONC-NAME L1.) (:CONSTRUCTOR |%make-L1| NIL) (:PREDICATE |j%L1?|) (:COPIER "
							+ "NIL) (:%UNNAMED-MISS) (:%BARE)))",
					"(DEFVAR |Base.count| 0)",
					"(DEFUN |Base.<init>(String)| (|this| |label|) (PROGN (SETF (|Base.label| |this|) \"b\") (SETF "
							+ "(|Base.label| |this|) |label|) (SETQ |Base.count| (%MASK-SIGNED-FIELD 32 (+ (THE "
							+ "(SIGNED-BYTE 32) |Base.count|) 1)))))",
					"(DEFUN |Base.toString()| (|this|) (%STRING-CONCAT (OR (|Base.label| (THE "
							+ "|Base| |this|)) \"null\") (%DOUBLE-TEXT " + "(|Base.area()%v| |this|))))",
					"(DEFUN |Circle.new(double)| (|r|) (LET ((|this| (|%make-Circle|))) (|Circle.<init>(double)| "
							+ "|this| |r|) |this|))",
					// a variable of a floating type is declared of the float its values
					// are
					"(DEFUN |Circle.<init>(double)| (|this| |r|) (DECLARE (TYPE DOUBLE-FLOAT |r|)) (PROGN "
							+ "(|Base.<init>(String)| |this| \"circle\") (SETF (|Circle.r| |this|) |r|)))",
					"(DEFUN |Rect.area()| (|this|) (LET ((|one| 1.0)) (DECLARE (TYPE SINGLE-FLOAT |one|)) |one|))",
					"(DEFUN |Circle.area()| (|this|) (* (* 3.0 (|Circle.r| (THE |Circle| |this|))) "
							+ "(|Circle.r| (THE |Circle| |this|))))",
					"(DEFUN |Rect.new()| NIL (LET ((|this| (|%make-Rect|))) (|Rect.<init>()| |this|) |this|))",
					"(DEFUN |L1.twice(int)| (|x|) (DECLARE (TYPE (SIGNED-BYTE 32) |x|)) (%MASK-SIGNED-FIELD 32 (* "
							+ "|x| 2)))",
					"(DEFUN |L1.wide(long,int)| (|x| |y|) (DECLARE (TYPE (SIGNED-BYTE 64) |x|) (TYPE (SIGNED-BYTE "
							+ "32) |y|)) (%MASK-SIGNED-FIELD 64 (ASH (%MASK-SIGNED-FIELD 64 (+ |x| |y|)) 3)))",
					"(DEFUN |L1.show(Shape,Object,char,boolean)| (|s| |o| |c| |b|) (DECLARE (TYPE (INTEGER 0 "
							+ "1114111) |c|)) (%STRING-CONCAT (%STRING-CONCAT (%STRING-CONCAT (%STRING-CONCAT "
							+ "(%STRING-CONCAT \"s=\" (|%string| |s|)) (|%string| |o|)) (RONTOLISP::%JAVA-CHAR-STRING "
							+ "|c|)) (IF |b| \"true\" \"false\")) (%DOUBLE-TEXT (|Shape.area()%v| " + "|s|))))",
					// an array is declared of its vector or nil, and asserted of its
					// vector
					// where it is no null
					"(DEFUN |L1.loop(int[])| (|xs|) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY (UNSIGNED-BYTE 32) (*))) "
							+ "|xs|)) (LET ((|sum| 0)) (DECLARE (TYPE (SIGNED-BYTE 32) |sum|)) (LET "
							+ "((|i| 0)) (DECLARE (TYPE (SIGNED-BYTE 32) |i|)) (BLOCK |%break| (WHILE (< |i| (THE "
							+ "(SIGNED-BYTE 32) (LENGTH (THE (SIMPLE-ARRAY (UNSIGNED-BYTE 32) (*)) (OR |xs| "
							+ "(RONTOLISP::%JAVA-NPE)))))) (BLOCK |%continue| (IF (< "
							+ "(%MASK-SIGNED-FIELD 32 (AREF |xs| |i|)) 0) (RETURN-FROM |%continue| NIL)) (IF (> "
							+ "(%MASK-SIGNED-FIELD 32 (AREF |xs| |i|)) 99) (RETURN-FROM |%break| NIL)) (SETQ |sum| "
							+ "(%MASK-SIGNED-FIELD 32 (+ |sum| (%MASK-SIGNED-FIELD 32 (AREF |xs| |i|)))))) (SETQ |i| "
							+ "(%MASK-SIGNED-FIELD 32 (+ |i| 1)))))) |sum|))",
					"(DEFUN |L1.guarded(Object,int)| (|o| |d|) (DECLARE (TYPE (SIGNED-BYTE 32) |d|)) (BLOCK |%fn| "
							+ "(UNWIND-PROTECT (HANDLER-CASE (LET ((|c| (LET ((|%t0| |o|)) (IF (OR (NULL |%t0|) "
							+ "(|Circle?| |%t0|)) |%t0| (|%cast-refused| |%t0| \"Circle\"))))) (RETURN-FROM |%fn| "
							+ "(%MASK-SIGNED-FIELD 32 (THE (INTEGER -2147483648 2147483648) (TRUNCATE (THE (SIGNED-BYTE "
							+ "32) (RONTOLISP::%JAVA-DOUBLE-TO-INT (|Circle.r| |c|))) |d|))))) ((SATISFIES |%catch0|) "
							+ "(|%t1|) (LET ((|e| (OR (RONTOLISP::%JAVA-THROWN |%t1|) (|%lisp-error| |%t1|)))) "
							+ "(RETURN-FROM |%fn| -1)))) (SETQ |Base.count| 10))))",
					// a failed cast's ClassCastException is one function's, whose words
					// a lambda has none of
					"(DEFUN |%cast-refused| (|%v| |%t|) (RONTOLISP::%JAVA-THROW (|ClassCastException.new(String)| (IF "
							+ "(FUNCTIONP |%v|) NIL (%STRING-CONCAT (%STRING-CONCAT \"class \" (|%class-name| |%v|)) "
							+ "(%STRING-CONCAT \" cannot be cast to class \" |%t|)))) #'|Throwable.toString()|))",
					// a catch clause's type is its test: a condition no clause takes goes
					// on as it came, signalled by nothing
					"(DEFUN |%catch0| (|%c|) (|ArithmeticException?| (OR (RONTOLISP::%JAVA-THROWN |%c|) "
							+ "(|%lisp-error| |%c|))))",
					"(DEFUN |L1.adder(int)| (|n|) (DECLARE (TYPE (SIGNED-BYTE 32) |n|)) (LAMBDA (|x|) (DECLARE "
							+ "(TYPE (SIGNED-BYTE 32) |x|)) (%MASK-SIGNED-FIELD 32 (+ |x| |n|))))",
					"(DEFUN |L1.main(String[])| (|args|) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY T (*))) |args|)) "
							+ "(LET ((|s| (|Circle.new(double)| 1.5))) (LET ((|boxed| "
							+ "(|L1.twice(int)| 3))) (LET ((|flag| (IF (> (THE (SIGNED-BYTE 32) (OR |boxed| "
							+ "(RONTOLISP::%JAVA-NULL-UNBOX))) 3) T :FALSE))) (WRITE-LINE (%STRING-CONCAT (%STRING-CONCAT "
							+ "(%STRING-CONCAT (|L1.show(Shape,Object,char,boolean)| |s| |boxed| 99 "
							+ "(RONTOLISP::%JAVA-UNBOX-BOOLEAN |flag|)) (%DECIMAL-PIECE (FUNCALL (OR "
							+ "(|L1.adder(int)| 1) (RONTOLISP::%JAVA-NPE)) 2))) (IF (|Rect?| |s|) \"true\" \"false\")) "
							+ "(IF (NOT (NULL |s|)) \"true\" \"false\"))) (IF (= (THE (SIGNED-BYTE 32) (|L1.loop(int[])| "
							+ "(MAKE-ARRAY 2 :ELEMENT-TYPE '(UNSIGNED-BYTE 32) :INITIAL-CONTENTS '(1 4294967294)))) 3) "
							+ "(RONTOLISP::%JAVA-THROW (|IllegalStateException.new(String)| \"x\") "
							+ "#'|Throwable.toString()|))))))",
					"(DEFUN |%class-name| (|%o|) (COND ((|ClassCastException?| |%o|) \"java.lang.ClassCastException\")"
							+ " ((|ArithmeticException?| |%o|) \"java.lang.ArithmeticException\") ((|IllegalStateException?|"
							+ " |%o|) \"java.lang.IllegalStateException\") ((|Circle?| |%o|) \"Circle\") ((|Rect?| |%o|)"
							+ " \"Rect\") ((|j%L1?| |%o|) \"L1\") (T (RONTOLISP::%JAVA-CLASS-NAME |%o| T))))",
					"(DEFUN |Throwable.toString()| (|this|) (LET ((|name| (|%class-name| |this|))) (LET ((|text| "
							+ "(|Throwable.getLocalizedMessage()| |this|))) (IF (NULL |text|) |name| (%STRING-CONCAT (%STRING-CONCAT "
							+ "|name| \": \") (OR |text| \"null\"))))))",
					"(DEFUN |Base.area()%v| (|%o|) (COND ((|Circle?| |%o|) (|Circle.area()| |%o|)) ((|Rect?| "
							+ "|%o|) (|Rect.area()| |%o|)) (T (RONTOLISP::%JAVA-NO-RECEIVER |%o|))))",
					"(DEFUN |Shape.area()%v| (|%o|) (COND ((|Circle?| |%o|) (|Circle.area()| |%o|)) ((|Rect?| "
							+ "|%o|) (|Rect.area()| |%o|)) (T (RONTOLISP::%JAVA-NO-RECEIVER |%o|))))",
					"(DEFUN |%string| (|%o|) (COND ((|Base?| |%o|) (|Base.toString()| |%o|)) ((|Throwable?| |%o|) "
							+ "(|Throwable.toString()| |%o|)) (T (RONTOLISP::%JAVA-TO-STRING |%o|))))",
					"(DEFUN |%lisp-error| (|%c|) (LET ((|%e| (RONTOLISP::%JAVA-EXCEPTION-OF |%c|))) (COND ((EQUAL "
							+ "(CAR |%e|) \"java.lang.ArithmeticException\") (|ArithmeticException.new(String)| (CDR |%e|))))))",
					// what nothing caught is the pipeline's own report with the program's
					// line in it: no handler holds the condition
					"(%REPORTING-UNCAUGHT #'RONTOLISP::%JAVA-UNCAUGHT-THROWN-LINE (%HOST-EXIT 1) (|L1.main(String[])| "
							+ "NIL))");
		// every exception class the run time's table names is one the lowering can make,
		// in every program or in those whose formats can raise it
		Matcher named = Pattern.compile("\"(java\\.(?:lang|util)\\.\\w+Exception)\"").matcher(runtimeLibrary());
		while (named.find()) {
			assertThat(Stream.concat(JavaLowering.RAISED.stream(), JavaLowering.FORMAT_RAISED.stream()))
				.as("java.lisp names %s", named.group(1))
				.contains(named.group(1));
		}
		// and every error it names, an initialization's
		Matcher errors = Pattern.compile("\"(java\\.lang\\.\\w+Error)\\b").matcher(runtimeLibrary());
		while (errors.find()) {
			assertThat(Stream.concat(JavaLowering.INITIALIZATION_RAISED.stream(),
					Stream.of(JavaLowering.STACK_OVERFLOW_ERROR)))
				.as("java.lisp names %s", errors.group(1))
				.contains(errors.group(1));
		}
		// the decimal digits above ASCII Character.digit reads are the running JDK's
		assertThat(runtimeLibrary()).as("java.lisp's %java-unicode-digit").contains("\"" + decimalZeros() + "\"");
		// the prelude keeps a function a program names in any position, so a variable or
		// a slot of java.lisp named as one keeps it in every program reaching the
		// definition: `describe` kept 10 KB of wasm in each program that throws. So of
		// the libraries java.lisp calls for a class of java.net, java.util.regex,
		// java.text or java.time: a `directory` of the URIs' kept the pathname functions,
		// and with them the default pathname, in every program resolving a URI
		Map<String, List<LispVal>> libraries = Map.of("java.lisp", JavaLibrary.everyVariantForms(), "uri.lisp",
				UriLibrary.forms(), "regex.lisp", RegexLibrary.forms(), "unicode-normalization.lisp",
				UnicodeNormalizationLibrary.forms(), "localtime.lisp", LocalTimeLibrary.forms());
		libraries.forEach((library, forms) -> {
			List<String> bound = new ArrayList<>();
			for (LispVal form : forms) {
				bound(form, bound);
			}
			assertThat(bound).as(library).isNotEmpty().noneMatch(LispPreludeLibrary::isPreludeFunction);
		});
		// a wasm module whose program is Java alone signals the failures of its code
		// itself, so its java.lisp reads none off a report's text; neither another
		// target's program nor a file Common Lisp loads does
		String failing = "class L1 { public static void main(String[] a) { System.out.println(1 / a.length); } }";
		List<LispVal> module = Java.read(failing, "L1.java", JavaFiles.NONE, null, true);
		assertThat(module.stream().map(LispVal::print)).contains(
				"(DEFUN RONTOLISP::%RAW-FAILURE (|datum|) (RONTOLISP::%JAVA-RAW-FAILURE |datum|))",
				"(DEFUN RONTOLISP::%RAW-INDEX-FAILURE (|index| |length|) "
						+ "(RONTOLISP::%JAVA-INDEX-FAILURE |index| |length|))",
				"(DEFUN RONTOLISP::%RAW-DIVISION-FAILURE NIL (RONTOLISP::%JAVA-DIVISION-FAILURE))");
		assertThat(JavaLibrary.process(module, Features.WASM).stream().map(LispVal::print))
			.noneMatch(form -> form.contains("%JAVA-HOST-REPORT"));
		assertThat(lower(failing, "L1.java")).noneMatch(form -> form.contains("%RAW-"));
		assertThat(Java.load(failing, "L1.java", JavaFiles.NONE, null, true).stream().map(LispVal::print))
			.noneMatch(form -> form.contains("%RAW-"));
		// no time passes within a reactor's call: its variant alone names no sleep -- but
		// where its host waits for it (--host-timer), whose timer the sleep is and where
		// a request's call idles, the next request's to ring, and what the threads have
		// left with none idling is a turn the host is asked for
		assertThat(JavaLibrary.forms(Features.WASM_REACTOR).stream().map(LispVal::print))
			.noneMatch(form -> form.contains("(SLEEP ") || form.contains("%HOST-IDLE"));
		assertThat(JavaLibrary.forms(Features.WASM).stream().map(LispVal::print))
			.anyMatch(form -> form.contains("(SLEEP "));
		assertThat(JavaLibrary.forms(Features.WASM_REACTOR.with(List.of(Features.HOST_TIMER)))
			.stream()
			.map(LispVal::print)).anyMatch(form -> form.contains("(SLEEP "))
			.anyMatch(form -> form.contains("(RONTOLISP::%HOST-IDLE "))
			.anyMatch(form -> form.contains("(RONTOLISP::%HOST-RING "))
			.anyMatch(form -> form.contains("(RONTOLISP::%HOST-WAKE "));
		// a string keeps its own hash: a table of the library's would hold every string
		// ever hashed, and threads would race on it
		for (Features target : List.of(Features.INTERPRETER, Features.JVM, Features.WASM, Features.WASM_REACTOR,
				Features.WASM.with(List.of(Features.COMPONENT, Features.ONE_THREAD)))) {
			assertThat(JavaLibrary.forms(target).stream().map(LispVal::print)).as("%s", target)
				.filteredOn(form -> form.startsWith("(DEFUN RONTOLISP::%JAVA-STRING-HASH "))
				.containsExactly("(DEFUN RONTOLISP::%JAVA-STRING-HASH (S) (%STRING-HASH S))");
		}
	}

	/**
	 * The zeros of the sets of ten code points above ASCII whose general category is Nd,
	 * in order, as java.lisp's {@code %java-unicode-digit} spells them: the characters of
	 * a string.
	 */
	private static String decimalZeros() {
		StringBuilder zeros = new StringBuilder();
		for (int code = 0x80; code <= Character.MAX_CODE_POINT; code++) {
			if (Character.getType(code) == Character.DECIMAL_DIGIT_NUMBER && Character.digit(code, 10) == 0) {
				zeros.appendCodePoint(code);
			}
		}
		return zeros.toString();
	}

	/**
	 * The names a form of java.lisp binds: parameters, let variables, a condition's
	 * slots.
	 */
	private static void bound(LispVal form, List<String> into) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		List<LispVal> parts = cons.toList();
		String head = parts.get(0) instanceof LispSymbol symbol ? symbol.name() : "";
		int bindings = switch (head) {
			case "DEFUN" -> 2;
			case "LAMBDA", "LET", "LET*", "DOLIST", "DOTIMES" -> 1;
			case "DEFINE-CONDITION" -> 3;
			default -> -1;
		};
		if (bindings >= 0 && bindings < parts.size() && parts.get(bindings) instanceof LispCons list) {
			for (LispVal binding : list.toList()) {
				LispVal name = binding instanceof LispCons pair ? pair.car() : binding;
				if (name instanceof LispSymbol symbol) {
					into.add(symbol.name());
				}
			}
		}
		for (LispVal part : parts) {
			bound(part, into);
		}
	}

	@Test
	void theDeclarationsAndStatementsPastTheFirstSlice() {
		// A record and an enum are classes with the members the language gives them; an
		// inner class holds the instance around it and a class declared in a method the
		// locals it reads, each a slot set where the instance is made; a switch is a cond
		// over the selector, cases that run into the next numbered; a pattern's binding
		// is a variable of its statement, set where the test holds; a labeled loop's
		// block has the label's name; a variable arity call makes the array; a class
		// whose static initialization shows is initialized at its first use, any other
		// before main by a function of its own, after the settings that cannot throw,
		// each a form of its own.
		assertThat(
				lower("""
						sealed interface Shape permits Circle, Square { }
						record Circle(double r) implements Shape { }
						record Square(int side) implements Shape { }
						enum Level { LOW, HIGH; static final Level[] ALL = values(); }
						class Log { static int lines; static { System.out.println("log"); } static void line() { lines++; } }
						class L2 {
						    int base = 1;
						    class Inner { int twice() { return base * 2; } }
						    static String name(int n) {
						        switch (n) {
						            case 1: return "one";
						            case 2:
						            case 3: return "few";
						            default: return "many";
						        }
						    }
						    static int fall(int n) {
						        int acc = 0;
						        switch (n) { case 1: acc += 1; case 2: acc += 10; break; default: acc = -1; }
						        return acc;
						    }
						    static double area(Shape s) {
						        return switch (s) { case Circle c -> 3 * c.r() * c.r(); case Square(int side) when side > 1 -> side * side; case Square q -> 1; };
						    }
						    static int rank(Level l) { return switch (l) { case LOW -> 1; case HIGH -> { int r = 2; yield r * 2; } }; }
						    static int size(Object o) { if (!(o instanceof String s)) return -1; return s.length(); }
						    static int sum(int... xs) { int t = 0; outer: for (int x : xs) { if (x < 0) break outer; t += x; } return t; }
						    public static void main(String[] args) {
						        int step = 3;
						        Runnable r = new Runnable() { public void run() { Log.line(); System.out.println(step); } };
						        r.run();
						        System.out.println(name(2) + fall(1) + area(new Square(2)) + rank(Level.HIGH) + size("abc") + sum(1, 2) + new L2().new Inner().twice() + Level.ALL.length + Log.lines);
						    }
						}
						""",
						"L2.java"))
			.contains(
					"(DEFSTRUCT (|Circle| (:INCLUDE |java.lang.Record|) (:CONC-NAME |Circle.|) (:CONSTRUCTOR |%make-Circle| "
							+ "NIL) (:PREDICATE |Circle?|) (:COPIER NIL) (:%UNNAMED-MISS) (:%BARE)) (|r| 0.0))",
					"(DEFSTRUCT (|L2$Inner| (:CONC-NAME |L2.Inner.|) (:CONSTRUCTOR |%make-L2.Inner| NIL) (:PREDICATE "
							+ "|L2.Inner?|) (:COPIER NIL) (:%UNNAMED-MISS) (:%BARE)) (|this$0| NIL))",
					"(DEFSTRUCT (|j%L2$1| (:CONC-NAME L2$1.) (:CONSTRUCTOR |%make-L2$1| NIL) (:PREDICATE |j%L2$1?|) "
							+ "(:COPIER NIL) (:%UNNAMED-MISS) (:%BARE)) (|val$step$0| NIL))",
					"(DEFUN |Circle.toString()| (|this|) (%STRING-CONCAT (%STRING-CONCAT "
							+ "\"Circle[r=\" (%DOUBLE-TEXT (|Circle.r| (THE " + "|Circle| |this|)))) \"]\"))",
					"(DEFUN |Circle.equals(Object)| (|this| |$o|) (LET ((|$that| NIL)) (AND (AND "
							+ "(|Circle?| |$o|) (PROGN (SETQ |$that| |$o|) T)) (= (THE (SIGNED-BYTE "
							+ "32) (RONTOLISP::%JAVA-DOUBLE-COMPARE (|Circle.r| (THE |Circle| "
							+ "|this|)) (|Circle.r| |$that|))) 0))))",
					"(DEFUN |Log.line()| NIL (PROGN (|Log.<clinit>|) (SETQ |Log.lines| (%MASK-SIGNED-FIELD 32 (+ "
							+ "(THE (SIGNED-BYTE 32) |Log.lines|) 1)))))",
					"(DEFUN |L2.name(int)| (|n|) (DECLARE (TYPE (SIGNED-BYTE 32) |n|)) (COND ((EQL |n| 1) \"one\") "
							+ "((OR (EQL |n| 2) (EQL |n| 3)) \"few\") (T \"many\")))",
					"(DEFUN |L2.fall(int)| (|n|) (DECLARE (TYPE (SIGNED-BYTE 32) |n|)) (LET ((|acc| 0)) (DECLARE "
							+ "(TYPE (SIGNED-BYTE 32) |acc|)) (BLOCK |%break| (LET ((|%t0| (COND ((EQL |n| 1) 0) ((EQL "
							+ "|n| 2) 1) (T 2)))) (IF (<= |%t0| 0) (SETQ |acc| (%MASK-SIGNED-FIELD 32 (+ |acc| 1)))) (IF "
							+ "(<= |%t0| 1) (PROGN (SETQ |acc| (%MASK-SIGNED-FIELD 32 (+ |acc| 10))) (RETURN-FROM "
							+ "|%break| NIL))) (IF (<= |%t0| 2) (SETQ |acc| -1)))) |acc|))",
					"(DEFUN |L2.area(Shape)| (|s|) (LET ((|c| NIL) (|side| 0) (|q| NIL)) (COND ((NULL |s|) "
							+ "(RONTOLISP::%JAVA-NULL-SWITCH)) ((AND (|Circle?| |s|) (PROGN (SETQ |c| |s|) T)) (* (* 3.0 "
							+ "(|Circle.r()| (OR |c| (RONTOLISP::%JAVA-NPE)))) (|Circle.r()| (OR |c| "
							+ "(RONTOLISP::%JAVA-NPE))))) ((AND (AND (|Square?| |s|) (PROGN (SETQ |side| (|Square.side| "
							+ "|s|)) T)) (> |side| 1)) (FLOAT (%MASK-SIGNED-FIELD 32 (* |side| |side|)) 1.0)) ((AND "
							+ "(|Square?| |s|) (PROGN (SETQ |q| |s|) T)) 1.0) (T (RONTOLISP::%JAVA-NO-MATCH)))))",
					"(DEFUN |L2.rank(Level)| (|l|) (COND ((EQ |l| |Level.LOW|) 1) ((EQ |l| |Level.HIGH|) (LET ((|r| "
							+ "2)) (DECLARE (TYPE (SIGNED-BYTE 32) |r|)) (%MASK-SIGNED-FIELD 32 (* |r| 2)))) ((NULL |l|) "
							+ "(RONTOLISP::%JAVA-NULL-SWITCH)) (T (RONTOLISP::%JAVA-NO-MATCH))))",
					"(DEFUN |L2.size(Object)| (|o|) (LET ((|s| NIL)) (IF (NOT (AND (SIMPLE-STRING-P |o|) (PROGN "
							+ "(SETQ |s| |o|) T))) -1 (LENGTH (OR |s| (RONTOLISP::%JAVA-NPE))))))",
					"(DEFUN |L2.sum(int[])| (|xs|) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY (UNSIGNED-BYTE 32) (*))) "
							+ "|xs|)) (LET ((|t| 0)) (DECLARE (TYPE (SIGNED-BYTE 32) |t|)) (BLOCK "
							+ "|outer%break| (LET ((|%t1| (THE (SIMPLE-ARRAY (UNSIGNED-BYTE 32) (*)) (OR |xs| "
							+ "(RONTOLISP::%JAVA-NPE))))) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY (UNSIGNED-BYTE 32) (*))) "
							+ "|%t1|)) (LET ((|%t3| (LENGTH |%t1|))) (DECLARE (TYPE (SIGNED-BYTE 32) |%t3|)) (LET ((|%t2| "
							+ "0)) (DECLARE (TYPE (SIGNED-BYTE 32) |%t2|)) (WHILE (< |%t2| |%t3|) (LET ((|x| "
							+ "(%MASK-SIGNED-FIELD 32 (AREF |%t1| |%t2|)))) (DECLARE (TYPE (SIGNED-BYTE 32) |x|)) (IF (< "
							+ "|x| 0) (RETURN-FROM |outer%break| NIL)) (SETQ |t| (%MASK-SIGNED-FIELD 32 (+ |t| |x|)))) "
							+ "(SETQ |%t2| (%MASK-SIGNED-FIELD 32 (+ |%t2| 1)))))))) |t|))",
					"(DEFUN |L2$1.run()| (|this|) (PROGN (|Log.line()|) (WRITE-LINE (%DECIMAL-PIECE "
							+ "(|L2$1.val$step$0| (THE |j%L2$1| |this|))))))",
					"(DEFUN |L2$1.new()| (|%c0|) (LET ((|this| (|%make-L2$1|))) (SETF (|L2$1.val$step$0| |this|) "
							+ "|%c0|) |this|))",
					"(DEFUN |L2.Inner.twice()| (|this|) (%MASK-SIGNED-FIELD 32 (* (THE (SIGNED-BYTE "
							+ "32) (|L2.base| (|L2.Inner.this$0| (THE |L2$Inner| |this|)))) 2)))",
					"(DEFUN |L2.Inner.new()| (|%outer|) (LET ((|this| (|%make-L2.Inner|))) (SETF (|L2.Inner.this$0| "
							+ "|this|) |%outer|) |this|))",
					"(DEFUN |Log.<clinit>| NIL (IF |Log.<clinit>%done| NIL (PROGN (SETQ |Log.<clinit>%done| T) "
							+ "(WRITE-LINE \"log\"))))",
					"(DEFUN |%initialization| NIL (PROGN (SETQ |Level.LOW| (|Level.new(String,int)| \"LOW\" 0)) (SETQ "
							+ "|Level.HIGH| (|Level.new(String,int)| \"HIGH\" 1)) (SETQ |Level.$VALUES| (VECTOR |Level.LOW| "
							+ "|Level.HIGH|)) (SETQ |Level.ALL| (|Level.values()|))))")
			.contains("(DEFVAR |Level.$VALUES| NIL)", "(DEFVAR |Log.lines| 0)", "(DEFVAR |Log.<clinit>%done| NIL)")
			.containsSubsequence(
					"(%REPORTING-UNCAUGHT #'RONTOLISP::%JAVA-UNCAUGHT-LINE (%HOST-EXIT 1) (|%initialization|) "
							+ "(|L2.main(String[])| NIL))");
	}

	@Test
	void typeParametersLambdasAndBoxes() {
		// A type parameter is erased: a method's name has its bound, and a member typed
		// by one is converted where the type it is read through gives a box. An override
		// through a type parameter is one entry of the dispatcher, beside the predicates
		// of the library's own values, each testing an argument it takes narrower as a
		// bridge method casts it. A lambda is a function, called by funcall; the
		// lambdas of an interface instanceof asks for are structures holding it. A method
		// reference is the lambda calling the method. A boxed long is the number in a
		// cons, and an unboxing tests for null.
		assertThat(
				lower("""
						import java.util.function.Function;

						interface Named { String name(); default String greet() { return "hi " + name(); } }
						interface Task { void run(); }
						class Version implements Comparable<Version> {
						    final int n;
						    Version(int n) { this.n = n; }
						    public int compareTo(Version o) { return n - o.n; }
						}
						class Box<T extends Comparable<T>> {
						    T held;
						    Box(T held) { this.held = held; }
						    boolean above(T other) { return held.compareTo(other) > 0; }
						    <R> R with(Function<? super T, ? extends R> f) { return f.apply(held); }
						}
						class L3 {
						    static <T> T pick(T a, T b) { return a != null ? a : b; }
						    static long sum(Long a, Integer b) { return a + b; }
						    public static void main(String[] args) {
						        Box<Version> v = new Box<>(new Version(2));
						        Box<String> s = new Box<>("b");
						        Named named = () -> "n";
						        Task task = () -> { };
						        Object o = named;
						        Long big = 5L;
						        int len = s.with(String::length);
						        System.out.println(v.above(new Version(1)) + " " + s.above("a") + (o instanceof Named n ? n.greet() : "") + sum(big, len) + pick(1, 2));
						        task.run();
						    }
						}
						""",
						"L3.java"))
			.contains(
					"(DEFSTRUCT (|Named$$Lambda| (:CONSTRUCTOR |%make-Named$$Lambda| (|%f|)) (:PREDICATE |Named$$Lambda?|) "
							+ "(:COPIER NIL) (:%UNNAMED-MISS) (:%BARE)) |%f|)",
					"(DEFUN |Box.above(Comparable)| (|this| |other|) (> (THE (SIGNED-BYTE 32) "
							+ "(|Comparable.compareTo(Object)%v| (|Box.held| (THE |Box| |this|)) " + "|other|)) 0))",
					"(DEFUN |Box.with(java.util.function.Function)| (|this| |f|) (FUNCALL (OR |f| "
							+ "(RONTOLISP::%JAVA-NPE)) (|Box.held| (THE |Box| |this|))))",
					"(DEFUN |L3.pick(Object,Object)| (|a| |b|) (IF (NOT (NULL |a|)) |a| |b|))",
					"(DEFUN |L3.sum(Long,Integer)| (|a| |b|) (%MASK-SIGNED-FIELD 64 (+ (THE (SIGNED-BYTE 64) (CAR "
							+ "(OR |a| (RONTOLISP::%JAVA-NULL-UNBOX)))) (THE (SIGNED-BYTE 64) (OR |b| "
							+ "(RONTOLISP::%JAVA-NULL-UNBOX))))))",
					"(DEFUN |L3.main(String[])| (|args|) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY T (*))) |args|)) "
							+ "(LET ((|v| (|Box.new(Comparable)| (|Version.new(int)| "
							+ "2)))) (LET ((|s| (|Box.new(Comparable)| \"b\"))) (LET ((|named| (|%make-Named$$Lambda| "
							+ "(LAMBDA NIL \"n\")))) (LET ((|task| (LAMBDA NIL NIL))) (LET ((|o| |named|)) (LET ((|big| "
							+ "(CONS 5 :LONG))) (LET ((|len| (OR (|Box.with(java.util.function.Function)| |s| "
							+ "(LAMBDA (|%t0|) (LENGTH (OR |%t0| (RONTOLISP::%JAVA-NPE))))) "
							+ "(RONTOLISP::%JAVA-NULL-UNBOX)))) (DECLARE (TYPE (SIGNED-BYTE 32) |len|)) (LET ((|n| NIL)) "
							+ "(WRITE-LINE (%STRING-CONCAT (%STRING-CONCAT (%STRING-CONCAT (%STRING-CONCAT "
							+ "(%STRING-CONCAT (IF (|Box.above(Comparable)| |v| (|Version.new(int)| 1)) \"true\" \"false\") \" \") "
							+ "(IF (|Box.above(Comparable)| |s| \"a\") \"true\" \"false\")) (OR (IF (|Named%is| |o|) (PROGN (SETQ "
							+ "|n| |o|) (|Named.greet()%v| |n|)) \"\") \"null\")) (%DECIMAL-PIECE (|L3.sum(Long,Integer)| "
							+ "|big| |len|))) (LET ((|%t1| (|L3.pick(Object,Object)| 1 2))) (IF |%t1| (%DECIMAL-PIECE |%t1|) "
							+ "\"null\"))))) (FUNCALL (OR |task| (RONTOLISP::%JAVA-NPE)))))))))))",
					"(DEFUN |Named.name()%v| (|%o|) (COND ((|Named$$Lambda?| |%o|) (FUNCALL (|Named$$Lambda-%f| "
							+ "|%o|))) (T (RONTOLISP::%JAVA-NO-RECEIVER |%o|))))",
					"(DEFUN |Comparable.compareTo(Object)%v| (|%o| |%a0|) (COND ((|Version?| |%o|) (IF (OR (NULL |%a0|) "
							+ "(|Version?| |%a0|)) (|Version.compareTo(Version)| |%o| |%a0|) (|%cast-refused| |%a0| \"Version\"))) "
							+ "((SIMPLE-STRING-P |%o|) (IF (OR (NULL |%a0|) (SIMPLE-STRING-P |%a0|)) (RONTOLISP::%JAVA-STRING-COMPARE "
							+ "|%o| |%a0|) (|%cast-refused| |%a0| \"java.lang.String\"))) ((RONTOLISP::%JAVA-LONG-P |%o|) (IF (OR "
							+ "(NULL |%a0|) (RONTOLISP::%JAVA-LONG-P |%a0|)) (RONTOLISP::%JAVA-COMPARE (CAR |%o|) (CAR |%a0|)) "
							+ "(|%cast-refused| |%a0| \"java.lang.Long\"))) ((INTEGERP |%o|) (IF (OR (NULL |%a0|) (INTEGERP |%a0|)) "
							+ "(RONTOLISP::%JAVA-COMPARE |%o| |%a0|) (|%cast-refused| |%a0| \"java.lang.Integer\"))) (T "
							+ "(RONTOLISP::%JAVA-NO-RECEIVER |%o|))))",
					"(DEFUN |%cast-refused| (|%v| |%t|) (RONTOLISP::%JAVA-THROW (|ClassCastException.new(String)| (IF (OR "
							+ "(FUNCTIONP |%v|) (|Named$$Lambda?| |%v|)) NIL (%STRING-CONCAT (%STRING-CONCAT \"class \" (|%class-name| "
							+ "|%v|)) (%STRING-CONCAT \" cannot be cast to class \" |%t|)))) #'|Throwable.toString()|))",
					"(DEFUN |Named%is| (|%o|) (OR (|Named$$Lambda?| |%o|)))");
		// What a type argument says of a value is trusted until the program's own source
		// has what puts one of another class there: an operation a compiler warns of as
		// unchecked, on something that holds a value, or an array of a generic type
		// shared as one of another.
		String reading = """
				import java.util.*;
				import java.util.function.*;
				class Held<T> { T value; }
				class Above { List<String> all() { return null; } }
				class Below extends Above { %s all() { return null; } }
				class L4 {
				    static List raw() { return List.of(1); }
				    static List<String> same(List<String> list) { return list; }
				    static List<String> done(Runnable task) { task.run(); return null; }
				    @SuppressWarnings("unchecked")
				    static void read(Object o, List<String>[] lists) {
				        List<String> list = %s;
				        System.out.println(list.get(0).length());
				    }
				    public static void main(String[] args) { read(null, null); }
				}
				""";
		String tested = "(DEFUN |String%as| (|%v|) (IF (OR (NULL |%v|) (SIMPLE-STRING-P |%v|)) |%v| "
				+ "(|%cast-refused| |%v| \"java.lang.String\")))";
		for (String trusted : List.of("List.of(\"a\")", "new ArrayList()", "(List<String>) new ArrayList()",
				"((List<String>[]) new List[1])[0]", "lists[0]")) {
			assertThat(lower(reading.formatted("List<String>", trusted), "L4.java")).as(trusted)
				.noneMatch(form -> form.contains("%as|"));
		}
		for (String unchecked : List.of("(List<String>) o", "raw()", "same(raw())", "new ArrayList<>(raw())",
				"o == null ? raw() : null", "switch (lists.length) { default -> raw(); }",
				"((Supplier<List<String>>) () -> raw()).get()", "((Supplier<List<String>>) L4::raw).get()",
				"done(() -> raw().add(1))", "done(() -> ((Held) new Held<String>()).value = 1)",
				"done(() -> { for (List<String> each : new List[1]) { } })", "done(() -> { Object[] shared = lists; })",
				"List.of(((Object[]) lists)[0].toString())")) {
			assertThat(lower(reading.formatted("List<String>", unchecked), "L4.java")).as(unchecked).contains(tested);
		}
		assertThat(lower(reading.formatted("List", "new Below().all()"), "L4.java")).contains(tested);
		// What Common Lisp hands the file it loads is of no class the file can tell.
		assertThat(Java.load(reading.formatted("List<String>", "raw()"), "L4.java", JavaFiles.NONE))
			.noneMatch(form -> form.print().contains("%as|"));
	}

	@Test
	void theLibraryIsJavaSourceLoweredAsFarAsTheProgramReaches() {
		// A collection is a class of the library's Java source: of ArrayList the program
		// holds the methods it reaches and no other, a call of one is direct while one
		// class can take it, the enhanced for asks an Iterable for its iterator, a
		// native member is its form, a member of a box written in Java a call of the
		// library's own class; the constants of a program comparing two strings by
		// reference are one object a text.
		List<String> forms = lower("""
				import java.util.*;
				class Bag implements Iterable<String> {
				    final List<String> items = new ArrayList<>();
				    public Iterator<String> iterator() { return items.iterator(); }
				}
				class L4 {
				    public static void main(String[] args) {
				        Bag bag = new Bag();
				        bag.items.add("a");
				        String first = "a";
				        for (String item : bag) { System.out.println(item == first); }
				        int[] ns = {2, 1};
				        Arrays.sort(ns);
				        System.out.println(Integer.parseInt("7") + Math.sqrt(ns[0]));
				    }
				}
				""", "L4.java");
		assertThat(forms).contains(
				"(DEFSTRUCT (|java.util.ArrayList| (:INCLUDE |java.util.AbstractList|) (:CONC-NAME |java.util.ArrayList.|) "
						+ "(:CONSTRUCTOR |%make-java.util.ArrayList| NIL) (:PREDICATE |java.util.ArrayList?|) (:COPIER "
						+ "NIL) (:%UNNAMED-MISS) (:%BARE)) (|items| NIL) (|count| 0))",
				"(DEFUN |Bag.iterator()| (|this|) (|java.util.ArrayList.iterator()| (OR "
						+ "(|Bag.items| (THE |Bag| |this|)) (RONTOLISP::%JAVA-NPE))))",
				"(DEFUN |L4.main(String[])| (|args|) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY T (*))) |args|)) "
						+ "(LET ((|bag| (|Bag.new()|))) "
						+ "(|java.util.ArrayList.add(Object)| (OR (|Bag.items| |bag|) (RONTOLISP::%JAVA-NPE)) "
						+ "|%string0|) (LET ((|first| |%string0|)) (LET* ((|%t0| (|Bag.iterator()| |bag|))) "
						+ "(WHILE (|java.util.ArrayList.Each.hasNext()| |%t0|) (LET "
						+ "((|item| (|java.util.ArrayList.Each.next()| |%t0|))) (WRITE-LINE (IF (EQ |item| |first|) "
						+ "\"true\" \"false\"))))) (LET ((|ns| (MAKE-ARRAY 2 :ELEMENT-TYPE '(UNSIGNED-BYTE 32) "
						+ ":INITIAL-CONTENTS '(2 1)))) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY (UNSIGNED-BYTE 32) "
						+ "(*))) |ns|)) (|java.util.Arrays.sort(int[])| |ns|) (WRITE-LINE " + "(%DOUBLE-TEXT (+ (FLOAT "
						+ "(|rontolisp.internal.Support.parseInt(String,int)| |%string1| 10) 1.0) (%STRICT-MATH :SQRT "
						+ "(FLOAT (%MASK-SIGNED-FIELD 32 (AREF |ns| 0)) 1.0)))))))))",
				"(DEFUN |java.util.Arrays.sort(int[])| (|a|) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY "
						+ "(UNSIGNED-BYTE 32) (*))) |a|)) (RONTOLISP::%JAVA-SORT-INTS |a| 0 (LENGTH (THE (SIMPLE-ARRAY "
						+ "(UNSIGNED-BYTE 32) (*)) (OR |a| (RONTOLISP::%JAVA-NPE))))))");
		// System.out as the receiver of a print is the host's stream, so the program
		// above holds no class of java.io; as a value it is an object of the library's
		// PrintStream, made by the static method the field is read through, and a printf
		// whose value is used is that object's.
		assertThat(forms).noneMatch(form -> form.contains("java.io."));
		// AssertJ's line under a failure is known in a run of tests alone: elsewhere no
		// throwable has a mark and no function of an assertion class keeps one
		assertThat(lower("""
				import org.assertj.core.api.AbstractAssert;
				import org.assertj.core.api.SoftAssertions;
				import static org.assertj.core.api.Assertions.assertThat;
				class L6 extends AbstractAssert<L6, String> {
				    L6(String actual) { super(actual, L6.class); }
				    L6 isBob() { failWithMessage("not bob"); return this; }
				    public static void main(String[] args) {
				        new SoftAssertions().errorsCollected();
				        assertThat("a").satisfies(value -> new L6(value).isBob());
				    }
				}
				""", "L6.java")).anyMatch(form -> form.startsWith("(DEFUN |rontolisp.internal.Where.calledBy("))
			.anyMatch(form -> form.startsWith("(DEFUN |rontolisp.internal.Where.copy("))
			.noneMatch(form -> form.contains("|Throwable.at%|") || form.contains("%JAVA-TEST-"));
		assertThat(lower("""
				import java.io.PrintStream;
				class L5 {
				    public static void main(String[] args) {
				        System.out.println(1);
				        System.out.printf("%d%n", 2);
				        PrintStream out = System.out;
				        out.println(3);
				        System.err.printf("%d%n", 4).flush();
				    }
				}
				""", "L5.java"))
			.contains("(DEFUN |L5.main(String[])| (|args|) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY T (*))) |args|)) "
					+ "(PROGN (WRITE-LINE \"1\") (WRITE-LINE \"2\") (LET ((|out| (|java.io.StandardOutput.out()|))) "
					+ "(|java.io.PrintStream.println(int)| (OR |out| (RONTOLISP::%JAVA-NPE)) 3) "
					+ "(|java.io.StandardOutput.flush()| (|java.io.PrintStream.formatted(java.io.PrintStream,String)| "
					+ "(OR (|java.io.StandardOutput.err()|) (RONTOLISP::%JAVA-NPE)) \"4\n\")))))",
					"(DEFUN |java.io.StandardOutput.text(String,boolean)| (|this| |s| |line|) (PROGN "
							+ "(WRITE-STRING |s| (IF (|java.io.StandardOutput.error| (THE |java.io.StandardOutput| "
							+ "|this|)) *ERROR-OUTPUT* *STANDARD-OUTPUT*)) (IF |line| (WRITE-CHAR (CODE-CHAR 10) "
							+ "(IF (|java.io.StandardOutput.error| (THE |java.io.StandardOutput| |this|)) "
							+ "*ERROR-OUTPUT* *STANDARD-OUTPUT*)))))");
		// A format of a constant control whose conversions the types of its arguments
		// decide is the text of each of its pieces (JavaFormatPieces); a printf writes
		// them one by one, the arguments evaluated ahead of them, but in a program
		// another thread of which can write between two. A long one stays the walk's in a
		// program that holds the walk. A local and a field of the program's own are the
		// texts they are declared with and assigned, and a conditional and a switch
		// those of their arms, a piece of each where they differ; a computed control no
		// format of the program gives an argument is read by a function of its own.
		String printed = """
				class L5 {
				    static int count() {
				        return 3;
				    }

				    public static void main(String[] args) {
				        System.out.printf("%%d of %%s!%%n", count(), "it");%s
				    }
				}
				""";
		assertThat(lower(printed.formatted(""), "L5.java")).anyMatch(form -> Pattern.compile(
				"\\(LET\\* \\(\\((\\S+) \\(\\|L5\\.count\\(\\)\\|\\)\\)\\) \\(DECLARE \\(TYPE \\(SIGNED-BYTE 32\\) \\1\\)\\) "
						+ "\\(WRITE-STRING \\(%DECIMAL-PIECE \\1\\)\\) \\(WRITE-LINE \" of it!\"\\)\\)")
			.matcher(form)
			.find()).noneMatch(form -> form.contains("%JAVA-FORMAT"));
		assertThat(lower(printed.formatted("Thread.yield();"), "L5.java")).anyMatch(
				form -> form.contains("(WRITE-STRING (%STRING-CONCAT (%DECIMAL-PIECE (|L5.count()|)) \" of it!\n\"))"));
		assertThat(lower(printed.formatted("System.out.printf(args[0], 1);"), "L5.java"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED \"%d of %s!%n\" "));
		assertThat(lower(printed.formatted("String f = \"%x\"; System.out.printf(f, 1);"), "L5.java"))
			.noneMatch(form -> form.contains("%JAVA-FORMAT"));
		// one joined of texts and whole numbers holds the numbers, and is not made
		assertThat(
				lower(printed.formatted("String f = \"%-\" + count() + \"s|%n\"; System.out.printf(f, 1);"), "L5.java"))
			.anyMatch(form -> Pattern.compile(
					"\\(LET \\(\\((\\S+) \\(\\|L5\\.count\\(\\)\\|\\)\\)\\) .*\\(RONTOLISP::%JAVA-PAD \"1\" \\1 T \" \"\\)")
				.matcher(form)
				.find() && !form.contains("|f|"))
			.noneMatch(form -> form.contains("%JAVA-FORMAT"));
		assertThat(lower(printed.formatted("String f = \"%x\"; System.out.printf(f, 1); f = args[0];"), "L5.java"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED |f| "));
		// an exception's text of three parts is the walk's where the program holds it
		assertThat(lower(printed.formatted("""
				class Own extends RuntimeException { Own(String text) { super(String.format("{%s}", text)); } }
				System.out.printf(args[0], args[1]);
				System.out.println(String.format("<%s>", args[1]));
				if (args.length > 2) { throw new Own(args[1]); }
				throw new IllegalStateException(String.format("[%s]", args[1]));"""), "L5.java"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED \"[%s]\" "))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED \"{%s}\" "))
			.noneMatch(form -> form.contains("\"<%s>\""));
		assertThat(lower(printed.formatted("""
				int n = count();
				System.out.printf(n == 1 ? "%d item%n" : "%d items%n", n);
				System.out.printf(items, n);
				String f = "%x";
				if (n > 1) {
				    f = "%o";
				}
				System.out.printf(f, 4);
				}

				static String items = "%05d";

				static void more() {
				"""), "L5.java")).anyMatch(form -> Pattern.compile(
				"\\(\\((\\S+) \\(IF \\(= \\|n\\| 1\\) T NIL\\)\\)\\) \\(WRITE-STRING \\(%DECIMAL-PIECE \\|n\\|\\)\\) "
						+ "\\(WRITE-LINE \\(IF \\1 \" item\" \" items\"\\)\\)\\)")
			.matcher(form)
			.find()
				&& form
					.contains("(PROGN (OR |L5.items| (RONTOLISP::%JAVA-NPE)) (WRITE-STRING (RONTOLISP::%JAVA-ZERO-PAD ")
				&& form.contains("(WRITE-STRING (IF (EQUAL |f| \"%x\") (RONTOLISP::%JAVA-BIT-DIGITS "))
			.noneMatch(form -> form.contains("%JAVA-FORMAT"));
		assertThat(lower(printed.formatted("System.out.printf(args[0]);"), "L5.java"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-BARE "))
			.noneMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED "));
		// A double's conversions, %f, %e and %g, are primitives where a piece writes
		// them, and a function of the run time a format it walks -- a member of the
		// library's, of a control handed on where a class of the program's declares
		// another -- is handed only where a control of the program can name one, with the
		// library's %a where a control is no constant. The
		// text of an argument is one of a number, a text and a box where no format of the
		// program is given an object.
		String doubles = """
				class L5 {
				    public static void main(String[] args) {
				        System.out.println(String.format(%s, 1.5));
				    }
				}
				""";
		assertThat(lower(doubles.formatted("\"%.2f\""), "L5.java"))
			.anyMatch(form -> form.contains("(%SHORTEST-DECIMAL 1.5 2)"))
			.noneMatch(form -> form.contains("%JAVA-FORMAT"));
		assertThat(lower(doubles.formatted("\"%(.3e|%1$+08.0f|%1$G|%1$h|%1$.2b\""), "L5.java"))
			.noneMatch(form -> form.contains("%JAVA-FORMAT"));
		String handed = """
				class L5 {
				    public static void main(String[] args) {
				        java.io.PrintStream out = new java.io.PrintStream(System.out) {
				            @Override
				            public java.io.PrintStream format(java.util.Locale l, String format, Object... args) {
				                return this;
				            }
				        };
				        out.printf(%s, 1.5);
				    }
				}
				""";
		assertThat(lower(handed.formatted("\"%.2e%1$c\""), "L5.java")).anyMatch(form -> form.contains(
				"(RONTOLISP::%JAVA-FORMAT |format| |args| #'RONTOLISP::%JAVA-NUMBER-STRING #'RONTOLISP::%JAVA-FORMAT-FLOAT)"));
		assertThat(lower(handed.formatted("\"%s %1$c\""), "L5.java")).anyMatch(form -> form
			.contains("(RONTOLISP::%JAVA-FORMAT |format| |args| #'RONTOLISP::%JAVA-NUMBER-STRING NIL)"));
		assertThat(lower(doubles.formatted("args[0]"), "L5.java"))
			.anyMatch(form -> form.contains("#'RONTOLISP::%JAVA-NUMBER-STRING #'|%format-more|)"))
			.anyMatch(form -> form.startsWith("(DEFUN |%format-more| (")
					&& form.contains("(RONTOLISP::%JAVA-FORMAT-FLOAT "));
		// A format checks its control where it runs only in a program one of whose
		// controls is no constant, or a constant one a JDK refuses
		// (JavaFormatControls): the programs above hold no check
		assertThat(lower(handed.formatted("\"%.2e%1$c\""), "L5.java"))
			.noneMatch(form -> form.contains("%JAVA-FORMAT-CHECKED"));
		assertThat(lower(doubles.formatted("args[0]"), "L5.java"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED "));
		// A control handed on -- to a constructor and the field it sets, to the body a
		// receiver chooses, joined to a text, of a literal the program compares by
		// reference -- names what every call gives it: the walk checks nothing and holds
		// those conversions, until one is computed or reflection looks a format up by
		// constants. One found by a computed name is refused, as what no call holds.
		String handedOn = """
				class L5 {
				    interface Log {
				        void log(String control, Object... args);
				    }

				    static class Out implements Log {
				        private final String control;

				        Out(String control) {
				            this.control = java.util.Objects.requireNonNull(control);
				        }

				        @Override
				        public void log(String control, Object... args) {
				            System.out.println(this.control.formatted(1.5));
				            System.out.printf(control + args.length + "%%n", args);
				        }
				    }

				    public static void main(String[] args) throws Exception {
				        Log log = new Out(%s);
				        log.log(%s, 1);
				        System.out.println("a" == log.toString());%s
				    }
				}
				""";
		String twoDigits = "\"%.2f\"";
		String looked = "System.out.println(String.class.getMethod(%s, String.class, Object[].class).invoke(null, \"%%d\", 1));";
		for (String more : new String[] { "", looked.formatted("args[0]") }) {
			assertThat(lower(handedOn.formatted(twoDigits, "\"%d\"", more), "L5.java"))
				.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT ") && form.contains("FORMAT-FLOAT"))
				.noneMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED ") || form.contains("FORMAT-HASH"));
		}
		// so is what an updater or reflection writes, what the library passes, and what a
		// host gives a method it calls: one of an interface is public unwritten
		String updated = """
				java.util.concurrent.atomic.AtomicReferenceFieldUpdater.newUpdater(Out.class, String.class, "control")
				    .set((Out) log, args[0]);""";
		String reflected = """
				java.lang.reflect.Field field = Out.class.getDeclaredField("control");
				field.setAccessible(true);
				field.set(log, args[0]);""";
		String byLibrary = """
				class Each implements java.util.function.Consumer<String> {
				    public void accept(String control) {
				        System.out.printf(control, 1);
				    }
				}
				java.util.List.of(args).forEach(new Each());""";
		for (String any : List.of(handedOn.formatted("args[0]", "\"%d\"", ""),
				handedOn.formatted(twoDigits, "args[0]", ""),
				handedOn.formatted(twoDigits, "\"%d\"", looked.formatted("\"format\"")),
				handedOn.formatted(twoDigits, "\"%d\"", updated).replace("private final", "volatile"),
				handedOn.formatted(twoDigits, "\"%d\"", reflected),
				handedOn.formatted(twoDigits, "\"%d\"", byLibrary))) {
			assertThat(lower(any, "L5.java")).anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED "))
				.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-HASH "));
		}
		assertThat(SourceLanguage.JAVA.read("""
				interface L5 {
				    static String shown(String control, int n) {
				        return String.format(control, n);
				    }

				    static String plain(int n) {
				        return shown("%d", n);
				    }
				}
				""", Features.WASM_REACTOR, "L5.java", SourceStandards.DEFAULT, SourceLoader.fileSystem()))
			.anyMatch(form -> form.print().contains("(RONTOLISP::%JAVA-FORMAT-HASH "));
		// A method that hands a format its control and its arguments is called in a copy
		// told both, one for each text and types of the elements, where every call of the
		// program's can be told so
		String handing = """
				class L5 {
				    static void put(Object[] into) { into[0] = 2.5; }

				    static void log(String control, Object... args) {
				        %s
				        System.out.println(args.length + String.format(control, args));
				    }

				    public static void main(String[] args) throws Exception {
				        log("%%d", 1);
				        log("%%d", args.length);
				        log("%%.1f", 2L);
				        %s
				    }
				}
				""";
		assertThat(lower(handing.formatted("", "log(\"none\");"), "L5.java"))
			.anyMatch(form -> form.contains("L5.log(String,Object[])%3|"))
			.noneMatch(form -> form.contains("L5.log(String,Object[])%4|") || form.contains("%JAVA-FORMAT-CHECKED"));
		assertThat(lower(handing.formatted("", "log(args[0]);"), "L5.java"))
			.noneMatch(form -> form.contains("L5.log(String,Object[])%1|"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED "));
		// so is a constructor, by new, by a subclass's super(..), an anonymous one's too,
		// and by this(..)
		String making = """
				class L5 {
				    static void put(Object[] into) { into[0] = 2.5; }

				    static class Text {
				        final String text;

				        Text(String control, Object... args) {
				            %s
				            text = args.length + String.format(control, args);
				        }

				        Text(int code) { this("%%d", code); }
				    }

				    static class Under extends Text {
				        Under(String control, Object... args) { super("<" + control + ">", args); }
				    }

				    static Text text(String control, Object... args) { return new Text(control, args) { }; }

				    public static void main(String[] args) throws Exception {
				        new Text(1);
				        new Text("%%d", args.length);
				        new Under("%%d", args.length);
				        text("%%.1f", 2L);
				        %s
				    }
				}
				""";
		assertThat(lower(making.formatted("", "new Text(\"none\");"), "L5.java"))
			.anyMatch(form -> form.contains("(|L5.Text.<init>(String,Object[])%4| |this| |%a0|)"))
			.noneMatch(form -> form.contains("L5.Text.<init>(String,Object[])%5|")
					|| form.contains("%JAVA-FORMAT-CHECKED"));
		assertThat(lower(making.formatted("", "new Under(args[0]);"), "L5.java"))
			.noneMatch(form -> form.contains("(String,Object[])%1|"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED "));
		// not where its body can change the array -- no call of these programs gives a
		// double, so a format that forgot the change refuses the one written -- nor where
		// a call the lowering does not see gives what it is given: the array is read
		// where each conversion is written, by the walk where the control is not known
		String given = "(\"%s\", new Object[] { 2.5 });";
		for (String[] any : new String[][] { { "args[0] = 2.5;", "" }, { "Object[] same = args; same[0] = 2.5;", "" },
				{ "put(args);", "" }, { "java.util.Arrays.fill(args, 2.5);", "" },
				{ "java.util.Arrays.asList(args).set(0, 2.5);", "" },
				{ "System.arraycopy(new Object[] { 2.5 }, 0, args, 0, 1);", "" },
				{ "Runnable write = () -> args[0] = 2.5; write.run();", "" },
				{ "", "L5.class.getDeclaredMethod(\"log\", String.class, Object[].class).invoke"
						+ given.replace("(", "(null, "),
						"Text.class.getDeclaredConstructor(String.class, Object[].class).newInstance" + given },
				{ "", "java.util.function.BiConsumer<String, Object[]> any = L5::log; any.accept" + given,
						"java.util.function.BiFunction<String, Object[], Text> any = Text::new; any.apply"
								+ given } }) {
			for (String program : List.of(handing.formatted(any[0], any[1]),
					making.formatted(any[0], any[any.length - 1]))) {
				assertThat(lower(program, "L5.java")).as(program)
					.noneMatch(form -> form.contains("(String,Object[])%1|"))
					.anyMatch(form -> any[0].isEmpty() ? form.contains("FORMAT-FLOAT")
							: form.contains("(RONTOLISP::%JAVA-FORMAT-ARGUMENT |args| 0 \"%d\")")
									&& form.contains("(RONTOLISP::%JAVA-FORMAT-DOUBLE "));
			}
		}
		// So is the array of any other, and the one of a method whose body only the
		// receiver tells, whose texts are of the kinds its calls give; a print to a
		// stream and a Formatter's format are written so too
		String received = """
				class L5 {
				    interface Log { void log(String control, Object... args); }

				    static class Out implements Log {
				        public void log(String control, Object... args) { %s(control, args); }
				    }

				    static class None implements Log {
				        public void log(String control, Object... args) { }
				    }

				    public static void main(String[] args) {
				        Log log = args.length > 1 ? new Out() : new None();
				        log.log("%%s of %%2$d", "a", 1);
				        %s
				    }
				}
				""";
		for (String[] one : new String[][] { { "System.out.printf", "", "RONTOLISP::%JAVA-VALUE-STRING |%t" },
				{ "new java.io.PrintStream(System.out).printf", "log.log(\"%.1f\", 2.5);",
						"RONTOLISP::%JAVA-NUMBER-STRING |%t" },
				{ "new java.util.Formatter().format", "log.log(\"%s\", log);",
						"|%string| (RONTOLISP::%JAVA-FORMAT-ARGUMENT |args| 0 " },
				{ "System.out.printf", "Object[] row = { 1, 2 }; log.log(\"%d\", row);",
						"|%string| (RONTOLISP::%JAVA-FORMAT-ARGUMENT |args| 0 " } }) {
			assertThat(lower(received.formatted(one[0], one[1]), "L5.java")).as(one[0] + one[1])
				.anyMatch(form -> form.contains("(" + one[2])
						&& form.contains("(RONTOLISP::%JAVA-FORMAT-ARGUMENT |args| 0 \"%s\")")
						&& form.contains("(RONTOLISP::%JAVA-FORMAT-ARGUMENT |args| 1 \"%2$d\")"))
				.noneMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT ")
						|| form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED ")
						|| form.contains("(RONTOLISP::%JAVA-FORMAT-WALK "));
		}
		// A control the whole program gives a few texts is written by the pieces of each:
		// a parameter by its calls, a field and a local by their assignments, a call by
		// what the bodies it runs return, a conditional by its arms; a copy told several
		// takes the one it is
		String few = """
				import java.util.function.*;
				class L5 {
				    interface Unit { String control(); }
				    record Of(String control) implements Unit { }
				    static class Fixed implements Unit { public String control() { return "%%d m"; } }
				    static String field;

				    static String control(int n) { return n > 1 ? "%%5d" : "%%d"; }

				    static String show(String control, int n) { return String.format(control, n); }

				    static void log(String control, Object... args) { System.out.println(String.format(control, args)); }

				    static String units(Unit unit) { return String.format(unit.control(), 1); }

				    public static void main(String[] args) throws Exception {
				        int n = args.length;
				        field = "%%x";
				        System.out.println(show("%%d", 1) + show("<" + control(n) + ">", 1) + String.format(field, 1));
				        System.out.println(units(n > 1 ? new Of("%%d km") : new Fixed()));
				        String local = control(n);
				        if (n > 2) { local = field; }
				        System.out.println(String.format(n > 3 ? local : "%%o", 1));
				        log(n > 4 ? "%%d" : "%%x", 1);
				        %s
				    }
				}
				""";
		assertThat(lower(few.formatted(""), "L5.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |L5.log(String,Object[])%1| (|control| |%e0|)"))
			.noneMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT ")
					|| form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED "));
		// none of them where one gives a text computed where the program runs, or where
		// the lowering does not see it
		for (String any : List.of("show(args[0], 1);", "local = args[0];", "field = args[0];",
				"units(new Of(args[0]));", "log(n > 1 ? args[0] : \"%d\", 1);", "units(() -> \"%e\");",
				"BiFunction<String, Integer, String> shows = L5::show; shows.apply(\"%e\", 1);",
				"java.util.stream.Stream.of(args).map(each -> show(each, 1)).toList();",
				"L5.class.getDeclaredMethod(\"show\", String.class, int.class).invoke(null, \"%e\", 1);",
				"L5.class.getDeclaredField(\"field\").set(null, \"%e\");",
				"Of.class.getDeclaredConstructor(String.class).newInstance(\"%e\");",
				"units((Unit) java.lang.reflect.Proxy.newProxyInstance(L5.class.getClassLoader(),"
						+ " new Class<?>[] { Unit.class }, (proxy, method, given) -> \"%e\"));")) {
			assertThat(lower(few.formatted(any), "L5.java")).as(any)
				.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED "));
		}
		// a text that holds no % whatever the program gives it is a part of the format's
		// text where the control is joined of it, a recursion's growing one too; one that
		// can hold a % is the walk's
		String unmarked = """
				class L5 {
				    static String mark = "m";

				    static void tree(int depth, String indent) {
				        System.out.printf(indent + "%%s%%n", "node");
				        if (depth > 0) { tree(depth - 1, indent + "  "); }
				    }

				    public static void main(String[] args) {
				        int n = args.length;
				        mark = "k" + n;
				        tree(n, "-".repeat(n));
				        System.out.println(String.format(mark + "%%d" + 1.5 * n, n));
				        %s
				    }
				}
				""";
		assertThat(lower(unmarked.formatted(""), "L5.java")).noneMatch(form -> form.contains("%JAVA-FORMAT"));
		for (String any : List.of("tree(1, \"%\");", "tree(1, args[0]);", "mark = args[0];",
				"String.format(\"%\" + mark + \"d\", 1);", "String.format((char) n + \"%d\", 1);")) {
			assertThat(lower(unmarked.formatted(any), "L5.java")).as(any)
				.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED "));
		}
		// a local of each file by its own assignments, declared alike at the same place
		String beside = """
				class %s { static String of(int n) { String c = null; if (n > 1) { c = "%s%%d"; } return String.format(c, n); }
				    public static void main(String[] args) { System.out.println(of(2) + L6.of(3)); } }
				""";
		assertThat(Java.read(beside.formatted("L5", "a"), "L5.java",
				(from, path) -> path.equals("L6.java") ? new JavaFiles.Source(path, beside.formatted("L6", "b")) : null)
			.stream()
			.map(LispVal::print)).anyMatch(form -> form.startsWith("(DEFUN |L6.of(int)|") && form.contains("\"b\""));
		// a Formatter's walk is the one walk of a program that has it
		assertThat(lower(doubles.formatted("args[0], new java.util.Formatter().format(args[1], 1)"), "L5.java"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-BUILT-CHECKED ")
					&& !form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED "));
		assertThat(lower(handed.formatted("\"%.2d\""), "L5.java"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-FORMAT-CHECKED |format| |args| "));
		// What a constant control is refused for, and an argument's class its conversion
		// does not take, is raised where the pieces reach it; of an argument whose class
		// only the run tells, the run time takes the value the one conversion writes.
		assertThat(lower(doubles.formatted("\"%.2d\""), "L5.java")).anyMatch(
				form -> form.contains("(RONTOLISP::%JAVA-RAISE \"java.util.IllegalFormatPrecisionException\" \"2\")"))
			.noneMatch(form -> form.contains("%JAVA-FORMAT"));
		assertThat(lower(doubles.formatted("\"%.2e%1$c\""), "L5.java"))
			.anyMatch(form -> form.contains("(PROGN (%SHORTEST-SCIENTIFIC 1.5 2) "
					+ "(RONTOLISP::%JAVA-RAISE \"java.util.IllegalFormatConversionException\" \"c != java.lang.Double\"))"))
			.noneMatch(form -> form.contains("%JAVA-FORMAT"));
		assertThat(lower(doubles.formatted("\"%d%c\", (Object) args.length, args.length"), "L5.java"))
			.anyMatch(
					form -> form.contains("(%DECIMAL-PIECE (THE (SIGNED-BYTE 64) (RONTOLISP::%JAVA-FORMAT-WHOLE #\\d ")
							&& form.contains("(RONTOLISP::%JAVA-FORMAT-CODE-POINT "))
			.noneMatch(form -> form.contains("%JAVA-FORMAT-ONE"));
		// The conversions a walk leaves to the library are branches of
		// java.util.Conversions.more, which a walk is handed only where a control can
		// name one or the program makes what one reads -- the NIL of a program above:
		// a program formatting a BigInteger holds the branch of its digits and no %t, one
		// writing a date of java.time by %t no reading of the host's zone, which only a
		// long or a Date given to a format needs.
		List<String> big = lower(handed.replace("1.5", "new java.math.BigInteger(\"1\"), 1").formatted("\"%d %c\""),
				"L5.java");
		assertThat(big).anyMatch(form -> form.contains("#'|%string| #'|%format-more|)"))
			.anyMatch(form -> form.startsWith("(DEFUN |%format-more| (")
					&& form.contains("(|java.util.Conversions.more("))
			.anyMatch(form -> form.startsWith("(DEFUN |java.util.Conversions.more(")
					&& form.contains("(RONTOLISP::%JAVA-FORMAT-EXACT "))
			.noneMatch(form -> form.contains("java.util.Conversions.Moment"));
		String timed = """
				import java.time.LocalDate;
				class L5 {
				    public static void main(String[] args) {
				        %s date = LocalDate.of(2026, 11, 21);
				        System.out.println(String.format("%%tF", date));
				    }
				}
				""";
		assertThat(lower(timed.formatted("java.time.temporal.Temporal"), "L5.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.util.Conversions.Accessor.get("))
			.noneMatch(form -> form.contains("rontolisp.internal.Dates.fields("));
		// a type that tells its fields has them asked of it, with no walk
		assertThat(lower(timed.formatted("LocalDate"), "L5.java"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-ISO-YEAR "))
			.noneMatch(form -> form.contains("%JAVA-FORMAT") || form.contains("java.util.Conversions"));
		// A MessageFormat makes a NumberFormat or a ChoiceFormat only in a program whose
		// patterns can name the type: a constant pattern given to a member taking one
		// (MessageFormat's, Logger's with parameters) names its types, a computed one or
		// a LogRecord given parameters all of them (not one reflection gives, which is
		// refused where it runs); a SimpleDateFormat only where one names date or time,
		// or where the program hands a date on as an object; and a DecimalFormat reads a
		// BigDecimal only in a program that can ask it to.
		String messaged = """
				import java.util.List;
				import java.util.logging.*;
				class L20 {
				    public static void main(String[] args) throws Exception {
				        System.out.println(java.text.MessageFormat.format(%s, 1.5));
				        Logger.getLogger("x").log(Level.INFO, %s, 2.5);%s
				    }
				}
				""";
		assertThat(lower(
				messaged.formatted("\"{0} '{1,number}'\"", "\"{0}\"",
						" java.text.MessageFormat.class.getConstructor(String.class).newInstance(\"{0}\");"),
				"L20.java"))
			.noneMatch(form -> form.contains("java.text.DecimalFormat") || form.contains("java.text.ChoiceFormat"));
		assertThat(lower(messaged.formatted("args[0]", "\"{0,choice,0#{0}}\"",
				" System.out.append(new StringBuilder().append(new java.util.Date(0)) + \"\" + new java.util.Date(1));"),
				"L20.java"))
			.noneMatch(form -> form.contains("java.text.SimpleDateFormat"));
		for (String[] dated : new String[][] { { "\"{0}\"", "\"{0, Date}\"", "" },
				{ "\"{0}\"", "\"{0,choice,0#a|1#{0,time,short}}\"", "" },
				{ "\"{0}\"", "\"{0}\"", " Object date = new java.util.Date(0);" },
				{ "args[0]", "\"{0}\"", " List.of(0L).stream().map(java.sql.Timestamp::new);" } }) {
			assertThat(lower(messaged.formatted((Object[]) dated), "L20.java")).as(String.join(" ", dated))
				.anyMatch(form -> form.startsWith("(DEFUN |java.text.MessageFormat.")
						&& form.contains("java.text.SimpleDateFormat.new(String,java.util.Locale)"));
		}
		for (String[] typed : new String[][] { { "\"{0, Number,#.#}\"", "\"{0}\"", "" },
				{ "\"{0}\"", "\"{1}{0,choice,0#a}\"", "" }, { "args[0]", "\"{0}\"", "" },
				{ "\"{0}\"", "\"{0}\"", " new LogRecord(Level.INFO, \"x\").setParameters(args);" },
				{ "\"{0}\"", "\"{0}\"", " new java.text.MessageFormat(\"{0,number}\") { };" }, { "\"{0}\"", "\"{0}\"",
						" class F extends java.text.MessageFormat { F() { super(\"{0,number}\"); } } new F();" } }) {
			assertThat(lower(messaged.formatted((Object[]) typed), "L20.java"))
				.anyMatch(form -> form.startsWith("(DEFUN |java.text.MessageFormat.subformat(String,String)| ")
						&& form.contains("java.text.DecimalFormat.new(String,java.text.DecimalFormatSymbols)"));
		}
		String parsed = """
				class L21 {
				    public static void main(String[] args) throws Exception {
				        java.text.DecimalFormat d = new java.text.DecimalFormat("0.#");%s
				        System.out.println(d.parse(args[0]));
				    }
				}
				""";
		assertThat(lower(parsed.formatted(""), "L21.java")).noneMatch(form -> form.contains("java.math.BigDecimal"));
		assertThat(lower(parsed.formatted(" d.setParseBigDecimal(true);"), "L21.java"))
			.anyMatch(form -> form.contains("java.math.BigDecimal"));
		// A SimpleDateFormat writes and reads its numbers itself: it holds a number
		// format only in a program that asks a date format for one, and its calendar
		// checks the fields set only in a program that can make a calendar not lenient.
		// A week year, a zone, a word, and the century of a year of two digits are there
		// only where a pattern given -- by a style's too -- can name them.
		String dated = """
				class L22 {
				    public static void main(String[] args) throws Exception {
				        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);%s
				        System.out.println(f.format(f.parse(args[0])));
				    }
				}
				""";
		assertThat(lower(dated.formatted(""), "L22.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.util.GregorianCalendar.computeTime()| "))
			.noneMatch(form -> form.contains("java.text.DecimalFormat")
					|| form.contains("java.util.GregorianCalendar.Strict"))
			.noneMatch(form -> Stream
				.of("GregorianCalendar.setWeekDate(", "SimpleDateFormat.zone(", "DateFormatSymbols.new(",
						"SimpleDateFormat.century(")
				.anyMatch(form::contains));
		for (String[] named : new String[][] { { " f.applyPattern(\"Y 'w'\");", "GregorianCalendar.setWeekDate(" },
				{ " f.applyPattern(\"XXX\");", "SimpleDateFormat.zone(" },
				{ " f.applyPattern(\"z\");", "java.time.format.ZoneNames.name(" },
				{ " f.applyPattern(\"MMM\");", "DateFormatSymbols.new(" },
				{ " new java.text.SimpleDateFormat(\"yy\") { };", "SimpleDateFormat.century(" },
				{ " java.text.SimpleDateFormat.class.getConstructor(String.class).newInstance(\"d\");",
						"GregorianCalendar.setWeekDate(" },
				{ " java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT);", "SimpleDateFormat.century(" },
				{ " java.text.DateFormat.getDateInstance(args.length);", "DateFormatSymbols.new(" } }) {
			assertThat(lower(dated.formatted(named[0]), "L22.java")).as(named[0])
				.anyMatch(form -> form.startsWith("(DEFUN |java.") && form.contains(named[1]));
		}
		assertThat(lower(dated.formatted(" f.getNumberFormat();"), "L22.java"))
			.anyMatch(form -> form.contains("java.text.DecimalFormat"))
			.noneMatch(form -> form.contains("java.util.GregorianCalendar.Strict"));
		assertThat(lower(dated.formatted(" f.setLenient(false);"), "L22.java"))
			.anyMatch(form -> form.contains("java.util.GregorianCalendar.Strict"))
			.noneMatch(form -> form.contains("java.text.DecimalFormat"));
		// A charset named by a constant is the charset: the member taking a Charset is
		// called, so a program naming UTF-8 holds no other charset's codec. A name
		// computed where the program runs is looked up among all of them.
		String named = """
				import java.io.*;
				import java.nio.charset.Charset;
				class L6 {
				    public static void main(String[] args) throws IOException {
				        Reader in = new InputStreamReader(System.in, "UTF-8");
				        byte[] bytes = "x".getBytes("utf-8");
				        System.out.println(new String(bytes, "UTF-8") + Charset.forName("UTF-8") + in.read() + %s);
				    }
				}
				""";
		assertThat(lower(named.formatted("1"), "L6.java")).noneMatch(form -> form.contains("Utf16"))
			.anyMatch(
					form -> form.contains("(|rontolisp.internal.Support.encode(String,java.nio.charset.Charset)| \"x\" "
							+ "(|java.nio.charset.Charset.utf8()|))"));
		assertThat(lower(named.formatted("Charset.forName(args[0])"), "L6.java"))
			.anyMatch(form -> form.contains("rontolisp.internal.Utf16.bytes(String)"));
		// A digest or a Mac named by a constant is its algorithm's class the same way, so
		// a program naming SHA-256 holds no other digest; a name computed where the
		// program runs is looked up among all of them.
		String digested = """
				import java.security.MessageDigest;
				import javax.crypto.Mac;
				class L8 {
				    public static void main(String[] args) throws Exception {
				        System.out.println(MessageDigest.getInstance("sha-256").getDigestLength() + Mac.getInstance(%s).getMacLength());
				    }
				}
				""";
		assertThat(lower(digested.formatted("\"HmacSHA256\""), "L8.java"))
			.anyMatch(form -> form.contains("(|rontolisp.internal.Sha256.of(String,int)| \"sha-256\" 3)"))
			.noneMatch(form -> form.contains("rontolisp.internal.Md5") || form.contains("rontolisp.internal.Sha1.")
					|| form.contains("rontolisp.internal.Sha512") || form.contains("rontolisp.internal.Sha3")
					|| form.contains("rontolisp.internal.Md2"));
		assertThat(lower(digested.formatted("\"HmacSHA3-256\""), "L8.java"))
			.anyMatch(form -> form.contains("(|rontolisp.internal.Sha3.of(String,int)| \"HmacSHA3-256\" 10)"));
		assertThat(lower(digested.formatted("args[0]"), "L8.java"))
			.anyMatch(form -> form.startsWith("(DEFSTRUCT (|rontolisp.internal.Md5| "))
			.anyMatch(form -> form.startsWith("(DEFSTRUCT (|rontolisp.internal.Sha512| "))
			.anyMatch(form -> form.startsWith("(DEFSTRUCT (|rontolisp.internal.Sha3| "))
			.anyMatch(form -> form.startsWith("(DEFSTRUCT (|rontolisp.internal.Md2| "));
		// An EnumSet or an EnumMap of an enum its call names -- by a call, a reference,
		// a creation or a class under the map -- takes the constants of that enum alone:
		// another enum whose class object the program holds has no values(). One whose
		// enum the call names by a type variable takes them from every enum's class
		// object, as getEnumConstants does.
		String sets = """
				import java.util.*;
				import java.util.function.Function;
				enum A { X } enum B { X } enum C { X } enum D { X }
				class L15 {
				    static <E extends Enum<E>> EnumSet<E> none(Class<E> type) { return %s; }
				    public static void main(String[] args) {
				        Function<Class<A>, EnumSet<A>> made = EnumSet::noneOf;
				        Object held = D.X;
				        System.out.println(made.apply(A.class) + " " + new EnumMap<B, String>(B.class) + " "
				                + new EnumMap<C, String>(C.class) { } + held.getClass() + none(A.class));
				    }
				}
				""";
		assertThat(lower(sets.formatted("null"), "L15.java")).anyMatch(form -> form.startsWith("(DEFUN |A.values()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |B.values()|"))
			.anyMatch(form -> form.startsWith("(DEFUN |C.values()|"))
			.noneMatch(form -> form.startsWith("(DEFUN |D.values()|"));
		assertThat(lower(sets.formatted("EnumSet.noneOf(type)"), "L15.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |D.values()|"));
		// A pool's afterExecute is handed what a task threw, which takes a catch of
		// every exception around each task: the class holding it is made only in a
		// program one of whose classes declares a hook.
		String pool = """
				import java.util.concurrent.*;
				class L7 {
				    public static void main(String[] args) {
				        new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) %s
				            .execute(() -> { });
				    }
				}
				""";
		assertThat(lower(pool.formatted(""), "L7.java")).noneMatch(form -> form.contains("ThreadPoolExecutor.Hooked"));
		// A formatter's ISO form is made only in a program that reads it; what a
		// formatter reads is a date of another class, which the classes of java.time
		// read through its fields -- as they read a class of the program's own -- only
		// in a program that can hold one.
		String formatted = """
				import java.time.*;
				import java.time.format.DateTimeFormatter;
				class L14 {
				    public static void main(String[] args) {
				        System.out.println(LocalDate.from(LocalDateTime.MIN)%s);
				    }
				}
				""";
		assertThat(
				lower(formatted.formatted(" + LocalDate.parse(args[0], DateTimeFormatter.ISO_LOCAL_DATE).toString()"),
						"L14.java"))
			.anyMatch(form -> form.contains("(SETQ |java.time.format.DateTimeFormatter.ISO_LOCAL_DATE| "
					+ "(|java.time.format.DateTimeFormatterBuilder.formatter("))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.DateTimeFormatter.<clinit>")
					&& form.contains("(SETQ |java.time.format.DateTimeFormatter.ISO_INSTANT| NIL)"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.LocalDate.from(")
					&& form.contains("TemporalQueries.localDate()"));
		assertThat(lower(formatted.formatted(""), "L14.java"))
			.noneMatch(form -> form.contains("TemporalQueries") || form.contains("java.time.format."));
		// The letters of weeks, quarters, the modified Julian day, a zone's name in words
		// and a day's period make their parts only in a program whose patterns can name
		// them -- a constant pattern names the letters outside its quotes, a computed one
		// all of them, a localized form the zone's name where its time can be full or
		// long
		// --; a field that is no ChronoField is resolved only in a program that makes
		// one,
		// and a value is asked its calendar only in a program that reaches the question.
		String patterned = """
				import java.time.format.DateTimeFormatter;
				import java.time.temporal.TemporalQueries;
				class L15 {
				    public static void main(String[] args) {
				        System.out.println(DateTimeFormatter.ofPattern(%s).parse("2026Y")%s);
				    }
				}
				""";
		// The same for an offset as GMT and its hours (O, ZZZZ), words, a year of two
		// digits, a fraction, a zone's id, an offset, a pad and an optional section,
		// which a localized form's patterns may hold too; and a formatter's decimal
		// style, the fields it resolves and resolving leniently are in a program that
		// reaches withDecimalStyle, withResolverFields and withResolverStyle, the last
		// with a style that is no read of STRICT or SMART.
		for (String strict : List.of("", ").withResolverStyle(java.time.format.ResolverStyle.STRICT")) {
			assertThat(lower(patterned.formatted("\"uuuu'Y'\"" + strict, ""), "L15.java"))
				.noneMatch(form -> form.contains("WeekFields") || form.contains("IsoFields")
						|| form.contains("JulianFields") || form.contains("Parsed.resolveOthers")
						|| form.contains("IsoChronology") || form.contains("ZoneNames")
						|| form.contains("Step.DayPeriod") || form.contains("OfPeriod()|")
						|| form.contains("Step.GmtOffset") || form.contains("getZeroDigit")
						|| form.contains("Parsed.among")
						|| form.startsWith("(DEFUN |java.time.format.Parsed.weekDay(")
								&& form.contains("java.time.DayOfWeek.of(int)")
						|| form.startsWith("(DEFUN |java.time.format.Parsed.resolveTime()| ")
								&& form.contains("ofNanoOfDay")
						|| form.contains("Step.Words") || form.contains("Step.Reduced")
						|| form.contains("Step.Fraction") || form.contains("Step.ZoneName")
						|| form.contains("Step.Offset") || form.contains("padNext")
						|| form.startsWith("(DEFUN |java.time.format.DateTimeFormatterBuilder.optionalStart()| "));
		}
		assertThat(lower(patterned.formatted("args[0]", ".query(TemporalQueries.chronology())"), "L15.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.temporal.WeekFields.of(java.time.DayOfWeek,int)| "))
			.noneMatch(form -> form.startsWith("(DEFUN |java.time.temporal.WeekFields.own("))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Parsed.resolveOthers()| "))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Parsed.query(")
					&& form.contains("java.time.chrono.IsoChronology.INSTANCE"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.ZoneNames.read(java.time.format.Reading,"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Parsed.middleOfPeriod()| "))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Step.GmtOffset.parse("))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Step.Words.parse("))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Step.Fraction.parse("));
		assertThat(lower(patterned.formatted("\"uuuu'Y'\").withDecimalStyle(java.time.format.DecimalStyle.STANDARD)"
				+ ".withResolverFields(java.time.temporal.ChronoField.YEAR)"
				+ ".withResolverStyle(java.time.format.ResolverStyle.LENIENT", ""), "L15.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Reading.numeral(int)| ")
					&& form.contains("getZeroDigit"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Parsed.resolve(")
					&& form.contains("Parsed.among"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Parsed.weekDay(")
					&& form.contains("java.time.DayOfWeek.of(int)"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Parsed.resolveTime()| ")
					&& form.contains("ofNanoOfDay"));
		// A pattern a static or a private method is given names the letters of what
		// every call passes it (Y a week's), through a lambda that captures it too; a
		// method reached otherwise (a reference) or that assigns it names all of them.
		String passed = """
				import java.time.format.DateTimeFormatter;
				import java.util.function.BiFunction;
				class L19 {
				    static Object read(String pattern, String text) { %sreturn passOn(pattern).apply(text); }
				    private static java.util.function.Function<String, Object> passOn(String pattern) {
				        return text -> DateTimeFormatter.ofPattern(pattern).parse(text);
				    }
				    public static void main(String[] args) {
				        System.out.println(read("uuuu'Y'", "2026Y"));%s
				    }
				}
				""";
		assertThat(lower(passed.formatted("", ""), "L19.java")).noneMatch(form -> form.contains("WeekFields"));
		for (List<String> otherwise : List.of(List.of("", " read(\"YYYY\", \"2026\");"),
				List.of("", " BiFunction<String, String, Object> f = L19::read;"),
				List.of("pattern = pattern.trim(); ", ""))) {
			assertThat(lower(passed.formatted(otherwise.get(0), otherwise.get(1)), "L19.java")).anyMatch(
					form -> form.startsWith("(DEFUN |java.time.temporal.WeekFields.of(java.time.DayOfWeek,int)| "));
		}
		// A localized form of constant styles names the letters of the patterns the
		// kinds of locale have for them: a medium time a half of the day in words, no
		// zone, nothing a pattern of its letters lacks; a long one a zone's name; a short
		// date a year of two digits and no words.
		String localized = """
				import java.time.*;
				import java.time.format.*;
				class L16 {
				    public static void main(String[] args) {
				        System.out.println(DateTimeFormatter.%s.format(LocalDateTime.MIN));
				    }
				}
				""";
		Predicate<String> unnamed = form -> form.contains("Step.Fraction") || form.contains("Step.ZoneName")
				|| form.contains("Step.Offset") || form.contains("padNext")
				|| form.startsWith("(DEFUN |java.time.format.DateTimeFormatterBuilder.optionalStart()| ");
		assertThat(lower(localized.formatted("ofLocalizedTime(FormatStyle.MEDIUM)"), "L16.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Step.Styled.parts(int)| "))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Step.Words.print("))
			.noneMatch(form -> form.contains("ZoneNames") || form.contains("Step.Reduced") || unnamed.test(form));
		assertThat(lower(localized.formatted("ofLocalizedTime(FormatStyle.LONG)"), "L16.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.ZoneNames.name("));
		assertThat(lower(localized.formatted("ofLocalizedDate(FormatStyle.SHORT)"), "L16.java"))
			.anyMatch(form -> form.contains("Step.Reduced"))
			.noneMatch(form -> form.contains("Step.Words") || unnamed.test(form));
		// A requested template names the letters its patterns can hold, a computed one
		// all of them; a calendar of no type is refused only in a program with one of its
		// own.
		String templated = """
				import java.time.LocalDate;
				import java.time.format.*;
				class L17 {
				    public static void main(String[] args) {
				        System.out.println(DateTimeFormatter.ofLocalizedPattern(%s).format(LocalDate.MIN));
				    }
				}
				""";
		assertThat(lower(templated.formatted("\"yMMMMEEEEdjm\""), "L17.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Step.Templated.parts(int,java.util.Locale)| "))
			.noneMatch(form -> form.contains("WeekFields") || form.contains("IsoFields") || form.contains("ZoneNames")
					|| form.contains("Step.DayPeriod") || form.contains("Texts.typed")
					|| form.contains("DateTimeFormatter.calendared") || form.contains("Parsed.dates()")
					|| form.contains("Texts.eraWords") || form.contains("Step.Reduced") || unnamed.test(form));
		// A value is written in the formatter's calendar, and a text read in
		// it, only in a program with a calendar of its own; the calendar's
		// zoned date-time is made where it writes only in one that can give a
		// formatter a zone, and is where it reads.
		String calendared = """
				import java.time.LocalDate;
				import java.time.chrono.*;
				import java.time.format.DateTimeFormatter;
				import java.time.temporal.*;
				import java.util.List;
				class L18 {
				    static final class Own extends AbstractChronology {
				        public String getId() { return "Own"; }
				        public String getCalendarType() { return "own"; }
				        public ChronoLocalDate date(int y, int m, int d) { return LocalDate.of(y, m, d); }
				        public ChronoLocalDate dateYearDay(int y, int d) { return LocalDate.ofYearDay(y, d); }
				        public ChronoLocalDate dateEpochDay(long d) { return LocalDate.ofEpochDay(d); }
				        public ChronoLocalDate date(TemporalAccessor t) { return LocalDate.from(t); }
				        public boolean isLeapYear(long y) { return IsoChronology.INSTANCE.isLeapYear(y); }
				        public int prolepticYear(Era era, int y) { return IsoChronology.INSTANCE.prolepticYear(era, y); }
				        public Era eraOf(int era) { return IsoEra.of(era); }
				        public List<Era> eras() { return List.of(IsoEra.values()); }
				        public ValueRange range(ChronoField field) { return field.range(); }
				    }
				    public static void main(String[] args) {
				        DateTimeFormatter written = DateTimeFormatter.ofPattern("uuuu G").withChronology(new Own())%s;
				        System.out.println(written.format(LocalDate.MIN)%s);
				    }
				}
				""";
		assertThat(lower(calendared.formatted("", ""), "L18.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.DateTimeFormatter.calendared(")
					&& !form.contains("zonedDateTime"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Texts.eraWords("))
			.noneMatch(form -> form.contains("ChronoZonedDateTimeImpl") || form.contains("Parsed.dates()"));
		assertThat(lower(calendared.formatted(".withZone(java.time.ZoneOffset.UTC)", " + written.parse(\"2026 1\")"),
				"L18.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.DateTimeFormatter.calendared(")
					&& form.contains("zonedDateTime"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.chrono.ChronoZonedDateTimeImpl.ofInstant("))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Parsed.dates()| "))
			.noneMatch(form -> form.startsWith("(DEFUN |java.time.format.DateTimeFormatter.reading(")
					&& form.contains("IsoChronology"));
		// Its weeks are counted over its own years, and a text naming a calendar is told
		// from one naming none, only where it makes the part that reads one.
		assertThat(lower(calendared
			.formatted("", " + written.parse(\"2026 1\") + LocalDate.MIN.get(WeekFields.ISO.weekBasedYear())"
					+ " + new java.time.format.DateTimeFormatterBuilder().appendChronologyId().toFormatter().parse(\"ISO\")"),
				"L18.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.temporal.WeekFields.own("))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.DateTimeFormatter.reading(")
					&& form.contains("IsoChronology"));
		assertThat(lower(templated.formatted("args[0]"), "L17.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.temporal.WeekFields.of(java.time.DayOfWeek,int)| "))
			.anyMatch(form -> form.contains("IsoFields.QUARTER_OF_YEAR"))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.ZoneNames.name("))
			.anyMatch(form -> form.startsWith("(DEFUN |java.time.format.Step.DayPeriod.print("))
			.noneMatch(form -> form.contains("Texts.typed"));
		assertThat(lower(pool.formatted("{ protected void afterExecute(Runnable r, Throwable t) { } }"), "L7.java"))
			.anyMatch(form -> form.contains("(DEFUN |java.util.concurrent.ThreadPoolExecutor.hooked()| NIL "
					+ "(|java.util.concurrent.ThreadPoolExecutor.Hooked.new()|))"));
		// A request of java.net.http is the program's own call of rontolisp:fetch -- the
		// transport splices and a target with none read a program that fetches --, its
		// future held in the run time's exchange, never a value of the program; a URI is
		// cut by the rules the front ends share. Where a thread is a body suspended and
		// resumed, the wait for a reply is one more suspension and the exchange is one
		// the run time reads while the threads take turns. Fetch is handed its two
		// timeouts
		// only by a program that gives a request or a client a time limit, so only such
		// a program names the keywords a transport carries its timeout arm for.
		String client = """
				import java.net.URI;
				import java.net.http.*;
				class L8 {
				    public static void main(String[] args) throws Exception {
				        HttpClient client = HttpClient.newHttpClient();
				        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost/"))%s.build();
				        %s
				    }
				}
				""";
		String blocking = "System.out.println(client.send(request, HttpResponse.BodyHandlers.ofString()).body());";
		assertThat(lower(client.formatted("", blocking), "L8.java"))
			.anyMatch(form -> form
				.contains("(HANDLER-CASE (RONTOLISP::%JAVA-HTTP-EXCHANGE (RONTOLISP:FETCH |url| (LIST :METHOD |method| "
						+ ":HEADERS (RONTOLISP::%JAVA-HTTP-FIELDS |fields|) :BODY |body|))) (ERROR "))
			.anyMatch(form -> form.contains("(RONTOLISP::%URI-REFUSAL |str|)"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-HTTP-REPLY |exchange|)"))
			.noneMatch(form -> form.contains("%JAVA-SUSPENDING") || form.contains("%JAVA-HTTP-LAUNCHED")
					|| form.contains("-TIMEOUT"));
		assertThat(lower(client.formatted(".timeout(java.time.Duration.ofSeconds(5))", blocking), "L8.java"))
			.anyMatch(form -> form.contains(":BODY |body| :CONNECT-TIMEOUT (AND (> ")
					&& form.contains(" :FIRST-BYTE-TIMEOUT (AND (> "));
		// On one thread of a component the reply is waited for on the stack, so the
		// request starts on the waitable-set every wait there waits on
		assertThat(Java
			.read(client.formatted("", blocking), "L8.java", JavaFiles.NONE, null, false,
					new am.ik.rontolisp.eval.JavaHostBoundary(null, true, true, false, false, true, null))
			.stream()
			.map(LispVal::print)
			.toList())
			.anyMatch(
					form -> form.contains("(HANDLER-CASE (RONTOLISP::%JAVA-HTTP-EXCHANGE (RONTOLISP::%JAVA-IN-WAIT-SET "
							+ "(LAMBDA NIL (RONTOLISP:FETCH |url| (LIST :METHOD |method| "))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-HTTP-REPLY |exchange|)"))
			.noneMatch(form -> form.contains("%JAVA-SUSPENDING"));
		// and so does what a socket asks of its host beside its waits -- a connect, an
		// accept and a read, which the run time waits for there itself --, a name's
		// lookup among it: a program that makes no socket has a resolver that asks no
		// host, and its lookup is the plain call
		String socket = """
				import java.net.InetAddress;
				import java.net.Socket;
				class L9 {
				    public static void main(String[] args) throws Exception {
				        System.out.println(InetAddress.getByName(args[0]));
				        %s
				    }
				}
				""";
		String connected = "try (Socket socket = new Socket(\"localhost\", 1)) { "
				+ "socket.getOutputStream().write(socket.getInputStream().read()); }";
		java.util.function.Function<String, List<String>> onOneThread = source -> Java
			.read(source, "L9.java", JavaFiles.NONE, null, false,
					new am.ik.rontolisp.eval.JavaHostBoundary(null, true, true, false, false, true, null))
			.stream()
			.map(LispVal::print)
			.toList();
		assertThat(onOneThread.apply(socket.formatted(connected)))
			.anyMatch(
					form -> form.contains("(RONTOLISP::%JAVA-IN-WAIT-SET (LAMBDA NIL (RONTOLISP::%JAVA-SOCKET-WRITE "))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-IN-WAIT-SET (LAMBDA NIL (RONTOLISP::%JAVA-NAME-LOOKUP "))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-SOCKET-READ ")
					&& !form.contains("(LAMBDA NIL (RONTOLISP::%JAVA-SOCKET-READ "));
		assertThat(onOneThread.apply(socket.formatted("")))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-NAME-LOOKUP "))
			.noneMatch(form -> form.contains("%JAVA-IN-WAIT-SET"));
		assertThat(lower(socket.formatted(connected), "L9.java"))
			.anyMatch(form -> form.contains("(RONTOLISP::%JAVA-SOCKET-WRITE "))
			.noneMatch(form -> form.contains("%JAVA-IN-WAIT-SET"));
		String async = "System.out.println(client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join().body());";
		assertThat(Java.read(client.formatted("", async), "L8.java", JavaFiles.NONE, null, true)
			.stream()
			.map(LispVal::print)
			.toList())
			.anyMatch(form -> form.contains("(RONTOLISP:AWAIT (RONTOLISP::%JAVA-SUSPENDING-HTTP-REPLY |exchange|))"))
			.anyMatch(form -> form.contains("(HANDLER-CASE (RONTOLISP::%JAVA-HTTP-LAUNCHED (RONTOLISP:FETCH |url| "))
			.noneMatch(form -> form.contains("%JAVA-HTTP-EXCHANGE"));
		// A server of com.sun.net.httpserver is the program's own call of the transport
		// every adapter serves through, handed the function that answers a request; a
		// monitor is held with no Thread in the program, since the handlers run beside
		// the thread it started on. Where the host has threads the program's end waits
		// for the server; on one stack a request is a thread of the program's own
		// scheduler, which serves where no thread can go on: the entry is the
		// scheduler's, nothing follows main, and the request's thread waits for nothing
		// -- the exchange outlives its handler, so what hands it over is no resumable
		// function.
		String server = """
				import com.sun.net.httpserver.HttpServer;
				import java.net.InetSocketAddress;
				class L9 {
				    static int hits;
				    static synchronized int hit() { return ++hits; }
				    public static void main(String[] args) throws Exception {
				        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);
				        server.createContext("/", exchange -> exchange.sendResponseHeaders(200 + hit(), -1));
				        server.start();
				    }
				}
				""";
		assertThat(lower(server, "L9.java"))
			.anyMatch(form -> form.contains("(HANDLER-CASE (RONTOLISP::%HTTP-SERVE-BEGIN (LAMBDA (")
					&& form.contains("(RONTOLISP::%JAVA-HTTP-REQUEST (LAMBDA (")
					&& form.contains(") (|rontolisp.internal.HttpServing.answer(Object,Object,Object)| "))
			.anyMatch(form -> form.contains("(|L9.main(String[])| NIL) (|rontolisp.internal.HttpServing.serve()|)"))
			.anyMatch(form -> form
				.startsWith("(DEFUN |L9.hit()| NIL (LET ((|%t0| (RONTOLISP::%JAVA-MONITOR-ENTER '|j%L9|)))"));
		assertThat(Java.read(server, "L9.java", JavaFiles.NONE, null, true).stream().map(LispVal::print).toList())
			.anyMatch(form -> form.contains("(RONTOLISP::%HTTP-SERVE-BEGIN "))
			.anyMatch(form -> form.startsWith("(RONTOLISP::%JAVA-THREAD-MAIN (LAMBDA NIL ")
					&& form.contains("(|L9.main(String[])| NIL))"))
			.anyMatch(
					form -> form.startsWith("(DEFUN |rontolisp.internal.HttpServing.Server.dispatch(Object,Object)| "))
			// no request waits in a region, and what asks who holds a monitor asks in one
			.anyMatch(form -> form.startsWith("(DEFUN |L9.hit()| NIL (SETQ "))
			.noneMatch(form -> form.contains("%JAVA-MONITOR-ENTER") || form.contains("%JAVA-MONITOR-HELD"))
			.noneMatch(form -> form.contains("HttpServing.serve()"));
		// On --native a program that starts a server reads java.lisp with the served
		// feature: a socket wait's look takes a request and its end hands back to the
		// server poller. A program without a server keeps the plain socket wait.
		am.ik.rontolisp.reader.Features nativeFeatures = am.ik.rontolisp.reader.Features.WASM
			.with(List.of(am.ik.rontolisp.reader.Features.NATIVE));
		String serverPoll = "(IF RONTOLISP::%JAVA-TAKING #'RONTOLISP::%JAVA-SERVER-POLL RONTOLISP::%JAVA-REPLYING)";
		assertThat(JavaLibrary.process(Java.read(server, "L9.java", JavaFiles.NONE, null, true), nativeFeatures)
			.stream()
			.map(LispVal::print))
			.anyMatch(form -> form.startsWith("(RONTOLISP:ASYNC-DEFUN RONTOLISP::%JAVA-SOCKET-READY ")
					&& form.contains(serverPoll))
			.anyMatch(form -> form.startsWith("(DEFUN RONTOLISP::%JAVA-SOCKET-POLL ") && form.contains(serverPoll)
					&& form.contains("(TOOK (IF (AND (EQL MILLIS 0) (NULL SERVER) RONTOLISP::%JAVA-TAKING)"));
		// Naming the server's file is not serving: the fields Headers.of makes are a
		// class of it, and a program making them and no server holds no monitor, waits
		// for no server at its end and, on one stack, has no scheduler.
		String fields = """
				import com.sun.net.httpserver.Headers;
				class L9 {
				    static int hits;
				    static synchronized int hit() { return ++hits; }
				    public static void main(String[] args) {
				        System.out.println(Headers.of("Allow", "GET") + " " + hit());
				    }
				}
				""";
		assertThat(lower(fields, "L9.java")).anyMatch(form -> form.startsWith("(DEFUN |L9.hit()| NIL (SETQ "))
			.noneMatch(form -> form.contains("HttpServing.serve()") || form.contains("%HTTP-SERVE"));
		assertThat(Java.read(fields, "L9.java", JavaFiles.NONE, null, true).stream().map(LispVal::print).toList())
			.noneMatch(form -> form.contains("%JAVA-THREAD-MAIN") || form.contains("%JAVA-MONITOR-ENTER"));
		assertThat(JavaLibrary.process(Java.read(fields, "L9.java", JavaFiles.NONE, null, true), nativeFeatures)
			.stream()
			.map(LispVal::print))
			.anyMatch(form -> form.startsWith("(RONTOLISP:ASYNC-DEFUN RONTOLISP::%JAVA-SOCKET-READY ")
					&& !form.contains("%JAVA-TAKING"))
			.anyMatch(
					form -> form.startsWith("(DEFUN RONTOLISP::%JAVA-SOCKET-POLL ") && !form.contains("%JAVA-TAKING"));
		// A reactor, which a host calls, has no process to end: the exit a Java program
		// ends through -- what main left uncaught, System.exit -- is there the trap
		// that ends the instance, and a program that is none is refused its quit.
		List<LispVal> served = JavaLibrary.process(Java.read(server, "L9.java", JavaFiles.NONE, null, true),
				Features.WASM_REACTOR);
		assertThat(ExitLibrary.process(served, WitExportDirective.Backend.WASM_GC, Features.WASM_REACTOR)
			.stream()
			.map(LispVal::print))
			.contains("(DEFUN %HOST-EXIT (%HE-CODE) (DECLARE (IGNORE %HE-CODE)) (RONTOLISP::%TRAP))");
		assertThatThrownBy(() -> ExitLibrary.process(
				List.of(new LispCons(new LispSymbol("%HOST-EXIT"), am.ik.rontolisp.LispNil.INSTANCE)),
				WitExportDirective.Backend.WASM_GC, Features.WASM_REACTOR))
			.hasMessageContaining("Return from the export instead");
		assertThat(forms).noneMatch(
				form -> form.contains("RONTOLISP:FETCH") || form.contains("%URI-") || form.contains("%HTTP-SERVE"));
		// A collection's stream() is a member like any other: the program above, which
		// calls none, holds no class of the streams. A stream's stage is a function the
		// stage after it calls for the next element -- a funcall, no choice among
		// classes -- and a call of a stream's member is direct, one class being behind
		// each kind of stream; a collection tells how many elements it holds through a
		// function count() asks.
		assertThat(forms).noneMatch(form -> form.contains("java.util.stream.") || form.contains("Flow"));
		assertThat(lower("""
				import java.util.*;
				class L12 {
				    public static void main(String[] args) {
				        List<String> words = new ArrayList<>();
				        System.out.println(words.stream().filter(w -> w.isEmpty()).count());
				    }
				}
				""", "L12.java"))
			.contains("(DEFUN |java.util.Collection.stream()| (|this|) (|rontolisp.internal.ObjectFlow.over(Iterable,"
					+ "rontolisp.internal.Flow.Count)| |this| (LAMBDA NIL (|java.util.ArrayList.size()| |this|))))")
			.anyMatch(form -> form.startsWith("(DEFUN |L12.main(String[])| ")
					&& form.contains("(|rontolisp.internal.ObjectFlow.count()| (|rontolisp.internal.ObjectFlow."
							+ "filter(java.util.function.Predicate)| (|java.util.Collection.stream()| |words|) "))
			.anyMatch(form -> form
				.startsWith("(DEFUN |rontolisp.internal.ObjectFlow.filter(java.util.function.Predicate)| ")
					&& form.contains("(LAMBDA NIL ") && form.contains("(FUNCALL (OR |pull| (RONTOLISP::%JAVA-NPE)))"))
			.noneMatch(form -> form.contains("Pull.next()") || form.contains("IntFlow"));
		// Number's values are Lisp values, so a member called through it is the run
		// time's form -- until a class of Java source stands under Number (an atomic, a
		// program's own): then a function chooses the body by the receiver's class,
		// its last arm that form, a member Number has a body for narrows what that
		// function answers, instanceof asks the classes' predicates too and Object's
		// methods go through the program's.
		String numbers = """
				class L10 {
				    static class Half %s {
				        public int intValue() { return 1; }
				        public long longValue() { return 1; }
				        public float floatValue() { return 0.5f; }
				        public double doubleValue() { return 0.5; }
				        public short shortValue() { return 7; }
				    }
				    static String show(Object o) { return o instanceof Number n ? n.intValue() + " " + n.shortValue() + n : ""; }
				    public static void main(String[] args) { System.out.println(show(%s)); }
				}
				""";
		assertThat(lower(numbers.formatted("", "1"), "L10.java")).anyMatch(form -> form
			.startsWith("(DEFUN |L10.show(Object)| (|o|) (LET ((|n| NIL)) (IF "
					+ "(RONTOLISP::%JAVA-NUMBER-P |o|) (PROGN (SETQ |n| |o|) ")
				&& form.contains("(%DECIMAL-PIECE (RONTOLISP::%JAVA-NUMBER-INT (OR |n| (RONTOLISP::%JAVA-NPE))))")
				&& form.contains("(RONTOLISP::%JAVA-TO-STRING |n|)"))
			.noneMatch(form -> form.contains("|Number"));
		assertThat(lower(numbers.formatted("extends Number", "new Half()"), "L10.java")).contains(
				"(DEFUN |L10.show(Object)| (|o|) (LET ((|n| NIL)) (IF (|Number%is| |o|) (PROGN (SETQ |n| |o|) "
						+ "(%STRING-CONCAT (%STRING-CONCAT (%STRING-CONCAT (%DECIMAL-PIECE (|Number.intValue()%v| "
						+ "(OR |n| (RONTOLISP::%JAVA-NPE)))) \" \") (%DECIMAL-PIECE (|Number.shortValue()%v| (OR |n| "
						+ "(RONTOLISP::%JAVA-NPE))))) (|%string| |n|))) \"\")))",
				"(DEFUN |Number.intValue()%v| (|%o|) (COND ((|L10.Half?| |%o|) (|L10.Half.intValue()| |%o|)) "
						+ "(T (RONTOLISP::%JAVA-NUMBER-INT |%o|))))",
				"(DEFUN |Number.shortValue()%v| (|%o|) (COND ((|L10.Half?| |%o|) (|L10.Half.shortValue()| |%o|)) "
						+ "(T (%MASK-SIGNED-FIELD 16 (|Number.intValue()%v| |%o|)))))",
				"(DEFUN |Number%is| (|%o|) (OR (|L10.Half?| |%o|) (RONTOLISP::%JAVA-NUMBER-P |%o|)))");
		// The text of an object whose static type tells its classes is what those answer,
		// a function of the type over them, in a program that holds the text of any
		// object nowhere; one that does calls the function of every value, the shorter
		// call.
		String told = """
				class L10 {
				    sealed interface Shape permits Dot, Line { }
				    record Dot(int x) implements Shape { }
				    record Line(Dot from, Dot to) implements Shape { }
				    static String show(Shape shape) { return "shape " + shape; }
				    public static void main(String[] args) { System.out.println(show(new Line(new Dot(1), null)));%s }
				}
				""";
		assertThat(lower(told.formatted(""), "L10.java")).contains(
				"(DEFUN |L10.show(L10.Shape)| (|shape|) (%STRING-CONCAT \"shape \" (|L10.Shape.toString()%s| |shape|)))",
				"(DEFUN |L10.Shape.toString()%v| (|%o|) (COND ((|L10.Dot?| |%o|) (|L10.Dot.toString()| |%o|)) "
						+ "(T (|L10.Line.toString()| |%o|))))",
				"(DEFUN |L10.Shape.toString()%s| (|%o|) (COND ((NULL |%o|) \"null\") "
						+ "(T (|L10.Shape.toString()%v| |%o|))))",
				"(DEFUN |L10.Dot.toString()%s| (|%o|) (COND ((NULL |%o|) \"null\") (T (|L10.Dot.toString()| |%o|))))")
			.noneMatch(form -> form.contains("|%string|") || form.contains("%JAVA-TO-STRING"));
		assertThat(lower(told.formatted(" System.out.println((Object) args.length);"), "L10.java"))
			.contains("(DEFUN |L10.show(L10.Shape)| (|shape|) (%STRING-CONCAT \"shape \" (|%string| |shape|)))")
			.noneMatch(form -> form.contains("toString()%s|"));
		// A CharSequence or an Appendable is a String or a StringBuilder too, which tell
		// themselves from every instance; so are the elements of a join.
		String sequences = """
				class L10 {
				    static String show(CharSequence text, Appendable to) {
				        return text + "|" + to + String.join("-", text, "b") + String.join("+", "c", "d");
				    }
				    public static void main(String[] args) { System.out.println(show("a", new StringBuilder()));%s }
				}
				""";
		assertThat(lower(sequences.formatted(""), "L10.java")).contains(
				"(DEFUN |CharSequence.toString()%s| (|%o|) (COND ((NULL |%o|) \"null\") (T (RONTOLISP::%JAVA-SEQUENCE-STRING |%o|))))")
			.anyMatch(form -> form.startsWith("(DEFUN |L10.show(CharSequence,Appendable)| ")
					&& form.contains("(|Appendable.toString()%s| |to|)")
					&& form.contains("#'|CharSequence.toString()%s|)")
					&& form.contains("#'RONTOLISP::%JAVA-STRING-TEXT)"))
			.noneMatch(form -> form.contains("|%string|") || form.contains("%JAVA-TO-STRING"));
		assertThat(lower(sequences.formatted(" System.out.println((Object) args.length);"), "L10.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |L10.show(CharSequence,Appendable)| ")
					&& form.contains("(|%string| |to|)") && form.contains("#'|%string|)"))
			.noneMatch(form -> form.contains("toString()%s|") || form.contains("%JAVA-STRING-TEXT"));
		// an array is a Serializable and a Cloneable, whose text no class tells
		for (String type : List.of("java.io.Serializable", "Cloneable")) {
			assertThat(lower(sequences.formatted(" " + type + " any = new int[0]; System.out.println(\"\" + any);"),
					"L10.java"))
				.as(type)
				.anyMatch(form -> form.contains("(|%string| |any|)"));
		}
		// The hash code of an object whose static type tells its classes is what those
		// answer, and Objects.hashCode and Objects.hash by the static types of their
		// arguments -- 0 for a null, a primitive's own, a text's characters, the
		// hashCode() bodies of the classes under the type, whose last arm is Object's own
		// and raises on a null --, in a program that holds the hash code of any object
		// nowhere; one that does calls the library's methods and holds %hash.
		String hashed = """
				import java.util.Objects;
				class L13 {
				    interface Shape { }
				    record Dot(int x) implements Shape { }
				    record Line(Dot from, Dot to) implements Shape { }
				    enum Color { RED, BLUE }
				    static class Plain { }
				    static int via(Shape shape) { return shape.hashCode(); }
				    static int plain(Plain p) { return p.hashCode(); }
				    public static void main(String[] args) {
				        Dot dot = new Dot(1);
				        Plain p = new Plain();
				        System.out.println(dot.hashCode() + " " + via(dot) + " " + Objects.hashCode(dot) + " " + Objects.hash(1, "s") + " " + Color.RED.hashCode() + " " + plain(p));%s }
				}
				""";
		assertThat(lower(hashed.formatted(""), "L13.java"))
			.contains("(DEFUN |L13.Shape.hashCode()%v| (|%o|) (COND ((|L13.Dot?| |%o|) (|L13.Dot.hashCode()| |%o|)) "
					+ "(T (|L13.Line.hashCode()| |%o|))))")
			.anyMatch(form -> form.startsWith("(DEFUN |L13.plain(L13.Plain)| ")
					&& form.contains("RONTOLISP::%JAVA-IDENTITY-HASH") && form.contains("RONTOLISP::%JAVA-NPE"))
			.anyMatch(form -> form.startsWith("(DEFUN |L13.via(L13.Shape)| ")
					&& form.contains("(|L13.Shape.hashCode()%v|"))
			.anyMatch(form -> form.startsWith("(DEFUN |L13.main(String[])| ")
					&& form.contains("(|L13.Dot.hashCode()| |dot|)") && form.contains("(%DECIMAL-PIECE 1107)")
					&& form.contains("RONTOLISP::%JAVA-IDENTITY-HASH"))
			.noneMatch(form -> form.contains("|%hash|") || form.contains("%JAVA-HASH-CODE"));
		assertThat(lower(hashed.formatted(" System.out.println(((Object) dot).hashCode());"), "L13.java"))
			.anyMatch(form -> form.startsWith("(DEFUN |L13.main(String[])| ") && form.contains("(|%hash| |dot|)")
					&& form.contains("(|java.util.Objects.hashCode(Object)| |dot|)")
					&& form.contains("(|java.util.Objects.hash(Object[])| (VECTOR 1 \"s\"))"))
			.anyMatch(form -> form.startsWith("(DEFUN |%hash| "));
		// newUpdater of a field updater is lowered where it is called, of a class
		// literal and a constant name: the updater made holds the field's name -- its
		// accessor's symbol -- and the program's function swaps the field of a name
		// under the lock of
		// every volatile access; a field a JDK refuses when the call runs is its
		// exception thrown there.
		assertThat(
				lower("""
						import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
						class L11 {
						    volatile int hits;
						    static final AtomicIntegerFieldUpdater<L11> HITS = AtomicIntegerFieldUpdater.newUpdater(L11.class, "hits");
						    public static void main(String[] args) {
						        Thread.yield();
						        System.out.println(HITS.compareAndSet(new L11(), 0, 1));
						        AtomicIntegerFieldUpdater.newUpdater(L11.class, "none");
						    }
						}
						""",
						"L11.java"))
			.contains(
					"(DEFUN |%field-swap| (|%n| |%o| |%a0| |%a1|) (CASE |%n| (|L11.hits| (IF (|j%L11?| |%o|) (RONTOLISP:WITH-MUTEX "
							+ "((RONTOLISP::%JAVA-VOLATILE)) (IF (EQL (|L11.hits| |%o|) |%a0|) (PROGN (SETF (|L11.hits| |%o|) "
							+ "|%a1|) T) NIL)) (RONTOLISP::%JAVA-THROW (|ClassCastException.new()|) "
							+ "#'|Throwable.toString()|)))))")
			.anyMatch(form -> form.contains(
					"(SETQ |j%L11.HITS| (|java.util.concurrent.atomic.AtomicIntegerFieldUpdater.of(Object)| '|L11.hits|))"))
			.anyMatch(form -> form.startsWith("(DEFUN |L11.main(String[])| ")
					&& form.endsWith("(|java.util.concurrent.atomic.Fields.missing(String)| \"none\")))"));
		// A class read as a value is one object a type, made before anything of the
		// program runs with what the program asks of one -- here its names and the
		// class above it, and no test of an instance --; getClass() as a value is the
		// function choosing the object by what the value is; two classes compared, and
		// a class asked its name, are their names and make no object.
		List<String> classes = lower("""
				class Kept { }
				class L12 {
				    static String above(Class<?> type) { return type.getSuperclass().getName(); }
				    public static void main(String[] args) {
				        Kept kept = new Kept();
				        Class<?> held = kept.getClass();
				        System.out.println(above(held) + (held == Kept.class) + (kept.getClass() == Kept.class));
				    }
				}
				""", "L12.java");
		String made = "(|Class.new(String,String,String,int,Class,Class[],Class,Object,Object)| ";
		assertThat(classes).contains("(DEFVAR |Kept%class| NIL)",
				"(DEFUN |Kept%class-of| (|%o|) (COND ((|Kept?| |%o|) |Kept%class|) (T (RONTOLISP::%JAVA-NO-CLASS |%o|))))",
				"(DEFUN |L12.main(String[])| (|args|) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY T (*))) |args|)) "
						+ "(LET ((|kept| (|Kept.new()|))) (LET ((|held| (|Kept%class-of| "
						+ "|kept|))) (WRITE-LINE (%STRING-CONCAT (%STRING-CONCAT (|L12.above(Class)| |held|) "
						+ "(IF (EQ |held| |Kept%class|) \"true\" \"false\")) (IF (EQUAL (|%class-name| |kept|) \"Kept\") "
						+ "\"true\" \"false\"))))))")
			.containsSubsequence(
					"(SETQ |Object%class| " + made + "\"java.lang.Object\" \"Object\" NIL 0 NIL NIL NIL NIL NIL))",
					"(SETQ |Kept%class| " + made + "\"Kept\" \"Kept\" NIL 0 |Object%class| NIL NIL NIL NIL))",
					"(%REPORTING-UNCAUGHT #'RONTOLISP::%JAVA-UNCAUGHT-LINE (%HOST-EXIT 1) (|L12.main(String[])| "
							+ "NIL))");
		assertThat(lower("""
				class L13 {
				    public static void main(String[] args) {
				        Object o = "text";
				        System.out.println(o.getClass().getName() + (o.getClass() == String.class));
				    }
				}
				""", "L13.java")).noneMatch(form -> form.contains("%class|") || form.contains("|Class."));
		// the class of an array read as a value is its type's object where no class is
		// under the element's, else the one of the class recorded: an arm for each type
		// recorded that a value of a type asked can be of (no String[])
		assertThat(lower("""
				class L13 {
				    public static void main(String[] args) {
				        CharSequence[] texts = args;
				        Number[] numbers = new Integer[1];
				        System.out.println(args.getClass() + " " + numbers.getClass());
				    }
				}
				""", "L13.java"))
			.contains("(DEFUN |%array-class| (|%o| |%f|) (LET ((|%n| (RONTOLISP::%JAVA-ARRAY-CLASS-NAME |%o| |%f| T))) "
					+ "(COND ((EQUAL |%n| \"[Ljava.lang.Number;\") |[Ljava.lang.Number;%class|) "
					+ "((EQUAL |%n| \"[Ljava.lang.Integer;\") |[Ljava.lang.Integer;%class|) "
					+ "(T (RONTOLISP::%JAVA-NO-CLASS |%o|)))))")
			.anyMatch(form -> form.startsWith("(DEFUN |L13.main(String[])| ")
					&& form.contains("(IF |args| |[Ljava.lang.String;%class| (RONTOLISP::%JAVA-NPE))"));
		// getClass() read as an Object makes the object of every class an object can be
		// of: its name and simple name asked are that object's, through the arms the
		// three share
		assertThat(lower("""
				class Shown { }
				class L13 {
				    public static void main(String[] args) {
				        Object any = new Shown();
				        System.out.println(any.getClass() + any.getClass().getName() + any.getClass().getSimpleName());
				    }
				}
				""", "L13.java"))
			.contains(
					"(DEFUN |Object%class-of%instance| (|%o|) (COND ((|Shown?| |%o|) |Shown%class|) "
							+ "((|j%L13?| |%o|) |L13%class|) ((|Class?| |%o|) |Class%class|)))",
					"(DEFUN |%class-name| (|%o|) (LET ((|%c| (|Object%class-of%instance| |%o|))) "
							+ "(IF |%c| (|Class.name| |%c|) (RONTOLISP::%JAVA-CLASS-NAME |%o| T))))",
					"(DEFUN |%simple-name| (|%o|) (LET ((|%c| (|Object%class-of%instance| |%o|))) "
							+ "(IF |%c| (|Class.simpleName| |%c|) (RONTOLISP::%JAVA-CLASS-NAME |%o| NIL))))")
			.anyMatch(form -> form
				.startsWith("(DEFUN |Object%class-of| (|%o|) (COND ((|Object%class-of%instance| " + "|%o|)) "));
		// A class of the JDK whose object the program holds answers a lookup by a name
		// computed where it runs from its line of a text of the JDK's table, found by the
		// place of its class object, each member's flags its modifiers and a letter of
		// why
		// it may not be called: one a call of the program's reaches is called through the
		// number of its use (length), one it calls nowhere is refused where it runs
		// (isBlank: a), as is one the library lacks: a member added to the library moves
		// nothing of a program that does not call it; the type a member answers is a
		// class object, whose own members are not answered. Reflection's own classes
		// answer none of theirs to a call whose class object does not tell them.
		List<String> reflecting = lower("""
				class L14 {
				    public static void main(String[] args) throws Exception {
				        String name = args.length > 0 ? args[0] : "length";
				        Class<?> own = Class.class;
				        System.out.println("text".length() + " " + String.class.getDeclaredMethod(name).getReturnType()
				                + own.getDeclaredMethod(name));
				    }
				}
				""", "L14.java");
		assertThat(reflecting).contains("(DEFUN |%class-method| (|%o| |%n|) "
				+ "(|java.lang.reflect.Method.jdkNamed(Class,String,String,Object[])| |%o| |%n| |%jdk-named-methods| "
				+ "|%jdk-types|))");
		String text = reflecting.stream()
			.filter(form -> form.startsWith("(SETQ |%jdk-named-methods| \""))
			.findFirst()
			.orElseThrow(() -> new AssertionError(forms.stream()
				.map(f -> f.substring(0, Math.min(60, f.length())))
				.filter(f -> f.contains("DEFUN"))
				.limit(15)
				.toList()
				.toString()));
		String types = reflecting.stream()
			.filter(form -> form.startsWith("(SETQ |%jdk-types| (VECTOR "))
			.findFirst()
			.orElseThrow(() -> new AssertionError(forms.stream()
				.map(f -> f.substring(0, Math.min(60, f.length())))
				.filter(f -> f.contains("DEFUN"))
				.limit(15)
				.toList()
				.toString()));
		List<String> placed = List.of(types.substring(types.indexOf("(VECTOR ") + 8, types.indexOf(")")).split(" "));
		String line = text.split("\n")[placed.indexOf("|String%class|")];
		assertThat(line).startsWith("+0|chars 1a 0 1;")
			.contains(";describeConstable 1a ", ";isBlank 1a ", ";length 1u1 ")
			.doesNotContain("\n");
		assertThat(placed).doesNotContain("|Class%class|").contains("|java.util.stream.Stream%class|");
		List<String> lines = List.of(text.split("\n", -1));
		int stream = placed.indexOf("|java.util.stream.Stream%class|");
		assertThat(stream >= lines.size() || lines.get(stream).isEmpty()).isTrue();
		assertThat(reflecting).contains(
				"(DEFUN |%jdk-methods| (|%k| |%v| |%a|) (DECLARE (OPTIMIZE (SPEED 0)) (TYPE (SIGNED-BYTE 31) |%k|)) "
						+ "(COND ((EQL |%k| 0) (IF (= (LENGTH |%v|) 0) T :FALSE)) ((EQL |%k| 1) (LENGTH |%v|))))",
				"(DEFUN |%jdk-tests| (|%k| |%v|) (DECLARE (OPTIMIZE (SPEED 0)) (TYPE (SIGNED-BYTE 31) |%k|)) "
						+ "(COND ((EQL |%k| 0) (SIMPLE-STRING-P |%v|))))")
			.noneMatch(form -> form.startsWith("(SETQ |%jdk-named-fields| "));
		// What reflection answers in full is made of what the program can ask alone: a
		// constructor looked up by its types makes the tables of constructors, not of the
		// methods and the fields; a method a name alone finds (of no parameter) answers
		// its generic types, not one of parameters (Optional.map's Function) nor the
		// class's own, which nothing asks (StringBuilder's interfaces). A class of the
		// JDK answers them from its line of a text, where a class is the place of its
		// object among those the texts name: no arm a class
		String asking = """
				import java.util.Optional;

				class L15 {
				    static class Absent extends Exception { Absent(String what) { super(what); } }
				    static class Found { Found(String what) { System.out.println(what); } }
				    public static void main(String[] args) throws Exception {
				        new Found(args[0]);
				        if (args.length > 1) throw new Absent(args[1]);
				        System.out.println(StringBuilder.class.getConstructor(CharSequence.class) + " "
				                + Optional.class.getMethod(args[0]).toGenericString());
				    }
				}
				""";
		List<String> partly = lower(asking, "L15.java");
		// What runs once a class -- the library says which, @Cold -- and what makes an
		// exception, the program's own too, is written for its bytes at every level, and
		// says so but where the level writes every function so
		JavaBoundary sized = (JavaBoundary) Proxy.newProxyInstance(JavaBoundary.class.getClassLoader(),
				new Class<?>[] { JavaBoundary.class },
				(proxy, asked, arguments) -> asked.getName().equals("prefersSizeOverSpeed")
						|| (boolean) asked.invoke(JavaBoundary.NONE, arguments));
		List<String> small = Java.read(asking, "L15.java", JavaFiles.NONE, null, false, sized)
			.stream()
			.map(LispVal::print)
			.toList();
		for (String cold : List.of("|Class.getConstructor(Class[])| (|this| |parameterTypes|) ",
				"|L15.Absent.<init>(String)| (|this| |what|) ", "|L15.Absent.new(String)| (|what|) ")) {
			assertThat(partly).anyMatch(form -> form.startsWith("(DEFUN " + cold + COLD));
			assertThat(small).anyMatch(form -> form.startsWith("(DEFUN " + cold + "("))
				.noneMatch(form -> form.startsWith("(DEFUN " + cold + COLD));
		}
		assertThat(partly).anyMatch(form -> form.startsWith("(DEFUN |L15.Found.<init>(String)| (|this| |what|) ("))
			.noneMatch(form -> form.startsWith("(DEFUN |L15.Found.") && form.contains(COLD))
			.noneMatch(form -> form.contains("rontolisp.internal.Cold"));
		assertThat(partly.stream().filter(form -> form.startsWith("(DEFUN |%class-members%placed| ")).findFirst())
			.hasValueSatisfying(members -> assertThat(members).contains("|java.lang.reflect.Constructor.found(")
				.doesNotContain("|java.lang.reflect.Method.jdkAll(", "|java.lang.reflect.Field.jdkAll("));
		String generics = partly.stream()
			.filter(form -> form.startsWith("(SETQ |%jdk-generics| \""))
			.findFirst()
			.orElseThrow();
		String places = partly.stream()
			.filter(form -> form.startsWith("(SETQ |%jdk-types| (VECTOR "))
			.findFirst()
			.orElseThrow();
		List<String> placedOfPartly = List
			.of(places.substring(places.indexOf("(VECTOR ") + 8, places.indexOf(")")).split(" "));
		assertThat(jdkGenericLine(generics, placedOfPartly, "|java.util.Optional%class|"))
			.contains(" ()L" + placedOfPartly.indexOf("|java.util.stream.Stream%class|") + "<t0T;>;");
		assertThat(jdkGenericLine(generics, placedOfPartly, "|StringBuilder%class|")).isEqualTo("_");
		assertThat(placedOfPartly).doesNotContain("|java.util.function.Function%class|");
		assertThat(partly).noneMatch(form -> form.startsWith("(DEFUN |%class-generic%placed| "))
			.contains("(DEFUN |%class-generic| (|%o| |%m| |%w| |%d|) (COND (T "
					+ "(|java.lang.reflect.Types.jdk(Class,Object,int,Object,String,Class[])| |%o| |%m| |%w| |%d| "
					+ "|%jdk-generics| |%jdk-types|))))");
		// The public methods a class has (getMethods()) are picked from the lists its
		// declaring classes answer by one text, runs of "list first last": no form a
		// method. Where the methods are answered in full, a class whose members are not
		// kept (a List.of(..)'s) lists none: no table of the names each class declares
		List<String> listed = lower("""
				import java.util.List;

				class L16 {
				    record Kept(String name) { }
				    public static void main(String[] args) {
				        System.out.println(Kept.class.getMethods().length + " "
				                + List.of(1).getClass().getDeclaredMethods().length);
				    }
				}
				""", "L16.java");
		assertThat(listed).noneMatch(form -> form.startsWith("(DEFUN |%declared-methods"));
		assertThat(listed.stream().filter(form -> form.startsWith("(DEFUN |%class-members%placed| ")).findFirst())
			.hasValueSatisfying(members -> assertThat(members).contains("(3 (RONTOLISP::%JAVA-GATHERED (VECTOR "
					+ "(|Class.declaredListed(Class)| |L16.Kept%class|) (|Class.declaredListed(Class)| |Object%class|)) "
					+ "\"0 0 3 1 3 3 1 5 6 1 8 10\" " + "NIL))")
				.doesNotContain("(AREF "));
		// The texts of the members may name no type (Object's fields, which getFields()
		// reads): none are bound then. One of reflection's own classes answers its
		// members
		// to a call whose class object tells it; where it does not, a method one of them
		// declares for another class is refused by its name (Module's, under
		// AnnotatedElement)
		assertThat(lower("""
				class L18 {
				    public static void main(String[] args) {
				        System.out.println(L18.class.getFields().length);
				    }
				}
				""", "L18.java")).contains("(DEFVAR |%jdk-types| NIL)");
		assertThat(lower("""
				class L19 {
				    public static void main(String[] args) throws Exception {
				        System.out.println(Class.class.getDeclaredMethod(args[0]));
				    }
				}
				""", "L19.java"))
			.anyMatch(form -> form.startsWith("(SETQ |%jdk-named-methods| \"") && form.contains(";isRecord 1a "));
		assertThat(lower("""
				class L20 {
				    public static void main(String[] args) {
				        Object module = L20.class.getModule();
				        System.out.println(module.getClass().getMethods().length);
				    }
				}
				""", "L20.java").stream()
			.filter(form -> form.startsWith("(DEFUN |%class-members%placed| "))
			.findFirst()).hasValueSatisfying(
					members -> assertThat(members).contains("(3 (VECTOR \"java.lang.reflect.AnnotatedElement\"))"));
		// Where 64 classes of the JDK or more answer their members, each one's arm is its
		// line of one text, by the place of its object, read by one arm for all of them,
		// its constructors too where 64 such classes or more have any (one the program
		// holds made by a number of %jdk-methods). The arms of one body, each array
		// type's (Object's public methods), are one arm testing their kinds
		StringBuilder many = new StringBuilder(
				"class L17 {\n    public static void main(String[] args) throws Exception {\n"
						+ "        Class<?>[] all = { ");
		for (String name : List.of("String", "Integer", "Long", "Double", "Float", "Short", "Byte", "Boolean",
				"Character", "Object", "StringBuilder", "StringBuffer", "Math", "Number", "Thread", "Runnable",
				"Iterable", "Comparable", "CharSequence", "Enum", "Record", "Throwable", "Exception",
				"RuntimeException", "Error", "IllegalArgumentException", "IllegalStateException",
				"NullPointerException", "ArithmeticException", "ClassCastException", "IndexOutOfBoundsException",
				"UnsupportedOperationException", "ArrayIndexOutOfBoundsException", "StringIndexOutOfBoundsException",
				"NumberFormatException", "InterruptedException", "CloneNotSupportedException",
				"ReflectiveOperationException", "ClassNotFoundException", "NoSuchMethodException",
				"NoSuchFieldException", "IllegalAccessException", "InstantiationException", "SecurityException",
				"StackTraceElement", "ThreadLocal", "Appendable", "AutoCloseable", "Cloneable", "Readable", "Void",
				"AssertionError", "OutOfMemoryError", "StackOverflowError", "LinkageError", "VirtualMachineError",
				"java.util.ArrayList", "java.util.HashMap", "java.util.List", "java.util.Map", "java.util.Set",
				"java.util.HashSet", "java.util.Collection", "java.util.Iterator", "java.util.Arrays",
				"java.util.Collections", "java.util.Comparator", "java.util.ArrayDeque", "java.util.Deque",
				"java.util.BitSet", "java.util.LinkedList", "java.util.TreeMap", "java.util.TreeSet",
				"java.util.LinkedHashMap", "java.util.LinkedHashSet", "java.util.IdentityHashMap",
				"java.util.StringJoiner", "java.util.NoSuchElementException",
				"java.util.ConcurrentModificationException", "java.util.PriorityQueue", "java.io.IOException",
				"java.io.UncheckedIOException")) {
			many.append(name).append(".class, ").append(name).append("[].class, ");
		}
		// ... and so is the arm of a library's class an entry of reachability metadata
		// names, none of whose methods and fields runs, where 16 such classes or more are
		// lines: where it stands (~, the length of the head of its name that is its
		// top-level class where that is not itself) and its visibility (empty public, 0
		// not) in the place of the module and the flags, its members' absence left out;
		// its constructor of no parameter made through a number of %jdk-methods. The
		// JDK's lines and its are read by readers of either. A lookup by a name finds its
		// member in the list its line makes by the last arm, which asks %class-members
		// whether the line is such a class's, where an arm tested the kind of each. A
		// member an entry names runs: where 16 classes or more have one, its entry has
		// the number of its use among its class's, and %class-uses answers of the class
		// and the number a closure of the class's uses, one lambda a class; the readers
		// are then those reading a use
		Map<String, String> shelves = new java.util.HashMap<>(Map.of("lib/Shelf.java", """
				package lib;
				public class Shelf {
				    public static final String KIND = "shelf";
				    public Shelf() { }
				    public String name() { return KIND; }
				    protected static int sum(int... counts) throws java.io.IOException { return counts.length; }
				    public static Class<?> slot() { return Slot.class; }
				    static final class Slot { private Slot() { } }
				}
				"""));
		StringBuilder entries = new StringBuilder("{ \"type\": \"lib.Shelf\" }, { \"type\": \"lib.Shelf$Slot\" }");
		many.append("lib.Shelf.class, lib.Shelf.slot(), ");
		for (int box = 0; box < 30; box++) {
			shelves.put("lib/Box" + box + ".java", "package lib; public class Box" + box
					+ " { public static int lids; int depth; " + "public int size() { return " + box + "; } }");
			entries.append(", { \"type\": \"lib.Box")
				.append(box)
				.append(box > 15 ? "\" }" : "\", \"methods\": [ { \"name\": \"size\", \"parameterTypes\": [] } ], "
						+ "\"fields\": [ { \"name\": \"lids\" } ] }");
			many.append("lib.Box").append(box).append(".class, ");
		}
		shelves.put("META-INF/native-image/lib/lib/reachability-metadata.json",
				"{ \"reflection\": [ " + entries + " ] }");
		many.append(
				"};\n        for (Class<?> type : all) {\n            System.out.println(type.getMethods().length + "
						+ "\" \" + type.getDeclaredFields().length + \" \" + type.getConstructors().length + \" \"\n"
						+ "                    + type.getDeclaredMethod(args[0]) + type.getDeclaredField(args[1]));\n"
						+ "        }\n    }\n}\n");
		JavaFiles shelved = new JavaFiles() {
			@Override
			public JavaFiles.@Nullable Source find(String from, String path) {
				return null;
			}

			@Override
			public JavaFiles.@Nullable Source library(String path) {
				String text = shelves.get(path);
				return text == null ? null : new JavaFiles.Source("lib.jar!/" + path, text);
			}

			@Override
			public int libraryRoots() {
				return 1;
			}

			@Override
			public boolean libraryArchive(int root) {
				return true;
			}

			@Override
			public @Nullable List<String> libraryListing(int root, String path) {
				return switch (path) {
					case "META-INF/native-image/" -> List.of("lib/");
					case "META-INF/native-image/lib/" -> List.of("lib/");
					case "META-INF/native-image/lib/lib/" -> List.of("reachability-metadata.json");
					default -> null;
				};
			}

			@Override
			public byte @Nullable [] libraryResource(int root, String path) {
				String text = shelves.get(path);
				return text == null ? null : text.getBytes(StandardCharsets.UTF_8);
			}
		};
		List<String> lined = Java.read(many.toString(), "L17.java", shelved).stream().map(LispVal::print).toList();
		assertThat(lined)
			.anyMatch(form -> form
				.startsWith("(DEFUN |%class-members%placed| (|%o| |%k| |%kind|) " + COLD
						+ "(LET ((|%line| (RONTOLISP::%JAVA-TEXT-LINE \"")
					&& form.contains("|charAt 1") && form.contains("(|%class-members%placed%rest| |%o| |%k| |%kind|)")
					&& form.contains("(2 (|java.lang.reflect.Constructor.linedAll(Class,String,Object[],String,int)| "
							+ "|%o| (RONTOLISP::%JAVA-LINE-FIELD |%line| 8 \"\") ")
					&& form.matches("(?s).*~\\|\\|\\|name 1 -?\\d+ -;sum 140 -?\\d+ -?\\d+( \\d+)?;slot 9 -?\\d+ -"
							+ "\\|KIND 25 \\d+\\|.*\\|1u\\d+ -.*")
					&& form.matches("(?s).*~9\\|0\\|\\|\\|\\|.*\\|2u\\d+ -.*")
					&& form.contains("(0 (|java.lang.reflect.Method.ranAll(Class,String,Object[],String,int,int)| ")
					&& form.contains("(1 (|java.lang.reflect.Field.ranAll(Class,String,Object[],String,int,int)| ")
					&& form.matches("(?s).*~\\|\\|\\|size 1u0 -?\\d+ -\\|lids 9u1 \\d+;depth 0 \\d+\\|.*")
					&& form.matches("(?s).*~\\|\\|\\|size 1 -?\\d+ -\\|lids 9 \\d+;depth 0 \\d+\\|.*"))
			.anyMatch(form -> form.startsWith("(DEFUN |%class-members%placed%rest| ")
					&& !form.contains("|java.lang.reflect.Constructor.found(") && !form.contains("jdkAll(")
					&& !form.contains("|java.lang.reflect.Method.found(")
					&& !form.contains("|java.lang.reflect.Method.plain(")
					&& !form.contains("|java.lang.reflect.Field.found(")
					&& form.contains(" (LET ((|%arm| (RONTOLISP::%JAVA-TEXT-PLACED \"")
					&& !form.contains("(EQL |%kind| "));
		assertThat(lined)
			.anyMatch(form -> form
				.startsWith("(DEFUN |%class-uses%u1| (|%k|) (LAMBDA (|%v| |%a|) (IF |%a| (COND ((EQL |%k| 0) ")
					&& form.contains("(|lib.Box0.size()| |%v|)") && form.contains(" ((EQL |%k| 1) ")
					&& form.contains("|lib.Box0.lids|"))
			.anyMatch(form -> form.startsWith("(DEFUN |%class-uses%placed| (|%o| |%k| |%kind|) ")
					&& form.contains("(|%class-uses%u1| |%k|)"))
			.anyMatch(form -> form.startsWith("(DEFUN |%class-uses%u16| (|%k|) ")
					&& form.contains("(|lib.Box15.size()| |%v|)"))
			.noneMatch(form -> form.startsWith("(DEFUN |%class-uses%u17| ") || form.contains("|lib.Box16.size()|"));
		String own = "(EQL (CHAR-CODE (CHAR |%line| 0)) 126)";
		assertThat(lined)
			.anyMatch(form -> form.startsWith("(DEFUN |%class-members%placed| ") && form.contains("(4 " + own + ")"));
		// a method by its name of the list the class object keeps, a field of a new one
		for (String[] kind : new String[][] { { "method", "Method", "(|Class.declaredListed(Class)| |%o|)" },
				{ "field", "Field", "(|%class-members| |%o| 1)" } }) {
			String found = "(|java.lang.reflect." + kind[1] + ".named(String,Object[])| |%n| " + kind[2] + ")";
			assertThat(String.join("\n",
					lined.stream()
						.filter(form -> form.startsWith("(DEFUN |%class-" + kind[0] + "%")
								|| form.startsWith("(DEFUN |%class-" + kind[0] + "| "))
						.toList()))
				.contains("(IF (|%class-members| |%o| 4) " + found + " ")
				.containsOnlyOnce(found);
		}
	}

	/**
	 * What a JDK's {@code Formatter} refuses of a control before it formats anything: the
	 * refusal's class and words, or nothing where it reads the control whole (it then
	 * misses an argument, or writes).
	 */
	private static String formatterRefusal(String control) {
		try (java.util.Formatter formatter = new java.util.Formatter()) {
			formatter.format(control);
			return "";
		}
		catch (java.util.MissingFormatArgumentException ex) {
			return "";
		}
		catch (RuntimeException ex) {
			return ex.getClass().getName() + ": " + ex.getMessage();
		}
	}

	@Test
	void aConstantControlIsRefusedWhereAJdkRefusesIt() {
		// every conversion under every set of flags, written in their order and against
		// it, with and without an index, a width and a precision; then the text after a
		// % that is no specifier, and the numbers past an int
		List<String> controls = new ArrayList<>();
		String flags = "-#+ 0,(<";
		for (String conversion : List.of("b", "B", "h", "H", "s", "S", "c", "C", "d", "o", "x", "X", "e", "E", "f", "g",
				"G", "a", "A", "%", "n", "tH", "TH", "Th", "tq", "Tq", "Tc", "t", "q")) {
			for (int set = 0; set < 1 << flags.length(); set++) {
				StringBuilder given = new StringBuilder();
				for (int i = 0; i < flags.length(); i++) {
					if ((set >> i & 1) != 0) {
						given.append(flags.charAt(i));
					}
				}
				for (String index : List.of("", "1$", "0$")) {
					for (String width : List.of("", "5")) {
						for (String precision : List.of("", ".2")) {
							controls.add("%" + index + given + width + precision + conversion);
							controls.add("%" + index + given.reverse() + width + precision + conversion);
							given.reverse();
						}
					}
				}
			}
		}
		controls.addAll(List.of("%", "a%", "%.x", "%5.", "%5.s", "%-", "%1$", "%$s", "%-1$s", "%1$1$s", "%t%", "%t5",
				"%<<s", "%--s", "%-5-s", "%00s", "%01$s", "%99999999999s", "%.99999999999s", "%99999999999$s",
				"%2147483648$s", "%--99999999999s", "%99999999999q", "%.99999999999tq", "%99999999999.2d", "%\u00e9",
				"%s %q", "%q %.2d", "%d %.2d", "%#x %q", "%1$<-S", "%-<1$tH", "%#-1$5.2b", "%-.05s", "%-1$.007s"));
		List<String> differing = new ArrayList<>();
		for (String control : controls) {
			String expected = formatterRefusal(control);
			JavaFormatControls.Refusal refusal = JavaFormatControls.refusal(control);
			String actual = refusal == null ? "" : refusal.exception() + ": " + refusal.message();
			if (!expected.equals(actual) && differing.size() < 10) {
				differing.add(control + " -> " + actual + ", a JDK's " + expected);
			}
		}
		assertThat(differing).isEmpty();
	}

	@Test
	void theLibrarysSourceIsJavaAJdkCompiles() throws IOException {
		// The library is read by this front end only, which takes more than the language
		// does (an access across packages, a checked exception nothing declares): the
		// compiler of the JDK running the test compiles every file of it, as a patch of
		// its own java.base, with no error. A native member is Java too. The runner of
		// tests names JUnit Jupiter's classes, and what makes mocks Mockito's, which a
		// run of tests reads from the program's source path: here they are the jars of
		// this test's class path, which the patch reads and nothing else.
		List<String> jars = List.of("junit-jupiter-api-", "junit-jupiter-params-", "junit-platform-commons-",
				"apiguardian-api-", "mockito-core-");
		String libraries = java.util.Arrays
			.stream(System.getProperty("java.class.path").split(java.io.File.pathSeparator))
			.filter(entry -> jars.stream().anyMatch(Path.of(entry).getFileName().toString()::startsWith))
			.collect(java.util.stream.Collectors.joining(java.io.File.pathSeparator));
		Path library = Path.of("src/main/resources/am/ik/rontolisp/java/library");
		// SoftProxies stands for AssertJ's own class of that name and names the classes
		// of the program's own AssertJ (JavaSoftProxies writes its proxies with them),
		// which a run reads from the source path: javac alone cannot compile it.
		Path softProxies = library.resolve("org/assertj/core/api/SoftProxies.java");
		List<Path> sources;
		try (java.util.stream.Stream<Path> files = java.nio.file.Files.walk(library)) {
			sources = files.filter(file -> file.toString().endsWith(".java"))
				.filter(file -> !file.equals(softProxies))
				.sorted()
				.toList();
		}
		assertThat(sources).hasSizeGreaterThan(130)
			.allMatch(source -> JavaClasses
				.underLibraryRoot(library.relativize(source).toString().replace('\\', '/').replace('/', '.')));
		javax.tools.JavaCompiler compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
		javax.tools.DiagnosticCollector<javax.tools.JavaFileObject> reported = new javax.tools.DiagnosticCollector<>();
		Path classes = java.nio.file.Files.createTempDirectory("java-library");
		try (javax.tools.StandardJavaFileManager files = compiler.getStandardFileManager(reported, null,
				StandardCharsets.UTF_8)) {
			compiler.getTask(null, files, reported,
					// java.net.http and java.sql are packages of modules of their own:
					// with
					// the modules limited to java.base each is one of the patch, as every
					// other
					List.of("--limit-modules", "java.base", "--patch-module", "java.base=" + library, "--add-reads",
							"java.base=ALL-UNNAMED", "-classpath", libraries, "-d", classes.toString(), "-proc:none",
							"-Xlint:none", "-Xmaxerrs", "1000"),
					null, files.getJavaFileObjectsFromPaths(sources))
				.call();
		}
		finally {
			try (java.util.stream.Stream<Path> written = java.nio.file.Files.walk(classes)) {
				written.sorted(java.util.Comparator.reverseOrder()).forEach(file -> file.toFile().delete());
			}
		}
		assertThat(reported.getDiagnostics()
			.stream()
			.filter(diagnostic -> diagnostic.getKind() == javax.tools.Diagnostic.Kind.ERROR)
			.map(diagnostic -> diagnostic.toString())
			.toList()).isEmpty();
		// That compile holds the library's throws clauses to each other, not to the
		// API's: a member declaring a checked exception the API's does not would refuse a
		// valid program, and one declaring none would refuse the catch of it. So every
		// public member of the running JDK's class of the name is asked, by reflection,
		// which checked exceptions it throws, and the member a call of it reaches here
		// has to declare the same.
		JavaClasses table = new JavaClasses(JavaIntrinsics.LIBRARY, JavaFiles.NONE, null, "", false, JavaTypes::new);
		List<String> names = new ArrayList<>(List.of("java.lang.Object", "java.lang.String", "java.lang.StringBuilder",
				"java.lang.StringBuffer", "java.lang.Math", "java.lang.StrictMath", "java.lang.Number",
				"java.lang.Integer", "java.lang.Long", "java.lang.Double", "java.lang.Float", "java.lang.Byte",
				"java.lang.Short", "java.lang.Boolean", "java.lang.Character", "java.lang.System",
				"java.nio.charset.StandardCharsets", "java.lang.IO"));
		for (Path source : sources) {
			String name = library.relativize(source).toString().replace('\\', '/');
			name = name.substring(0, name.length() - ".java".length()).replace('/', '.');
			// a class a JDK has: neither the library's own nor a test library's part
			if (name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("com.sun.")) {
				names.add(name);
			}
		}
		List<JavaClass> all = new ArrayList<>();
		for (String name : names) {
			nested(table.library(name), all);
		}
		List<String> differing = new ArrayList<>();
		int compared = 0;
		for (JavaClass ours : all) {
			Class<?> theirs;
			try {
				theirs = Class.forName(ours.binaryName, false, ClassLoader.getPlatformClassLoader());
			}
			catch (ClassNotFoundException ex) {
				// a class of the library's own
				continue;
			}
			List<java.lang.reflect.Executable> members = new ArrayList<>(List.of(theirs.getMethods()));
			members.addAll(List.of(theirs.getConstructors()));
			for (java.lang.reflect.Executable member : members) {
				if (member.isSynthetic() || (member instanceof java.lang.reflect.Method method && method.isBridge())) {
					continue;
				}
				String name = member instanceof java.lang.reflect.Method ? member.getName() : "<init>";
				List<String> parameters = java.util.Arrays.stream(member.getParameterTypes())
					.map(JavaLoweringTest::erased)
					.toList();
				JavaClass.Method found = member(ours, name, parameters, new java.util.HashSet<>());
				if (found == null) {
					continue;
				}
				compared++;
				java.util.Set<String> expected = new java.util.TreeSet<>();
				for (Class<?> thrown : member.getExceptionTypes()) {
					if (isChecked(thrown)) {
						expected.add(thrown.getName());
					}
				}
				java.util.Set<String> declared = new java.util.TreeSet<>(found.raises);
				for (JavaType thrown : found.thrown) {
					// a type variable is thrown as its bound, which is what the JDK
					// answers
					JavaType erased = thrown instanceof JavaType.Variable variable ? variable.parameter().bounds.get(0)
							: thrown;
					declared.add(((JavaType.ClassType) erased).declaration().binaryName);
				}
				declared.removeIf(thrown -> {
					try {
						return !isChecked(Class.forName(thrown, false, ClassLoader.getPlatformClassLoader()));
					}
					catch (ClassNotFoundException ex) {
						return false;
					}
				});
				if (!declared.equals(expected)) {
					differing.add(ours.name + "." + name + parameters + " throws " + declared + ", the JDK's "
							+ expected + " (found in " + found.owner.name + ")");
				}
			}
		}
		assertThat(compared).isGreaterThan(2000);
		assertThat(differing).isEmpty();
	}

	private static void nested(JavaClass declaration, List<JavaClass> into) {
		if (!into.contains(declaration)) {
			into.add(declaration);
			declaration.members.values().forEach(member -> nested(member, into));
		}
	}

	private static boolean isChecked(Class<?> thrown) {
		return !RuntimeException.class.isAssignableFrom(thrown) && !Error.class.isAssignableFrom(thrown);
	}

	/** A JDK type as the front end spells the erasure of a parameter's type. */
	private static String erased(Class<?> type) {
		if (type.isArray()) {
			return erased(type.getComponentType()) + "[]";
		}
		String name = Objects.requireNonNull(type.isPrimitive() ? type.getName() : type.getCanonicalName());
		return name.startsWith("java.lang.") && name.indexOf('.', 10) < 0 ? name.substring(10) : name;
	}

	/**
	 * The member a call through a class reaches: the class's own of the name and the
	 * erased parameter types, else the one of the nearest class or interface above it.
	 */
	private static JavaClass.@Nullable Method member(JavaClass declaration, String name, List<String> parameters,
			java.util.Set<JavaClass> seen) {
		if (!seen.add(declaration)) {
			return null;
		}
		for (JavaClass.Method method : declaration.methods) {
			List<JavaType> declared = method.parameters.subList(method.hidden, method.parameters.size());
			if (method.name.equals(name) && !method.isPrivate
					&& declared.stream().map(JavaType::erasure).toList().equals(parameters)) {
				return method;
			}
		}
		if (name.equals("<init>")) {
			return null;
		}
		List<JavaClass> above = new ArrayList<>();
		if (declaration.superclass != null) {
			above.add(declaration.superclass);
		}
		above.addAll(declaration.interfaces);
		for (JavaClass up : above) {
			JavaClass.Method found = member(up, name, parameters, seen);
			if (found != null) {
				return found;
			}
		}
		return null;
	}

	@Test
	void aNameIsEscapedAndAConstantIsFolded() {
		// A name holding no lowercase letter never meets the pipeline's own; a
		// constant variable is its value wherever it is read; a package is part of the
		// class's name and java.lang's classes are named as a program writes them.
		assertThat(lower("""
				package demo.app;

				class T {
				    static final int NIL = 1 << 4;
				    static final String TEXT = "n=" + NIL + (NIL > 3 ? 'y' : 'n');
				    int CAR;
				    int CDR(int LIST) { return LIST + CAR + NIL; }
				}

				public class Main {
				    public static void main(String[] args) {
				        T T = new T();
				        char c = 'a' + 1;
				        long big = Integer.MAX_VALUE + 1L;
				        System.out.println(T.CDR(2) + demo.app.T.TEXT + c + big + (int) 3.9e10 + -0.0 + 7 / 2 * 1.5);
				    }
				}
				""", "demo/app/Main.java")).contains(
				"(DEFSTRUCT (|demo.app.T| (:CONC-NAME |demo.app.T.|) (:CONSTRUCTOR |%make-demo.app.T| NIL) "
						+ "(:PREDICATE |demo.app.T?|) (:COPIER NIL) (:%UNNAMED-MISS) (:%BARE)) (|j%CAR| 0))",
				"(DEFUN |demo.app.T.CDR(int)| (|this| |j%LIST|) (DECLARE (TYPE (SIGNED-BYTE 32) "
						+ "|j%LIST|)) (%MASK-SIGNED-FIELD 32 (+ (%MASK-SIGNED-FIELD 32 (+ |j%LIST| "
						+ "(THE (SIGNED-BYTE 32) (|demo.app.T.j%CAR| (THE |demo.app.T| |this|))))) " + "16)))",
				"(DEFUN |demo.app.Main.main(String[])| (|args|) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY T (*))) "
						+ "|args|)) (LET ((|j%T| (|demo.app.T.new()|))) (LET ((|c| "
						+ "98)) (DECLARE (TYPE (INTEGER 0 1114111) |c|)) (LET ((|big| 2147483648)) (DECLARE (TYPE "
						+ "(SIGNED-BYTE 64) |big|)) (WRITE-LINE (%STRING-CONCAT (%STRING-CONCAT (%STRING-CONCAT "
						+ "(%STRING-CONCAT (%STRING-CONCAT (%STRING-CONCAT (%DECIMAL-PIECE (|demo.app.T.CDR(int)| "
						+ "|j%T| 2)) \"n=16y\") (RONTOLISP::%JAVA-CHAR-STRING |c|)) "
						+ "(%DECIMAL-PIECE |big|)) \"2147483647\") \"-0.0\") \"4.5\"))))))",
				"(SETQ |demo.app.T.NIL| 16)", "(SETQ |demo.app.T.TEXT| \"n=16y\")",
				"(%REPORTING-UNCAUGHT #'RONTOLISP::%JAVA-UNCAUGHT-LINE (%HOST-EXIT 1) (|demo.app.Main.main(String[])| "
						+ "NIL))");
	}

	@Test
	@SuppressWarnings("unchecked")
	void theThreadsOfTheCorpusHoldNoMonitorWhileTheyAreSuspended() throws IOException {
		// What a thread suspended and resumed costs is decided by two numbers
		// (JavaResumable): the functions a thread can be suspended in, which are
		// lowered as state machines, and the synchronized regions held across a
		// suspension, whose locks make every entry that may be theirs a suspension
		// too. The library is written so that no region of its own is held -- a member
		// that never waits calls nothing that can -- and the analysis follows a
		// function value to the lambdas handed to the parameter it is: over the
		// corpus's thread programs no region is held and no entry may block, but for the
		// two programs that sleep holding a monitor -- Turns seven times (a thread it
		// starts, the thread watching one other become BLOCKED, one it notified and then
		// three, one of those three, a thread holding a StringBuffer, and a draw of a
		// Random of its own, which nextGaussian holds around a pair as a JDK's does: the
		// one region of the library's), Waits once (a Random it takes itself) --, and
		// less than a quarter of a program's functions are resumable.
		Map<String, Object> spec;
		try (InputStream in = JavaLoweringTest.class.getResourceAsStream("/java-spec.yaml")) {
			spec = am.ik.rontolisp.testsupport.YamlResources.mapper()
				.readValue(
						am.ik.rontolisp.testsupport.YamlResources
							.safeReader(new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8)),
						Map.class);
		}
		Map<String, JavaResumable.Census> found = new java.util.TreeMap<>();
		for (Map<String, Object> program : (List<Map<String, Object>>) Objects.requireNonNull(spec.get("standalone"))) {
			String file = (String) Objects.requireNonNull(program.get("file"));
			String source = (String) Objects.requireNonNull(program.get("source"));
			if (!file.endsWith(".java") || program.containsKey("library") || program.containsKey("tests")
					|| program.containsKey("dependencies")) {
				// a run of tests is a program of JUnit's sources too, and a dependency a
				// library's, which are not here
				continue;
			}
			// the other files of its source tree, by their paths from the file it starts
			// at
			Map<String, String> tree = program.get("files") instanceof Map<?, ?> files ? (Map<String, String>) files
					: Map.of();
			JavaFiles beside = (from, path) -> {
				java.nio.file.Path at = java.nio.file.Path.of(from).getParent();
				String resolved = (at == null ? java.nio.file.Path.of(path) : at.resolve(path)).normalize()
					.toString()
					.replace('\\', '/');
				return tree.containsKey(resolved) ? new JavaFiles.Source(resolved, tree.get(resolved)) : null;
			};
			String name = file.substring(0, file.length() - ".java".length());
			List<LispVal> lowered = JavaLowering.lower(JavaParser.parse(source, file, name), source, file, beside, null,
					false, null, true, census -> found.put(name, census));
			// what a cleanup that suspends was left with is signalled again as the
			// condition it is: no dispatch over what else a datum can be
			assertThat(lowered.stream().map(LispVal::print).filter(form -> form.contains("(ERROR |"))).as(name)
				.isEmpty();
		}
		assertThat(found.keySet()).containsExactly("Dies", "Groups", "Handing", "Hooks", "IdleWorkers", "Initialized",
				"Launch", "Made", "MainDies", "Monitors", "Reflected", "Settings", "Sharing", "ThreadStack", "Timed",
				"Turns", "Waits");
		found.forEach((name, census) -> {
			assertThat(census.resumable().size() * 4).as(name).isLessThan(census.functions());
			// the walks of the functions whose readings changed found the fixed point a
			// walk of every function finds: no reading is untold; an analysis started
			// from what the probe splitting %jdk-methods found finds what one from
			// nothing does
			assertThat(census.unsettled()).as(name).isZero();
			assertThat(census.apart()).as(name).isEmpty();
			if (name.equals("Turns")) {
				assertThat(census.held()).as(name)
					.containsExactly("Turns.held(): calls Thread.sleep(long)", "Turns.held(): calls Thread.sleep(long)",
							"Turns.held(): calls Thread.sleep(long)", "a lambda: calls Thread.sleep(long)",
							"a lambda: calls Thread.sleep(long)", "a lambda: calls Thread.sleep(long)",
							"java.util.Random.nextGaussian(): calls java.util.Random.nextDouble()");
				assertThat(census.blocking()).as(name).isEqualTo(18);
				// the lock a thread sleeps holding: its lock() and the one waiting for it
				assertThat(census.locksHeld()).as(name).containsExactly("a lambda: calls Thread.sleep(long)");
				assertThat(census.locksBlocking()).as(name).isEqualTo(2);
			}
			else if (name.equals("Waits")) {
				// its region's entry, the generator's two and two of a lock on an array,
				// of which nothing is known
				assertThat(census.held()).as(name).containsExactly("Waits.main(String[]): calls Thread.sleep(long)");
				assertThat(census.blocking()).as(name).isEqualTo(5);
			}
			else {
				assertThat(census.held()).as(name).isEmpty();
				assertThat(census.blocking()).as(name).isZero();
			}
		});
		// the regions whose monitor is entered and those that pass it, the others left as
		// their bodies: of the entries that may block, the ones a thread waits behind,
		// its own object among what it waits for, are entered; and so is what a question
		// of who holds a monitor may find -- of a holdsLock outside every region, of a
		// wait or a notify reflection calls
		assertThat(found.entrySet()
			.stream()
			.filter(program -> program.getValue().entered() + program.getValue().passed() > 0)
			.collect(java.util.stream.Collectors.toMap(Map.Entry::getKey,
					program -> List.of(program.getValue().entered(), program.getValue().passed()))))
			.isEqualTo(Map.of("Monitors", List.of(13, 0), "Reflected", List.of(3, 0), "Turns", List.of(11, 7), "Waits",
					List.of(22, 2)));
		// a method of the JDK's invoked by reflection that sleeps: %jdk-methods split
		assertThat(Objects.requireNonNull(found.get("Reflected")).seeded()).isPositive();
		// what makes no function resumable that cannot suspend: a loop walking an
		// iterator by hand, one over indexes below a size a CopyOnWriteArrayList answers,
		// one its own locals end around a concurrent map's put, a class's initialization
		// called in a loop, a loop of the library's reading a cache of its own (a zone's
		// changes), a class object's test of an instance beside a lambda that sleeps; a
		// bundle read from a Reader beside a socket read through one reads its text
		// first, so no Properties holds its monitor across the read and no hashCode() of
		// the program waits for it. A reader or a stream read through its abstract
		// class reads the classes it may be, beside a socket read through the same
		// class: a Properties loaded from a StringReader it is handed holds no monitor
		// across a suspension, a stream held by a field of the stream around it reads
		// the stream a function answered. A loop whose exit is a concurrent map's answer
		// polls it and takes its turns. A ReentrantLock taken in a lock() followed by a
		// try giving it back is held there alone: such a region beside a socket read
		// takes its lock at once, one holding a socket read keeps the lock() of its lock
		// a wait, and so does a lock taken where no try gives it back (each lock a field
		// of its own). A loop over a result set's rows takes no turn for the log writer
		// an SQLException's constructor reads: what a throw throws decides no loop
		String source = """
				import java.io.*;
				import java.net.Socket;
				import java.sql.*;
				import java.time.*;
				import java.util.*;
				import java.util.concurrent.*;
				import java.util.concurrent.locks.*;

				class Names {
				    static final List<String> ALL = load();
				    static List<String> load() {
				        if (System.getenv("NO_NAMES") != null) { throw new IllegalStateException("no names"); }
				        return List.of("a", "b");
				    }
				    static int size() { return ALL.size(); }
				}

				public class Census {
				    static final ConcurrentHashMap<String, Integer> counts = new ConcurrentHashMap<>();
				    static int rounds = 2;

				    static int walked(Map<String, Integer> from) {
				        Iterator<String> each = from.keySet().iterator();
				        int n = 0;
				        while (each.hasNext()) {
				            counts.merge(each.next(), 1, Integer::sum);
				            n++;
				        }
				        return n;
				    }

				    static int listed(List<String> list) {
				        int n = 0;
				        for (int i = 0; i < list.size(); i++) {
				            n += list.get(i).length();
				        }
				        return n;
				    }

				    static void counted(String text) {
				        int at = 0;
				        while (at < text.length()) {
				            counts.put(text.substring(at, at + 1), at);
				            at += text.charAt(at) == ' ' ? 2 : 1;
				        }
				    }

				    static int sized() {
				        int total = 0;
				        while (total < rounds) {
				            total += Names.size();
				        }
				        return total;
				    }

				    static void polled() {
				        while (true) {
				            if (counts.get("done") != null) {
				                break;
				            }
				        }
				    }

				    static boolean tested(Object o) {
				        return String.class.isInstance(o);
				    }

				    static String zoned() {
				        return ZonedDateTime.of(2026, 3, 29, 2, 30, 0, 0, ZoneId.of("Europe/Paris")).toString();
				    }

				    static String bundled(Map<Object, String> seen) throws IOException {
				        return seen.get(new PropertyResourceBundle(new StringReader("a=1")).getString("a"));
				    }

				    static int read(Socket socket) throws IOException {
				        return new InputStreamReader(socket.getInputStream()).read();
				    }

				    static String loaded() throws IOException {
				        Properties settings = new Properties();
				        settings.load(new StringReader("port=8080"));
				        return settings.getProperty("port");
				    }

				    static InputStream opened() {
				        return new ByteArrayInputStream(new byte[] { 7 });
				    }

				    static final ReentrantLock guard = new ReentrantLock();
				    static final Lock reading = new ReentrantLock();
				    static final Lock kept = new ReentrantLock();

				    static int guarded() {
				        guard.lock();
				        try {
				            return counts.size();
				        }
				        finally {
				            guard.unlock();
				        }
				    }

				    static int readHolding(Socket socket) throws IOException {
				        reading.lock();
				        try {
				            return socket.getInputStream().read();
				        }
				        finally {
				            reading.unlock();
				        }
				    }

				    static int keeping() {
				        kept.lock();
				        try {
				            return counts.size();
				        }
				        finally {
				            kept.unlock();
				        }
				    }

				    static final class Rows {
				        boolean closed;
				        int at;
				        boolean next() throws SQLException {
				            if (closed) { throw refused(); }
				            if (at < 0) { throw new SQLException("no row", "24000"); }
				            return at++ < 3;
				        }
				        static SQLException refused() {
				            return new SQLNonTransientConnectionException("closed", "08003");
				        }
				    }

				    static int rowed(Rows rows) throws SQLException {
				        int n = 0;
				        while (rows.next()) {
				            n++;
				        }
				        return n;
				    }

				    static int buffered() throws IOException {
				        return new BufferedInputStream(opened()).read();
				    }

				    static final Map<String, Runnable> callbacks = new LinkedHashMap<>(8);
				    static final Hashtable<String, String> table = new Hashtable<>();

				    static void called() {
				        synchronized (callbacks) {
				            for (Runnable each : callbacks.values()) {
				                each.run();
				            }
				        }
				    }

				    static String tabled() {
				        return table.get("a");
				    }

				    public static void main(String[] args) throws Exception {
				        Thread slept = new Thread(() -> {
				            try { Thread.sleep(1); } catch (InterruptedException e) { }
				        });
				        slept.start();
				        slept.join();
				        counted("ab");
				        System.out.println(walked(counts) + listed(new CopyOnWriteArrayList<>(List.of("a"))) + sized() + " "
				                + tested("x") + bundled(new HashMap<>()) + zoned() + loaded() + buffered() + guarded()
				                + rowed(new Rows()));
				        polled();
				        callbacks.put("s", () -> {
				            try { Thread.sleep(1); } catch (InterruptedException e) { }
				        });
				        called();
				        System.out.println(tabled());
				        kept.lock();
				        System.out.println(read(new Socket("localhost", 1)) + readHolding(new Socket("localhost", 1))
				                + keeping());
				        kept.unlock();
				    }
				}
				""";
		List<JavaResumable.Census> counted = new ArrayList<>();
		JavaLowering.lower(JavaParser.parse(source, "Census.java", "Census"), source, "Census.java", JavaFiles.NONE,
				null, false, null, true, counted::add);
		// the analysis runs once, on the pass whose classes settled: not on each pass
		// the program is lowered again
		assertThat(counted).hasSize(1);
		JavaResumable.Census census = counted.get(0);
		List<String> resumable = census.resumable().stream().map(line -> line.split(": | -> ", 2)[0]).toList();
		assertThat(resumable).contains("Census.main(String[])", "Census.read(java.net.Socket)", "Census.polled()")
			.doesNotContain("Census.walked(java.util.Map)", "Census.listed(java.util.List)", "Census.counted(String)",
					"Census.sized()", "Census.tested(Object)", "Class.isInstance(Object)", "Census.zoned()",
					"java.util.HashMap.get(Object)", "%hash", "Census.loaded()",
					"java.util.Properties.load(java.io.Reader)", "Census.buffered()",
					"java.io.BufferedInputStream.read()", "Census.guarded()", "Census.rowed(Census.Rows)",
					"Census.tabled()", "java.util.Hashtable.get(Object)");
		assertThat(census.resumable()).contains(
				"Census.polled(): a loop's turn: its body calls java.util.concurrent.ConcurrentHashMap.get(Object) "
						+ "(enters a monitor)",
				"Census.keeping(): takes a lock Census.main(String[]) takes where no try gives it back");
		// a final field's map made with <> is that map alone: its region held across a
		// callback that sleeps makes no other monitor's entry wait for it
		assertThat(census.held()).containsExactly("Census.called(): calls Runnable.run()%v");
		assertThat(census.blocking()).isEqualTo(1);
		assertThat(census.locksHeld())
			.containsExactly("Census.readHolding(java.net.Socket): calls java.io.InputStream.read()%v");
		assertThat(census.locksBlocking()).isEqualTo(2);
		assertThat(census.unsettled()).isZero();
		assertThat(census.apart()).isEmpty();
	}

	@Test
	void aMonitorIsEnteredAndLeftAndAThreadIsTheRunTimes() {
		// synchronized enters the monitor of its object -- the class's for a static
		// method and a class literal -- and leaves it however the body ends; a volatile
		// field is read and written one access at a time; wait and notify are
		// Thread.java's
		// over the run time's; a started thread runs its run(), reports what it leaves
		// uncaught with its causes and ends; a program that starts one initializes a
		// class on one thread, its state written under a lock no initializer runs under
		// -- the text every later use says of it once the initialization threw -- and
		// ends when its threads have.
		String threads = """
				class Cell {
				    static volatile int hits;
				    volatile Cell next;
				    int held;
				    synchronized void add(Cell other) { held++; next = other.next; }
				    static synchronized int bump() { return hits++; }
				    void twice(Object lock) throws InterruptedException {
				        synchronized (lock) { synchronized (Cell.class) { held += 2; } lock.wait(); lock.notifyAll(); }
				    }
				}
				class Lazy { static int made; static { System.out.println("made"); } }
				class Late { static int made; static { if (made > 0) throw new IllegalStateException("late"); } }
				class T1 {
				    public static void main(String[] args) throws InterruptedException {
				        Cell cell = new Cell();
				        Thread worker = new Thread(() -> cell.add(cell));
				        worker.start();
				        worker.join();
				        cell.twice(cell);
				        System.out.println(Cell.bump() + cell.held + Lazy.made + Late.made);
				    }
				}
				""";
		assertThat(lower(threads, "T1.java")).contains(
				"(DEFUN |Cell.add(Cell)| (|this| |other|) (LET ((|%t1| "
						+ "(RONTOLISP::%JAVA-MONITOR-ENTER |this|))) (UNWIND-PROTECT (PROGN (SETF (|Cell.held| "
						+ "|this|) (%MASK-SIGNED-FIELD 32 (+ (THE (SIGNED-BYTE 32) (|Cell.held| (THE |Cell| "
						+ "|this|))) 1))) (LET* ((|%t0| (RONTOLISP:WITH-MUTEX ((RONTOLISP::%JAVA-VOLATILE)) "
						+ "(|Cell.next| |other|)))) (RONTOLISP:WITH-MUTEX ((RONTOLISP::%JAVA-VOLATILE)) (SETF "
						+ "(|Cell.next| |this|) |%t0|)))) (RONTOLISP::%JAVA-MONITOR-EXIT |%t1|))))",
				"(DEFUN |Cell.bump()| NIL (LET ((|%t3| (RONTOLISP::%JAVA-MONITOR-ENTER '|Cell|))) "
						+ "(UNWIND-PROTECT (PROG1 (THE (SIGNED-BYTE 32) (RONTOLISP:WITH-MUTEX "
						+ "((RONTOLISP::%JAVA-VOLATILE)) |Cell.hits|)) (LET* ((|%t2| (%MASK-SIGNED-FIELD 32 (+ (THE "
						+ "(SIGNED-BYTE 32) (RONTOLISP:WITH-MUTEX ((RONTOLISP::%JAVA-VOLATILE)) |Cell.hits|)) 1)))) "
						+ "(RONTOLISP:WITH-MUTEX ((RONTOLISP::%JAVA-VOLATILE)) (SETQ |Cell.hits| |%t2|)))) "
						+ "(RONTOLISP::%JAVA-MONITOR-EXIT |%t3|))))",
				"(DEFUN |Cell.twice(Object)| (|this| |lock|) (LET ((|%t5| "
						+ "(RONTOLISP::%JAVA-MONITOR-ENTER |lock|))) (UNWIND-PROTECT (PROGN (LET "
						+ "((|%t4| (RONTOLISP::%JAVA-MONITOR-ENTER '|Cell|))) (UNWIND-PROTECT (SETF "
						+ "(|Cell.held| |this|) (%MASK-SIGNED-FIELD 32 (+ (THE (SIGNED-BYTE 32) "
						+ "(|Cell.held| (THE |Cell| |this|))) 2))) (RONTOLISP::%JAVA-MONITOR-EXIT "
						+ "|%t4|))) (|Thread.await(Object,long)| (OR |lock| (RONTOLISP::%JAVA-NPE)) "
						+ "0) (|Thread.signal(Object,boolean)| (OR |lock| (RONTOLISP::%JAVA-NPE)) "
						+ "T)) (RONTOLISP::%JAVA-MONITOR-EXIT |%t5|))))",
				"(DEFUN |Thread.start()| (|this|) (PROGN (LET ((|%t7| "
						+ "(RONTOLISP::%JAVA-MONITOR-ENTER |this|))) (UNWIND-PROTECT (PROGN (IF "
						+ "(|Thread.started| (THE |java.lang.Thread| |this|)) "
						+ "(RONTOLISP::%JAVA-THROW (|IllegalThreadStateException.new()|) "
						+ "#'|Throwable.toString()|)) (SETF (|Thread.started| |this|) T) "
						+ "(RONTOLISP:WITH-MUTEX ((RONTOLISP::%JAVA-VOLATILE)) (SETF (|Thread.alive| "
						+ "|this|) T))) (RONTOLISP::%JAVA-MONITOR-EXIT |%t7|))) (LET ((|%t8| "
						+ "|this|)) (RONTOLISP::%JAVA-THREAD-START (|Thread.carrier| (THE "
						+ "|java.lang.Thread| |this|)) (|Thread.daemon| (THE |java.lang.Thread| "
						+ "|this|)) (LAMBDA NIL (UNWIND-PROTECT (HANDLER-CASE (|Thread.body(Thread)| "
						+ "|%t8|) (ERROR (|%t9|) (|Thread.report(Thread,String)| |%t8| "
						+ "(RONTOLISP::%JAVA-TRACED-TEXT |%t9| (LAMBDA (|%t10|) "
						+ "(|Throwable.trace(Throwable)| |%t10|)))))) (|Thread.finish(Thread)| " + "|%t8|)))))))",
				"(DEFUN |Lazy.<clinit>| NIL (IF (EQ |Lazy.<clinit>%done| :ENDED) NIL (LET ((|%t17| "
						+ "(RONTOLISP::%JAVA-SELF))) (IF (EQ |Lazy.<clinit>%done| |%t17|) NIL (PROGN "
						+ "(RONTOLISP::%JAVA-INIT-ENTER) (WHILE (RONTOLISP::%JAVA-INIT-BUSY |Lazy.<clinit>%done|)) "
						+ "(IF |Lazy.<clinit>%done| (RONTOLISP::%JAVA-INIT-LEAVE NIL) (PROGN (SETQ "
						+ "|Lazy.<clinit>%done| |%t17|) (RONTOLISP::%JAVA-INIT-LEAVE NIL) (UNWIND-PROTECT "
						+ "(WRITE-LINE \"made\") (PROGN (RONTOLISP::%JAVA-INIT-ENTER) (SETQ |Lazy.<clinit>%done| "
						+ ":ENDED) (RONTOLISP::%JAVA-INIT-LEAVE T))))))))))",
				// under threads an initialization takes every error: a thrown object is
				// wrapped as an object, an error of the run time as the run time's text,
				// and what a later use throws is that text
				"(DEFUN |Late.<clinit>| NIL (IF (EQ |Late.<clinit>%done| :ENDED) NIL (LET ((|%t19| "
						+ "(RONTOLISP::%JAVA-SELF))) (IF (EQ |Late.<clinit>%done| |%t19|) NIL (PROGN "
						+ "(RONTOLISP::%JAVA-INIT-ENTER) (WHILE (RONTOLISP::%JAVA-INIT-BUSY |Late.<clinit>%done|)) (IF "
						+ "|Late.<clinit>%done| (PROGN (RONTOLISP::%JAVA-INIT-LEAVE NIL) (IF (STRINGP "
						+ "|Late.<clinit>%done|) (RONTOLISP::%JAVA-UNUSABLE \"Late\" |Late.<clinit>%done|) NIL)) (LET "
						+ "((|%t20| NIL)) (SETQ |Late.<clinit>%done| |%t19|) (RONTOLISP::%JAVA-INIT-LEAVE NIL) "
						+ "(UNWIND-PROTECT (HANDLER-CASE (IF (> (THE (SIGNED-BYTE 32) |Late.made|) 0) "
						+ "(RONTOLISP::%JAVA-THROW (|IllegalStateException.new(String)| \"late\") "
						+ "#'|Throwable.toString()|)) (ERROR (|%t18|) (LET ((|%t22| (RONTOLISP::%JAVA-THROWN "
						+ "|%t18|))) (IF |%t22| (PROGN (SETQ |%t20| (|ExceptionInInitializerError.record(Throwable,"
						+ "String)| |%t22| (|Thread.currentName()|))) (RONTOLISP::%JAVA-THROW "
						+ "(|ExceptionInInitializerError.of(Throwable)| |%t22|) #'|Throwable.toString()|)) (LET "
						+ "((|%t21| (RONTOLISP::%JAVA-THROWN-TEXT |%t18|))) (SETQ |%t20| "
						+ "(RONTOLISP::%JAVA-INIT-RECORD |%t21| (|Thread.currentName()|))) "
						+ "(RONTOLISP::%JAVA-INIT-RAISE |%t21|)))))) (PROGN (RONTOLISP::%JAVA-INIT-ENTER) (SETQ "
						+ "|Late.<clinit>%done| (IF |%t20| |%t20| :ENDED)) (RONTOLISP::%JAVA-INIT-LEAVE T))))))))))",
				"(RONTOLISP::%JAVA-THREAD-MAIN (LAMBDA NIL (PROGN (|%initialization|) (|T1.main(String[])| NIL))) "
						+ "(LAMBDA (|%t|) (|Thread.finish(Thread)| |%t|)) (LAMBDA (|%o|) (|Throwable.trace(Throwable)| "
						+ "|%o|)))");
		// where the target has one stack a thread is a body suspended and resumed:
		// the functions a thread can wait in are async-defuns and a call of one an
		// await; a function that only ends with such a call answers its future; a
		// region no thread is suspended in but by a wait that gives its monitor up is
		// its body, after the exception a null has, and a function that never waits is
		// the function it was
		List<String> resumed = Java.read(threads, "T1.java", JavaFiles.NONE, null, true)
			.stream()
			.map(LispVal::print)
			.toList();
		assertThat(resumed).noneMatch(form -> form.contains("%JAVA-MONITOR-ENTER") || form.contains("-MONITOR-HELD"));
		assertThat(resumed).contains(
				"(DEFUN |Cell.add(Cell)| (|this| |other|) (PROGN (SETF (|Cell.held| "
						+ "|this|) (%MASK-SIGNED-FIELD 32 (+ (THE (SIGNED-BYTE 32) (|Cell.held| (THE |Cell| "
						+ "|this|))) 1))) (LET* ((|%t0| (RONTOLISP:WITH-MUTEX ((RONTOLISP::%JAVA-VOLATILE)) "
						+ "(|Cell.next| |other|)))) (RONTOLISP:WITH-MUTEX ((RONTOLISP::%JAVA-VOLATILE)) (SETF "
						+ "(|Cell.next| |this|) |%t0|)))))",
				"(RONTOLISP:ASYNC-DEFUN |Cell.twice(Object)| (|this| |lock|) (PROGN "
						+ "(OR |lock| (RONTOLISP::%JAVA-NPE)) (PROGN (SETF (|Cell.held| "
						+ "|this|) (%MASK-SIGNED-FIELD 32 (+ (THE (SIGNED-BYTE 32) (|Cell.held| (THE |Cell| "
						+ "|this|))) 2))) (RONTOLISP:AWAIT "
						+ "(|Thread.await(Object,long)| (OR |lock| (RONTOLISP::%JAVA-NPE)) 0)) "
						+ "(|Thread.signal(Object,boolean)| (OR |lock| (RONTOLISP::%JAVA-NPE)) T))))",
				"(DEFUN |Thread.join()| (|this|) (|Thread.join(long)| |this| 0))",
				"(RONTOLISP:ASYNC-DEFUN |T1.main(String[])| (|args|) (DECLARE (TYPE (OR NULL (SIMPLE-ARRAY T "
						+ "(*))) |args|)) (LET ((|cell| (|Cell.new()|))) (LET "
						+ "((|worker| (|Thread.new(Runnable)| (LAMBDA NIL (|Cell.add(Cell)| |cell| |cell|))))) "
						+ "(|Thread.start()| |worker|) (RONTOLISP:AWAIT (|Thread.join()| |worker|)) (RONTOLISP:AWAIT "
						+ "(|Cell.twice(Object)| |cell| |cell|)) (WRITE-LINE (%DECIMAL-PIECE (%MASK-SIGNED-FIELD 32 (+ "
						+ "(%MASK-SIGNED-FIELD 32 (+ (%MASK-SIGNED-FIELD 32 (+ (THE (SIGNED-BYTE 32) (|Cell.bump()|)) "
						+ "(THE (SIGNED-BYTE 32) (|Cell.held| |cell|)))) (THE (SIGNED-BYTE 32) (PROGN "
						+ "(|Lazy.<clinit>|) |Lazy.made|)))) (THE (SIGNED-BYTE 32) (PROGN (|Late.<clinit>|) "
						+ "|Late.made|)))))))))");
		// on one thread (--optimize=closed) a thread started runs to its end where the
		// thread running waits: no function is lowered to be suspended
		assertThat(Java
			.read(threads, "T1.java", JavaFiles.NONE, null, true,
					new am.ik.rontolisp.eval.JavaHostBoundary(null, true, false, false, false, true, null))
			.stream()
			.map(LispVal::print)
			.toList()).noneMatch(form -> form.contains("RONTOLISP:ASYNC-DEFUN") || form.contains("RONTOLISP:AWAIT"))
			.noneMatch(form -> form.contains("%JAVA-MONITOR-ENTER"))
			.anyMatch(form -> form.startsWith("(DEFUN |Cell.twice(Object)| "))
			.anyMatch(form -> form.startsWith("(DEFUN |T1.main(String[])| "));
		// the regions whose monitor is entered there: of a lock a thread can be suspended
		// holding, one it sleeps in; one a loop takes its turn in, which a thread holding
		// a monitor is not given; and what a question of who holds a monitor may find
		// where no region around it answers it. Every other of what may be a lock slept
		// in passes the monitor: no thread stands in it while another runs. One that
		// waits on its own object enters it, to take it again after the notify. Every one
		// is entered where the host's calls overlap. On one thread no loop is given a
		// turn, a thread waiting for a server's request or for another thread holds what
		// it is in, and a wait ends once what ran above it has
		String entering = """
				class Slept {
				    synchronized void sleep() throws InterruptedException { Thread.sleep(1); }
				    synchronized void other() { }
				}
				class Asleep extends Slept { synchronized void under() { } }
				class Turned {
				    static volatile boolean stop;
				    static void turns() { while (!stop) { } }
				    synchronized void turn() { turns(); }
				    synchronized void again() { }
				}
				class Asked {
				    boolean held() { return Thread.holdsLock(this); }
				    synchronized boolean asks() { return held(); }
				    synchronized void plain() { }
				}
				class Free {
				    synchronized boolean asks() { return Thread.holdsLock(this); }
				    synchronized void plain() { }
				    static synchronized void ofClass() { }
				}
				class T2 {
				    public static void main(String[] args) throws Exception {
				        Asleep slept = new Asleep();
				        Thread thread = new Thread(() -> { slept.other(); slept.under(); });
				        thread.start();
				        slept.sleep();
				        new Turned().turn();
				        new Turned().again();
				        Asked asked = new Asked();
				        System.out.println(asked.held() + " " + asked.asks() + new Free().asks());
				        asked.plain();
				        new Free().plain();
				        Free.ofClass();
				        thread.join();
				    }
				}
				""";
		String waiting = """
				class Waited {
				    synchronized void sleep() throws InterruptedException { Thread.sleep(1); }
				    synchronized void waits() throws InterruptedException { wait(1); }
				    synchronized void other() { }
				}
				class T2 {
				    public static void main(String[] args) throws Exception {
				        Waited waited = new Waited();
				        Thread thread = new Thread(() -> waited.other());
				        thread.start();
				        waited.sleep();
				        waited.waits();
				        thread.join();
				    }
				}
				""";
		java.util.function.BiFunction<String, am.ik.rontolisp.eval.JavaHostBoundary, List<String>> regions = (source,
				target) -> Java.read(source, "T2.java", JavaFiles.NONE, null, true, target)
					.stream()
					.map(LispVal::print)
					.filter(form -> form.contains("DEFUN |") && !form.contains("DEFUN |Thread."))
					// a monitor held over a body is left however the body ends
					.flatMap(form -> java.util.regex.Pattern
						.compile("%JAVA-(?:MONITOR|SUSPENDING)-(?:ENTER|PASS) [^ )]+\\)+ (\\(UNWIND-PROTECT)?")
						.matcher(form)
						.results()
						.map(entry -> form.split("\\|", 3)[1] + (entry.group(1) == null ? " passes" : "")))
					.toList();
		am.ik.rontolisp.eval.JavaHostBoundary resuming = new am.ik.rontolisp.eval.JavaHostBoundary(null, true, false,
				false, false, null);
		am.ik.rontolisp.eval.JavaHostBoundary oneThread = new am.ik.rontolisp.eval.JavaHostBoundary(null, true, false,
				false, false, true, null);
		assertThat(regions.apply(entering, resuming)).containsExactly("Slept.sleep()", "Slept.other() passes",
				"Asleep.under() passes", "Turned.turn()", "Asked.asks()", "Free.asks()");
		assertThat(regions.apply(waiting, resuming)).containsExactly("Waited.sleep()", "Waited.waits()",
				"Waited.other() passes");
		assertThat(Java.read(waiting, "T2.java", JavaFiles.NONE, null, true, resuming).stream().map(LispVal::print))
			.contains("(RONTOLISP:ASYNC-DEFUN |Waited.other()| (|this|) (PROGN (LET ((|%w0| (RONTOLISP:AWAIT "
					+ "(RONTOLISP::%JAVA-SUSPENDING-ENTER |this|)))) (RONTOLISP::%JAVA-MONITOR-EXIT |%w0|)) NIL))");
		assertThat(regions.apply(entering, oneThread)).containsExactly("Slept.sleep()", "Slept.other() passes",
				"Asleep.under() passes", "Asked.asks()", "Free.asks()");
		assertThat(regions.apply(waiting, oneThread)).containsExactly("Waited.sleep()", "Waited.waits() passes",
				"Waited.other() passes");
		assertThat(regions.apply(entering,
				new am.ik.rontolisp.eval.JavaHostBoundary(null, true, false, true, false, false, true, false, false,
						false, null)))
			.containsExactly("Slept.sleep()", "Slept.other()", "Asleep.under()", "Turned.turn()", "Turned.again()",
					"Asked.asks()", "Asked.plain()", "Free.asks()", "Free.plain()", "Free.ofClass()");
		// a loop whose one suspension is its turn is a function of its own, called until
		// it says it ended, so no body a thread is resumed in holds the loop; an exit of
		// a block around the loop is taken once the function has returned. What is read
		// ahead of a call that waits is bound ahead of it where something can assign it
		// meanwhile -- a static field, a local an operand after it assigns --, and read
		// where it stands where nothing can
		assertThat(Java.read("""
				class T3 {
				    static volatile boolean stop;
				    static T3 one = new T3();
				    static final T3 KEPT = new T3();
				    static int late(int n) throws InterruptedException { Thread.sleep(1); return n; }
				    static String text(Object a, Object b, int i, int j, int k) { return "" + a + b + i + j + k; }
				    static String read(int i, int j) throws InterruptedException {
				        return text(one, KEPT, i, j, i = late(3));
				    }
				    static int sum(int[] a) {
				        int n = 0;
				        int i = 0;
				        while (!stop) {
				            if (i == a.length) { return n; }
				            n += a[i++];
				        }
				        return -1;
				    }
				    public static void main(String[] args) throws Exception {
				        Thread t = new Thread(() -> System.out.println(sum(new int[] { 1 })));
				        t.start();
				        t.join();
				        System.out.println(read(1, 2));
				    }
				}
				""", "T3.java", JavaFiles.NONE, null, true).stream().map(LispVal::print).toList())
			.anyMatch(form -> form.startsWith("(RONTOLISP:ASYNC-DEFUN |T3.read(int,int)| ")
					&& form.endsWith(" (LET* ((|%w0| |T3.one|) (|%w1| |i|) (|%w2| (SETQ |i| (RONTOLISP:AWAIT "
							+ "(|T3.late(int)| 3))))) (|T3.text(Object,Object,int,int,int)| |%w0| |j%T3.KEPT| "
							+ "|%w1| |j| |%w2|)))"))
			.anyMatch(form -> form.startsWith("(RONTOLISP:ASYNC-DEFUN |T3.sum(int[])| ")
					&& form.contains("(LAMBDA NIL (BLOCK |%w") && form.contains("(WHILE (FUNCALL |%w")
					&& form.contains(") (RONTOLISP:AWAIT (RONTOLISP::%JAVA-SUSPENDING-TURN)))")
					&& form.contains(
							"(IF (< (SETQ RONTOLISP::%JAVA-SLICE (- RONTOLISP::%JAVA-SLICE 1)) 0) (RETURN-FROM |%w")
					&& form.contains(" 1) (RETURN-FROM |%fn| |%w") && !form.contains("(WHILE (PROGN (IF (< (SETQ"));
		// the run time's thread functions come in five variants under the same names:
		// the host's threads, a loop over the threads on one stack, under a component
		// the host's events giving the threads their turns, on one thread a thread
		// started run to its end where the thread running waits, and the two together
		// on one thread of a component, where no nap is and a reply is waited for on the
		// stack
		java.util.function.Function<am.ik.rontolisp.reader.Features, List<String>> defined = target -> JavaLibrary
			.forms(target)
			.stream()
			.map(LispVal::print)
			.filter(form -> form.startsWith("(DEFUN RONTOLISP::%JAVA-THREAD-"))
			.map(form -> form.substring(7, form.indexOf(' ', 7)))
			.toList();
		assertThat(defined.apply(am.ik.rontolisp.reader.Features.JVM)).doesNotContain("RONTOLISP::%JAVA-THREAD-RUN",
				"RONTOLISP::%JAVA-THREAD-PUMP");
		assertThat(defined.apply(am.ik.rontolisp.reader.Features.WASM)).contains("RONTOLISP::%JAVA-THREAD-RUN")
			.doesNotContain("RONTOLISP::%JAVA-THREAD-PUMP");
		assertThat(defined
			.apply(am.ik.rontolisp.reader.Features.WASM.with(List.of(am.ik.rontolisp.reader.Features.COMPONENT))))
			.contains("RONTOLISP::%JAVA-THREAD-PUMP")
			.doesNotContain("RONTOLISP::%JAVA-THREAD-RUN");
		assertThat(defined.apply(
				am.ik.rontolisp.reader.Features.WASM_REACTOR.with(List.of(am.ik.rontolisp.reader.Features.ONE_THREAD))))
			.contains("RONTOLISP::%JAVA-THREAD-RUN-ABOVE")
			.doesNotContain("RONTOLISP::%JAVA-THREAD-PUMP");
		assertThat(defined.apply(am.ik.rontolisp.reader.Features.WASM))
			.doesNotContain("RONTOLISP::%JAVA-THREAD-RUN-ABOVE");
		assertThat(defined.apply(am.ik.rontolisp.reader.Features.WASM
			.with(List.of(am.ik.rontolisp.reader.Features.COMPONENT, am.ik.rontolisp.reader.Features.ONE_THREAD))))
			.contains("RONTOLISP::%JAVA-THREAD-RUN-ABOVE", "RONTOLISP::%JAVA-THREAD-PUMP",
					"RONTOLISP::%JAVA-THREAD-TIMED")
			.doesNotContain("RONTOLISP::%JAVA-THREAD-NAP");
		// a socket's read is defined once for every target, and is a step waited for on
		// the stack on one thread of a component alone
		for (am.ik.rontolisp.reader.Features target : List.of(am.ik.rontolisp.reader.Features.JVM,
				am.ik.rontolisp.reader.Features.WASM,
				am.ik.rontolisp.reader.Features.WASM.with(List.of(am.ik.rontolisp.reader.Features.COMPONENT)),
				am.ik.rontolisp.reader.Features.WASM.with(List.of(am.ik.rontolisp.reader.Features.ONE_THREAD)),
				am.ik.rontolisp.reader.Features.WASM.with(List.of(am.ik.rontolisp.reader.Features.COMPONENT,
						am.ik.rontolisp.reader.Features.ONE_THREAD)))) {
			boolean onTheStack = target.contains(am.ik.rontolisp.reader.Features.COMPONENT)
					&& target.contains(am.ik.rontolisp.reader.Features.ONE_THREAD);
			assertThat(JavaLibrary.forms(target)
				.stream()
				.map(LispVal::print)
				.filter(form -> form.startsWith("(DEFUN RONTOLISP::%JAVA-SOCKET-READ ")))
				.as("the read of a socket on %s", target.names())
				.singleElement()
				.matches(form -> form.contains("%JAVA-SOCKET-WAITED") == onTheStack);
		}
		// a program that starts no thread and neither waits nor asks cannot tell a
		// monitor
		// held from one that is not: synchronized leaves the exception a null has, the
		// program ends as any other and its classes are initialized under no lock. A
		// class whose initialization can throw keeps what it threw in place of its
		// state, and one an error of the run time ended -- which passes as it came in a
		// program that holds no such error -- is marked unusable by a finally, which
		// marks the error for the report too: a thrown object's clause takes the mark
		// back, and the report names the ExceptionInInitializerError while it is set. A
		// class whose initialization nothing can end but its end has its state alone.
		// The name of a class is asked of the program's own classes alone; what nothing
		// caught is reported with its causes where an exception can have one; charAt is
		// one read that tests its index
		assertThat(lower("""
				class Lazy { static int made; static { System.out.println("made"); } }
				class Late { static int made; static { if (made > 0) throw new IllegalStateException("late"); } }
				class Cells {
				    static final int[] CELLS = new int[1];
				    static { System.out.println("cells"); CELLS[0] = 2; }
				}
				class T2 {
				    int n;
				    synchronized void add(Object lock, T2 other) {
				        synchronized (lock) { n++; }
				        synchronized (T2.class) { n++; }
				        synchronized (other.self()) { n++; }
				    }
				    T2 self() { return this; }
				    static synchronized void main() {
				        String text = "late";
				        System.out.println(Lazy.made + Late.made + text.charAt(n()));
				        new T2().add("x", new T2());
				    }
				    static int n() { return 1; }
				    static int cells() { return Cells.CELLS[0]; }
				}
				""", "T2.java")).contains("(DEFUN |T2.add(Object,T2)| (|this| |lock| |other|) (PROGN (OR |lock| "
				+ "(RONTOLISP::%JAVA-NPE)) (SETF (|T2.n| |this|) (%MASK-SIGNED-FIELD 32 (+ (THE "
				+ "(SIGNED-BYTE 32) (|T2.n| (THE |j%T2| |this|))) 1))) (SETF (|T2.n| |this|) "
				+ "(%MASK-SIGNED-FIELD 32 (+ (THE (SIGNED-BYTE 32) (|T2.n| (THE |j%T2| |this|))) 1))) "
				+ "(|T2.self()| (OR |other| (RONTOLISP::%JAVA-NPE))) (SETF (|T2.n| |this|) (%MASK-SIGNED-FIELD 32 (+ (THE "
				+ "(SIGNED-BYTE 32) (|T2.n| (THE |j%T2| |this|))) 1)))))",
				"(DEFUN |Lazy.<clinit>| NIL (IF |Lazy.<clinit>%done| NIL (PROGN (SETQ |Lazy.<clinit>%done| T) "
						+ "(WRITE-LINE \"made\"))))",
				"(DEFUN |Late.<clinit>| NIL (IF (EQ |Late.<clinit>%done| T) NIL (IF |Late.<clinit>%done| "
						+ "(RONTOLISP::%JAVA-UNUSABLE \"Late\" |Late.<clinit>%done|) (LET ((|%t3| NIL)) (SETQ "
						+ "|Late.<clinit>%done| T) (HANDLER-CASE (UNWIND-PROTECT (PROGN (IF (> (THE (SIGNED-BYTE 32) "
						+ "|Late.made|) 0) (RONTOLISP::%JAVA-THROW (|IllegalStateException.new(String)| \"late\") "
						+ "#'|Throwable.toString()|)) (SETQ |%t3| T)) (IF |%t3| NIL (PROGN (SETQ |Late.<clinit>%done| "
						+ ":FAILED) (SETQ RONTOLISP::%JAVA-INIT-ENDED T)))) ((SATISFIES RONTOLISP::%JAVA-THROWN) "
						+ "(|%t2|) (LET ((|%t4| (RONTOLISP::%JAVA-THROWN |%t2|))) (SETQ RONTOLISP::%JAVA-INIT-ENDED NIL) "
						+ "(SETQ |Late.<clinit>%done| (|ExceptionInInitializerError.record(Throwable,String)| |%t4| "
						+ "\"main\")) (RONTOLISP::%JAVA-THROW (|ExceptionInInitializerError.of(Throwable)| |%t4|) "
						+ "#'|Throwable.toString()|))))))))",
				"(DEFUN |Cells.<clinit>| NIL (IF (EQ |Cells.<clinit>%done| T) NIL (IF |Cells.<clinit>%done| "
						+ "(RONTOLISP::%JAVA-UNUSABLE \"Cells\" |Cells.<clinit>%done|) (LET ((|%t6| NIL)) (SETQ "
						+ "|Cells.<clinit>%done| T) (UNWIND-PROTECT (PROGN (SETQ |Cells.CELLS| (MAKE-ARRAY 1 "
						+ ":ELEMENT-TYPE '(UNSIGNED-BYTE 32) :INITIAL-ELEMENT 0)) (WRITE-LINE \"cells\") (SETF (AREF "
						+ "(THE (OR NULL (SIMPLE-ARRAY (UNSIGNED-BYTE 32) (*))) |Cells.CELLS|) 0) 2) (SETQ |%t6| T)) "
						+ "(IF |%t6| NIL (PROGN (SETQ |Cells.<clinit>%done| :FAILED) (SETQ RONTOLISP::%JAVA-INIT-ENDED "
						+ "T))))))))",
				"(DEFUN |T2.main()| NIL (LET ((|text| \"late\")) (WRITE-LINE (%DECIMAL-PIECE (%MASK-SIGNED-FIELD "
						+ "32 (+ (%MASK-SIGNED-FIELD 32 (+ (THE (SIGNED-BYTE 32) (PROGN (|Lazy.<clinit>|) "
						+ "|Lazy.made|)) (THE (SIGNED-BYTE 32) (PROGN (|Late.<clinit>|) |Late.made|)))) (THE "
						+ "(SIGNED-BYTE 32) (LET* ((|%t0| (|T2.n()|)) (|%t1| (%STRING-CODE |text| |%t0|))) (IF (< "
						+ "|%t1| 0) (RONTOLISP::%JAVA-STRING-INDEX |%t0| |text|) |%t1|))))))) (|T2.add(Object,T2)| (|T2.new()|) \"x\" "
						+ "(|T2.new()|))))",
				"(DEFUN |%class-name| (|%o|) (COND ((|IllegalStateException?| |%o|) "
						+ "\"java.lang.IllegalStateException\") ((|ExceptionInInitializerError?| |%o|) "
						+ "\"java.lang.ExceptionInInitializerError\") ((|Lazy?| |%o|) \"Lazy\") ((|Late?| |%o|) "
						+ "\"Late\") ((|Cells?| |%o|) \"Cells\") ((|j%T2?| |%o|) \"T2\") (T "
						+ "(RONTOLISP::%JAVA-NO-RECEIVER |%o|))))",
				"(DEFUN |%uncaught| (|%c| |%text|) (RONTOLISP::%JAVA-INIT-LINE (RONTOLISP::%JAVA-UNCAUGHT-THROWN-LINE "
						+ "|%c| (LET ((|%o| (RONTOLISP::%JAVA-THROWN |%c|))) (IF |%o| (|Throwable.trace(Throwable)| |%o|) "
						+ "|%text|)))))",
				"(%REPORTING-UNCAUGHT #'|%uncaught| (%HOST-EXIT 1) (|T2.main()|))");
		// Where a program holds the run time's errors -- one that starts a thread does --
		// and four classes or more have an initialization something else than its end
		// can end, the steps are one function of the program: a class hands it its part
		// -- its state read and set, its initializers run, a lambda, which has no name
		// to keep -- and its name. Fewer classes, and the shorter steps of a program
		// that holds no such error, keep them: the function and the parts would be the
		// more bytes.
		java.util.function.IntFunction<String> late = count -> String.join("", java.util.stream.IntStream
			.rangeClosed(1, count)
			.mapToObj(
					"class L%d { static int made; static { if (made > 0) throw new IllegalStateException(); } }\n"::formatted)
			.toList());
		String started = """
				class T4 {
				    public static void main(String[] args) throws InterruptedException {
				        Thread worker = new Thread(() -> { });
				        worker.start();
				        worker.join();
				        System.out.println(L1.made);
				    }
				}
				""";
		assertThat(lower(late.apply(4) + started, "T4.java")).contains(
				"(DEFUN |L1.<clinit>%run| NIL (IF (> (THE (SIGNED-BYTE 32) |L1.made|) 0) (RONTOLISP::%JAVA-THROW "
						+ "(|IllegalStateException.new()|) #'|Throwable.toString()|)))",
				"(DEFUN |L1.<clinit>| NIL (IF (EQ |L1.<clinit>%done| :ENDED) NIL (|%class-initialization| (LAMBDA "
						+ "(|%t11| |%t12|) (IF |%t11| (IF |%t12| (SETQ |L1.<clinit>%done| |%t12|) |L1.<clinit>%done|) "
						+ "(|L1.<clinit>%run|))) \"L1\")))",
				"(DEFUN |%class-initialization| (|%t19| |%t20|) (LET ((|%t22| (RONTOLISP::%JAVA-SELF))) (IF (EQ "
						+ "(FUNCALL |%t19| T NIL) |%t22|) NIL (PROGN (RONTOLISP::%JAVA-INIT-ENTER) (WHILE "
						+ "(RONTOLISP::%JAVA-INIT-BUSY (FUNCALL |%t19| T NIL))) (IF (FUNCALL |%t19| T NIL) (PROGN "
						+ "(RONTOLISP::%JAVA-INIT-LEAVE NIL) (IF (STRINGP (FUNCALL |%t19| T NIL)) "
						+ "(RONTOLISP::%JAVA-UNUSABLE |%t20| (FUNCALL |%t19| T NIL)) NIL)) (LET ((|%t23| NIL)) "
						+ "(FUNCALL |%t19| T |%t22|) (RONTOLISP::%JAVA-INIT-LEAVE NIL) (UNWIND-PROTECT (HANDLER-CASE "
						+ "(FUNCALL |%t19| NIL NIL) (ERROR (|%t21|) (LET ((|%t25| (RONTOLISP::%JAVA-THROWN "
						+ "|%t21|))) (IF |%t25| (PROGN (SETQ |%t23| (|ExceptionInInitializerError.record(Throwable,"
						+ "String)| |%t25| (|Thread.currentName()|))) (RONTOLISP::%JAVA-THROW "
						+ "(|ExceptionInInitializerError.of(Throwable)| |%t25|) #'|Throwable.toString()|)) (LET "
						+ "((|%t24| (RONTOLISP::%JAVA-THROWN-TEXT |%t21|))) (SETQ |%t23| "
						+ "(RONTOLISP::%JAVA-INIT-RECORD |%t24| (|Thread.currentName()|))) "
						+ "(RONTOLISP::%JAVA-INIT-RAISE |%t24|)))))) (PROGN (RONTOLISP::%JAVA-INIT-ENTER) (FUNCALL "
						+ "|%t19| T (IF |%t23| |%t23| :ENDED)) (RONTOLISP::%JAVA-INIT-LEAVE T)))))))))");
		Predicate<String> steps = form -> form.contains("|%class-initialization|");
		assertThat(lower(late.apply(3) + started, "T4.java")).noneMatch(steps);
		assertThat(lower(
				late.apply(4) + "class T4 { public static void main(String[] args) { System.out.println(L1.made); } }",
				"T4.java"))
			.noneMatch(steps);
		// under threads suspended and resumed the steps stay in each class's function:
		// which initialization suspends is read from it
		assertThat(Java.read(late.apply(4) + started, "T4.java", JavaFiles.NONE, null, true)
			.stream()
			.map(LispVal::print)
			.toList()).noneMatch(steps)
			.anyMatch(form -> form.startsWith("(DEFUN |L1.<clinit>| NIL (IF (EQ |L1.<clinit>%done| :ENDED) NIL (LET ((")
					&& form.contains("(WHILE (RONTOLISP::%JAVA-INIT-BUSY |L1.<clinit>%done|))"));
	}

	@Test
	void aConstructTheSubsetDoesNotHaveIsRefusedByNameAtItsPosition() {
		String[][] refusals = {
				{ "void main() { int x @Deprecated [] = null; }",
						"1:21: an annotation of an array dimension after a variable's name" },
				{ "import module java.desktop; void main() { }", "1:1: the module java.desktop" },
				{ "void main() { switch (1L) { default -> { } } }", "1:15: a switch over long" },
				{ "class A { strictfp void m() { } } void main() { }", "1:11: the modifier strictfp" },
				{ "import java.util.concurrent.SubmissionPublisher; void main() { SubmissionPublisher<?> p = null; }",
						"1:64: the class java.util.concurrent.SubmissionPublisher" },
				{ "import java.util.TimeZone; void main() { String[] s = TimeZone.getAvailableIDs(); }",
						"1:64: TimeZone.getAvailableIDs()" },
				{ "void main() { Object b = java.util.prefs.Preferences.userRoot(); }",
						"1:42: the class java.util.prefs.Preferences" },
				{ "void main() { Object o = java.util.SplittableRandom.CANADA; }",
						"1:36: the class java.util.SplittableRandom" },
				{ "void main() { Process p = null; }", "1:15: the class java.lang.Process" },
				{ "void main() { var r = new java.util.Random(1); r.nextExponential(); }",
						"1:50: Random.nextExponential()" },
				{ "void main() { IO.println(\"a\".describeConstable()); }", "1:30: String.describeConstable()" },
				{ "void main() throws Exception { javax.crypto.Mac.getInstance(\"SslMacMD5\"); }",
						"1:49: the Mac SslMacMD5" },
				{ "void main() { IO.println(java.nio.charset.StandardCharsets.UTF_32); }",
						"1:60: StandardCharsets.UTF_32" },
				{ "void main() { var s = new StringBuilder(); s.offsetByCodePoints(0, 0); }",
						"1:46: StringBuilder.offsetByCodePoints(int,int)" },
				// a constructor a subclass calls is named as a `new` of it, not as a use
				// of
				// this before the supertype's constructor
				{ "class M extends java.util.ArrayList<String> { M() { super(\"a\", \"b\"); } } void main() { }",
						"1:53: new ArrayList(String,String)" },
				// an unqualified call names the innermost class around of which a
				// method of its name is a member: the loader's, inherited from a JDK
				// class, not the outer class's (JLS 15.12.1)
				{ "class A { static void resolveClass(Class<?> c) { } static class L extends ClassLoader { class K { "
						+ "void k() { resolveClass(String.class); } } } } void main() { }",
						"1:110: ClassLoader.resolveClass(Class<String>)" },
				{ "import java.util.concurrent.atomic.*; class A { volatile int x; } void main() { String n = \"x\"; "
						+ "AtomicIntegerFieldUpdater.newUpdater(A.class, n); }",
						"1:123: newUpdater of a field named by no constant" },
				{ "class String { } class Refused { static void main() { } }",
						"1:7: a class named as java.lang.String, which the program also uses," },
				// the structure of a lambda the program can tell the interface of is
				// named as its class is, the interface's name and $$Lambda
				{ "interface I { String name(); class $Lambda { } } void main() { I i = () -> \"x\"; "
						+ "Runnable r = () -> { }; Object o = i; IO.println((o instanceof I) + \" \" + new I.$Lambda()); }",
						"1:36: a class named as the class of the lambdas of Refused.I," } };
		for (String[] refusal : refusals) {
			assertThatThrownBy(() -> lower(refusal[0], "Refused.java")).as("%s", refusal[0])
				.isInstanceOf(LispReadException.class)
				.hasMessage("Refused.java:" + refusal[1] + " is not supported by the experimental Java subset yet");
		}
	}

	/** A class whose {@code main} is a program's start, after the classes of a row. */
	private static final String WRONG = " public class Wrong { public static void main(String[] args) { } }";

	@Test
	void anErrorTheLoweringDependsOnIsReportedAtItsPosition() {
		String[][] errors = {
				{ "void main() { int x = \"s\"; }", "1:19: incompatible types: String cannot be converted to int" },
				{ "void main() { int x = 1L; }", "1:19: incompatible types: long cannot be converted to int" },
				{ "void main() { Integer i = 1; String[] a = (String[]) i; }",
						"1:43: incompatible types: Integer cannot be converted to String[]" },
				{ "void main() { char c = 70000; }", "1:20: incompatible types: int cannot be converted to char" },
				{ "void main() { foo(); }", "1:15: cannot find symbol: method foo()" },
				{ "void main() { IO.println(y); }", "1:26: cannot find symbol: variable y" },
				{ "void main() { Foo f = null; }", "1:15: cannot find symbol: class Foo" },
				// JUnit Jupiter is the program's own dependency, which a missing class of
				// it says how to give
				{ "import org.junit.jupiter.api.Test; class T { @Test void t() { } } void main() { }",
						"1:46: the class org.junit.jupiter.api.Test is not on the source path: JUnit Jupiter is a "
								+ "dependency of the program, compiled from its sources (--java-source-dep "
								+ "org.junit.jupiter:junit-jupiter-api:VERSION)" },
				{ "import org.junit.jupiter.params.*; class T { @ParameterizedTest void t(int i) { } } void main() { }",
						"1:46: the class org.junit.jupiter.params.ParameterizedTest is not on the source path: JUnit "
								+ "Jupiter is a dependency of the program, compiled from its sources (--java-source-dep "
								+ "org.junit.jupiter:junit-jupiter-params:VERSION)" },
				// the parameterized tests' artifact brings the API, and what the file
				// imports of both
				{ "import org.junit.jupiter.api.Test; import org.junit.jupiter.params.ParameterizedTest; "
						+ "class T { @Test void t() { } } void main() { }",
						"1:97: the class org.junit.jupiter.api.Test is not on the source path: JUnit Jupiter is a "
								+ "dependency of the program, compiled from its sources (--java-source-dep "
								+ "org.junit.jupiter:junit-jupiter-params:VERSION)" },
				{ "import java.util.*; import java.sql.*; void main() { Date d = null; }",
						"1:54: reference to Date is ambiguous" },
				{ "import module java.sql; void main() { IO.println(Date.from(null)); }",
						"1:50: reference to Date is ambiguous" },
				{ "void main() { int x = 1; int x = 2; }", "1:30: variable x is already defined" },
				{ "class A { synchronized int x; } void main() { }", "1:28: modifier synchronized not allowed here" },
				{ "class A { volatile void m() { } } void main() { }", "1:25: modifier volatile not allowed here" },
				{ "interface I { transient int X = 1; } void main() { }", "1:29: modifier transient not allowed here" },
				{ "interface I { synchronized void m(); } void main() { }",
						"1:33: modifier synchronized not allowed here" },
				{ "class A { final volatile int x = 1; } void main() { }",
						"1:30: illegal combination of modifiers: final and volatile" },
				{ "void main() { synchronized (1) { } }", "1:29: unexpected type: a reference is required, found int" },
				{ "void main() { break; }", "1:15: break outside switch or loop" },
				{ "void main() { a: { continue a; } }", "1:20: not a loop label: a" },
				{ "void main() { break b; }", "1:15: undefined label: b" },
				{ "void main() { yield 1; }", "1:15: yield outside of switch expression" },
				{ "void main() { int x = switch (1) { default -> { return; } }; }",
						"1:49: attempt to return out of a switch expression" },
				{ "void main() { int k = 1; switch (k) { case 1 -> { } case 1 -> { } } }",
						"1:58: duplicate case label" },
				{ "enum E { X, Y } void main() { int k = switch (E.X) { case X -> 1; }; }",
						"1:39: the switch expression does not cover all possible input values" },
				{ "sealed interface S { } record A() implements S { } record B() implements S { } void main() { S s = new A(); int k = switch (s) { case A a -> 1; }; }",
						"1:117: the switch expression does not cover all possible input values" },
				{ "void main() { Object o = 1; switch (o) { case Integer i when 1 > 2 -> { } default -> { } } }",
						"1:64: this case label has a guard that is a constant expression with value 'false'" },
				{ "sealed interface S permits A { } record A() implements S { } record B() implements S { } void main() { }",
						"1:69: class is not allowed to extend sealed class: S (as it is not listed in its 'permits' clause)" },
				{ "sealed interface S { } class A implements S { } void main() { }",
						"1:30: sealed, non-sealed or final modifiers expected" },
				{ "final class A { } class B extends A { } void main() { }", "1:25: cannot inherit from final A" },
				{ "enum E { X, Y } void main() { E e = new E(); }", "1:37: enum classes may not be instantiated" },
				{ "record R(int x) { int y; } void main() { }", "1:23: field declaration must be static" },
				{ "record P(int x, int y) { } void main() { Object o = null; if (o instanceof P(int a)) { } }",
						"1:76: incorrect number of nested patterns" },
				{ "void main() { Object o = \"s\"; if (o instanceof String s) { } IO.println(s); }",
						"1:73: cannot find symbol: variable s" },
				{ "void main() { Object o = \"s\"; if (o instanceof String s || s.isEmpty()) { } }",
						"1:60: cannot find symbol: variable s" },
				{ "class A { private int x; } class B { int f(A a) { return a.x; } } public class Wrong { public static void main(String[] args) { } }",
						"1:60: x has private access in A" },
				{ "class A { final int x = 1; void f() { x = 2; } } void main() { }",
						"1:39: cannot assign a value to final variable x" },
				{ "void main() { final int x = 1; x = 2; }", "1:32: cannot assign a value to final variable x" },
				{ "void main() { int x = 1; x++; Runnable r = new Runnable() { public void run() { IO.println(x); } }; }",
						"1:92: local variables referenced from an inner class must be final or effectively final" },
				{ "void main() { int x; if (\"a\".isEmpty()) x = 1; IO.println(x); }",
						"1:59: variable x might not have been initialized" },
				{ "int f(int a) { if (a > 0) return 1; } void main() { }", "1:37: missing return statement" },
				{ "void main() { return; IO.println(); }", "1:23: unreachable statement" },
				{ "class A { A() { int y = f(); super(); } int f() { return 1; } } void main() { }",
						"1:25: cannot reference this before supertype constructor has been called" },
				{ "class A { void f() { super(); } } void main() { }",
						"1:22: explicit constructor invocation may only appear within a constructor body" },
				{ "interface I { void m() { } } void main() { }", "1:20: interface abstract methods cannot have body" },
				{ "abstract class A { abstract void m(); } void main() { A a = new A() { }; }",
						"1:61: <anonymous Wrong$1> is not abstract and does not override abstract method m() in A" },
				{ "class O { class I { } static void f() { new I(); } } void main() { }",
						"1:41: non-static variable this cannot be referenced from a static context" },
				{ "class O { int x; static class N { int f() { return x; } } } void main() { }",
						"1:52: non-static variable x cannot be referenced from a static context" },
				{ "class A { static int a = b; static int b = 2; } void main() { }",
						"1:26: illegal forward reference" },
				{ "class A { static { return; } } void main() { }", "1:20: return outside method" },
				{ "class A { void f(int... xs, int y) { } } void main() { }",
						"1:27: a variable arity parameter must be the last parameter" },
				{ "void main() { IO.println(_); }",
						"1:26: the unnamed _ is allowed only where a local, a parameter of a lambda or of a catch, or a pattern is declared" },
				{ "void main() { String s = \"\"\"x\"\"\"; }",
						"1:26: illegal text block open delimiter sequence, missing line terminator" },
				{ "void main() { 1 + 2; }", "1:17: not a statement" },
				{ "int f() { return; } void main() { }", "1:11: incompatible types: missing return value" },
				{ "void main() { String s = (String) 1; }",
						"1:26: incompatible types: int cannot be converted to String" },
				{ "class A { } class B { } void main() { A a = new A(); B b = (B) a; }",
						"1:60: incompatible types: A cannot be converted to B" },
				{ "static void f(int x) { } static void f(long x, int y) { } void main() { f(\"s\"); }",
						"1:73: no suitable method found for f(String)" },
				{ "static void f(int x, long y) { } static void f(long x, int y) { } void main() { f(1, 2); }",
						"1:81: reference to f is ambiguous" },
				{ "void main() { IO.println(() -> 1); }", "1:18: no suitable method found for println(<lambda>)" },
				{ "interface I { void m(); } class A implements I { } void main() { }",
						"1:33: A is not abstract and does not override abstract method m() in I" },
				{ "abstract class A { } void main() { new A(); }", "1:36: A is abstract; cannot be instantiated" },
				{ "class A { int x; static int f() { return x; } } void main() { }",
						"1:42: non-static variable this cannot be referenced from a static context" },
				{ "class A { }",
						"1:7: no main method found in A: a program starts at the main of the first class of the file or of the "
								+ "class named as the file; with none it is a reactor, its entry points the public static methods "
								+ "of that class, which a module compiled -o out.wasm --no-wasi exports, or the exports of the "
								+ "@WitExport classes of its source tree, which a component exports" },
				{ "void main() { int x = 2147483648; }", "1:23: integer number too large" },
				{ "void main() { IO.println(1 +); }", "1:29: unexpected ')'" },
				{ "void main() { String s = \"abc", "1:30: unterminated string literal" },
				{ "void main() { char c = 'ab'; }", "1:24: unterminated character literal" },
				{ "void main() { int x = 1 # 2; }", "1:25: illegal character: '#'" },
				// a checked exception is said where a compiler says it: at a call's
				// parenthesis, a creation's new, the class whose default constructor
				// throws it, the resource whose close() does, the clause, the reference
				{ "void main() { Thread.sleep(1); }",
						"1:27: unreported exception InterruptedException; must be caught or declared to be thrown" },
				{ "class A { A() throws Exception { } } void main() { new A(); }",
						"1:52: unreported exception Exception; must be caught or declared to be thrown" },
				{ "class A { A() throws Exception { } } class B extends A { } void main() { }",
						"1:38: unreported exception Exception in default constructor" },
				{ "void main() { try (java.io.Reader r = new java.io.StringReader(\"x\")) { } }",
						"1:35: unreported exception IOException; must be caught or declared to be thrown; "
								+ "exception thrown from implicit call to close() on resource variable 'r'" },
				{ "void main() { try { Thread.sleep(1); } catch (InterruptedException | RuntimeException e) { } catch (IllegalStateException e) { } }",
						"1:94: exception IllegalStateException has already been caught" },
				{ "void main() { java.util.function.LongConsumer nap = Thread::sleep; }",
						"1:53: incompatible thrown types InterruptedException in functional expression" },
				{ "class A { void m() { } } class B extends A { void m() throws Exception { } } void main() { }",
						"1:51: m() in Wrong.B cannot override m() in Wrong.A; overridden method does not throw Exception" },
				// a static member class is named alone
				{ "class W { static class A { final void m() { } } static class B extends A { void m() { } } } void main() { }",
						"1:81: m() in B cannot override m() in A; overridden method is final" },
				{ "class A { protected void m() { } } class B extends A { void m() { } } void main() { }",
						"1:61: m() in Wrong.B cannot override m() in Wrong.A; attempting to assign weaker access privileges; was protected" },
				// a receiver parameter: of an instance method, the class itself; of an
				// inner
				// class's constructor, the class around it; first, neither final nor of
				// variable arity
				{ "class A { static void m(A this) { } }" + WRONG,
						"1:27: non-static variable this cannot be referenced from a static context" },
				{ "class A { void m(String this) { } }" + WRONG,
						"1:18: the receiver type does not match the enclosing class type" },
				{ "class B { } class A { void m(A B.this) { } }" + WRONG, "1:33: not an enclosing class: B" },
				{ "class A { class I { void m(I A.this) { } } }" + WRONG,
						"1:31: the receiver name does not match the enclosing class type" },
				{ "class A { A(A this) { } }" + WRONG,
						"1:15: receiver parameter not applicable for constructor of top-level class" },
				{ "class A { class I { I(I A.this) { } } }" + WRONG,
						"1:23: the receiver type does not match the enclosing outer class type" },
				{ "class A { class I { I(A this) { } } }" + WRONG,
						"1:25: the receiver name does not match the enclosing outer class type" },
				{ "class A { void m(int a, A this) { } }" + WRONG,
						"1:27: as of release 8, 'this' is allowed as the parameter name for the receiver type only" },
				{ "class A { void m(final A this) { } }" + WRONG, "1:26: modifier final not allowed here" },
				{ "class A { void m(A... this) { } }" + WRONG,
						"1:27: varargs notation not allowed on receiver parameter" },
				// a type annotation ahead of a class only scoping a static member, which
				// javac
				// refuses: one the language has no type of
				{ "@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) @interface U { } class A { static class N { } @U A.N n; }"
						+ WRONG, "1:119: type annotation @U is not expected here" },
				// of the flow, the first problem a compiler reports: a class and the
				// classes
				// in it typed first; of each kind its own order -- a local class where it
				// is
				// declared, a member class's unreachable statement ahead, its unassigned
				// variable after, an instance initializer's unreachable statement ahead
				// of the
				// methods, the captures as written
				{ "class A { void a() { Thread.sleep(1); } void b() { class L { void m() { Thread.sleep(1); } } } } void main() { }",
						"1:34: unreported exception InterruptedException; must be caught or declared to be thrown" },
				{ "class A { void b() { class L { void m() { Thread.sleep(1); } } } void c() { foo(); } } void main() { }",
						"1:77: cannot find symbol: method foo()" },
				{ "class A { void a() { return; IO.println(); } class M { void k() { return; IO.println(); } } } void main() { }",
						"1:75: unreachable statement" },
				{ "class A { static class M { void j() { int y; y++; } } void a() { int x; x++; } } void main() { }",
						"1:73: variable x might not have been initialized" },
				{ "class A { void a() { return; IO.println(); } A() { } Runnable r = () -> { return; IO.println(); }; } void main() { }",
						"1:83: unreachable statement" },
				{ "class A { void a() { int z = 0; z = 1; Runnable r = () -> IO.println(z); } static { int s = 0; s = 1; Runnable r = () -> IO.println(s); } } void main() { }",
						"1:70: local variables referenced from a lambda expression must be final or effectively final" },
				{ "class A { void b() { int p; class L { void j() { int y; y++; } void k() { IO.println(p); } } } } void main() { }",
						"1:57: variable y might not have been initialized" } };
		for (String[] error : errors) {
			assertThatThrownBy(() -> lower(error[0], "Wrong.java")).as("%s", error[0])
				.isInstanceOf(LispReadException.class)
				.hasMessage("Wrong.java:" + error[1]);
		}
	}

	@Test
	void aLibraryOfTheSourcePathIsLoweredAsFarAsTheProgramReaches(@TempDir Path dir) throws IOException {
		// The roots of the source path: a library, some of whose declarations name
		// classes nobody has.
		Map<String, String> library = Map.of("lib/Lists.java",
				"""
						package lib;
						import java.util.SplittableRandom;
						import org.marks.Checked;
						public class Lists {
						    @Checked public static int twice(int x) { return 2 * x; }
						    public static int unused(int x) { return Hidden.three() * x; }
						    public static SplittableRandom today() {
						        return new SplittableRandom();
						    }
						    public static SplittableRandom none() { return null; }
						    public static String describe(SplittableRandom money, Clocked clocked) { return "a day"; }
						    public static int deep() { return today() == null ? 0 : 1; }
						    // what a native image is told, kept as Spring's NativeDetector and CGLIB keep it
						    private static final String code = System.getProperty("org.graalvm.nativeimage.imagecode");
						    private static final boolean inImage = (code != null);
						    private static final boolean built;
						    static {
						        String asked = System.getProperty("org.graalvm.nativeimage.imagecode");
						        built = "buildtime".equals(asked) || "runtime".equals(asked);
						    }
						    public static boolean inImage() { return inImage; }
						    // and as Spring's AotDetector asks it
						    enum Context { RUN("runtime"), BUILD("buildtime"); final String key; Context(String key) { this.key = key; } }
						    public static boolean inImage(Context... contexts) {
						        for (Context context : contexts) { if (context.key.equals(code)) { return true; } }
						        return false;
						    }
						    private static final boolean aot = inImage(Context.RUN, Context.BUILD);
						    public static boolean generated() { return aot || Boolean.getBoolean("aot"); }
						    public static int imaged() {
						        if (!inImage() || !built || !generated()) { return Hidden.three(); }
						        return built ? 1 : Hidden.three();
						    }
						}
						""",
				"lib/Extra.java",
				"""
						package lib;
						public class Extra {
						    public interface Link { Link next(); }
						    static final class A implements Link { public Link next() { return new B(); } }
						    static final class B implements Link { public Link next() { return new C(); } }
						    static final class C implements Link { public Link next() { return new D(); } }
						    static final class D implements Link {
						        public Link next() {
						            return java.time.format.DateTimeFormatter.ISO_INSTANT == null ? this : null;
						        }
						    }
						    public static int links() {
						        int n = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE.hashCode() > 0 ? 0 : 1;
						        for (Link at = new A(); at != null; at = at.next()) { n++; }
						        return n;
						    }
						    private static java.lang.reflect.Method method(Class<?> type, String name) throws Exception {
						        return type.getMethod(name);
						    }
						    private static java.lang.reflect.Method named(Class<?> type, String name) throws Exception {
						        return method(type, name);
						    }
						    public static String found() throws Exception { return named(Extra.class, "links").getName(); }
						    interface Log { String log(String control, Object... args); }
						    static final class Held implements Log {
						        private final String prefix;
						        Held(String prefix) { this.prefix = prefix; }
						        public String log(String control, Object... args) { return shown(this.prefix + control, args); }
						    }
						    private static String shown(String control, Object... args) { return String.format(control, args); }
						    private static String through(Log log, String control) { return log == null ? "" : log.log(control, 7); }
						    private static String outer(String control) {
						        return through(null, control) + through(new Held("%x "), control);
						    }
						    public static String handed() {
						        String control = name();
						        if (control.isEmpty()) { control = "%d"; }
						        return outer("%s") + String.format(control, 7);
						    }
						    static final class Late { int n() { return 1; } }
						    private static int asks(Object of) {
						        return new Object() { int n() { return of instanceof Late late ? late.n() + told() : 0; } }.n();
						    }
						    private static int told() { return 2; }
						    private static Object late() { return new Late(); }
						    public static int local() { return asks("x") + asks(late()); }
						    private static String name() { return "n"; }
						    public static String assigned(String[] of) {
						        String last = name();
						        for (String each : of) { last = last.isEmpty() ? "e" : last.trim() + each.length(); }
						        return last;
						    }
						    static final class Silent { public String toString() { return null; } }
						    private static String text(Object of) { return of.toString(); }
						    private static Object silent() { return new Silent(); }
						    public static boolean texts() { return text("a").equals("a") && text(silent()) == null; }
						}
						class Hidden { static int three() { return 3; } }
						""",
				"lib/Clocked.java", """
						package lib;
						public class Clocked implements java.util.Observer { }
						""", "lib/Mark.java",
				"package lib; public @interface Mark { String value() default \"\"; int[] at() default { 1 }; }",
				// a file refused once its members named a class under its own, which is
				// taken out with it
				"lib/Base.java", """
						package lib;
						import static lib.gone.Nowhere.thing;
						public class Base { public static Sub made() { return null; } }
						""", "lib/Sub.java", "package lib; public class Sub extends Base { }", "lib/Walk.java",
				"""
						package lib;
						public class Walk {
						    public static String run(Object o) { return o instanceof Base ? "base" : "none"; }
						    // a class nothing makes, and one a body lowered after this one makes
						    public static String held(Object o) {
						        try {
						            if (!(o instanceof Unmade unmade)) { return o instanceof Late ? "late" : "none"; }
						            return Hidden.three() + unmade.toString();
						        }
						        catch (Unthrown | java.util.zip.ZipException ex) { return Hidden.three() + ex; }
						        catch (Thrown ex) { return "thrown"; }
						    }
						    public static Object late() {
						        if (Math.random() > 2) { throw new Thrown(); }
						        return new Late();
						    }
						    public static String dated() { return new java.text.SimpleDateFormat("zzz").format(new java.util.Date(0)); }
						    static class Unmade { }
						    static class Late { }
						    static class Unthrown extends RuntimeException { }
						    static class Thrown extends RuntimeException { }
						}
						""",
				// a class whose code takes a value of a class under one nobody has as
				// that
				// one's interface, which a JVM's verification loads
				"lib/Linker.java", """
						package lib;
						import org.marks.Trust;
						public class Linker {
						    private final Trust trust = new Any();
						    public static int one() { return 1; }
						    static final class Any implements Trust { }
						}
						""",
				// what the subset lacks beyond a class or a method of its own: a method
				// of
				// a JDK class above, a field, an interface a lambda is made for, a class
				// an
				// anonymous class extends, an array's element class
				"lib/Kinds.java",
				"""
						package lib;
						public final class Kinds {
						    public static String reached(boolean asked) {
						        if (asked) {
						            String all = "" + new Loader().linked(String.class);
						            { Object empty = java.nio.charset.StandardCharsets.UTF_32; all += empty; }
						            { java.awt.event.ActionListener none = event -> { }; all += none; }
						            { Object adapter = new java.awt.event.MouseAdapter() { }; all += adapter; }
						            { Object money = java.util.Currency.getInstance(java.util.Locale.JAPAN); all += money; }
						            { Object points = new java.awt.Point[0]; all += points; }
						            return all;
						        }
						        return "kinds";
						    }
						    static final class Loader extends ClassLoader {
						        Class<String> linked(Class<String> type) { resolveClass(type); return type; }
						    }
						}
						""",
				// a lambda a census refuses, in a loop
				"lib/Census.java", """
						package lib;
						public final class Census {
						    public static int count(java.util.List<String> names) {
						        int n = 0;
						        for (String name : names) {
						            java.util.function.Supplier<Object> made = () -> new java.util.SplittableRandom();
						            n++;
						        }
						        return n;
						    }
						}
						""");
		Map<String, String> mockito = Map.of("lib/Listener.java",
				"package lib; public class Listener { public static void after() { org.mockito.Mockito.reset(); } }",
				"org/mockito/Mockito.java",
				"package org.mockito; public class Mockito { public static void reset() { IO.println(\"reset\"); } }");
		JavaFiles files = new JavaFiles() {
			@Override
			public JavaFiles.@Nullable Source find(String from, String path) {
				return null;
			}

			@Override
			public JavaFiles.@Nullable Source library(String path) {
				String text = library.getOrDefault(path, mockito.get(path));
				return text == null ? null : new JavaFiles.Source("lib.jar!/" + path, text);
			}

			@Override
			public List<JavaFiles.Source> libraryPackage(String directory) {
				return library.entrySet()
					.stream()
					.filter(file -> file.getKey().startsWith(directory)
							&& file.getKey().indexOf('/', directory.length()) < 0)
					.sorted(Map.Entry.comparingByKey())
					.map(file -> new JavaFiles.Source("lib.jar!/" + file.getKey(), file.getValue()))
					.toList();
			}
		};
		// Only what is reached is lowered: the method called, not the one beside it; a
		// method whose parameters name classes nobody has is called while nothing asks
		// what they are. An annotation of the library's own type is dropped. A static
		// final field a native image's property decides is decided where the program is
		// compiled, what the other answer runs not lowered; nor is what is done with an
		// instance of a class the program makes none of, a catch clause's too.
		List<String> forms = Java.read("""
				package app;
				import lib.Lists;
				import lib.Mark;
				@Mark(value = "m", at = { 1, 2 })
				public class Main { public static void main(String[] a) {
				    IO.println(Lists.twice(4) + Lists.describe(null, null) + Lists.imaged()
				            + lib.Walk.held("x") + lib.Walk.held(lib.Walk.late())); } }
				""", "app/Main.java", files).stream().map(LispVal::print).toList();
		assertThat(forms)
			.contains("(DEFUN |lib.Lists.twice(int)| (|x|) (DECLARE (TYPE (SIGNED-BYTE 32) |x|)) (%MASK-SIGNED-FIELD "
					+ "32 (* 2 |x|)))");
		assertThat(String.join("\n", forms)).contains("(|lib.Walk.Late?| |o|)", "\"thrown\"")
			.doesNotContain("lib.Lists.unused", "lib.Hidden", "lib.Lists.today", "lib.Walk.Unmade", "lib.Walk.Unthrown",
					"ZipException");
		// A date pattern of a library naming z writes the name of a region only beside
		// one
		// of the program's own: not for a pattern reflection may give, nor because a
		// formatter of java.time holds the names.
		for (String own : new String[] { "",
				" java.text.SimpleDateFormat.class.getConstructor(String.class).newInstance(a[0]);",
				" java.time.format.DateTimeFormatter.ofPattern(\"z\").format(java.time.ZonedDateTime.now());",
				" new java.text.SimpleDateFormat(\"HH 'z' z\");" }) {
			assertThat(Java.read(
					"package app; public class Main { public static void main(String[] a) throws Exception { IO.println(lib.Walk.dated());"
							+ own + " } }",
					"app/Main.java", files)
				.stream()
				.anyMatch(form -> form.print().startsWith("(DEFUN |java.util.Calendar.zoneWritten("))).as(own)
				.isEqualTo(own.startsWith(" new"));
		}
		// what the program reaches is found in one pass, which the next confirms: the
		// body each class implements a call over its interface with, the class made by
		// the body before it; a lookup by the names a method's parameters give, which its
		// callers pass on, the last a constant's; a body lowered before its question was
		// answered otherwise (the formatter's initialization making its ISO_INSTANT once
		// the last class reads it), a local class in one too; what the report of what
		// nothing caught reaches; what gives a format its control through each method, a
		// field and an interface whose class is made behind the call, and a local by what
		// a method answers, with what is written by the texts they are; a local assigned
		// below the value it is declared with and a text that is null by a class made
		// behind the call that answers it -- each a pass of its own otherwise
		String chained = """
				package app;
				public class Main { public static void main(String[] a) throws Exception {
				    IO.println(lib.Extra.links() + lib.Extra.found() + lib.Extra.handed() + lib.Extra.local()
				            + lib.Extra.assigned(a) + lib.Extra.texts()); } }
				""";
		JavaLowering.Lowered lowered = JavaLowering.lowered(JavaParser.parse(chained, "app/Main.java", "Main"), chained,
				"app/Main.java", files);
		assertThat(lowered.passes()).isEqualTo(2);
		assertThat(lowered.forms()).map(LispVal::print)
			.anyMatch(form -> form.startsWith("(DEFUN |lib.Extra.D.next()|"));
		// a pass that registers classes passes by the bodies its sweeps lowered and
		// keeps a call's bodies while no class is made under its receiver: the same
		// forms in as many passes as going over every body and call again
		JavaLowering.Lowered again = with("rontolisp.java.walks-always", () -> JavaLowering
			.lowered(JavaParser.parse(chained, "app/Main.java", "Main"), chained, "app/Main.java", files));
		assertThat(lowered.walks()).isLessThan(again.walks());
		assertThat(again.passes()).isEqualTo(2);
		assertThat(lowered.forms().stream().map(LispVal::print).toList())
			.isEqualTo(again.forms().stream().map(LispVal::print).toList());
		// a statement of a body that is reached naming what the subset lacks throws
		// where it runs, as a JVM links code where it first runs; the compilation says
		// where, what, and how the program comes there. By default a statement of a
		// library is said in full only when the program's own classes reach it in one
		// step (the method they call); the rest are counted and listed in full text.
		Captured warned = new Captured();
		String today = Java
			.read("package app; public class Main { public static void main(String[] a) {\n"
					+ "        IO.println(lib.Lists.deep()); } }", "app/Main.java", files, warned)
			.stream()
			.map(LispVal::print)
			.filter(form -> form.startsWith("(DEFUN |lib.Lists.today()|"))
			.findFirst()
			.orElseThrow(() -> new AssertionError(forms.stream()
				.map(f -> f.substring(0, Math.min(60, f.length())))
				.filter(f -> f.contains("DEFUN"))
				.limit(15)
				.toList()
				.toString()));
		assertThat(today).isEqualTo("(DEFUN |lib.Lists.today()| NIL (RONTOLISP::%JAVA-THROW"
				+ " (|NoClassDefFoundError.new(String)| \"the class java.util.SplittableRandom is not supported by the"
				+ " experimental Java subset yet\") #'|Throwable.toString()|))");
		assertThat(warned.texts)
			.containsExactly("warning: 1 statements of the libraries the program uses throw where they run\n");
		assertThat(warned.full)
			.containsExactly("warning: lib.jar!/lib/Lists.java:8:16: the class java.util.SplittableRandom is"
					+ " not supported by the experimental Java subset yet; where it runs, it throws"
					+ " java.lang.NoClassDefFoundError\n  reached through lib.Lists.today()\n  reached through"
					+ " lib.Lists.deep()\n");
		// Mockito on the source path, where a starter puts it for every program, is
		// compiled where the program names it, or imports what does
		for (String[] names : new String[][] { { "", "lib.Listener.after();", null },
				{ "import lib.Listener;", "Listener.after();", "held" },
				{ "", "lib.Listener.after(); // Mockito", "held" } }) {
			assertThat(Java
				.read("package app; " + names[0] + " public class Main { public static void main(String[] a) {\n"
						+ names[1] + "\n} }", "app/Main.java", files)
				.stream()
				.map(LispVal::print)
				.filter(form -> form.contains("org.mockito.Mockito"))
				.toList()).as(names[0] + names[1])
				.allMatch(form -> form.contains("NoClassDefFoundError") == (names[2] == null))
				.anyMatch(form -> form.startsWith("(DEFUN |org.mockito.Mockito.reset()|") == (names[2] != null));
		}
		// a class a JVM refuses to link is taken out where it is first linked: a call of
		// it, the program's own too, throws where it runs, and says where its code loads
		// the class nobody has
		warned.texts.clear();
		warned.full.clear();
		warned.omitted.clear();
		Java.read("package app; public class Main { public static void main(String[] a) {\n"
				+ "        IO.println(lib.Linker.one()); } }", "app/Main.java", files, warned);
		// the program's own file: in full by default, and no library statement omitted
		String linker = "warning: app/Main.java:2:9: the class lib.Linker cannot be linked:"
				+ " lib.jar!/lib/Linker.java:4:33: the class org.marks.Trust cannot be read: cannot find symbol: class"
				+ " Trust; where it runs, it throws java.lang.NoClassDefFoundError\n";
		assertThat(warned.texts).containsExactly(linker);
		assertThat(warned.full).containsExactly(linker);
		warned.texts.clear();
		warned.full.clear();
		warned.omitted.clear();
		Java.read("package app; public class Main { public static void main(String[] a) {\n"
				+ "        Object held = a; IO.println(lib.Kinds.reached(false) + (held instanceof String[])); } }",
				"app/Main.java", files, warned);
		String through = "\n  reached through lib.Kinds.reached(boolean)\n";
		// one text of the warnings, a block each: what follows a local whose
		// initializer throws where it runs is not lowered, so the statement after it,
		// which names its class again, warns of nothing
		String direct = "warning: lib.jar!/lib/Kinds.java:6:64: StandardCharsets.UTF_32 is not"
				+ " supported by the experimental Java subset yet; where it runs, it throws java.lang.NoSuchFieldError"
				+ through
				+ "warning: lib.jar!/lib/Kinds.java:7:52: the class java.awt.event.ActionListener is not supported"
				+ " by the experimental Java subset yet; where it runs, it throws java.lang.NoClassDefFoundError"
				+ through
				+ "warning: lib.jar!/lib/Kinds.java:8:32: the class java.awt.event.MouseAdapter is not supported by the"
				+ " experimental Java subset yet; where it runs, it throws java.lang.NoClassDefFoundError" + through
				// an overload of a JDK's the library lacks beside one it has
				+ "warning: lib.jar!/lib/Kinds.java:9:49: Currency.getInstance(Locale) is not supported by the"
				+ " experimental Java subset yet; where it runs, it throws java.lang.NoSuchMethodError" + through
				+ "warning: lib.jar!/lib/Kinds.java:10:15: the class java.awt.Point is not supported by the experimental"
				+ " Java subset yet; where it runs, it throws java.lang.NoClassDefFoundError" + through;
		String linked = "warning: lib.jar!/lib/Kinds.java:16:52: ClassLoader.resolveClass(Class<String>) is not"
				+ " supported by the experimental Java subset yet; where it runs, it throws"
				+ " java.lang.NoSuchMethodError\n  reached through lib.Kinds.Loader.linked(Class)" + through;
		// reached in one step: the statements in the method the program calls
		assertThat(warned.texts)
			.containsExactly(direct + "warning: 1 statements of the libraries the program uses throw where they run\n");
		assertThat(warned.full).containsExactly(direct + linked);
		assertThat(warned.omitted).containsExactly(1);
		String[][] errors = {
				// a type test of a class whose file was refused is false, no value being
				// one; the class read under it meanwhile is taken out with it, which no
				// question of the whole program asks of again
				{ "Object o = \"x\"; IO.println(lib.Walk.run(o) + (o instanceof Runnable));", null },
				// what a class nobody has is made of is refused where the program asks
				{ "IO.println(lib.Lists.none().nextInt());",
						"app/Main.java:2:37: the class java.util.SplittableRandom is not supported by the experimental"
								+ " Java subset yet" },
				// a class under one nobody has is one nobody has
				{ "new lib.Clocked();",
						"lib.jar!/lib/Clocked.java:2:33: the class java.util.Observer is not supported by"
								+ " the experimental Java subset yet" },
				// the library's classes are checked for access as the program's are; one
				// declared in the file of another is found, as its class file would be
				{ "lib.Hidden.three();",
						"app/Main.java:2:13: Hidden is not public in lib; cannot be accessed from outside package" },
				{ "IO.println(lib.Lists.unused(1));", null },
				{ "@org.marks.Checked int x = 1;", "app/Main.java:2:9: cannot find symbol: class org.marks.Checked" },
				{ "@lib.Lists int x = 1;",
						"app/Main.java:2:9: incompatible types: Lists cannot be converted to Annotation" } };
		List<@Nullable String> reported = new java.util.ArrayList<>();
		for (String[] error : errors) {
			try {
				Java.read("package app; public class Main { public static void main(String[] a) {\n        " + error[0]
						+ " } }", "app/Main.java", files);
				reported.add(null);
			}
			catch (LispReadException ex) {
				reported.add(ex.getMessage());
			}
		}
		assertThat(reported).containsExactlyElementsOf(java.util.Arrays.stream(errors).map(error -> error[1]).toList());
		// a census lists each refusal the program reaches and goes on past it: past a
		// lambda's, the loop around it still ends
		Path census = dir.resolve("census.txt");
		System.setProperty("rontolisp.java.census", census.toString());
		try {
			assertThatThrownBy(() -> Java.read(
					"package app; public class Main { public static void main(String[] a) {\n"
							+ "        IO.println(lib.Census.count(java.util.List.of(\"a\"))); } }",
					"app/Main.java", files))
				.hasMessageContaining("1 refusals reached");
		}
		finally {
			System.clearProperty("rontolisp.java.census");
		}
		assertThat(java.nio.file.Files.readString(census)).contains("the class java.util.SplittableRandom is not"
				+ " supported by the experimental Java subset yet\n  in lib.Census.count(java.util.List)\n");
	}

	@Test
	void aProgramOfSeveralFilesIsReadFromItsSourceTree() {
		// The files of the source tree, rooted where the starting file's package says.
		Map<String, String> tree = Map.of("p/U.java", """
				package p;
				public class U {
				    public static int F = 3;
				    int hidden;
				    public static int yes() { return 1; }
				    public int inst() { return 2; }
				    void pkg() { }
				    protected void prot() { }
				    public static class Inner { }
				}
				""", "p/B.java", "package p; class B { public static int v() { return 1; } }", "p/Q.java",
				"package other; public class Q { }", "app/Helper.java", """
						package app;
						class Helper { static int twice(int x) { return 2 * x; } }
						""", "c/Chrono.java", "package c; public interface Chrono<D extends Base> { }", "c/Base.java",
				"package c; public interface Base { Holder held(); }", "c/Holder.java",
				"package c; public class Holder implements Chrono<Impl> { }", "c/Impl.java",
				"package c; public class Impl implements Base { public Holder held() { return null; } }", "c/Bad.java",
				"package c; public class Bad implements Chrono<String> { }", "app/Hinted.java",
				"package app; class Hinted { static String kept() { return \"kept\"; } }");
		// the entries of the reachability metadata of the source tree
		int[] entries = { 0 };
		JavaFiles files = new JavaFiles() {
			@Override
			public JavaFiles.@Nullable Source find(String from, String path) {
				String resolved = Path.of(from).resolveSibling(path).normalize().toString();
				String text = tree.get(resolved);
				return text == null ? null : new JavaFiles.Source(resolved, text);
			}

			// beside the classes, a directory of more files than a program carries
			@Override
			public @Nullable List<String> findListing(String from, String path) {
				String resolved = Path.of(from).resolveSibling(path).normalize().toString();
				if (resolved.equals("META-INF/native-image") && entries[0] > 0) {
					return List.of("reachability-metadata.json");
				}
				return resolved.isEmpty() ? List.of("big/") : resolved.equals("big")
						? java.util.stream.IntStream.rangeClosed(0, 10_000).mapToObj(i -> "f" + i).toList() : null;
			}

			@Override
			public byte @Nullable [] findResource(String from, String path) {
				if (path.endsWith("/reachability-metadata.json")) {
					return java.util.stream.IntStream.range(0, entries[0])
						.mapToObj(i -> "{\"type\":\"none.T" + i + "\"}")
						.collect(java.util.stream.Collectors.joining(",", "{\"reflection\":[", "]}"))
						.getBytes(java.nio.charset.StandardCharsets.UTF_8);
				}
				return Path.of(from).resolveSibling(path).normalize().startsWith("big") ? new byte[] { 1 } : null;
			}
		};
		// A class beside the file, a class of another package and a static import are
		// lowered with it, each from its own file.
		assertThat(Java.read("""
				package app;
				import static p.U.*;
				public class Main { public static void main(String[] a) { IO.println(Helper.twice(yes() + F)); } }
				""", "app/Main.java", files).stream().map(LispVal::print).toList())
			.contains("(DEFUN |app.Helper.twice(int)| (|x|) (DECLARE (TYPE (SIGNED-BYTE 32) |x|)) (%MASK-SIGNED-FIELD "
					+ "32 (* 2 |x|)))", "(DEFUN |p.U.yes()| NIL 1)");
		// a class named only by an annotation element's class literal, which nothing of
		// the program instantiates: the annotation keeps its class object, not its
		// members
		List<String> annotated = Java.read("""
				package app;
				import java.lang.annotation.*;
				@Retention(RetentionPolicy.RUNTIME) @interface Mark { Class<?> value(); }
				@Mark(Hinted.class)
				public class Main { public static void main(String[] a) {
				    IO.println(Main.class.getAnnotation(Mark.class).value().getName()); } }
				""", "app/Main.java", files).stream().map(LispVal::print).toList();
		assertThat(String.join("\n", annotated)).doesNotContain("app.Hinted.kept");
		assertThat(annotated).anyMatch(form -> form.contains("app.Hinted"));
		assertThat(Java.read("""
				package app;
				import java.lang.annotation.*;
				@Retention(RetentionPolicy.RUNTIME) @interface Mark { Class<?> value(); }
				@Mark(Hinted.class)
				public class Main { public static void main(String[] a) {
				    IO.println(Hinted.kept() + Main.class.getAnnotation(Mark.class).value().getName()); } }
				""", "app/Main.java", files).stream().map(LispVal::print).toList())
			.anyMatch(form -> form.startsWith("(DEFUN |app.Hinted.kept()|"));
		// a few annotation classes keep a method of their own; many inherit
		// annotationType() from Annotations.Base, one body reading the type the
		// instance is of, and need no dispatcher over them: where the class objects'
		// annotations are about to be made write 64 or more classes, the first pass
		// goes on under the base, no pass stopped
		String two = """
				package app;
				import java.lang.annotation.*;
				@Retention(RetentionPolicy.RUNTIME) @interface One { }
				@Retention(RetentionPolicy.RUNTIME) @interface Two { }
				@One @Two
				public class Main { public static void main(String[] a) {
				    IO.println(Main.class.getAnnotation(One.class).annotationType().getName()
				            + Main.class.getAnnotation(Two.class).annotationType().getName()); } }
				""";
		List<String> few = Java.read(two, "app/Main.java", files).stream().map(LispVal::print).toList();
		assertThat(few).anyMatch(form -> form.startsWith("(DEFUN |app.One$Plain.annotationType()|"));
		StringBuilder many = new StringBuilder("package app;\nimport java.lang.annotation.*;\n");
		for (int i = 0; i < 70; i++) {
			many.append("@Retention(RetentionPolicy.RUNTIME) @interface A")
				.append(i)
				.append(" { String value() default \"x\"; }\n");
		}
		for (int i = 0; i < 70; i++) {
			many.append("@A").append(i).append("(\"v\") ");
		}
		many.append("public class Main { public static void main(String[] a) {"
				+ " IO.println(Main.class.getAnnotations().length + Main.class.getAnnotation(A0.class).annotationType().getName()); } }");
		JavaLowering.Lowered based = JavaLowering.lowered(JavaParser.parse(many.toString(), "app/Main.java", "Main"),
				many.toString(), "app/Main.java", files);
		assertThat(based.passes()).isEqualTo(2);
		List<String> annotations = based.forms().stream().map(LispVal::print).toList();
		assertThat(annotations)
			.noneMatch(form -> form.startsWith("(DEFUN |java.lang.annotation.Annotation.annotationType()%v|"))
			.noneMatch(form -> form.startsWith("(DEFUN |") && form.contains("$Plain.annotationType()"))
			.anyMatch(form -> form.startsWith("(DEFUN |rontolisp.internal.Annotations.Base.annotationType()|"));
		// as theSameSourceLoweredTwiceGivesTheSameForms, over many class objects, made
		// before the program runs and each where it is first asked for
		for (boolean suspended : new boolean[] { false, true }) {
			java.util.function.Supplier<List<String>> read = () -> Java
				.read(many.toString(), "app/Main.java", files, null, suspended)
				.stream()
				.map(LispVal::print)
				.toList();
			assertThat(with("rontolisp.java.forms-always", read)).isEqualTo(read.get());
		}
		// a source tree whose reachability metadata has as many entries as many
		// annotation
		// classes starts so, and again without where it writes few: the same forms
		entries[0] = JavaClasses.ANNOTATIONS_BASE;
		JavaLowering.Lowered foreseen = JavaLowering.lowered(JavaParser.parse(many.toString(), "app/Main.java", "Main"),
				many.toString(), "app/Main.java", files);
		assertThat(foreseen.passes()).isEqualTo(based.passes());
		assertThat(foreseen.forms().stream().map(LispVal::print).toList()).isEqualTo(annotations);
		assertThat(Java.read(two, "app/Main.java", files).stream().map(LispVal::print).toList()).isEqualTo(few);
		entries[0] = 0;
		String[][] errors = {
				{ "x/Main.java", "package app; class Main { }",
						"x/Main.java:1:1: end of path to source file does not match its package name app" },
				{ "app/Main.java", "package app; class Main { void main() { IO.println(p.B.v()); } }",
						"app/Main.java:1:54: B is not public in p; cannot be accessed from outside package" },
				{ "app/Main.java", "package app; import p.B; class Main { void main() { } }",
						"app/Main.java:1:21: B is not public in p; cannot be accessed from outside package" },
				{ "app/Main.java", "package app; class Main { void main() { IO.println(new p.U().hidden); } }",
						"app/Main.java:1:62: hidden is not public in U; cannot be accessed from outside package" },
				{ "app/Main.java", "package app; class Main { void main() { new p.U().pkg(); } }",
						"app/Main.java:1:51: pkg() is not public in U; cannot be accessed from outside package" },
				{ "app/Main.java", "package app; class Main { void main() { new p.U().prot(); } }",
						"app/Main.java:1:51: prot() has protected access in U" },
				{ "app/Main.java", "package app; class Main extends p.U { void main() { prot(); } }", null },
				// a member class imported by its canonical name, named in the
				// declarations
				// of a member class: they are read before the file's imports are
				{ "app/Main.java",
						"package app; import p.U.Inner; class Main { record R(Inner inner) { } void main() { } }",
						null },
				{ "app/Main.java", "package app; import static p.U.nope; class Main { void main() { } }",
						"app/Main.java:1:14: cannot find symbol: static nope" },
				{ "app/Main.java", "package app; import static p.Nope.*; class Main { void main() { } }",
						"app/Main.java:1:28: cannot find symbol: class Nope" },
				{ "app/Main.java", "package app; import static p.U.*; class Main { void main() { inst(); } }",
						"app/Main.java:1:62: cannot find symbol: method inst()" },
				{ "app/Main.java", "package app; class Main { void main() { new p.Q(); } }",
						"p/Q.java:1:1: bad source file: p/Q.java: file does not contain class p.Q" },
				// a type argument is checked once the supertypes of every class it names
				// are read: Impl's, here, are being read when Holder is
				{ "app/Main.java", "package app; class Main { void main() { new c.Impl(); } }", null },
				{ "app/Main.java", "package app; class Main { void main() { new c.Bad(); } }",
						"c/Bad.java:1:47: type argument String is not within bounds of type-variable D" },
				// a name computed where the program runs carries the files of the tree,
				// as many as there may be; one of a constant prefix and suffix those it
				// may name: big/f1*, a thousand and some, and no .txt
				{ "app/Main.java",
						"package app; class Main { void main(String[] a) { Main.class.getResourceAsStream(a[0]); } }",
						"app/Main.java:1:62: a resource named where the program runs while the source tree holds more"
								+ " than 10000 files to carry is not supported by the experimental Java subset yet" },
				{ "app/Main.java",
						"""
								package app; class Main { void main(String[] a) { Main.class.getResourceAsStream("/big/f1" + a[0]);
								Main.class.getClassLoader().getResourceAsStream("big/" + a[0] + ".txt"); } }""",
						null } };
		List<@Nullable String> reported = new java.util.ArrayList<>();
		for (String[] error : errors) {
			try {
				Java.read(error[1], error[0], files);
				reported.add(null);
			}
			catch (LispReadException ex) {
				reported.add(ex.getMessage());
			}
		}
		assertThat(reported).containsExactlyElementsOf(java.util.Arrays.stream(errors).map(error -> error[2]).toList());
	}

	@Test
	void aFinalInstanceFieldOneConstantFoldsAndWhatBreaksThePremiseKeepsIt() {
		List<String> folded = lower("""
				class Main {
				    static class Fixed {
				        final boolean flag;
				        final String label;
				        final Object none;
				        Fixed() { this(false); }
				        Fixed(boolean flag) { this.flag = flag; this.label = "x"; this.none = null; }
				        boolean flag() { return flag; }
				        static void dead() { IO.println("dead"); }
				        static void reached() { IO.println("reached"); }
				        void ask() {
				            if (flag) { dead(); } else { reached(); }
				            if (label == null) { dead(); }
				            if (none != null) { dead(); }
				        }
				    }
				    static class Base {
				        final boolean flag;
				        Base(boolean flag) { this.flag = flag; }
				        boolean flag() { return flag; }
				    }
				    static class Sub extends Base {
				        Sub() { super(true); }
				    }
				    public static void main(String[] args) {
				        new Fixed().ask();
				        IO.println(new Base(false).flag() + " " + new Sub().flag());
				    }
				}
				""", "Main.java");
		String ask = folded.stream()
			.filter(form -> form.startsWith("(DEFUN |Main.Fixed.ask()|"))
			.findFirst()
			.orElseThrow();
		assertThat(ask).doesNotContain("dead", "|Main.Fixed.flag|", "|Main.Fixed.label|", "|Main.Fixed.none|")
			.contains("Main.Fixed.reached()");
		String baseFlag = folded.stream()
			.filter(form -> form.startsWith("(DEFUN |Main.Base.flag()|"))
			.findFirst()
			.orElseThrow();
		// a subclass's constructor breaks the premise: the field stays
		assertThat(baseFlag).contains("|Main.Base.flag|");

		List<String> written = lower("""
				class Main {
				    static class Written {
				        final boolean flag;
				        Written() { flag = false; }
				        boolean flag() { return flag; }
				    }
				    public static void main(String[] args) throws Exception {
				        Written w = new Written();
				        java.lang.reflect.Field f = Written.class.getDeclaredField("flag");
				        f.setAccessible(true);
				        f.setBoolean(w, true);
				        IO.println(w.flag());
				    }
				}
				""", "Main.java");
		String writtenFlag = written.stream()
			.filter(form -> form.startsWith("(DEFUN |Main.Written.flag()|"))
			.findFirst()
			.orElseThrow();
		// reflection writing a final field keeps it
		assertThat(writtenFlag).contains("|Main.Written.flag|");

		List<String> reflected = lower("""
				class Main {
				    static class Made {
				        final boolean flag;
				        Made(boolean flag) { this.flag = flag; }
				        boolean flag() { return flag; }
				    }
				    public static void main(String[] args) throws Exception {
				        Made a = new Made(false);
				        Made b = Made.class.getDeclaredConstructor(boolean.class).newInstance(true);
				        IO.println(a.flag() + " " + b.flag());
				    }
				}
				""", "Main.java");
		String madeFlag = reflected.stream()
			.filter(form -> form.startsWith("(DEFUN |Main.Made.flag()|"))
			.findFirst()
			.orElseThrow();
		// an instance a new by reflection can make keeps it
		assertThat(madeFlag).contains("|Main.Made.flag|");

		List<String> reader = lower("""
				import java.io.*;
				class Main {
				    public static void main(String[] args) throws Exception {
				        BufferedReader reader = new BufferedReader(new InputStreamReader(
				                new ByteArrayInputStream(new byte[] { 104, 105 })));
				        IO.println(reader.readLine());
				    }
				}
				""", "Main.java");
		// InputStreamReader's decoding is null in every constructor the program
		// reaches: the decoder's code is not lowered
		assertThat(String.join("\n", reader)).doesNotContain("Decoding");
	}

	/** A sink keeping what a compile says by default and its complete list. */
	private static final class Captured implements Java.WarningSink {

		final List<String> texts = new ArrayList<>();

		final List<String> full = new ArrayList<>();

		final List<Integer> omitted = new ArrayList<>();

		@Override
		public void accept(String text) {
			this.texts.add(text);
		}

		@Override
		public void full(String text, int libraryStatements) {
			this.full.add(text);
			this.omitted.add(libraryStatements);
		}

	}

}
