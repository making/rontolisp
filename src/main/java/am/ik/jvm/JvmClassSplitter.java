package am.ik.jvm;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.ConstantPoolBuilder;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.MethodHandleEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.NameAndTypeEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

/**
 * Writes a {@link ClassDefinition} through {@code java.lang.classfile}: as one class file
 * when its members' constant-pool entries fit one class and their String constants a
 * class's String limit ({@link #STRING_LIMIT}), else as a MAIN class plus as many PART
 * classes as the rest needs, each under the 65534-entry limit and within the String
 * limit, which only a method needing more by itself passes, in a part of its own.
 * <p>
 * Every class is built with a pool of its own, so it holds exactly the entries its
 * members reference (an entry several classes use is repeated in each), and every method
 * body is played into the builder ({@link CodeReplay}), which gives it its
 * {@code StackMapTable}, {@code max_stack} and {@code max_locals}, relaxes a branch whose
 * offset does not fit 16 bits into its {@code goto_w} form and widens an {@code ldc}
 * whose constant landed past index 255. References merge through the same class hierarchy
 * {@link StackMapFrames} uses.
 * <p>
 * The main class keeps the definition's name, header, interfaces and every field, plus
 * each method that must stay where a caller can find it: a {@code pinned} one (named by
 * the caller -- its entry points and the methods something looks up by name), every
 * instance method and initializer, a {@code synchronized} method (its monitor is its
 * class) and one that asks {@code MethodHandles.lookup()} (whose answer is its class).
 * Every other method is placed in declaration order, into the main class while it has
 * room and then into {@code <name>$Part1}, {@code <name>$Part2}, ..., a method of many
 * String constants (a table) into parts of its kind ({@link #TABLE_STRINGS}). A method
 * lands wherever it fits and every call to it follows it: a {@code Methodref} naming the
 * definition's own class and a method that went to a part is re-pointed to that part as
 * the call is written. Fields stay in the main class while the fixed part fits; past it
 * the static non-final fields no fixed method references move to parts of their own and
 * every read and write follows them, while instance fields and static final fields stay
 * with the class. The classes lose {@code ACC_PRIVATE} on every member once there is more
 * than one, since a part calls the main class's helpers and reads its fields: they share
 * one package, and package access is what that needs.
 * <p>
 * The same walk answers {@link #unresolvedSelfMethods} and, when asked, tree-shakes the
 * definition before placing anything, by its own-call graph ({@code OwnCallGraph}): a
 * method unreachable from the roots, and a field no surviving method references, are not
 * written at all. Dynamically-reached methods stay alive through the dispatch methods
 * first-class calls go through, whose cases are calls through a value
 * ({@link MethodCode#invokestaticThroughValue}): such a case keeps its target only while
 * a kept body makes a value of it ({@link MethodCode#makesValueOf}), so a closure whose
 * every creator is shaken away goes with them. The one edge invisible to the code is a
 * call by name (reflection, an interface the JVM dispatches through); the caller lists
 * such methods as extra roots.
 */
public final class JvmClassSplitter {

	/**
	 * Entries every class keeps free below the format limit, once a class is split, for
	 * the frames' own entries (the {@code StackMapTable} name and a Class entry per frame
	 * type the pool lacks) and the part classes' own Class entries. Generous on purpose:
	 * an overestimate costs at most one more part class, an underestimate a failed
	 * compile.
	 */
	public static final int RESERVED_ENTRIES = 4096;

	/**
	 * The String constants a class the compiler writes holds at most, a method that needs
	 * more by itself aside. Every request a JVM makes to compile a method at its top
	 * tier, from the method's profiled code, costs the requesting thread a walk of the
	 * String entries of the method's class, more than linear in their number and the same
	 * whether the strings were resolved or not, so a class of many strings slows the
	 * start-up of every hot method it holds (measured on JDK 25, the limit weighed
	 * against the entries more classes repeat: {@code .kb/jvm-method-size-limits.md}, "A
	 * class's String constants").
	 */
	public static final int STRING_LIMIT = 2000;

	/**
	 * The String constants from which a method is a table -- names, messages, records,
	 * mostly run once -- placed in classes apart from the code ({@link #place}): a class
	 * of hot code then holds only the strings of code, which every compile request of its
	 * methods walks ({@link #STRING_LIMIT}), and like methods sharing a class repeat
	 * fewer entries (measured on JDK 25: {@code .kb/jvm-method-size-limits.md}, "A
	 * class's String constants").
	 */
	static final int TABLE_STRINGS = 64;

	private static final String METHOD_HANDLES = "java/lang/invoke/MethodHandles";

	private static final String POOL_TOO_LARGE = "Constant pool is too large";

	private JvmClassSplitter() {
	}

	/**
	 * The written classes: the main class and the parts.
	 *
	 * @param mainClass the class under the definition's own name
	 * @param parts each part class's internal name mapped to its bytes, in part order;
	 * empty when everything fit the main class
	 */
	public record Split(byte[] mainClass, Map<String, byte[]> parts) {
	}

	/**
	 * How the written classes are stamped and framed.
	 *
	 * @param majorVersion the class-file major version (51 or later: every method gets
	 * its frames)
	 * @param classes the declared shape of a class the frames' merges meet, by internal
	 * name, or {@code null} when unknown (see {@link StackMapFrames})
	 */
	public record Target(int majorVersion, Function<String, @Nullable ClassFileInfo> classes) {

		/**
		 * @param majorVersion the class-file major version
		 * @return a target whose merges know the fixed {@code java.lang} table alone
		 */
		public static Target of(int majorVersion) {
			return new Target(majorVersion, name -> null);
		}

	}

	/**
	 * An own-class method some emitted body invokes but the class never declares.
	 *
	 * @param name the called method's name
	 * @param descriptor its descriptor
	 * @param callers the names of the declared methods whose bodies reference it, in
	 * declaration order
	 */
	public record UnresolvedSelfMethod(String name, String descriptor, List<String> callers) {

		@Override
		public String toString() {
			return this.name + this.descriptor + " (called from " + String.join(", ", this.callers) + ")";
		}
	}

	/**
	 * Every own-class method the definition's code invokes but does not declare, in
	 * first-reference order. JVM method resolution is lazy, so such a reference survives
	 * verification and class loading and throws {@link NoSuchMethodError} only if the
	 * branch containing it is ever taken -- the failure mode of a generator whose helper
	 * emission is decided by a prediction rather than by what the bodies turned out to
	 * reference. The scan reads only what the code references, so a constant-pool entry
	 * minted speculatively and never emitted is not reported.
	 * @param definition the class
	 * @return the unresolved calls, in first-reference order
	 */
	public static List<UnresolvedSelfMethod> unresolvedSelfMethods(ClassDefinition definition) {
		List<UnresolvedSelfMethod> result = new ArrayList<>();
		new Scan(definition).graph.unresolved()
			.forEach((call, callers) -> result
				.add(new UnresolvedSelfMethod(call.name(), call.descriptor(), List.copyOf(callers))));
		return List.copyOf(result);
	}

	/**
	 * The methods a shake from {@code roots} keeps -- the ones {@link #write} would write
	 * -- asked of the definition as it stands: a generator that decides one method's body
	 * by what the others reach asks before filling it in.
	 * @param definition the class
	 * @param roots the entry points to tree-shake from (names, with
	 * {@code <init>}/{@code <clinit>} always kept)
	 * @return per method of {@link ClassDefinition#methods()}, whether it is kept
	 */
	public static boolean[] reachable(ClassDefinition definition, Set<String> roots) {
		return reach(definition, roots).kept();
	}

	/**
	 * What a shake from {@code roots} keeps, and which methods a kept body makes a
	 * function value of -- the targets a dispatcher still needs a case for: a generator
	 * rebuilds its dispatchers over those before the class is written.
	 *
	 * @param kept per method of {@link ClassDefinition#methods()}, whether it is kept
	 * @param valued per method, whether a kept body makes a function value of it
	 * ({@link MethodCode#makesValueOf})
	 */
	public record Reach(boolean[] kept, boolean[] valued) {
	}

	/**
	 * The methods a shake from {@code roots} keeps, and the ones kept bodies make values
	 * of.
	 * @param definition the class
	 * @param roots the entry points to tree-shake from (names, with
	 * {@code <init>}/{@code <clinit>} always kept)
	 * @return the reach
	 */
	public static Reach reach(ClassDefinition definition, Set<String> roots) {
		OwnCallGraph.Reach reach = new Scan(definition).graph.reach(roots);
		return new Reach(reach.kept(), reach.valued());
	}

	/**
	 * Writes the definition as one class when what it keeps fits {@code limit} entries,
	 * else as a main class and its parts: filled to {@code limit} entries each, or to
	 * {@link ConstantPool#MAX_INDEX} less {@link #RESERVED_ENTRIES} when {@code limit} is
	 * the format limit itself. A class that fit by its members' count but not with its
	 * frames' own entries is split the same way. A class's String constants are not
	 * limited.
	 * @param definition the class, whose pool may exceed {@link ConstantPool#MAX_INDEX}
	 * @param shakeRoots the entry points to tree-shake from (names, with
	 * {@code <init>}/{@code <clinit>} always kept), or {@code null} to keep every method
	 * and field
	 * @param pinned the methods that must stay in the main class beyond the ones this
	 * class pins by itself (see the class comment)
	 * @param limit the entries one class may be filled to -- the format limit, or less to
	 * force the split onto a small class in a test
	 * @param target the version and class hierarchy to write against
	 * @return the classes
	 * @throws IllegalStateException when the definition cannot be written: a method's
	 * code has no consistent frames, what must stay in the main class does not fit one,
	 * or a single method needs more entries than one class holds
	 * @throws IllegalArgumentException when a method's code exceeds 65535 bytes
	 */
	public static Split write(ClassDefinition definition, @Nullable Set<String> shakeRoots,
			Predicate<ClassDefinition.Method> pinned, int limit, Target target) {
		return write(definition, shakeRoots, pinned, limit, Integer.MAX_VALUE, target, false);
	}

	/**
	 * {@link #write(ClassDefinition, Set, Predicate, int, Target)} with each class held
	 * to {@code stringLimit} String constants as to {@code limit} entries, every member
	 * of every class written without {@code ACC_PRIVATE} when {@code packageAccess} is
	 * set, as the classes of a split are: classes defined later into the same package --
	 * the forms a program lowers as it runs, compiled against it -- read its fields and
	 * call its methods.
	 * @param definition the class
	 * @param shakeRoots the methods the shake keeps by name, or {@code null} to keep
	 * every method and field
	 * @param pinned the methods that must stay in the main class beyond the ones this
	 * class pins by itself
	 * @param limit the entries one class may be filled to
	 * @param stringLimit the String constants one class may hold, past which it is split
	 * as past {@code limit} ({@link #STRING_LIMIT}); a method needing more by itself is
	 * written in a part of its own
	 * @param target the version and class hierarchy to write against
	 * @param packageAccess whether every member is written with package access
	 * @return the classes
	 */
	public static Split write(ClassDefinition definition, @Nullable Set<String> shakeRoots,
			Predicate<ClassDefinition.Method> pinned, int limit, int stringLimit, Target target,
			boolean packageAccess) {
		Scan scan = new Scan(definition);
		boolean[] keptMethod = scan.graph.reach(shakeRoots).kept();
		// a class compiled later may read any field of a class written with package
		// access, so every one stays
		boolean[] keptField = scan.usedFields(keptMethod, shakeRoots != null && !packageAccess);
		BitSet whole = scan.oneClass(keptMethod, keptField);
		if (scan.sizeOf(whole) <= limit && scan.stringsIn(whole) <= stringLimit) {
			try {
				return oneClass(scan, keptMethod, keptField).write(definition, target, packageAccess);
			}
			catch (ConstantPoolOverflowException fullPool) {
				// The frames' own entries were the ones that did not fit: a pool within a
				// few hundred entries of the limit. The split reserves room for them.
			}
		}
		int budget = limit >= ConstantPool.MAX_INDEX ? ConstantPool.MAX_INDEX - RESERVED_ENTRIES : limit;
		return place(scan, keptMethod, keptField, pinned, budget, stringLimit).write(definition, target, packageAccess);
	}

	/** Everything kept, in the main class. */
	private static Placement oneClass(Scan scan, boolean[] keptMethod, boolean[] keptField) {
		Part main = new Part(scan, scan.thisName);
		for (int m = 0; m < scan.methods.size(); m++) {
			if (keptMethod[m]) {
				main.methods.add(m);
			}
		}
		return new Placement(scan, List.of(main), new int[scan.methods.size()], new int[scan.fields.size()], keptMethod,
				keptField);
	}

	/**
	 * Places the kept members: the main class's fixed part first (its header, its fixed
	 * methods and, when they fit, its fields; else the static non-final fields no fixed
	 * method references move to parts of fields), then every other method in declaration
	 * order, into the last class of its kind while it has room for the method's entries
	 * and its String constants. A method of {@link #TABLE_STRINGS} String constants or
	 * more is a table and fills the parts of tables; every other method is code and fills
	 * the main class and then the parts of code.
	 */
	private static Placement place(Scan scan, boolean[] keptMethod, boolean[] keptField,
			Predicate<ClassDefinition.Method> pinned, int budget, int stringLimit) {
		ClassDefinition definition = scan.definition;
		List<Part> parts = new ArrayList<>();
		Part main = new Part(scan, scan.thisName);
		parts.add(main);
		main.include(scan.closure(definition.thisClass()));
		for (ClassEntry iface : definition.interfaces()) {
			main.include(scan.closure(iface));
		}
		for (int f = 0; f < scan.fields.size(); f++) {
			if (keptField[f]) {
				includeField(main, scan, f);
			}
		}
		int[] owner = new int[scan.methods.size()];
		boolean[] fixedMethod = new boolean[scan.methods.size()];
		int fixedMethods = 0;
		for (int m = 0; m < scan.methods.size(); m++) {
			if (keptMethod[m] && (pinned.test(scan.methods.get(m)) || scan.staysInMain(m))) {
				main.include(scan.methodClosure(m));
				fixedMethod[m] = true;
				fixedMethods++;
			}
		}
		boolean[] movedField = new boolean[scan.fields.size()];
		// A program whose fields and kept methods outgrow one class may move the static
		// fields no kept method references to parts of their own: instance fields belong
		// to the object, and a static final one stays where its initialization writes it.
		if (main.size() > budget) {
			Set<OwnCallGraph.Member> fixedFieldRefs = new HashSet<>();
			for (int m = 0; m < scan.methods.size(); m++) {
				if (!fixedMethod[m]) {
					continue;
				}
				for (PoolEntry entry : scan.sites.get(m)) {
					OwnCallGraph.Member field = scan.ownField(entry);
					if (field != null) {
						fixedFieldRefs.add(field);
					}
				}
			}
			for (int f = 0; f < scan.fields.size(); f++) {
				ClassDefinition.Field field = scan.fields.get(f);
				boolean movable = keptField[f] && (field.access() & AccessFlag.ACC_STATIC) != 0
						&& (field.access() & AccessFlag.ACC_FINAL) == 0
						&& !fixedFieldRefs.contains(member(field.name(), field.descriptor()));
				movedField[f] = movable;
			}
			main = new Part(scan, scan.thisName);
			main.include(scan.closure(definition.thisClass()));
			for (ClassEntry iface : definition.interfaces()) {
				main.include(scan.closure(iface));
			}
			for (int f = 0; f < scan.fields.size(); f++) {
				if (keptField[f] && !movedField[f]) {
					includeField(main, scan, f);
				}
			}
			for (int m = 0; m < scan.methods.size(); m++) {
				if (fixedMethod[m]) {
					main.include(scan.methodClosure(m));
				}
			}
			parts = new ArrayList<>();
			parts.add(main);
		}
		if (main.size() > budget) {
			throw new IllegalStateException("the class's fixed part -- its fields and the " + fixedMethods
					+ " methods it must keep -- needs " + main.size() + " constant pool entries, past the " + budget
					+ " one class can give it; no split can make it fit");
		}
		// The class each kind of method fills: the code from the main class on, the
		// tables from a part of their own.
		int lastCode = 0;
		int lastTable = -1;
		for (int m = 0; m < scan.methods.size(); m++) {
			if (!keptMethod[m] || pinned.test(scan.methods.get(m)) || scan.staysInMain(m)) {
				continue;
			}
			int[] closure = scan.methodClosure(m);
			boolean table = scan.stringsIn(closure) >= TABLE_STRINGS;
			int last = table ? lastTable : lastCode;
			if (last < 0 || !parts.get(last).takes(closure, budget, stringLimit)) {
				Part part = new Part(scan, main.name + "$Part" + parts.size());
				if (part.sizeWith(closure) > budget) {
					throw new IllegalStateException(
							"method " + scan.methods.get(m).name().stringValue() + " alone needs "
									+ part.sizeWith(closure) + " constant pool entries, past the limit of one class");
				}
				last = parts.size();
				parts.add(part);
			}
			parts.get(last).include(closure);
			parts.get(last).holdsMethods = true;
			owner[m] = last;
			if (table) {
				lastTable = last;
			}
			else {
				lastCode = last;
			}
		}
		for (int m = 0; m < scan.methods.size(); m++) {
			if (keptMethod[m]) {
				parts.get(owner[m]).methods.add(m);
			}
		}
		int[] fieldOwner = new int[scan.fields.size()];
		int lastFields = -1;
		for (int f = 0; f < scan.fields.size(); f++) {
			if (!keptField[f] || !movedField[f]) {
				continue;
			}
			int[] closure = scan.closure(scan.fields.get(f).name(), scan.fields.get(f).descriptor());
			if (lastFields < 0 || !parts.get(lastFields).takes(closure, budget, stringLimit)) {
				Part part = new Part(scan, main.name + "$Part" + parts.size());
				if (part.sizeWith(closure) > budget) {
					throw new IllegalStateException("field " + scan.fields.get(f).name().stringValue() + " alone needs "
							+ part.sizeWith(closure) + " constant pool entries, past the limit of one class");
				}
				lastFields = parts.size();
				parts.add(part);
			}
			parts.get(lastFields).include(closure);
			parts.get(lastFields).fields.add(f);
			fieldOwner[f] = lastFields;
		}
		return new Placement(scan, parts, owner, fieldOwner, keptMethod, keptField);
	}

	private static void includeField(Part part, Scan scan, int f) {
		part.include(scan.closure(scan.fields.get(f).name(), scan.fields.get(f).descriptor()));
	}

	/**
	 * Where every kept member went: the classes in part order (the main class first) and
	 * each method's class.
	 */
	private record Placement(Scan scan, List<Part> parts, int[] owner, int[] fieldOwner, boolean[] keptMethod,
			boolean[] keptField) {

		Split write(ClassDefinition definition, Target target, boolean packageAccess) {
			boolean split = this.parts.size() > 1;
			// Per Methodref or Fieldref of the definition naming a moved own member, the
			// part (1..) that declares it; 0 for every other entry.
			int[] movedTo = new int[definition.cp().size() + 1];
			if (split) {
				Map<OwnCallGraph.Member, Integer> ownerByMember = new HashMap<>();
				for (int m = 0; m < this.scan.methods.size(); m++) {
					if (this.keptMethod[m] && this.owner[m] > 0) {
						ClassDefinition.Method method = this.scan.methods.get(m);
						ownerByMember.put(member(method.name(), method.descriptor()), this.owner[m]);
					}
				}
				for (int f = 0; f < this.scan.fields.size(); f++) {
					if (this.keptField[f] && this.fieldOwner[f] > 0) {
						ClassDefinition.Field field = this.scan.fields.get(f);
						ownerByMember.put(member(field.name(), field.descriptor()), this.fieldOwner[f]);
					}
				}
				for (int m = 0; m < this.scan.methods.size(); m++) {
					for (PoolEntry entry : this.scan.sites.get(m)) {
						OwnCallGraph.Member call = this.scan.ownMethod(entry);
						if (call == null) {
							call = this.scan.ownField(entry);
						}
						Integer part = call == null ? null : ownerByMember.get(call);
						if (part != null) {
							movedTo[entry.index()] = part;
						}
					}
				}
			}
			// The replay writes every branch that does not reach in its long form itself
			// (CodeReplay.farBranches); a short jump the writer still finds out of range
			// is a
			// replay bug, reported rather than papered over by rewriting every forward
			// branch of the method long.
			ClassFile classFile = ClassFile.of(
					ClassFile.ClassHierarchyResolverOption.of(StackMapFrames.resolver(target.classes())),
					ClassFile.StackMapsOption.GENERATE_STACK_MAPS, ClassFile.ShortJumpsOption.FAIL_ON_SHORT_JUMPS);
			byte[] mainBytes = this.writeClass(classFile, definition, target, 0, movedTo, split || packageAccess);
			Map<String, byte[]> written = new LinkedHashMap<>();
			for (int p = 1; p < this.parts.size(); p++) {
				written.put(this.parts.get(p).name, this.writeClass(classFile, definition, target, p, movedTo, true));
			}
			return new Split(mainBytes, written);
		}

		private byte[] writeClass(ClassFile classFile, ClassDefinition definition, Target target, int self,
				int[] movedTo, boolean split) {
			Part part = this.parts.get(self);
			ConstantPoolBuilder pool = ConstantPoolBuilder.of();
			ClassEntry thisClass = pool.classEntry(pool.utf8Entry(part.name));
			ClassEntry[] partClasses = new ClassEntry[this.parts.size()];
			UnaryOperator<PoolEntry> operand = entry -> {
				int moved = movedTo[entry.index()];
				if (moved == 0) {
					return entry;
				}
				ClassEntry owner = partClasses[moved];
				if (owner == null) {
					owner = pool.classEntry(pool.utf8Entry(this.parts.get(moved).name));
					partClasses[moved] = owner;
				}
				if (entry instanceof FieldRefEntry field) {
					return pool.fieldRefEntry(owner, field.nameAndType());
				}
				if (entry instanceof MethodHandleEntry handle) {
					MemberRefEntry reference = handle.reference();
					if (reference instanceof FieldRefEntry field) {
						return pool.methodHandleEntry(handle.kind(), pool.fieldRefEntry(owner, field.nameAndType()));
					}
					return pool.methodHandleEntry(handle.kind(), pool.methodRefEntry(owner, reference.nameAndType()));
				}
				return pool.methodRefEntry(owner, ((MethodRefEntry) entry).nameAndType());
			};
			try {
				return classFile.build(thisClass, pool, clb -> {
					clb.withVersion(target.majorVersion(), 0);
					if (self == 0) {
						this.writeHeader(clb, definition, split);
					}
					else {
						clb.withFlags(AccessFlag.ACC_SUPER | AccessFlag.ACC_FINAL | AccessFlag.ACC_SYNTHETIC);
						clb.withSuperclass(definition.superClass());
						for (int f : part.fields) {
							ClassDefinition.Field field = this.scan.fields.get(f);
							clb.withField(field.name(), field.descriptor(), field.access() & ~AccessFlag.ACC_PRIVATE);
						}
					}
					for (int m : part.methods) {
						ClassDefinition.Method method = this.scan.methods.get(m);
						if (method.body().size() > 0xFFFF) {
							// A longer body produces a class every JVM rejects with a
							// message that no longer names the culprit; fail here
							// instead.
							throw new IllegalArgumentException("method " + method.name().stringValue()
									+ ": method code exceeds the JVM's 65535-byte limit: " + method.body().size());
						}
						int access = split ? method.access() & ~AccessFlag.ACC_PRIVATE : method.access();
						clb.withMethod(method.name(), method.descriptor(), access,
								mb -> mb.withCode(cb -> CodeReplay.replay(method, cb, operand)));
					}
				});
			}
			catch (IllegalArgumentException ex) {
				String message = String.valueOf(ex.getMessage());
				if (message.startsWith(POOL_TOO_LARGE)) {
					throw new ConstantPoolOverflowException("class " + part.name + ": " + message);
				}
				if (message.startsWith("method ")) {
					throw ex;
				}
				// The generator appends a dump of the whole method to its first line,
				// which
				// already names the offset and the method.
				int end = message.indexOf('\n');
				throw new IllegalStateException(
						"writing class " + part.name + ": " + (end < 0 ? message : message.substring(0, end)), ex);
			}
		}

		private void writeHeader(ClassBuilder clb, ClassDefinition definition, boolean split) {
			clb.withFlags(definition.accessFlags());
			clb.withSuperclass(definition.superClass());
			clb.withInterfaces(definition.interfaces());
			for (int f = 0; f < definition.fields().size(); f++) {
				if (!this.keptField[f] || this.fieldOwner[f] > 0) {
					continue;
				}
				ClassDefinition.Field field = definition.fields().get(f);
				clb.withField(field.name(), field.descriptor(),
						split ? field.access() & ~AccessFlag.ACC_PRIVATE : field.access());
			}
		}

	}

	/**
	 * The definition walked once: every method's constant-pool operands, and the lookups
	 * the shake, the placement and the writing share. An entry is counted by its
	 * master-pool index.
	 */
	private static final class Scan {

		final ClassDefinition definition;

		final List<ClassDefinition.Method> methods;

		final List<ClassDefinition.Field> fields;

		/** Per method, the entry of every instruction that names one, in order. */
		final List<PoolEntry[]> sites = new ArrayList<>();

		final OwnCallGraph graph = new OwnCallGraph();

		/** The definition's own class, by name. */
		final String thisName;

		/** The master-pool indexes of the entries that take two slots (long, double). */
		private final BitSet wide = new BitSet();

		/** The master-pool indexes of the String entries the walk has met. */
		private final BitSet strings = new BitSet();

		private final int[] @Nullable [] closures;

		/** The indexes of the closure being made, empty between two. */
		private final BitSet closing = new BitSet();

		Scan(ClassDefinition definition) {
			this.definition = definition;
			this.methods = definition.methods();
			this.fields = definition.fields();
			this.thisName = definition.thisClass().asInternalName();
			for (ClassDefinition.Method method : this.methods) {
				MethodCode body = method.body();
				this.sites.add(operands(body));
				List<OwnCallGraph.Member> calls = new ArrayList<>();
				List<OwnCallGraph.Member> valueCalls = new ArrayList<>();
				List<OwnCallGraph.Member> fieldUses = new ArrayList<>();
				for (int i = 0; i < body.count(); i++) {
					PoolEntry entry = body.entry(i);
					if (entry == null) {
						continue;
					}
					OwnCallGraph.Member call = this.ownMethod(entry);
					if (call != null) {
						(body.throughValue(i) ? valueCalls : calls).add(call);
					}
					OwnCallGraph.Member field = this.ownField(entry);
					if (field != null) {
						fieldUses.add(field);
					}
				}
				this.graph.method(member(method.name(), method.descriptor()), calls, valueCalls, body.values(),
						fieldUses);
			}
			this.closures = new int[this.methods.size()][];
		}

		/** The entry of every instruction of a body that names one, in order. */
		private static PoolEntry[] operands(MethodCode body) {
			PoolEntry[] found = new PoolEntry[16];
			int count = 0;
			for (int i = 0; i < body.count(); i++) {
				PoolEntry entry = body.entry(i);
				if (entry != null) {
					if (count == found.length) {
						found = java.util.Arrays.copyOf(found, count * 2);
					}
					found[count++] = entry;
				}
			}
			return java.util.Arrays.copyOf(found, count);
		}

		/**
		 * The own-class method an entry invokes, or null when it is not a method
		 * reference to the definition's own class.
		 */
		OwnCallGraph.@Nullable Member ownMethod(PoolEntry entry) {
			if (entry instanceof MethodHandleEntry handle) {
				return this.ownMethod(handle.reference());
			}
			if (entry instanceof MemberRefEntry ref && !(entry instanceof FieldRefEntry)
					&& this.isThisClass(ref.owner())) {
				return member(ref.name(), ref.type());
			}
			return null;
		}

		OwnCallGraph.@Nullable Member ownField(PoolEntry entry) {
			if (entry instanceof MethodHandleEntry handle && handle.reference() instanceof FieldRefEntry ref) {
				return this.isThisClass(ref.owner()) ? member(ref.name(), ref.type()) : null;
			}
			if (entry instanceof FieldRefEntry ref && this.isThisClass(ref.owner())) {
				return member(ref.name(), ref.type());
			}
			return null;
		}

		// Identity by NAME, never by entry: the pool may hold two Class entries that
		// spell the same class, and a method is the same method whichever one its call
		// site used.
		private boolean isThisClass(ClassEntry owner) {
			return owner.name().equalsString(this.thisName);
		}

		/**
		 * A field survives when a surviving method references it (or nothing is shaken).
		 */
		boolean[] usedFields(boolean[] keptMethod, boolean shaking) {
			boolean[] kept = new boolean[this.fields.size()];
			Set<OwnCallGraph.Member> used = this.graph.usedFields(keptMethod);
			for (int f = 0; f < this.fields.size(); f++) {
				ClassDefinition.Field field = this.fields.get(f);
				kept[f] = !shaking || used.contains(member(field.name(), field.descriptor()));
			}
			return kept;
		}

		/**
		 * Whether a method has to stay in the class it was generated for, whatever the
		 * caller pins: an instance method or initializer (it is the object's), a
		 * {@code synchronized} one (its monitor is its class object, which other methods
		 * may share), and one that calls {@code MethodHandles.lookup()} (the lookup's
		 * class is the caller's).
		 */
		boolean staysInMain(int m) {
			ClassDefinition.Method method = this.methods.get(m);
			if ((method.access() & AccessFlag.ACC_STATIC) == 0
					|| (method.access() & AccessFlag.ACC_SYNCHRONIZED) != 0) {
				return true;
			}
			if (method.name().stringValue().startsWith("<")) {
				return true;
			}
			for (PoolEntry entry : this.sites.get(m)) {
				if (entry instanceof MemberRefEntry ref && !(entry instanceof FieldRefEntry)
						&& ref.owner().asInternalName().startsWith(METHOD_HANDLES)) {
					return true;
				}
			}
			return false;
		}

		/**
		 * The entries one class holding everything kept would need.
		 */
		BitSet oneClass(boolean[] keptMethod, boolean[] keptField) {
			BitSet all = new BitSet();
			IntPredicate into = index -> {
				boolean added = !all.get(index);
				all.set(index);
				return added;
			};
			this.close(this.definition.thisClass(), into);
			this.close(this.definition.superClass(), into);
			this.close(this.definition.codeName(), into);
			for (ClassEntry iface : this.definition.interfaces()) {
				this.close(iface, into);
			}
			for (int f = 0; f < this.fields.size(); f++) {
				if (keptField[f]) {
					this.close(this.fields.get(f).name(), into);
					this.close(this.fields.get(f).descriptor(), into);
				}
			}
			for (int m = 0; m < this.methods.size(); m++) {
				if (keptMethod[m]) {
					this.closeMethod(m, into);
				}
			}
			return all;
		}

		/** The slots an entry takes. */
		int slots(int index) {
			return this.wide.get(index) ? 2 : 1;
		}

		/** The pool size a set of entries makes, a two-slot entry counting two. */
		int sizeOf(BitSet entries) {
			return entries.cardinality() + this.wideIn(entries);
		}

		/** The String entries among a set. */
		int stringsIn(BitSet entries) {
			BitSet both = (BitSet) entries.clone();
			both.and(this.strings);
			return both.cardinality();
		}

		/** The String entries of a closure. */
		int stringsIn(int[] closure) {
			int count = 0;
			for (int index : closure) {
				if (this.strings.get(index)) {
					count++;
				}
			}
			return count;
		}

		/** The two-slot entries among a set, each counting one slot more. */
		private int wideIn(BitSet entries) {
			BitSet both = (BitSet) entries.clone();
			both.and(this.wide);
			return both.cardinality();
		}

		/**
		 * The entries a method's presence puts in a class's pool, components included: a
		 * list of their indexes, each once, as a method names a few hundred of the
		 * million a large program's pool holds.
		 */
		int[] methodClosure(int m) {
			int[] closure = this.closures[m];
			if (closure == null) {
				closure = this.closed(into -> this.closeMethod(m, into));
				this.closures[m] = closure;
			}
			return closure;
		}

		private int[] closed(Consumer<IntPredicate> walk) {
			IntStream.Builder found = IntStream.builder();
			walk.accept(index -> {
				if (this.closing.get(index)) {
					return false;
				}
				this.closing.set(index);
				found.add(index);
				return true;
			});
			int[] closure = found.build().toArray();
			for (int index : closure) {
				this.closing.clear(index);
			}
			return closure;
		}

		private void closeMethod(int m, IntPredicate into) {
			ClassDefinition.Method method = this.methods.get(m);
			this.close(method.name(), into);
			this.close(method.descriptor(), into);
			for (PoolEntry entry : this.sites.get(m)) {
				this.close(entry, into);
			}
			for (MethodCode.Handler handler : method.body().handlers()) {
				ClassEntry type = handler.catchType();
				if (type != null) {
					this.close(type, into);
				}
			}
			if (!method.lineNumbers().isEmpty()) {
				this.close(java.util.Objects.requireNonNull(this.definition.lineNumberTableName()), into);
			}
		}

		int[] closure(PoolEntry... entries) {
			return this.closed(into -> {
				for (PoolEntry entry : entries) {
					this.close(entry, into);
				}
			});
		}

		/**
		 * Adds an entry and its components to what is being gathered.
		 * @param into adds an index, {@code false} where it is there already
		 */
		private void close(PoolEntry entry, IntPredicate into) {
			int index = entry.index();
			if (!into.test(index)) {
				return;
			}
			switch (entry) {
				case ClassEntry type -> this.close(type.name(), into);
				case StringEntry string -> {
					this.strings.set(index);
					this.close(string.utf8(), into);
				}
				case NameAndTypeEntry nameAndType -> {
					this.close(nameAndType.name(), into);
					this.close(nameAndType.type(), into);
				}
				case MemberRefEntry ref -> {
					this.close(ref.owner(), into);
					this.close(ref.nameAndType(), into);
				}
				case MethodHandleEntry handle -> this.close(handle.reference(), into);
				default -> {
					if (entry.width() == 2) {
						this.wide.set(index);
					}
				}
			}
		}

	}

	/** One class being filled: its name, its entries and its methods. */
	private static final class Part {

		private final Scan scan;

		final String name;

		private final BitSet entries = new BitSet();

		private int size;

		private int strings;

		/**
		 * Whether a method was placed in this class or it is the main class: an empty
		 * part takes a method whatever its String constants.
		 */
		boolean holdsMethods;

		final List<Integer> methods = new ArrayList<>();

		final List<Integer> fields = new ArrayList<>();

		Part(Scan scan, String name) {
			this.scan = scan;
			this.name = name;
			// Every class names its superclass and its methods' Code attribute; a part
			// also names itself, a Class entry and its Utf8.
			this.include(scan.closure(scan.definition.superClass()));
			this.include(scan.closure(scan.definition.codeName()));
			if (!name.equals(scan.thisName)) {
				this.size += 2;
			}
			else {
				this.holdsMethods = true;
			}
		}

		int size() {
			return this.size;
		}

		/** The pool size this class would have with {@code closure} added. */
		int sizeWith(int[] closure) {
			int size = this.size;
			for (int index : closure) {
				if (!this.entries.get(index)) {
					size += this.scan.slots(index);
				}
			}
			return size;
		}

		/**
		 * Whether {@code closure} joins this class within {@code budget} entries and
		 * {@code stringLimit} String entries.
		 */
		boolean takes(int[] closure, int budget, int stringLimit) {
			int strings = this.strings;
			for (int index : closure) {
				if (!this.entries.get(index) && this.scan.strings.get(index)) {
					strings++;
				}
			}
			return this.sizeWith(closure) <= budget && (!this.holdsMethods || strings <= stringLimit);
		}

		void include(int[] closure) {
			for (int index : closure) {
				if (!this.entries.get(index)) {
					this.entries.set(index);
					this.size += this.scan.slots(index);
					if (this.scan.strings.get(index)) {
						this.strings++;
					}
				}
			}
		}

	}

	private static OwnCallGraph.Member member(Utf8Entry name, Utf8Entry descriptor) {
		return new OwnCallGraph.Member(name.stringValue(), descriptor.stringValue());
	}

}
