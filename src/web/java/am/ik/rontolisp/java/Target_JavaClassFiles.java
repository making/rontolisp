package am.ik.rontolisp.java;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;

/**
 * Web Image substitution for {@link JavaClassFiles}: the playground's files are its
 * uploads, text, so no class file is read there, and the class-file API stays out of the
 * image. Compiled only under the {@code web} Maven profile.
 */
@TargetClass(JavaClassFiles.class)
final class Target_JavaClassFiles {

	@Substitute
	static String source(byte[] bytes, JavaClassFiles.Classes classes) {
		throw new JavaClassFiles.Refused("the browser playground reads no class file");
	}

}
