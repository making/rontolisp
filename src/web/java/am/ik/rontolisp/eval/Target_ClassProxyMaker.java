package am.ik.rontolisp.eval;

import java.lang.reflect.Constructor;
import java.util.List;

import am.ik.rontolisp.compiler.JavaImplementation;
import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;

/**
 * Web Image substitution for {@link ClassProxyMaker}, which takes its class file builder
 * out of the image: {@link JavaInterop} refuses a {@code java:subclass} (Clojure's
 * {@code proxy} of a class) in an image before it asks for the class. Compiled only under
 * the {@code web} Maven profile.
 */
@TargetClass(ClassProxyMaker.class)
final class Target_ClassProxyMaker {

	@Substitute
	static Class<?> proxyClass(Class<?> superclass, List<Class<?>> interfaces, JavaImplementation implementation,
			Constructor<?> constructor, ClassLoader loader) {
		throw new UnsupportedOperationException(superclass.getName());
	}

}
