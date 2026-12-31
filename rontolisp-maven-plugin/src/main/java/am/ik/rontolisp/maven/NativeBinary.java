package am.ik.rontolisp.maven;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.Version;
import org.jspecify.annotations.Nullable;

/**
 * The rontolisp native binary a goal starts in the place of a JVM, one of the same build
 * as the rontolisp the plugin holds ({@link CompilerBinary}).
 *
 * @param path the binary
 * @param options what bounds its heap and its collector's threads, ahead of its arguments
 * ({@code -Xmx4g})
 */
record NativeBinary(Path path, List<String> options) {

	/**
	 * The command that runs it.
	 * @param arguments the arguments a user types after {@code rontolisp}
	 * @return the command
	 */
	List<String> command(List<String> arguments) {
		List<String> command = new ArrayList<>(List.of(this.path.toString()));
		command.addAll(this.options);
		command.addAll(arguments);
		return command;
	}

	/**
	 * What does a goal's work, as a line of the build says it.
	 * @param binary the native binary, or {@code null}: the rontolisp the plugin holds
	 * @param does what it does ({@code compiles})
	 * @param jvm the JVM the plugin's does it in ({@code this JVM})
	 * @return {@code rontolisp 1.0 (0a1b2c3) in this JVM, Java 25}
	 */
	static String shown(@Nullable NativeBinary binary, String does, String jvm) {
		String version = Version.getVersion() + " (" + Version.getGitCommit() + ")";
		return binary == null ? "rontolisp " + version + " in " + jvm + ", Java " + Runtime.version()
				: "the rontolisp native binary " + binary.path() + ", " + version + "; rontolisp.engine=embedded "
						+ does + " in " + jvm;
	}

}
