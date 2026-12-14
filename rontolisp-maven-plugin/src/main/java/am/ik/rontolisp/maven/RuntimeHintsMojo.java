package am.ik.rontolisp.maven;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;
import org.jspecify.annotations.Nullable;

/**
 * Writes the runtime hints of the program's own {@code RuntimeHintsRegistrar}s as
 * reachability metadata, which the {@code wasm} goal of the same build reads with the
 * program: the hints a program whose main class Spring's AOT engine does not process
 * declares in Java, read where the program is built, as the engine reads them. The
 * registrars are those {@code META-INF/spring/aot.factories} of the classes directory
 * lists under the {@code RuntimeHintsRegistrar} key, as Spring Framework's jars list
 * their own, and those an {@code @ImportRuntimeHints} names on a class of the program or
 * on a method of one. A jar's registrars are not read: they are the hints of everything
 * the jar holds, which the engine gives where it processes an application.
 * <p>
 * A build that runs a {@code process-aot}, this plugin's or Spring Boot's, skips the
 * goal: the engine reads the same registrars. The registrars run in a JVM of their own on
 * the project's class path, from a program of this plugin's ({@code SpringHints.java})
 * that the JDK's source launcher compiles against the project's Spring Framework, and
 * Spring's own writer writes the file. A file written as it was keeps its time, so a
 * build that changes nothing compiles nothing again.
 */
@Mojo(name = "runtime-hints", defaultPhase = LifecyclePhase.PREPARE_PACKAGE, threadSafe = true,
		requiresDependencyResolution = ResolutionScope.COMPILE_PLUS_RUNTIME)
public class RuntimeHintsMojo extends AbstractMojo {

	/** The program the JDK's source launcher runs, a resource beside this class. */
	private static final String DRIVER = "SpringHints.java";

	/** Skips the goal. */
	@Parameter(property = "rontolisp.skip", defaultValue = "false")
	private boolean skip;

	/**
	 * Where javac wrote the project's classes and the resources were copied: the
	 * registrars and {@code META-INF/spring/aot.factories}.
	 */
	@Parameter(defaultValue = "${project.build.outputDirectory}", required = true)
	private @Nullable File classesDirectory;

	/** The generated resources: the runtime hints, as reachability metadata. */
	@Parameter(defaultValue = "${project.build.directory}/spring-aot/main/resources", required = true)
	private @Nullable File generatedResources;

	@Parameter(defaultValue = "${project.build.directory}", readonly = true, required = true)
	private @Nullable File buildDirectory;

	@Parameter(defaultValue = "${project}", readonly = true, required = true)
	private @Nullable MavenProject project;

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		if (this.skip) {
			getLog().info("Skipping the runtime hints (rontolisp.skip)");
			return;
		}
		MavenProject project = ProcessAotMojo.required(this.project, "project");
		if (ProcessAotMojo.runs(project)) {
			getLog().info("Skipping the runtime hints: the build's process-aot reads the registrars");
			return;
		}
		Path work = ProcessAotMojo.path(this.buildDirectory).resolve("rontolisp").resolve("hints");
		Path staging = work.resolve("staging");
		Path resources = ProcessAotMojo.path(this.generatedResources);
		try {
			for (Path file : ProcessAotMojo.files(staging)) {
				Files.delete(file);
			}
			ProcessAotMojo.Run run = ProcessAotMojo.run(List.of(ProcessAotMojo.java(), "-cp",
					String.join(File.pathSeparator, ProcessAotMojo.classPath(project)),
					ProcessAotMojo.driver(work, DRIVER).toString(),
					ProcessAotMojo.path(this.classesDirectory).toString(), staging.toString(), project.getGroupId(),
					project.getArtifactId()));
			if (run.status() != 0) {
				throw run.failure("A RuntimeHintsRegistrar of the program failed");
			}
			ProcessAotMojo.sync(staging, resources);
			run.output().forEach(getLog()::info);
		}
		catch (IOException ex) {
			throw new MojoExecutionException("The runtime hints failed: " + ex.getMessage(), ex);
		}
		project.setContextValue(ProcessAotMojo.GENERATED, List.of(resources));
	}

}
