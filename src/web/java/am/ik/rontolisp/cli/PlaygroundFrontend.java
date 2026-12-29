package am.ik.rontolisp.cli;

import java.util.List;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.eval.SourceLoader;
import am.ik.rontolisp.reader.Features;

/**
 * The browser playground's way into the compile path's one pass pipeline
 * ({@link CompileFrontend#expand}): a program compiled in the page is expanded as the
 * command line expands it, reading the files it names from what the page uploaded. In
 * this package because the pipeline is package-private, and under {@code src/web/java}
 * because only the {@code web} Maven profile compiles it; nothing else of the command
 * line is reached from the browser build.
 */
public final class PlaygroundFrontend {

	private PlaygroundFrontend() {
	}

	/**
	 * A backend of the page: what it makes of a program.
	 */
	public interface Backend {

		/**
		 * Compiles a program.
		 * @param program the expanded, spliced and pruned program
		 * @param checks whether the compile is for its errors alone
		 * ({@code Builder#checks} of both backends)
		 * @return the class or the module
		 */
		byte[] compile(List<LispVal> program, boolean checks);

	}

	/**
	 * Expands read forms and compiles them: the program as the command line ships it,
	 * and first the whole one where a definition of the source is dead
	 * ({@link CheckedCompile#inTurn}, the page having one thread).
	 * @param forms the top-level forms the page's language read
	 * @param features the feature set they were read with
	 * @param wasm whether the target is a {@code .wasm} output (a Preview 1 module)
	 * @param pageHosted whether the page runs the module itself, answering the runner's
	 * imports of a fetch and of the local time zone ({@code BrowserModule}); a module the
	 * page hands out is the command line's {@code -o program.wasm}
	 * @param loader the page's uploaded files
	 * @param backend the backend
	 * @return what the backend made of the program that ships, its last compile
	 */
	public static byte[] compile(List<LispVal> forms, Features features, boolean wasm, boolean pageHosted,
			SourceLoader loader, Backend backend) {
		CompileFrontend.Result frontend = CompileFrontend.expand(new CompileFrontend.Loaded(forms, features),
				CompileFrontend.Options.builder().wasm(wasm).pageHosted(pageHosted).loader(loader).build());
		List<LispVal> whole = frontend.whole();
		return whole == null ? backend.compile(frontend.program(), false) : CheckedCompile
			.inTurn(() -> backend.compile(frontend.program(), false), () -> backend.compile(whole, true));
	}

}
