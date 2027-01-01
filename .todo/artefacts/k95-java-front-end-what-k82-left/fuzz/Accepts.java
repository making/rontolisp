package am.ik.rontolisp.cli;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import javax.tools.*;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.eval.SourceLanguage;
import am.ik.rontolisp.eval.SourceStandards;
import am.ik.rontolisp.reader.Features;

/**
 * Accepts FILE: whether javac and the front end each compile a snippet: "shared declarations", a line "====", then snippets between
 * lines "--". Prints those of which the two differ, and how many were asked.
 */
public class Accepts {

	public static void main(String[] args) throws Exception {
		String[] parts = Files.readString(Path.of(args[0])).split("\n====\n", 2);
		String[] tests = parts[1].split("\n--\n");
		JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
		int yes = 0, no = 0, strict = 0, loose = 0;
		for (int i = 0; i < tests.length; i++) {
			String name = "Acc" + i;
			String source = "import java.util.*;\nimport java.util.function.*;\nimport java.util.stream.*;\npublic class " + name + " {\n"
					+ parts[0] + "\n" + tests[i].replace("@@", "") + "\n    public static void main(String[] args) { }\n}\n";
			DiagnosticCollector<JavaFileObject> said = new DiagnosticCollector<>();
			JavaFileObject unit = new SimpleJavaFileObject(URI.create("string:///" + name + ".java"), JavaFileObject.Kind.SOURCE) {
				@Override public CharSequence getCharContent(boolean ignore) { return source; }
			};
			boolean theirs = javac.getTask(null, null, said, List.of("-proc:none", "-d", args[1]), null, List.of(unit)).call();
			String why = "";
			for (var d : said.getDiagnostics()) {
				if (d.getKind() == Diagnostic.Kind.ERROR) { why = d.getMessage(Locale.ENGLISH).replaceAll("\\s+", " "); break; }
			}
			String ours = null;
			try {
				LispEvaluator evaluator = new LispEvaluator(new PrintStream(new ByteArrayOutputStream()), new ByteArrayInputStream(new byte[0]));
				String file = Path.of(args[1], name + ".java").toString();
				String[] box = new String[1];
				Thread t = new Thread(null, () -> {
					try {
						SourceLanguage.forFile(file, null).read(source, Features.INTERPRETER, file, SourceStandards.DEFAULT, evaluator.sourceLoader());
					}
					catch (Throwable e) { box[0] = String.valueOf(e.getMessage() == null ? e : e.getMessage()).replaceAll("\\s+", " "); }
				}, "read", 256L << 20);
				t.start();
				t.join();
				ours = box[0];
			}
			catch (Throwable e) { ours = e.toString(); }
			if (theirs) { yes++; } else { no++; }
			if (args.length > 2 && args[2].equals("each")) { System.out.println((theirs ? "javac takes  " : "javac refuses") + (ours == null ? "  here taken  " : "  here refused") + " | " + tests[i].strip().replaceAll("static (.*) int f\\((.*) q\\) \\{ return switch \\(q\\) \\{ (.*) \\}; \\}", "$1 $2 :: $3") + (theirs ? "" : " | " + cut(why))); continue; }
			if (theirs && ours != null) {
				strict++;
				System.out.println("REFUSED " + i + " " + cut(ours) + "\n" + tests[i].strip());
			}
			else if (!theirs && ours == null) {
				loose++;
				if (args.length > 2) { System.out.println("TAKEN " + i + " javac: " + cut(why) + "\n" + tests[i].strip()); }
			}
		}
		System.out.println(tests.length + " snippets, javac takes " + yes + " refuses " + no + "; refused here only " + strict + ", taken here only " + loose);
	}

	static String cut(String s) { return s.length() > 300 ? s.substring(0, 300) : s; }

}
