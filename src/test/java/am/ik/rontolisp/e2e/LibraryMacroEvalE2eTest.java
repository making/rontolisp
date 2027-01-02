package am.ik.rontolisp.e2e;

import java.nio.file.Path;
import java.util.List;

/**
 * An ASDF subset integration target ({@code .kb/asdf.md}): a spliced library's own macro
 * in the forms its live functions evaluate or compile at run time
 * ({@code .kb/eval-runtime.md}, "A macro of the program"). The library's {@code render}
 * builds a call of its macro with {@code list*} and evaluates it, and
 * {@code render-compiled} compiles a lambda a helper made naming it, on all four backends
 * via {@link AsdfLibraryE2eSupport}. The expected lines are SBCL 2.2.9's.
 */
class LibraryMacroEvalE2eTest extends AsdfLibraryE2eSupport {

	private static final String SYSTEM_DIR = Path.of("src", "test", "resources", "lib-macro-eval")
		.toAbsolutePath()
		.toString();

	private static final String EXERCISE = """
			(asdf:load-system :lib-macro-eval)
			(print (lib-macro-eval:render :p 3))
			(print (lib-macro-eval:render-compiled :c 4))
			(print (lib-macro-eval:call-extension :double 21))
			(print (lib-macro-eval:expander-answers))
			""";

	private static final List<String> EXPECTED = List.of("(:TAGGED :P 3)", "(:TAGGED :C (:TAGGED :C 4))", "42",
			"(((LIST :TAGGED ':X (PROGN 1)) T) ((IF LIB-MACRO-EVAL::A LIB-MACRO-EVAL::B NIL) T))");

	@Override
	protected String systemDir() {
		return SYSTEM_DIR;
	}

	@Override
	protected String exercise() {
		return EXERCISE;
	}

	@Override
	protected List<String> expected() {
		return EXPECTED;
	}

	@Override
	protected String artifactName() {
		return "LibraryMacroEvalE2e";
	}

}
