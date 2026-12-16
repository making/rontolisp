package am.ik.rontolisp.java;

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.attribute.CodeAttribute;
import java.lang.classfile.attribute.ConstantValueAttribute;
import java.lang.classfile.attribute.InnerClassInfo;
import java.lang.classfile.attribute.StackMapFrameInfo;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.instruction.ArrayLoadInstruction;
import java.lang.classfile.instruction.ArrayStoreInstruction;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ConvertInstruction;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.IncrementInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.LookupSwitchInstruction;
import java.lang.classfile.instruction.NewMultiArrayInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.NewPrimitiveArrayInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.NopInstruction;
import java.lang.classfile.instruction.OperatorInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.classfile.instruction.ThrowInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * Java source of a class no source declares, read from its class file: what a class
 * generator wrote where the program was built -- Spring's AOT engine writes the CGLIB
 * subclass of a proxied {@code @Configuration} and the two classes its method proxies
 * index -- written as the source of a class of the same name, members and behaviour,
 * which the program's other classes are lowered with. Its code is read as the
 * instructions say (the Java Virtual Machine Specification, chapters 4 and 6): each value
 * the operand stack holds is an expression until a statement could change what it
 * answers, a value the stack carries from one block of code to another is a variable, the
 * type of each at the start of a block is the {@code StackMapTable}'s, a jump is a
 * {@code break} out of a labelled block ending where it lands and a range of an exception
 * handler a {@code try}. A class file holding what this does not read -- a loop,
 * {@code invokedynamic}, a monitor, a subroutine, an interface -- is refused by what it
 * holds; one of a class nested in another is no class of its name, the other's source
 * declaring it.
 * <p>
 * What source cannot say a class file can is said otherwise: a static field written
 * outside the class's initializer is not {@code final}; a bridge to a method of the same
 * parameters is left out, the method overriding as source writes it; a call of a method
 * no class above declares is the link error a JVM throws where it runs it; a parameter is
 * named {@code arg0}, {@code arg1} .. as reflection names one a class file keeps no name
 * of. Generic signatures and annotations are not read.
 */
final class JavaClassFiles {

	/** What the translation asks of the classes of the program and its libraries. */
	interface Classes {

		/**
		 * The name source spells a class by -- its canonical name, {@code a.B.C} for the
		 * binary {@code a.B$C} --, or {@code null} for a class nobody has.
		 * @param binaryName the class's binary name ({@code a.B$C})
		 */
		@Nullable String sourceName(String binaryName);

		/**
		 * Whether a value of one class is a value of another.
		 * @param from the binary name of the value's class
		 * @param to the binary name of the class it is to be
		 */
		boolean isAssignable(String from, String to);

		/**
		 * Whether a method resolves from a class (JVMS 5.4.3.3, 5.4.3.4): the class or a
		 * class or interface above it declares one of the name and descriptor. A class
		 * whose members are not all known answers that it does.
		 * @param owner the binary name of the class the instruction names
		 * @param name the method's name
		 * @param descriptor the method's descriptor ({@code (I)V})
		 */
		boolean resolves(String owner, String name, String descriptor);

	}

	/** A class file holding what the translation does not read. */
	static final class Refused extends RuntimeException {

		private static final long serialVersionUID = 1L;

		Refused(String message) {
			super(message);
		}

	}

	/** The type of {@code null}. */
	private static final String NULL = "null";

	private static final String OBJECT = "Ljava/lang/Object;";

	private static final String THROWABLE = "Ljava/lang/Throwable;";

	/** The token of {@code this} before a constructor has called its superclass's. */
	private static final String UNINITIALIZED_THIS = "UT";

	private final ClassModel model;

	private final Classes classes;

	/** The class's internal name ({@code a/B}). */
	private final String self;

	private final String superName;

	/**
	 * Internal names to the names source spells them by, from the InnerClasses attribute.
	 */
	private final Map<String, String> spelled = new HashMap<>();

	/** The fields of the class that are written outside their initializer. */
	private final Set<String> writtenOutside = new HashSet<>();

	private JavaClassFiles(ClassModel model, Classes classes) {
		this.model = model;
		this.classes = classes;
		this.self = model.thisClass().asInternalName();
		this.superName = model.superclass().map(ClassEntry::asInternalName).orElse("java/lang/Object");
		model.findAttribute(Attributes.innerClasses()).ifPresent(inner -> {
			for (InnerClassInfo info : inner.classes()) {
				if (info.outerClass().isPresent() && info.innerName().isPresent()) {
					this.spelled.put(info.innerClass().asInternalName(),
							info.outerClass().get().asInternalName() + "." + info.innerName().get().stringValue());
				}
			}
		});
	}

	/**
	 * The Java source of the class a class file holds.
	 * @param bytes the class file
	 * @param classes the classes it names
	 * @return a compilation unit declaring the class; {@code null} for a class nested in
	 * another, whose source is the other's: no top-level class has its name
	 * @throws Refused where the class file holds what is not read
	 */
	static @Nullable String source(byte[] bytes, Classes classes) {
		ClassModel model;
		try {
			// a FastClass's indexes in one order, whichever its generator wrote
			model = ClassFile.of().parse(JavaFastClassFiles.canonical(bytes));
		}
		catch (IllegalArgumentException ex) {
			throw new Refused("it is no class file a JVM reads: " + ex.getMessage());
		}
		return new JavaClassFiles(model, classes).source();
	}

	private @Nullable String source() {
		if (this.spelled.containsKey(this.self)) {
			return null;
		}
		int flags = this.model.flags().flagsMask();
		if ((flags
				& (ClassFile.ACC_INTERFACE | ClassFile.ACC_ANNOTATION | ClassFile.ACC_ENUM | ClassFile.ACC_MODULE)) != 0
				|| this.model.findAttribute(Attributes.record()).isPresent()) {
			throw new Refused("it declares an interface, an enum, a record or a module, which no class generator "
					+ "this reads writes");
		}
		for (MethodModel method : this.model.methods()) {
			String name = method.methodName().stringValue();
			method.code().ifPresent(code -> {
				for (CodeElement element : code) {
					if (element instanceof FieldInstruction field && field.owner().asInternalName().equals(this.self)
							&& ((field.opcode() == Opcode.PUTSTATIC && !name.equals("<clinit>"))
									|| (field.opcode() == Opcode.PUTFIELD && !name.equals("<init>")))) {
						this.writtenOutside.add(field.name().stringValue());
					}
				}
			});
		}
		StringBuilder out = new StringBuilder();
		int slash = this.self.lastIndexOf('/');
		if (slash > 0) {
			out.append("package ").append(this.self.substring(0, slash).replace('/', '.')).append(";\n\n");
		}
		out.append(modifiers(flags & (ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_ABSTRACT)))
			.append("class ")
			.append(this.self.substring(slash + 1));
		if (!this.superName.equals("java/lang/Object")) {
			out.append(" extends ").append(className(this.superName));
		}
		for (int i = 0; i < this.model.interfaces().size(); i++) {
			out.append(i == 0 ? " implements " : ", ")
				.append(className(this.model.interfaces().get(i).asInternalName()));
		}
		out.append(" {\n");
		for (FieldModel field : this.model.fields()) {
			int fieldFlags = field.flags().flagsMask()
					& (ClassFile.ACC_PUBLIC | ClassFile.ACC_PRIVATE | ClassFile.ACC_PROTECTED | ClassFile.ACC_STATIC
							| ClassFile.ACC_FINAL | ClassFile.ACC_VOLATILE | ClassFile.ACC_TRANSIENT);
			String name = field.fieldName().stringValue();
			if (this.writtenOutside.contains(name)) {
				fieldFlags &= ~ClassFile.ACC_FINAL;
			}
			String type = field.fieldType().stringValue();
			out.append('\n').append(modifiers(fieldFlags)).append(type(type)).append(' ').append(name);
			Optional<ConstantValueAttribute> constant = field.findAttribute(Attributes.constantValue());
			if (constant.isPresent()) {
				out.append(" = ").append(literal(constant.get().constant().constantValue(), type));
			}
			out.append(";\n");
		}
		// a bridge to a method of the same parameters, which differs in what it returns
		// alone, is what source writes as that method overriding with a narrower answer
		Set<String> declared = new HashSet<>();
		for (MethodModel method : this.model.methods()) {
			if ((method.flags().flagsMask() & ClassFile.ACC_BRIDGE) == 0) {
				declared.add(parameters(method));
			}
		}
		for (MethodModel method : this.model.methods()) {
			if ((method.flags().flagsMask() & ClassFile.ACC_BRIDGE) != 0 && declared.contains(parameters(method))) {
				continue;
			}
			out.append('\n').append(new Method(method).source());
		}
		return out.append("}\n").toString();
	}

	/** A method's name and the parameters of its descriptor ({@code get()}). */
	private static String parameters(MethodModel method) {
		String descriptor = method.methodType().stringValue();
		return method.methodName().stringValue() + descriptor.substring(0, descriptor.indexOf(')') + 1);
	}

	// the names and types source spells

	private String className(String internal) {
		if (internal.startsWith("[")) {
			return type(internal);
		}
		String nested = this.spelled.get(internal);
		if (nested != null) {
			int dot = nested.lastIndexOf('.');
			return className(nested.substring(0, dot)) + nested.substring(dot);
		}
		if (internal.indexOf('$') >= 0 && !internal.equals(this.self)) {
			String name = this.classes.sourceName(internal.replace('/', '.'));
			if (name != null) {
				return name;
			}
		}
		return internal.replace('/', '.');
	}

	private String type(String descriptor) {
		return switch (descriptor.charAt(0)) {
			case 'Z' -> "boolean";
			case 'B' -> "byte";
			case 'C' -> "char";
			case 'S' -> "short";
			case 'I' -> "int";
			case 'J' -> "long";
			case 'F' -> "float";
			case 'D' -> "double";
			case 'V' -> "void";
			case '[' -> type(descriptor.substring(1)) + "[]";
			case 'L' -> className(descriptor.substring(1, descriptor.length() - 1));
			default -> throw new Refused("it holds the type " + descriptor);
		};
	}

	private static String modifiers(int flags) {
		StringBuilder out = new StringBuilder();
		if ((flags & ClassFile.ACC_PUBLIC) != 0) {
			out.append("public ");
		}
		if ((flags & ClassFile.ACC_PROTECTED) != 0) {
			out.append("protected ");
		}
		if ((flags & ClassFile.ACC_PRIVATE) != 0) {
			out.append("private ");
		}
		if ((flags & ClassFile.ACC_ABSTRACT) != 0) {
			out.append("abstract ");
		}
		if ((flags & ClassFile.ACC_STATIC) != 0) {
			out.append("static ");
		}
		if ((flags & ClassFile.ACC_FINAL) != 0) {
			out.append("final ");
		}
		if ((flags & ClassFile.ACC_VOLATILE) != 0) {
			out.append("volatile ");
		}
		if ((flags & ClassFile.ACC_TRANSIENT) != 0) {
			out.append("transient ");
		}
		return out.toString();
	}

	/**
	 * A value of a map or an entry the translation has made before it asks: one it has
	 * not is a class file it does not read.
	 */
	private static <K, V> V known(Map<K, V> map, K key) {
		V value = map.get(key);
		if (value == null) {
			throw new Refused("its code holds what the translation has no record of at " + key);
		}
		return value;
	}

	private static <V> V present(@Nullable V value, Object key) {
		if (value == null) {
			throw new Refused("its code holds what the translation has no record of at " + key);
		}
		return value;
	}

	private static boolean isReference(String descriptor) {
		return descriptor.startsWith("L") || descriptor.startsWith("[") || descriptor.equals(NULL);
	}

	/**
	 * The internal name of a reference type's descriptor: an array's descriptor as it is.
	 */
	private static String internal(String descriptor) {
		return descriptor.startsWith("L") ? descriptor.substring(1, descriptor.length() - 1) : descriptor;
	}

	/** The descriptor of a class an instruction names by its internal name. */
	private static String descriptorOf(String internal) {
		return internal.startsWith("[") ? internal : "L" + internal + ";";
	}

	/**
	 * Whether a value of one type is a value of another, as source assigns it with no
	 * cast.
	 */
	private boolean isAssignable(String from, String to) {
		if (from.equals(to)) {
			return true;
		}
		if (from.equals(NULL)) {
			return isReference(to);
		}
		if (!isReference(from) || !isReference(to)) {
			return false;
		}
		if (to.equals(OBJECT)) {
			return true;
		}
		if (from.startsWith("[")) {
			if (to.equals("Ljava/lang/Cloneable;") || to.equals("Ljava/io/Serializable;")) {
				return true;
			}
			return to.startsWith("[") && isReference(from.substring(1))
					&& isAssignable(from.substring(1), to.substring(1));
		}
		if (to.startsWith("[")) {
			return false;
		}
		if (internal(to).equals(this.self)) {
			// no class is under one not yet declared
			return false;
		}
		if (internal(from).equals(this.self)) {
			if (isAssignable(descriptorOf(this.superName), to)) {
				return true;
			}
			for (ClassEntry each : this.model.interfaces()) {
				if (isAssignable(descriptorOf(each.asInternalName()), to)) {
					return true;
				}
			}
			return false;
		}
		return this.classes.isAssignable(internal(from).replace('/', '.'), internal(to).replace('/', '.'));
	}

	/**
	 * The kind of a value's slot or variable: {@code I}, {@code J}, {@code F}, {@code D},
	 * {@code A}.
	 */
	private static String kind(String descriptor) {
		return switch (descriptor.charAt(0)) {
			case 'Z', 'B', 'C', 'S', 'I' -> "I";
			case 'J' -> "J";
			case 'F' -> "F";
			case 'D' -> "D";
			default -> "A";
		};
	}

	/** How many slots or stack entries a value of a type takes. */
	private static int size(String descriptor) {
		return descriptor.equals("J") || descriptor.equals("D") ? 2 : 1;
	}

	/** The type of a variable holding values of two types. */
	private String join(String a, String b) {
		if (a.equals(b) || b.equals(NULL)) {
			return a;
		}
		if (a.equals(NULL)) {
			return b;
		}
		if (!isReference(a)) {
			return a.equals("I") || b.equals("I") ? "I" : a;
		}
		if (isAssignable(b, a)) {
			return a;
		}
		if (isAssignable(a, b)) {
			return b;
		}
		return OBJECT;
	}

	private String literal(ConstantDesc value, String descriptor) {
		return switch (value) {
			case Integer i -> switch (descriptor) {
				case "Z" -> i != 0 ? "true" : "false";
				case "C" -> "(char) " + i;
				case "B" -> "(byte) " + i;
				case "S" -> "(short) " + i;
				default -> i == Integer.MIN_VALUE ? "(-2147483647 - 1)" : i < 0 ? "(" + i + ")" : i.toString();
			};
			case Long l -> l == Long.MIN_VALUE ? "(-9223372036854775807L - 1L)" : l < 0 ? "(" + l + "L)" : l + "L";
			case Float f -> Float.isNaN(f) || Float.isInfinite(f)
					? "java.lang.Float.intBitsToFloat(" + Float.floatToRawIntBits(f) + ")" : "(" + f + "f)";
			case Double d -> Double.isNaN(d) || Double.isInfinite(d)
					? "java.lang.Double.longBitsToDouble(" + Double.doubleToRawLongBits(d) + "L)" : "(" + d + ")";
			case String s -> quote(s);
			case ClassDesc c -> type(c.descriptorString()) + ".class";
			default -> throw new Refused("it holds the constant " + value);
		};
	}

	private static String quote(String s) {
		StringBuilder out = new StringBuilder("\"");
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			switch (c) {
				case '"' -> out.append("\\\"");
				case '\\' -> out.append("\\\\");
				case '\n' -> out.append("\\n");
				case '\r' -> out.append("\\r");
				case '\t' -> out.append("\\t");
				default -> {
					if (c < 0x20 || c > 0x7e) {
						out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
					}
					else {
						out.append(c);
					}
				}
			}
		}
		return out.append('"').toString();
	}

	/**
	 * A value of the operand stack: its source, its type (a descriptor, {@link #NULL}, or
	 * the token of an object no constructor has initialized), whether it may be read
	 * again or later for the same answer, whether its source is a statement when its
	 * answer is dropped, the variable it reads, and the offset of the {@code new} that
	 * made an uninitialized object.
	 */
	private record Value(@Nullable String text, String type, boolean simple, boolean statement,
			@Nullable String variable, int made) {

		static Value constant(String text, String type) {
			return new Value(text, type, true, false, null, -1);
		}

		static Value read(String variable, String type) {
			return new Value(variable, type, true, false, variable, -1);
		}

		static Value of(String text, String type) {
			return new Value(text, type, false, false, null, -1);
		}

		static Value call(String text, String type) {
			return new Value(text, type, false, true, null, -1);
		}

		static Value uninitialized(int made, String type) {
			return new Value(null, type, true, false, null, made);
		}

		static Value uninitializedThis() {
			return new Value(null, UNINITIALIZED_THIS, true, false, null, -2);
		}

		boolean isUninitialized() {
			return this.made != -1;
		}

		String source() {
			if (this.text == null) {
				throw new Refused("it uses an object no constructor initialized");
			}
			return this.text;
		}

	}

	/** How a block of code ends. */
	private sealed interface End {

	}

	/** A jump. */
	private record Jump(int target) implements End {

	}

	/** A jump where a condition holds; the block after it otherwise. */
	private record Branch(String condition, int target) implements End {

	}

	/** A jump by a key's value. */
	private record Switch(String key, Map<Integer, Integer> cases, int fallback) implements End {

	}

	/** A {@code return} or a {@code throw}. */
	private record Exit(String statement) implements End {

	}

	/** One method of the class. */
	private final class Method {

		private final MethodModel method;

		private final String name;

		private final boolean isStatic;

		private final List<String> parameters = new ArrayList<>();

		private final String returns;

		/** Each parameter's slot to its variable. */
		private final Map<Integer, String> parameterNames = new HashMap<>();

		private final Map<Integer, String> parameterTypes = new HashMap<>();

		/** The variables the body declares at its top, by name: their types. */
		private final Map<String, String> declared = new LinkedHashMap<>();

		private int temporaries;

		Method(MethodModel method) {
			this.method = method;
			this.name = method.methodName().stringValue();
			this.isStatic = (method.flags().flagsMask() & ClassFile.ACC_STATIC) != 0;
			MethodTypeDesc type = MethodTypeDesc.ofDescriptor(method.methodType().stringValue());
			int slot = this.isStatic ? 0 : 1;
			for (int i = 0; i < type.parameterCount(); i++) {
				String parameter = type.parameterType(i).descriptorString();
				this.parameters.add(parameter);
				this.parameterNames.put(slot, "arg" + i);
				this.parameterTypes.put(slot, parameter);
				slot += size(parameter);
			}
			this.returns = type.returnType().descriptorString();
		}

		String source() {
			int flags = this.method.flags().flagsMask();
			if ((flags & (ClassFile.ACC_NATIVE | ClassFile.ACC_SYNCHRONIZED)) != 0) {
				throw new Refused(this.name + " is native or synchronized");
			}
			StringBuilder out = new StringBuilder();
			if (this.name.equals("<clinit>")) {
				out.append("static");
			}
			else {
				out.append(modifiers(flags & (ClassFile.ACC_PUBLIC | ClassFile.ACC_PRIVATE | ClassFile.ACC_PROTECTED
						| ClassFile.ACC_STATIC | ClassFile.ACC_FINAL | ClassFile.ACC_ABSTRACT)));
				if (this.name.equals("<init>")) {
					out.append(JavaClassFiles.this.self.substring(JavaClassFiles.this.self.lastIndexOf('/') + 1));
				}
				else {
					out.append(type(this.returns)).append(' ').append(this.name);
				}
				boolean varargs = (flags & ClassFile.ACC_VARARGS) != 0;
				out.append('(');
				for (int i = 0; i < this.parameters.size(); i++) {
					String parameter = type(this.parameters.get(i));
					if (varargs && i == this.parameters.size() - 1) {
						parameter = parameter.substring(0, parameter.length() - 2) + "...";
					}
					out.append(i == 0 ? "" : ", ").append(parameter).append(" arg").append(i);
				}
				out.append(')');
				this.method.findAttribute(Attributes.exceptions()).ifPresent(exceptions -> {
					for (int i = 0; i < exceptions.exceptions().size(); i++) {
						out.append(i == 0 ? " throws " : ", ")
							.append(className(exceptions.exceptions().get(i).asInternalName()));
					}
				});
			}
			Optional<CodeModel> code = this.method.code();
			if (code.isEmpty()) {
				return out.append(";\n").toString();
			}
			// read twice: a variable's type is what every value it holds is, which the
			// first reading finds and the second declares it as from its first use
			Body reading = new Body((CodeAttribute) code.get());
			reading.statements();
			this.declared.clear();
			this.temporaries = 0;
			List<String> body = new Body((CodeAttribute) code.get(), reading).statements();
			if (this.name.equals("<clinit>")) {
				body = initializer(body);
			}
			out.append(" {\n");
			// a constructor calls the one above before it declares anything
			int first = 0;
			if (this.name.equals("<init>") && !body.isEmpty()
					&& (body.get(0).startsWith("super(") || body.get(0).startsWith("this("))) {
				out.append(body.get(0)).append('\n');
				first = 1;
			}
			for (Map.Entry<String, String> variable : this.declared.entrySet()) {
				out.append(type(variable.getValue())).append(' ').append(variable.getKey()).append(";\n");
			}
			body.subList(first, body.size()).forEach(line -> out.append(line).append('\n'));
			return out.append("}\n").toString();
		}

		/**
		 * A static initializer's body: no {@code return} stands in an initializer, so one
		 * at the end is left out and one before it leaves a block the body is.
		 */
		private List<String> initializer(List<String> body) {
			List<String> lines = new ArrayList<>(body);
			if (!lines.isEmpty() && lines.get(lines.size() - 1).equals("return;")) {
				lines.remove(lines.size() - 1);
			}
			if (lines.stream().noneMatch(line -> line.equals("return;"))) {
				return lines;
			}
			List<String> wrapped = new ArrayList<>();
			wrapped.add("initializer: {");
			lines.forEach(line -> wrapped.add(line.equals("return;") ? "break initializer;" : line));
			wrapped.add("}");
			return wrapped;
		}

		/** The variable of a slot holding a value of a kind. */
		String local(int slot, String kind) {
			if (!this.isStatic && slot == 0 && kind.equals("A")) {
				return "this";
			}
			String parameter = this.parameterNames.get(slot);
			String type = this.parameterTypes.get(slot);
			if (parameter != null && type != null && kind(type).equals(kind)) {
				return parameter;
			}
			return "l" + slot + kind.toLowerCase(Locale.ROOT);
		}

		/** The type of a variable as it is declared. */
		String declaredType(String variable) {
			if (variable.equals("this")) {
				return descriptorOf(JavaClassFiles.this.self);
			}
			for (Map.Entry<Integer, String> parameter : this.parameterNames.entrySet()) {
				if (parameter.getValue().equals(variable)) {
					return known(this.parameterTypes, parameter.getKey());
				}
			}
			return known(this.declared, variable);
		}

		/** A variable of the body's own, of a type. */
		String temporary(String type) {
			String variable = "t" + this.temporaries++;
			this.declared.put(variable, type.equals(NULL) ? OBJECT : type);
			return variable;
		}

		/** The code of the method. */
		private final class Body {

			private final CodeAttribute code;

			/** Each instruction by its offset. */
			private final TreeMap<Integer, Instruction> instructions = new TreeMap<>();

			private final Map<Label, Integer> labels = new HashMap<>();

			/** Each frame of the {@code StackMapTable} by the offset it is at. */
			private final TreeMap<Integer, StackMapFrameInfo> frames = new TreeMap<>();

			private final List<ExceptionCatch> catches = new ArrayList<>();

			/** Where each block starts. */
			private final TreeSet<Integer> starts = new TreeSet<>();

			/** The class each {@code new} makes, by its offset. */
			private final Map<Integer, String> made = new HashMap<>();

			/** Each variable of a value the stack carries between blocks: its type. */
			private final Map<String, String> carried = new HashMap<>();

			/** The reference types the stack carries at each depth, each a variable. */
			private final Map<Integer, List<String>> carriedTypes = new HashMap<>();

			/** Each variable of a slot: the types it holds. */
			private final Map<String, Set<String>> slotTypes = new HashMap<>();

			Body(CodeAttribute code) {
				this(code, null);
			}

			/**
			 * @param before a reading of the same code before, whose variables' types
			 * this one starts from
			 */
			Body(CodeAttribute code, @Nullable Body before) {
				if (before != null) {
					this.carried.putAll(before.carried);
					before.carriedTypes.forEach((depth, types) -> this.carriedTypes.put(depth, new ArrayList<>(types)));
					before.slotTypes
						.forEach((variable, types) -> this.slotTypes.put(variable, new LinkedHashSet<>(types)));
				}
				this.code = code;
				int offset = 0;
				for (CodeElement element : code) {
					switch (element) {
						case LabelTarget target -> this.labels.put(target.label(), offset);
						case ExceptionCatch handler -> this.catches.add(handler);
						case Instruction instruction -> {
							this.instructions.put(offset, instruction);
							if (instruction instanceof NewObjectInstruction object) {
								this.made.put(offset, object.className().asInternalName());
							}
							offset += instruction.sizeInBytes();
						}
						default -> {
						}
					}
				}
				code.findAttribute(Attributes.stackMapTable()).ifPresent(table -> {
					for (StackMapFrameInfo frame : table.entries()) {
						this.frames.put(at(frame.target()), frame);
					}
				});
			}

			int at(Label label) {
				Integer offset = this.labels.get(label);
				return offset != null ? offset : this.code.labelToBci(label);
			}

			List<String> statements() {
				// a range no instruction of which throws hands its handler nothing:
				// javac's
				// that a handler of a finally block starts in, which is no loop
				this.catches.removeIf(handler -> this.instructions.subMap(at(handler.tryStart()), at(handler.tryEnd()))
					.values()
					.stream()
					.noneMatch(Body::throwing));
				this.starts.add(0);
				for (Map.Entry<Integer, Instruction> entry : this.instructions.entrySet()) {
					Instruction instruction = entry.getValue();
					int next = entry.getKey() + instruction.sizeInBytes();
					switch (instruction) {
						case BranchInstruction branch -> {
							this.starts.add(at(branch.target()));
							this.starts.add(next);
						}
						case TableSwitchInstruction table -> {
							this.starts.add(at(table.defaultTarget()));
							table.cases().forEach(each -> this.starts.add(at(each.target())));
							this.starts.add(next);
						}
						case LookupSwitchInstruction lookup -> {
							this.starts.add(at(lookup.defaultTarget()));
							lookup.cases().forEach(each -> this.starts.add(at(each.target())));
							this.starts.add(next);
						}
						case ReturnInstruction r -> this.starts.add(next);
						case ThrowInstruction t -> this.starts.add(next);
						default -> {
						}
					}
				}
				for (ExceptionCatch handler : this.catches) {
					this.starts.add(at(handler.tryStart()));
					this.starts.add(at(handler.tryEnd()));
					this.starts.add(at(handler.handler()));
				}
				int length = this.code.codeLength();
				this.starts.removeIf(start -> start >= length);
				// the blocks some path reaches, in the order of their offsets
				Set<Integer> reached = new TreeSet<>();
				Deque<Integer> pending = new ArrayDeque<>(List.of(0));
				while (!pending.isEmpty()) {
					int block = pending.pop();
					if (!reached.add(block)) {
						continue;
					}
					successors(block).forEach(pending::push);
					for (ExceptionCatch handler : this.catches) {
						if (block >= at(handler.tryStart()) && block < at(handler.tryEnd())) {
							pending.push(at(handler.handler()));
						}
					}
				}
				List<Integer> blocks = new ArrayList<>(reached);
				for (int block : blocks) {
					for (int successor : successors(block)) {
						if (successor <= block) {
							throw new Refused(Method.this.name + " holds a loop");
						}
					}
				}
				for (StackMapFrameInfo frame : this.frames.values()) {
					List<String> stack = types(frame.stack());
					for (int depth = 0; depth < stack.size(); depth++) {
						if (!stack.get(depth).startsWith("U")) {
							carry(depth, stack.get(depth));
						}
					}
				}
				Map<Integer, Run> runs = new HashMap<>();
				State previous = null;
				for (int block : blocks) {
					Run run = run(block, entry(block, previous));
					runs.put(block, run);
					previous = run.exit();
				}
				return structure(blocks, runs);
			}

			/**
			 * Whether an instruction may throw (JVMS 6.5): a call, a field, an array, an
			 * object made, a cast, a division, a {@code throw} -- what no local,
			 * constant, operand stack instruction, comparison or jump does.
			 */
			static boolean throwing(Instruction instruction) {
				return switch (instruction) {
					case LoadInstruction load -> false;
					case StoreInstruction store -> false;
					case IncrementInstruction increment -> false;
					case ConstantInstruction constant -> false;
					case StackInstruction stack -> false;
					case ConvertInstruction convert -> false;
					case BranchInstruction branch -> false;
					case TableSwitchInstruction table -> false;
					case LookupSwitchInstruction lookup -> false;
					case NopInstruction nop -> false;
					case OperatorInstruction operator -> switch (operator.opcode()) {
						case IDIV, IREM, LDIV, LREM, ARRAYLENGTH -> true;
						default -> false;
					};
					default -> true;
				};
			}

			/** The blocks a block goes on to, an exception's handler not counted. */
			List<Integer> successors(int block) {
				Integer next = this.starts.higher(block);
				Map.Entry<Integer, Instruction> lastEntry = present(
						this.instructions.lowerEntry(next == null ? this.code.codeLength() : next), block);
				int last = lastEntry.getKey();
				Instruction instruction = lastEntry.getValue();
				int after = last + instruction.sizeInBytes();
				List<Integer> out = new ArrayList<>();
				switch (instruction) {
					case BranchInstruction branch -> {
						out.add(at(branch.target()));
						if (branch.opcode() != Opcode.GOTO && branch.opcode() != Opcode.GOTO_W) {
							out.add(after);
						}
					}
					case TableSwitchInstruction table -> {
						out.add(at(table.defaultTarget()));
						table.cases().forEach(each -> out.add(at(each.target())));
					}
					case LookupSwitchInstruction lookup -> {
						out.add(at(lookup.defaultTarget()));
						lookup.cases().forEach(each -> out.add(at(each.target())));
					}
					case ReturnInstruction r -> {
					}
					case ThrowInstruction t -> {
					}
					default -> out.add(after);
				}
				return out;
			}

			/**
			 * A frame's types as descriptors: {@code U<offset>} an object no constructor
			 * initialized.
			 */
			List<String> types(List<StackMapFrameInfo.VerificationTypeInfo> infos) {
				List<String> out = new ArrayList<>();
				for (StackMapFrameInfo.VerificationTypeInfo info : infos) {
					out.add(switch (info) {
						case StackMapFrameInfo.ObjectVerificationTypeInfo object ->
							descriptorOf(object.className().asInternalName());
						case StackMapFrameInfo.UninitializedVerificationTypeInfo object -> "U" + at(object.newTarget());
						case StackMapFrameInfo.SimpleVerificationTypeInfo simple -> switch (simple) {
							case TOP -> "T";
							case INTEGER -> "I";
							case FLOAT -> "F";
							case LONG -> "J";
							case DOUBLE -> "D";
							case NULL -> NULL;
							case UNINITIALIZED_THIS -> UNINITIALIZED_THIS;
						};
					});
				}
				return out;
			}

			/** The variable a value of a type the stack carries at a depth is held in. */
			String carrier(int depth, String type) {
				String kind = kind(type);
				if (!kind.equals("A")) {
					return "s" + depth + kind.toLowerCase(Locale.ROOT);
				}
				List<String> types = this.carriedTypes.computeIfAbsent(depth, key -> new ArrayList<>());
				String key = type.equals(NULL) ? OBJECT : type;
				int index = types.indexOf(key);
				if (index < 0) {
					types.add(key);
					index = types.size() - 1;
				}
				return "s" + depth + "a" + index;
			}

			/** Declares the variable of a value the stack carries; answers it. */
			String carry(int depth, String type) {
				String variable = carrier(depth, type);
				String known = this.carried.get(variable);
				this.carried.put(variable, known == null ? (type.equals(NULL) ? OBJECT : type) : join(known, type));
				return variable;
			}

			/** What a block starts with: the stack and each slot's type. */
			record State(List<Value> stack, Map<Integer, String> slots) {

			}

			State entry(int block, @Nullable State previous) {
				if (block == 0) {
					Map<Integer, String> slots = new HashMap<>(Method.this.parameterTypes);
					if (!Method.this.isStatic) {
						slots.put(0, Method.this.name.equals("<init>") ? UNINITIALIZED_THIS
								: descriptorOf(JavaClassFiles.this.self));
					}
					return new State(List.of(), slots);
				}
				StackMapFrameInfo frame = this.frames.get(block);
				if (frame == null) {
					// reached from the block before it alone, which carries what it holds
					if (previous == null) {
						throw new Refused(Method.this.name + " has a block of code no frame describes");
					}
					List<Value> stack = new ArrayList<>();
					for (int depth = 0; depth < previous.stack().size(); depth++) {
						Value value = previous.stack().get(depth);
						stack.add(value.isUninitialized() ? value : Value.read(carrier(depth, value.type()),
								known(this.carried, carrier(depth, value.type()))));
					}
					return new State(stack, previous.slots());
				}
				Map<Integer, String> slots = new HashMap<>();
				int slot = 0;
				for (String type : types(frame.locals())) {
					if (!type.equals("T")) {
						slots.put(slot, type);
					}
					slot += size(type);
				}
				List<Value> stack = new ArrayList<>();
				List<String> types = types(frame.stack());
				for (int depth = 0; depth < types.size(); depth++) {
					String type = types.get(depth);
					if (type.equals(UNINITIALIZED_THIS)) {
						stack.add(Value.uninitializedThis());
					}
					else if (type.startsWith("U")) {
						int made = Integer.parseInt(type.substring(1));
						stack.add(Value.uninitialized(made, descriptorOf(known(this.made, made))));
					}
					else {
						String variable = carrier(depth, type);
						stack.add(read(variable, known(this.carried, variable), type));
					}
				}
				return new State(stack, slots);
			}

			/** A read of a variable declared of one type holding a value of another. */
			Value read(String variable, String declared, String holds) {
				if (holds.equals(NULL) || holds.equals(declared) || isAssignable(declared, holds)
						|| (!isReference(declared) && !isReference(holds) && kind(declared).equals(kind(holds)))) {
					// the StackMapTable writes a boolean, byte, char or short local as an
					// int: its declared type stays what the slot holds
					return Value.read(variable, declared);
				}
				return new Value("((" + type(holds) + ") " + variable + ")", holds, true, false, variable, -1);
			}

			/**
			 * What running a block gave: its statements, how it ends, what it leaves on
			 * the stack for the blocks after it, and the variables it writes those values
			 * to before it ends.
			 */
			record Run(List<String> statements, @Nullable End end, State exit, List<String> carriedOut) {

			}

			Run run(int block, State entry) {
				Integer next = this.starts.higher(block);
				int end = next == null ? this.code.codeLength() : next;
				Step step = new Step(new ArrayList<>(entry.stack()), new HashMap<>(entry.slots()));
				End ending = null;
				for (Map.Entry<Integer, Instruction> each : this.instructions.subMap(block, end).entrySet()) {
					End ends = step.step(each.getKey(), each.getValue());
					if (ends != null) {
						ending = ends;
					}
				}
				List<String> carriedOut = new ArrayList<>();
				List<Value> exit = new ArrayList<>();
				if (!(ending instanceof Exit)) {
					step.spill();
					// the types each block after it takes the stack as: its frame's, else
					// the values'
					List<List<String>> taken = new ArrayList<>();
					for (int successor : successors(block)) {
						StackMapFrameInfo frame = this.frames.get(successor);
						taken.add(frame == null ? null : types(frame.stack()));
					}
					List<String> targets = new ArrayList<>();
					List<String> sources = new ArrayList<>();
					for (int depth = 0; depth < step.stack.size(); depth++) {
						Value value = step.stack.get(depth);
						if (value.isUninitialized()) {
							exit.add(value);
							continue;
						}
						Set<String> variables = new LinkedHashSet<>();
						for (List<String> types : taken) {
							variables.add(carry(depth, types == null ? value.type() : types.get(depth)));
						}
						if (variables.isEmpty()) {
							variables.add(carry(depth, value.type()));
						}
						exit.add(Value.read(variables.iterator().next(), value.type()));
						for (String variable : variables) {
							Method.this.declared.put(variable, known(this.carried, variable));
							if (!variable.equals(value.text())) {
								targets.add(variable);
								sources.add(coerce(value, known(this.carried, variable)));
							}
						}
					}
					// a variable another value or the ending reads is
					// written after they are held
					boolean clash = false;
					for (int i = 0; i < targets.size(); i++) {
						Pattern read = Pattern.compile("\\b" + targets.get(i) + "\\b");
						for (int j = i + 1; j < sources.size(); j++) {
							clash |= read.matcher(sources.get(j)).find();
						}
						clash |= ending != null && read.matcher(operand(ending)).find();
					}
					if (clash) {
						for (int i = 0; i < sources.size(); i++) {
							String held = temporary(known(this.carried, targets.get(i)));
							step.lines.add(held + " = " + sources.get(i) + ";");
							sources.set(i, held);
						}
						ending = step.held(ending);
					}
					for (int i = 0; i < targets.size(); i++) {
						carriedOut.add(targets.get(i) + " = " + sources.get(i) + ";");
					}
				}
				return new Run(step.lines, ending, new State(exit, step.slots), carriedOut);
			}

			/** The text an ending reads: its condition or key. */
			private static String operand(End ending) {
				return switch (ending) {
					case Branch branch -> branch.condition();
					case Switch choice -> choice.key();
					default -> "";
				};
			}

			/** The text of a value as one of a type. */
			String coerce(Value value, String to) {
				String from = value.type();
				String text = value.source();
				if (from.equals(to)) {
					return text;
				}
				if (isReference(to)) {
					return !from.equals(NULL) && isAssignable(from, to) ? text : "((" + type(to) + ") " + text + ")";
				}
				if (to.equals("Z")) {
					if (from.equals("Z")) {
						return text;
					}
					return text.equals("0") ? "false" : text.equals("1") ? "true" : "(" + text + " != 0)";
				}
				if (from.equals("Z")) {
					String number = "(" + text + " ? 1 : 0)";
					return to.equals("I") ? number : "((" + type(to) + ") " + number + ")";
				}
				if (to.equals("I") && (from.equals("B") || from.equals("S") || from.equals("C"))) {
					return text;
				}
				return "((" + type(to) + ") " + text + ")";
			}

			/** The symbolic run of a block's instructions. */
			private final class Step {

				final List<Value> stack;

				final Map<Integer, String> slots;

				final List<String> lines = new ArrayList<>();

				Step(List<Value> stack, Map<Integer, String> slots) {
					this.stack = stack;
					this.slots = slots;
				}

				Value pop() {
					if (this.stack.isEmpty()) {
						throw new Refused(Method.this.name + " takes a value from an empty stack");
					}
					return this.stack.remove(this.stack.size() - 1);
				}

				void push(Value value) {
					this.stack.add(value);
				}

				/**
				 * Holds every value not simple in a variable of its own, the deepest
				 * first.
				 */
				void spill() {
					for (int i = 0; i < this.stack.size(); i++) {
						Value value = this.stack.get(i);
						if (!value.simple()) {
							String type = value.type().equals(NULL) ? OBJECT : value.type();
							String held = temporary(type);
							this.lines.add(held + " = " + value.source() + ";");
							this.stack.set(i, Value.read(held, type));
						}
					}
				}

				/**
				 * Before a variable is written: what the stack holds is read first, a
				 * read of the variable into a variable of its own.
				 */
				void writing(String variable) {
					spill();
					for (int i = 0; i < this.stack.size(); i++) {
						Value held = this.stack.get(i);
						if (variable.equals(held.variable())) {
							String copy = temporary(held.type());
							this.lines.add(copy + " = " + held.source() + ";");
							this.stack.set(i, Value.read(copy, held.type()));
						}
					}
				}

				/** A value read once: one not simple held in a variable of its own. */
				Value once(Value value) {
					if (value.simple()) {
						return value;
					}
					String held = temporary(value.type());
					this.lines.add(held + " = " + value.source() + ";");
					return Value.read(held, value.type());
				}

				/** A statement, after what the stack holds that it could change. */
				void statement(String line) {
					spill();
					this.lines.add(line);
				}

				/** The ending reading its condition or key from a variable of its own. */
				@Nullable End held(@Nullable End ending) {
					return switch (ending) {
						case Branch branch -> {
							String held = temporary("Z");
							this.lines.add(held + " = " + branch.condition() + ";");
							yield new Branch(held, branch.target());
						}
						case Switch choice -> {
							String held = temporary("I");
							this.lines.add(held + " = " + choice.key() + ";");
							yield new Switch(held, choice.cases(), choice.fallback());
						}
						case null, default -> ending;
					};
				}

				String slotType(int slot) {
					String type = this.slots.get(slot);
					if (type == null) {
						throw new Refused(Method.this.name + " reads a slot holding nothing");
					}
					return type;
				}

				/** The variable of a slot holding a value of a type, declared. */
				String slotVariable(int slot, String type) {
					String variable = local(slot, kind(type));
					if (variable.equals("this") || Method.this.parameterNames.containsValue(variable)) {
						return variable;
					}
					Set<String> types = Body.this.slotTypes.computeIfAbsent(variable, key -> new LinkedHashSet<>());
					types.add(type.equals(NULL) ? OBJECT : type);
					String declared = null;
					for (String each : types) {
						declared = declared == null ? each : join(declared, each);
					}
					Method.this.declared.put(variable, declared);
					return variable;
				}

				@Nullable End step(int offset, Instruction instruction) {
					switch (instruction) {
						case LoadInstruction load -> {
							String type = slotType(load.slot());
							if (type.equals(UNINITIALIZED_THIS)) {
								push(Value.uninitializedThis());
							}
							else {
								String variable = slotVariable(load.slot(), type);
								push(read(variable, declaredType(variable), type));
							}
						}
						case StoreInstruction store -> {
							Value value = pop();
							String type = value.type();
							if (type.equals(NULL)) {
								type = OBJECT;
							}
							else if (store.typeKind() == TypeKind.INT && !type.equals("Z")) {
								type = "I";
							}
							this.slots.put(store.slot(), type);
							String variable = slotVariable(store.slot(), type);
							writing(variable);
							this.lines.add(variable + " = " + coerce(value, declaredType(variable)) + ";");
						}
						case IncrementInstruction increment -> {
							String variable = slotVariable(increment.slot(), "I");
							writing(variable);
							this.lines.add(variable + " += " + increment.constant() + ";");
						}
						case ConstantInstruction constant -> push(constant(constant));
						case FieldInstruction field -> field(field);
						case InvokeInstruction invoke -> invoke(invoke);
						case NewObjectInstruction object ->
							push(Value.uninitialized(offset, descriptorOf(object.className().asInternalName())));
						case NewReferenceArrayInstruction array -> {
							Value count = pop();
							String component = descriptorOf(array.componentType().asInternalName());
							push(Value.of("new " + newArray(component, coerce(count, "I")), "[" + component));
						}
						case NewPrimitiveArrayInstruction array -> {
							Value count = pop();
							String component = array.typeKind().upperBound().descriptorString();
							push(Value.of("new " + newArray(component, coerce(count, "I")), "[" + component));
						}
						case NewMultiArrayInstruction array -> {
							List<String> counts = new ArrayList<>();
							for (int i = 0; i < array.dimensions(); i++) {
								counts.add(0, coerce(pop(), "I"));
							}
							String type = descriptorOf(array.arrayType().asInternalName());
							String base = type;
							while (base.startsWith("[")) {
								base = base.substring(1);
							}
							StringBuilder made = new StringBuilder("new ").append(type(base));
							counts.forEach(count -> made.append('[').append(count).append(']'));
							made.append("[]".repeat(type.length() - base.length() - counts.size()));
							push(Value.of(made.toString(), type));
						}
						case ArrayLoadInstruction load -> {
							Value index = pop();
							Value array = pop();
							String component = array.type().startsWith("[") ? array.type().substring(1)
									: load.typeKind().upperBound().descriptorString();
							push(Value.of(array.source() + "[" + coerce(index, "I") + "]", component));
						}
						case ArrayStoreInstruction store -> {
							Value value = pop();
							Value index = pop();
							Value array = pop();
							String component = array.type().startsWith("[") ? array.type().substring(1)
									: store.typeKind().upperBound().descriptorString();
							statement(array.source() + "[" + coerce(index, "I") + "] = " + coerce(value, component)
									+ ";");
						}
						case TypeCheckInstruction check -> {
							Value value = pop();
							String target = descriptorOf(check.type().asInternalName());
							if (check.opcode() == Opcode.INSTANCEOF) {
								push(Value.of("(" + value.source() + " instanceof " + type(target) + ")", "Z"));
							}
							else if (!value.type().equals(NULL) && isAssignable(value.type(), target)) {
								push(value);
							}
							else {
								push(new Value("((" + type(target) + ") " + value.source() + ")", target,
										value.simple(), false, value.variable(), -1));
							}
						}
						case StackInstruction stackInstruction -> stack(stackInstruction.opcode());
						case OperatorInstruction operator -> operator(operator);
						case ConvertInstruction convert -> {
							Value value = pop();
							String to = switch (convert.toType()) {
								case BYTE -> "B";
								case CHAR -> "C";
								case SHORT -> "S";
								default -> convert.toType().upperBound().descriptorString();
							};
							push(Value.of("((" + type(to) + ") " + value.source() + ")", to));
						}
						case BranchInstruction branch -> {
							return branch(branch);
						}
						case TableSwitchInstruction table -> {
							Map<Integer, Integer> cases = new LinkedHashMap<>();
							for (SwitchCase each : table.cases()) {
								cases.put(each.caseValue(), at(each.target()));
							}
							return new Switch(coerce(pop(), "I"), cases, at(table.defaultTarget()));
						}
						case LookupSwitchInstruction lookup -> {
							Map<Integer, Integer> cases = new LinkedHashMap<>();
							for (SwitchCase each : lookup.cases()) {
								cases.put(each.caseValue(), at(each.target()));
							}
							return new Switch(coerce(pop(), "I"), cases, at(lookup.defaultTarget()));
						}
						case ReturnInstruction r -> {
							if (r.typeKind() == TypeKind.VOID) {
								spill();
								return new Exit("return;");
							}
							Value value = pop();
							spill();
							return new Exit("return " + coerce(value, Method.this.returns) + ";");
						}
						case ThrowInstruction t -> {
							Value value = pop();
							spill();
							return new Exit("throw " + coerce(value, THROWABLE) + ";");
						}
						case NopInstruction n -> {
						}
						default -> throw new Refused(
								Method.this.name + " holds " + instruction.opcode().name().toLowerCase(Locale.ROOT));
					}
					return null;
				}

				Value constant(ConstantInstruction constant) {
					if (constant.opcode() == Opcode.ACONST_NULL) {
						return Value.constant("null", NULL);
					}
					ConstantDesc value = constant.constantValue();
					String type = switch (constant.typeKind()) {
						case INT, BOOLEAN, BYTE, CHAR, SHORT -> "I";
						case LONG -> "J";
						case FLOAT -> "F";
						case DOUBLE -> "D";
						default -> value instanceof String ? "Ljava/lang/String;"
								: value instanceof ClassDesc ? "Ljava/lang/Class;" : null;
					};
					if (type == null) {
						throw new Refused(Method.this.name + " loads the constant " + value);
					}
					return Value.constant(literal(value, type), type);
				}

				void field(FieldInstruction field) {
					String owner = field.owner().asInternalName();
					String type = field.type().stringValue();
					String name = field.name().stringValue();
					switch (field.opcode()) {
						case GETSTATIC -> push(Value.of(className(owner) + "." + name, type));
						case PUTSTATIC -> {
							Value value = pop();
							statement(className(owner) + "." + name + " = " + coerce(value, type) + ";");
						}
						case GETFIELD -> {
							Value receiver = pop();
							push(Value.of(receiver(receiver, owner) + "." + name, type));
						}
						default -> {
							Value value = pop();
							Value receiver = pop();
							statement(receiver(receiver, owner) + "." + name + " = " + coerce(value, type) + ";");
						}
					}
				}

				String newArray(String component, String count) {
					String base = component;
					while (base.startsWith("[")) {
						base = base.substring(1);
					}
					return type(base) + "[" + count + "]" + "[]".repeat(component.length() - base.length());
				}

				/** A receiver as one of the class an instruction names. */
				String receiver(Value receiver, String owner) {
					String text = receiver.source();
					if (text.equals("this") && owner.equals(JavaClassFiles.this.self)) {
						return "this";
					}
					String ownerType = descriptorOf(owner);
					if (receiver.type().equals(ownerType) || (!receiver.type().equals(NULL)
							&& !owner.equals(JavaClassFiles.this.self) && isAssignable(receiver.type(), ownerType))) {
						return text;
					}
					return "((" + type(ownerType) + ") " + text + ")";
				}

				void invoke(InvokeInstruction invoke) {
					String owner = invoke.owner().asInternalName();
					String name = invoke.name().stringValue();
					MethodTypeDesc type = invoke.typeSymbol();
					List<Value> arguments = new ArrayList<>();
					for (int i = type.parameterCount() - 1; i >= 0; i--) {
						arguments.add(0, pop());
					}
					// each argument as the parameter's type, so that
					// source picks the descriptor's method
					StringBuilder given = new StringBuilder("(");
					for (int i = 0; i < arguments.size(); i++) {
						String parameter = type.parameterType(i).descriptorString();
						Value argument = arguments.get(i);
						given.append(i == 0 ? "" : ", ")
							.append(argument.type().equals(parameter) ? argument.source() : isReference(parameter)
									? "(" + type(parameter) + ") " + argument.source() : coerce(argument, parameter));
					}
					given.append(')');
					String returns = type.returnType().descriptorString();
					if (invoke.opcode() == Opcode.INVOKESTATIC) {
						result(className(owner) + "." + name + given, returns, owner, name, invoke);
						return;
					}
					Value receiver = pop();
					if (invoke.opcode() != Opcode.INVOKESPECIAL) {
						result(receiver(receiver, owner) + "." + name + given, returns, owner, name, invoke);
						return;
					}
					if (name.equals("<init>")) {
						initialize(receiver, owner, given.toString());
						return;
					}
					if ("this".equals(receiver.text()) && !owner.equals(JavaClassFiles.this.self)) {
						// a method of a class above, run as that class has it
						result((invoke.isInterface() ? className(owner) + ".super." : "super.") + name + given, returns,
								owner, name, invoke);
						return;
					}
					result(receiver(receiver, owner) + "." + name + given, returns, owner, name, invoke);
				}

				/**
				 * A constructor's call: {@code super(..)}, {@code this(..)}, or a
				 * {@code new}.
				 */
				void initialize(Value receiver, String owner, String given) {
					if (receiver.type().equals(UNINITIALIZED_THIS)) {
						spill();
						this.lines.add((owner.equals(JavaClassFiles.this.self) ? "this" : "super") + given + ";");
						Value self = Value.constant("this", descriptorOf(JavaClassFiles.this.self));
						this.stack.replaceAll(value -> value.type().equals(UNINITIALIZED_THIS) ? self : value);
						this.slots.replaceAll((slot, type) -> type.equals(UNINITIALIZED_THIS)
								? descriptorOf(JavaClassFiles.this.self) : type);
						return;
					}
					if (!receiver.isUninitialized()) {
						throw new Refused(Method.this.name + " initializes an object twice");
					}
					String made = "new " + className(owner) + given;
					String type = descriptorOf(owner);
					int others = 0;
					int top = -1;
					for (int i = 0; i < this.stack.size(); i++) {
						if (this.stack.get(i).made() == receiver.made()) {
							others++;
							top = i;
						}
					}
					if (others == 0) {
						statement(made + ";");
					}
					else if (others == 1 && top == this.stack.size() - 1) {
						this.stack.set(top, Value.call(made, type));
					}
					else {
						spill();
						String held = temporary(type);
						this.lines.add(held + " = " + made + ";");
						this.stack
							.replaceAll(value -> value.made() == receiver.made() ? Value.read(held, type) : value);
					}
				}

				/**
				 * A method's answer, or its call as a statement where it answers nothing.
				 */
				void result(String call, String returns, String owner, String name, InvokeInstruction invoke) {
					if (!owner.equals(JavaClassFiles.this.self) && !owner.startsWith("[")
							&& !JavaClassFiles.this.classes.resolves(owner.replace('/', '.'), name,
									invoke.type().stringValue())) {
						// no class above declares it: the link error a
						// JVM throws where it runs the call
						statement("if (true) throw new java.lang.NoSuchMethodError("
								+ quote("'" + type(returns) + " " + className(owner) + "." + name + "'") + ");");
						if (!returns.equals("V")) {
							push(Value.constant(returns.equals("Z") ? "false" : isReference(returns) ? "null" : "0",
									isReference(returns) ? NULL : returns));
						}
						return;
					}
					if (returns.equals("V")) {
						statement(call + ";");
					}
					else {
						push(Value.call(call, returns));
					}
				}

				void stack(Opcode opcode) {
					switch (opcode) {
						case POP -> drop(pop());
						case POP2 -> {
							Value top = pop();
							drop(top);
							if (size(top.type()) == 1) {
								drop(pop());
							}
						}
						case DUP -> {
							spill();
							Value top = pop();
							push(top);
							push(top);
						}
						case DUP_X1 -> {
							spill();
							Value a = pop();
							Value b = pop();
							push(a);
							push(b);
							push(a);
						}
						case DUP_X2 -> {
							spill();
							Value a = pop();
							Value b = pop();
							if (size(b.type()) == 2) {
								push(a);
								push(b);
								push(a);
							}
							else {
								Value c = pop();
								push(a);
								push(c);
								push(b);
								push(a);
							}
						}
						case DUP2 -> {
							spill();
							Value a = pop();
							if (size(a.type()) == 2) {
								push(a);
								push(a);
							}
							else {
								Value b = pop();
								push(b);
								push(a);
								push(b);
								push(a);
							}
						}
						case DUP2_X1 -> {
							spill();
							Value a = pop();
							Value b = pop();
							if (size(a.type()) == 2) {
								push(a);
								push(b);
								push(a);
							}
							else {
								Value c = pop();
								push(b);
								push(a);
								push(c);
								push(b);
								push(a);
							}
						}
						case DUP2_X2 -> dupTwoUnderTwo();
						case SWAP -> {
							spill();
							Value a = pop();
							Value b = pop();
							push(a);
							push(b);
						}
						default ->
							throw new Refused(Method.this.name + " holds " + opcode.name().toLowerCase(Locale.ROOT));
					}
				}

				/** {@code dup2_x2}, in each of its four forms (JVMS 6.5). */
				void dupTwoUnderTwo() {
					spill();
					Value a = pop();
					Value b = pop();
					if (size(a.type()) == 2 && size(b.type()) == 2) {
						push(a);
						push(b);
						push(a);
						return;
					}
					if (size(a.type()) == 2) {
						Value c = pop();
						push(a);
						push(c);
						push(b);
						push(a);
						return;
					}
					Value c = pop();
					if (size(c.type()) == 2) {
						push(b);
						push(a);
						push(c);
						push(b);
						push(a);
						return;
					}
					Value d = pop();
					push(b);
					push(a);
					push(d);
					push(c);
					push(b);
					push(a);
				}

				/** A value dropped: what makes it runs all the same. */
				void drop(Value value) {
					if (value.isUninitialized() || value.simple()) {
						return;
					}
					if (value.statement()) {
						statement(value.source() + ";");
					}
					else {
						statement(temporary(value.type()) + " = " + value.source() + ";");
					}
				}

				@Nullable End branch(BranchInstruction branch) {
					int target = at(branch.target());
					String condition = switch (branch.opcode()) {
						case GOTO, GOTO_W -> null;
						case IFEQ -> zero(pop(), true);
						case IFNE -> zero(pop(), false);
						case IFLT -> "(" + coerce(pop(), "I") + " < 0)";
						case IFGE -> "(" + coerce(pop(), "I") + " >= 0)";
						case IFGT -> "(" + coerce(pop(), "I") + " > 0)";
						case IFLE -> "(" + coerce(pop(), "I") + " <= 0)";
						case IFNULL -> "(" + pop().source() + " == null)";
						case IFNONNULL -> "(" + pop().source() + " != null)";
						case IF_ACMPEQ, IF_ACMPNE -> {
							Value b = pop();
							Value a = pop();
							yield "((java.lang.Object) " + a.source()
									+ (branch.opcode() == Opcode.IF_ACMPEQ ? " == " : " != ") + b.source() + ")";
						}
						case IF_ICMPEQ, IF_ICMPNE, IF_ICMPLT, IF_ICMPGE, IF_ICMPGT, IF_ICMPLE -> {
							Value b = pop();
							Value a = pop();
							String operator = switch (branch.opcode()) {
								case IF_ICMPEQ -> "==";
								case IF_ICMPNE -> "!=";
								case IF_ICMPLT -> "<";
								case IF_ICMPGE -> ">=";
								case IF_ICMPGT -> ">";
								default -> "<=";
							};
							yield "(" + coerce(a, "I") + " " + operator + " " + coerce(b, "I") + ")";
						}
						default -> throw new Refused(
								Method.this.name + " holds " + branch.opcode().name().toLowerCase(Locale.ROOT));
					};
					return condition == null ? new Jump(target) : new Branch(condition, target);
				}

				String zero(Value value, boolean equal) {
					if (value.type().equals("Z")) {
						return equal ? "(!" + value.source() + ")" : "(" + value.source() + ")";
					}
					return "(" + value.source() + (equal ? " == 0)" : " != 0)");
				}

				void operator(OperatorInstruction operator) {
					Opcode opcode = operator.opcode();
					if (opcode == Opcode.ARRAYLENGTH) {
						push(Value.of(pop().source() + ".length", "I"));
						return;
					}
					String type = switch (operator.typeKind()) {
						case INT -> "I";
						case LONG -> "J";
						case FLOAT -> "F";
						case DOUBLE -> "D";
						default ->
							throw new Refused(Method.this.name + " holds " + opcode.name().toLowerCase(Locale.ROOT));
					};
					switch (opcode) {
						case INEG, LNEG, FNEG, DNEG -> push(Value.of("(-" + coerce(pop(), type) + ")", type));
						case LCMP -> {
							Value b = pop();
							Value a = pop();
							push(Value.of("java.lang.Long.compare(" + a.source() + ", " + b.source() + ")", "I"));
						}
						case FCMPL, DCMPL, FCMPG, DCMPG -> {
							// each operand is read twice: what the stack holds below them
							// first, then each once
							Value second = pop();
							Value first = pop();
							spill();
							Value a = once(first);
							Value b = once(second);
							// a NaN answers -1 to the first two, 1 to the others
							boolean less = opcode == Opcode.FCMPL || opcode == Opcode.DCMPL;
							push(Value.of(less
									? "(" + a.source() + " > " + b.source() + " ? 1 : " + a.source() + " == "
											+ b.source() + " ? 0 : -1)"
									: "(" + a.source() + " < " + b.source() + " ? -1 : " + a.source() + " == "
											+ b.source() + " ? 0 : 1)",
									"I"));
						}
						default -> {
							Value b = pop();
							Value a = pop();
							String symbol = switch (opcode) {
								case IADD, LADD, FADD, DADD -> "+";
								case ISUB, LSUB, FSUB, DSUB -> "-";
								case IMUL, LMUL, FMUL, DMUL -> "*";
								case IDIV, LDIV, FDIV, DDIV -> "/";
								case IREM, LREM, FREM, DREM -> "%";
								case ISHL, LSHL -> "<<";
								case ISHR, LSHR -> ">>";
								case IUSHR, LUSHR -> ">>>";
								case IAND, LAND -> "&";
								case IOR, LOR -> "|";
								case IXOR, LXOR -> "^";
								default -> throw new Refused(
										Method.this.name + " holds " + opcode.name().toLowerCase(Locale.ROOT));
							};
							if (a.type().equals("Z") && b.type().equals("Z")
									&& (symbol.equals("&") || symbol.equals("|") || symbol.equals("^"))) {
								push(Value.of("(" + a.source() + " " + symbol + " " + b.source() + ")", "Z"));
							}
							else {
								boolean shift = symbol.startsWith("<<") || symbol.startsWith(">>");
								push(Value.of("(" + coerce(a, type) + " " + symbol + " " + coerce(b, shift ? "I" : type)
										+ ")", type));
							}
						}
					}
				}

			}

			// the blocks as nested statements

			/**
			 * A labelled block, or a {@code try}, over the blocks at positions [start,
			 * end).
			 */
			private static final class Span {

				int start;

				final int end;

				/** The handlers of a {@code try}; none for a labelled block. */
				final List<ExceptionCatch> handlers = new ArrayList<>();

				/**
				 * The offset of the block a labelled block ends at; -1 for a {@code try}.
				 */
				final int target;

				Span(int start, int end, int target) {
					this.start = start;
					this.end = end;
					this.target = target;
				}

				boolean isTry() {
					return this.target < 0;
				}

			}

			List<String> structure(List<Integer> blocks, Map<Integer, Run> runs) {
				Map<Integer, Integer> position = new HashMap<>();
				for (int i = 0; i < blocks.size(); i++) {
					position.put(blocks.get(i), i);
				}
				List<Span> tries = new ArrayList<>();
				for (ExceptionCatch handler : this.catches) {
					int from = first(blocks, at(handler.tryStart()));
					int to = first(blocks, at(handler.tryEnd()));
					if (from >= to) {
						continue;
					}
					Span same = null;
					for (Span each : tries) {
						if (each.start == from && each.end == to) {
							same = each;
						}
					}
					if (same == null) {
						same = new Span(from, to, -1);
						tries.add(same);
					}
					same.handlers.add(handler);
				}
				// a labelled block for each block jumped to, from the first block jumping
				Map<Integer, Integer> earliest = new TreeMap<>();
				for (int i = 0; i < blocks.size(); i++) {
					End ending = known(runs, blocks.get(i)).end();
					for (int target : targets(ending)) {
						int at = known(position, target);
						if (at != i + 1 || ending instanceof Switch) {
							earliest.merge(at, i, Math::min);
						}
					}
				}
				for (Span each : tries) {
					for (ExceptionCatch handler : each.handlers) {
						int at = known(position, at(handler.handler()));
						if (at < each.end) {
							throw new Refused(Method.this.name + " has a handler within or before its range");
						}
						if (at != each.end || each.handlers.size() > 1) {
							earliest.merge(at, each.start, Math::min);
						}
					}
				}
				List<Span> labelled = new ArrayList<>();
				earliest.forEach((target, start) -> labelled.add(new Span(start, target, blocks.get(target))));
				// each span within each other one it overlaps
				boolean moved = true;
				while (moved) {
					moved = false;
					for (Span label : labelled) {
						for (Span each : tries) {
							if (label.start < each.start && each.start < label.end && label.end < each.end) {
								throw new Refused(Method.this.name + " jumps into the range of an exception handler");
							}
							if (each.start < label.start && label.start < each.end && each.end < label.end) {
								label.start = each.start;
								moved = true;
							}
						}
						for (Span other : labelled) {
							if (other.start < label.start && label.start < other.end && other.end < label.end) {
								label.start = other.start;
								moved = true;
							}
						}
					}
				}
				for (Span a : tries) {
					for (Span b : tries) {
						if (a.start < b.start && b.start < a.end && a.end < b.end) {
							throw new Refused(Method.this.name + " has ranges of exception handlers that overlap");
						}
					}
				}
				List<Span> spans = new ArrayList<>(labelled);
				spans.addAll(tries);
				List<String> out = new ArrayList<>();
				for (int i = 0; i < blocks.size(); i++) {
					int at = i;
					spans.stream()
						.filter(span -> span.start == at)
						.sorted(Comparator.comparingInt((Span span) -> -span.end)
							.thenComparing(span -> span.isTry() ? 1 : 0))
						.forEach(span -> out.add(span.isTry() ? "try {" : "b" + span.target + ": {"));
					Run run = known(runs, blocks.get(i));
					out.addAll(run.statements());
					out.addAll(run.carriedOut());
					if (run.end() != null) {
						String jump = render(run.end(), i, blocks, position);
						if (!jump.isEmpty()) {
							out.add(jump);
						}
					}
					spans.stream()
						.filter(span -> span.end == at + 1)
						.sorted(Comparator.comparingInt((Span span) -> -span.start)
							.thenComparing(span -> span.isTry() ? 0 : 1))
						.forEach(span -> out.add(span.isTry() ? catches(span, blocks, position) : "}"));
				}
				return out;
			}

			/** The blocks an ending may jump to. */
			private static List<Integer> targets(@Nullable End ending) {
				return switch (ending) {
					case Jump jump -> List.of(jump.target());
					case Branch branch -> List.of(branch.target());
					case Switch choice -> {
						List<Integer> all = new ArrayList<>(choice.cases().values());
						all.add(choice.fallback());
						yield all;
					}
					case null, default -> List.of();
				};
			}

			/**
			 * A {@code try}'s end: a clause a handler, each handing its handler the
			 * exception.
			 */
			private String catches(Span span, List<Integer> blocks, Map<Integer, Integer> position) {
				StringBuilder out = new StringBuilder("}");
				for (ExceptionCatch handler : span.handlers) {
					String caught = handler.catchType()
						.map(each -> descriptorOf(each.asInternalName()))
						.orElse(THROWABLE);
					StackMapFrameInfo frame = this.frames.get(at(handler.handler()));
					String variable = carry(0, frame == null ? caught : types(frame.stack()).get(0));
					Method.this.declared.put(variable, known(this.carried, variable));
					String exception = "e" + Method.this.temporaries++;
					out.append(" catch (")
						.append(type(caught))
						.append(' ')
						.append(exception)
						.append(") { ")
						.append(variable)
						.append(" = ")
						.append(exception)
						.append("; ");
					int at = known(position, at(handler.handler()));
					if (at != span.end || span.handlers.size() > 1) {
						out.append("break b").append(blocks.get(at)).append("; ");
					}
					out.append('}');
				}
				return out.toString();
			}

			private static int first(List<Integer> blocks, int offset) {
				for (int i = 0; i < blocks.size(); i++) {
					if (blocks.get(i) >= offset) {
						return i;
					}
				}
				return blocks.size();
			}

			private String render(End ending, int at, List<Integer> blocks, Map<Integer, Integer> position) {
				return switch (ending) {
					case Exit exit -> exit.statement();
					case Jump jump -> known(position, jump.target()) == at + 1 ? "" : "break b" + jump.target() + ";";
					case Branch branch ->
						known(position, branch.target()) == at + 1 ? "if " + branch.condition() + " { }"
								: "if " + branch.condition() + " break b" + branch.target() + ";";
					case Switch choice -> {
						StringBuilder out = new StringBuilder("switch (" + choice.key() + ") {");
						Map<Integer, List<Integer>> byTarget = new LinkedHashMap<>();
						choice.cases().forEach((value, target) -> {
							if (target != choice.fallback()) {
								byTarget.computeIfAbsent(target, key -> new ArrayList<>()).add(value);
							}
						});
						byTarget.forEach((target, values) -> {
							values.forEach(value -> out.append(" case ").append(value).append(':'));
							out.append(" break b").append(target).append(';');
						});
						yield out.append(" default: break b").append(choice.fallback()).append("; }").toString();
					}
				};
			}

		}

	}

}
