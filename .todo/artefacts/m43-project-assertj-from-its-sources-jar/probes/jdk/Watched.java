import java.util.List;

import org.assertj.core.error.AssertionErrorCreator;
import org.assertj.core.error.ConstructorInvoker;
import org.opentest4j.MultipleFailuresError;

// What AssertJ's AssertionErrorCreator asks of the MultipleFailuresError its invoker makes
// (a subclass that tells each call of its public methods), under a JDK.
public class Watched {

	public static void main(String[] args) {
		ConstructorInvoker logging = new ConstructorInvoker() {
			@Override
			public Object newInstance(String className, Class<?>[] types, Object... arguments) throws Exception {
				System.out.println("asked " + className);
				if (className.equals("org.opentest4j.MultipleFailuresError")) {
					@SuppressWarnings("unchecked")
					List<? extends Throwable> failures = (List<? extends Throwable>) arguments[1];
					return new MultipleFailuresError((String) arguments[0], failures) {
						@Override
						public String getMessage() {
							System.out.println("called getMessage");
							return super.getMessage();
						}

						@Override
						public List<Throwable> getFailures() {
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
		System.out.println("group " + new AssertionErrorCreator(logging)
			.multipleAssertionsError(null, List.of(new AssertionError("x"))).getClass().getName());
	}

}
