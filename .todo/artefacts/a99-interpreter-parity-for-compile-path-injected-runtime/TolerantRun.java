package am.ik.rontolisp.cli;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.eval.DistClient;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.eval.LispExitSignal;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.eval.SourceLanguage;
import am.ik.rontolisp.eval.SourceLoader;
import am.ik.rontolisp.eval.SourceStandards;

/**
 * Measurement driver, compiled against the build's classes and never part of it:
 * interprets a file as the CLI does, one top-level form at a time, and goes on after a
 * form that fails, reporting it on standard error. With {@code --std} every form is read
 * in the standard syntax (a readtable the program changed would misread the rest of a
 * dump), {@code t} and {@code nil} as the current package reads them.
 */
public final class TolerantRun {

	public static void main(String[] args) throws Exception {
		boolean std = args[0].equals("--std");
		String file = args[std ? 1 : 0];
		List<String> argv = new ArrayList<>();
		argv.add(file);
		for (int i = std ? 2 : 1; i < args.length; i++) {
			argv.add(args[i]);
		}
		String source = Files.readString(Path.of(file));
		List<String> forms = split(source);
		PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
		PrintStream err = new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8);
		err.println("@@FORMS " + forms.size());
		Integer failed = SizedThread.call("main", SizedThread.WORKER_STACK_BYTES, () -> {
			LispEvaluator ev = new LispEvaluator(out, System.in);
			ev.setSourceLoader(SourceLoader.fileSystem());
			ev.setLoadBaseDir(Path.of(file).getParent() == null ? null : Path.of(file).getParent().toString());
			ev.setSystemPath(List.of());
			ev.setDeclaredFeatures(List.of());
			ev.setCommandLineArguments(List.copyOf(argv));
			ev.setDistClient(DistClient.createDefault(List.of()));
			ev.setSourceStandards(SourceStandards.parse(null, null));
			ev.pushLoadContext(file, ev.sourceLoader().canonicalPath(file));
			int n = 0;
			int bad = 0;
			try {
				for (String form : forms) {
					n++;
					try {
						if (std) {
							boolean markers = SourceLanguage.usesReadEvalMarkers(form);
							SourceLanguage.Forms read = SourceLanguage.readForms(form, ev.sourceFeatures(), file)
								.readingTOrNil(am.ik.rontolisp.eval.DriverAccess.tOrNil(ev));
							for (LispVal f = read.next(null); f != null; f = read.next(null)) {
								ev.eval(markers ? ev.resolveReadTimeEvalInCode(f) : f);
							}
						}
						else {
							ev.evalSource(form, file);
						}
					}
					catch (LispExitSignal exit) {
						out.flush();
						err.println("@@EXIT form " + n);
						break;
					}
					catch (RuntimeException | StackOverflowError ex) {
						bad++;
						out.flush();
						String head = form.length() > 160 ? form.substring(0, 160) : form;
						err.println("@@ERR form " + n + ": " + String.valueOf(ex.getMessage()).replace('\n', ' ')
								+ " @@IN " + head.replace('\n', ' '));
					}
				}
			}
			finally {
				ev.popLoadContext();
				ev.flushOpenStreams();
				ev.stopThreads();
			}
			return bad;
		});
		out.flush();
		err.println("@@FAILED " + failed);
		System.exit(0);
	}

	/** Cuts a source into the texts of its top-level forms. */
	static List<String> split(String s) {
		List<String> forms = new ArrayList<>();
		int n = s.length();
		int i = 0;
		while (i < n) {
			while (i < n && Character.isWhitespace(s.charAt(i))) {
				i++;
			}
			if (i >= n) {
				break;
			}
			int start = i;
			int depth = 0;
			boolean any = false;
			while (i < n) {
				char c = s.charAt(i);
				if (c == '"') {
					i++;
					while (i < n && s.charAt(i) != '"') {
						if (s.charAt(i) == '\\') {
							i++;
						}
						i++;
					}
					i++;
					any = true;
				}
				else if (c == '|') {
					i++;
					while (i < n && s.charAt(i) != '|') {
						if (s.charAt(i) == '\\') {
							i++;
						}
						i++;
					}
					i++;
					any = true;
				}
				else if (c == '\\') {
					i += 2;
					any = true;
				}
				else if (c == '#' && i + 1 < n && s.charAt(i + 1) == '\\') {
					// a character: #\ then one character, then the rest of its name
					i += 3;
					while (i < n && !Character.isWhitespace(s.charAt(i)) && s.charAt(i) != '(' && s.charAt(i) != ')'
							&& s.charAt(i) != '"') {
						i++;
					}
					any = true;
				}
				else if (c == ';') {
					while (i < n && s.charAt(i) != '\n') {
						i++;
					}
				}
				else if (c == '(') {
					depth++;
					i++;
					any = true;
				}
				else if (c == ')') {
					depth--;
					i++;
					if (depth <= 0) {
						break;
					}
				}
				else if (Character.isWhitespace(c)) {
					if (depth == 0 && any) {
						String soFar = s.substring(start, i);
						if ((soFar.startsWith("#-") || soFar.startsWith("#+")) && soFar.indexOf('(') < 0) {
							// a feature guard: the form it guards is part of this chunk
							i++;
							continue;
						}
						break;
					}
					i++;
				}
				else {
					i++;
					any = true;
				}
			}
			forms.add(s.substring(start, Math.min(i, n)));
		}
		return forms;
	}

}
