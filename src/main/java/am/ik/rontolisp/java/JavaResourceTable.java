package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

/**
 * The files a resource name computed where the program runs may find, which the program
 * carries: those of its source tree, where a lookup through the program's loader computes
 * a name, and those of every root of its source path. A lookup of a name computed in full
 * selects every file of a place but a source file ({@code .java}) and a class file
 * ({@code .class}) -- of a jar, which holds the sources of a library's classes, a Kotlin
 * source ({@code .kt}) too, a class file of the library's own jar --, and every directory
 * as what it answers, its name ending in {@code /}; a name of a constant prefix or suffix
 * those it may name; {@code ResourceBundle.getBundle} the {@code .properties} files of
 * the bundles it may name. An entry whose name starts with a dot is left out, and the
 * entries of a directory are taken in the order of their names, so that what is carried
 * does not depend on the host. What a build left -- Maven's {@code META-INF/maven/}
 * files, the directories holding a class file -- is in the table only where the program
 * names it ({@link #optional()}, {@link #text}). More than {@link #FILES} files or
 * {@link #OCTETS} octets to carry, or more than {@link #VISITS} entries to look at, are
 * refused: a tree whose top is a home directory is not carried.
 * <p>
 * The table is a text the run time reads once ({@code rontolisp.internal.ResourceTable}):
 * for each place holding a file a letter ({@code T} the tree, {@code D} a directory of
 * the source path, {@code J} a jar), its count of files and a {@code ;}, then for each
 * file the length of its name, a {@code ;}, the name, the count of its octets, a
 * {@code ;} and the octets, one character an octet. The tree comes first, then the roots
 * in their order. Where a place is on the machine compiling the program is not written: a
 * resource's URL is a native image's, which names none.
 */
final class JavaResourceTable {

	/** The most files the places hold together. */
	static final int FILES = 10_000;

	/** The most octets the places' files hold together. */
	static final long OCTETS = 16L << 20;

	/**
	 * The most entries of directories looked at, files left out and directories included.
	 */
	static final int VISITS = 100_000;

	/** The index of the place of what Mockito finds its plugins by, before any other. */
	static final int PLUGINS = -2;

	/** The places, by index: the tree's -1, a root's its index in the source path. */
	private final Map<Integer, Place> places = new TreeMap<>();

	private int files;

	private long octets;

	private int visits;

	/**
	 * A place the files are found in, and the files found there, by name; the directories
	 * of it that hold a class file below them ({@code classDirectories}).
	 */
	private record Place(char kind, Map<String, byte[]> files, Set<String> classDirectories) {
	}

	/**
	 * Why a place could not be carried: the bound it went past.
	 */
	static final class Bounded extends Exception {

		private static final long serialVersionUID = 1L;

		Bounded(String reason) {
			super(reason, null, false, false);
		}

	}

	/**
	 * Selects files of a place below one of its directories.
	 * @param index the place: -1 the tree, a root's index in the source path
	 * @param kind {@code T}, {@code D} or {@code J}
	 * @param listing the entries of a directory of the place (the top the empty string,
	 * any other ending in {@code /}), a directory's ending in {@code /}; {@code null} for
	 * none
	 * @param reading the octets of a file of the place by its path, or {@code null}
	 * @param selection what is looked at and selected
	 * @param directories what a directory walked through answers as a resource, by its
	 * path and its entries, or {@code null} where it is none; {@code null} where no
	 * directory is selected
	 * @param named what the place is called in a refusal
	 */
	void select(int index, char kind, Function<String, @Nullable List<String>> listing,
			Function<String, byte @Nullable []> reading, Selection selection, @Nullable Directories directories,
			String named) throws Bounded {
		Place place = this.places.computeIfAbsent(index, key -> new Place(kind, new TreeMap<>(), new TreeSet<>()));
		walk(place, selection.directory(), listing, reading, selection, directories, named);
	}

	/**
	 * Which files of a place are selected.
	 *
	 * @param directory where to look, ending in {@code /}, or the top
	 * @param descends whether a directory below it, ending in {@code /}, is looked in too
	 * @param wanted whether a file, or a directory ending in {@code /}, is selected, by
	 * its path in the place
	 */
	record Selection(String directory, Predicate<String> descends, Predicate<String> wanted) {

		/** Every file but a source or class file, and every directory, of a place. */
		static final Selection EVERY = new Selection("", path -> true, JavaResourceTable::anyFile);

	}

	/** What a directory answers as a resource. */
	@FunctionalInterface
	interface Directories {

		/**
		 * The octets of a directory, or {@code null} where it is no resource.
		 * @param path the directory, the top the empty string, any other ending in
		 * {@code /}
		 * @param entries its entries
		 */
		byte @Nullable [] octets(String path, List<String> entries);

	}

	private void walk(Place place, String directory, Function<String, @Nullable List<String>> listing,
			Function<String, byte @Nullable []> reading, Selection selection, @Nullable Directories directories,
			String named) throws Bounded {
		List<String> entries = listing.apply(directory);
		if (entries == null) {
			return;
		}
		if (directories != null && selection.wanted().test(directory) && !place.files().containsKey(directory)) {
			carry(place, directory, directories.octets(directory, entries), named);
			if (!directory.isEmpty() && place.files().containsKey(directory) && holdsClass(directory, listing)) {
				place.classDirectories().add(directory);
			}
		}
		List<String> sorted = new ArrayList<>(entries);
		sorted.sort(null);
		for (String entry : sorted) {
			if (entry.isEmpty() || entry.startsWith(".")) {
				continue;
			}
			if (++this.visits > VISITS) {
				throw new Bounded(named + " has more than " + VISITS + " entries to look at");
			}
			String path = directory + entry;
			if (entry.endsWith("/")) {
				if (selection.descends().test(path)) {
					walk(place, path, listing, reading, selection, directories, named);
				}
				continue;
			}
			if (selection.wanted().test(path) && !place.files().containsKey(path)
					&& !(place.kind() == 'J' && path.endsWith(".kt"))) {
				carry(place, path, reading.apply(path), named);
			}
		}
	}

	/**
	 * Whether a directory holds a class file at any depth: where a compiler wrote its
	 * output, which no program reads as a resource. Looked at within {@link #VISITS}
	 * entries, past which it is taken not to.
	 */
	private static boolean holdsClass(String directory, Function<String, @Nullable List<String>> listing) {
		int[] left = { VISITS };
		return holdsClass(directory, listing, left);
	}

	private static boolean holdsClass(String directory, Function<String, @Nullable List<String>> listing, int[] left) {
		List<String> entries = listing.apply(directory);
		if (entries == null) {
			return false;
		}
		for (String entry : entries) {
			if (--left[0] < 0) {
				return false;
			}
			if (entry.endsWith(".class")) {
				return true;
			}
			if (entry.endsWith("/") && !entry.startsWith(".") && holdsClass(directory + entry, listing, left)) {
				return true;
			}
		}
		return false;
	}

	private void carry(Place place, String path, byte @Nullable [] read, String named) throws Bounded {
		if (read == null) {
			return;
		}
		if (++this.files > FILES) {
			throw new Bounded(named + " holds more than " + FILES + " files to carry");
		}
		this.octets += read.length;
		if (this.octets > OCTETS) {
			throw new Bounded(named + " holds more than " + OCTETS + " octets to carry");
		}
		place.files().put(path, read);
	}

	/** Whether a file name is one a name computed in full may find. */
	static boolean anyFile(String name) {
		return !name.endsWith(".java") && !name.endsWith(".class");
	}

	/**
	 * Whether a name is that of what a build left: Maven's record of how it made a jar
	 * ({@code META-INF/maven/}), at the top of a place or below one of its directories.
	 * No program reads it unless it writes the name.
	 * @param path a file's path, or a directory's ending in {@code /}
	 */
	static boolean buildRecord(String path) {
		return path.startsWith("META-INF/maven/") || path.contains("/META-INF/maven/");
	}

	/**
	 * The names of the table which only a constant of the program that names them brings:
	 * what a build left ({@link #buildRecord}) and the directories a compiler wrote
	 * classes in.
	 * @return the paths, a directory's ending in {@code /}
	 */
	Set<String> optional() {
		Set<String> names = new TreeSet<>();
		for (Place place : this.places.values()) {
			for (String path : place.files().keySet()) {
				if (buildRecord(path) || place.classDirectories().contains(path)) {
					names.add(path);
				}
			}
		}
		return names;
	}

	/**
	 * The table as the run time reads it.
	 * @param named whether the program names an optional file or directory
	 * ({@link #optional()}), by its path
	 */
	String text(Predicate<String> named) {
		StringBuilder text = new StringBuilder();
		for (Place place : this.places.values()) {
			Map<String, byte[]> kept = new TreeMap<>();
			place.files().forEach((name, read) -> {
				if (!(buildRecord(name) || place.classDirectories().contains(name)) || named.test(name)) {
					kept.put(name, read);
				}
			});
			if (kept.isEmpty()) {
				continue;
			}
			text.append(place.kind()).append(kept.size()).append(';');
			kept.forEach((name, read) -> {
				text.append(name.length()).append(';').append(name).append(read.length).append(';');
				for (byte octet : read) {
					text.append((char) (octet & 0xff));
				}
			});
		}
		return text.toString();
	}

}
