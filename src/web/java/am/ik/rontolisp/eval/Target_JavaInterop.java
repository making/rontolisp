package am.ik.rontolisp.eval;

import java.util.List;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;

/**
 * Web Image substitution for {@link JavaInterop}'s seams. A class or member reflection did
 * not find is said to be one the image may lack. And an image defines no proxy
 * class while it runs (it holds only the one a function is where Java expects a
 * {@code Runnable}, a {@code Callable} or a {@code Comparator}), so a {@code java:proxy}
 * or {@code java:reify} -- Clojure's {@code proxy} of an interface -- is refused in words.
 * Without it the image answered that a JDK interface it holds no method data for had no
 * such method. Compiled only under the {@code web} Maven profile.
 */
@TargetClass(JavaInterop.class)
final class Target_JavaInterop {

	@Substitute
	private static String heldNote() {
		return " (the browser playground's image holds only the Java classes and members it was built with: "
				+ "the rontolisp command runs this)";
	}

	@Substitute
	private static void proxyClassNeeded(List<Class<?>> interfaces) {
		StringBuilder names = new StringBuilder();
		for (Class<?> iface : interfaces) {
			names.append(names.isEmpty() ? "" : ", ").append(iface.getName());
		}
		throw new LispEvalException("a proxy of " + names
				+ " is a class defined while the program runs, which the browser playground cannot do: "
				+ "the rontolisp command runs this");
	}

}
