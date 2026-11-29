package p;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

// Whether a run of tests finds opentest4j's classes by a computed name and makes them by
// reflection, as a class path holding them lets a program.
class ReflectTest {

	@Test
	void found() throws Exception {
		String name = String.join(".", "org", "opentest4j", "AssertionFailedError");
		try {
			Class<?> type = Class.forName(name);
			System.out.println("found " + type.getName());
			Object made = type.getConstructor(String.class, Object.class, Object.class).newInstance("m", 1, 2);
			System.out.println("made " + made);
		}
		catch (Throwable t) {
			System.out.println("thrown " + t);
		}
		assertThat(1).isEqualTo(1);
	}

	@Test
	void listed() {
		for (String name : new String[] { "org.opentest4j.MultipleFailuresError",
				"org.assertj.core.error.AssertJMultipleFailuresError" }) {
			try {
				Class<?> type = Class.forName(String.valueOf(new StringBuilder(name)));
				System.out.println("found " + type.getName());
				for (java.lang.reflect.Constructor<?> constructor : type.getConstructors()) {
					System.out.println("constructor " + constructor);
					Object made = constructor.newInstance("heading", java.util.List.of(new AssertionError("x")));
					System.out.println("made " + made.getClass().getName() + " " + ((Throwable) made).getMessage());
				}
			}
			catch (Throwable t) {
				System.out.println("thrown " + t);
			}
		}
	}

	// AssertJ's public ConstructorInvoker (javap), asked what it makes of each name
	@Test
	void invoked() {
		for (String name : new String[] { "org.opentest4j.MultipleFailuresError",
				"org.assertj.core.error.AssertJMultipleFailuresError" }) {
			try {
				Object made = new org.assertj.core.error.ConstructorInvoker().newInstance(name,
						new Class<?>[] { String.class, java.util.List.class }, "heading",
						java.util.List.of(new AssertionError("x")));
				System.out.println("invoked " + made.getClass().getName());
			}
			catch (Throwable t) {
				System.out.println("invoked thrown " + t);
			}
		}
		System.out.println("group " + new org.assertj.core.error.AssertionErrorCreator()
			.multipleAssertionsError(null, java.util.List.of(new AssertionError("x"))).getClass().getName());
	}

	// the calls AssertJ's AssertionErrorCreator makes of the ConstructorInvoker it is given
	// (both public: javap), and what each answers or throws
	@Test
	void logged() {
		org.assertj.core.error.ConstructorInvoker logging = new org.assertj.core.error.ConstructorInvoker() {
			@Override
			public Object newInstance(String className, Class<?>[] types, Object... args) throws Exception {
				System.out.println("asked " + className + " " + java.util.Arrays.toString(types) + " "
						+ java.util.Arrays.toString(args));
				try {
					Object made = super.newInstance(className, types, args);
					System.out.println("answered " + made.getClass().getName());
					return made;
				}
				catch (Exception ex) {
					System.out.println("threw " + ex);
					throw ex;
				}
			}
		};
		System.out.println("group " + new org.assertj.core.error.AssertionErrorCreator(logging)
			.multipleAssertionsError(null, java.util.List.of(new AssertionError("x"))).getClass().getName());
	}

	// what AssertJ's AssertionErrorCreator asks of the MultipleFailuresError its invoker
	// makes (a subclass that tells each call of its public methods)
	@Test
	void watched() {
		org.assertj.core.error.ConstructorInvoker logging = new org.assertj.core.error.ConstructorInvoker() {
			@Override
			public Object newInstance(String className, Class<?>[] types, Object... arguments) throws Exception {
				System.out.println("asked " + className);
				if (className.equals("org.opentest4j.MultipleFailuresError")) {
					@SuppressWarnings("unchecked")
					java.util.List<? extends Throwable> failures = (java.util.List<? extends Throwable>) arguments[1];
					return new org.opentest4j.MultipleFailuresError((String) arguments[0], failures) {
						@Override
						public String getMessage() {
							System.out.println("called getMessage");
							return super.getMessage();
						}

						@Override
						public java.util.List<Throwable> getFailures() {
							System.out.println("called getFailures");
							return super.getFailures();
						}

						@Override
						public boolean hasFailures() {
							System.out.println("called hasFailures");
							return super.hasFailures();
						}

						@Override
						public StackTraceElement[] getStackTrace() {
							System.out.println("called getStackTrace");
							return super.getStackTrace();
						}

						@Override
						public void setStackTrace(StackTraceElement[] trace) {
							System.out.println("called setStackTrace");
							super.setStackTrace(trace);
						}

						@Override
						public Throwable getCause() {
							System.out.println("called getCause");
							return super.getCause();
						}

						@Override
						public String toString() {
							System.out.println("called toString");
							return super.toString();
						}
					};
				}
				Object made = super.newInstance(className, types, arguments);
				System.out.println("answered " + made.getClass().getName());
				return made;
			}
		};
		System.out.println("group " + new org.assertj.core.error.AssertionErrorCreator(logging)
			.multipleAssertionsError(null, java.util.List.of(new AssertionError("x"))).getClass().getName());
	}

	// a method of opentest4j's MultipleFailuresError found by name and called
	@Test
	void called() {
		try {
			Object made = new org.assertj.core.error.ConstructorInvoker().newInstance(
					"org.opentest4j.MultipleFailuresError", new Class<?>[] { String.class, java.util.List.class },
					"heading", java.util.List.of(new AssertionError("x")));
			System.out.println("method " + made.getClass().getMethod("getFailures").invoke(made));
		}
		catch (Throwable t) {
			System.out.println("method thrown " + t);
		}
	}

}
