package am.ik.rontolisp.clojure;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.eval.SourceLanguage;
import am.ik.rontolisp.eval.SourceLoader;
import am.ik.rontolisp.eval.SourceStandards;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReadException;
import am.ik.rontolisp.testsupport.CliStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The functions of a library's jar whose body waits for the first form naming them
 * ({@link ClojureLateBodies}), over a stand-in for {@code clojure.core.async} whose
 * {@code go} answers its body. The expected output is the oracle's ({@code clj -M},
 * {@code clj} 1.12.6, 2027-01-01) running the same files.
 */
class ClojureLateBodiesTest {

	@TempDir
	static Path dir;

	@BeforeAll
	static void writeLibrary() throws IOException {
		Map<String, String> library = new LinkedHashMap<>();
		library.put("clojure/core/async.clj", """
				(ns clojure.core.async
				  (:require [stub.impl :as impl]))
				(defmacro go [& body] (impl/block body))
				(defmacro go-loop [bindings & body] `(go (loop ~bindings ~@body)))
				(defn chan [] (go :chan))
				(defn pipe "Holds a local named like a function below." [n]
				  (go-loop [i 0 tally []]
				    (if (< i n) (recur (inc i) (conj tally (impl/step i))) tally)))
				(defn into-pipe
				  ([a b] (into-pipe a b []))
				  ([a b & more] (go (reduce into (pipe a) (map pipe (cons b (first more)))))))
				(defn tally "Names a function around a go block." [n] (count (pipe n)))
				(defprotocol Shown (shown [this]))
				(defn shower [x] (go (reify Shown (shown [_] [:shown x]))))
				""");
		library.put("stub/impl.clj", """
				(ns stub.impl)
				(defmulti visitor identity)
				(defmethod visitor :default [_] 'identity)
				(defn block [body] (list (symbol "clojure.walk" "postwalk") (visitor :go) (cons 'do body)))
				(defn step [i] (* i i))
				""");
		library.put("stub/north.clj", "(ns stub.north)\n(defn where [] :north)\n");
		library.put("stub/south.clj", "(ns stub.south)\n(defn where [] :south)\n");
		library.put("stub/sides.clj", """
				(ns stub.sides
				  (:require [clojure.core.async :refer [go]] [stub.north :as dir]))
				(defn heading [] (go (dir/where)))
				(ns-unalias *ns* 'dir)
				(require '[stub.south :as dir])
				(defn leaving [] (go (dir/where)))
				(def expanded (atom 0))
				(defmacro nth-expanded [] (swap! expanded inc))
				(defn earlier [] (go (nth-expanded)))
				(defn later [] (go (nth-expanded)))
				""");
		String forty = IntStream.range(0, 40)
			.mapToObj(i -> "(defn f" + i + " [] (go " + i + "))\n")
			.collect(Collectors.joining());
		library.put("stub/many.clj", "(ns stub.many\n  (:require [clojure.core.async :refer [go]]))\n" + forty
				+ "(defn deep [n] (go " + "(inc ".repeat(300) + "n" + ")".repeat(300) + "))\n");
		library.put("stub/more.clj", "(ns stub.more\n  (:require [clojure.core.async :refer [go]]))\n" + forty);
		library.put("stub/broken.clj", """
				(ns stub.broken
				  (:require [clojure.core.async :refer [go]]))
				(defn broken [] (go (nowhere 1)))
				""");
		try (ZipOutputStream jar = new ZipOutputStream(Files.newOutputStream(dir.resolve("async.jar")))) {
			for (Map.Entry<String, String> file : library.entrySet()) {
				Path plain = dir.resolve("async").resolve(file.getKey());
				Files.createDirectories(plain.getParent());
				Files.writeString(plain, file.getValue());
				jar.putNextEntry(new ZipEntry(file.getKey()));
				jar.write(file.getValue().getBytes(StandardCharsets.UTF_8));
				jar.closeEntry();
			}
		}
		Files.createDirectories(dir.resolve("app"));
		Files.writeString(dir.resolve("app/deps.edn"), "{:deps {stub/async {:local/root \"../async.jar\"}}}\n");
		Files.createDirectories(dir.resolve("edited"));
		Files.writeString(dir.resolve("edited/deps.edn"), "{:paths [\"../async\"]}\n");
	}

	@Test
	void aProgramHoldsTheBodiesItsFormsName() throws Exception {
		// a value a macro takes at expansion -- a call, a mapping's var -- names the
		// function too; a macro counting its calls and an alias changing below keep a
		// body in place; the first eval runs before the form that named its function; and
		// altering a var no form spells names nothing else
		String program = """
				(require '[clojure.core.async :as a] '[stub.impl :as impl])
				(println (eval '(a/tally 2)) (eval '(a/chan)))
				(require '[stub.sides :as sides])
				(defmacro at-expansion [n] (a/tally n))
				(defmacro through-a-mapping [n] ((get (ns-publics (symbol "clojure.core.async")) 'tally) n))
				(println (a/tally 3) (at-expansion 4) (through-a-mapping 5))
				(println (- (sides/later) (sides/earlier)) (sides/heading) (sides/leaving))
				(println (a/pipe 4) (with-redefs [impl/step -] (a/pipe 4)))
				(defn chosen [] #'impl/step)
				(alter-var-root (chosen) (fn [f] (comp inc f)))
				(println (a/pipe 4))
				""";
		assertThat(run("app", program)).isEqualTo("""
				2 :chan
				3 4 5
				1 :north :south
				[0 1 4 9] [0 -1 -2 -3]
				[1 2 5 10]
				""");
		assertThat(defined("app", program)).containsExactly("clojure.core.async/pipe", "clojure.core.async/tally",
				"clojure.core.async/shown", "stub.sides/heading", "stub.sides/leaving", "stub.sides/earlier",
				"stub.sides/later");
		// what the expansions run is the library's own, whatever the program adds to it
		assertThat(run("app", """
				(require '[clojure.core.async :as a] '[stub.impl :as impl])
				(defmethod impl/visitor :go [_] '(constantly :patched))
				(println (a/pipe 2) (a/go 1))
				""")).isEqualTo("[0 1] :patched\n");
		// the project's own files may be edited until they lower
		assertThat(defined("edited", program)).contains("clojure.core.async/chan", "clojure.core.async/into-pipe",
				"clojure.core.async/shower");
	}

	@Test
	void aRunningProgramsFormsNameTheRest() throws Exception {
		assertThat(run("app", """
				(require '[clojure.core.async :as a] '[stub.sides :as sides])
				(println (try (eval '(do (a/shower 1) (nope))) (catch Exception e :refused)))
				(println (eval '(a/shown (a/shower 2))) (eval '(a/into-pipe 1 2 [3])))
				(eval '(do (in-ns 'stub.south) (clojure.core/defn where [] :patched) (clojure.core/in-ns 'user)))
				(eval '(do (in-ns 'stub.sides) (clojure.core/ns-unalias 'stub.sides 'dir) (clojure.core/in-ns 'user)))
				(println (eval '(sides/heading)) (eval '(sides/leaving)))
				(eval '(do (in-ns 'clojure.core.async) (clojure.core/defn pipe [n] [n]) (clojure.core/in-ns 'user)))
				(println (sort (keys (ns-publics (symbol "clojure.core.async")))))
				(println ((resolve (symbol "clojure.core.async/tally")) 3))
				(alter-var-root (get (ns-publics 'clojure.core.async) 'chan) (fn [f] (comp name f)))
				(println (eval '(a/chan)))
				""")).isEqualTo("""
				:refused
				[:shown 2] [0 0 1 0 1 4]
				:north :patched
				(Shown chan go go-loop into-pipe pipe shower shown tally)
				1
				chan
				""");
	}

	@Test
	void anyThreadNamesABody() throws Exception {
		// one whose stack the body's walks outgrow, and several at once: no form runs
		// ahead of the bodies its lowering found lowered, and no alteration of one is
		// lost to the definition or to another's
		assertThat(run("app", """
				(require 'stub.many 'stub.more)
				(let [named (promise)]
				  (.start (Thread. nil #(deliver named (try (eval '(fn? stub.many/deep)) (catch Throwable t (str t))))
				                   "small" 262144))
				  (println (deref named 60000 :dead) (eval '(stub.many/deep 1))))
				(let [calls (map #(list (symbol "stub.many" (str "f" %))) (range 40))
				      gate (promise)
				      runs (doall (repeatedly 8 #(future @gate (mapv eval calls))))]
				  (deliver gate :open)
				  (println (every? #(= (range 40) %) (map deref runs))))
				(let [v #(resolve (symbol "stub.more" (str "f" %)))
				      gate (promise)
				      runs (doall (repeatedly 8 #(future @gate (doseq [i (range 40)]
				                                                 (alter-var-root (v i) (fn [f] (comp inc f)))
				                                                 ((v i))))))]
				  (deliver gate :open)
				  (run! deref runs)
				  (println (= (range 8 48) (map #((v %)) (range 40)))))
				""")).isEqualTo("true 301\ntrue\ntrue\n");
	}

	@Test
	void aNameNothingBindsIsRefusedBeforeTheProgramRuns() {
		assertThatThrownBy(() -> read("app", "(require 'stub.broken)")).isInstanceOf(LispReadException.class)
			.hasMessageEndingWith("stub/broken.clj:3:17: unknown name: nowhere");
	}

	/** The library's functions the program's forms define, in order. */
	private static List<String> defined(String project, String program) throws Exception {
		Pattern defun = Pattern
			.compile("^\\(DEFUN \\|c%((?:clojure\\.core\\.async|stub\\.sides)/[a-z-]+)(?:%dispatch)?\\|");
		return read(project, program).forms()
			.stream()
			.flatMap(form -> defun.matcher(form.print()).results())
			.map((MatchResult found) -> found.group(1))
			.toList();
	}

	private static Clojure.Program read(String project, String program) throws Exception {
		Path entry = dir.resolve(project).resolve("main.clj");
		Files.writeString(entry, program);
		return CliStack.call("clojure-late-read", () -> SourceLanguage.CLOJURE.readClojure(program,
				Features.INTERPRETER, entry.toString(), SourceStandards.DEFAULT, SourceLoader.fileSystem()));
	}

	private static String run(String project, String program) throws Exception {
		Clojure.Program read = read(project, program);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		CliStack.call("clojure-late-run", () -> {
			LispEvaluator evaluator = new LispEvaluator(new PrintStream(out, true, StandardCharsets.UTF_8));
			evaluator.setSourceLoader(SourceLoader.fileSystem());
			for (LispVal form : evaluator.clojureProgram(read)) {
				evaluator.eval(form);
			}
			return null;
		});
		return out.toString(StandardCharsets.UTF_8);
	}

}
