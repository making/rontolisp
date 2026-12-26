package am.ik.rontolisp.macro;

import java.util.Collection;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import am.ik.rontolisp.LispNames;

/**
 * The text of a {@code %baked-access%} row ({@link LispMacroExpander#injectBakedAccess}):
 * the symbol and the status a package answers for each name it holds, as items of a mark
 * -- a control character -- and what follows it up to the next one.
 * <ul>
 * <li>{@link #INHERITED}, {@link #EXTERNAL}, {@link #INTERNAL}: the head of a group. The
 * mark is the status of the names after it, the text what their spellings have before the
 * name: a home package's qualifier, {@code ":"}, or nothing.</li>
 * <li>{@link #ALIASES}: the head of a group whose names all answer the one symbol its
 * text spells, with the status of the head before it.</li>
 * <li>A mark below those, K + 1: a name, whose first K characters are those of the name
 * before it; the text is the rest of it.</li>
 * </ul>
 * A mark ends the text before it, so no length is spelled and a name costs one character
 * beside its own; a name that holds a control character is not packed ({@link #packs}).
 */
final class PackedAccess {

	/** The mark of a group of inherited names; the marks of names are below it. */
	private static final int INHERITED = 28;

	private static final int EXTERNAL = 29;

	private static final int INTERNAL = 30;

	private static final int ALIASES = 31;

	private PackedAccess() {
	}

	/**
	 * What a package answers for a name.
	 *
	 * @param name the name
	 * @param spelling the canonical spelling of the symbol
	 * @param status {@code :external}, {@code :internal} or {@code :inherited}
	 */
	record Entry(String name, String spelling, String status) {
	}

	/**
	 * Whether a row can hold a spelling or a name.
	 * @param text the spelling or the name
	 * @return whether no character of it is a mark
	 */
	static boolean packs(String text) {
		return text.chars().noneMatch(ch -> ch <= ALIASES);
	}

	/**
	 * Packs what a package answers.
	 * @param entries one entry per name, in any order
	 * @return the text, empty when there is nothing to pack
	 */
	static String pack(Collection<Entry> entries) {
		SortedMap<Integer, Groups> statuses = new TreeMap<>();
		for (Entry entry : entries) {
			statuses.computeIfAbsent(mark(entry.status()), mark -> new Groups()).add(entry);
		}
		StringBuilder packed = new StringBuilder();
		String[] previous = { "" };
		statuses.forEach((mark, groups) -> {
			if (groups.prefixed.isEmpty()) {
				packed.append((char) mark.intValue());
			}
			groups.prefixed.forEach((prefix, names) -> group(packed, mark, prefix, names, previous));
			groups.aliases.forEach((spelling, names) -> group(packed, ALIASES, spelling, names, previous));
		});
		return packed.toString();
	}

	private static void group(StringBuilder packed, int mark, String text, Collection<String> names,
			String[] previous) {
		packed.append((char) mark).append(text);
		for (String name : names) {
			int limit = Math.min(INHERITED - 2, Math.min(previous[0].length(), name.length()));
			int shared = 0;
			while (shared < limit && previous[0].charAt(shared) == name.charAt(shared)) {
				shared++;
			}
			if (shared > 0 && Character.isHighSurrogate(name.charAt(shared - 1))) {
				shared--;
			}
			packed.append((char) (shared + 1)).append(name, shared, name.length());
			previous[0] = name;
		}
	}

	private static int mark(String status) {
		return switch (status) {
			case LispNames.STATUS_INHERITED -> INHERITED;
			case LispNames.STATUS_EXTERNAL -> EXTERNAL;
			case LispNames.STATUS_INTERNAL -> INTERNAL;
			default -> throw new IllegalArgumentException(status);
		};
	}

	/** The names of one status, by what their spellings have before the name. */
	private static final class Groups {

		final SortedMap<String, Collection<String>> prefixed = new TreeMap<>();

		final SortedMap<String, Collection<String>> aliases = new TreeMap<>();

		void add(Entry entry) {
			String spelling = entry.spelling();
			boolean suffixed = spelling.endsWith(entry.name());
			Map<String, Collection<String>> groups = suffixed ? this.prefixed : this.aliases;
			String text = suffixed ? spelling.substring(0, spelling.length() - entry.name().length()) : spelling;
			groups.computeIfAbsent(text, key -> new java.util.TreeSet<>()).add(entry.name());
		}

	}

	/**
	 * The walk over the items of the text {@code %baf-s}, each the mark {@code %baf-m}
	 * and what follows it, {@code %baf-v}, while {@code MARK} reads one at
	 * {@code %baf-i}; {@code NEXT} is the code behind {@code %baf-j}, which it moves
	 * there. The range the counters are declared in keeps them unboxed at the default
	 * level.
	 */
	private static final String ITEMS = """
			(let ((%baf-i START) (%baf-j 0) (%baf-m 0) (%baf-n "")LOCALS)
			  (declare (type (integer -1 1000000000) %baf-i %baf-j %baf-m))
			  (while MARK
			    (setq %baf-j %baf-i)
			    (while (< ALIASES NEXT))
			    (let ((%baf-v (%substring %baf-s (+ %baf-i 1) %baf-j)))
			      (setq %baf-i %baf-j)
			      ITEM)))""".replace("ALIASES", Integer.toString(ALIASES));

	/** The name an item holds, from the one before it, both {@code %baf-n}. */
	private static final String NAME = "(setq %baf-n (%string-concat (%substring %baf-n 0 (- %baf-m 1)) %baf-v))";

	/**
	 * The {@code (%baked-access-fill table text)} defun, the decoder: each name of the
	 * text put into an {@code equal} hash table as {@code (symbol . status)}.
	 * @param aliases whether a text has groups of aliases
	 * @return the source of the defun
	 */
	static String decoder(boolean aliases) {
		String status = "(setq %baf-a (if (= %baf-m EXTERNAL) :external (if (= %baf-m INTERNAL) :internal :inherited)))";
		return "(defun %baked-access-fill (%baf-h %baf-s) " + ITEMS.replace("START", "0")
			.replace("MARK", "(< 0 (setq %baf-m (%string-code %baf-s %baf-i)))")
			.replace("NEXT", "(%string-code %baf-s (setq %baf-j (+ %baf-j 1)))")
			.replace("LOCALS", " (%baf-p \"\") (%baf-a nil)" + (aliases ? " (%baf-q nil)" : ""))
			.replace("ITEM", """
					(if (< %baf-m INHERITED)
					    (progn
					      NAME
					      (setf (gethash %baf-n %baf-h) (cons (intern SPELLING) %baf-a)))
					    (progn
					      (setq %baf-p %baf-v)
					      STATUS))""")
			.replace("NAME", NAME)
			.replace("SPELLING",
					aliases ? "(if %baf-q %baf-p (%string-concat %baf-p %baf-n))" : "(%string-concat %baf-p %baf-n)")
			.replace("STATUS", aliases ? "(if (setq %baf-q (= %baf-m ALIASES)) nil " + status + ")" : status)
			.replace("ALIASES", Integer.toString(ALIASES))
			.replace("INHERITED", Integer.toString(INHERITED))
			.replace("EXTERNAL", Integer.toString(EXTERNAL))
			.replace("INTERNAL", Integer.toString(INTERNAL)) + ")";
	}

	/**
	 * The text {@link #nameDecoder} decodes: a row's, with the head of an empty group
	 * behind it.
	 * @param entries the entries of one group whose spellings are the names
	 * @return the text
	 */
	static String packNames(Collection<Entry> entries) {
		return pack(entries) + (char) INHERITED;
	}

	/**
	 * The form that puts the names of the text {@code %baf-s} ({@link #packNames}) into
	 * the hash table {@code %baf-h}, each as {@code t}: no symbol is made of one. It
	 * reads by {@code char}, which most programs have, where {@code %string-code} is a
	 * function more; the head behind the names ends both loops.
	 * @return the source of the form
	 */
	static String nameDecoder() {
		return ITEMS.replace("START", "1")
			.replace("MARK", "(< (setq %baf-m (char-code (char %baf-s %baf-i))) INHERITED)")
			.replace("NEXT", "(char-code (char %baf-s (setq %baf-j (+ %baf-j 1))))")
			.replace("LOCALS", "")
			.replace("ITEM", "(progn NAME (setf (gethash %baf-n %baf-h) t))")
			.replace("NAME", NAME)
			.replace("INHERITED", Integer.toString(INHERITED));
	}

}
