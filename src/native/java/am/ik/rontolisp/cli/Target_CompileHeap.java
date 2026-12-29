package am.ik.rontolisp.cli;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;
import org.graalvm.nativeimage.ProcessProperties;
import org.graalvm.nativeimage.RuntimeOptions;

/**
 * {@link CompileHeap} in the native image: which collector the binary has, and the
 * binary's own executable run again in this process, through
 * {@link ProcessProperties#exec(Path, String[], Map)}, whose argument array is the whole
 * vector, the process's name first. A failed replacement returns, and the compile runs on
 * in the heap it was started with.
 *
 * <p>
 * Compiled only under the {@code native} Maven profile ({@code src/native/java});
 * {@code NativeSubstitutionsTest} pins the substituted members against
 * {@link CompileHeap}.
 */
@TargetClass(CompileHeap.class)
final class Target_CompileHeap {

	@Substitute
	static boolean collectsWithG1() {
		// an option of G1's alone: the serial collector's binary refuses a start that
		// names it
		return RuntimeOptions.getDescriptor("GCTimeRatio") != null;
	}

	@Substitute
	static void exec(String[] vector) {
		Map<String, String> environment = new HashMap<>(System.getenv());
		environment.put(CompileHeap.MARKER, "1");
		System.out.flush();
		System.err.flush();
		try {
			ProcessProperties.exec(Path.of(ProcessProperties.getExecutableName()), vector, environment);
		}
		catch (RuntimeException ex) {
			// the compile runs on as it was started
		}
	}

}
