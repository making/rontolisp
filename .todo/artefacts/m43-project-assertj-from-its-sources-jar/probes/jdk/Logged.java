import java.util.Arrays;
import java.util.List;

import org.assertj.core.error.AssertionErrorCreator;
import org.assertj.core.error.ConstructorInvoker;

// The calls AssertJ's AssertionErrorCreator makes of the ConstructorInvoker it is given
// (both public: javap) under a JDK, and what each answers or throws.
public class Logged {

	public static void main(String[] args) {
		ConstructorInvoker logging = new ConstructorInvoker() {
			@Override
			public Object newInstance(String className, Class<?>[] types, Object... arguments) throws Exception {
				System.out.println("asked " + className + " " + Arrays.toString(types) + " " + Arrays.toString(arguments));
				try {
					Object made = super.newInstance(className, types, arguments);
					System.out.println("answered " + made.getClass().getName());
					return made;
				}
				catch (Exception ex) {
					System.out.println("threw " + ex);
					throw ex;
				}
			}
		};
		System.out.println("group " + new AssertionErrorCreator(logging)
			.multipleAssertionsError(null, List.of(new AssertionError("x"))).getClass().getName());
	}

}
