package am.ik.rontolisp.maven;

import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.jspecify.annotations.Nullable;

/**
 * Whether the project's {@code maven-compiler-plugin} compiles with javac's
 * {@code -parameters}, which a program the plugin compiles then gets as
 * {@code --java-parameters}: its {@code <parameters>}
 * ({@code maven.compiler.parameters}), or {@code -parameters} among its
 * {@code <compilerArgs>} or as its {@code <compilerArgument>}, in the plugin's
 * configuration or in the execution's, which overrides it -- what Spring Boot's parent
 * POM sets.
 */
final class JavacParameters {

	private static final String COMPILER_PLUGIN = "org.apache.maven.plugins:maven-compiler-plugin";

	private static final String FLAG = "-parameters";

	private JavacParameters() {
	}

	/**
	 * @param project the project
	 * @param execution the id of the compiler's execution: {@code default-compile} or
	 * {@code default-testCompile}
	 * @return whether that execution compiles with {@code -parameters}
	 */
	static boolean of(MavenProject project, String execution) {
		Boolean found = null;
		Plugin plugin = project.getPlugin(COMPILER_PLUGIN);
		if (plugin != null) {
			found = in(plugin.getConfiguration());
			for (PluginExecution each : plugin.getExecutions()) {
				if (each.getId().equals(execution)) {
					Boolean own = in(each.getConfiguration());
					found = own != null ? own : found;
				}
			}
		}
		return found != null ? found
				: Boolean.parseBoolean(project.getProperties().getProperty("maven.compiler.parameters"));
	}

	/** What a configuration says, or {@code null} where it says nothing. */
	private static @Nullable Boolean in(@Nullable Object configuration) {
		if (!(configuration instanceof Xpp3Dom dom)) {
			return null;
		}
		Xpp3Dom argument = dom.getChild("compilerArgument");
		if (argument != null && argument.getValue() != null
				&& java.util.List.of(argument.getValue().strip().split("\\s+")).contains(FLAG)) {
			return true;
		}
		Xpp3Dom arguments = dom.getChild("compilerArgs");
		if (arguments != null) {
			for (Xpp3Dom each : arguments.getChildren()) {
				if (each.getValue() != null && each.getValue().strip().equals(FLAG)) {
					return true;
				}
			}
		}
		Xpp3Dom parameters = dom.getChild("parameters");
		return parameters == null || parameters.getValue() == null ? null
				: Boolean.parseBoolean(parameters.getValue().strip());
	}

}
