package am.ik.rontolisp.ansi;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import am.ik.rontolisp.ansi.AnsiCompliance.ChapterResult;

/** Renders the chapter results as the markdown report checked in under results/. */
final class ReportWriter {

	private ReportWriter() {
	}

	static String render(List<ChapterResult> results, Path suite) {
		StringBuilder sb = new StringBuilder();
		sb.append("# ANSI test suite -- interpreter\n\n");
		summary(sb, results, suite, false);
		reasons(sb, results);
		return sb.toString();
	}

	/**
	 * The compile-path report: the interpreter's columns plus the tests the compile path
	 * lost, and each chapter's gap against the interpreter's checked-in report.
	 */
	static String renderCompiled(List<ChapterResult> results, Path suite, CompiledBackend backend,
			Path interpreterReport) throws IOException {
		StringBuilder sb = new StringBuilder();
		sb.append("# ANSI test suite -- ").append(backend.title()).append("\n\n");
		sb.append(backend.description()).append("\n\n");
		summary(sb, results, suite, true);
		gap(sb, results, backend.id(), interpreterReport);
		reasons(sb, results);
		return sb.toString();
	}

	private static void summary(StringBuilder sb, List<ChapterResult> results, Path suite, boolean compiled) {
		int pass = results.stream().mapToInt(ChapterResult::pass).sum();
		int fail = results.stream().mapToInt(ChapterResult::fail).sum();
		int error = results.stream().mapToInt(ChapterResult::error).sum();
		int refused = results.stream().mapToInt(ChapterResult::refused).sum();
		int trapped = results.stream().mapToInt(ChapterResult::trapped).sum();
		int read = results.stream().mapToInt(ChapterResult::readFailures).sum();
		int eval = results.stream().mapToInt(ChapterResult::evalFailures).sum();
		int hung = results.stream().mapToInt(ChapterResult::skipped).sum();
		int shared = sharedLost(results);
		int total = pass + fail + error + refused + trapped;
		sb.append("Suite: `").append(suiteRevision(suite)).append("`\n\n");
		sb.append(String.format("**%,d / %,d tests pass (%.1f%%)** -- %,d fail, %,d signal an error", pass, total,
				percent(pass, total), fail, error));
		if (compiled) {
			sb.append(String.format(", %,d were refused by the compiler, %,d ended the run", refused, trapped));
		}
		sb.append(String.format(".%n%n"));
		sb.append(String.format(
				"%,d top-level forms could not be read, %,d could not be %s, %,d did not terminate; "
						+ "every test those forms would have defined is missing from the counts above.%n%n",
				read, eval, compiled ? "compiled or ended the run" : "evaluated", hung));
		sb.append(
				String.format(
						"A further %,d forms of the auxiliary files every chapter loads were lost; each chapter "
								+ "meets the same ones, so they are counted once, in their own row and table.%n%n",
						shared));
		if (compiled) {
			sb.append("| chapter | tests | pass | fail | error | refused | ended the run | pass rate "
					+ "| top-level forms lost |\n");
			sb.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|\n");
		}
		else {
			sb.append("| chapter | tests | pass | fail | error | pass rate | top-level forms lost |\n");
			sb.append("|---|---:|---:|---:|---:|---:|---:|\n");
		}
		for (ChapterResult r : results) {
			sb.append(String.format("| %s | %,d | %,d | %,d | %,d |", r.chapter(), r.total(), r.pass(), r.fail(),
					r.error()));
			if (compiled) {
				sb.append(String.format(" %,d | %,d |", r.refused(), r.trapped()));
			}
			sb.append(String.format(" %.1f%% | %,d |%n", percent(r.pass(), r.total()),
					r.readFailures() + r.evalFailures() + r.skipped()));
		}
		sb.append("| shared auxiliary files |")
			.append(compiled ? " | | | | | | |" : " | | | | |")
			.append(String.format(" %,d |%n", shared));
		sb.append(String.format("| **total** | **%,d** | **%,d** | **%,d** | **%,d** |", total, pass, fail, error));
		if (compiled) {
			sb.append(String.format(" **%,d** | **%,d** |", refused, trapped));
		}
		sb.append(String.format(" **%.1f%%** | **%,d** |%n%n", percent(pass, total), read + eval + hung + shared));
	}

	/**
	 * Each chapter's passing tests against the interpreter's, largest gap first: the
	 * ranking input for compile-path work.
	 */
	private static void gap(StringBuilder sb, List<ChapterResult> results, String backend, Path interpreterReport)
			throws IOException {
		Map<String, int[]> interpreter = interpreterRows(interpreterReport);
		sb.append("## Gap against the interpreter\n\n");
		sb.append("Passing tests the interpreter has and this backend does not, per chapter, against "
				+ "`results/interpreter.md`.\n\n");
		sb.append("| chapter | interpreter pass | " + backend + " pass | gap | interpreter rate | " + backend
				+ " rate |\n");
		sb.append("|---|---:|---:|---:|---:|---:|\n");
		List<ChapterResult> sorted = new ArrayList<>(results);
		sorted.sort(Comparator.<ChapterResult>comparingInt(r -> {
			int[] row = interpreter.get(r.chapter());
			return row == null ? 0 : row[1] - r.pass();
		}).reversed().thenComparing(ChapterResult::chapter));
		int interpreterPass = 0;
		int interpreterTotal = 0;
		int pass = 0;
		int total = 0;
		for (ChapterResult r : sorted) {
			int[] row = interpreter.get(r.chapter());
			if (row == null) {
				continue;
			}
			interpreterPass += row[1];
			interpreterTotal += row[0];
			pass += r.pass();
			total += r.total();
			sb.append(String.format("| %s | %,d | %,d | %,d | %.1f%% | %.1f%% |%n", r.chapter(), row[1], r.pass(),
					row[1] - r.pass(), percent(row[1], row[0]), percent(r.pass(), r.total())));
		}
		sb.append(String.format("| **total** | **%,d** | **%,d** | **%,d** | **%.1f%%** | **%.1f%%** |%n%n",
				interpreterPass, pass, interpreterPass - pass, percent(interpreterPass, interpreterTotal),
				percent(pass, total)));
	}

	/** Chapter to {tests, pass} from the interpreter report's chapter table. */
	private static Map<String, int[]> interpreterRows(Path report) throws IOException {
		Map<String, int[]> rows = new TreeMap<>();
		if (!Files.exists(report)) {
			return rows;
		}
		for (String line : Files.readAllLines(report)) {
			String[] cells = line.split("\\|");
			if (cells.length < 4 || !line.startsWith("| ") || line.startsWith("| **") || line.startsWith("| chapter")) {
				continue;
			}
			try {
				rows.put(cells[1].strip(), new int[] { Integer.parseInt(cells[2].strip().replace(",", "")),
						Integer.parseInt(cells[3].strip().replace(",", "")) });
			}
			catch (NumberFormatException ex) {
				// a row of another table
			}
		}
		return rows;
	}

	/**
	 * The chapter-independent lost forms, counted once: every chapter meets the same
	 * ones.
	 */
	private static int sharedLost(List<ChapterResult> results) {
		return results.stream().mapToInt(ChapterResult::sharedLost).max().orElse(0);
	}

	private static void reasons(StringBuilder sb, List<ChapterResult> results) {
		sb.append("## Most frequent failure reasons\n\n");
		sb.append("One row per test.\n\n");
		table(sb, "tests", merged(results, ChapterResult::reasons));
		sb.append("## Top-level forms lost\n\n");
		sb.append("One row per top-level form of a chapter's own files; a lost form costs every test it would "
				+ "have defined.\n\n");
		table(sb, "forms", merged(results, ChapterResult::formReasons));
		sb.append("## Shared auxiliary forms lost\n\n");
		sb.append("Forms of the auxiliary files every chapter loads, counted once.\n\n");
		table(sb, "forms",
				results.stream()
					.max(Comparator.comparingInt(ChapterResult::sharedLost))
					.map(ChapterResult::sharedReasons)
					.orElse(Map.of()));
	}

	private static Map<String, Integer> merged(List<ChapterResult> results,
			java.util.function.Function<ChapterResult, Map<String, Integer>> part) {
		Map<String, Integer> merged = new TreeMap<>();
		for (ChapterResult r : results) {
			part.apply(r).forEach((k, v) -> merged.merge(k, v, Integer::sum));
		}
		return merged;
	}

	private static void table(StringBuilder sb, String unit, Map<String, Integer> reasons) {
		sb.append("| ").append(unit).append(" | reason |\n|---:|---|\n");
		List<Map.Entry<String, Integer>> top = new ArrayList<>(reasons.entrySet());
		top.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed());
		for (Map.Entry<String, Integer> e : top.subList(0, Math.min(40, top.size()))) {
			sb.append(String.format("| %,d | `%s` |%n", e.getValue(), e.getKey().replace("|", "\\|")));
		}
		sb.append('\n');
	}

	private static double percent(int part, int whole) {
		return whole == 0 ? 0.0 : 100.0 * part / whole;
	}

	private static String suiteRevision(Path suite) {
		Path head = suite.resolve(".git").resolve("HEAD");
		try {
			if (Files.exists(head)) {
				String ref = Files.readString(head).strip();
				if (ref.startsWith("ref: ")) {
					Path target = suite.resolve(".git").resolve(ref.substring(5).strip());
					if (Files.exists(target)) {
						return Files.readString(target).strip();
					}
				}
				return ref;
			}
		}
		catch (IOException ignored) {
			// an unreadable checkout is not worth failing the report over
		}
		return "unknown";
	}

}
