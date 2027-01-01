package am.ik.rontolisp.testsupport;

/**
 * {@code uiop:run-program} and {@code uiop:launch-program} pinned identically on the
 * interpreter and the JVM, the backends that start a program. {@code run-program}: a
 * token list run as it is and a string through {@code /bin/sh}, an output slurped as a
 * string, its lines or into a stream, an input vomited from a stream, a file appended to,
 * the error output merged into the output, the working directory, an output read while
 * the program runs and given up after a line, the exit status and the process a
 * {@code subprocess-error} carries unless ignored, and a program that cannot start.
 * {@code launch-program}: a conversation over the child's three pipes while it runs, its
 * exit code, a child ended by either signal with what it had written still readable, Lisp
 * streams as its input and output, octet pipes, both outputs into one file, a file named
 * relative to {@code *default-pathname-defaults*}, a write no child reads any more, and a
 * stream specifier it does not take. Every answer is SBCL 2.2.9's with uiop 3.3.7 for the
 * same program (2027-01-01). See {@code .kb/uiop.md}, "uiop/launch-program and
 * uiop/run-program".
 */
public final class RunProgramPrograms {

	private RunProgramPrograms() {
	}

	/**
	 * The program; {@code %p} is the path of a scratch file it writes and appends to.
	 * @param file the scratch file
	 * @return the program text
	 */
	public static String program(String file) {
		return PROGRAM.replace("%p", file);
	}

	private static final String PROGRAM = """
			(print (multiple-value-list (uiop:run-program '("echo" "hello" "world") :output :string)))
			(print (uiop:run-program "echo out; echo err >&2" :output '(:string :stripped t)
			                         :error-output :output))
			(print (uiop:run-program '("printf" "a\\\\nb\\\\n") :output :lines))
			(print (with-output-to-string (s) (uiop:run-program '("echo" "into a stream") :output s)))
			(print (with-input-from-string (in "abc")
			         (uiop:run-program '("tr" "a-z" "A-Z") :input in :output :string)))
			(uiop:run-program '("echo" "one") :output "%p" :if-output-exists :supersede)
			(uiop:run-program '("echo" "two") :output "%p" :if-output-exists :append)
			(print (uiop:read-file-lines "%p"))
			(print (uiop:run-program '("pwd") :directory "/" :output '(:string :stripped t)))
			(print (multiple-value-bind (line error code)
			           (uiop:run-program '("seq" "1" "1000000") :output :line :ignore-error-status t)
			         (list line error (plusp code))))
			(dolist (command '(("sh" "-c" "exit 3") "exit 3"))
			  (print (handler-case (uiop:run-program command)
			           (uiop:subprocess-error (c)
			             (list (uiop:subprocess-error-code c) (uiop:subprocess-error-command c)
			                   (typep (uiop:subprocess-error-process c) 'uiop:process-info))))))
			(print (nth-value 2 (uiop:run-program '("sh" "-c" "exit 3") :ignore-error-status t)))
			(print (handler-case (uiop:run-program '("no-such-program-rontolisp"))
			         (error (e) (and (search "no-such-program-rontolisp" (princ-to-string e)) t))))
			(let* ((p (uiop:launch-program
			           "while read -r line; do echo \\"got $line\\"; done; echo bye >&2; exit 5"
			           :input :stream :output :stream :error-output :stream))
			       (in (uiop:process-info-input p))
			       (out (uiop:process-info-output p)))
			  (write-line "one" in)
			  (finish-output in)
			  (print (list (read-line out) (uiop:process-alive-p p) (integerp (uiop:process-info-pid p))
			               (typep p 'uiop:process-info)))
			  (format in "two~%three~%")
			  (close in)
			  (print (loop for line = (read-line out nil) while line collect line))
			  (print (list (multiple-value-list (uiop:wait-process p)) (uiop:wait-process p)
			               (uiop:process-alive-p p) (read-line (uiop:process-info-error-output p))))
			  (print (list (open-stream-p out) (uiop:close-streams p) (open-stream-p out))))
			(let ((p (uiop:launch-program '("sh" "-c" "echo before; exec sleep 60") :output :stream)))
			  (unwind-protect
			       (print (list (read-line (uiop:process-info-output p)) (uiop:process-alive-p p)
			                    (uiop:terminate-process p) (multiple-value-list (uiop:wait-process p))
			                    (uiop:process-alive-p p) (uiop:terminate-process p)))
			    (uiop:terminate-process p :urgent t)))
			(let ((p (uiop:launch-program '("sleep" "60"))))
			  (uiop:terminate-process p :urgent t)
			  (print (list (multiple-value-list (uiop:wait-process p)) (uiop:process-info-input p)
			               (uiop:process-info-output p) (uiop:process-info-error-output p))))
			(print (with-output-to-string (s)
			         (with-input-from-string (in (format nil "b~%a~%"))
			           (uiop:wait-process
			            (uiop:launch-program "sort; echo err >&2" :input in :output s :error-output :output)))))
			(let ((p (uiop:launch-program '("cat") :input :stream :output :stream
			                              :element-type '(unsigned-byte 8))))
			  (write-byte 255 (uiop:process-info-input p))
			  (close (uiop:process-info-input p))
			  (let ((out (uiop:process-info-output p)))
			    (print (list (read-byte out) (read-byte out nil :eof) (uiop:wait-process p)))))
			(let ((p (uiop:launch-program "echo out; echo err >&2" :output "%p" :error-output #p"%p")))
			  (print (list (uiop:wait-process p) (uiop:read-file-lines "%p"))))
			(uiop:run-program "echo out; echo err >&2" :output "%p" :error-output "%p" :if-output-exists :append)
			(print (let ((*default-pathname-defaults* (uiop:pathname-directory-pathname "%p")))
			         (uiop:run-program '("cat") :input (file-namestring "%p") :output :lines)))
			(let ((p (uiop:launch-program '("true") :input :stream)))
			  (uiop:wait-process p)
			  (print (handler-case (progn (write-line "late" (uiop:process-info-input p))
			                              (finish-output (uiop:process-info-input p)))
			           (error () :broken-pipe))))
			(print (handler-case (uiop:launch-program '("true") :output :string)
			         (uiop:parameter-error (c) (princ-to-string c))))
			(print (handler-case (uiop:launch-program '("no-such-program-rontolisp"))
			         (error (e) (and (search "no-such-program-rontolisp" (princ-to-string e)) t))))
			""";

	/** What {@link #program} prints. */
	public static final String EXPECTED = """
			("hello world
			" NIL 0)
			"out
			err"
			("a" "b")
			"into a stream
			"
			"ABC"
			("one" "two")
			"/"
			("1" NIL T)
			(3 ("sh" "-c" "exit 3") T)
			(3 "exit 3" NIL)
			3
			T
			("got one" T T T)
			("got two" "got three")
			((5) 5 NIL "bye")
			(T NIL NIL)
			("before" T T (143 15) NIL NIL)
			((137 9) NIL NIL NIL)
			"a
			b
			err
			"
			(255 :EOF 0)
			(0 ("out" "err"))
			("out" "err")
			:BROKEN-PIPE
			"Incorrect I/O specifier :STRING for :OUTPUT"
			T""";

}
