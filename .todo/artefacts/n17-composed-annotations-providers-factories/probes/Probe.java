import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.discovery.LauncherDiscoveryListeners;

/** Runs classes on the JUnit Platform, printing each node and its result. */
public class Probe {
	public static void main(String[] args) throws Exception {
		LauncherDiscoveryRequestBuilder request = LauncherDiscoveryRequestBuilder.request()
			.enableImplicitConfigurationParameters(false)
			.listeners(LauncherDiscoveryListeners.logging());
		for (String name : args) {
			request.selectors(selectClass(Class.forName(name)));
		}
		LauncherFactory.create().execute(request.build(), new TestExecutionListener() {
			@Override
			public void executionStarted(TestIdentifier id) {
				System.out.println("START " + id.getDisplayName() + " " + id.getTags());
			}
			@Override
			public void executionSkipped(TestIdentifier id, String reason) {
				System.out.println("SKIP " + id.getDisplayName() + ": " + reason);
			}
			@Override
			public void executionFinished(TestIdentifier id, TestExecutionResult result) {
				Throwable t = result.getThrowable().orElse(null);
				System.out.println("END " + id.getDisplayName() + " " + result.getStatus()
						+ (t == null ? "" : " " + t));
				for (Throwable c = t == null ? null : t.getCause(); c != null; c = c.getCause()) {
					System.out.println("  caused by " + c);
				}
			}
		});
	}
}
