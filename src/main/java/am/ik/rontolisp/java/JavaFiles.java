package am.ik.rontolisp.java;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * The files of a Java program besides the one it starts at: the classes it names that
 * stand in other files of its source tree, and those of the libraries it uses, under the
 * roots of its source path. This package has no filesystem of its own -- the browser
 * playground has none at all -- so the source-language seam hands one in, over the loader
 * the rest of the program reads through ({@code eval/SourceLanguage}).
 */
public interface JavaFiles {

	/** No file is readable: a program is the one file it starts at. */
	JavaFiles NONE = (from, path) -> null;

	/**
	 * Reads a file named relative to another.
	 * @param from the file whose directory {@code path} is relative to
	 * @param path the path, which may climb with {@code ..}
	 * @return the file, or {@code null} when there is none to read
	 */
	@Nullable Source find(String from, String path);

	/**
	 * Reads a file of a library the program uses: one under a root of its source path,
	 * the first root that has it.
	 * @param path the path below a root, as a class's qualified name spells it
	 * ({@code org/example/Lists.java})
	 * @return the file, or {@code null} when no root has it or there is no source path
	 */
	default @Nullable Source library(String path) {
		return null;
	}

	/**
	 * The files of a package of the libraries the program uses: the {@code .java} files
	 * directly in one directory of every root of its source path, the first root's of a
	 * name, in the order of the roots.
	 * @param directory the package's directory below a root, ending in {@code /}
	 * ({@code org/example/}), or the empty string for the unnamed package
	 * @return the files, each as {@link #library} reads it; none when there is no source
	 * path
	 */
	default List<Source> libraryPackage(String directory) {
		return List.of();
	}

	/**
	 * Reads a file of the source tree of a program that starts at no file: one the host
	 * holds as the program's own, the browser playground's uploads. A program given with
	 * {@code -e} has none.
	 * @param path the path below the top of the tree, as a class's qualified name spells
	 * it ({@code geo/Place.java})
	 * @return the file, or {@code null} when the tree has none or there is no tree
	 */
	default @Nullable Source tree(String path) {
		return null;
	}

	/**
	 * The octets of a resource of the program's source tree, named relative to the file
	 * it starts at, as {@link #find} reads a file of it.
	 * @param from the file whose directory {@code path} is relative to
	 * @param path the path, climbing out of that directory to the top of the tree with
	 * {@code ..} only
	 * @return the octets, or {@code null} when there is no file to read (a directory is
	 * none)
	 */
	default byte @Nullable [] findResource(String from, String path) {
		return null;
	}

	/**
	 * The octets of a resource of the source tree of a program that starts at no file, as
	 * {@link #tree} reads a file of it.
	 * @param path the path below the top of the tree, with no {@code .} or {@code ..}
	 * @return the octets, or {@code null} when the tree has none or there is no tree
	 */
	default byte @Nullable [] treeResource(String path) {
		return null;
	}

	/**
	 * The entries of a directory of the program's source tree, named relative to the file
	 * it starts at, as {@link #findResource} reads a file of it.
	 * @param from the file whose directory {@code path} is relative to
	 * @param path the directory, climbing out of that directory to the top of the tree
	 * with {@code ..} only
	 * @return the names of its entries, a directory's ending in {@code /}, or
	 * {@code null} when it is no directory that can be read
	 */
	default @Nullable List<String> findListing(String from, String path) {
		return null;
	}

	/**
	 * The entries of a directory of the source tree of a program that starts at no file,
	 * as {@link #treeResource} reads a file of it.
	 * @param path the directory below the top of the tree, the top itself the empty
	 * string
	 * @return the names of its entries, a directory's ending in {@code /}, or
	 * {@code null} when there is no such directory or no tree
	 */
	default @Nullable List<String> treeListing(String path) {
		return null;
	}

	/**
	 * Whether the program reports each reflection question it asks of a class whose
	 * members it does not keep ({@code --java-reflection-report}, always on the
	 * interpreter).
	 * @return {@code true} to report them
	 */
	default boolean reflectionReport() {
		return false;
	}

	/**
	 * The path the host reads a file or directory of the program's source tree by, named
	 * relative to the file it starts at, as {@link #find} names one.
	 * @param from the file whose directory {@code path} is relative to
	 * @param path the path
	 * @return the host's path, or {@code null} when the host reads no file
	 */
	default @Nullable String findPath(String from, String path) {
		return null;
	}

	/**
	 * The path the host reads a file or directory of the source tree of a program that
	 * starts at no file by, as {@link #tree} names one: the working directory's for a
	 * program that has no tree ({@code -e}, a session's buffer).
	 * @param path the path below the top of the tree
	 * @return the host's path, or {@code null} when the host reads no file
	 */
	default @Nullable String treePath(String path) {
		return null;
	}

	/**
	 * The path the host reads a file or directory under one root of the source path by: a
	 * directory's file, or a jar's entry as {@code <jar>!/<entry>}.
	 * @param root the root's index, in the source path's order
	 * @param path the path below the root
	 * @return the host's path
	 */
	default String libraryPath(int root, String path) {
		return path;
	}

	/**
	 * How many roots the program's source path has.
	 * @return the number of roots, none when there is no source path
	 */
	default int libraryRoots() {
		return 0;
	}

	/**
	 * Whether a root of the source path is a jar, whose entries a name must match as it
	 * is, or a directory, which resolves a name's {@code .} and {@code ..}.
	 * @param root the root's index, in the source path's order
	 * @return {@code true} for a jar
	 */
	default boolean libraryArchive(int root) {
		return false;
	}

	/**
	 * The entries of a directory under one root of the source path.
	 * @param root the root's index, in the source path's order
	 * @param path the directory below the root, the root itself the empty string, else
	 * ending in {@code /}
	 * @return the names of its entries, a directory's ending in {@code /}, or
	 * {@code null} when the root has no such directory
	 */
	default @Nullable List<String> libraryListing(int root, String path) {
		return null;
	}

	/**
	 * The octets of a file under one root of the source path, named as a listing of it
	 * names it.
	 * @param root the root's index, in the source path's order
	 * @param path the file's path below the root
	 * @return the octets, or {@code null} when the root has no such file
	 */
	default byte @Nullable [] libraryResource(int root, String path) {
		return null;
	}

	/**
	 * Whether a jar of the source path holds an entry of a name: a directory is a
	 * resource of a jar only where the jar holds its entry ({@code app/}), which a jar
	 * need not, though the names of the files below it make the directory its listing
	 * has.
	 * @param root the root's index, in the source path's order
	 * @param path the entry's name, a directory's ending in {@code /}
	 * @return {@code true} where the root is a jar holding the entry
	 */
	default boolean libraryEntry(int root, String path) {
		return false;
	}

	/**
	 * Where the top of the program's source tree is, for the URL of a resource found
	 * there.
	 * @param from the file the program starts at, or {@code null} for the tree the host
	 * holds as the program's own ({@link #tree})
	 * @param root the path from that file's directory up to the top of the tree
	 * @return the top's absolute path, or {@code null} when there is no tree
	 */
	default @Nullable String treeTop(@Nullable String from, String root) {
		return null;
	}

	/**
	 * A resource's name below the top of a directory, as a class loader reads it there:
	 * its {@code .} and empty segments dropped and a {@code ..} taking the segment before
	 * it away. A name with no {@code ..} is resolved by the file system, where a last
	 * {@code .} is no path after a file: that path then ends in a {@code /}, a directory
	 * required.
	 * @param name the name
	 * @return the path, or {@code null} where a {@code ..} climbs above the top
	 */
	static @Nullable String below(String name) {
		java.util.ArrayDeque<String> segments = new java.util.ArrayDeque<>();
		boolean climbs = false;
		boolean dotted = false;
		for (String segment : name.split("/", -1)) {
			if (!segment.isEmpty()) {
				dotted = segment.equals(".");
			}
			climbs |= segment.equals("..");
			if (segment.equals("..")) {
				if (segments.pollLast() == null) {
					return null;
				}
			}
			else if (!segment.isEmpty() && !segment.equals(".")) {
				segments.addLast(segment);
			}
		}
		String path = String.join("/", segments);
		return dotted && !climbs && !path.isEmpty() ? path + "/" : path;
	}

	/**
	 * Reads a file of the shared repository of reachability metadata the host names
	 * ({@code --java-metadata-repository}), a directory or a zip of its layout.
	 * @param path the path below its top ({@code org.postgresql/postgresql/index.json})
	 * @return the file, or {@code null} where the repository has none or the host names
	 * no repository
	 */
	default @Nullable Source metadataRepository(String path) {
		return null;
	}

	/**
	 * The libraries the shared repository of reachability metadata is asked for: those on
	 * the source path that the host resolved by Maven coordinates.
	 * @return their coordinates, {@code group:artifact:version} each; none where the host
	 * names no repository
	 */
	default List<String> dependencies() {
		return List.of();
	}

	/**
	 * Whether the program's AssertJ is its own: read from the source path as any library
	 * ({@code rontolisp test --assertj-from-source-path}), where else the library's part
	 * of it answers {@code org.assertj.core}.
	 * @return {@code true} where the host was told so
	 */
	default boolean ownAssertj() {
		return false;
	}

	/**
	 * Whether the program's classes, and its libraries' read as source, keep their
	 * parameters' names as javac's {@code -parameters} keeps them
	 * ({@code --java-parameters}): {@code Parameter.getName()} then answers the declared
	 * name, else {@code arg} and its place.
	 * @return {@code true} where the host was told so
	 */
	default boolean parameterNames() {
		return false;
	}

	/**
	 * A path made absolute, so that the directories above a file can be compared with its
	 * package; a host with no working directory keeps the spelling.
	 * @param path a path
	 * @return the absolute path
	 */
	default String absolute(String path) {
		return path;
	}

	/**
	 * A file that was found.
	 *
	 * @param path the resolved path: what the file is known by, for positions
	 * @param text its contents
	 */
	record Source(String path, String text) {
	}

}
