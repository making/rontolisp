package am.ik.rontolisp.java;

import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;

/**
 * How the names of a Java program are spelled as Common Lisp symbol names.
 *
 * <p>
 * A name is kept VERBATIM whenever it contains an ASCII lowercase letter: every canonical
 * name the pipeline dispatches on is upcased ({@code .kb/reader-case-upcase.md}), so such
 * a name can never reach a built-in, a lambda-list keyword or {@code T}/{@code NIL}. Any
 * other name ({@code X}, {@code T}, {@code IO}, {@code A.MAX}) is escaped behind
 * {@link #PREFIX}. An identifier holds no {@code %}, so the prefix is no identifier's
 * start and the mapping is injective.
 *
 * <p>
 * A class is named by {@link JavaClass#lispName}; a method's function carries its
 * signature, {@code Shapes.apply(Scorer,String)}, so overloads never meet; what the
 * lowering generates for itself starts with a {@code %} and holds a lowercase letter
 * ({@code %t3}, {@code %fn}); the run-time helpers are {@code rontolisp::%java-} names.
 */
final class JavaNames {

	/** What an escaped name starts with. Contains a lowercase letter on purpose. */
	static final String PREFIX = "j%";

	private JavaNames() {
	}

	static String mangle(String name) {
		for (int i = 0; i < name.length(); i++) {
			char c = name.charAt(i);
			if (c >= 'a' && c <= 'z') {
				return name;
			}
		}
		return PREFIX + name;
	}

	static LispSymbol symbol(String name) {
		return new LispSymbol(mangle(name));
	}

	/**
	 * The structure a class is, named as the class is at run time ({@code Outer$Inner},
	 * {@code java.lang.ThreadLocal}): the name is what {@code Object.toString()} reads.
	 */
	static LispSymbol structure(JavaClass declaration) {
		return symbol(declaration.binaryName);
	}

	/**
	 * What the name of the class of an interface's lambdas ends with, after the
	 * interface's binary name: a framework tells a lambda's class by it, as it does a
	 * JDK's ({@code Main$$Lambda/0x..}).
	 */
	static final String LAMBDAS = "$$Lambda";

	/**
	 * The structure a lambda made for an interface is where the program can tell its
	 * interface, named as its class is: what {@code Object.toString()} reads of a lambda,
	 * and what finds its class by the structure's tag.
	 */
	static LispSymbol lambdas(JavaClass target) {
		return symbol(target.binaryName + LAMBDAS);
	}

	/** The structure's predicate: {@code instanceof} of a class. */
	static LispSymbol predicate(JavaClass declaration) {
		return symbol(declaration.lispName() + "?");
	}

	/** The structure's constructor, which runs no Java constructor. */
	static LispSymbol allocator(JavaClass declaration) {
		return symbol("%make-" + declaration.lispName());
	}

	/** What the accessors of a class's own fields start with. */
	static LispSymbol accessorPrefix(JavaClass declaration) {
		return new LispSymbol(declaration.lispName() + ".");
	}

	/** An instance field's slot: the accessor is the class's prefix and this. */
	static LispSymbol slot(String field) {
		return symbol(field);
	}

	static LispSymbol accessor(JavaClass.Field field) {
		return new LispSymbol(field.owner.lispName() + "." + mangle(field.slot()));
	}

	/** A static field's global variable. */
	static LispSymbol global(JavaClass.Field field) {
		return symbol(field.owner.lispName() + "." + field.name);
	}

	/**
	 * A method's function; a constructor's is the one run on an instance made already.
	 */
	static LispSymbol function(JavaClass.Method method) {
		JavaClass.Method.Told told = method.told;
		if (told != null) {
			// which the report of where a condition passed reads as the method's own name
			return new LispSymbol(function(told.of()).name() + "%" + told.number());
		}
		String name = method.owner.lispName() + "." + method.signature();
		return symbol(method.lispEntry && !method.isConstructor() ? name + JAVA_SIDE : name);
	}

	/**
	 * What the function a program calls a method by ends in where Common Lisp calls it by
	 * another ({@link JavaClass.Method#lispEntry}), which the report of where a condition
	 * passed reads as the method's own name ({@code UncaughtReport.JAVA_SIDE}).
	 */
	static final String JAVA_SIDE = "%java";

	/**
	 * The function Common Lisp calls a method or a constructor by, converting what
	 * crosses ({@link JavaClass.Method#lispEntry}).
	 */
	static LispSymbol lispEntry(JavaClass.Method method) {
		return symbol(method.owner.lispName() + "."
				+ (method.isConstructor() ? "new" + method.parameterList() : method.signature()));
	}

	/** The function running a class's static initialization at its first use. */
	static LispSymbol initializer(JavaClass declaration) {
		return symbol(declaration.lispName() + LispNames.JAVA_CLASS_INITIALIZATION);
	}

	/**
	 * The function running a class's static initializers, its superclass's initialization
	 * first, where the steps around them are the program's one function.
	 */
	static LispSymbol initializers(JavaClass declaration) {
		return symbol(declaration.lispName() + LispNames.JAVA_CLASS_INITIALIZERS);
	}

	/** The variable telling that a class's static initialization has started. */
	static LispSymbol initialized(JavaClass declaration) {
		return symbol(declaration.lispName() + LispNames.JAVA_CLASS_INITIALIZATION + "%done");
	}

	/** The function making an instance and running a constructor on it. */
	static LispSymbol creator(JavaClass.Method constructor) {
		JavaClass.Method.Told told = constructor.told;
		if (told != null) {
			return new LispSymbol(creator(told.of()).name() + "%" + told.number());
		}
		String name = constructor.owner.lispName() + ".new" + constructor.parameterList();
		return symbol(constructor.lispEntry ? name + JAVA_SIDE : name);
	}

	/** The function choosing a method's implementation by the receiver's class. */
	static LispSymbol dispatcher(JavaClass receiver, JavaClass.Method method) {
		return symbol(receiver.lispName() + "." + method.signature() + "%v");
	}

	/** The function answering a type's values as text, {@code "null"} for a null. */
	static LispSymbol text(JavaClass receiver) {
		return symbol(receiver.lispName() + ".toString()%s");
	}

	/** The function answering {@code instanceof} of an interface. */
	static LispSymbol interfaceTest(JavaClass declaration) {
		return symbol(declaration.lispName() + INTERFACE_TEST);
	}

	private static final String INTERFACE_TEST = "%is";

	/**
	 * The function answering the value it is given, refused where it is not of the type
	 * its type argument says.
	 * @param type a class's name, or an array type's descriptor
	 */
	static LispSymbol valueTest(String type) {
		return new LispSymbol(type + "%as");
	}

	/**
	 * Whether a function reads a slot ({@link #accessor}), tests a class or makes a
	 * structure of the slots it is given: a name none of the others has.
	 */
	static boolean isRead(String function) {
		if (function.indexOf('(') >= 0 || function.indexOf(':') >= 0) {
			return false;
		}
		if (function.startsWith("%make-") || function.endsWith("?") || function.endsWith(INTERFACE_TEST)) {
			return true;
		}
		String slot = function.substring(function.lastIndexOf('.') + 1);
		if (slot.length() == function.length()) {
			return false;
		}
		// a slot's name is an identifier, escaped, or numbered where it hides another
		String named = slot.startsWith(PREFIX) ? slot.substring(PREFIX.length())
				: slot.startsWith("%") ? slot.substring(1) : slot;
		int hiding = named.indexOf('%');
		return isIdentifier(hiding < 0 ? named : named.substring(0, hiding))
				&& (hiding < 0 || named.substring(hiding + 1).chars().allMatch(Character::isDigit));
	}

	/** Whether a variable is a method's own, a local or a temporary: no static field. */
	static boolean isLocal(String variable) {
		return variable.indexOf('.') < 0 && variable.indexOf(':') < 0 && !variable.startsWith("*");
	}

	private static boolean isIdentifier(String name) {
		return !name.isEmpty() && Character.isJavaIdentifierStart(name.charAt(0))
				&& name.chars().allMatch(Character::isJavaIdentifierPart);
	}

}
