package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.jvm.AccessFlag;
import am.ik.jvm.ClassDefinition;
import am.ik.jvm.ConstantPool;
import am.ik.jvm.MethodCode;
import am.ik.rontolisp.ClosRegistry;
import org.jspecify.annotations.Nullable;

/**
 * The rank of an instance's layout, what {@code %obj-which} searches over on this
 * backend: a layout's place in the registry's order of registration, read where the
 * program runs from the instance's layout array, {@code _rank(Object)I}, through one
 * identity map -- {@code -1} for anything else. A site then finds its clause by a binary
 * search over the runs of ranks answering one clause
 * ({@link JvmObjCompiler#compileWhich}): the layouts of a class and the classes under it,
 * registered one after another, are one run.
 *
 * <p>
 * The map's keys are the layout constants ({@link JvmLispCompiler.LayoutPool}), each to
 * its rank where a site lists its tag: every instance the program makes, reads
 * ({@code #S}, which interns every structure's layout) or copies holds one of them, and a
 * tag no constant is made for is no instance's. It is made at the first call, by a
 * synchronized {@code _rankInit} filling a volatile field, of the constants by their
 * fields: no tag's text is written again. One compilation shares one of these, like the
 * layout pool, and a program with no {@code %obj-which} has none of its members.
 */
final class JvmStructRanks {

	/** The field holding the map, {@code IdentityHashMap<String[], Integer>}. */
	static final String FIELD = "_ranks";

	private static final String MAP_CLASS = "java/util/IdentityHashMap";

	private static final String MAP_DESC = "L" + MAP_CLASS + ";";

	/**
	 * The most entries one method fills: some 14 bytecodes each, under a method's 64 KB.
	 */
	private static final int FILL = 3000;

	/** The tags the sites list, with their ranks. */
	private final Map<String, Integer> ranked = new HashMap<>();

	private @Nullable Map<String, Integer> registryRanks;

	private @Nullable MethodRefEntry rankRef;

	/**
	 * The rank of a tag, recorded for the map; {@code -1} for a tag no layout is
	 * registered under (no instance carries it).
	 * @param registry the compilation's registry
	 * @param tag the instance tag
	 * @return the tag's place in the order of registration
	 */
	int rank(ClosRegistry registry, String tag) {
		Map<String, Integer> ranks = this.registryRanks;
		if (ranks == null) {
			ranks = new HashMap<>();
			for (String registered : registry.layouts().keySet()) {
				ranks.put(registered, ranks.size());
			}
			this.registryRanks = ranks;
		}
		Integer rank = ranks.get(tag);
		if (rank == null) {
			return -1;
		}
		this.ranked.put(tag, rank);
		return rank;
	}

	/**
	 * {@code _rank(Object)I}, the method a site calls.
	 * @param cp the constant pool
	 * @param className the class being emitted
	 * @return the method's reference
	 */
	MethodRefEntry rankMethod(ConstantPool cp, String className) {
		MethodRefEntry ref = this.rankRef;
		if (ref == null) {
			ref = cp.methodRef(cp.classEntry(className), "_rank", "(Ljava/lang/Object;)I");
			this.rankRef = ref;
		}
		return ref;
	}

	/**
	 * Adds the map's field, {@code _rank} and the methods filling the map, where a site
	 * called {@code _rank}; else nothing.
	 * @param definition the class being assembled
	 * @param cp the constant pool
	 * @param thisClass the class
	 * @param stringArrayClass the {@code [Ljava/lang/String;} class entry
	 * @param constants the layout constants, by tag
	 */
	void addMembers(ClassDefinition.Builder definition, ConstantPool cp, ClassEntry thisClass,
			ClassEntry stringArrayClass, Map<String, FieldRefEntry> constants) {
		MethodRefEntry rank = this.rankRef;
		if (rank == null) {
			return;
		}
		FieldRefEntry map = cp.fieldRef(thisClass, cp.utf8Entry(FIELD), cp.utf8Entry(MAP_DESC));
		ClassEntry mapClass = cp.classEntry(MAP_CLASS);
		ClassEntry objectArray = cp.classEntry("[Ljava/lang/Object;");
		ClassEntry integerClass = cp.classEntry("java/lang/Integer");
		MethodRefEntry init = cp.methodRef(thisClass, "_rankInit", "()" + MAP_DESC);
		definition.addField(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC | AccessFlag.ACC_VOLATILE,
				map.nameAndType().name(), map.nameAndType().type());

		// _rank(x): the rank of x's layout, -1 for no instance or a tag no site lists
		MethodCode code = new MethodCode();
		MethodCode.Label miss = code.newLabel();
		code.aload(0).instanceOf(objectArray).ifeq(miss);
		code.aload(0).checkcast(objectArray).arraylength().ifeq(miss);
		code.aload(0).checkcast(objectArray).iconst_0().aaload().astore(1);
		code.aload(1).instanceOf(stringArrayClass).ifeq(miss);
		code.getstatic(map).dup();
		MethodCode.Label made = code.newLabel();
		code.ifnonnull(made);
		code.pop().invokestatic(init);
		code.labelBinding(made);
		code.aload(1).invokevirtual(cp.methodRef(mapClass, "get", "(Ljava/lang/Object;)Ljava/lang/Object;")).dup();
		MethodCode.Label none = code.newLabel();
		code.ifnull(none);
		code.checkcast(integerClass).invokevirtual(cp.methodRef(integerClass, "intValue", "()I")).ireturn();
		code.labelBinding(none);
		code.pop();
		code.labelBinding(miss);
		code.iconst_m1().ireturn();
		definition.addMethod(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, rank.nameAndType().name(),
				rank.nameAndType().type(), code);

		// _rankFill$k(map): the entries of the constants, at most FILL a method
		List<Map.Entry<FieldRefEntry, Integer>> entries = new ArrayList<>();
		this.ranked.forEach((tag, place) -> {
			FieldRefEntry constant = constants.get(tag);
			if (constant != null) {
				entries.add(Map.entry(constant, place));
			}
		});
		entries.sort(Map.Entry.comparingByValue());
		MethodRefEntry put = cp.methodRef(mapClass, "put", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;");
		MethodRefEntry valueOf = cp.methodRef(integerClass, "valueOf", "(I)Ljava/lang/Integer;");
		List<MethodRefEntry> fills = new ArrayList<>();
		for (int from = 0; from < entries.size(); from += FILL) {
			MethodRefEntry fill = cp.methodRef(thisClass, "_rankFill$" + fills.size(), "(" + MAP_DESC + ")V");
			code = new MethodCode();
			for (Map.Entry<FieldRefEntry, Integer> entry : entries.subList(from,
					Math.min(entries.size(), from + FILL))) {
				code.aload(0).getstatic(entry.getKey()).loadConstant(cp, entry.getValue()).invokestatic(valueOf);
				code.invokevirtual(put).pop();
			}
			code.return_();
			definition.addMethod(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC, fill.nameAndType().name(),
					fill.nameAndType().type(), code);
			fills.add(fill);
		}

		// _rankInit(): the map, made once
		code = new MethodCode();
		MethodCode.Label done = code.newLabel();
		code.getstatic(map).dup().ifnonnull(done);
		code.pop().new_(mapClass).dup().invokespecial(cp.methodRef(mapClass, "<init>", "()V")).astore(0);
		for (MethodRefEntry fill : fills) {
			code.aload(0).invokestatic(fill);
		}
		code.aload(0).dup().putstatic(map);
		code.labelBinding(done);
		code.areturn();
		definition.addMethod(AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC | AccessFlag.ACC_SYNCHRONIZED,
				init.nameAndType().name(), init.nameAndType().type(), code);
	}

}
