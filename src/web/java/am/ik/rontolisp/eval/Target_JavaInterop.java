package am.ik.rontolisp.eval;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;

/**
 * Web Image substitution for {@link JavaInterop}'s seam: the name of the image that
 * refuses a class, a member or a class made while the program runs. Compiled only under
 * the {@code web} Maven profile.
 */
@TargetClass(JavaInterop.class)
final class Target_JavaInterop {

	@Substitute
	private static String image() {
		return "the browser playground";
	}

}
