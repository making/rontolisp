package am.ik.rontolisp.compiler;

import java.util.List;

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
 * speed reads it as asking for the size level's shape ({@code .kb/java-frontend.md},
 * "Annotations read where the program runs").
 *
 * <p>
 * Only leading declarations count (an optional docstring before or between them is
 * skipped), as for {@link DeclaredIntegerTypes}; a later {@code (speed n)} overrides an
 * earlier one, and anything but the integer 0 reads as no request.
 */
public final class DeclaredOptimize {

	private DeclaredOptimize() {
	}

	/**
	 * {@link #declared} of a function body's head, and of the head of the sole
	 * {@code %fn-block}/{@code block} the body's last form wraps around the rest, the
	 * shape a {@code defun}'s body is lowered to.
	 * @param bodyExprs the function body forms as lowered
	 * @return whether the leading declarations make the speed 0
	 */
	public static boolean functionBodyDeclaresSpeedZero(List<LispVal> bodyExprs) {
		if (declared(bodyExprs)) {
			return true;
		}
		for (int i = 0; i < bodyExprs.size(); i++) {
			LispVal form = bodyExprs.get(i);
			if (form instanceof LispString || SpecialDeclarations.isDeclaration(form)) {
				continue;
			}
			return i == bodyExprs.size() - 1 && form instanceof LispCons wrapper && wrapper.isProperList()
					&& wrapper.car() instanceof LispSymbol head
					&& (LispNames.FN_BLOCK_INTERNAL.equals(head.name()) || LispNames.BLOCK.equals(head.name()))
					&& wrapper.toList().size() >= 3 && declared(wrapper.toList().subList(2, wrapper.toList().size()));
		}
		return false;
	}

	private static boolean declared(List<LispVal> bodyExprs) {
		LispInteger speed = null;
		for (LispVal form : bodyExprs) {
			if (form instanceof LispString) {
				continue;
			}
			if (!SpecialDeclarations.isDeclaration(form)) {
				break;
			}
			for (LispVal spec : ((LispCons) form).cdr() instanceof LispCons specs ? specs.toList()
					: List.<LispVal>of()) {
				if (spec instanceof LispCons specifier && specifier.isProperList()
						&& specifier.car() instanceof LispSymbol head && "OPTIMIZE".equals(plainName(head.name()))) {
					for (LispVal option : specifier.toList().subList(1, specifier.toList().size())) {
						if (option instanceof LispCons quality && quality.isProperList() && quality.toList().size() == 2
								&& quality.car() instanceof LispSymbol name && "SPEED".equals(plainName(name.name()))
								&& quality.toList().get(1) instanceof LispInteger value) {
							speed = value;
						}
					}
				}
			}
		}
		return speed != null && speed.value() == 0;
	}

	private static String plainName(String name) {
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(name);
		return qn == null ? name : qn.member();
	}

}
