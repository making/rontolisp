import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Prints the SHA-256 of a source tree: of every file's path below the tree, its length
 * and its content, in the order of the paths. The build runs it on {@code src/main}
 * ({@code java src/build-info/SourceDigest.java src/main}, the pom's {@code gen-build-info})
 * and writes the answer into {@code version.properties}: what tells two builds of one
 * compiler from two builds of one commit whose sources differ ({@code Version}).
 */
public class SourceDigest {

	public static void main(String[] args) throws Exception {
		Path root = Path.of(args[0]);
		Map<String, Path> files = new TreeMap<>();
		try (Stream<Path> tree = Files.walk(root)) {
			for (Path file : tree.filter(Files::isRegularFile).toList()) {
				files.put(root.relativize(file).toString().replace(File.separatorChar, '/'), file);
			}
		}
		MessageDigest digest = MessageDigest.getInstance("SHA-256");
		for (Map.Entry<String, Path> file : files.entrySet()) {
			byte[] content = Files.readAllBytes(file.getValue());
			digest.update((file.getKey() + "\n" + content.length + "\n").getBytes(StandardCharsets.UTF_8));
			digest.update(content);
		}
		System.out.print(HexFormat.of().formatHex(digest.digest()));
	}

}
