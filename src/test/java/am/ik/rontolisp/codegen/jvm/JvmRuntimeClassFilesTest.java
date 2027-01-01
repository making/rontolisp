package am.ik.rontolisp.codegen.jvm;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * That EVERY class file of {@code am.ik.rontolisp.runtime} travels with something.
 *
 * <p>
 * Nothing can enumerate a package from a classpath, still less from inside a native
 * image, so each feature's travelling list is hand-kept -- the packed float-array
 * handle's ({@code JvmExportRuntimeBuilder}), the served-request runtime's and the war's
 * servlet transport ({@code JvmHttpHandlerRuntimeBuilder}), the {@code equalp} key fold's
 * ({@code JvmHashRuntimeBuilder}, whose one class the served list already carries -- a
 * class may travel for more than one reason), the complex holder's
 * ({@code JvmComplexRuntimeBuilder}), the quantized matrix's
 * ({@code JvmQuantizedMatrixRuntimeBuilder}) and the handles' and views' a
 * {@code java:handle} or {@code java:view} makes ({@code JvmJavaImplementations}). This
 * pins their union against the package's actual class files, so a class added there is a
 * failure HERE rather than a {@code NoClassDefFoundError} in someone's deployment. Which
 * list it belongs to is the feature's own test's business
 * ({@code JvmHttpHandlerTravellingRuntimeTest} recomputes the served closure).
 *
 * <p>
 * {@code package-info.class} deliberately stays behind: it carries only the build's
 * nullness annotation, which is the compiler's business and not the artifact's.
 */
class JvmRuntimeClassFilesTest {

	@Test
	void everyClassFileOfTheRuntimePackageIsOnATravellingList() throws Exception {
		Path packageDir = Path.of("target/classes/am/ik/rontolisp/runtime");
		try (Stream<Path> files = Files.list(packageDir)) {
			List<String> onDisk = files.map(path -> path.getFileName().toString())
				.filter(name -> name.endsWith(".class"))
				.filter(name -> !name.equals("package-info.class"))
				.sorted()
				.toList();
			assertThat(Stream.of(JvmExportRuntimeBuilder.RUNTIME_CLASS_FILES,
					JvmHttpHandlerRuntimeBuilder.RUNTIME_CLASS_FILES,
					JvmHttpHandlerRuntimeBuilder.WAR_RUNTIME_CLASS_FILES, JvmHashRuntimeBuilder.RUNTIME_CLASS_FILES,
					JvmComplexRuntimeBuilder.RUNTIME_CLASS_FILES, JvmQuantizedMatrixRuntimeBuilder.RUNTIME_CLASS_FILES,
					JvmFetchRuntimeBuilder.RUNTIME_CLASS_FILES, JvmAsyncRuntimeBuilder.RUNTIME_CLASS_FILES,
					JvmLispCompiler.INFLATE_RUNTIME_CLASS_FILES, JvmLispCompiler.CONDITION_VARIABLE_RUNTIME_CLASS_FILES,
					JvmLispCompiler.PROCESS_RUNTIME_CLASS_FILES, JvmLispCompiler.CONS_CAS_RUNTIME_CLASS_FILES,
					JvmLispCompiler.STUB_CLASSES_RUNTIME_CLASS_FILES, JvmSignalThrow.RUNTIME_CLASS_FILES,
					JvmInterruptPoll.RUNTIME_CLASS_FILES, JvmLispCompiler.TERMINAL_RUNTIME_CLASS_FILES,
					JvmLispCompiler.FILE_MODES_RUNTIME_CLASS_FILES, JvmLispCompiler.NAMES_RUNTIME_CLASS_FILES,
					JvmIoRuntimeBuilder.RUNTIME_CLASS_FILES, JvmIoRuntimeBuilder.CHAR_FILE_RUNTIME_CLASS_FILES,
					JvmIoRuntimeBuilder.STRING_INPUT_RUNTIME_CLASS_FILES, JvmSocketRuntimeBuilder.RUNTIME_CLASS_FILES,
					JvmSocketRuntimeBuilder.LISTENERS_RUNTIME_CLASS_FILES, JvmJavaImplementations.RUNTIME_CLASS_FILES,
					JvmJavaImplementations.VIEW_RUNTIME_CLASS_FILES)
				.flatMap(List::stream)
				.map(path -> path.substring(path.lastIndexOf('/') + 1))
				.distinct()
				.sorted()
				.toList()).isEqualTo(onDisk);
		}
	}

}
