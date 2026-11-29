import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

// Runs the classes named on the JUnit Platform and prints each test's result: its
// display name, then the class and the message of what it threw.
public class Launch {

	public static void main(String[] args) {
		LauncherDiscoveryRequestBuilder request = LauncherDiscoveryRequestBuilder.request();
		for (String name : args) {
			request.selectors(selectClass(name));
		}
		LauncherFactory.create().execute(request.build(), new TestExecutionListener() {
			@Override
			public void executionFinished(TestIdentifier id, TestExecutionResult result) {
				if (!id.isTest()) {
					return;
				}
				System.out.println("== " + id.getDisplayName() + ": " + result.getStatus());
				result.getThrowable().ifPresent(t -> {
					System.out.println(t.getClass().getName());
					System.out.println(t.getMessage());
				});
			}
		});
	}

}
