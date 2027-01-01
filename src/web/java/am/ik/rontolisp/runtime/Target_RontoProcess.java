package am.ik.rontolisp.runtime;

import java.io.IOException;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;

/**
 * Web Image substitution for {@link RontoProcess}: the browser sandbox starts no process,
 * so {@code uiop:launch-program} and {@code uiop:run-program} are refused with the host's
 * reason, like every git run ({@code Target_GitCommand}). {@link RontoProcess#start} is
 * the only path to {@link ProcessBuilder} in the class. Compiled only under the
 * {@code web} Maven profile.
 */
@TargetClass(RontoProcess.class)
final class Target_RontoProcess {

	@Substitute
	public static RontoProcess start(String argv, String directory, String input, String output, String errorOutput,
			int modes) throws IOException {
		throw new IOException("starting a program is not available in the browser playground (no processes)");
	}

}
