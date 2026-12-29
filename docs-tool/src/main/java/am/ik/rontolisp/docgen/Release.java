package am.ik.rontolisp.docgen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The newest release, whose version no page spells: a page writes
 * {@code {{rontolisp-release}}} where a reader needs it, in a Maven coordinate or a pom,
 * and both modes read every page through {@link #readPage}, so the next release changes
 * none of them.
 *
 * <p>
 * The prefix keeps the placeholder apart from the double braces the pages quote, a
 * Clojure set of maps ({@code #{{:a 1}}}) and a Mustache tag ({@code {{name}}}).
 *
 * @param version the release's version, which is its date: {@code YYYYMMDD}
 */
public record Release(String version) {

	/** What the pages name when no release is given (local runs outside CI). */
	static final Release UNKNOWN = new Release("YYYYMMDD");

	private static final String PREFIX = "{{rontolisp-";

	private static final String PLACEHOLDER = PREFIX + "release}}";

	/** The release a {@code --release} argument names. */
	static Release parse(String version) {
		if (!version.matches("20\\d{6}")) {
			throw new IllegalArgumentException("--release takes the version of a release, YYYYMMDD: '" + version + "'");
		}
		return new Release(version);
	}

	/** Reads a page as every output shows it, with this release's version filled in. */
	String readPage(Path page) throws IOException {
		String markdown = Files.readString(page, StandardCharsets.UTF_8).replace(PLACEHOLDER, this.version);
		int unknown = markdown.indexOf(PREFIX);
		if (unknown >= 0) {
			throw new IOException(page + " has a placeholder other than " + PLACEHOLDER + ": "
					+ markdown.substring(unknown).lines().findFirst().orElseThrow());
		}
		return markdown;
	}

}
