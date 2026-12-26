package am.ik.rontolisp;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

/**
 * The names the compiler gives what it makes out of something that has a name of its own:
 * {@code %OWNER--role}, the {@code %} after the package qualifier where the owner has
 * one, with a number after the role where one owner has several. A role is lower case,
 * which no symbol a standard read produces is, so a program defines no such name by
 * accident and is told of none: what calls such a function was made with it, or holds it
 * as a value. A pass that makes a function names it here, so whoever asks whether a name
 * is the program's ({@link #isMinted}) or what a report calls the function
 * ({@link #read}) needs no list of the passes.
 */
public enum MintedName {

	/** The body of a method, numbered within its generic function. */
	METHOD("m"),

	/** What a generic function on a built-in's name falls back to: the built-in. */
	BUILTIN("builtin"),

	/** The dispatcher of a generic function whose name the backends lower. */
	DISPATCHER("dispatch"),

	/**
	 * The variable saying that a later method table of a generic function is in effect.
	 */
	METHOD_TABLE("gen"),

	/** The variable holding the value of a computed {@code (eql form)} specializer. */
	EQL_SPECIALIZER("eql"),

	/** The keyword constructor {@code make-instance} calls for a class. */
	CONSTRUCTOR("new"),

	/** What brings an instance of a replaced class definition to a later one. */
	INSTANCE_UPDATE("update"),

	/** The reader of a slot name whose place depends on the instance's class. */
	SLOT_READER("read"),

	/** The writer of such a slot name. */
	SLOT_WRITER("write"),

	/** One of the definitions of a name whose function is looked up when it is called. */
	DEFINITION("def"),

	/**
	 * The expansion of a macro of the program's, as the compiled {@code eval} runs it.
	 */
	MACRO_ROW("row"),

	/** A literal form given to {@code eval} or {@code compile}, compiled ahead. */
	EVALUATED("ahead"),

	/** One of the functions a shared dispatch is cut into. */
	PART("p"),

	/** What a shared dispatch over the classes calls for one of them. */
	ARM("arm");

	private static final String INFIX = "--";

	private static final Map<String, MintedName> BY_ROLE = Arrays.stream(values())
		.collect(Collectors.toUnmodifiableMap(minted -> minted.role, Function.identity()));

	private final String role;

	MintedName(String role) {
		this.role = role;
	}

	/**
	 * What a minted name says.
	 *
	 * @param owner the name it was made from
	 * @param kind what it is to its owner
	 * @param number which of several it is, empty where an owner has one
	 */
	public record Reading(String owner, MintedName kind, String number) {
	}

	/**
	 * The name of the one thing of this kind an owner has.
	 * @param owner the owner's name
	 * @return the name
	 */
	public String of(String owner) {
		return of(owner, "");
	}

	/**
	 * The name of one of the things of this kind an owner has.
	 * @param owner the owner's name
	 * @param number which one
	 * @return the name
	 */
	public String of(String owner, int number) {
		return of(owner, Integer.toString(number));
	}

	/**
	 * The name of one of the things of this kind an owner has.
	 * @param owner the owner's name
	 * @param number which one: digits, and a dash between those of one inside another
	 * @return the name
	 */
	public String of(String owner, String number) {
		PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(owner);
		return (qualified == null ? "%" + owner : qualifier(qualified) + "%" + qualified.member()) + INFIX + this.role
				+ number;
	}

	/**
	 * The name something of this kind was made from.
	 * @param name a name
	 * @return the owner's name, or {@code null} when the name is not of this kind
	 */
	public @Nullable String ownerOf(String name) {
		Reading reading = read(name);
		return reading != null && reading.kind() == this ? reading.owner() : null;
	}

	/**
	 * Whether a name is the compiler's.
	 * @param name a name
	 * @return whether {@link #of} made it
	 */
	public static boolean isMinted(String name) {
		return read(name) != null;
	}

	/**
	 * Reads a minted name back.
	 * @param name a name
	 * @return what it says, or {@code null} when it is none of the compiler's
	 */
	public static @Nullable Reading read(String name) {
		int infix = name.lastIndexOf(INFIX);
		if (infix < 0) {
			return null;
		}
		int start = infix + INFIX.length();
		int end = start;
		while (end < name.length() && name.charAt(end) >= 'a' && name.charAt(end) <= 'z') {
			end++;
		}
		MintedName kind = BY_ROLE.get(name.substring(start, end));
		if (kind == null) {
			return null;
		}
		for (int i = end; i < name.length(); i++) {
			char c = name.charAt(i);
			if (c != '-' && (c < '0' || c > '9')) {
				return null;
			}
		}
		PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(name.substring(0, infix));
		String member = qualified == null ? name.substring(0, infix) : qualified.member();
		if (member.length() < 2 || member.charAt(0) != '%') {
			return null;
		}
		return new Reading((qualified == null ? "" : qualifier(qualified)) + member.substring(1), kind,
				name.substring(end));
	}

	private static String qualifier(PackageRegistry.QualifiedName name) {
		return name.pkg() + (name.internal() ? "::" : ":");
	}

}
