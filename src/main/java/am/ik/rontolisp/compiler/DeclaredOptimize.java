package am.ik.rontolisp.compiler;

import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.SpecialDeclarations;

/**
 * Reads {@code (declare (optimize (speed 0)))} out of a function body's head. CLHS
 * 3.3.3.1 makes speed 0 the least speed the optimizer should try for, preferring the
 * other qualities (size among them); a wasm-GC backend that normally spends bytes on
 * speed reads it as asking for the size level's shape
 * ({@code .kb/optimize-dead-code-elimination.md}, "A function written for its bytes").
 *
 * <p>
 * Only leading declarations count (an optional docstring before or between them is
 * skipped), as for {@link DeclaredIntegerTypes}; a later {@code (speed n)} overrides an
 * earlier one, and anything but the integer 0 reads as no request.
 */
public final class DeclaredOptimize {

	private static final Set<String> WRAPPERS = Set.of(LispNames.FN_BLOCK_INTERNAL, LispNames.BLOCK, LispNames.LET,
			LispNames.LET_STAR);

	private DeclaredOptimize() {
	}

	/**
	 * {@link #declared} of a function body's head, and of the head of what its last form
	 * wraps: the {@code %fn-block}/{@code block} a {@code defun}'s body is lowered to and
	 * the {@code let*} that binds the parameters past the required ones, whose body a
	 * check of the keywords comes before ({@link LambdaLists}).
	 * @param bodyExprs the function body forms as lowered
	 * @return whether the leading declarations make the speed 0
	 */
	public static boolean functionBodyDeclaresSpeedZero(List<LispVal> bodyExprs) {
		List<LispVal> forms = bodyExprs;
		while (!declared(forms)) {
			int first = 0;
			while (first < forms.size() && isHead(forms.get(first))) {
				first++;
			}
			if (first != forms.size() - 1 || !(forms.get(first) instanceof LispCons wrapper) || !wrapper.isProperList()
					|| !(wrapper.car() instanceof LispSymbol head) || !WRAPPERS.contains(head.name())) {
				return false;
			}
			List<LispVal> parts = wrapper.toList();
			forms = parts.subList(Math.min(2, parts.size()), parts.size());
		}
		return true;
	}

	private static boolean isHead(LispVal form) {
		return form instanceof LispString || SpecialDeclarations.isDeclaration(form) || form instanceof LispCons call
				&& call.car() instanceof LispSymbol head && LambdaLists.isRuntimeHelper(head.name());
	}

	private static boolean declared(List<LispVal> bodyExprs) {
		LispInteger speed = null;
		for (LispVal form : bodyExprs) {
			if (!isHead(form)) {
				break;
			}
			if (!SpecialDeclarations.isDeclaration(form)) {
				continue;
			}
			for (LispVal spec : ((LispCons) form).cdr() instanceof LispCons specs ? specs.toList()
					: List.<LispVal>of()) {
				if (spec instanceof LispCons specifier && specifier.isProperList()
						&& specifier.car() instanceof LispSymbol head && "OPTIMIZE".equals(head.unqualifiedName())) {
					for (LispVal option : specifier.toList().subList(1, specifier.toList().size())) {
						if (option instanceof LispCons quality && quality.isProperList() && quality.toList().size() == 2
								&& quality.car() instanceof LispSymbol name && "SPEED".equals(name.unqualifiedName())
								&& quality.toList().get(1) instanceof LispInteger value) {
							speed = value;
						}
					}
				}
			}
		}
		return speed != null && speed.value() == 0;
	}

}
