package am.ik.rontolisp.ansi;

import java.util.List;

import am.ik.rontolisp.reader.Features;

/**
 * A compile-path backend {@link AnsiCompiledChapterRunner} measures: what a chapter is
 * compiled to, and how the result is run in the chapter's scratch directory.
 */
enum CompiledBackend {

	/** Preview 1 wasm-GC, run under wasmtime with the scratch directory preopened. */
	WASM("wasm", "wasm-GC", "chapter.wasm", Features.WASM, "run under `wasmtime run --dir .`"),

	/** A jar of class files, run on the JVM that runs the driver. */
	JVM("jvm", "JVM", "chapter.jar", Features.JVM, "run with `java -jar chapter.jar`");

	private final String id;

	private final String title;

	private final String artifact;

	private final Features features;

	private final String runDescription;

	CompiledBackend(String id, String title, String artifact, Features features, String runDescription) {
		this.id = id;
		this.title = title;
		this.artifact = artifact;
		this.features = features;
		this.runDescription = runDescription;
	}

	/** The backend {@code -Drontolisp.ansi.backend} names. */
	static CompiledBackend of(String id) {
		for (CompiledBackend backend : values()) {
			if (backend.id.equals(id)) {
				return backend;
			}
		}
		throw new IllegalArgumentException("unknown backend: " + id + " (interpreter, wasm or jvm)");
	}

	/** The name in logs, scratch directories and report files. */
	String id() {
		return this.id;
	}

	String title() {
		return this.title;
	}

	/** The {@code -o} file, written to the scratch directory. */
	String artifact() {
		return this.artifact;
	}

	/** The features the chapter's forms are read with to find each test's name. */
	Features features() {
		return this.features;
	}

	/** How the report says a chapter was compiled and run. */
	String description() {
		return "Each chapter compiled as one program (`-o " + this.artifact + "`) and " + this.runDescription
				+ "; `ansi-test/README.md` says how.";
	}

	/** The command that runs the artifact in the scratch directory. */
	List<String> runCommand() {
		return switch (this) {
			case WASM ->
				List.of(System.getProperty("rontolisp.ansi.wasmtime", "wasmtime"), "run", "--dir", ".", this.artifact);
			// The driver's own java, with its defaults: the stack and heap a user's
			// `java -jar` gets.
			case JVM -> List.of(ProcessHandle.current().info().command().orElse("java"), "-jar", this.artifact);
		};
	}

}
