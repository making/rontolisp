package am.ik.jvm;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The writer against hand-built definitions, where every entry and every instruction is
 * known: a chain of static methods too large for one tiny class, or holding more strings
 * than one class may, spreads over parts and still runs, what cannot move stays, what the
 * roots do not reach is not written, and an unresolved own call is reported. The whole
 * compiler's use of it -- programs, output shapes, the forced split -- is
 * {@code JvmLispCompilerSplitTest}.
 */
class JvmClassSplitterTest {

	private static final int CHAIN = 30;

	// Each class small enough that the chain needs several: every step brings its own
	// name, a string and the reference to the next step.
	private static final int TINY_BUDGET = 40;

	// Held to a few entries a class, or to a few strings with room for every entry: the
	// chain needs several classes either way. Under a String limit no step meets, each
	// step is a part of its own.
	@ParameterizedTest
	@CsvSource({ "40, 2147483647, 3", "65534, 4, 7", "65534, 0, 30" })
	void aChainTooLargeForOneClassRunsAcrossParts(int limit, int stringLimit, int minimumParts) throws Exception {
		ClassDefinition definition = chain(new ConstantPool());
		JvmClassSplitter.Split split = JvmClassSplitter.write(definition, null, named("result"), limit, stringLimit,
				JvmClassSplitter.Target.of(61), false);
		assertThat(split.parts()).as("the chain needs several classes").hasSizeGreaterThanOrEqualTo(minimumParts);
		assertThat(split.parts().keySet()).allSatisfy(name -> assertThat(name).startsWith("SplitMe$Part"));

		Map<String, byte[]> classes = classes(split);
		for (byte[] bytes : classes.values()) {
			// Each class's own count stays within what it was filled to: the budget, plus
			// the Class entry of the next part its last step calls into; a step's one
			// string is a class of its own past a limit of none.
			assertThat(poolCount(bytes)).isLessThanOrEqualTo(limit + 2);
			assertThat(stringCount(bytes)).isLessThanOrEqualTo(Math.max(stringLimit, 1));
		}
		Class<?> main = new Loader(classes).loadClass("SplitMe");
		main.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
		assertThat(main.getMethod("result").invoke(null)).as("every step ran, whichever class holds it")
			.isEqualTo(CHAIN);
		// The main class is filled first, the parts take the rest in order: every step is
		// declared exactly once, and a moved method is no longer private.
		assertThat(declared(main)).contains("main", "result");
		List<String> steps = new ArrayList<>(declared(main).stream().filter(name -> name.startsWith("step")).toList());
		for (String part : split.parts().keySet()) {
			Class<?> partClass = new Loader(classes).loadClass(part.replace('/', '.'));
			for (Method method : partClass.getDeclaredMethods()) {
				assertThat(method.getName()).startsWith("step");
				assertThat(Modifier.isPrivate(method.getModifiers())).as("a part's methods are package-visible")
					.isFalse();
				steps.add(method.getName());
			}
		}
		assertThat(steps).hasSize(CHAIN).doesNotHaveDuplicates();
	}

	// A method of many strings -- a table -- goes to the parts of tables, so the classes
	// of the code hold none of its strings, which every compile request of their methods
	// walks: the code fills the main class past both tables.
	@Test
	void aTableOfStringsIsPlacedApartFromTheCode() throws Exception {
		ConstantPool cp = new ConstantPool();
		Builder b = new Builder(cp);
		List<String> code = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			code.add("code" + i);
			b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "code" + i, "()V",
					new MethodCode().ldc(cp.stringEntry("code-" + i)).pop().return_());
			if (i % 3 == 1) {
				MethodCode table = new MethodCode();
				for (int s = 0; s < JvmClassSplitter.TABLE_STRINGS; s++) {
					table.ldc(cp.stringEntry("table-" + i + "-" + s)).pop();
				}
				b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "table" + i, "()V", table.return_());
			}
		}
		JvmClassSplitter.Split split = JvmClassSplitter.write(b.build(), null, method -> false, ConstantPool.MAX_INDEX,
				100, JvmClassSplitter.Target.of(61), false);
		Map<String, byte[]> classes = classes(split);
		Class<?> main = new Loader(classes).loadClass("SplitMe");
		assertThat(declared(main)).containsExactlyInAnyOrderElementsOf(code);
		assertThat(stringCount(split.mainClass())).isEqualTo(code.size());
		assertThat(split.parts()).hasSize(2);
		for (String part : split.parts().keySet()) {
			for (Method method : new Loader(classes).loadClass(part).getDeclaredMethods()) {
				assertThat(method.getName()).startsWith("table");
			}
		}
	}

	// A master pool past 65535 -- a program too large for one class -- names entries no
	// class file can carry at their master index: the writer re-mints each in its class's
	// own pool.
	@Test
	void entriesPastTheFormatLimitAreRemintedInEachClassesPool() throws Exception {
		ConstantPool cp = new ConstantPool();
		while (cp.size() < 70_000) {
			cp.entries().intEntry(cp.size());
		}
		ClassDefinition definition = chain(cp);
		JvmClassSplitter.Split split = split(definition, null, named("result"), TINY_BUDGET);
		Class<?> main = new Loader(classes(split)).loadClass("SplitMe");
		main.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
		assertThat(main.getMethod("result").invoke(null)).isEqualTo(CHAIN);
	}

	// A method whose identity is its class stays there whatever the budget: an instance
	// method, a synchronized one (the class is its monitor), one asking MethodHandles for
	// a lookup (the class is the lookup's), and the class initializer.
	@Test
	void whatCannotMoveStaysInTheMainClass() throws Exception {
		ConstantPool cp = new ConstantPool();
		Builder b = new Builder(cp);
		MethodRefEntry lookup = cp.methodRef(cp.classEntry("java/lang/invoke/MethodHandles"), "lookup",
				"()Ljava/lang/invoke/MethodHandles$Lookup;");
		b.method(AccessFlag.ACC_STATIC, "<clinit>", "()V", new MethodCode().return_());
		b.method(AccessFlag.ACC_PUBLIC, "instance", "()V", new MethodCode().return_());
		b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC | AccessFlag.ACC_SYNCHRONIZED, "locked", "()V",
				new MethodCode().return_());
		b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "looksUp", "()V",
				new MethodCode().invokestatic(lookup).pop().return_());
		for (int i = 0; i < 20; i++) {
			b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "free" + i, "()V",
					new MethodCode().ldc(cp.stringEntry("filler-" + i)).pop().return_());
		}
		JvmClassSplitter.Split split = split(b.build(), null, method -> false, TINY_BUDGET);
		assertThat(split.parts()).isNotEmpty();
		Class<?> main = new Loader(classes(split)).loadClass("SplitMe");
		assertThat(declared(main)).contains("instance", "locked", "looksUp");
		assertThat(declared(main).stream().filter(name -> name.startsWith("free"))).as("what can move did")
			.hasSizeLessThan(20);
	}

	// A program whose fixed part -- its fields and the methods it must keep -- outgrows
	// one class: a static field no kept method accesses stays in the main class, an
	// instance or static final one with it (the JVM's own rules), and the rest move to
	// parts, every read and write following its field.
	@Test
	void staticFieldsMoveToPartsWhenTheFixedPartOutgrowsOneClass() throws Exception {
		ConstantPool cp = new ConstantPool();
		Builder b = new Builder(cp);
		int fields = 200;
		Utf8Entry intDesc = cp.utf8Entry("I");
		List<FieldRefEntry> refs = new ArrayList<>();
		for (int i = 0; i < fields; i++) {
			Utf8Entry name = cp.utf8Entry("g" + i);
			b.definition.addField(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, name, intDesc);
			refs.add(cp.fieldRef(b.thisClass, name, intDesc));
		}
		Utf8Entry finalName = cp.utf8Entry("kept");
		b.definition.addField(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC | AccessFlag.ACC_FINAL, finalName,
				intDesc);
		FieldRefEntry kept = cp.fieldRef(b.thisClass, finalName, intDesc);
		Utf8Entry instanceName = cp.utf8Entry("instance");
		b.definition.addField(AccessFlag.ACC_PRIVATE, instanceName, intDesc);
		b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "main", "([Ljava/lang/String;)V",
				new MethodCode().invokestatic(b.ref("set0", "()V")).return_());
		b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "result", "()I", new MethodCode().iconst_1().ireturn());
		b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "readKept", "()I",
				new MethodCode().getstatic(kept).ireturn());
		for (int i = 0; i < fields; i++) {
			MethodCode set = new MethodCode().getstatic(refs.get(i)).iconst_1().iadd().putstatic(refs.get(i));
			if (i + 1 < fields) {
				set.invokestatic(b.ref("set" + (i + 1), "()V"));
			}
			b.method(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, "set" + i, "()V", set.return_());
		}
		JvmClassSplitter.Split split = split(b.build(), null,
				method -> method.name().equalsString("main") || method.name().equalsString("result"), 200);
		assertThat(split.parts()).isNotEmpty();
		Map<String, byte[]> classes = classes(split);
		Loader loader = new Loader(classes);
		Class<?> main = loader.loadClass("SplitMe");
		main.getMethod("main", String[].class).invoke(null, (Object) new String[0]);
		assertThat(main.getMethod("result").invoke(null)).isEqualTo(1);
		List<String> mainFields = new ArrayList<>();
		for (FieldModel field : ClassFile.of().parse(split.mainClass()).fields()) {
			mainFields.add(field.fieldName().stringValue());
		}
		assertThat(mainFields).contains("kept", "instance").doesNotContain("g0", "g199");
		int found = 0;
		for (String name : classes.keySet()) {
			Class<?> clazz = loader.loadClass(name.replace('/', '.'));
			for (var field : clazz.getDeclaredFields()) {
				if (field.getName().startsWith("g")) {
					field.setAccessible(true);
					assertThat(field.getInt(null)).as(field.getName()).isEqualTo(1);
					found++;
				}
			}
		}
		assertThat(found).isEqualTo(fields);
	}

	// Asked to shake, the writer drops what the roots do not reach -- the method, and the
	// constants only it referenced -- and a definition that then fits one class is
	// written as one, every kept instruction as it was.
	@Test
	void aShakenDefinitionWritesOnlyWhatItsRootsReach() {
		ConstantPool cp = new ConstantPool();
		Builder b = new Builder(cp);
		MethodRefEntry used = b.ref("used", "()V");
		b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "main", "([Ljava/lang/String;)V",
				new MethodCode().invokestatic(used)
					.ldc(cp.staticMethodHandle(b.ref("handled", "()V")))
					.pop()
					.return_());
		b.method(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, "used", "()V",
				new MethodCode().ldc(cp.stringEntry("kept")).pop().return_());
		b.method(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, "handled", "()V", new MethodCode().return_());
		b.method(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, "unused", "()V",
				new MethodCode().ldc(cp.stringEntry("dropped")).pop().return_());
		JvmClassSplitter.Split split = split(b.build(), Set.of("main"), method -> false, ConstantPool.MAX_INDEX);
		assertThat(split.parts()).isEmpty();
		assertThat(shape(split.mainClass()))
			.containsSequence("method used:()V", "flags " + (AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC),
					"ldc kept")
			.contains("method main:([Ljava/lang/String;)V", "method handled:()V")
			.doesNotContain("method unused:()V", "ldc dropped");
		assertThat(new String(split.mainClass(), java.nio.charset.StandardCharsets.ISO_8859_1))
			.doesNotContain("dropped");
	}

	@Test
	void aCallThroughAValueKeepsItsTargetOnlyWhileAKeptBodyMakesTheValue() {
		// dispatch's two cases call through a value: "made" is kept because main, a
		// root, makes its value; "orphan" is not, because only "dead" -- which nothing
		// calls -- makes its value. What only orphan reaches goes with it, and the
		// reach reports which methods a kept body makes values of.
		ConstantPool cp = new ConstantPool();
		Builder b = new Builder(cp);
		b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "main", "([Ljava/lang/String;)V",
				new MethodCode().makesValueOf("made", "()V").invokestatic(b.ref("dispatch", "()V")).return_());
		b.method(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, "dispatch", "()V",
				new MethodCode().invokestaticThroughValue(b.ref("made", "()V"))
					.invokestaticThroughValue(b.ref("orphan", "()V"))
					.return_());
		b.method(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, "made", "()V", new MethodCode().return_());
		b.method(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, "orphan", "()V",
				new MethodCode().invokestatic(b.ref("onlyOrphan", "()V")).return_());
		b.method(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, "onlyOrphan", "()V", new MethodCode().return_());
		b.method(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, "dead", "()V",
				new MethodCode().makesValueOf("orphan", "()V").return_());
		ClassDefinition definition = b.build();
		JvmClassSplitter.Reach reach = JvmClassSplitter.reach(definition, Set.of("main"));
		List<String> names = definition.methods().stream().map(m -> m.name().stringValue()).toList();
		List<String> kept = new ArrayList<>();
		List<String> valued = new ArrayList<>();
		for (int m = 0; m < names.size(); m++) {
			if (reach.kept()[m]) {
				kept.add(names.get(m));
			}
			if (reach.valued()[m]) {
				valued.add(names.get(m));
			}
		}
		assertThat(kept).containsExactly("main", "dispatch", "made");
		assertThat(valued).containsExactly("made");
		// A kept "dead" makes orphan's value, and the call through it keeps orphan.
		assertThat(JvmClassSplitter.reachable(definition, Set.of("main", "dead"))).containsExactly(true, true, true,
				true, true, true);
		// The written class: a value is no instruction, the call through it a plain
		// invokestatic.
		JvmClassSplitter.Split split = split(definition, Set.of("main"), method -> false, ConstantPool.MAX_INDEX);
		assertThat(shape(split.mainClass())).contains("method made:()V")
			.doesNotContain("method orphan:()V", "method onlyOrphan:()V", "method dead:()V");
		// The value made before an appended block moves with it.
		MethodCode appended = new MethodCode().append(new MethodCode().makesValueOf("orphan", "()V"));
		assertThat(appended.values()).containsExactly(new OwnCallGraph.Member("orphan", "()V"));
	}

	@Test
	void unresolvedOwnCallsAreReportedWithTheirCallers() {
		ConstantPool cp = new ConstantPool();
		Builder b = new Builder(cp);
		MethodRefEntry missing = b.ref("missing", "(Ljava/lang/Object;)Ljava/lang/Object;");
		b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "main", "([Ljava/lang/String;)V",
				new MethodCode().aconst_null().invokestatic(missing).pop().return_());
		assertThat(JvmClassSplitter.unresolvedSelfMethods(b.build())).singleElement().satisfies(unresolved -> {
			assertThat(unresolved.name()).isEqualTo("missing");
			assertThat(unresolved.descriptor()).isEqualTo("(Ljava/lang/Object;)Ljava/lang/Object;");
			assertThat(unresolved.callers()).containsExactly("main");
		});
	}

	// main calls step0, each step bumps a private static counter and calls the next, and
	// result() reads the counter back: the chain works only if every cross-class call and
	// every field access from a part resolves.
	private static ClassDefinition chain(ConstantPool cp) {
		Builder b = new Builder(cp);
		Utf8Entry counterName = cp.utf8Entry("counter");
		Utf8Entry intDesc = cp.utf8Entry("I");
		b.definition.addField(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, counterName, intDesc);
		FieldRefEntry counter = cp.fieldRef(b.thisClass, counterName, intDesc);
		b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "main", "([Ljava/lang/String;)V",
				new MethodCode().invokestatic(b.ref("step0", "()V")).return_());
		b.method(AccessFlag.ACC_PUBLIC | AccessFlag.ACC_STATIC, "result", "()I",
				new MethodCode().getstatic(counter).ireturn());
		for (int k = 0; k < CHAIN; k++) {
			MethodCode code = new MethodCode().ldc(cp.stringEntry("text-" + k))
				.pop()
				.getstatic(counter)
				.iconst_1()
				.iadd()
				.putstatic(counter);
			if (k + 2 == CHAIN) {
				// The last step is reached through a method handle, wherever it lands.
				code.ldc(cp.staticMethodHandle(b.ref("step" + (k + 1), "()V")))
					.invokevirtual(cp.methodRef("java/lang/invoke/MethodHandle", "invokeExact", "()V"));
			}
			else if (k + 1 < CHAIN) {
				code.invokestatic(b.ref("step" + (k + 1), "()V"));
			}
			b.method(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, "step" + k, "()V", code.return_());
		}
		return b.build();
	}

	private static Predicate<ClassDefinition.Method> named(String name) {
		return method -> method.name().equalsString(name);
	}

	private static JvmClassSplitter.Split split(ClassDefinition definition, @Nullable Set<String> roots,
			Predicate<ClassDefinition.Method> pinned, int limit) {
		return JvmClassSplitter.write(definition, roots, pinned, limit, JvmClassSplitter.Target.of(61));
	}

	private static Map<String, byte[]> classes(JvmClassSplitter.Split split) {
		Map<String, byte[]> classes = new LinkedHashMap<>();
		classes.put("SplitMe", split.mainClass());
		classes.putAll(split.parts());
		return classes;
	}

	// Header, members and each method's instructions, symbolically: what a class
	// declares and runs, whatever order its pool is in.
	private static List<String> shape(byte[] classFile) {
		ClassModel model = ClassFile.of().parse(classFile);
		List<String> shape = new ArrayList<>();
		shape.add("class " + model.thisClass().asInternalName() + " " + model.flags().flagsMask() + " extends "
				+ model.superclass().map(ClassEntry::asInternalName).orElse("-"));
		for (FieldModel field : model.fields()) {
			shape.add("field " + field.fieldName() + ":" + field.fieldType() + " " + field.flags().flagsMask());
		}
		for (MethodModel method : model.methods()) {
			shape.add("method " + method.methodName() + ":" + method.methodType());
			shape.add("flags " + method.flags().flagsMask());
			method.code().ifPresent(code -> code.forEach(element -> {
				if (element instanceof ConstantInstruction.LoadConstantInstruction ldc) {
					shape.add("ldc " + ldc.constantEntry().constantValue());
				}
				else if (element instanceof Instruction instruction) {
					shape.add(instruction.toString());
				}
			}));
		}
		return shape;
	}

	private static int poolCount(byte[] classFile) {
		return ((classFile[8] & 0xFF) << 8 | (classFile[9] & 0xFF)) - 1;
	}

	private static long stringCount(byte[] classFile) {
		long strings = 0;
		for (PoolEntry entry : ClassFile.of().parse(classFile).constantPool()) {
			if (entry instanceof StringEntry) {
				strings++;
			}
		}
		return strings;
	}

	private static List<String> declared(Class<?> clazz) {
		return Arrays.stream(clazz.getDeclaredMethods()).map(Method::getName).toList();
	}

	/** A definition under construction: class SplitMe extends Object. */
	private static final class Builder {

		final ConstantPool cp;

		final ClassEntry thisClass;

		final ClassDefinition.Builder definition;

		private final Map<String, Utf8Entry> utf8 = new HashMap<>();

		Builder(ConstantPool cp) {
			this.cp = cp;
			this.thisClass = cp.classEntry("SplitMe");
			this.definition = ClassDefinition.builder(cp, AccessFlag.ACC_PUBLIC | AccessFlag.ACC_SUPER, this.thisClass,
					cp.classEntry("java/lang/Object"), cp.utf8Entry("Code"));
		}

		MethodRefEntry ref(String name, String desc) {
			return this.cp.methodRef(this.thisClass, this.utf8(name), this.utf8(desc));
		}

		void method(int access, String name, String desc, MethodCode code) {
			this.definition.addMethod(access, this.utf8(name), this.utf8(desc), code, List.of());
		}

		ClassDefinition build() {
			return this.definition.build();
		}

		private Utf8Entry utf8(String s) {
			return this.utf8.computeIfAbsent(s, this.cp::utf8Entry);
		}

	}

	/** Defines the written classes, the way a class path would serve them. */
	private static final class Loader extends ClassLoader {

		private final Map<String, byte[]> classes;

		Loader(Map<String, byte[]> classes) {
			super(JvmClassSplitterTest.class.getClassLoader());
			this.classes = classes;
		}

		@Override
		protected Class<?> findClass(String name) throws ClassNotFoundException {
			byte[] bytes = this.classes.get(name.replace('.', '/'));
			if (bytes == null) {
				throw new ClassNotFoundException(name);
			}
			return defineClass(name, bytes, 0, bytes.length);
		}

	}

}
