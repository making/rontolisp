package am.ik.rontolisp.java;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.classfile.instruction.LookupSwitchInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.classfile.instruction.ThrowInstruction;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;

/**
 * The class file of a CGLIB {@code FastClass} with its method indexes in one order -- the
 * order of the methods' signatures -- whatever order its generator found the methods in;
 * any other class file as it is.
 * <p>
 * A {@code FastClass} calls a class's methods by an index: {@code getIndex} answers a
 * method's, {@code invoke} calls the method of one, and nothing outside the class keeps
 * one (CGLIB's {@code MethodProxy} asks {@code getIndex} where it runs). Its generator
 * numbers the methods in the order reflection lists them ({@code getDeclaredMethods},
 * whose order its specification leaves open), and on the JDK that order changes from one
 * run to the next for the subclass Spring's AOT engine has just defined: one source, one
 * build command, a different class file. Numbered again, the class answers as before and
 * two runs write one class file, so the program it is compiled into is the same and a
 * build that reads it is up to date.
 * <p>
 * Read: {@code getIndex(Signature)}'s table, each signature's string compared and its
 * index returned, which says the method of each index; every index {@code getIndex}
 * returns is replaced, and {@code invoke}'s cases -- one block per index, after its
 * {@code tableswitch} -- are laid out in the new order. The constant pool is written
 * anew, in the order the class uses its entries, and the stack maps of the code are
 * computed again. A class file not of this shape is left as it is.
 */
public final class JavaFastClassFiles {

	/** The class every {@code FastClass} extends, Spring's copy of CGLIB's. */
	private static final String FAST_CLASS = "org/springframework/cglib/reflect/FastClass";

	private static final String GET_INDEX = "getIndex";

	private static final String BY_SIGNATURE = "(Lorg/springframework/cglib/core/Signature;)I";

	private static final String BY_NAME = "(Ljava/lang/String;[Ljava/lang/Class;)I";

	private static final String INVOKE = "invoke";

	private static final String INVOKE_TYPE = "(ILjava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;";

	private JavaFastClassFiles() {
	}

	/**
	 * A class file with a {@code FastClass}'s indexes in the order of its methods'
	 * signatures.
	 * @param bytes a class file
	 * @return the class file of a {@code FastClass} numbered again, or {@code bytes}
	 * themselves for any other file
	 */
	public static byte[] canonical(byte[] bytes) {
		ClassModel model;
		try {
			model = ClassFile.of().parse(bytes);
		}
		catch (IllegalArgumentException ex) {
			return bytes;
		}
		if (!model.superclass().map(entry -> entry.asInternalName().equals(FAST_CLASS)).orElse(false)) {
			return bytes;
		}
		CodeModel bySignature = code(model, GET_INDEX, BY_SIGNATURE);
		CodeModel byName = code(model, GET_INDEX, BY_NAME);
		CodeModel invoke = code(model, INVOKE, INVOKE_TYPE);
		if (bySignature == null || byName == null || invoke == null) {
			return bytes;
		}
		int[] order = order(bySignature);
		if (order == null || !returnsIndexes(byName, order.length)
				|| cases(invoke.elementList(), order.length) == null) {
			return bytes;
		}
		try {
			return ClassFile.of(ClassFile.ConstantPoolSharingOption.NEW_POOL)
				.transformClass(model, (builder, element) -> {
					if (element instanceof MethodModel method && isIndexing(method)) {
						CodeTransform renumber = method.methodName().equalsString(INVOKE) ? new Reorder(order)
								: new Renumber(order);
						builder.transformMethod(method, MethodTransform.transformingCode(renumber));
					}
					else {
						builder.with(element);
					}
				});
		}
		catch (IllegalArgumentException | IllegalStateException ex) {
			// stack maps that cannot be computed again: the class file stays as it was
			return bytes;
		}
	}

	private static boolean isIndexing(MethodModel method) {
		String name = method.methodName().stringValue();
		String type = method.methodType().stringValue();
		return (name.equals(GET_INDEX) && (type.equals(BY_SIGNATURE) || type.equals(BY_NAME)))
				|| (name.equals(INVOKE) && type.equals(INVOKE_TYPE));
	}

	private static @Nullable CodeModel code(ClassModel model, String name, String type) {
		for (MethodModel method : model.methods()) {
			if (method.methodName().equalsString(name) && method.methodType().equalsString(type)) {
				return method.code().orElse(null);
			}
		}
		return null;
	}

	/**
	 * Each index's new index, from {@code getIndex(Signature)}'s table: the rank of the
	 * signature it returns the index for. {@code null} where the table is not one string
	 * per index {@code 0 .. n-1}.
	 */
	private static int @Nullable [] order(CodeModel bySignature) {
		Map<Integer, String> signatures = new HashMap<>();
		String last = null;
		List<CodeElement> elements = bySignature.elementList();
		for (int i = 0; i < elements.size(); i++) {
			CodeElement element = elements.get(i);
			if (element instanceof ConstantInstruction constant && constant.constantValue() instanceof String s) {
				last = s;
			}
			Integer index = returned(elements, i);
			if (index != null && index >= 0) {
				if (last == null || signatures.put(index, last) != null) {
					return null;
				}
				last = null;
			}
		}
		int count = signatures.size();
		TreeMap<String, Integer> sorted = new TreeMap<>();
		for (Map.Entry<Integer, String> entry : signatures.entrySet()) {
			if (entry.getKey() >= count || sorted.put(entry.getValue(), entry.getKey()) != null) {
				return null;
			}
		}
		int[] order = new int[count];
		int rank = 0;
		for (int index : sorted.values()) {
			order[index] = rank++;
		}
		return order;
	}

	/**
	 * Whether every index a method returns is one of {@code 0 .. count-1}, or negative.
	 */
	private static boolean returnsIndexes(CodeModel code, int count) {
		List<CodeElement> elements = code.elementList();
		for (int i = 0; i < elements.size(); i++) {
			Integer index = returned(elements, i);
			if (index != null && index >= count) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The {@code int} constant the element at {@code i} pushes where the next one returns
	 * it, or {@code null}.
	 */
	private static @Nullable Integer returned(List<CodeElement> elements, int i) {
		if (i + 1 < elements.size() && elements.get(i) instanceof ConstantInstruction constant
				&& constant.constantValue() instanceof Integer value
				&& elements.get(i + 1) instanceof ReturnInstruction ret && ret.opcode() == Opcode.IRETURN) {
			return value;
		}
		return null;
	}

	/**
	 * {@code invoke}'s cases, each index's block -- the elements from its label to the
	 * next case's or the default's -- by index, or {@code null} where the code is not one
	 * {@code tableswitch} over {@code 0 .. count-1} whose blocks follow it, each ending
	 * in a return, a throw or a jump, with no exception range starting or ending among
	 * them.
	 */
	private static @Nullable Cases cases(List<CodeElement> elements, int count) {
		int at = -1;
		for (int i = 0; i < elements.size() && at < 0; i++) {
			if (elements.get(i) instanceof TableSwitchInstruction) {
				at = i;
			}
			else if (elements.get(i) instanceof LookupSwitchInstruction) {
				return null;
			}
		}
		if (at < 0) {
			return null;
		}
		TableSwitchInstruction table = (TableSwitchInstruction) elements.get(at);
		if (table.lowValue() != 0 || table.highValue() != count - 1 || table.cases().size() != count) {
			return null;
		}
		Map<Label, Integer> bound = new HashMap<>();
		for (int i = 0; i < elements.size(); i++) {
			if (elements.get(i) instanceof LabelTarget target) {
				bound.put(target.label(), i);
			}
		}
		Integer end = bound.get(table.defaultTarget());
		if (end == null) {
			return null;
		}
		TreeMap<Integer, Integer> starts = new TreeMap<>();
		for (SwitchCase c : table.cases()) {
			Integer start = bound.get(c.target());
			if (start == null || start <= at || start >= end || starts.put(start, c.caseValue()) != null) {
				return null;
			}
		}
		if (starts.firstKey() != at + 1) {
			return null;
		}
		List<List<CodeElement>> blocks = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			blocks.add(List.of());
		}
		for (Map.Entry<Integer, Integer> start : starts.entrySet()) {
			Integer next = starts.higherKey(start.getKey());
			List<CodeElement> block = elements.subList(start.getKey(), next == null ? end : next);
			if (!(last(block) instanceof Instruction instruction) || !ends(instruction)) {
				return null;
			}
			blocks.set(start.getValue(), block);
		}
		for (CodeElement element : elements) {
			if (element instanceof ExceptionCatch handler) {
				for (Label label : List.of(handler.tryStart(), handler.tryEnd(), handler.handler())) {
					Integer position = bound.get(label);
					if (position != null && position > at && position < end) {
						return null;
					}
				}
			}
		}
		return new Cases(at, end, table, blocks);
	}

	private static @Nullable CodeElement last(List<CodeElement> block) {
		for (int i = block.size() - 1; i >= 0; i--) {
			if (block.get(i) instanceof Instruction) {
				return block.get(i);
			}
		}
		return null;
	}

	/** Whether code never goes on from an instruction to the next. */
	private static boolean ends(Instruction instruction) {
		return instruction instanceof ReturnInstruction || instruction instanceof ThrowInstruction
				|| (instruction instanceof BranchInstruction branch && branch.opcode() == Opcode.GOTO)
				|| (instruction instanceof BranchInstruction wide && wide.opcode() == Opcode.GOTO_W);
	}

	/** {@code invoke}'s switch, where it is, and the block of each index. */
	private record Cases(int at, int end, TableSwitchInstruction table, List<List<CodeElement>> blocks) {
	}

	/** {@code getIndex}: each index returned replaced by its new one. */
	private static final class Renumber implements CodeTransform {

		private final int[] order;

		private @Nullable Integer held;

		Renumber(int[] order) {
			this.order = order;
		}

		@Override
		public void accept(CodeBuilder builder, CodeElement element) {
			if (this.held != null) {
				int index = this.held;
				this.held = null;
				if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.IRETURN) {
					builder.loadConstant(index >= 0 ? this.order[index] : index);
					builder.with(element);
					return;
				}
				builder.loadConstant(index);
			}
			if (element instanceof ConstantInstruction constant && constant.constantValue() instanceof Integer value) {
				this.held = value;
				return;
			}
			builder.with(element);
		}

		@Override
		public void atEnd(CodeBuilder builder) {
			if (this.held != null) {
				builder.loadConstant(this.held);
			}
		}

	}

	/**
	 * {@code invoke}: the switch's cases renumbered and their blocks laid out in the new
	 * order. The code is seen whole, so the elements are held to the end.
	 */
	private static final class Reorder implements CodeTransform {

		private final int[] order;

		private final List<CodeElement> elements = new ArrayList<>();

		Reorder(int[] order) {
			this.order = order;
		}

		@Override
		public void accept(CodeBuilder builder, CodeElement element) {
			this.elements.add(element);
		}

		@Override
		public void atEnd(CodeBuilder builder) {
			Cases cases = Objects.requireNonNull(cases(this.elements, this.order.length));
			for (int i = 0; i < cases.at(); i++) {
				builder.with(this.elements.get(i));
			}
			List<SwitchCase> renumbered = new ArrayList<>();
			List<List<CodeElement>> laidOut = new ArrayList<>(cases.blocks());
			for (SwitchCase c : cases.table().cases()) {
				renumbered.add(SwitchCase.of(this.order[c.caseValue()], c.target()));
				laidOut.set(this.order[c.caseValue()], cases.blocks().get(c.caseValue()));
			}
			renumbered.sort(Comparator.comparingInt(SwitchCase::caseValue));
			builder.tableswitch(0, this.order.length - 1, cases.table().defaultTarget(), renumbered);
			laidOut.forEach(block -> block.forEach(builder::with));
			for (int i = cases.end(); i < this.elements.size(); i++) {
				builder.with(this.elements.get(i));
			}
		}

	}

}
