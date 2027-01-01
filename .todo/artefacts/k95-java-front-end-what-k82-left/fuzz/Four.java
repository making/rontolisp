package am.ik.rontolisp.cli;

import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.tools.*;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.eval.LispExitSignal;
import am.ik.rontolisp.eval.SourceLanguage;
import am.ik.rontolisp.eval.SourceStandards;
import am.ik.rontolisp.reader.Features;

/**
 * Four LEGS BATCH WORKDIR [NAME...]: the programs of a batch file ("//// Name" before each; "//== a/b/C.java" before each file of a
 * program of several, the first the one it starts at) under this JDK and on the legs named by the letters of LEGS: i interpreter,
 * j JVM class, w wasm Preview 1, s wasm at size, c component; the lines that differ. Compiled against the tree's classes and run beside them:
 * {@code javac -cp target/classes:jspecify.jar -d OUT Four.java},
 * {@code java --add-modules jdk.incubator.vector -cp OUT:target/classes am.ik.rontolisp.cli.Four ijw batch.txt work}.
 */
public class Four {

	static final PrintStream OUT = System.out;

	/** The files by their paths below the program's directory, the one it starts at first. */
	record Program(String name, LinkedHashMap<String, String> files) {

		Program(String name, String source) {
			this(name, new LinkedHashMap<>());
			String path = name + ".java";
			StringBuilder text = new StringBuilder();
			for (String line : source.split("\n", -1)) {
				if (line.startsWith("//== ")) {
					if (!text.toString().isBlank()) {
						this.files.put(path, text.toString());
					}
					path = line.substring(5).trim();
					text.setLength(0);
				}
				else {
					text.append(line).append('\n');
				}
			}
			this.files.put(path, text.toString());
		}

		String main() {
			return this.files.keySet().iterator().next();
		}

		String source() {
			return this.files.get(main());
		}

		/** The binary name of the class it starts at. */
		String entry() {
			return main().substring(0, main().length() - 5).replace('/', '.');
		}

		/** The simple name of it. */
		String simple() {
			return entry().substring(entry().lastIndexOf('.') + 1);
		}

		/** Takes the test of a number out of every file. */
		void drop(String number) {
			for (Map.Entry<String, String> each : this.files.entrySet()) {
				String[] ls = each.getValue().split("\n", -1);
				StringBuilder kept = new StringBuilder();
				boolean out = false;
				for (int i = 0; i < ls.length; i++) {
					if (ls[i].trim().equals("//<<" + number)) {
						out = true;
					}
					if (!out && !ls[i].endsWith("//==" + number)) {
						kept.append(ls[i]).append(i < ls.length - 1 ? "\n" : "");
					}
					if (ls[i].trim().equals("//>>" + number)) {
						out = false;
					}
				}
				each.setValue(kept.toString());
			}
		}

		void write(Path dir) throws IOException {
			for (Map.Entry<String, String> file : this.files.entrySet()) {
				Path path = dir.resolve(file.getKey());
				Files.createDirectories(path.getParent());
				Files.writeString(path, file.getValue());
			}
		}

	}

	record Ended(String out, String note) {
	}

	static List<Program> read(Path batch) throws IOException {
		List<Program> programs = new ArrayList<>();
		String name = null;
		StringBuilder text = new StringBuilder();
		for (String line : Files.readAllLines(batch)) {
			if (line.startsWith("//// ")) {
				if (name != null) {
					programs.add(new Program(name, text.toString()));
				}
				name = line.substring(5).trim();
				text.setLength(0);
			}
			else {
				text.append(line).append('\n');
			}
		}
		if (name != null) {
			programs.add(new Program(name, text.toString()));
		}
		return programs;
	}

	static <T> T within(String name, int seconds, long stack, Callable<T> body) throws Exception {
		FutureTask<T> task = new FutureTask<>(body);
		Thread thread = new Thread(null, task, name, stack);
		thread.start();
		try {
			return task.get(seconds, TimeUnit.SECONDS);
		}
		catch (ExecutionException e) {
			if (e.getCause() instanceof Exception x) {
				throw x;
			}
			throw new RuntimeException(e.getCause());
		}
	}

	static Ended loaded(Path classes, String name, String leg) throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		PrintStream before = System.out;
		String note = "";
		try (URLClassLoader loader = new URLClassLoader(new URL[] { classes.toUri().toURL() }, ClassLoader.getPlatformClassLoader())) {
			Method main = loader.loadClass(name).getDeclaredMethod("main", String[].class);
			main.setAccessible(true);
			System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
			note = within(leg + "-" + name, 60, 16L << 20, () -> {
				Thread.currentThread().setContextClassLoader(loader);
				try {
					main.invoke(null, (Object) new String[0]);
					return "";
				}
				catch (InvocationTargetException e) {
					return "threw " + e.getCause();
				}
			});
		}
		catch (Throwable e) {
			note = leg + ": " + e;
		}
		finally {
			System.setOut(before);
		}
		return new Ended(out.toString(StandardCharsets.UTF_8), note);
	}

	static Ended jdk(Program p, Path dir) throws Exception {
		Files.createDirectories(dir.resolve("classes"));
		p.write(dir);
		ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
		List<String> args = new ArrayList<>(List.of("-Xlint:none", "-proc:none", "-d", dir.resolve("classes").toString()));
		p.files.keySet().forEach(path -> args.add(dir.resolve(path).toString()));
		int status = ToolProvider.getSystemJavaCompiler().run(null, diagnostics, diagnostics, args.toArray(String[]::new));
		if (status != 0) {
			return new Ended("", "javac: " + diagnostics.toString(StandardCharsets.UTF_8));
		}
		return loaded(dir.resolve("classes"), p.entry(), "jdk");
	}

	/** The program without the tests ("//<<n" .. "//>>n", "//==n") the front end refuses, each refusal said. */
	static Program settled(Program p, Path dir) throws IOException {
		for (int round = 0; round < 60; round++) {
			String said;
			p.write(dir);
			String file = dir.resolve(p.main()).toString();
			String source = p.source();
			try {
				LispEvaluator evaluator = new LispEvaluator(new PrintStream(new ByteArrayOutputStream()), new ByteArrayInputStream(new byte[0]));
				said = within("lower-" + p.name, 120, 256L << 20, () -> {
					SourceLanguage.forFile(file, null).read(source, Features.INTERPRETER, file, SourceStandards.DEFAULT, evaluator.sourceLoader());
					return "";
				});
			}
			catch (Exception e) {
				said = String.valueOf(e.getMessage() == null ? e.toString() : e.getMessage());
			}
			java.util.regex.Matcher at = java.util.regex.Pattern.compile("([\\w./-]*\\.java):(\\d+):(\\d+): ").matcher(said);
			if (said.isEmpty() || !at.find()) {
				if (!said.isEmpty()) {
					OUT.println("REFUSED " + p.name + " " + cut(said));
				}
				return p;
			}
			String path = p.main();
			for (String each : p.files.keySet()) {
				if (at.group(1).endsWith("/" + each) || at.group(1).equals(each)) {
					path = each;
				}
			}
			String[] lines = p.files.get(path).split("\n", -1);
			int line = Integer.parseInt(at.group(2)) - 1;
			int from = line;
			int to = line;
			while (from >= 0 && !lines[from].trim().matches("//<<\\d+")) {
				from--;
			}
			while (to < lines.length && !lines[to].trim().matches("//>>\\d+")) {
				to++;
			}
			if (from < 0 || to == lines.length) {
				OUT.println("REFUSED " + p.name + " outside a test: " + cut(said) + "\n    " + cut(line < lines.length ? lines[line].trim() : ""));
				return p;
			}
			String number = lines[from].trim().substring(4);
			OUT.println("REFUSED " + p.name + " t" + number + " " + (p.files.size() > 1 ? path + " " : "") + said.substring(at.end()) + "\n    " + cut(lines[line].trim()) + "\n    column " + at.group(3));
			p.drop(number);
		}
		return p;
	}

	/** The program without the tests javac refuses; null where it refuses what is in none. */
	static Program tidied(Program p, Path dir, Map<String, Integer> said) throws IOException {
		JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
		for (int round = 0; round < 40; round++) {
			p.write(dir);
			DiagnosticCollector<JavaFileObject> found = new DiagnosticCollector<>();
			Path classes = dir.resolve("tidy");
			Files.createDirectories(classes);
			try (StandardJavaFileManager files = javac.getStandardFileManager(found, Locale.ENGLISH, StandardCharsets.UTF_8)) {
				List<Path> paths = p.files.keySet().stream().map(dir::resolve).toList();
				if (javac.getTask(new StringWriter(), files, found, List.of("-Xlint:none", "-proc:none", "-Xmaxerrs", "100000", "-d", classes.toString()), null,
						files.getJavaFileObjectsFromPaths(paths)).call()) {
					return p;
				}
			}
			Set<String> numbers = new LinkedHashSet<>();
			for (Diagnostic<? extends JavaFileObject> d : found.getDiagnostics()) {
				if (d.getKind() != Diagnostic.Kind.ERROR) {
					continue;
				}
				String path = d.getSource() == null ? "" : dir.relativize(Path.of(d.getSource().toUri())).toString();
				String[] lines = p.files.getOrDefault(path, "").split("\n", -1);
				int from = (int) d.getLineNumber() - 1;
				while (from >= 0 && from < lines.length && !lines[from].trim().matches("//<<\\d+") && !lines[from].trim().matches("//>>\\d+")) {
					from--;
				}
				String text = d.getMessage(Locale.ENGLISH).replace("\n", " | ");
				String called = d.getLineNumber() > 0 && d.getLineNumber() <= lines.length ? lines[(int) d.getLineNumber() - 1] : "";
				java.util.regex.Matcher use = java.util.regex.Pattern.compile("//==(\\d+)$").matcher(called);
				if (from >= 0 && from < lines.length && lines[from].trim().startsWith("//<<")) {
					numbers.add(lines[from].trim().substring(4));
					said.merge(text.replaceAll("\\b[a-zA-Z_]+\\d+\\b", "X").replaceAll("^(.{0,90}).*", "$1"), 1, Integer::sum);
				}
				else if (use.find()) {
					numbers.add(use.group(1));
				}
				else {
					OUT.println("JAVAC " + p.name + " outside a test: " + path + ":" + d.getLineNumber() + " " + cut(text) + "\n    " + cut(called.trim()));
					return null;
				}
			}
			if (numbers.isEmpty()) {
				OUT.println("JAVAC " + p.name + " failed without a word");
				return null;
			}
			numbers.forEach(p::drop);
			said.merge("dropped", numbers.size(), Integer::sum);
		}
		return p;
	}

	static Ended interpreted(Program p, Path dir) {
		Path file = dir.resolve(p.main());
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try {
			String note = within("lisp-" + p.name, 120, 256L << 20, () -> {
				LispEvaluator evaluator = new LispEvaluator(new PrintStream(out, true, StandardCharsets.UTF_8),
						new ByteArrayInputStream(new byte[0]));
				evaluator.setCommandLineArguments(List.of(file.toString()));
				try {
					for (LispVal form : SourceLanguage.forFile(file.toString(), null)
						.read(p.source(), Features.INTERPRETER, file.toString(), SourceStandards.DEFAULT,
								evaluator.sourceLoader())) {
						evaluator.eval(form);
					}
				}
				catch (LispExitSignal exit) {
					return exit.code() == 0 ? "" : "threw";
				}
				finally {
					for (Thread left : evaluator.stopThreads()) {
						left.join(2000);
					}
				}
				return "";
			});
			return new Ended(out.toString(StandardCharsets.UTF_8), note);
		}
		catch (Exception e) {
			return new Ended(out.toString(StandardCharsets.UTF_8), String.valueOf(e.getMessage() == null ? e : e.getMessage()));
		}
	}

	static String compiled(Path file, Path output, String... options) {
		ByteArrayOutputStream err = new ByteArrayOutputStream();
		PrintStream before = System.err;
		System.setErr(new PrintStream(err, true));
		try {
			List<String> args = new ArrayList<>(List.of(file.toString(), "-o", output.toString()));
			args.addAll(List.of(options));
			int code = within("compile", 300, 256L << 20, () -> RontoLispCli.runReporting(
					new RontoLispCli(new ByteArrayInputStream(new byte[0]), new PrintStream(new ByteArrayOutputStream())),
					args.toArray(String[]::new)));
			return code == 0 ? "" : "compile " + code + ": " + err;
		}
		catch (Exception e) {
			return "compile: " + e;
		}
		finally {
			System.setErr(before);
		}
	}

	static Ended leg(char leg, Program p, Path dir) throws Exception {
		Path file = dir.resolve(p.main());
		switch (leg) {
			case 'i':
				return interpreted(p, dir);
			case 'j': {
				Path classes = dir.resolve("jvm");
				Files.createDirectories(classes);
				String note = compiled(file, classes.resolve(p.simple() + ".class"));
				return note.isEmpty() ? ended(new ProcessBuilder("java", "-Xshare:auto", "-XX:TieredStopAtLevel=1", "-cp", classes.toString(), p.simple()), dir, leg) : new Ended("", note);
			}
			default: {
				Path module = dir.resolve(p.name + "-" + leg + ".wasm");
				String note = switch (leg) {
					case 's' -> compiled(file, module, "--optimize=size");
					case 'c' -> compiled(file, module, "--component");
					default -> compiled(file, module);
				};
				if (!note.isEmpty()) {
					return new Ended("", note);
				}
				return ended(new ProcessBuilder("wasmtime", "run", module.toString()), dir, leg);
			}
		}
	}

	/** What a process of a leg printed; an uncaught exception is its exit status and its first line. */
	static Ended ended(ProcessBuilder builder, Path dir, char leg) throws Exception {
		Path out = dir.resolve(leg + ".out");
		Path err = dir.resolve(leg + ".err");
		Process process = builder.redirectInput(new File("/dev/null")).redirectOutput(out.toFile()).redirectError(err.toFile()).start();
		if (!process.waitFor(60, TimeUnit.SECONDS)) {
			process.destroyForcibly();
			return new Ended(Files.readString(out), "timeout");
		}
		String said = Files.readString(err);
		String prefix = "Exception in thread \"main\" ";
		String note = process.exitValue() == 0 ? "" : said.startsWith(prefix) && process.exitValue() == 1
				? "threw " + said.substring(prefix.length()).split("\n")[0] : "exit " + process.exitValue() + " " + said;
		return new Ended(Files.readString(out), note);
	}

	public static void main(String[] args) throws Exception {
		String legs = args[0];
		Path batch = Path.of(args[1]);
		Path work = Path.of(args[2]);
		Set<String> only = new HashSet<>(Arrays.asList(args).subList(3, args.length));
		int differing = 0;
		int count = 0;
		int tests = 0;
		Map<String, Integer> said = new TreeMap<>();
		for (Program p : read(batch)) {
			if (!only.isEmpty() && !only.contains(p.name)) {
				continue;
			}
			count++;
			Path dir = work.resolve(p.name).toAbsolutePath();
			Files.createDirectories(dir);
			if (Boolean.getBoolean("tidy")) {
				p = tidied(p, dir, said);
				if (p == null) {
					continue;
				}
			}
			p = settled(p, dir);
			tests += (int) p.files.values().stream().flatMap(String::lines).filter(l -> l.trim().matches("//<<\\d+")).count();
			Ended jdk = jdk(p, dir);
			Files.writeString(dir.resolve("jdk.txt"), jdk.out + (jdk.note.isEmpty() ? "" : "\n[" + jdk.note + "]\n"));
			boolean bad = false;
			StringBuilder report = new StringBuilder();
			for (char leg : legs.toCharArray()) {
				Ended lisp = leg(leg, p, dir);
				Files.writeString(dir.resolve(leg + ".txt"), lisp.out + (lisp.note.isEmpty() ? "" : "\n[" + lisp.note + "]\n"));
				String[] a = jdk.out.split("\n", -1);
				String[] b = lisp.out.split("\n", -1);
				List<String> lines = new ArrayList<>();
				int n = Math.max(a.length, b.length);
				for (int i = 0; i < n; i++) {
					String x = i < a.length ? a[i] : "<none>";
					String y = i < b.length ? b[i] : "<none>";
					if (!x.equals(y)) {
						String test = "";
						for (int k = Math.min(i, a.length - 1); k >= 0; k--) {
							if (a[k].matches("t\\d+")) {
								test = a[k];
								break;
							}
						}
						lines.add("  " + leg + (i + 1) + " " + test + " jdk: " + cut(x) + "\n  " + leg + (i + 1) + " " + test + " ron: " + cut(y));
					}
				}
				boolean noted = jdk.note.equals(lisp.note) || jdk.note.startsWith("threw") && lisp.note.equals("threw");
				if (lines.isEmpty() && noted) {
					continue;
				}
				bad = true;
				report.append(" ").append(leg).append(":").append(lines.size()).append("/").append(n - 1);
				if (!noted) {
					report.append("\n  jdk note: ").append(cut(jdk.note.replace("\n", " | "))).append("\n  ron note: ").append(cut(lisp.note.replace("\n", " | ")));
				}
				for (int i = 0; i < Math.min(lines.size(), 4); i++) {
					report.append("\n").append(lines.get(i));
				}
				report.append("\n");
			}
			if (bad) {
				differing++;
				OUT.println("DIFF " + p.name + report);
			}
		}
		said.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(12).forEach(e -> OUT.println("javac " + e.getValue() + " " + e.getKey()));
		OUT.println(differing + " of " + count + " programs differ, " + tests + " tests");
		System.exit(0);
	}

	static String cut(String text) {
		return text.length() > 330 ? text.substring(0, 330) + "..." : text;
	}

}
