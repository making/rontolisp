package am.ik.rontolisp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every hash table the Lisp shipped in the jar makes names its test.
 *
 * <p>
 * A {@code make-hash-table} with no {@code :test} makes an {@code eql} table, and one
 * such form opens the identity gate of every program the file is spliced into: both
 * compiled backends then carry the identity helpers, and on wasm-GC every cons, cell,
 * closure and instance of the module carries the identity-hash field
 * ({@code .kb/hash-tables.md}). A library table keyed by numbers, characters or symbols
 * is the same table under {@code equal}, which opens nothing, so the choice is written at
 * the site: {@code :test 'equal} unless the table keys aggregates by identity. A call of
 * {@code rontolisp:plist-hash-table} or {@code alist-hash-table} makes such a table too.
 *
 * <p>
 * The scan is textual: a lowercase {@code (make-hash-table ...)} form or call of those
 * two outside a comment line, in the {@code .lisp} resources and in the Lisp the Java
 * sources hold as text.
 */
class ShippedHashTableTestsTest {

	private static final List<Path> ROOTS = List.of(Path.of("src", "main", "resources"),
			Path.of("src", "main", "java"));

	private static final Pattern MAKE = Pattern
		.compile("\\((?:make-hash-table|rontolisp:[ap]list-hash-table)(?=[\\s)\\\\])");

	/** Files whose table without a test is the spelling of the source they mirror. */
	private static final Map<String, String> EXEMPT = Map.of("Uax15Tables.java",
			"rebuilds uax-15's own tables as that library spells them");

	@Test
	void everyTableTheShippedLispMakesNamesItsTest() {
		List<String> unnamed = new ArrayList<>();
		for (Path root : ROOTS) {
			try (Stream<Path> files = Files.walk(root)) {
				files.filter(Files::isRegularFile)
					.filter(file -> file.toString().endsWith(".lisp") || file.toString().endsWith(".java"))
					.filter(file -> !EXEMPT.containsKey(file.getFileName().toString()))
					.sorted()
					.forEach(file -> scan(file, unnamed));
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}
		assertThat(unnamed)
			.as("a shipped make-hash-table with no :test makes an eql table and opens the identity gate of every "
					+ "program that splices the file; write :test 'equal unless the table keys aggregates by identity")
			.isEmpty();
	}

	private static void scan(Path file, List<String> unnamed) {
		String text;
		try {
			text = Files.readString(file);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		Matcher matcher = MAKE.matcher(text);
		while (matcher.find()) {
			int start = matcher.start();
			int lineStart = text.lastIndexOf('\n', start) + 1;
			String indent = text.substring(lineStart, start).stripLeading();
			if (indent.startsWith(";") || indent.startsWith("*") || indent.startsWith("//")
					|| indent.startsWith("/*")) {
				continue;
			}
			int depth = 0;
			int end = start;
			for (; end < text.length(); end++) {
				char c = text.charAt(end);
				if (c == '(') {
					depth++;
				}
				else if (c == ')' && --depth == 0) {
					break;
				}
			}
			String form = text.substring(start, Math.min(end + 1, text.length()));
			if (!form.contains(":test")) {
				long line = text.substring(0, start).chars().filter(c -> c == '\n').count() + 1;
				unnamed.add(file + ":" + line + " " + form);
			}
		}
	}

}
