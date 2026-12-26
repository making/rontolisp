package am.ik.rontolisp.macro;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Set;

import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.MintedName;
import org.jspecify.annotations.Nullable;

/**
 * The site of a literal form compiled ahead a compile failed on
 * ({@code eval/CompiledAheadForms}): the form handed to {@code eval} or {@code compile}
 * became a function of its own ({@link #functionName}), and a pass or a backend failing
 * on that function -- or on a definition hoisted out of it -- marks the failure with the
 * site, so the compile runs again with the site left to the compiled {@code eval}. The
 * mark rides as a SUPPRESSED exception: the failure keeps its type and its message for
 * every other reader.
 */
public final class CompiledAheadSite extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/**
	 * The functions the definitions a site's function holds expand to, by name, to the
	 * site: what the compile in flight on this thread derived from each site
	 * ({@link #derive}), so a failure in a constructor or an accessor is the site's too.
	 */
	private static final ThreadLocal<java.util.Map<String, String>> DERIVED = ThreadLocal
		.withInitial(java.util.HashMap::new);

	private final String id;

	private CompiledAheadSite(String id) {
		super(id, null, false, false);
		this.id = id;
	}

	/**
	 * The name of the function a site becomes.
	 * @param id the site's id: digits, and a dash between those of one inside another
	 * @return the name
	 */
	public static String functionName(String id) {
		return MintedName.EVALUATED.of(LispNames.EVAL, id);
	}

	/**
	 * The id of the site a function name names, or null for any other name.
	 * @param functionName a function's name
	 * @return the id, or null
	 */
	public static @Nullable String siteOf(@Nullable String functionName) {
		if (functionName == null) {
			return null;
		}
		String id = namedSite(functionName);
		return id != null ? id : DERIVED.get().get(functionName);
	}

	/** The id of the site whose own function a name is, or null for any other name. */
	private static @Nullable String namedSite(String functionName) {
		MintedName.Reading minted = MintedName.read(functionName);
		return minted != null && minted.kind() == MintedName.EVALUATED ? minted.number() : null;
	}

	/**
	 * Forgets what an earlier compile on this thread derived from its sites: a compile's
	 * definition walk starts here.
	 */
	public static void startDeriving() {
		DERIVED.get().clear();
	}

	/**
	 * Records that a function a definition expands to came from the definition a site's
	 * function holds, or is that function.
	 * @param functionName the function
	 * @param origin the function of the site the definition stood in, or null
	 */
	public static void derive(@Nullable String functionName, @Nullable String origin) {
		String id = siteOf(origin);
		if (functionName != null && id != null && siteOf(functionName) == null) {
			DERIVED.get().put(functionName, id);
		}
	}

	/**
	 * Marks a failure with the site whose function it came from, when the function is a
	 * site's.
	 * @param failure the failure
	 * @param functionName the function the failing form belongs to, or null
	 * @return the failure
	 */
	public static RuntimeException mark(RuntimeException failure, @Nullable String functionName) {
		String id = siteOf(functionName);
		if (id != null && sites(failure).isEmpty()) {
			failure.addSuppressed(new CompiledAheadSite(id));
		}
		return failure;
	}

	/**
	 * Marks a failure with the site the failing top-level form came from, when it is a
	 * site's function or a function derived from one.
	 * @param failure the failure
	 * @param form the top-level form a pass failed on
	 * @return the failure
	 */
	public static RuntimeException markForm(RuntimeException failure, am.ik.rontolisp.LispVal form) {
		return mark(failure, definedName(form));
	}

	/**
	 * The name a {@code (defun NAME ...)} defines, or null for any other form.
	 * @param form a top-level form
	 * @return the name, or null
	 */
	public static @Nullable String definedName(am.ik.rontolisp.LispVal form) {
		return form instanceof am.ik.rontolisp.LispCons cons && cons.car() instanceof LispSymbol head
				&& am.ik.rontolisp.LispNames.DEFUN.equals(head.name())
				&& cons.cdr() instanceof am.ik.rontolisp.LispCons rest && rest.car() instanceof LispSymbol name
						? name.name() : null;
	}

	/**
	 * Marks a failure no site's function or definition was the subject of with the sites
	 * whose calls stand in the failing form: what their functions define was hoisted
	 * right ahead of it, and a definition of the form may clash with one of theirs (a
	 * generic function a test redefines through {@code eval} with another lambda list).
	 * @param failure the failure
	 * @param form the top-level form a pass failed on
	 * @return the failure
	 */
	public static RuntimeException markCalls(RuntimeException failure, am.ik.rontolisp.LispVal form) {
		if (!sites(failure).isEmpty()) {
			return failure;
		}
		Set<String> called = new LinkedHashSet<>();
		am.ik.rontolisp.LispTrees.anyCons(form, cons -> {
			if (cons.car() instanceof LispSymbol head && namedSite(head.name()) instanceof String id) {
				called.add(id);
			}
			return false;
		});
		for (String id : called) {
			failure.addSuppressed(new CompiledAheadSite(id));
		}
		return failure;
	}

	/**
	 * Marks a failure with the sites of the other failures a pass met before it, which it
	 * went on past.
	 * @param failure the failure the pass throws
	 * @param others the failures it went on past
	 * @return the failure
	 */
	public static RuntimeException gather(RuntimeException failure, java.util.List<RuntimeException> others) {
		Set<String> marked = sites(failure);
		for (RuntimeException other : others) {
			for (String id : sites(other)) {
				if (marked.add(id)) {
					failure.addSuppressed(new CompiledAheadSite(id));
				}
			}
		}
		return failure;
	}

	/**
	 * The sites a failure is marked with, through its causes.
	 * @param failure the failure
	 * @return the ids, in the order met
	 */
	public static Set<String> sites(Throwable failure) {
		Set<String> ids = new LinkedHashSet<>();
		Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		Deque<Throwable> pending = new ArrayDeque<>();
		pending.push(failure);
		while (!pending.isEmpty()) {
			Throwable next = pending.pop();
			if (!seen.add(next)) {
				continue;
			}
			if (next instanceof CompiledAheadSite site) {
				ids.add(site.id);
			}
			for (Throwable suppressed : next.getSuppressed()) {
				pending.push(suppressed);
			}
			if (next.getCause() != null) {
				pending.push(next.getCause());
			}
		}
		return ids;
	}

}
