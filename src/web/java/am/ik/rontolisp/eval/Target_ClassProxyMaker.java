package am.ik.rontolisp.eval;

import java.lang.reflect.Constructor;
import java.util.List;

import am.ik.rontolisp.compiler.JavaImplementation;
import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;

/**
 * Web Image substitution for {@link ClassProxyMaker}: an image defines no class while it
 * runs, so the subclass a {@code java:subclass} (Clojure's {@code proxy} of a class)
 * makes is refused in words, where the image ended the call with its own error naming
 * the generated class. Compiled only under the {@code web} Maven profile.
 */
@TargetClass(ClassProxyMaker.class)
final class Target_ClassProxyMaker {

	@Substitute
	static Class<?> proxyClass(Class<?> superclass, List<Class<?>> interfaces, JavaImplementation implementation,
			Constructor<?> constructor, ClassLoader loader) {
		throw new LispEvalException("a subclass of " + superclass.getName()
				+ " is a class defined while the program runs, which the browser playground cannot do: "
				+ "the rontolisp command runs this");
	}

}
