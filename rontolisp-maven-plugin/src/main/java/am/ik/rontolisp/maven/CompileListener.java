package am.ik.rontolisp.maven;

import java.util.function.Consumer;

import am.ik.rontolisp.cli.ProgressLines;
import org.jspecify.annotations.Nullable;

/**
 * Who is told what the compile of a program does while it runs, by the JVM
 * ({@link WasmProgram}) or by the native binary ({@link BinaryCompile}).
 */
interface CompileListener {

	/**
	 * The compile starts: the output is not up to date.
	 * @param because why, as the end of a sentence ({@code app/Main.java changed})
	 */
	void started(String because);

	/**
	 * A line on the stage the compile is in ({@link ProgressLines}).
	 * @param line the line
	 */
	void progress(String line);

	/**
	 * @return what a line on what a stage found or made is told, or {@code null} where
	 * the build does not log it
	 */
	@Nullable Consumer<String> details();

}
