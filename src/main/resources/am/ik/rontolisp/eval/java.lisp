;; The run-time half of the EXPERIMENTAL front end for a subset of the Java language
;; (am.ik.rontolisp.java), written in Common Lisp so one definition runs on every
;; backend and no emitter learns a Java name: the interpreter loads it on the first
;; resolution of a rontolisp::%java- function, the compile path splices it when the
;; program references one (JavaLibrary.java) and the tree-shaker drops what stays
;; unreachable.
;;
;; Written here from the published specification; nothing is copied or translated from
;; a JDK (.kb/java-frontend-provenance.md).
;;
;; The value model these helpers share with the lowering (.kb/java-frontend.md): null
;; is NIL, a boolean T or NIL, an int and a long an integer kept in range by the
;; lowering, a char an integer, a double a double, a String the host's immutable string,
;; an array a vector, an object a structure. A boxed int or double is the number, a
;; boxed long, byte, short or float the cons (number . tag), the tag :long, :byte, :short
;; or :float -- so an Integer and a Long of one number are two values, and equal tells
;; them apart as equals does --, a boxed char a character,
;; a boxed true T and a boxed false :false, so that no box is null. No other value of
;; a program is a cons. A StringBuilder is an adjustable character vector, a lambda a
;; function, an Object made by `new Object()` an empty vector with a fill pointer. Every
;; other class of the library is Java source lowered with the program (JavaIntrinsics).
;;
;; Three rules every definition here keeps:
;;  - What the lowering calls is a DEFUN: the interpreter loads this file when it first
;;    resolves one of its functions.
;;  - A string handed to the program is the host's IMMUTABLE string: joined by
;;    %string-concat, sliced by %substring, anything built another way wrapped in
;;    %normalize-string (.kb/string-write-runtime.md).
;;  - An `error`'s control is a literal string.
;;
;; A position of a string or of a text of the compiler's own is declared (signed-byte
;; 31), which a wasm module reads with one cast; a number of the program is at most an
;; int's (signed-byte 32). What no loop of a program runs over -- the texts a class is
;; described with, the conversions between decimal and binary -- declares speed 0, the
;; module's small form.

;; --- exceptions -----------------------------------------------------------------

;; One condition type holds every thrown object. TO-STRING is the program's function
;; answering the object's toString(), which the report of an uncaught one asks. No
;; variable or slot here is named as a function of the prelude is: the name alone
;; keeps that function in the program (`describe` kept 10 KB of wasm in every
;; program that throws, .kb/java-frontend.md, "Exceptions"). The report answers its
;; text rather than write it, which would take a string stream
;; (LispMacroExpander.renderedReport); a toString() of null is the text null.
(define-condition rontolisp::%java-throwable (error)
  ((object :initarg :object :reader rontolisp::%java-throwable-object)
   (to-string :initarg :to-string :reader rontolisp::%java-throwable-describe))
  (:report
   (lambda (condition)
     (%normalize-string
      (or (funcall (rontolisp::%java-throwable-describe condition)
                   (rontolisp::%java-throwable-object condition)) "null")))))

;; An exception the run time raises: a simple error whose text is what a JDK prints for
;; it, "java.lang.X" or "java.lang.X: message" -- a text, not a condition class of its
;; own, so a program that holds what it caught pays for no class (.kb/java-frontend.md).
(defun rontolisp::%java-raise (class message)
  (let ((text
         (if message
             (%string-concat (%string-concat class ": ") message)
             class)))
    ;; no handler of Lisp's runs where a program that is Java alone signals
    #+rontolisp-java-alone (%error text)
    #-rontolisp-java-alone (error "~A" text)))

(defun rontolisp::%java-npe ()
  (rontolisp::%java-raise "java.lang.NullPointerException" nil))

(defun rontolisp::%java-throw (object to-string)
  (if (null object)
      (rontolisp::%java-npe)
      (error 'rontolisp::%java-throwable :object object :to-string to-string)))

;; The object a condition holds, nil for a condition that is no thrown object.
(defun rontolisp::%java-thrown (condition)
  (if (typep condition 'rontolisp::%java-throwable)
      (rontolisp::%java-throwable-object condition)
      nil))

;; --- a static initialization that ended with an exception (JLS 12.4.2) ----------

;; What a later use of a class whose static initialization ended with an exception
;; throws: its NoClassDefFoundError, as the run time's text. RECORD is what the class
;; kept in place of its state -- the text a JDK gives the ExceptionInInitializerError
;; that is the error's cause, written as the line of that cause -- or no string where
;; the class kept none (.kb/java-frontend.md, "Static initialization").
(defun rontolisp::%java-unusable (name record)
  (error "~A"
         (%string-concat
          (%string-concat
           "java.lang.NoClassDefFoundError: Could not initialize class " name)
          (if (stringp record)
              (%string-concat "
Caused by: java.lang.ExceptionInInitializerError: " record)
              ""))))

;; The line of the exception a text of the run time's is: the text up to the line of
;; its cause.
(defun rontolisp::%java-text-head (text)
  (let ((caused
         (rontolisp::%java-text-at "
Caused by: " text)))
    (if (< caused 0) text (%substring text 0 caused))))

;; What a class keeps in place of its state once its static initialization ended in
;; THREAD with the error of the run time of TEXT: the text a JDK gives the cause of the
;; NoClassDefFoundError of a later use.
(defun rontolisp::%java-init-record (text thread)
  (%string-concat (%string-concat (%string-concat "Exception "
                                   (rontolisp::%java-text-head text))
                                  " [in thread \"")
                  (%string-concat thread "\"]")))

;; Raises what a static initialization ends with that met the error of the run time of
;; TEXT, as the run time's text: the error of another initialization as it is, any other
;; the cause of an ExceptionInInitializerError -- the two lines a JDK writes of one
;; nothing caught.
(defun rontolisp::%java-init-raise (text)
  (error "~A"
         (if (or (eql (rontolisp::%java-text-at
                       "java.lang.ExceptionInInitializerError" text) 0)
                 (eql (rontolisp::%java-text-at "java.lang.NoClassDefFoundError"
                                                text) 0))
             text
             (%string-concat "java.lang.ExceptionInInitializerError
Caused by: " text))))

;; In a program no catch clause of which takes an error of the run time and that starts
;; no thread, such an error passes out of a static initialization as itself. Whether the
;; error on its way out ended one: set by the initialization's end, put aside by a
;; finally while it runs -- one that ends abruptly takes the error's place -- and read by
;; the report of what nothing caught (.kb/java-frontend.md, "Exceptions").
(defvar rontolisp::%java-init-ended nil)

;; The line of what nothing caught in such a program, LINE the one a JDK writes of the
;; error itself: once the error ended a static initialization, the line of the
;; ExceptionInInitializerError a JDK writes of it, the error its cause -- but where the
;; error is a NoClassDefFoundError, an Error, which passes an initialization as it is.
;; 27 is the length of "Exception in thread \"main\" ".
(defun rontolisp::%java-init-line (line)
  (if (and rontolisp::%java-init-ended
           (not
            (eql
             (rontolisp::%java-text-at "java.lang.NoClassDefFoundError" line)
             27)))
      (%string-concat "Exception in thread \"main\" java.lang.ExceptionInInitializerError
Caused by: " (%substring line 27 (length line)))
      line))

;; The text of the exception a condition is by THE TABLE: what a static initialization
;; that met it keeps, in a program whose catch clauses make objects by the table.
(defun rontolisp::%java-exception-text (condition)
  (let ((entry (rontolisp::%java-exception-of condition)))
    (if (cdr entry)
        (%string-concat (%string-concat (car entry) ": ") (cdr entry))
        (car entry))))

;; The exception the text of an error of the run time is, as (class . message): the
;; cause the run time's text of an ExceptionInInitializerError names.
(defun rontolisp::%java-text-exception (text)
  (declare (optimize (speed 0)))
  (let ((colon (rontolisp::%java-text-at ": " text)))
    (if (< colon 0)
        (cons text nil)
        (cons (%substring text 0 colon)
              (%substring text (+ colon 2) (length text))))))

;; The message of ArrayIndexOutOfBoundsException for a condition that is an index
;; outside an array -- a type error whose type is (integer 0 (length)) -- else nil.
(defun rontolisp::%java-index-error (condition)
  (declare (optimize (speed 0)))
  (let ((type (type-error-expected-type condition))
        (index (type-error-datum condition)))
    (if (and (consp type) (eq (car type) 'integer) (eql (cadr type) 0)
             (consp (cddr type)) (consp (caddr type)) (integerp index))
        (rontolisp::%java-index-text index (car (caddr type)))
        nil)))

(defun rontolisp::%java-index-text (index length)
  (%string-concat (%string-concat
                   (%string-concat "Index " (%decimal-piece index))
                   " out of bounds for length ") (%decimal-piece length)))

(defun rontolisp::%java-range-text (start end length)
  (%string-concat (%string-concat (%string-concat (%string-concat "Range ["
                                                   (%decimal-piece start)) ", ")
                                  (%string-concat (%decimal-piece end)
                                   ") out of bounds for length "))
                  (%decimal-piece length)))

;; The text of an exception the run time raised, else nil.
(defun rontolisp::%java-raised-text (condition)
  (declare (optimize (speed 0)))
  (if (typep condition 'simple-error)
      (let ((text (simple-condition-format-control condition)))
        (if (and (stringp text) (rontolisp::%java-raised-p text)) text nil))
      nil))

(defun rontolisp::%java-raised-p (text)
  (and (> (length text) 5) (string= (%substring text 0 5) "java.")))

;; The text of the exception a condition of the host is -- a division by zero, an index
;; outside an array, a structure's accessor, an array's element or a string's character
;; read on NIL, which is null, a value of another class used or called -- else nil. A
;; call of what is no function names neither a datum nor a type; one of a Boolean, which
;; is a symbol, is of an undefined function; one of a function that takes another number
;; of arguments, a lambda of another interface, is a program error by its text.
(defun rontolisp::%java-host-text (condition)
  (declare (optimize (speed 0)))
  (cond ((typep condition 'division-by-zero)
         "java.lang.ArithmeticException: / by zero")
        ((typep condition 'type-error)
         (let ((index (rontolisp::%java-index-error condition)))
           (cond (index (%string-concat
                         "java.lang.ArrayIndexOutOfBoundsException: " index))
                 ((and (null (type-error-datum condition))
                       (type-error-expected-type condition))
                  "java.lang.NullPointerException")
                 (t "java.lang.ClassCastException"))))
        ;; the conditions named, a module of Java alone would hold them
        #-rontolisp-java-alone
        ((and (typep condition 'undefined-function)
              (rontolisp::%java-boolean-p (cell-error-name condition)))
         "java.lang.ClassCastException")
        #-rontolisp-java-alone
        ((and (typep condition 'program-error)
              (rontolisp::%java-count-report-p
               (rontolisp::%java-condition-text condition)))
         "java.lang.ClassCastException")
        (t nil)))

;; Whether the text of an error is the host's of a function called with a number of
;; arguments it does not take (ClosRegistry.ARITY_MESSAGE_PREFIX).
#-rontolisp-java-alone
(defun rontolisp::%java-count-report-p (text)
  (eql (rontolisp::%java-text-at "Function expects " text) 0))

;; The same failures of a module whose program is Java alone, which signals them itself
;; where its code meets them (LispNames.RAW_FAILURE_INTERNAL): no condition is built and
;; none is read.
(defun rontolisp::%java-raw-failure (datum)
  (if datum
      (rontolisp::%java-raise "java.lang.ClassCastException" nil)
      (rontolisp::%java-npe)))

(defun rontolisp::%java-index-failure (index length)
  (rontolisp::%java-raise "java.lang.ArrayIndexOutOfBoundsException"
                          (rontolisp::%java-index-text index length)))

(defun rontolisp::%java-division-failure ()
  (rontolisp::%java-raise "java.lang.ArithmeticException" "/ by zero"))

;; THE TABLE: the exception a condition the run time or the host raised is, as
;; (class . message); any other error is a RuntimeException of its text. A thrown
;; object's own condition is no entry: it IS the object. JavaLowering.RAISED and
;; FORMAT_RAISED list the classes this answers; JavaLoweringTest holds them together.
#-rontolisp-interpreter
(defun rontolisp::%java-exception-of (condition)
  (declare (optimize (speed 0)))
  (let ((text (rontolisp::%java-raised-text condition)))
    (if (null text) (setq text (rontolisp::%java-host-text condition)))
    (if text
        (let ((colon (search ": " text)))
          (if colon
              (cons (%substring text 0 colon)
                    (%substring text (+ colon 2) (length text)))
              (cons text nil)))
        (cons "java.lang.RuntimeException"
              (rontolisp::%java-condition-text condition)))))

#+rontolisp-interpreter
(defun rontolisp::%java-exception-of (condition)
  (declare (optimize (speed 0)))
  (if (rontolisp::%overflow-condition-p condition)
      (cons "java.lang.StackOverflowError" nil)
      (let ((text (rontolisp::%java-raised-text condition)))
        (if (null text) (setq text (rontolisp::%java-host-text condition)))
        (if text
            (let ((colon (search ": " text)))
              (if colon
                  (cons (%substring text 0 colon)
                        (%substring text (+ colon 2) (length text)))
                  (cons text nil)))
            (cons "java.lang.RuntimeException"
                  (rontolisp::%java-condition-text condition))))))

(defun rontolisp::%java-condition-text (condition)
  (%normalize-string (princ-to-string condition)))

;; Where PART first is in TEXT, -1 when nowhere: the backend's own search of two
;; whole strings, the one string operation the report of an uncaught condition reads
;; its text with (`search` brings its keywords and the sequence arms into every
;; program, a loop over the characters its signal sites). Both are the host's
;; immutable strings, which every backend decides.
(defun rontolisp::%java-text-at (part text)
  (%string-search part text 0 nil 0 nil))

;; The text of the exception a report of the host is: the same failures
;; rontolisp::%java-host-text reads off a condition, read off the one line every backend
;; reports them by (.kb/error-handling.md, "An uncaught condition reports ONE line"),
;; where no condition is held. Else nil.
#-rontolisp-java-alone
(defun rontolisp::%java-host-report (text)
  (let ((value (rontolisp::%java-text-at "The value " text))
        (type (rontolisp::%java-text-at " is not of type " text)))
    (cond ((and (eql (rontolisp::%java-text-at "Division by zero" text) 0)
                (eql (length text) 16))
           "java.lang.ArithmeticException: / by zero")
          ((and (< -1 value type)
                (or (eql value 0)
                    (eql (rontolisp::%java-text-at ": The value " text)
                         (- value 2))))
           (rontolisp::%java-type-report (%substring text (+ value 10) type)
            (%substring text (+ type 16) (length text))))
          ((or (eql (rontolisp::%java-text-at "Not a function: " text) 0)
               (eql
                (rontolisp::%java-text-at "The function T is undefined" text) 0)
               (eql (rontolisp::%java-text-at "The function :FALSE is undefined"
                                              text) 0)
               (rontolisp::%java-count-report-p text))
           "java.lang.ClassCastException")
          (t nil))))

;; A type error's report, by the value and the type it names: nil is null, an integer
;; outside (INTEGER 0 (length)) an index outside an array.
#-rontolisp-java-alone
(defun rontolisp::%java-type-report (value type)
  (cond ((and (eql (rontolisp::%java-text-at "NIL" value) 0)
              (eql (length value) 3))
         "java.lang.NullPointerException")
        ((and (eql (rontolisp::%java-text-at "(INTEGER 0 (" type) 0)
              (eql (rontolisp::%java-text-at "))" type) (- (length type) 2)))
         (%string-concat (%string-concat
                          (%string-concat
                           "java.lang.ArrayIndexOutOfBoundsException: Index "
                           value) " out of bounds for length ")
                         (%substring type 12 (- (length type) 2))))
        (t "java.lang.ClassCastException")))

;; What nothing caught, as the line a JDK writes first, for the pipeline's report of
;; an uncaught condition to write (%reporting-uncaught; the status 1 follows it). TEXT
;; is the condition's report: what the run time raised is its own text, a failure of
;; the host the exception it is, any other error of rontolisp's own a RuntimeException
;; of its text. No condition is held, so no signal site builds one
;; (.kb/java-frontend.md, "Exceptions").
(defun rontolisp::%java-uncaught-line (condition text)
  (finish-output)
  (let ((text (%normalize-string text)))
    (%string-concat "Exception in thread \"main\" "
                    (cond ((eql (rontolisp::%java-text-at "java." text) 0) text)
                          #-rontolisp-java-alone
                          ((rontolisp::%java-host-report text))
                          (t (%string-concat "java.lang.RuntimeException: "
                                             text))))))

;; The same in a program that throws objects: one is reported by its toString(), which
;; is its condition's report.
#-(or rontolisp-java-groups rontolisp-java-alone)
(defun rontolisp::%java-uncaught-thrown-line (condition text)
  (if (and condition (typep condition 'rontolisp::%java-throwable))
      (progn
        (finish-output)
        (%string-concat "Exception in thread \"main\" " text))
      (rontolisp::%java-uncaught-line condition text)))

;; In a module of Java alone, which reads no failure of the host's. The prefix is cut
;; and compared with what the name of a thrown object's class takes; a program that
;; throws nothing has a use for neither, and searches.
#+(and rontolisp-java-alone (not rontolisp-java-groups))
(defun rontolisp::%java-uncaught-thrown-line (condition text)
  (finish-output)
  (let ((text (%normalize-string text)))
    (%string-concat "Exception in thread \"main\" "
                    (if (or (and condition
                                 (typep condition 'rontolisp::%java-throwable))
                            (rontolisp::%java-raised-p text))
                        text
                        (%string-concat "java.lang.RuntimeException: " text)))))

;; Where the program names a thread's group, a handler the main thread has takes what it
;; left uncaught instead: nothing is written here, and a JDK's status 1 follows.
#+rontolisp-java-groups
(defun rontolisp::%java-uncaught-thrown-line (condition text)
  (if (and condition (typep condition 'rontolisp::%java-throwable))
      (progn
        (finish-output)
        (if (rontolisp::%java-dispatch-main condition)
            (progn
              (finish-output *error-output*)
              (%host-exit 1))
            (%string-concat "Exception in thread \"main\" " text)))
      (rontolisp::%java-uncaught-line condition text)))

;; What a session's step left uncaught, signalled again as one line naming the
;; exception: the REPL reports it and reads the next buffer (.kb/java-frontend.md,
;; "A session").
(defun rontolisp::%java-session-error (condition)
  (error "~A"
         (%string-concat "Exception "
                         (if (typep condition 'rontolisp::%java-throwable)
                             (funcall
                              (rontolisp::%java-throwable-describe condition)
                              (rontolisp::%java-throwable-object condition))
                             (rontolisp::%java-exception-text condition)))))

;; What a Common Lisp function a native method names answers for a String: the
;; program's immutable string.
(defun rontolisp::%java-lisp-string (s) (if (null s) nil (%normalize-string s)))

;; A cell of a Lisp list Common Lisp hands the program: a cons no box is, a box's cdr
;; being its tag.
(defun rontolisp::%java-cell-p (x) (and (consp x) (not (keywordp (cdr x)))))

;; A vector Common Lisp hands where the program takes a list: one that is no string.
(defun rontolisp::%java-vector-p (x) (and (vectorp x) (not (stringp x))))

;; The keys a hash table holds, as a vector: what a walk of its entries goes over.
(defun rontolisp::%java-table-keys (table)
  (let ((keys nil))
    (maphash (lambda (key value)
               (declare (ignore value))
               (push key keys)) table)
    (coerce (nreverse keys) 'vector)))

;; A session shows a string and a char as their literals.
(defun rontolisp::%java-echo-string (s)
  (if (null s)
      "null"
      (%normalize-string
       (with-output-to-string (out)
         (write-char #\" out)
         (loop for c across s do (rontolisp::%java-echo-escape c #\" out))
         (write-char #\" out)))))

(defun rontolisp::%java-echo-char (code)
  (%normalize-string
   (with-output-to-string (out)
     (write-char #\' out)
     (rontolisp::%java-echo-escape (code-char code) #\' out)
     (write-char #\' out))))

;; A session shows an array as int[2] { 1, 2 }: SHOW writes an element.
(defun rontolisp::%java-echo-array (array name below show)
  (if (null array)
      "null"
      (%normalize-string
       (with-output-to-string (out)
         (write-string name out)
         (write-char #\[ out)
         (write-string (%decimal-piece (length array)) out)
         (write-char #\] out)
         (write-string below out)
         (write-string " {" out)
         (let ((first t))
           (loop for e across array
                 do (write-string (if first " " ", ") out) (setq first nil)
                   (write-string (funcall show e) out)))
         (write-string " }" out)))))

(defun rontolisp::%java-echo-escape (c quote out)
  (cond ((char= c #\Newline) (write-string "\\n" out))
        ((char= c #\Tab) (write-string "\\t" out))
        ((char= c #\Return) (write-string "\\r" out))
        (t
         (if (or (char= c quote) (char= c #\\)) (write-char #\\ out))
         (write-char c out))))

;; A call of a method no class of its receiver has: the receiver is null, or a value an
;; unchecked type argument let through.
(defun rontolisp::%java-no-receiver (object)
  (if object
      (rontolisp::%java-raise "java.lang.ClassCastException" nil)
      (rontolisp::%java-npe)))

;; new T[n]: a negative length is the language's exception.
(defun rontolisp::%java-array-length (n)
  (if (< n 0)
      (rontolisp::%java-raise "java.lang.NegativeArraySizeException"
                              (%decimal-piece n))
      n))

;; String.charAt outside the string: the language's exception.
(defun rontolisp::%java-string-index (index s)
  (rontolisp::%java-raise "java.lang.StringIndexOutOfBoundsException"
                          (rontolisp::%java-index-text index (length s))))

;; --- text -------------------------------------------------------------------------

(defun rontolisp::%java-char-string (code)
  (%normalize-string (%string (code-char code))))

(defun rontolisp::%java-hex (n) (rontolisp::%java-bit-digits n 15 268435455 87))

(defvar rontolisp::%java-identities nil)

(defvar rontolisp::%java-identity-count 0)

;; What a program that started a thread does of the run time's own state
;; (rontolisp::%java-thread-start sets it): the tables are shared from then on, and an
;; exit is every thread's. Nil until then, so a program that starts none pays a test
;; and holds no lock.
(defvar rontolisp::%java-shared nil)

;; An object's identity hash: a number of its own, kept beside it from the first time
;; it is asked.
(defun rontolisp::%java-identity-hash (object)
  (if rontolisp::%java-shared
      (let ((number (funcall rontolisp::%java-shared t object))) number)
      (rontolisp::%java-identity-number object)))

(defun rontolisp::%java-identity-number (object)
  (if (null rontolisp::%java-identities)
      (setq rontolisp::%java-identities (make-hash-table :test 'eq)))
  (let ((known (gethash object rontolisp::%java-identities)))
    (if known
        known
        (progn
          (setq rontolisp::%java-identity-count
                (logand (+ (* rontolisp::%java-identity-count 1103515245) 12345)
                        2147483647))
          (setf (gethash object rontolisp::%java-identities)
                rontolisp::%java-identity-count)))))

;; The name a structure of the program was declared with: the lowering escapes a name
;; holding no lowercase letter behind "j%". No value of a Java program but an instance of
;; one comes here. A wasm module that is Java alone has no tag of a structure
;; (%obj-bare-name), elsewhere the name is behind the tag's "%struct-"; and one that makes
;; its class objects where they are first asked for defines this function itself.
#-rontolisp-java-named
(defun rontolisp::%java-structure-name (object)
  (declare (optimize (speed 0)))
  (let ((name
         #+rontolisp-java-alone (%obj-bare-name object)
         #-rontolisp-java-alone
         (let ((tag (symbol-name (%obj-tag object))))
           (if (> (length tag) 8) (%substring tag 8 (length tag)) tag))))
    (if (and (> (length name) 2) (char= (char name 0) #\j)
             (char= (char name 1) #\%))
        (%substring name 2 (length name))
        name)))

;; OBJECT's class NAME, "@" and its identity hash in hex. The object first: the fold of a
;; start-up image walks a function once for each value of its first argument, so each
;; object is walked for itself and none is joined with another (.kb/startup-image.md,
;; "The fold").
(defun rontolisp::%java-identity-string (object name)
  (%string-concat (%string-concat name "@")
   (rontolisp::%java-hex (rontolisp::%java-identity-hash object))))

;; Object.toString() of a value no class of the program answers for.
(defun rontolisp::%java-to-string (x)
  (cond ((null x) "null")
        ((stringp x) (if (simple-string-p x) x (rontolisp::%java-sb-string x)))
        ((integerp x) (%decimal-piece x))
        ((floatp x) (%double-text x))
        ((consp x)
         (if (eq (cdr x) :float)
             (%single-text (car x))
             (%decimal-piece (car x))))
        ((eq x t) "true")
        ((eq x :false) "false")
        ((characterp x) (%normalize-string (%string x)))
        ((functionp x) (rontolisp::%java-identity-string x "Lambda"))
        ((vectorp x)
         (if (array-has-fill-pointer-p x)
             (rontolisp::%java-identity-string x "java.lang.Object")
             (rontolisp::%java-identity-string x
              (car (cdr (rontolisp::%java-array-class x nil))))))
        (t (rontolisp::%java-identity-string x
            (rontolisp::%java-structure-name x)))))

;; A String as a text it is joined to takes it.
(defun rontolisp::%java-string-text (x) (if x x "null"))

;; The text of a value that is a String or a StringBuilder: of a type whose other values
;; are instances of classes of Java source.
(defun rontolisp::%java-sequence-string (x)
  (if (simple-string-p x) x (rontolisp::%java-sb-string x)))

;; The class name of a value no class of the program answers for.
(defun rontolisp::%java-class-name (x qualified)
  (cond ((null x) (rontolisp::%java-npe))
   ((stringp x)
    (if (simple-string-p x)
        (if qualified "java.lang.String" "String")
        (if qualified "java.lang.StringBuilder" "StringBuilder")))
   ((integerp x) (if qualified "java.lang.Integer" "Integer"))
   ((consp x)
    (let ((name (rontolisp::%java-box-name x)))
      (if qualified (%string-concat "java.lang." name) name)))
   ((floatp x) (if qualified "java.lang.Double" "Double"))
   ((or (eq x t) (eq x :false)) (if qualified "java.lang.Boolean" "Boolean"))
   ((characterp x) (if qualified "java.lang.Character" "Character"))
   ((and (vectorp x) (array-has-fill-pointer-p x))
    (if qualified "java.lang.Object" "Object"))
   ((vectorp x)
    (let ((class (rontolisp::%java-array-class x nil)))
      (if qualified (car (cdr class)) (car class))))
   (t (error
       "getClass() of this value is not supported by the experimental Java subset yet"))))

;; The class objects of the classes an object can be of, by the tag of their objects'
;; structure: of CLASSES "%struct-" and the binary name NAME answers of the object;
;; RENAMED holds each other object and its tag after it.
(defun rontolisp::%java-classes-by-tag (classes name renamed)
  (let ((table (make-hash-table :test 'equal)) (i 0) (n (length classes)))
    (while (< i n)
      (let ((class (svref classes i)))
        (setf (gethash (%string-concat "%struct-" (funcall name class)) table)
              class))
      (setq i (+ i 1)))
    (while renamed
      (setf (gethash (car (cdr renamed)) table) (car renamed))
      (setq renamed (cdr (cdr renamed))))
    table))

;; The number of WIDTH digits of a base of 64 from #\0 at AT of TEXT.
(defun rontolisp::%java-text-digits (text at width)
  (declare (type (signed-byte 31) at width))
  (let ((value 0) (stop (+ at width)))
    (declare (type (signed-byte 31) value stop))
    (while (< at stop)
      (setq value (+ (* value 64) (- (char-code (char text at)) 48)))
      (setq at (+ at 1)))
    value))

;; The place of the class object a binary name NAME finds, of TEXT
;; (JavaLowering.classNamedText): the count of digits a place is written with, then each
;; name after a space and followed by "!" and its place in digits of a base of 64 from
;; #\0. NIL for a name the text does not hold; no name holds a space.
(defun rontolisp::%java-text-named (text name)
  (declare (optimize (speed 0)))
  (let ((at
         (if (position #\Space name)
             nil
             (search (%string-concat " " (%string-concat name "!")) text))))
    (if at
        (rontolisp::%java-text-digits text (+ at (length name) 2)
                                      (- (char-code (char text 0)) 48))
        nil)))

;; The binary names of a program's class objects by their places, from 1, of TEXT
;; (JavaClassRecords.namesText): the count of digits a package's number is written with
;; and the count of the packages; the packages, each with its dot; the number of each
;; name's package, from 1 (0 for none); then each name's rest after its package. A space
;; before each package, the numbers and each rest; every number in digits of a base of
;; 64 from #\0. A new vector, NIL at place 0.
(defun rontolisp::%java-class-names (text)
  (declare (optimize (speed 0)))
  (let* ((pieces
          (or (%string-split text " " -1) (rontolisp::%java-spaced text)))
         (head (aref pieces 0))
         (width (- (char-code (char head 0)) 48))
         (count (rontolisp::%java-text-digits head 1 width))
         (numbers (aref pieces (+ count 1)))
         (places (- (length pieces) count 2))
         (names (make-array (+ places 1) :initial-element nil))
         (place 1))
    (declare (type (signed-byte 31) width count places place))
    (while (<= place places)
      (let ((number
             (rontolisp::%java-text-digits numbers (* (- place 1) width) width))
            (rest (aref pieces (+ count 1 place))))
        (declare (type (signed-byte 31) number))
        (setf (svref names place)
         (if (= number 0) rest (%string-concat (aref pieces number) rest))))
      (setq place (+ place 1)))
    names))

;; The pieces of TEXT between its spaces, in a vector: what %string-split answers where
;; the backend has no split of its own.
(defun rontolisp::%java-spaced (text)
  (declare (optimize (speed 0)))
  (let ((pieces (make-array 16 :adjustable t :fill-pointer 0))
        (at 0)
        (i 0)
        (n (length text)))
    (declare (type (signed-byte 31) at i n))
    (while (< i n)
      (if (= (char-code (char text i)) 32)
          (progn
            (vector-push-extend (subseq text at i) pieces)
            (setq at (+ i 1))))
      (setq i (+ i 1)))
    (vector-push-extend (subseq text at n) pieces)
    pieces))

;; The class object of an object whose structure's tag is TAG among TABLE's; NIL for no
;; tag, or one of no class there.
(defun rontolisp::%java-class-of-tag (tag table)
  (if tag (values (gethash (symbol-name tag) table)) nil))

;; getClass() read as a value of what no class object stands for: a lambda.
(defun rontolisp::%java-no-class (x)
  (if (null x)
      (rontolisp::%java-npe)
      (error
       "getClass() of this value is not supported by the experimental Java subset yet")))

;; --- the class of an array ------------------------------------------------------------
;; An array is a vector, which tells the class of an array of int, byte, char, float,
;; double and boolean by its element type and reads as an Object[] otherwise. The class
;; of an array of long, of short or of references other than Object is what the run
;; time gave it where a program that asks an array's class widened its type: a CLASS
;; is the array's simple name, then the names of the array types it is an instance of,
;; its own first. The array keeps it (%array-java-class), but for an array of short,
;; whose vector has no place for one: those are kept beside, in a program that widens one.

;; An array whose type is widened: it is given its class, and the arrays it holds theirs
;; as deep as LEVELS goes, but where one has its class already.
(defun rontolisp::%java-array-widened (array levels)
  (declare (optimize (speed 0)))
  (if (and array (null (rontolisp::%java-array-recorded array)))
      (progn
        #-rontolisp-java-shorts (%array-java-class array (car levels))
        #+rontolisp-java-shorts
        (if (null (%array-java-class array (car levels)))
            (rontolisp::%java-array-of-short array t))
        (if (cdr levels)
            (let ((i 0) (n (length array)))
              (while (< i n)
                (rontolisp::%java-array-widened (aref array i) (cdr levels))
                (setq i (+ i 1)))))))
  array)

;; The class of an array: what it was given, else FALLBACK -- the class of its static
;; type when that is an array type --, else what its vector tells.
(defun rontolisp::%java-array-class (array fallback)
  (let ((recorded (rontolisp::%java-array-recorded array)))
    (if recorded
        recorded
        (if fallback
            fallback
            (let ((type (array-element-type array)))
              (cond ((equal type '(unsigned-byte 32)) '("int[]" "[I"))
                    ((equal type '(unsigned-byte 16)) '("char[]" "[C"))
                    ((equal type '(unsigned-byte 8)) '("byte[]" "[B"))
                    ((eq type 'double-float) '("double[]" "[D"))
                    ((eq type 'single-float) '("float[]" "[F"))
                    ((eq type 'bit) '("boolean[]" "[Z"))
                    (t '("Object[]" "[Ljava.lang.Object;"))))))))

;; The class an array was given; NIL for none.
(defun rontolisp::%java-array-recorded (array)
  #-rontolisp-java-shorts (%array-java-class array)
  #+rontolisp-java-shorts
  (or (%array-java-class array)
      (if (rontolisp::%java-array-of-short array nil) '("short[]" "[S") nil)))

;; The arrays of short whose type was widened: a list on wasm, where every packed vector
;; has one hash, a table of their identities elsewhere.
#+rontolisp-java-shorts (defvar rontolisp::%java-short-arrays nil)

;; Whether an array is one of them, which WIDENED makes it.
#+(and rontolisp-java-shorts rontolisp-wasm)
(defun rontolisp::%java-array-of-short (array widened)
  (let ((rest rontolisp::%java-short-arrays))
    (while (and rest (not (eq (car rest) array))) (setq rest (cdr rest)))
    (or rest
        (if widened
            (setq rontolisp::%java-short-arrays
                  (cons array rontolisp::%java-short-arrays))
            nil))))

#+(and rontolisp-java-shorts (not rontolisp-wasm))
(defun rontolisp::%java-array-of-short (array widened)
  (if (or widened rontolisp::%java-short-arrays)
      (if rontolisp::%java-shared
          (funcall rontolisp::%java-shared :array (cons array widened))
          (rontolisp::%java-short-array array widened))
      nil))

#+(and rontolisp-java-shorts (not rontolisp-wasm))
(defun rontolisp::%java-short-array (array widened)
  (if (null rontolisp::%java-short-arrays)
      (setq rontolisp::%java-short-arrays (make-hash-table :test 'eq)))
  (or (gethash array rontolisp::%java-short-arrays)
      (if widened (setf (gethash array rontolisp::%java-short-arrays) t) nil)))

;; Whether a value is an instance of the array type NAMED, FALLBACK as
;; %java-array-class takes it.
(defun rontolisp::%java-array-is (value name fallback)
  (if (and (vectorp value) (not (stringp value))
           (not (array-has-fill-pointer-p value)))
      (if (member name (cdr (rontolisp::%java-array-class value fallback))
                  :test #'equal)
          t
          nil)
      nil))

;; %java-array-is of an array type of DIMENSIONS dimensions whose innermost element type
;; is above every array, Cloneable or Serializable: an array of more dimensions is one
;; too, which its class does not name.
(defun rontolisp::%java-array-is-above (value name dimensions fallback)
  (if (rontolisp::%java-array-is value name fallback)
      t
      (if (and (vectorp value) (not (stringp value))
               (not (array-has-fill-pointer-p value)))
          (let ((own (car (cdr (rontolisp::%java-array-class value fallback)))))
            (if (> (length own) dimensions)
                (char= (char own dimensions) #\[)
                nil))
          nil)))

;; %java-array-is of an array type made where the program runs, which may be one of
;; %java-array-is-above's.
(defun rontolisp::%java-array-is-made (value name)
  (let ((dimensions (position #\L name)))
    (if (and dimensions
             (member (subseq name dimensions)
                     '("Ljava.io.Serializable;" "Ljava.lang.Cloneable;")
                     :test #'equal))
        (rontolisp::%java-array-is-above value name dimensions nil)
        (rontolisp::%java-array-is value name nil))))

;; getClass().getName() and getSimpleName() of an array whose static type is an array
;; type of the class FALLBACK.
(defun rontolisp::%java-array-class-name (array fallback qualified)
  (if (null array) (rontolisp::%java-npe))
  (let ((class (rontolisp::%java-array-class array fallback)))
    (if qualified (car (cdr class)) (car class))))

;; An array made as a copy of ORIGINAL: of its class.
(defun rontolisp::%java-array-like (made original)
  (let ((class (rontolisp::%java-array-recorded original)))
    (if class (rontolisp::%java-array-widened made (list class))))
  made)

;; --- the arrays java.lang.reflect.Array makes and uses ------------------------------

;; The letter the class of an array spells after its first '[' ("[I" an array of int's
;; I, "[[I" a '['), as a code, or 0 for a value that is no array.
(defun rontolisp::%java-array-kind (x)
  (if (and (vectorp x) (not (stringp x)) (not (array-has-fill-pointer-p x)))
      (char-code (char (car (cdr (rontolisp::%java-array-class x nil))) 1))
      0))

;; The class of an array of the arrays of the class CLASS: what an array of the elements'
;; supertypes is, and an Object[].
(defun rontolisp::%java-array-nest (class)
  (declare (optimize (speed 0)))
  (let ((names (list "[Ljava.lang.Object;")) (rest (reverse (cdr class))))
    (while rest
      (setq names (cons (%string-concat "[" (car rest)) names))
      (setq rest (cdr rest)))
    (cons (%string-concat (car class) "[]") names)))

;; The class of an array of the class whose object is at PLACE among the COUNT the tables
;; over the class objects test, read off that place's line of TEXT (the lowering's
;; %array-of); NIL where it has none. Made once a place. Its simple name is the object's
;; SIMPLE and "[]", its own name the line's first character's: 'L' "[L", the object's NAME
;; and ";", '[' "[" and the NAME of an array type, a primitive type's letter "[" and the
;; letter. Then the names of the array types it is an instance of, an entry each: a '['
;; for each dimension more, then the place of the class object it is an array of and ';'
;; (NAMES answers that object's name), 'L', a name and ';', or a primitive type's letter.
(defvar rontolisp::%java-array-records nil)

(defun rontolisp::%java-array-record (text place count simple name names)
  (declare (optimize (speed 0)))
  (declare (type (signed-byte 31) place count))
  (let ((records rontolisp::%java-array-records))
    (if (null records)
        (progn
          (setq records (make-array (+ count 1) :initial-element nil))
          (setq rontolisp::%java-array-records records)))
    (if (and (> place 0) (<= place count))
        (or (aref records place)
            (let ((line (rontolisp::%java-text-line text place count)))
              (if line
                  (setf (aref records place)
                        (rontolisp::%java-array-read line simple name names))
                  nil)))
        nil)))

(defun rontolisp::%java-array-read (line simple name names)
  (declare (optimize (speed 0)))
  (let ((form (char line 0)) (at 1) (end (length line)) (entries nil))
    (declare (type (signed-byte 31) at end))
    (while (< at end)
      (let ((dimensions "["))
        (while (char= (char line at) #\[)
          (setq dimensions (%string-concat dimensions "["))
          (setq at (+ at 1)))
        (let ((c (char line at)))
          (cond ((digit-char-p c)
                 (let ((place 0))
                   (declare (type (signed-byte 31) place))
                   (while (char/= (char line at) #\;)
                     (setq place
                           (+ (* place 10) (- (char-code (char line at)) 48)))
                     (setq at (+ at 1)))
                   (let ((named (%string-concat (funcall names place) ";")))
                     (setq entries
                           (cons (%string-concat dimensions
                                                 (%string-concat "L" named))
                                 entries)))
                   (setq at (+ at 1))))
                ((char= c #\L)
                 (let ((stop (+ (position #\; line :start at) 1)))
                   (setq entries
                         (cons (%string-concat dimensions (subseq line at stop))
                               entries))
                   (setq at stop)))
                (t
                 (setq entries
                       (cons (%string-concat dimensions (%string c)) entries))
                 (setq at (+ at 1)))))))
    (cons (%string-concat simple "[]")
          (cons (cond ((char= form #\L)
                       (%string-concat "[L" (%string-concat name ";")))
                      ((char= form #\[) (%string-concat "[" name))
                      (t (%string-concat "[" (%string form))))
                (nreverse entries)))))

;; --- the tables over the class objects as texts ---------------------------------------
;; A table answering data of each class object the tables over them test is a text read
;; where the program runs (JavaLowering.placed): its first character the count of digits
;; a number is written with, from #\0; then numbers, each in that many digits of a base of
;; 64 from #\0. A text of lines, one of each place from 1 to its count, has the count of
;; the places of a group, then where the lines of each group behind the first begin among
;; the lines, then each line and a #\Newline.

;; The number at INDEX, from 0, of a text's numbers.
(defun rontolisp::%java-text-number (text index)
  (declare (type (signed-byte 31) index))
  (let ((width (- (char-code (char text 0)) 48)) (value 0))
    (declare (type (signed-byte 31) width value))
    (let ((at (+ 1 (* index width))))
      (declare (type (signed-byte 31) at))
      (let ((stop (+ at width)))
        (declare (type (signed-byte 31) stop))
        (while (< at stop)
          (setq value (+ (* value 64) (- (char-code (char text at)) 48)))
          (setq at (+ at 1)))))
    value))

;; The number of PLACE, from 1, among a text's numbers; 0 where there is none.
(defun rontolisp::%java-text-placed (text place)
  (declare (type (signed-byte 31) place))
  (if (and (> place 0)
           (< (* place (- (char-code (char text 0)) 48)) (length text)))
      (rontolisp::%java-text-number text (- place 1))
      0))

;; The first of a text's numbers that is the place of NAME among NAMES; 0 where none is.
(defun rontolisp::%java-text-placed-name (text name names)
  (declare (optimize (speed 0)))
  (let ((i 1) (place (rontolisp::%java-text-placed text 1)))
    (declare (type (signed-byte 31) i place))
    (while (and (> place 0) (not (equal name (svref names place))))
      (setq i (+ i 1))
      (setq place (rontolisp::%java-text-placed text i)))
    place))

;; The number of PLACE among a sparse text's places, 0 where it is none of them: its first
;; character the count of digits a place is written with, from #\0, its second that of a
;; number, 0 where each place answers 1; then each place and its number, in the order of
;; the places, found by halving the entries.
(defun rontolisp::%java-text-sparse (text place)
  (declare (type (signed-byte 31) place))
  (let ((width (- (char-code (char text 0)) 48))
        (digits (- (char-code (char text 1)) 48))
        (low 0)
        (high 0)
        (found 0))
    (declare (type (signed-byte 31) width digits low high found))
    (setq high (truncate (- (length text) 2) (+ width digits)))
    (while (< low high)
      (let ((middle (ash (+ low high) -1)) (at 0) (stop 0) (key 0))
        (declare (type (signed-byte 31) middle at stop key))
        (setq at (+ 2 (* middle (+ width digits))))
        (setq stop (+ at width))
        (while (< at stop)
          (setq key (+ (* key 64) (- (char-code (char text at)) 48)))
          (setq at (+ at 1)))
        (if (< key place)
            (setq low (+ middle 1))
            (if (> key place)
                (setq high middle)
                (progn
                  (setq found (if (= digits 0) 1 0))
                  (setq stop (+ at digits))
                  (while (< at stop)
                    (setq found
                          (+ (* found 64) (- (char-code (char text at)) 48)))
                    (setq at (+ at 1)))
                  (setq low high))))))
    found))

;; The field INDEX, from 0, of a line of fields between #\| (a class of the JDK's line of
;; %class-members' text, JavaLowering.jdkMembersText), or DEFAULT where it is empty.
(defun rontolisp::%java-line-field (line index default)
  (declare (optimize (speed 0)))
  (declare (type (signed-byte 31) index))
  (let ((start 0) (at 0) (end (length line)) (field 0))
    (declare (type (signed-byte 31) start at end field))
    (while (and (< at end)
                (or (< field index) (/= (char-code (char line at)) 124)))
      (if (= (char-code (char line at)) 124)
          (progn
            (setq field (+ field 1))
            (setq start (+ at 1))))
      (setq at (+ at 1)))
    (if (< start at) (subseq line start at) default)))

;; The number, in decimal, a field of a line holds, or DEFAULT where it is empty.
(defun rontolisp::%java-line-number (line index default)
  (declare (optimize (speed 0)))
  (let ((text (rontolisp::%java-line-field line index nil))
        (at 0)
        (value 0)
        (sign 1))
    (declare (type (signed-byte 31) at))
    (if (null text)
        default
        (progn
          (if (= (char-code (char text 0)) 45)
              (progn
                (setq sign -1)
                (setq at 1)))
          (while (< at (length text))
            (setq value (+ (* value 10) (- (char-code (char text at)) 48)))
            (setq at (+ at 1)))
          (* sign value)))))

;; The numbers, in decimal between spaces, a field of a line holds, as a list.
(defun rontolisp::%java-line-numbers (line index)
  (declare (optimize (speed 0)))
  (let ((text (rontolisp::%java-line-field line index ""))
        (at 0)
        (value 0)
        (numbers nil))
    (declare (type (signed-byte 31) at))
    (while (< at (length text))
      (if (= (char-code (char text at)) 32)
          (progn
            (setq numbers (cons value numbers))
            (setq value 0))
          (setq value (+ (* value 10) (- (char-code (char text at)) 48))))
      (setq at (+ at 1)))
    (if (> (length text) 0) (setq numbers (cons value numbers)))
    (nreverse numbers)))

;; The objects at the places a text of numbers lists, each what OBJECT answers of its
;; place: the class objects a table holds, where each is made where first asked for.
(defun rontolisp::%java-placed-objects (text object)
  (declare (optimize (speed 0)))
  (let ((width (- (char-code (char text 0)) 48)) (i 0))
    (declare (type (signed-byte 31) width i))
    (let ((count (truncate (- (length text) 1) width)))
      (declare (type (signed-byte 31) count))
      (let ((made (make-array count :initial-element nil)))
        (while (< i count)
          (setf (svref made i)
                (funcall object (rontolisp::%java-text-number text i)))
          (setq i (+ i 1)))
        made))))

;; The line of PLACE among the COUNT of a text of lines; NIL where it is empty or there is
;; none.
(defun rontolisp::%java-text-line (text place count)
  (declare (optimize (speed 0)))
  (declare (type (signed-byte 31) place count))
  (if (and (> place 0) (<= place count))
      (let* ((group (rontolisp::%java-text-number text 0))
             (before (- place 1))
             (groups (truncate before group))
             (skipped (- before (* groups group)))
             (at
              (+ 1
               (* (truncate (+ count group -1) group)
                  (- (char-code (char text 0)) 48))
               (if (> groups 0) (rontolisp::%java-text-number text groups) 0))))
        (declare (type (signed-byte 31) group before groups skipped at))
        (while (> skipped 0)
          (setq at (+ 1 (rontolisp::%java-index-of-char text 10 at)))
          (setq skipped (- skipped 1)))
        (let ((end (rontolisp::%java-index-of-char text 10 at)))
          (declare (type (signed-byte 31) end))
          (if (< at end) (subseq text at end) nil)))
      nil))

;; The annotations of a class of the JDK or of a member, read off the class's LINE
;; (JavaLowering.jdkAnnotations): entries each after #\;, a key -- #\_ the class, #\.
;; and a field's name, a member's place -- then #\= and the numbers of its own between
;; #\, (WHAT 0, of the class 0 or 1), or #\: and each parameter's between #\/ (WHAT 2).
;; MAKE makes a new annotation of a number. A new vector, NIL where no entry answers.
(defun rontolisp::%java-jdk-annotations (line member what make)
  (declare (optimize (speed 0)))
  (let ((at
         (if (or (eql what 0) (eql what 2) (and (null member) (eql what 1)))
             (search (%string-concat (cond ((null member) ";_")
                                           ((stringp member)
                                            (%string-concat ";." member))
                                           (t (%string-concat ";"
                                               (princ-to-string member))))
                                     (if (eql what 2) ":" "=")) line)
             nil)))
    (if at
        (let ((start
               (+ (rontolisp::%java-jdk-stop line at (if (eql what 2) 58 61))
                  1)))
          (let ((stop (rontolisp::%java-jdk-stop line start 59)))
            (if (eql what 2)
                (let ((groups nil)
                      (slash (rontolisp::%java-jdk-stop line start 47)))
                  (while (< slash stop)
                    (setq groups
                          (cons (rontolisp::%java-jdk-annotation-vector line
                                                                        start
                                                                        slash
                                                                        make)
                                groups))
                    (setq start (+ slash 1))
                    (setq slash (rontolisp::%java-jdk-stop line start 47)))
                  (coerce (nreverse
                           (cons (rontolisp::%java-jdk-annotation-vector line
                                                                         start
                                                                         stop
                                                                         make)
                                 groups)) 'vector))
                (rontolisp::%java-jdk-annotation-vector line start stop make))))
        nil)))

;; The index of the first character of CODE in LINE from START, or its length.
(defun rontolisp::%java-jdk-stop (line start code)
  (declare (optimize (speed 0)))
  (declare (type (signed-byte 31) start code))
  (let ((at start) (end (length line)))
    (declare (type (signed-byte 31) at end))
    (while (and (< at end) (/= (char-code (char line at)) code))
      (setq at (+ at 1)))
    at))

;; A new vector of what MAKE makes of each number between #\, from START to STOP of LINE.
(defun rontolisp::%java-jdk-annotation-vector (line start stop make)
  (declare (optimize (speed 0)))
  (declare (type (signed-byte 31) start stop))
  (let ((made nil) (value 0) (at start))
    (declare (type (signed-byte 31) value at))
    (while (< at stop)
      (if (char= (char line at) #\,)
          (progn
            (setq made (cons (funcall make value) made))
            (setq value 0))
          (setq value (+ (* value 10) (- (char-code (char line at)) 48))))
      (setq at (+ at 1)))
    (if (< start stop) (setq made (cons (funcall make value) made)))
    (coerce (nreverse made) 'vector)))

;; The elements of a simple vector from the flat NAME MODIFIERS pairs of TEXT between
;; START and STOP, each name a string or #\- for none, added before MADE.
(defun rontolisp::%java-own-parameter-list (text start stop made)
  (declare (type (signed-byte 31) start stop))
  (let ((at start))
    (declare (type (signed-byte 31) at))
    (while (< at stop)
      (if (and (= (char-code (char text at)) 45)
               (or (= (+ at 1) stop) (= (char-code (char text (+ at 1))) 44)))
          (progn
            (setq made (cons nil made))
            (setq at (+ at 1)))
          (let ((start2 at))
            (while (and (< at stop) (/= (char-code (char text at)) 44))
              (setq at (+ at 1)))
            (setq made (cons (subseq text start2 at) made))))
      (setq at (+ at 1))
      (let ((value 0))
        (declare (type (signed-byte 31) value))
        (while (and (< at stop) (/= (char-code (char text at)) 44))
          (setq value (+ (* value 10) (- (char-code (char text at)) 48)))
          (setq at (+ at 1)))
        (setq made (cons value made)))
      (setq at (+ at 1))))
  made)

;; The kept parameters of MEMBER from a library class's parameters text
;; (JavaLowering.ownParametersLine): entries after #\;, a member's place then #\: and its
;; names (#\- none) and modifiers between #\,; a new vector, or NIL where none.
(defun rontolisp::%java-own-parameters (text member)
  (declare (type (signed-byte 31) member))
  (let ((at 0) (end (length text)) (key 0) (sign 1) (found nil) (made nil))
    (declare (type (signed-byte 31) at end key sign))
    (while (and (< at end) (not found))
      (setq sign 1)
      (if (= (char-code (char text at)) 45)
          (progn
            (setq sign -1)
            (setq at (+ at 1))))
      (setq key 0)
      (while (and (< at end) (/= (char-code (char text at)) 58)
                  (/= (char-code (char text at)) 59))
        (setq key (+ (* key 10) (- (char-code (char text at)) 48)))
        (setq at (+ at 1)))
      (if (and (< at end) (= (char-code (char text at)) 58)
               (= (* sign key) member))
          (progn
            (setq found t)
            (setq at (+ at 1))
            (let ((start at))
              (while (and (< at end) (/= (char-code (char text at)) 59))
                (setq at (+ at 1)))
              (setq made
                    (rontolisp::%java-own-parameter-list text start at made))))
          (progn
            (while (and (< at end) (/= (char-code (char text at)) 59))
              (setq at (+ at 1)))
            (setq at (+ at 1)))))
    (if found (coerce (nreverse made) 'vector) nil)))

;; A new array of LENGTH elements of the class CLASS, each its element type's default:
;; the vector of an element type that has one, recorded where it does not tell the class
;; (of long, of short, of references but Object).
(defun rontolisp::%java-array-new (class length)
  (declare (optimize (speed 0)))
  (let ((name (car (cdr class))))
    (let ((kind (if (= (length name) 2) (char name 1) #\L)))
      (let ((made
             (cond ((char= kind #\I)
                    (make-array length
                                :element-type '(unsigned-byte 32)
                                :initial-element 0))
                   ((char= kind #\B)
                    (make-array length
                                :element-type '(unsigned-byte 8)
                                :initial-element 0))
                   ((or (char= kind #\C) (char= kind #\S))
                    (make-array length
                                :element-type '(unsigned-byte 16)
                                :initial-element 0))
                   ((char= kind #\Z)
                    (make-array length :element-type 'bit :initial-element 0))
                   ((char= kind #\D)
                    (make-array length
                                :element-type 'double-float
                                :initial-element 0d0))
                   ((char= kind #\F)
                    (make-array length
                                :element-type 'single-float
                                :initial-element 0d0))
                   ((char= kind #\J) (make-array length :initial-element 0))
                   (t (make-array length :initial-element nil)))))
        (if (or (char= kind #\S) (char= kind #\J)
                (and (char= kind #\L) (not (equal name "[Ljava.lang.Object;"))))
            (rontolisp::%java-array-widened made (list class))
            made)))))

;; The class objects of array types made where the program runs, by name: the first made
;; of each, which MAKE makes where none is. Shared by the threads under the run time's
;; guard once one was started.
(defvar rontolisp::%java-array-types nil)

(defun rontolisp::%java-array-type (name make)
  (declare (optimize (speed 0)))
  (if rontolisp::%java-shared (rontolisp:mutex-acquire rontolisp::%java-guard))
  (if (null rontolisp::%java-array-types)
      (setq rontolisp::%java-array-types (make-hash-table :test 'equal)))
  (let ((known (gethash name rontolisp::%java-array-types)))
    (if (and (null known) make)
        (progn
          (setq known (funcall make))
          (setf (gethash name rontolisp::%java-array-types) known)))
    (if rontolisp::%java-shared
        (rontolisp:mutex-release rontolisp::%java-guard))
    known))

;; The simple name of the class of a box that is a cons.
(defun rontolisp::%java-box-name (x)
  (cond ((eq (cdr x) :long) "Long")
        ((eq (cdr x) :float) "Float")
        ((eq (cdr x) :byte) "Byte")
        (t "Short")))

(defun rontolisp::%java-long-p (x)
  (if (and (consp x) (eq (cdr x) :long)) t nil))

(defun rontolisp::%java-byte-p (x)
  (if (and (consp x) (eq (cdr x) :byte)) t nil))

(defun rontolisp::%java-short-p (x)
  (if (and (consp x) (eq (cdr x) :short)) t nil))

(defun rontolisp::%java-float-p (x)
  (if (and (consp x) (eq (cdr x) :float)) t nil))

;; --- the public methods of a class ---------------------------------------------------

;; A new vector of the public methods of a class (Class.getMethods()'s list), then
;; OUTSIDE: TEXT's runs "place from to", each the methods FROM to TO of the vector
;; LISTS holds at PLACE, in the text's order. Read from its end, so the vector is filled
;; from its last element. No variable is named as a function of the prelude is.
(defun rontolisp::%java-gathered (lists text outside)
  (declare (optimize (speed 0)))
  (let ((numbers nil) (number 0) (at 0) (end (length text)))
    (declare (type (signed-byte 31) number at end))
    (while (< at end)
      (let ((code (char-code (char text at))))
        (declare (type (signed-byte 31) code))
        (if (= code 32)
            (progn
              (setq numbers (cons number numbers))
              (setq number 0))
            (setq number (+ (* number 10) (- code 48)))))
      (setq at (+ at 1)))
    (setq numbers (cons number numbers))
    (let ((size 1) (runs numbers))
      (while runs
        (setq size (+ size (- (car runs) (car (cdr runs))) 1))
        (setq runs (cdr (cdr (cdr runs)))))
      (let ((made (make-array size :initial-element outside)) (at (- size 1)))
        (while numbers
          (let ((to (car numbers))
                (from (car (cdr numbers)))
                (held (aref lists (car (cdr (cdr numbers))))))
            (while (>= to from)
              (setq at (- at 1))
              (setf (aref made at) (aref held to))
              (setq to (- to 1))))
          (setq numbers (cdr (cdr (cdr numbers)))))
        made))))

;; The argument AT of the Object[] a reflective call gives, which no null is where an
;; argument is read: asserted of its vector, else wasm-GC reads it through a dispatch
;; over every kind of vector.
(defun rontolisp::%java-given (arguments at)
  (aref (the (simple-array t (*)) arguments) at))

;; --- Object.equals and hashCode ---------------------------------------------------

;; Long.hashCode as the API specifies it: (int) (value ^ (value >>> 32)).

(defun rontolisp::%java-string-equals (a b)
  (if (and (stringp b) (simple-string-p b)) (equal a b) nil))

;; Object.equals of a value no class of the program answers for: a string and a box
;; by value, anything else by identity.
(defun rontolisp::%java-equals (a b)
  (cond ((null a) (rontolisp::%java-npe))
        ((stringp a)
         (if (simple-string-p a) (rontolisp::%java-string-equals a b) (eq a b)))
        ((integerp a) (if (integerp b) (= a b) nil))
        ((consp a)
         (if (eq (cdr a) :float)
             (if (rontolisp::%java-float-p b)
                 (= (rontolisp::%java-float-bits (car a))
                    (rontolisp::%java-float-bits (car b)))
                 nil)
             (equal a b)))
        ((floatp a)
         (if (floatp b)
             (= (rontolisp::%java-double-bits a)
                (rontolisp::%java-double-bits b))
             nil))
        ((characterp a) (if (characterp b) (char= a b) nil))
        (t (eq a b))))

;; String.hashCode as the API specifies it, s[0]*31^(n-1) + .. + s[n-1] in int
;; arithmetic, over the UTF-16 form.
(defun rontolisp::%java-string-hash (s) (%string-hash s))

(defun rontolisp::%java-long-hash (x)
  (declare (type (signed-byte 64) x))
  ;; the low half of a shift that keeps the sign is that of one that does not, and what
  ;; is left of X without its low half divides by 2^32
  (%mask-signed-field 32
                      (logxor x (truncate (logand x -4294967296) 4294967296))))

(defun rontolisp::%java-hash-code (x)
  (cond ((null x) (rontolisp::%java-npe))
        ((stringp x)
         (if (simple-string-p x)
             (rontolisp::%java-string-hash x)
             (rontolisp::%java-identity-hash x)))
        ((integerp x) x)
        ((consp x)
         (cond ((eq (cdr x) :long) (rontolisp::%java-long-hash (car x)))
               ((eq (cdr x) :float) (rontolisp::%java-float-bits (car x)))
               (t (car x))))
        ((eq x t) 1231)
        ((eq x :false) 1237)
        ((characterp x) (char-code x))
        ((floatp x) (rontolisp::%java-double-hash x))
        (t (rontolisp::%java-identity-hash x))))

;; --- numbers ------------------------------------------------------------------------

(defun rontolisp::%java-boolean-p (x) (if (or (eq x t) (eq x :false)) t nil))

;; What reading a box that is null as its primitive raises.
(defun rontolisp::%java-null-unbox () (rontolisp::%java-npe))

(defun rontolisp::%java-unbox-boolean (x)
  (cond ((eq x t) t) ((eq x :false) nil) (t (rontolisp::%java-npe))))

;; (int) and (long) of a double: toward zero, and the nearest value of the type for
;; one outside it.
(defun rontolisp::%java-double-to-int (d)
  (cond ((>= d 2147483647d0) 2147483647)
        ((<= d -2147483648d0) -2147483648)
        ((= d d) (truncate d))
        (t 0)))

(defun rontolisp::%java-double-to-long (d)
  (cond ((>= d 9223372036854775807d0) 9223372036854775807)
        ((<= d -9223372036854775808d0) -9223372036854775808)
        ((= d d) (truncate d))
        (t 0)))

;; Double.compare as the API specifies it: a NaN is equal to itself and above every
;; other value, and 0.0 is above -0.0, which the reciprocals tell apart.
(defun rontolisp::%java-double-compare (a b)
  (cond ((< a b) -1)
        ((> a b) 1)
        ((= a b)
         (if (= a 0d0)
             (let ((x (/ 1d0 a)) (y (/ 1d0 b)))
               (cond ((< x y) -1) ((> x y) 1) (t 0)))
             0))
        ((= a a) -1)
        ((= b b) 1)
        (t 0)))

;; Integer.compare and Long.compare: -1, 0 or 1.
(defun rontolisp::%java-compare (a b) (cond ((< a b) -1) ((> a b) 1) (t 0)))

;; --- arrays, switch -----------------------------------------------------------------

(defun rontolisp::%java-null-switch () (rontolisp::%java-npe))

;; What no case takes though the switch covers its selector's type: a record whose
;; component is null where the cases name the component's subtypes (JLS 14.11.3).
(defun rontolisp::%java-no-match ()
  (rontolisp::%java-raise "java.lang.MatchException" nil))

;; --- String, StringBuilder ----------------------------------------------------------

;; The UTF-16 unit a string's element starts with: the element itself inside the BMP,
;; its high surrogate outside it.
(defun rontolisp::%java-leading-unit (code)
  (if (< code 65536) code (+ 55296 (ash (- code 65536) -10))))

;; String.compareTo as the API specifies it: the difference of the first two UTF-16
;; units that differ, else of the lengths.
(defun rontolisp::%java-string-compare (a b)
  (if (null b) (rontolisp::%java-npe))
  (let ((i 0) (n (min (length a) (length b))) (found nil))
    (declare (type (signed-byte 31) i n))
    (while (and (< i n) (null found))
      (let ((x (char-code (char a i))) (y (char-code (char b i))))
        (declare (type (signed-byte 31) x y))
        (if (= x y)
            (setq i (+ i 1))
            (let ((p (rontolisp::%java-leading-unit x))
                  (q (rontolisp::%java-leading-unit y)))
              (declare (type (signed-byte 31) p q))
              (setq found
               (if (= p q) (- (logand x 1023) (logand y 1023)) (- p q)))))))
    (if found found (- (length a) (length b)))))

(defun rontolisp::%java-sb-p (x)
  (if (and (stringp x) (not (simple-string-p x))) t nil))

(defun rontolisp::%java-substring (s start end)
  (let ((end (if end end (length s))))
    (if (or (< start 0) (> start end) (> end (length s)))
        (rontolisp::%java-raise "java.lang.StringIndexOutOfBoundsException"
         (rontolisp::%java-range-text start end (length s))))
    (%substring s start end)))

(defun rontolisp::%java-sb-append (builder text)
  (let ((i 0) (n (length text)))
    (declare (type (signed-byte 31) i n))
    (while (< i n)
      (vector-push-extend (char text i) builder)
      (setq i (+ i 1))))
  builder)

(defun rontolisp::%java-sb-append-char (builder code)
  (vector-push-extend (code-char code) builder)
  builder)

;; The text a builder holds: where a high surrogate is followed by a low one, the
;; character the two spell (%normalize-string joins them on every backend).
(defun rontolisp::%java-sb-string (builder)
  (%normalize-string (subseq builder 0 (length builder))))

(defun rontolisp::%java-sb-char (builder index)
  (rontolisp::%java-sb-index builder index)
  (char-code (aref builder index)))

;; StringBuilder.codePointAt and codePointBefore. A builder's element is a character, or
;; half of a surrogate pair appended alone: two halves standing side by side are the
;; character they spell.
(defun rontolisp::%java-sb-pair (builder index)
  (let ((high (char-code (aref builder index)))
        (low (char-code (aref builder (+ index 1)))))
    (if (and (>= high 55296) (< high 56320) (>= low 56320) (< low 57344))
        (+ 65536 (* (- high 55296) 1024) (- low 56320))
        nil)))

(defun rontolisp::%java-sb-code-point (builder index)
  (let ((code (rontolisp::%java-sb-char builder index)))
    (or (if (< (+ index 1) (length builder))
            (rontolisp::%java-sb-pair builder index)
            nil) code)))

(defun rontolisp::%java-sb-code-point-before (builder index)
  (let ((code (rontolisp::%java-sb-char builder (- index 1))))
    (or (if (> index 1) (rontolisp::%java-sb-pair builder (- index 2)) nil)
        code)))

;; --- numbers: bits, parsing, text ------------------------------------------------------

(defun rontolisp::%java-number-p (x)
  (if (or (integerp x) (floatp x) (consp x)) t nil))

(defun rontolisp::%java-number-int (x)
  (cond ((integerp x) x)
        ((consp x)
         (if (floatp (car x))
             (rontolisp::%java-double-to-int (car x))
             (- (logand (+ (car x) 2147483648) 4294967295) 2147483648)))
        (t (rontolisp::%java-double-to-int x))))

(defun rontolisp::%java-number-long (x)
  (cond ((integerp x) x)
        ((consp x)
         (if (floatp (car x))
             (rontolisp::%java-double-to-long (car x))
             (car x)))
        (t (rontolisp::%java-double-to-long x))))

(defun rontolisp::%java-number-double (x)
  (cond ((integerp x) (float x 1d0)) ((consp x) (float (car x) 1d0)) (t x)))

(defun rontolisp::%java-nan-p (d) (if (= d d) nil t))

(defun rontolisp::%java-infinite-p (d)
  (if (and (= d d)
           (or (> d 1.7976931348623157d308) (< d -1.7976931348623157d308)))
      t
      nil))

(defun rontolisp::%java-infinity (negative)
  (if negative (/ -1d0 0d0) (/ 1d0 0d0)))

(defun rontolisp::%java-nan ()
  (let ((infinity (/ 1d0 0d0))) (- infinity infinity)))

;; Double.doubleToLongBits as the API specifies it: the sign, the eleven bits of the
;; exponent and the fifty-two of the fraction; one NaN.
(defun rontolisp::%java-double-bits (d)
  (declare (optimize (speed 0)))
  (if (/= d d)
      9221120237041090560
      (%mask-signed-field 64 (%ieee754-double-bits d))))

;; Double.hashCode as the API specifies it: the bits folded as a long's are.
(defun rontolisp::%java-double-hash (d)
  (rontolisp::%java-long-hash (rontolisp::%java-double-bits d)))

;; Math.max and Math.min of two doubles: a NaN wins, and 0.0 is above -0.0.
(defun rontolisp::%java-double-max (a b)
  (cond ((/= a a) a)
        ((/= b b) b)
        ((> (rontolisp::%java-double-compare a b) 0) a)
        (t b)))

(defun rontolisp::%java-double-min (a b)
  (cond ((/= a a) a)
        ((/= b b) b)
        ((< (rontolisp::%java-double-compare a b) 0) a)
        (t b)))

;; The remainder of two doubles, as the language specifies %: the dividend's sign, a
;; NaN for a zero divisor or an infinite dividend. The host's rem is exact elsewhere.
(defun rontolisp::%java-double-rem (x y)
  (if (or (= y 0d0) (/= x x) (/= y y) (rontolisp::%java-infinite-p x))
      (rontolisp::%java-nan)
      (let ((r (rem x y))) (if (= r 0d0) (* 0d0 x) r))))

;; --- float ------------------------------------------------------------------------
;; A float is the double of its value: every binary32 is a binary64, and the lowering
;; rounds each operation's result to the float (%single-float).

;; A long as a float: the nearest, rounded once.
(defun rontolisp::%java-long-float (n)
  (cond ((< (abs n) 16777216) (float n 1d0))
        ((> n 0) (rontolisp::%java-nearest-binary n 1 24 -149 128))
        (t (- (rontolisp::%java-nearest-binary (- n) 1 24 -149 128)))))

;; Float.floatToIntBits as the API specifies it: the sign, the eight bits of the
;; exponent and the twenty-three of the fraction; one NaN.
(defun rontolisp::%java-float-bits (f)
  (if (/= f f) 2143289344 (%mask-signed-field 32 (%ieee754-single-bits f))))

;; --- Math over the bits of a double or a float ---------------------------------------
;; WIDE is t for a double and nil for a float, whose value is the double holding it.

(defun rontolisp::%java-binary-bits (x wide)
  (if wide (rontolisp::%java-double-bits x) (rontolisp::%java-float-bits x)))

(defun rontolisp::%java-binary-of-bits (bits wide)
  (if wide
      (rontolisp::%java-bits-double bits)
      (rontolisp::%java-bits-float bits)))

;; Math.ulp: the distance from a finite value to the next one away from zero, as the
;; API specifies it at the ends: of a NaN a NaN, of an infinity the positive one.
(defun rontolisp::%java-ulp (x wide)
  (cond ((/= x x) x)
        ((rontolisp::%java-infinite-p x) (rontolisp::%java-infinity nil))
        (t (let* ((fraction (if wide 52 23))
                  (biased
                   (logand
                    (ash (rontolisp::%java-binary-bits x wide) (- fraction))
                    (if wide 2047 255))))
             (rontolisp::%java-binary-of-bits (cond ((> biased fraction)
                                                     (ash (- biased fraction)
                                                          fraction))
                                                    ((= biased 0) 1)
                                                    (t (ash 1 (- biased 1))))
                                              wide)))))

;; Math.nextUp (UP t) and Math.nextDown: the neighbour toward an infinity.
(defun rontolisp::%java-next (x up wide)
  (cond ((/= x x) x)
        ((and (rontolisp::%java-infinite-p x) (eq up (> x 0d0))) x)
        ((= x 0d0)
         (rontolisp::%java-binary-of-bits
          (if up 1 (if wide -9223372036854775807 -2147483647)) wide))
        (t (rontolisp::%java-binary-of-bits (if (eq up (> x 0d0))
                                                (+ (rontolisp::%java-binary-bits
                                                    x wide) 1)
                                                (- (rontolisp::%java-binary-bits
                                                    x wide) 1)) wide))))

;; The value of the integer N times 2^POWER, rounded once to the format: a double
;; (WIDE) or a float.
(defun rontolisp::%java-scaled-binary (n power wide)
  (let ((magnitude
         (if (>= power 0)
             (rontolisp::%java-nearest-binary (ash (abs n) power) 1
                                              (if wide 53 24)
                                              (if wide -1074 -149)
                                              (if wide 1024 128))
             (rontolisp::%java-nearest-binary (abs n) (ash 1 (- power))
                                              (if wide 53 24)
                                              (if wide -1074 -149)
                                              (if wide 1024 128)))))
    (if (< n 0) (- magnitude) magnitude)))

;; Math.fma: a * b + c computed exactly and rounded once.
(defun rontolisp::%java-fma (a b c wide)
  (cond ((or (/= a a) (/= b b) (/= c c) (rontolisp::%java-infinite-p a)
             (rontolisp::%java-infinite-p b))
         (+ (* a b) c))
        ((rontolisp::%java-infinite-p c) c)
        (t (multiple-value-bind (ma ea sa) (integer-decode-float a)
             (multiple-value-bind (mb eb sb) (integer-decode-float b)
               (multiple-value-bind (mc ec sc) (integer-decode-float c)
                 (let* ((product (* sa ma sb mb))
                        (pe (+ ea eb))
                        (least (min pe ec))
                        (sum
                         (+ (ash product (- pe least))
                            (ash (* sc mc) (- ec least)))))
                   (cond
                    ((/= sum 0) (rontolisp::%java-scaled-binary sum least wide))
                    ;; an exact zero: -0.0 only from two zeros of that sign
                    ((and (= product 0) (= mc 0)) (+ (* a b) c))
                    (t 0d0)))))))))

;; Math.scalb: x * 2^n rounded once; a NaN, an infinity and a zero are themselves.
(defun rontolisp::%java-scalb (x n wide)
  (if (or (/= x x) (= x 0d0) (rontolisp::%java-infinite-p x))
      x
      (multiple-value-bind (m e s) (integer-decode-float x)
        ;; past these the result is an infinity or a zero whatever n is
        (let ((power (+ e (max -2200 (min 2200 n)))))
          (rontolisp::%java-scaled-binary (* s m) power wide)))))

;; Math.round: the nearest long, a tie toward positive infinity.
(defun rontolisp::%java-round (d)
  (cond ((/= d d) 0)
   ((>= d 9223372036854775807d0) 9223372036854775807)
   ((<= d -9223372036854775808d0) -9223372036854775808)
   (t (let ((below (floor d))) (if (>= (- d below) 0.5d0) (+ below 1) below)))))

;; A whole number of any size in base RADIX, a sign ahead of a negative one.
(defun rontolisp::%java-digits (n radix)
  (let ((digits "") (rest (abs n)) (more t))
    (while more
      (let ((digit (mod rest radix)))
        (declare (type (signed-byte 31) digit))
        (setq digits
              (%string-concat
               (rontolisp::%java-char-string (+ digit (if (< digit 10) 48 87)))
               digits)))
      (setq rest (floor rest radix))
      (setq more (> rest 0)))
    (if (< n 0) (%string-concat "-" digits) digits)))

;; Integer.toString(n, radix) and Long.toString(n, radix).
(defun rontolisp::%java-radix-string (n radix)
  (rontolisp::%java-digits n (if (and (>= radix 2) (<= radix 36)) radix 10)))

;; toUnsignedString: the two's complement of BITS bits, in base ten where RADIX is no
;; radix. toHexString, toOctalString and toBinaryString are %java-bit-digits.
(defun rontolisp::%java-unsigned-string (n radix bits)
  (rontolisp::%java-digits (logand n (- (ash 1 bits) 1))
                           (if (and (>= radix 2) (<= radix 36)) radix 10)))

;; --- Integer, Long: the bits ---------------------------------------------------------

;; The members of Integer and Long over the two's complement of BITS bits (32 or 64).

;; The number whose two's complement of BITS bits U is.
(defun rontolisp::%java-signed (u bits)
  (if (logbitp (- bits 1) u) (- u (ash 1 bits)) u))

(defun rontolisp::%java-highest-one-bit (n bits)
  (let ((u (logand n (- (ash 1 bits) 1))))
    (if (= u 0)
        0
        (rontolisp::%java-signed (ash 1 (- (integer-length u) 1)) bits))))

(defun rontolisp::%java-lowest-one-bit (n bits)
  (rontolisp::%java-signed (logand n (- n) (- (ash 1 bits) 1)) bits))

(defun rontolisp::%java-leading-zeros (n bits)
  (- bits (integer-length (logand n (- (ash 1 bits) 1)))))

(defun rontolisp::%java-trailing-zeros (n bits)
  (if (= n 0) bits (- (integer-length (logand n (- n))) 1)))

;; reverse (STEP 1) and reverseBytes (STEP 8): the groups of STEP bits in the other
;; order.
(defun rontolisp::%java-reverse-bits (n bits step)
  (let ((u (logand n (- (ash 1 bits) 1)))
        (group (- (ash 1 step) 1))
        (r 0)
        (i 0))
    (while (< i bits)
      (setq r (+ (ash r step) (logand u group)))
      (setq u (ash u (- step)))
      (setq i (+ i step)))
    (rontolisp::%java-signed r bits)))

;; rotateLeft; rotateRight is the distance negated.
(defun rontolisp::%java-rotate (n distance bits)
  (let ((mask (- (ash 1 bits) 1)) (d (mod distance bits)))
    (let ((u (logand n mask)))
      (rontolisp::%java-signed
       (logand (logior (ash u d) (ash u (- d bits))) mask) bits))))

(defun rontolisp::%java-unsigned-divide (a b bits)
  (let ((mask (- (ash 1 bits) 1)))
    (rontolisp::%java-signed (values (floor (logand a mask) (logand b mask)))
                             bits)))

(defun rontolisp::%java-unsigned-remainder (a b bits)
  (let ((mask (- (ash 1 bits) 1)))
    (rontolisp::%java-signed (mod (logand a mask) (logand b mask)) bits)))

;; Math.ceilMod: what is left of A over the quotient rounded up.
(defun rontolisp::%java-ceil-mod (a b) (- a (* b (values (ceiling a b)))))

;; Math.nextAfter: X itself turned to the float of DIRECTION where the two are equal,
;; else its neighbour on DIRECTION's side.
(defun rontolisp::%java-next-after (x direction wide)
  (cond ((or (/= x x) (/= direction direction)) (rontolisp::%java-nan))
        ((= x direction) (if wide direction (%single-float direction)))
        (t (rontolisp::%java-next x (> direction x) wide))))

;; Math.getExponent of a float: the eight bits of its exponent, unbiased.
(defun rontolisp::%java-float-exponent (f)
  (- (logand (ash (rontolisp::%java-float-bits f) -23) 255) 127))

(defun rontolisp::%java-parse-boolean (s)
  (if (and s (string-equal s "true")) t nil))

;; The value a text is as a double, or nil when it is none: an optional sign, then digits
;; with at most one point and an optional exponent e or E of ten, or 0x or 0X, hexadecimal
;; digits with at most one point and an exponent p or P of two, which it must have; an
;; optional d, D, f or F; or Infinity or NaN. Exact arithmetic over the digits, then the
;; nearest double; a value past either end of the format by far is infinite or zero
;; without it, measured from the first digit that is not 0.
(defun rontolisp::%java-read-double (text)
  (rontolisp::%java-read-number text 53 -1074 1024))

;; The same text as a float: the nearest binary32 to the digits, rounded once.
(defun rontolisp::%java-read-float (text)
  (rontolisp::%java-read-number text 24 -149 128))

(defun rontolisp::%java-read-number (text precision least most)
  (declare (optimize (speed 0)))
  (let ((s (rontolisp::%java-strip text t t)))
    (let ((n (length s))
          (i 0)
          (negative nil)
          (radix 10)
          (mantissa 0)
          (scale 0)
          (digits 0)
          (seen nil)
          (seen-point nil)
          (exponent 0)
          (bad nil))
      (declare (type (signed-byte 31) i n radix scale digits exponent))
      (if (and (< i n) (or (char= (char s i) #\-) (char= (char s i) #\+)))
          (progn
            (setq negative (char= (char s i) #\-))
            (setq i (+ i 1))))
      (cond ((equal (%substring s i n) "Infinity")
             (rontolisp::%java-infinity negative))
            ((equal (%substring s i n) "NaN") (rontolisp::%java-nan))
            (t
             (if (and (< (+ i 1) n) (char= (char s i) #\0)
                      (or (char= (char s (+ i 1)) #\x)
                          (char= (char s (+ i 1)) #\X)))
                 (progn
                   (setq radix 16)
                   (setq i (+ i 2))))
             (let ((going t))
               (while (and going (< i n))
                 (let ((d (rontolisp::%java-radix-digit (char s i) radix)))
                   (cond (d
                          (setq mantissa (+ (* mantissa radix) d))
                          (setq seen t)
                          ;; the digits that tell the size, from the first that is not 0
                          (if (> mantissa 0) (setq digits (+ digits 1)))
                          (if seen-point (setq scale (+ scale 1)))
                          (setq i (+ i 1)))
                         ((and (char= (char s i) #\.) (null seen-point))
                          (setq seen-point t)
                          (setq i (+ i 1)))
                         (t (setq going nil))))))
             (if (null seen) (setq bad t))
             (if (and (< i n)
                      (if (= radix 10)
                          (or (char= (char s i) #\e) (char= (char s i) #\E))
                          (or (char= (char s i) #\p) (char= (char s i) #\P))))
                 (let ((minus nil) (count 0))
                   (setq i (+ i 1))
                   (if (and (< i n)
                            (or (char= (char s i) #\-) (char= (char s i) #\+)))
                       (progn
                         (setq minus (char= (char s i) #\-))
                         (setq i (+ i 1))))
                   (while (and (< i n)
                               (rontolisp::%java-ascii-digit (char s i)))
                     (if (< exponent 100000)
                         (setq exponent
                               (+ (* exponent 10)
                                  (rontolisp::%java-ascii-digit (char s i)))))
                     (setq count (+ count 1))
                     (setq i (+ i 1)))
                   (if (= count 0) (setq bad t))
                   (if minus (setq exponent (- exponent))))
                 (if (= radix 16) (setq bad t)))
             (if (and (< i n)
                      (or (char= (char s i) #\d) (char= (char s i) #\D)
                          (char= (char s i) #\f) (char= (char s i) #\F)))
                 (setq i (+ i 1)))
             (if (or bad (< i n))
                 nil
                 ;; a hexadecimal digit after the point is four bits; the size is in
                 ;; digits of ten, or in bits
                 (let ((power (- exponent (if (= radix 10) scale (* 4 scale))))
                       (limit (if (= radix 10) 400 1200)))
                   (let ((size (+ power (if (= radix 10) digits (* 4 digits)))))
                     (let ((value
                            (cond ((= mantissa 0) 0d0)
                             ((> size limit) (rontolisp::%java-infinity nil))
                             ((< size (- limit)) 0d0)
                             (t (let ((scaled
                                       (if (= radix 10)
                                           (expt 10 (abs power))
                                           (ash 1 (abs power)))))
                                  (if (>= power 0)
                                      (rontolisp::%java-nearest-binary
                                       (* mantissa scaled) 1 precision least
                                       most)
                                      (rontolisp::%java-nearest-binary mantissa
                                       scaled precision least most)))))))
                       (if negative (- value) value))))))))))

;; A digit of radix 10 or 16 written in ASCII, as its value, or nil.
(defun rontolisp::%java-radix-digit (c radix)
  (let ((code (char-code c)))
    (cond ((and (>= code 48) (<= code 57)) (- code 48))
          ((< radix 16) nil)
          ((and (>= code 97) (<= code 102)) (- code 87))
          ((and (>= code 65) (<= code 70)) (- code 55))
          (t nil))))

;; The double nearest to a positive ratio of two integers, a tie to the even one.
(defun rontolisp::%java-nearest-double (numerator denominator)
  (rontolisp::%java-nearest-binary numerator denominator 53 -1074 1024))

;; The binary floating-point value of PRECISION bits nearest to a positive ratio of two
;; integers, a tie to the even one, as the double holding it: PRECISION bits of the
;; quotient and what is left of it. LEAST is the exponent of the last place of the
;; smallest subnormal, MOST the exponent past which the value is infinite.
(defun rontolisp::%java-nearest-binary
    (numerator denominator precision least most)
  (declare (optimize (speed 0)))
  (let ((shift
         (- (integer-length numerator) (integer-length denominator)
            (+ precision 1))))
    (let ((scaled
           (if (>= shift 0)
               (floor numerator (ash denominator shift))
               (floor (ash numerator (- shift)) denominator))))
      ;; SCALED has PRECISION + 1 or + 2 bits; the value is SCALED * 2^SHIFT and
      ;; something below
      (let ((exact
             (if (>= shift 0)
                 (= (* scaled (ash denominator shift)) numerator)
                 (= (* scaled denominator) (ash numerator (- shift))))))
        (let ((extra (- (integer-length scaled) precision)))
          ;; a subnormal keeps fewer bits: its last place is 2^LEAST
          (if (< (+ shift extra) least) (setq extra (- least shift)))
          (if (> extra 60)
              0d0
              (let ((kept (ash scaled (- extra)))
                    (rest (logand scaled (- (ash 1 extra) 1)))
                    (half (ash 1 (- extra 1))))
                (if (or (> rest half)
                        (and (= rest half) (or (null exact) (oddp kept))))
                    (setq kept (+ kept 1)))
                (if (> (+ (integer-length kept) shift extra) most)
                    (rontolisp::%java-infinity nil)
                    (scale-float (float kept 1d0) (+ shift extra))))))))))

;; --- characters ------------------------------------------------------------------------

;; Character.isWhitespace: the separators but the no-break spaces, and the controls
;; from tab to carriage return and from file to unit separator.
(defun rontolisp::%java-char-whitespace-p (code)
  (if (or (= code 32) (and (>= code 9) (<= code 13))
          (and (>= code 28) (<= code 31)) (= code 5760)
          (and (>= code 8192) (<= code 8202) (/= code 8199)) (= code 8232)
          (= code 8233) (= code 8287) (= code 12288))
      t
      nil))

(defun rontolisp::%java-char-space-char-p (code)
  (if (or (= code 32) (= code 160) (= code 5760)
          (and (>= code 8192) (<= code 8202)) (= code 8232) (= code 8233)
          (= code 8239) (= code 8287) (= code 12288))
      t
      nil))

(defun rontolisp::%java-char-upcase (code)
  (char-code (char-upcase (code-char code))))

(defun rontolisp::%java-char-downcase (code)
  (char-code (char-downcase (code-char code))))

;; Character.toTitleCase: the uppercase, but for the three digraphs, whose title case is
;; the form of a capital and a small letter, and Georgian's Mkhedruli, which has none.
(defun rontolisp::%java-char-titlecase (code)
  (cond ((and (>= code 452) (<= code 460))
         (cond ((<= code 454) 453) ((<= code 457) 456) (t 459)))
        ((and (>= code 497) (<= code 499)) 498)
        ((and (>= code 4304) (<= code 4351)) code)
        (t (rontolisp::%java-char-upcase code))))

;; Character.digit above ASCII: a fullwidth Latin letter as the ASCII one, a decimal
;; digit of Unicode (the general category Nd) as its distance from the zero of its set
;; of ten, the zeros in order as the characters of a string (data on every backend; a
;; quoted list would be conses, which --no-gc has none of). A running JDK's, as the
;; regular-expression engine's tables are (JavaLoweringTest#theLoweringTable pins them
;; to it). Third-party: Unicode Character Database data (Unicode-3.0), Copyright (c)
;; 1991-2026 Unicode, Inc. Notice: THIRD-PARTY-NOTICES.txt, "Unicode".
(defun rontolisp::%java-unicode-digit (code)
  (declare (type (signed-byte 32) code))
  (if (and (>= code 65313) (<= code 65370))
      (digit-char-p (code-char (- code 65248)) 36)
      (let ((zeros
             "٠۰߀०০੦૦୦௦౦೦൦෦๐໐༠၀႐០᠐᥆᧐᪀᪐᭐᮰᱀᱐꘠꣐꤀꧐꧰꩐꯰０𐒠𐴰𐵀𑁦𑃰𑄶𑇐𑋰𑑐𑓐𑙐𑛀𑛐𑛚𑜰𑣠𑥐𑯰𑱐𑵐𑶠𑽐𖄰𖩠𖫀𖭐𖵰𜳰𝟎𝟘𝟢𝟬𝟶𞅀𞋰𞓰𞗱𞥐🯰")
            (i 0)
            (found nil))
        (declare (type (signed-byte 31) i))
        (let ((n (length zeros)))
          (declare (type (signed-byte 31) n))
          (while (< i n)
            (let ((zero (char-code (char zeros i))))
              (declare (type (signed-byte 31) zero))
              (if (and (>= code zero) (< code (+ zero 10)))
                  (setq found (- code zero))))
            (setq i (+ i 1))))
        found)))

;; Character.digit: an ASCII digit or letter as Common Lisp reads it in base 36, which
;; every backend does alike, anything above as Unicode has it; -1 for what is no digit
;; under the radix, and for a radix outside 2 to 36.
(defun rontolisp::%java-digit (code radix)
  (let ((value
         (cond ((< code 0) nil)
               ((< code 128) (digit-char-p (code-char code) 36))
               (t (rontolisp::%java-unicode-digit code)))))
    (if (and value (>= radix 2) (<= radix 36) (< value radix)) value -1)))

;; An ASCII digit's value, or nil: what a number's text reads.
(defun rontolisp::%java-ascii-digit (c)
  (let ((code (char-code c)))
    (if (and (>= code 48) (<= code 57)) (- code 48) nil)))

(defun rontolisp::%java-numeric-value (code) (rontolisp::%java-digit code 36))

(defun rontolisp::%java-for-digit (digit radix)
  (if (and (>= radix 2) (<= radix 36) (>= digit 0) (< digit radix))
      (char-code (char-downcase (digit-char digit radix)))
      0))

;; A code point, or the exception of a number that is none.
(defun rontolisp::%java-code-point (code)
  (if (or (< code 0) (> code 1114111))
      (rontolisp::%java-raise "java.lang.IllegalArgumentException"
                              (%string-concat
                               "Not a valid Unicode code point: 0x"
                               (rontolisp::%java-bit-digits code 15 268435455
                                                            55))))
  code)

;; What the Unicode tables say of a code point: its general category in the low five
;; bits, the predicates of Character above them (regex.lisp, %regex-uni-combo). The
;; tables are the regular-expression engine's (regex-unicode.lisp, a running JDK's
;; answers), so the four backends answer alike where the host's own predicates do
;; not, and only a program calling one of these carries them. One of the first 256
;; code points is read once into a vector, from their own runs: decoding every run
;; cost a program's first call some 36 ms on the JVM, and a search of the runs is
;; some six times the host's test (.kb/java-frontend.md, "The library").
(defvar rontolisp::%java-char-low nil)

(defun rontolisp::%java-char-combo (code)
  (cond ((or (< code 0) (> code 1114111)) 0)
        ((< code 256)
         (let ((low
                (or rontolisp::%java-char-low
                    (setq rontolisp::%java-char-low
                          (make-array 256 :initial-element nil)))))
           (or (svref low code)
               (let ((combo
                      (rontolisp::%regex-uni-run-value
                       (rontolisp::%regex-uni-low) code)))
                 (%aset low code combo)
                 combo))))
        (t (rontolisp::%regex-uni-combo code))))

;; Character.getType: the general category as the number the API names it by.
(defun rontolisp::%java-char-type (code)
  (logand (rontolisp::%java-char-combo code) 31))

;; The predicates of Character the tables hold: MASK is the predicate's bit
;; (regex.lisp, %regex-uni-plain's `java` names).
(defun rontolisp::%java-char-is (code mask)
  (if (/= 0 (logand (ash (rontolisp::%java-char-combo code) -5) mask)) t nil))

;; Character.isISOControl: the two ranges of control codes.
(defun rontolisp::%java-char-iso-control-p (code)
  (if (or (and (>= code 0) (<= code 31)) (and (>= code 127) (<= code 159)))
      t
      nil))

;; Character.toChars: the UTF-16 units of a code point.
(defun rontolisp::%java-code-point-chars (code)
  (rontolisp::%java-to-chars
   (rontolisp::%java-char-string (rontolisp::%java-code-point code))))

;; --- String --------------------------------------------------------------------------

(defun rontolisp::%java-blank-p (s)
  (let ((i 0) (n (length s)) (blank t))
    (declare (type (signed-byte 31) i n))
    (while (and blank (< i n))
      (if (rontolisp::%java-char-whitespace-p (char-code (char s i)))
          (setq i (+ i 1))
          (setq blank nil)))
    blank))

(defun rontolisp::%java-string-equals-ignore-case (a b)
  (if (and b (string-equal a b)) t nil))

(defun rontolisp::%java-string-compare-ignore-case (a b)
  (if (null b) (rontolisp::%java-npe))
  (rontolisp::%java-string-compare
   (%string-downcase-piece (%string-upcase-piece a))
   (%string-downcase-piece (%string-upcase-piece b))))

;; String.contains and String.indexOf of a text. A null in the text's place is refused,
;; as a JDK refuses it: here, in the members below that say so, and where the other
;; members taking a text are called (JavaIntrinsics' asked).
(defun rontolisp::%java-contains (s text)
  (if (null text) (rontolisp::%java-npe))
  (if (search text s) t nil))

(defun rontolisp::%java-index-of-text (s text)
  (if (null text) (rontolisp::%java-npe))
  (or (search text s) -1))

(defun rontolisp::%java-index-of (s text from)
  (let ((start (cond ((< from 0) 0) ((> from (length s)) (length s)) (t from))))
    (let ((found (search text s :start2 start))) (if found found -1))))

;; String.indexOf(int, int): where the character CODE first is in S at FROM or after
;; it, -1 where it is nowhere -- a CODE no character has too. The backend's search of
;; the character's one-character string, which wasm decides for every two strings
;; between bounds inside the hay; the interpreter and the JVM decline some (a
;; character vector), which a position answers.
(defun rontolisp::%java-index-of-char (s code from)
  (declare (type (signed-byte 32) code from))
  (if (or (< code 0) (> code 1114111) (>= from (length s)))
      -1
      (or (%string-search (string (code-char code)) s 0 nil
                          (if (< from 0) 0 from) nil)
          #-rontolisp-wasm
          (position (code-char code) s :start (if (< from 0) 0 from)) -1)))

(defun rontolisp::%java-last-index-of (s text)
  (let ((found (search text s :from-end t))) (if found found -1)))

(defun rontolisp::%java-last-index-of-char (s code)
  (if (or (< code 0) (> code 1114111))
      -1
      (let ((found (position (code-char code) s :from-end t)))
        (if found found -1))))

;; lastIndexOf from an index: the last occurrence starting at FROM or before it.
(defun rontolisp::%java-last-index-of-from (s text from)
  (if (< from 0)
      -1
      (let ((found
             (search text s
                     :from-end t
                     :end2 (min (length s) (+ from (length text))))))
        (if found found -1))))

(defun rontolisp::%java-last-index-of-char-from (s code from)
  (declare (type (signed-byte 32) code from))
  (if (or (< from 0) (< code 0) (> code 1114111))
      -1
      (let ((found
             (position (code-char code) s
                       :from-end t
                       :end (min (length s) (+ from 1)))))
        (if found found -1))))

;; String.regionMatches: COUNT characters of S from OFFSET are those of OTHER from
;; FROM, whatever their case where IGNORE; a region outside either string matches
;; nothing.
(defun rontolisp::%java-region-matches (s ignore offset other from count)
  (declare (type (signed-byte 32) offset from count))
  (if (null other) (rontolisp::%java-npe))
  (cond ((or (< offset 0) (< from 0) (> offset (- (length s) count))
             (> from (- (length other) count)))
         nil)
        ((<= count 0) t)
        (t (let ((a (%substring s offset (+ offset count)))
                 (b (%substring other from (+ from count))))
             (if ignore
                 (rontolisp::%java-string-equals-ignore-case a b)
                 (if (equal a b) t nil))))))

;; String.getChars: the UTF-16 units of the characters from START to END into TARGET
;; from AT.
(defun rontolisp::%java-get-chars (s start end target at)
  (if (or (< start 0) (> start end) (> end (length s)))
      (rontolisp::%java-raise "java.lang.StringIndexOutOfBoundsException"
       (rontolisp::%java-range-text start end (length s))))
  (if (null target) (rontolisp::%java-npe))
  (let ((codes (rontolisp::%java-to-chars (%substring s start end))) (i 0))
    (if (or (< at 0) (> at (- (length target) (length codes))))
        (rontolisp::%java-raise "java.lang.StringIndexOutOfBoundsException"
         (rontolisp::%java-count-text at (length codes) (length target))))
    (while (< i (length codes))
      (%aset target (+ at i) (aref codes i))
      (setq i (+ i 1))))
  nil)

(defun rontolisp::%java-starts-with (s prefix offset)
  (declare (type (signed-byte 32) offset))
  (let ((n (length prefix)))
    (declare (type (signed-byte 31) n))
    (if (and (>= offset 0) (<= (+ offset n) (length s))
             (equal (%substring s offset (+ offset n)) prefix))
        t
        nil)))

(defun rontolisp::%java-ends-with (s suffix)
  (rontolisp::%java-starts-with s suffix (- (length s) (length suffix))))

;; String.startsWith of a prefix that can be null, from an offset: the prefix is asked
;; for only at an offset that is none below zero.
(defun rontolisp::%java-starts-with-asked (s prefix offset)
  (if (and (null prefix) (>= offset 0)) (rontolisp::%java-npe))
  (rontolisp::%java-starts-with s prefix offset))

;; String.trim: the characters up to the space are cut from both ends.
(defun rontolisp::%java-trim (s)
  (let ((start 0) (end (length s)))
    (declare (type (signed-byte 31) start end))
    (while (and (< start end) (<= (char-code (char s start)) 32))
      (setq start (+ start 1)))
    (while (and (< start end) (<= (char-code (char s (- end 1))) 32))
      (setq end (- end 1)))
    (if (and (= start 0) (= end (length s))) s (%substring s start end))))

(defun rontolisp::%java-strip (s leading trailing)
  (let ((start 0) (end (length s)))
    (declare (type (signed-byte 31) start end))
    (if leading
        (while (and (< start end)
                (rontolisp::%java-char-whitespace-p (char-code (char s start))))
          (setq start (+ start 1))))
    (if trailing
        (while (and (< start end)
                    (rontolisp::%java-char-whitespace-p
                     (char-code (char s (- end 1)))))
          (setq end (- end 1))))
    (if (and (= start 0) (= end (length s))) s (%substring s start end))))

(defun rontolisp::%java-repeat (s count)
  (declare (type (signed-byte 32) count))
  (if (< count 0)
      (rontolisp::%java-raise "java.lang.IllegalArgumentException"
       (%string-concat "count is negative: " (%decimal-piece count))))
  (let ((builder (rontolisp::%java-sb-new)) (i 0))
    (declare (type (signed-byte 32) i))
    (while (< i count)
      (rontolisp::%java-sb-append builder s)
      (setq i (+ i 1)))
    (rontolisp::%java-sb-string builder)))

(defun rontolisp::%java-replace-char (s from to)
  (if (position (code-char from) s)
      (%normalize-string (substitute (code-char to) (code-char from) s))
      s))

;; String.replace of a text by a text: every occurrence, left to right; an empty
;; target stands before each character and at the end.
(defun rontolisp::%java-replace-text (s target replacement)
  (if (or (null target) (null replacement)) (rontolisp::%java-npe))
  (let ((builder (rontolisp::%java-sb-new))
        (i 0)
        (n (length s))
        (m (length target)))
    (declare (type (signed-byte 31) i n m))
    (if (= m 0)
        (progn
          (while (< i n)
            (rontolisp::%java-sb-append builder replacement)
            (vector-push-extend (char s i) builder)
            (setq i (+ i 1)))
          (rontolisp::%java-sb-append builder replacement))
        (let ((found (search target s)))
          (while found
            (rontolisp::%java-sb-append builder (%substring s i found))
            (rontolisp::%java-sb-append builder replacement)
            (setq i (+ found m))
            (setq found (search target s :start2 i)))
          (rontolisp::%java-sb-append builder (%substring s i n))))
    (rontolisp::%java-sb-string builder)))

;; TEXT as an encoder of UTF-8 writes it: half a surrogate pair alone is a question
;; mark.
(defun rontolisp::%java-encodable (text)
  (let ((i 0) (n (length text)))
    (declare (type fixnum i n))
    (while (< i n)
      (let ((code (%string-code text i)))
        (declare (type (integer -1 1114111) code))
        (if (= (ash code -11) 27)
            (setq text
                  (%string-concat (%string-concat (%substring text 0 i) "?")
                                  (%substring text (+ i 1) n)))))
      (setq i (+ i 1)))
    text))

;; What a print of TEXT writes to the standard output, or to the standard error
;; (ASIDE), in a program whose texts can hold half a surrogate pair alone. The host's
;; encoder holds a high one ending a text for the next print to the stream and writes any
;; other half alone as a question mark; a .wasm has none. (A variable named error would
;; have the program hold the reports of a condition: 16 KB.)
#-rontolisp-wasm
(defun rontolisp::%java-written (text line aside)
  (if line
      (%string-concat text
                      "
")
      text))

#+rontolisp-wasm (defvar rontolisp::%java-held nil)

#+rontolisp-wasm (defvar rontolisp::%java-held-aside nil)

#+rontolisp-wasm
(defun rontolisp::%java-written (text line aside)
  (let* ((held (if aside rontolisp::%java-held-aside rontolisp::%java-held))
         (all
          (if line
              (%string-concat text
                              "
")
              text))
         (whole (if held (%string-concat held all) all))
         (last (- (length whole) 1))
         (half nil))
    (declare (type fixnum last))
    (if (>= last 0)
        (let ((code (%string-code whole last)))
          (declare (type (integer -1 1114111) code))
          (if (= (ash code -10) 54)
              (progn
                (setq half (%substring whole last (+ last 1)))
                (setq whole (%substring whole 0 last))))))
    (if aside
        (setq rontolisp::%java-held-aside half)
        (setq rontolisp::%java-held half))
    (rontolisp::%java-encodable whole)))

;; String.toCharArray: the UTF-16 form, a character outside the BMP its two
;; surrogates.
(defun rontolisp::%java-to-chars (s)
  (let ((count 0) (i 0) (n (length s)))
    (declare (type (signed-byte 31) count i n))
    (while (< i n)
      (setq count (+ count (if (< (char-code (char s i)) 65536) 1 2)))
      (setq i (+ i 1)))
    (let ((codes
           (make-array count
                       :element-type '(unsigned-byte 16)
                       :initial-element 0))
          (j 0))
      (declare (type (signed-byte 31) j))
      (setq i 0)
      (while (< i n)
        (let ((code (char-code (char s i))))
          (declare (type (signed-byte 31) code))
          (if (< code 65536)
              (progn
                (%aset codes j code)
                (setq j (+ j 1)))
              (let ((v (- code 65536)))
                (declare (type (signed-byte 31) v))
                (%aset codes j (+ 55296 (ash v -10)))
                (%aset codes (+ j 1) (+ 56320 (logand v 1023)))
                (setq j (+ j 2)))))
        (setq i (+ i 1)))
      codes)))

;; What an offset and a count outside an array of LENGTH are called.
(defun rontolisp::%java-count-text (offset count length)
  (%string-concat
   (%string-concat (%string-concat
                    (%string-concat "Range [" (%decimal-piece offset))
                    (%string-concat ", " (%decimal-piece offset)))
                   (%string-concat " + " (%decimal-piece count)))
   (%string-concat ") out of bounds for length " (%decimal-piece length))))

;; String.valueOf(char[]) and new String(char[], offset, count).
(defun rontolisp::%java-chars-string (codes offset count)
  (if (null codes) (rontolisp::%java-npe))
  (if (and count
           (or (< offset 0) (< count 0) (> offset (- (length codes) count))))
      (rontolisp::%java-raise "java.lang.StringIndexOutOfBoundsException"
       (rontolisp::%java-count-text offset count (length codes))))
  (let ((builder (rontolisp::%java-sb-new))
        (i offset)
        (end (if count (+ offset count) (length codes))))
    (declare (type (signed-byte 31) i end))
    ;; a surrogate pair is the one character it encodes, which the string made of the
    ;; units is (%normalize-string)
    (while (< i end)
      (vector-push-extend (code-char (aref codes i)) builder)
      (setq i (+ i 1)))
    (rontolisp::%java-sb-string builder)))

;; An array of the elements of a list.
(defun rontolisp::%java-list-array (items)
  (let ((result (make-array (length items) :initial-element nil)) (k 0))
    (declare (type (signed-byte 31) k))
    (dolist (item items result)
      (%aset result k item)
      (setq k (+ k 1)))))

;; String.split by a text with no operator (a constant, which the lowering reads): the
;; texts between its occurrences, at most LIMIT of them where LIMIT is above zero, the
;; empty ones at the end dropped where it is zero. A string it does not occur in is the
;; one piece.
(defun rontolisp::%java-split-text (s text limit)
  (let ((pieces nil) (count 0) (at 0) (i nil) (n (length s)) (k (length text)))
    (declare (type (signed-byte 31) count at n k))
    (while (and (or (<= limit 0) (< count (- limit 1)))
                (setq i (search text s :start2 at)))
      (setq pieces (cons (%substring s at i) pieces))
      (setq count (+ count 1))
      (setq at (+ i k)))
    (if (null pieces)
        (rontolisp::%java-list-array (list s))
        (progn
          (setq pieces (cons (%substring s at n) pieces))
          (if (= limit 0)
              (while (and pieces (= (length (car pieces)) 0))
                (setq pieces (cdr pieces))))
          (rontolisp::%java-list-array (reverse pieces))))))

;; java.util.regex over the engine every front end shares (regex.lisp). What the engine
;; refuses comes back as a value, (:refused text index), for the library's Java source
;; to throw as the exception it is; a grapheme boundary past the input is the run
;; time's own StringIndexOutOfBoundsException.
(defun rontolisp::%java-regex-compile (regex flags unicode category grapheme)
  (block refused
    (rontolisp::%regex-compile regex flags
                               :none (lambda (description index)
                                       (if (eq index :bounds)
                                           (rontolisp::%java-raise "java.lang.StringIndexOutOfBoundsException"
                                                                   description)
                                           (return-from refused
                                            (list :refused description index))))
                               unicode category grapheme)))

(defun rontolisp::%java-regex-refused-p (made)
  (if (and (consp made) (eq (car made) :refused)) t nil))

(defun rontolisp::%java-regex-refusal-text (refusal) (car (cdr refusal)))

(defun rontolisp::%java-regex-refusal-index (refusal) (car (cdr (cdr refusal))))

;; The index of a named group, -1 for a name the pattern has no group of.
(defun rontolisp::%java-regex-group-index (program name)
  (or (rontolisp::%regex-group-index program name) -1))

(defun rontolisp::%java-regex-split (program input limit)
  (rontolisp::%java-list-array (rontolisp::%regex-split program input limit)))

;; Matcher.replaceAll and replaceFirst: the text, or the refusal of a replacement that
;; names no group -- its index 1 for a group number past the groups, the oracle's
;; IndexOutOfBoundsException, 0 for its IllegalArgumentException.
(defun rontolisp::%java-regex-replace (program input replacement all)
  (block refused
    (rontolisp::%regex-replace program input replacement all
                               (lambda (kind message)
                                 (return-from refused
                                              (list :refused message
                                               (if (eq kind :bounds) 1 0)))))))

;; Matcher.appendReplacement: the replacement of the last match with its group
;; references filled in, or the refusal as %java-regex-replace answers it, with what
;; was written before the reference refused.
(defun rontolisp::%java-regex-expand (matcher replacement)
  (let ((out (make-string-output-stream)))
    (block refused
      (rontolisp::%regex-expand-replacement matcher replacement
                                            (lambda (kind message)
                                              (return-from refused
                                               (list :refused message
                                                     (if (eq kind :bounds) 1 0)
                                                     (%normalize-string
                                                      (get-output-stream-string
                                                       out))))) out)
      (%normalize-string (get-output-stream-string out)))))

(defun rontolisp::%java-regex-refusal-partial (refusal)
  (car (cdr (cdr (cdr refusal)))))

;; String.join over the elements of an array, each through TO-STRING.
(defun rontolisp::%java-join (delimiter items to-string)
  (if (null delimiter) (rontolisp::%java-npe))
  (let ((builder (rontolisp::%java-sb-new)) (i 0) (n (length items)))
    (while (< i n)
      (if (> i 0) (rontolisp::%java-sb-append builder delimiter))
      (rontolisp::%java-sb-append builder (funcall to-string (aref items i)))
      (setq i (+ i 1)))
    (rontolisp::%java-sb-string builder)))

;; String.intern: the one object a text is. The constants of a program that compares
;; strings by reference are made through it.
(defvar rontolisp::%java-interned nil)

(defun rontolisp::%java-intern (s)
  (if rontolisp::%java-shared
      (let ((interned (funcall rontolisp::%java-shared nil s))) interned)
      (rontolisp::%java-interned-of s)))

(defun rontolisp::%java-interned-of (s)
  (if (null rontolisp::%java-interned)
      (setq rontolisp::%java-interned (make-hash-table :test 'equal)))
  (let ((known (gethash s rontolisp::%java-interned)))
    (if known known (setf (gethash s rontolisp::%java-interned) s))))

;; new String(s): another object of the same text.
(defun rontolisp::%java-string-copy (s)
  (rontolisp::%java-sb-string
   (rontolisp::%java-sb-append (rontolisp::%java-sb-new) s)))

;; --- StringBuilder -------------------------------------------------------------------

(defun rontolisp::%java-sb-new ()
  (make-array 16 :element-type 'character :adjustable t :fill-pointer 0))

(defun rontolisp::%java-sb-check (builder start end)
  (if (or (< start 0) (> start end) (> end (length builder)))
      (rontolisp::%java-raise "java.lang.StringIndexOutOfBoundsException"
       (rontolisp::%java-range-text start end (length builder)))))

;; An index of a character of a StringBuilder.
(defun rontolisp::%java-sb-index (builder index)
  (if (or (< index 0) (>= index (length builder)))
      (rontolisp::%java-raise "java.lang.StringIndexOutOfBoundsException"
       (rontolisp::%java-index-text index (length builder)))))

(defun rontolisp::%java-sb-substring (builder start end)
  (let ((end (if end end (length builder))))
    (rontolisp::%java-sb-check builder start end)
    (%normalize-string (subseq builder start end))))

;; Makes room for COUNT characters at INDEX, moving what is after it.
(defun rontolisp::%java-sb-open (builder index count)
  (declare (type (signed-byte 31) index count))
  (let ((n (length builder)) (k 0))
    (declare (type (signed-byte 31) n k))
    (while (< k count)
      (vector-push-extend #\Space builder)
      (setq k (+ k 1)))
    (let ((i (- n 1)))
      (declare (type (signed-byte 31) i))
      (while (>= i index)
        (setf (aref builder (+ i count)) (aref builder i))
        (setq i (- i 1))))))

(defun rontolisp::%java-sb-insert (builder index text)
  (rontolisp::%java-sb-check builder index (length builder))
  (rontolisp::%java-sb-open builder index (length text))
  (let ((i 0) (n (length text)) (at index))
    (declare (type (signed-byte 31) i n at))
    (while (< i n)
      (setf (aref builder (+ at i)) (char text i))
      (setq i (+ i 1))))
  builder)

(defun rontolisp::%java-sb-delete (builder start end)
  (let ((end (if (> end (length builder)) (length builder) end)))
    (rontolisp::%java-sb-check builder start end)
    (let ((i end) (n (length builder)) (count (- end start)))
      (declare (type (signed-byte 31) i n count))
      (while (< i n)
        (setf (aref builder (- i count)) (aref builder i))
        (setq i (+ i 1)))
      (setf (fill-pointer builder) (- n count))))
  builder)

(defun rontolisp::%java-sb-delete-char (builder index)
  (rontolisp::%java-sb-index builder index)
  (rontolisp::%java-sb-delete builder index (+ index 1)))

(defun rontolisp::%java-sb-replace (builder start end text)
  (rontolisp::%java-sb-check builder start
                             (if (> end (length builder)) (length builder) end))
  (if (null text) (rontolisp::%java-npe))
  (rontolisp::%java-sb-delete builder start end)
  (rontolisp::%java-sb-insert builder start text))

(defun rontolisp::%java-sb-reverse (builder)
  (let ((i 0) (j (- (length builder) 1)))
    (while (< i j)
      (let ((c (aref builder i)))
        (setf (aref builder i) (aref builder j))
        (setf (aref builder j) c))
      (setq i (+ i 1))
      (setq j (- j 1))))
  builder)

(defun rontolisp::%java-sb-set-length (builder length)
  (declare (type (signed-byte 32) length))
  (if (< length 0)
      (rontolisp::%java-raise "java.lang.StringIndexOutOfBoundsException"
       (%string-concat "String index out of range: " (%decimal-piece length))))
  (while (< (length builder) length) (vector-push-extend (code-char 0) builder))
  (setf (fill-pointer builder) length)
  nil)

(defun rontolisp::%java-sb-set-char (builder index code)
  (rontolisp::%java-sb-index builder index)
  (setf (aref builder index) (code-char code))
  nil)

;; StringBuilder.repeat: TEXT appended COUNT times.
(defun rontolisp::%java-sb-repeat (builder text count)
  (if (< count 0)
      (rontolisp::%java-raise "java.lang.IllegalArgumentException"
       (%string-concat "count is negative: " (%decimal-piece count))))
  (let ((i 0))
    (while (< i count)
      (rontolisp::%java-sb-append builder text)
      (setq i (+ i 1))))
  builder)

;; StringBuilder.repeat of a code point: the count is looked at first.
(defun rontolisp::%java-sb-repeat-code (builder code count)
  (rontolisp::%java-sb-repeat builder
                              (if (< count 0)
                                  ""
                                  (rontolisp::%java-char-string
                                   (rontolisp::%java-code-point code))) count))

(defun rontolisp::%java-sb-index-of (builder text)
  (let ((found (search text builder))) (if found found -1)))

;; --- System, IO ------------------------------------------------------------------------

;; System.exit: the output written so far, then the host's exit with the low byte of
;; the status, as a POSIX host sees it.
(defun rontolisp::%java-exit (status)
  (finish-output)
  (finish-output *error-output*)
  (if rontolisp::%java-shared
      (funcall rontolisp::%java-shared :exit (logand status 255)))
  (%host-exit (logand status 255)))

;; System.identityHashCode: of a string and a box their hash code, as a number of their
;; own would be one more thing to keep beside them (%java-identity-number).
(defun rontolisp::%java-identity-hash-code (object)
  (if (null object) 0 (rontolisp::%java-hash-code object)))

;; System.arraycopy: the host's replace, which copies at the host's speed where an
;; element at a time is a generic read and a generic store each. Inside one array the
;; range is copied out first: replace says nothing of two ranges that overlap. FROM-KIND
;; and TO-KIND name the arrays' types as the language's message does ("int", "object
;; array"), from their static types; nil where those are no array types.
(defun rontolisp::%java-arraycopy
    (from from-start to to-start count from-kind to-kind)
  (declare (type (signed-byte 32) from-start to-start count))
  (if (or (null from) (null to)) (rontolisp::%java-npe))
  (let ((problem
         (cond ((< from-start 0)
                (rontolisp::%java-copy-text "source index " from-start from
                                            from-kind))
               ((< to-start 0)
                (rontolisp::%java-copy-text "destination index " to-start to
                                            to-kind))
               ((< count 0)
                (%string-concat
                 (%string-concat "arraycopy: length " (%decimal-piece count))
                 " is negative"))
               ((> (+ from-start count) (length from))
                (rontolisp::%java-copy-text "last source index "
                                            (+ from-start count) from
                                            from-kind))
               ((> (+ to-start count) (length to))
                (rontolisp::%java-copy-text "last destination index "
                                            (+ to-start count) to to-kind))
               (t nil))))
    (if problem
        (rontolisp::%java-raise "java.lang.ArrayIndexOutOfBoundsException"
                                problem)))
  (if (> count 0)
      (if (eq from to)
          (replace to (subseq from from-start (+ from-start count))
                   :start1 to-start)
          (replace to from
                   :start1 to-start
                   :start2 from-start
                   :end2 (+ from-start count))))
  nil)

(defun rontolisp::%java-copy-text (what index array kind)
  (%string-concat
   (%string-concat (%string-concat "arraycopy: " what) (%decimal-piece index))
   (%string-concat
    (%string-concat " out of bounds for " (if kind kind "object array"))
    (%string-concat (%string-concat "[" (%decimal-piece (length array))) "]"))))

;; IO.readln: a line of the standard input without its end, null at the end.
(defun rontolisp::%java-readln ()
  (let ((line (read-line *standard-input* nil nil)))
    (if line (%normalize-string line) nil)))

;; A character of the standard input as its code, -1 at the end: what System.in reads.
(defun rontolisp::%java-read-character ()
  (let ((c (read-char *standard-input* nil nil))) (if c (char-code c) -1)))

;; An octet of the standard input, -1 at the end: what System.in's byte reads take.
(defun rontolisp::%java-standard-input-octet ()
  (read-byte *standard-input* nil -1))

;; An octet, or BYTES[START..END), to the standard error or the standard output: what
;; System.err's and System.out's byte writes give.
(defun rontolisp::%java-standard-octet (error b)
  (write-byte (logand b 255) (if error *error-output* *standard-output*)))
(defun rontolisp::%java-standard-octets (error bytes start end)
  (declare (optimize (speed 0)))
  (write-sequence (the (simple-array (unsigned-byte 8) (*)) bytes)
                  (if error *error-output* *standard-output*)
                  :start start
                  :end end))

;; Whether the standard input has a character at hand with no wait.
#-rontolisp-wasm
(defun rontolisp::%java-input-ready () (if (listen *standard-input*) t nil))

;; A wasm host cannot say.
#+rontolisp-wasm (defun rontolisp::%java-input-ready () nil)

;; Whether a read of several bytes or characters goes on after the one of code LAST: as
;; long as the next is at hand. Where the host cannot say (wasm), to the line's end.
#-rontolisp-wasm
(defun rontolisp::%java-input-more (last) (if (listen *standard-input*) t nil))

#+rontolisp-wasm
(defun rontolisp::%java-input-more (last) (if (= last 10) nil t))

;; --- files -----------------------------------------------------------------------
;; The host's file system as the library's rontolisp.internal.Disk reaches it: a path
;; is a string, a relative one resolved by the host (a .wasm's, against its first
;; preopen), and a file opened a stream of octets. Nothing here signals: what fails
;; answers nil, and the library's Java says why.

;; What the host's stat (FOLLOW true) or lstat says of PATH, with no file opened: the
;; long[] of its kind (1 a regular file, 2 a directory, 3 a link -- where not
;; following --, 4 anything else), its size, the times it was last written, last read
;; and made, in nanoseconds since 1970, the time of making the time of last writing where
;; the host does not say (a WASI host), its permission bits, -1 where the host has
;; none (a WASI host), and its device and inode, both 0 where the host does not say; or
;; #(0 why), why 1 nothing is there, 2 the host refused, 3 too many links, 4 another
;; reason.
(defun rontolisp::%java-file-stat (path follow)
  (declare (optimize (speed 0)))
  (let ((stat (%file-stat path follow)))
    (if (consp stat)
        (let ((modified (third stat)) (rest (nthcdr 6 stat)))
          (vector (first stat) (second stat) modified (fourth stat)
                  (or (fifth stat) modified) (or (sixth stat) -1)
                  (or (first rest) 0) (or (second rest) 0)))
        (vector 0 stat))))

;; Whether the host keeps permission bits: a WASI host keeps none, and what is asked of
;; them answers there as a file system without them does.
#-rontolisp-wasm (defun rontolisp::%java-file-modes () t)

#+rontolisp-wasm (defun rontolisp::%java-file-modes () nil)

;; Whether the host lets the program read (WHAT 4), write (2) or execute (1) PATH.
#-rontolisp-wasm
(defun rontolisp::%java-file-access (path what)
  (if (%file-access path what) t nil))

#+rontolisp-wasm (defun rontolisp::%java-file-access (path what) nil)

;; The size of the partition holding PATH (WHICH 0), the bytes free in it (1) or those
;; the program may use (2); 0 where the host does not say.
#-rontolisp-wasm
(defun rontolisp::%java-file-space (path which) (%file-space path which))

#+rontolisp-wasm (defun rontolisp::%java-file-space (path which) 0)

;; Gives PATH the permission bits MODE: 0, or %java-file-stat's why not.
#-rontolisp-wasm
(defun rontolisp::%java-file-set-mode (path mode) (%file-set-mode path mode))

#+rontolisp-wasm (defun rontolisp::%java-file-set-mode (path mode) 4)

;; Makes a file (DIRP nil) or a directory at PATH with the permission bits MODE less the
;; umask: 0, or %java-file-stat's why not.
#-rontolisp-wasm
(defun rontolisp::%java-file-make (path mode dirp) (%file-make path mode dirp))

#+rontolisp-wasm (defun rontolisp::%java-file-make (path mode dirp) 4)

;; What the host's stat (FOLLOW true) or lstat says of PATH beyond %java-file-stat: the
;; long[] of its owner's and group's numbers, its inode, its device, the device it is,
;; its links, the time its status last changed (nanoseconds since 1970) and its whole
;; mode; or #(why), %java-file-stat's why.
#-rontolisp-wasm
(defun rontolisp::%java-file-unix (path follow)
  (let ((unix (%file-unix path follow nil)))
    (if (consp unix) (rontolisp::%java-list-array unix) (vector unix))))

#+rontolisp-wasm (defun rontolisp::%java-file-unix (path follow) (vector 4))

;; The String[] of the names of PATH's owner and group, nil where the host cannot say.
#-rontolisp-wasm
(defun rontolisp::%java-file-owners (path follow)
  (let ((unix (%file-unix path follow t)))
    (if (consp unix) (rontolisp::%java-list-array (nthcdr 8 unix)) nil)))

#+rontolisp-wasm (defun rontolisp::%java-file-owners (path follow) nil)

;; Gives PATH the owner UID and the group GID, -1 leaving one: 0, or %java-file-stat's
;; why not, 5 where the host does not allow it.
#-rontolisp-wasm
(defun rontolisp::%java-file-set-owner (path follow uid gid)
  (%file-set-owner path follow uid gid))

#+rontolisp-wasm (defun rontolisp::%java-file-set-owner (path follow uid gid) 4)

;; Gives PATH its times of last writing and last access, each a Long of nanoseconds since
;; 1970 -- the cons (value . :long) -- or nil to leave it: 0, or %java-file-stat's why not.
(defun rontolisp::%java-file-set-times (path follow modified accessed)
  (%file-set-times path follow (if accessed (car accessed) nil)
                   (if modified (car modified) nil)))

;; PATH opened for its octets in MODE (Disk's: 0 read, 1 write emptied or made, 2
;; append or made, 3 read and write over what is there, 4 write over what is there),
;; nil where the host refused.
(defun rontolisp::%java-file-open (path mode)
  (declare (optimize (speed 0)))
  (handler-case (let ((*default-pathname-defaults* #P""))
                  (cond ((= mode 0)
                         (open path
                               :direction :input
                               :element-type '(unsigned-byte 8)))
                        ((= mode 1)
                         (open path
                               :direction :output
                               :element-type '(unsigned-byte 8)
                               :if-exists :supersede
                               :if-does-not-exist :create))
                        ((= mode 2)
                         (open path
                               :direction :output
                               :element-type '(unsigned-byte 8)
                               :if-exists :append
                               :if-does-not-exist :create))
                        ((= mode 3)
                         (open path
                               :direction :io
                               :element-type '(unsigned-byte 8)
                               :if-exists :overwrite))
                        (t (open path
                                 :direction :output
                                 :element-type '(unsigned-byte 8)
                                 :if-exists :overwrite))))
    (error (c) nil)))

;; An octet of FILE, -1 at its end.
(defun rontolisp::%java-file-read-byte (file) (read-byte file nil -1))

;; How many octets of FILE went into BYTES from START, at most WANTED, -1 at its end.
(defun rontolisp::%java-file-read (file bytes start wanted)
  (declare (optimize (speed 0)))
  (let ((end
         (read-sequence (the (simple-array (unsigned-byte 8) (*)) bytes) file
                        :start start
                        :end (+ start wanted))))
    (if (= end start) -1 (- end start))))

;; Writes reach the file before they answer, as a JDK's unbuffered streams do.
(defun rontolisp::%java-file-write-byte (file b)
  (write-byte (logand b 255) file)
  (finish-output file)
  nil)

(defun rontolisp::%java-file-write (file bytes start wanted)
  (declare (optimize (speed 0)))
  (write-sequence (the (simple-array (unsigned-byte 8) (*)) bytes) file
                  :start start
                  :end (+ start wanted))
  (finish-output file)
  nil)

(defun rontolisp::%java-file-close (file)
  (close file)
  nil)

(defun rontolisp::%java-file-position (file) (file-position file))

(defun rontolisp::%java-file-seek (file offset)
  (file-position file offset)
  nil)

(defun rontolisp::%java-file-length (file) (or (file-length file) 0))

;; The names in the directory at PATH in the host's order, nil for anything else.
(defun rontolisp::%java-file-names (path)
  (declare (optimize (speed 0)))
  (let ((listing
         (%list-directory
          (if (char= (char path (- (length path) 1)) #\/)
              path
              (concatenate 'string path "/"))))
        (names nil))
    (if listing
        (progn
          (dolist (name (cdr listing))
            (let ((n (length name)))
              (setq names
                    (cons (if (and (> n 1) (char= (char name (- n 1)) #\/))
                              (%substring name 0 (- n 1))
                              name) names))))
          (rontolisp::%java-list-array (reverse names)))
        nil)))

;; Makes the directory at PATH and every one above it that is missing: whether it is
;; there now.
(defun rontolisp::%java-file-make-directories (path)
  (if (%make-directories (concatenate 'string path "/")) t nil))

;; Deletes the file or the empty directory at PATH.
(defun rontolisp::%java-file-delete (path) (if (%delete-file path) t nil))

(defun rontolisp::%java-file-rename (from to) (if (%rename-file from to) t nil))

;; The target the symbolic link at PATH holds, nil for anything else.
(defun rontolisp::%java-file-read-link (path) (%read-link path))

;; Makes a symbolic link at PATH holding TARGET: whether it was made.
(defun rontolisp::%java-file-link (target path)
  (if (%make-link target path) t nil))

;; Makes a hard link at PATH to what TARGET names: 0, or why not as WASI preview 1
;; numbers it.
(defun rontolisp::%java-file-hard-link (target path)
  (%make-hard-link target path))

;; The working directory, nil where the host names none.
(defun rontolisp::%java-file-working-directory ()
  (let ((cwd (%host-getcwd))) (if cwd (%normalize-string cwd) nil)))

;; The absolute PATH with its links followed and its . and .. taken out.
(defun rontolisp::%java-file-real (path) (%normalize-string (%real-path path)))

;; --- bytes and text ----------------------------------------------------------------

;; String.getBytes(): the UTF-8 of a string, a byte[].
(defun rontolisp::%java-utf8-bytes (s)
  (rontolisp:string-to-octets (or s (rontolisp::%java-npe))))

;; new String(byte[], offset, count) and new String(byte[]) (COUNT nil) in UTF-8. What
;; is no UTF-8 is U+FFFD, as many as a JDK 25 answers (measured, .kb/java-frontend.md):
;; a byte that starts nothing is one; a start whose next byte cannot follow it is one,
;; alone; a sequence a byte that cannot continue it or the end cuts short is one; the
;; three bytes of a surrogate are one.
(defun rontolisp::%java-utf8-string (bytes offset count)
  (if (null bytes) (rontolisp::%java-npe))
  (if (and count
           (or (< offset 0) (< count 0) (> offset (- (length bytes) count))))
      (rontolisp::%java-raise "java.lang.StringIndexOutOfBoundsException"
       (rontolisp::%java-count-text offset count (length bytes))))
  (let ((builder (rontolisp::%java-sb-new))
        (i offset)
        (end (if count (+ offset count) (length bytes))))
    (declare (type (signed-byte 31) i end))
    (while (< i end)
      (let ((b (aref bytes i)))
        (declare (type (signed-byte 31) b))
        (cond
         ((< b 128)
          (vector-push-extend (code-char b) builder)
          (setq i (+ i 1)))
         ((or (< b 194) (> b 244))
          (vector-push-extend (code-char 65533) builder)
          (setq i (+ i 1)))
         (t (let ((size (cond ((< b 224) 2) ((< b 240) 3) (t 4)))
                  (code (logand b (cond ((< b 224) 31) ((< b 240) 15) (t 7))))
                  ;; what the second byte may be depends on the first
                  (low (cond ((= b 224) 160) ((= b 240) 144) (t 128)))
                  (high (if (= b 244) 143 191))
                  (taken 1)
                  (cut nil))
              (declare (type (signed-byte 31) size code low high taken))
              (while (and (< taken size) (not cut))
                (if (>= (+ i taken) end)
                    (setq cut t)
                    (let ((c (aref bytes (+ i taken))))
                      (declare (type (signed-byte 31) c))
                      (if (and (>= c (if (= taken 1) low 128))
                               (<= c (if (= taken 1) high 191)))
                          (progn
                            (setq code (+ (ash code 6) (logand c 63)))
                            (setq taken (+ taken 1)))
                          (setq cut t)))))
              (vector-push-extend (code-char
                                   (if (or cut
                                           (and (>= code 55296) (< code 57344)))
                                       65533
                                       code)) builder)
              (setq i (+ i taken)))))))
    (rontolisp::%java-sb-string builder)))

;; Double.longBitsToDouble as the API specifies it: the sign, the eleven bits of the
;; exponent and the fifty-two of the fraction.
(defun rontolisp::%java-bits-double (bits)
  (rontolisp::%java-bits-binary (logand bits 18446744073709551615) 52 11 53
                                -1074 1024))

;; Float.intBitsToFloat: the sign, eight bits of exponent, twenty-three of fraction;
;; the float is the double of its value.
(defun rontolisp::%java-bits-float (bits)
  (rontolisp::%java-bits-binary (logand bits 4294967295) 23 8 24 -149 128))

;; The value of the unsigned BITS of a binary format: FRACTION bits under EXPONENT
;; bits under the sign. PRECISION, LEAST and MOST are the format's, as
;; %java-nearest-binary takes them.
(defun rontolisp::%java-bits-binary
    (bits fraction exponent precision least most)
  (declare (optimize (speed 0)))
  (let ((negative (logbitp (+ fraction exponent) bits))
        (scale (logand (ash bits (- fraction)) (- (ash 1 exponent) 1)))
        (digits (logand bits (- (ash 1 fraction) 1))))
    (cond ((= scale (- (ash 1 exponent) 1))
           (if (= digits 0)
               (rontolisp::%java-infinity negative)
               (rontolisp::%java-nan)))
          ((and (= scale 0) (= digits 0)) (if negative (- 0d0) 0d0))
          (t
           (let* ((mantissa (if (= scale 0) digits (+ digits (ash 1 fraction))))
                  (power (+ least (if (= scale 0) 0 (- scale 1))))
                  (value
                   (if (< power 0)
                       (rontolisp::%java-nearest-binary mantissa
                                                        (ash 1 (- power))
                                                        precision least most)
                       (rontolisp::%java-nearest-binary (ash mantissa power) 1
                                                        precision least most))))
             (if negative (- value) value))))))

;; --- java.security ---------------------------------------------------------------------

;; The digests are the library's Java source (rontolisp.internal.Md5 and its siblings).
;; A target with a kernel of its own answers a digest's blocks and a PBKDF2 derivation
;; there: the interpreter puts its kernels in these two functions' place once it has
;; loaded this file (eval/JavaDigestNative). Here each answers that there is none, and
;; the Java does the work.
(defun rontolisp::%java-digest-blocks (digest state data offset blocks)
  (declare (ignore digest state data offset blocks))
  nil)

(defun rontolisp::%java-digest-derive (digest password salt iterations length)
  (declare (ignore digest password salt iterations length))
  nil)

;; SecureRandom.nextBytes: the host's entropy (rontolisp:random-bytes' own primitive) into
;; every element of a byte array.
(defun rontolisp::%java-random-fill (bytes)
  (dotimes (i (length bytes)) (%aset bytes i (rontolisp::%random-byte)))
  nil)

;; --- Arrays ----------------------------------------------------------------------------

;; Arrays.sort of a range of numbers: the range is copied, sorted and written back.
(defun rontolisp::%java-sort-numbers (items from to)
  (let ((sorted (sort (subseq items from to) #'<)) (i from))
    (declare (type (signed-byte 31) i))
    (while (< i to)
      (%aset items i (aref sorted (- i from)))
      (setq i (+ i 1))))
  nil)

;; Arrays.sort of an int[], whose elements are held as their unsigned 32 bits.
(defun rontolisp::%java-sort-ints (items from to)
  (let ((sorted
         (sort (subseq items from to)
               (lambda (a b)
                 (< (- (logand (+ a 2147483648) 4294967295) 2147483648)
                    (- (logand (+ b 2147483648) 4294967295) 2147483648)))))
        (i from))
    (declare (type (signed-byte 31) i))
    (while (< i to)
      (%aset items i (aref sorted (- i from)))
      (setq i (+ i 1))))
  nil)

;; Arrays.sort of doubles orders them as Double.compare does.
(defun rontolisp::%java-sort-doubles (items from to)
  (let ((sorted
         (sort (subseq items from to)
               (lambda (a b) (< (rontolisp::%java-double-compare a b) 0))))
        (i from))
    (declare (type (signed-byte 31) i))
    (while (< i to)
      (%aset items i (aref sorted (- i from)))
      (setq i (+ i 1))))
  nil)

;; --- String.format ---------------------------------------------------------------------

;; TEXT at WIDTH characters: what it lacks stands behind it where LEFT, else ahead of
;; it, as ONE, a text of a character. What fills it doubles while it fits and starts
;; over, so that no width is long to fill, by lengths alone: a string of a character and
;; a count is an array's code, a kilobyte of wasm no other text of a small program holds.
(defun rontolisp::%java-pad (text width left one)
  (declare (type (signed-byte 32) width))
  (let ((fill one))
    (while (< (length text) width)
      (if (> (%mask-signed-field 32
                                 (+ (the (signed-byte 32) (length text))
                                    (the (signed-byte 32) (length fill))))
             width)
          (setq fill one))
      (setq text
            (if left (%string-concat text fill) (%string-concat fill text)))
      (setq fill (%string-concat fill fill)))
    text))

;; A text at the width a control was joined of: a negative one is a flag of its own, -.
(defun rontolisp::%java-pad-either (text width)
  (declare (type (signed-byte 32) width))
  (if (< width 0)
      (rontolisp::%java-pad text (%mask-signed-field 32 (- 0 width)) t " ")
      (rontolisp::%java-pad text width nil " ")))

;; The text of a number at WIDTH, zeros behind its sign; a NaN's and an infinity's behind
;; spaces.
(defun rontolisp::%java-zero-pad (text width)
  (declare (type (signed-byte 32) width))
  (let ((at (if (char< (char text 0) #\0) 1 0)))
    (declare (type (signed-byte 32) at))
    ;; a digit of base sixteen can be a letter too
    (if (or (char= (char text at) #\I) (char= (char text at) #\N))
        (rontolisp::%java-pad text width nil " ")
        (%string-concat (%substring text 0 at)
                        (rontolisp::%java-pad (%substring text at (length text))
                         (%mask-signed-field 32 (- width at)) nil "0")))))

;; The digits of the low bits of N in base sixteen, eight or two: LOW is the bits of one
;; digit, MASK those left of the number behind the last one, a digit past nine a letter
;; from LETTERS and ten on. The arithmetic is a long's and an int's: a shift of N by a
;; count, or a sum of no width, would hold that of whole numbers of any size.
(defun rontolisp::%java-bit-digits (n low mask letters)
  (declare (type (signed-byte 64) n mask) (type (integer 1 15) low)
           (type (signed-byte 32) letters))
  (let ((digits "") (more t))
    (while more
      (let ((digit (logand n low)))
        (declare (type (signed-byte 32) digit))
        (setq digits
              (%string-concat (rontolisp::%java-char-string
                               (if (< digit 10)
                                   (%mask-signed-field 32 (+ 48 digit))
                                   (%mask-signed-field 32 (+ letters digit))))
                              digits)))
      (setq n (logand (truncate (logand n (lognot low)) (+ low 1)) mask))
      (setq more (/= n 0)))
    digits))

;; The place behind the digits the text of a number starts with, behind its sign where
;; it has one: 1 where it is a NaN's or an infinity's.
(defun rontolisp::%java-whole-end (text)
  (let ((i 1))
    (declare (type (signed-byte 31) i))
    (while (and (< i (length text)) (char<= #\0 (char text i) #\9))
      (setq i (%mask-signed-field 32 (+ i 1))))
    i))

;; The text of a number with a comma between each three digits ahead of its point; a NaN's
;; or an infinity's as it is.
(defun rontolisp::%java-grouped-text (text)
  (let ((from (if (char= (char text 0) #\-) 1 0))
        (at (rontolisp::%java-whole-end text)))
    (declare (type (signed-byte 31) from at))
    (while (> (setq at (%mask-signed-field 32 (- at 3))) from)
      (setq text (rontolisp::%java-inserted text at ",")))
    text))

;; TEXT with PIECE ahead of the character at AT.
(defun rontolisp::%java-inserted (text at piece)
  (%string-concat (%string-concat (%substring text 0 at) piece)
                  (%substring text at (length text))))

;; The text of a number behind SIGN, a plus or a space, where it has no sign of its own;
;; a NaN's, which has none, as it is.
(defun rontolisp::%java-signed-text (text sign)
  (if (or (char= (char text 0) #\-) (char= (char text 0) #\N))
      text
      (%string-concat sign text)))

;; The text of a number, a negative one's in parentheses for its sign.
(defun rontolisp::%java-parenthesized (text)
  (if (char= (char text 0) #\-)
      (%string-concat (%string-concat "(" (%substring text 1 (length text)))
                      ")")
      text))

;; The text of a number that has no point with one behind its digits, ahead of an
;; exponent; a NaN's or an infinity's as it is.
(defun rontolisp::%java-pointed (text)
  (if (char> (char text (- (length text) 1)) #\9)
      text
      (rontolisp::%java-inserted text (rontolisp::%java-whole-end text) ".")))

;; The first PRECISION characters of TEXT, or all of it.
(defun rontolisp::%java-cut (text precision)
  (if (< precision (length text)) (%substring text 0 precision) text))

;; The index of the character C in TEXT at START or after it, nil where there is none:
;; a flag in a specifier's flags, the next specifier of a control. One function for all
;; of them: a position written at each is a scan of any sequence in line, 0.5 to 0.9 KB
;; of wasm a site.
(defun rontolisp::%java-find-char (c text start)
  (declare (type (signed-byte 31) start))
  (let ((i start) (n (length text)) (found nil))
    (declare (type (signed-byte 31) i n))
    (while (and (< i n) (null found))
      (if (char= (char text i) c) (setq found i))
      (setq i (%mask-signed-field 32 (+ i 1))))
    found))

;; What a conversion of the walk of a control writes of a number: its text under the
;; FLAGS, at WIDTH.
(defun rontolisp::%java-format-flagged (text flags width)
  (if (rontolisp::%java-find-char #\, flags 0)
      (setq text (rontolisp::%java-grouped-text text)))
  (if (rontolisp::%java-find-char #\+ flags 0)
      (setq text (rontolisp::%java-signed-text text "+")))
  (if (rontolisp::%java-find-char #\Space flags 0)
      (setq text (rontolisp::%java-signed-text text " ")))
  (if (rontolisp::%java-find-char #\( flags 0)
      (setq text (rontolisp::%java-parenthesized text)))
  (if (rontolisp::%java-find-char #\0 flags 0)
      (rontolisp::%java-zero-pad text width)
      (rontolisp::%java-pad text width (rontolisp::%java-find-char #\- flags 0)
                            " ")))

;; What %f, %e and %g of the walk write of the digits TEXT of a number that has PLACES of
;; them behind its point.
(defun rontolisp::%java-format-real (text conversion flags width places)
  (if (and (= places 0) (rontolisp::%java-find-char #\# flags 0))
      (setq text (rontolisp::%java-pointed text)))
  (rontolisp::%java-format-flagged (rontolisp::%java-cased text conversion)
                                   flags width))

;; What a conversion of the walk writes of a text: cut to PRECISION, nil for none, in
;; capitals under an uppercase CONVERSION, at WIDTH.
(defun rontolisp::%java-format-text (text conversion flags width precision)
  (if (>= precision 0) (setq text (rontolisp::%java-cut text precision)))
  (rontolisp::%java-pad (rontolisp::%java-cased text conversion) width
                        (rontolisp::%java-find-char #\- flags 0) " "))

(defun rontolisp::%java-cased (text conversion)
  (if (char< conversion #\a) (%string-upcase-piece text) text))

;; %f, %e, %E, %g and %G of a format: the text of ARGUMENT, or nil for any other
;; conversion. A format's TO-MORE, or a part of it, where a control of the program can
;; name one of them, so that a program formatting no double holds none of a double's
;; digits.
(defun rontolisp::%java-format-float
    (code suffix flags width precision argument out)
  (let ((conversion (code-char code)))
    (cond ((not (rontolisp::%java-find-char conversion "feEgG" 0)) nil)
          ((null argument)
           (rontolisp::%java-format-text "null" conversion flags width
                                         precision))
          (t
           (let ((d (rontolisp::%java-format-double conversion argument))
                 (places (if (< precision 0) 6 precision)))
             (let ((text
                    (cond ((char= conversion #\f) (%shortest-decimal d places))
                          ((or (char= conversion #\e) (char= conversion #\E))
                           (%shortest-scientific d places))
                          ;; a precision of 0 is one of 1
                          ((= places 0) (%shortest-general d 0))
                          (t (%shortest-general d (- places 1))))))
               (rontolisp::%java-format-real text conversion flags width
                                             places)))))))

;; %h and %H of a format: the text of ARGUMENT, HASH the function of its hash code, or nil
;; for any other conversion. A part of a format's TO-MORE.
(defun rontolisp::%java-format-hash
    (code suffix flags width precision argument hash)
  (let ((conversion (code-char code)))
    (if (rontolisp::%java-find-char conversion "hH" 0)
        (rontolisp::%java-format-text
         (if argument (rontolisp::%java-hex (funcall hash argument)) "null")
         conversion flags width precision)
        nil)))

;; What a conversion refuses of its FLAGS for its ARGUMENT: # of a %s whose argument is no
;; Formattable, which the library took, and a sign or a parenthesis of a %x or a %o over
;; a number of a fixed width. nil otherwise; a part of a format's TO-MORE.
(defun rontolisp::%java-format-flags
    (code suffix flags width precision argument out)
  (let ((conversion (char-downcase (code-char code))))
    (cond ((char= conversion #\s)
           (rontolisp::%java-format-mismatched conversion flags "#"))
          ((and (rontolisp::%java-find-char conversion "xo" 0)
                (or (integerp argument)
                    (and (consp argument) (integerp (car argument)))))
           (rontolisp::%java-format-mismatched conversion flags "+ ("))
          (t nil))))

;; %a, %e, %f, %g and %t of a format over an argument none of them takes, in a program
;; whose formats are given none they do: nil for a null and for any other conversion. The
;; last part of a format's TO-MORE.
(defun rontolisp::%java-format-none
    (code suffix flags width precision argument out)
  (cond ((null argument) nil)
        ((/= suffix 0)
         (rontolisp::%java-format-letter-refused suffix
          (rontolisp::%java-class-name-or argument)))
        ((rontolisp::%java-find-char (code-char code) "aAeEfgG" 0)
         (rontolisp::%java-format-mismatch (code-char code) argument))
        (t nil)))

;; The text of a value, a text or a box: of a double and a float too, or of the others.
(defun rontolisp::%java-number-string (x)
  (cond ((floatp x) (%double-text x))
        ((rontolisp::%java-float-p x) (%single-text (car x)))
        (t (rontolisp::%java-value-string x))))

(defun rontolisp::%java-value-string (x)
  (cond ((stringp x) x)
        ((integerp x) (%decimal-piece (the (signed-byte 64) x)))
        ((consp x) (%decimal-piece (the (signed-byte 64) (car x))))
        ((eq x t) "true")
        ((eq x :false) "false")
        (t (%normalize-string (%string x)))))

;; The hash code of a value that is no double and no float.
(defun rontolisp::%java-value-hash (x)
  (cond ((stringp x) (rontolisp::%java-string-hash x))
        ((integerp x) x)
        ((consp x)
         (if (eq (cdr x) :long) (rontolisp::%java-long-hash (car x)) (car x)))
        ((eq x t) 1231)
        ((eq x :false) 1237)
        (t (char-code x))))

;; One conversion of a format the run time writes itself over its argument: every one
;; but a double's (%java-format-float) and the library's.
(defun rontolisp::%java-format-one
    (conversion flags width precision argument to-string)
  (cond ((or (char= conversion #\s) (char= conversion #\S))
         (rontolisp::%java-format-text
          (if (null argument) "null" (funcall to-string argument)) conversion
          flags width precision))
        ((or (char= conversion #\b) (char= conversion #\B))
         (rontolisp::%java-format-text
          (if (or (null argument) (eq argument :false)) "false" "true")
          conversion flags width precision))
        ((null argument)
         (rontolisp::%java-format-text "null" conversion flags width precision))
        ((or (char= conversion #\c) (char= conversion #\C))
         (rontolisp::%java-format-text
          (rontolisp::%java-format-character argument) conversion flags width
          -1))
        (t
         ;; d, x, X, o
         (let ((n (rontolisp::%java-format-whole conversion argument)))
           (declare (type (signed-byte 64) n))
           (if (char= conversion #\d)
               (rontolisp::%java-format-flagged (%decimal-piece n) flags width)
               (rontolisp::%java-format-radix
                (rontolisp::%java-format-bits n argument conversion) conversion
                flags width))))))

;; %x, %X and %o of the DIGITS of a number.
(defun rontolisp::%java-format-radix (digits conversion flags width)
  (declare (type (signed-byte 32) width))
  (let ((octal (char= conversion #\o))
        (zeros (rontolisp::%java-find-char #\0 flags 0)))
    (if (rontolisp::%java-find-char #\# flags 0)
        (progn
          ;; the zeros of a width stand after the 0x
          (if (and zeros (not octal))
              (setq digits
                    (rontolisp::%java-pad digits
                                          (%mask-signed-field 32 (- width 2))
                                          nil "0")))
          (setq digits
                (%string-concat
                 (cond (octal "0") ((char= conversion #\X) "0X") (t "0x"))
                 digits))))
    (rontolisp::%java-pad digits width (rontolisp::%java-find-char #\- flags 0)
                          (if zeros "0" " "))))

;; What a conversion takes of an ARGUMENT, no null, whose class only the run time knows,
;; or its refusal of the class: the walk's, and a piece's of a constant control
;; (JavaFormatPieces).

;; The whole number of %d, %x or %o.
(defun rontolisp::%java-format-whole (conversion argument)
  (let ((n (if (consp argument) (car argument) argument)))
    (if (integerp n) n (rontolisp::%java-format-mismatch conversion argument))))

;; The double of %f, %e, %g or %a.
(defun rontolisp::%java-format-double (conversion argument)
  (let ((d (if (consp argument) (car argument) argument)))
    (if (floatp d) d (rontolisp::%java-format-mismatch conversion argument))))

;; The text of %c: of a character, or of the code point an int, a byte or a short is.
(defun rontolisp::%java-format-character (argument)
  (cond ((characterp argument) (%normalize-string (%string argument)))
        ((integerp argument) (rontolisp::%java-format-code-point argument))
        ((and (consp argument)
              (or (eq (cdr argument) :byte) (eq (cdr argument) :short)))
         (rontolisp::%java-format-code-point (car argument)))
        (t (rontolisp::%java-format-mismatch #\c argument))))

;; The digits of %x, %X or %o: of the bits the number N of the box ARGUMENT is held in, a
;; byte's and a short's as the int of them.
(defun rontolisp::%java-format-bits (n argument conversion)
  (declare (type (signed-byte 64) n))
  (let ((tag (if (consp argument) (cdr argument) nil))
        (octal (char= conversion #\o)))
    (rontolisp::%java-bit-digits (cond ((eq tag :byte) (logand n 255))
                                       ((eq tag :short) (logand n 65535))
                                       (t n)) (if octal 7 15)
                                 (if (eq tag :long)
                                     (if octal
                                         2305843009213693951
                                         1152921504606846975)
                                     (if octal 536870911 268435455))
                                 (if (char= conversion #\X) 55 87))))

;; What a %t of a constant control writes of a field its argument's class told
;; (JavaFormatTimes), as java.util.Conversions writes it for the walk.

;; The hour of a clock of twelve.
(defun rontolisp::%java-clock-hour (hour)
  (declare (type (signed-byte 32) hour))
  (let ((clock (rem hour 12)))
    (declare (type (signed-byte 32) clock))
    (if (= clock 0) 12 clock)))

;; The year of its era: 0 is 1 before the common one.
(defun rontolisp::%java-year-of-era (year)
  (declare (type (signed-byte 32) year))
  (if (> year 0) year (%mask-signed-field 32 (- 1 year))))

;; The year of an ISO date: four digits at least, a sign past them.
(defun rontolisp::%java-iso-year (year)
  (declare (type (signed-byte 32) year))
  (let ((digits
         (rontolisp::%java-pad (%decimal-piece
                                (if (< year 0)
                                    (%mask-signed-field 32 (- 0 year))
                                    year)) 4 nil "0")))
    (cond ((< year 0) (%string-concat "-" digits))
          ((> year 9999) (%string-concat "+" digits))
          (t digits))))

;; The hours and the minutes of an offset of SECONDS.
(defun rontolisp::%java-offset-text (seconds)
  (declare (type (signed-byte 32) seconds))
  (let ((minutes
         (truncate
          (if (< seconds 0) (%mask-signed-field 32 (- 0 seconds)) seconds) 60)))
    (declare (type (signed-byte 32) minutes))
    (%string-concat (if (< seconds 0) "-" "+")
                    (rontolisp::%java-pad (%decimal-piece
                                           (%mask-signed-field 32
                                                               (+ minutes
                                                                  (* 40
                                                                     (truncate
                                                                      minutes
                                                                      60))))) 4
                                          nil "0"))))

;; --- a format over a number written by its own digits ----------------------------------

;; DIGITS / 10^SCALE, not negative, with PRECISION places, rounded half up:
;; (whole . fraction).
(defun rontolisp::%java-rounded-digits (digits scale precision)
  (declare (optimize (speed 0)))
  (let ((shifted (- scale precision)))
    (let ((rounded
           (cond ((<= shifted 0) (* digits (expt 10 (- shifted))))
                 (t (floor (+ digits (floor (expt 10 shifted) 2))
                           (expt 10 shifted))))))
      (let ((all
             (rontolisp::%java-pad (%decimal-piece rounded) (+ precision 1) nil
                                   "0")))
        (cons (%substring all 0 (- (length all) precision))
              (%substring all (- (length all) precision) (length all)))))))

;; The text of the digits (whole . fraction) of a number that is NEGATIVE or not.
(defun rontolisp::%java-exact-text (negative parts)
  (%string-concat (if negative "-" "")
                  (if (> (length (cdr parts)) 0)
                      (%string-concat (%string-concat (car parts) ".")
                                      (cdr parts))
                      (car parts))))

;; %f of a number written by its own digits, EXACT #(digits scale), before its flags.
(defun rontolisp::%java-exact-fixed (exact places)
  (declare (optimize (speed 0)))
  (let ((digits (aref exact 0)))
    (rontolisp::%java-exact-text (< digits 0)
     (rontolisp::%java-rounded-digits (abs digits) (aref exact 1) places))))

;; %e of one: the exponent is the place of its first digit, of a zero the place its scale
;; gives it.
(defun rontolisp::%java-exact-scientific (exact places)
  (declare (optimize (speed 0)))
  (let ((size (abs (aref exact 0))) (scale (aref exact 1)))
    (let ((exponent (- (- (length (%decimal-piece size)) 1) scale)))
      (let ((parts
             (rontolisp::%java-rounded-digits size (+ scale exponent) places)))
        ;; rounding can carry into a second digit ahead of the point
        (if (> (length (car parts)) 1)
            (progn
              (setq exponent (+ exponent 1))
              (setq parts
                    (rontolisp::%java-rounded-digits size (+ scale exponent)
                                                     places))))
        (%string-concat
         (%string-concat
          (rontolisp::%java-exact-text (< (aref exact 0) 0) parts)
          (if (< exponent 0) "e-" "e+"))
         (rontolisp::%java-pad (%decimal-piece (abs exponent)) 2 nil "0"))))))

;; %g of one of PLACES digits and one more: %f's form where the number so rounded is
;; from 10^-4 up to 10^(PLACES + 1), %e's otherwise -- a zero's too, but that of the
;; scale 0.
(defun rontolisp::%java-exact-general (exact places)
  (let ((size (abs (aref exact 0))) (scale (aref exact 1)))
    (let ((exponent (- (- (length (%decimal-piece size)) 1) scale)))
      (if (> (length
              (car
               (rontolisp::%java-rounded-digits size (+ scale exponent)
                                                places))) 1)
          (setq exponent (+ exponent 1)))
      ;; a zero of no scale is the one zero %f's form writes
      (if (and (or (/= size 0) (= scale 0)) (>= exponent -4)
               (<= exponent places))
          (rontolisp::%java-exact-fixed exact (- places exponent))
          (rontolisp::%java-exact-scientific exact places)))))

;; A conversion of a format over a number written by its own digits, which only a program
;; that makes one holds (java.util.Conversions): CODE is the conversion's character
;; code, PRECISION -1 where none is given, EXACT #(digits scale) of a BigDecimal and
;; #(digits nil) of a BigInteger, FLAGS the flags as written. Answers the text, and nil
;; where the conversion reads no number (%s, %b, %h, %t); %g is
;; %java-format-exact-general's.
(defun rontolisp::%java-format-exact (code flags width precision exact)
  (declare (optimize (speed 0)))
  (let ((conversion (code-char code))
        (scale (aref exact 1))
        (places (if (< precision 0) 6 precision)))
    (cond ((rontolisp::%java-find-char conversion "dxXo" 0)
           (cond (scale (rontolisp::%java-format-refused conversion
                         "java.math.BigDecimal"))
                 ((char= conversion #\d)
                  (rontolisp::%java-format-flagged
                   (%decimal-piece (aref exact 0)) flags width))
                 (t (rontolisp::%java-exact-radix (aref exact 0) conversion
                                                  flags width))))
          ((rontolisp::%java-find-char conversion "feE" 0)
           (if (null scale)
               (rontolisp::%java-format-refused conversion
                                                "java.math.BigInteger")
               (rontolisp::%java-format-real (if (char= conversion #\f)
                                                 (rontolisp::%java-exact-fixed
                                                  exact places)
                                                 (rontolisp::%java-exact-scientific
                                                  exact places)) conversion
                                             flags width places)))
          ((rontolisp::%java-find-char conversion "cCaA" 0)
           (rontolisp::%java-format-refused conversion
            (if scale "java.math.BigDecimal" "java.math.BigInteger")))
          (t nil))))

;; %g and %G of a number written by its own digits, as %java-format-exact. A BigInteger
;; is refused.
(defun rontolisp::%java-format-exact-general (code flags width precision exact)
  (if (null (aref exact 1))
      (rontolisp::%java-format-refused (code-char code) "java.math.BigInteger"))
  (let ((places
         (cond ((< precision 0) 5) ((= precision 0) 0) (t (- precision 1)))))
    (rontolisp::%java-format-real (rontolisp::%java-exact-general exact places)
                                  (code-char code) flags width 1)))

;; %x and %o of a whole number of any size: its sign, then its digits, where an int
;; and a long are written as the bits they are held in. The zeros that fill a width
;; stand between the prefix and the digits.
(defun rontolisp::%java-exact-radix (n conversion flags width)
  (declare (optimize (speed 0)))
  (let ((digits
         (rontolisp::%java-digits (abs n) (if (char= conversion #\o) 8 16)))
        (prefix
         (cond ((not (rontolisp::%java-find-char #\# flags 0)) "")
               ((char= conversion #\o) "0")
               (t "0x")))
        (left (rontolisp::%java-find-char #\- flags 0)))
    (if (and (rontolisp::%java-find-char #\0 flags 0) (not left))
        (let ((missing
               (- width
                  (length
                   (rontolisp::%java-exact-signed (< n 0) flags
                    (%string-concat prefix digits))))))
          (setq digits
           (rontolisp::%java-pad digits (+ (length digits) missing) nil "0"))))
    (let ((text
           (rontolisp::%java-exact-signed (< n 0) flags
                                          (%string-concat prefix digits))))
      (rontolisp::%java-pad (rontolisp::%java-cased text conversion) width left
                            " "))))

;; The sign's text the FLAGS ask for, and the digits.
(defun rontolisp::%java-exact-signed (negative flags digits)
  (cond
   ((and negative (rontolisp::%java-find-char #\( flags 0))
    (%string-concat (%string-concat "(" digits) ")"))
   (negative (%string-concat "-" digits))
   ((rontolisp::%java-find-char #\+ flags 0) (%string-concat "+" digits))
   ((rontolisp::%java-find-char #\Space flags 0) (%string-concat " " digits))
   (t digits)))

;; The argument at PLACE of an array of them, nil of no array as a JDK takes it: past
;; its end the refusal of the SPECIFIER.
(defun rontolisp::%java-format-argument (arguments place specifier)
  (declare (type (signed-byte 32) place))
  (if arguments
      (if (< place (length (the (simple-array t (*)) arguments)))
          (aref (the (simple-array t (*)) arguments) place)
          (rontolisp::%java-raise "java.util.MissingFormatArgumentException"
                                  (%string-concat (%string-concat
                                                   "Format specifier '"
                                                   specifier) "'")))
      nil))

;; The class a conversion names for an argument it does not take.
(defun rontolisp::%java-format-mismatch (conversion argument)
  (rontolisp::%java-format-refused conversion
                                   (rontolisp::%java-class-name-or argument)))

(defun rontolisp::%java-format-refused (conversion class)
  (rontolisp::%java-format-letter-refused (logior (char-code conversion) 32)
                                          class))

;; What names the conversion is the letter of the code LETTER: of a date and time's the
;; letter after the t.
(defun rontolisp::%java-format-letter-refused (letter class)
  (rontolisp::%java-raise "java.util.IllegalFormatConversionException"
                          (%string-concat (%string-concat
                                           (rontolisp::%java-char-string letter)
                                           " != ") class)))

(defun rontolisp::%java-class-name-or (x)
  (declare (optimize (speed 0)))
  (cond ((stringp x) "java.lang.String")
        ((integerp x) "java.lang.Integer")
        ((consp x) (%string-concat "java.lang." (rontolisp::%java-box-name x)))
        ((floatp x) "java.lang.Double")
        ((or (eq x t) (eq x :false)) "java.lang.Boolean")
        ((characterp x) "java.lang.Character")
        (t "an object")))

;; %c of an int, a byte or a short: the character of the code point, a number that is
;; none refused as a JDK refuses it.
(defun rontolisp::%java-format-code-point (code)
  (if (or (< code 0) (> code 1114111))
      (rontolisp::%java-raise "java.util.IllegalFormatCodePointException"
       (%string-concat "Code point = 0x" (rontolisp::%java-hex code)))
      (rontolisp::%java-char-string code)))

;; The walk of a control: the text, each %[index$][flags][width][.precision]conversion
;; -- a date and time one a t or T and its letter -- replaced by its argument's text, or
;; where SINK is a function each text given to it with OUT, a run of the control as a
;; range of it, a converted argument as a text of its own. TO-STRING is the program's
;; function for %s; TO-MORE, nil in a program needing none, answers the conversions the
;; run time leaves to the library (java.util.Conversions). The flag < takes the argument
;; the specifier before it took, whatever index is written beside it; the specifiers with
;; no index count on apart. A null array of arguments is a null for each specifier, and
;; where not GIVEN no format of the program has an argument.
;;
;; Where CHECKED, a control can be one no call wrote, or one a call wrote is refused
;; (JavaLowering.checksFormats): it is read whole before anything is written, after the
;; arguments are evaluated, as a JDK reads it, for what a format refuses of its control,
;; in a JDK's classes, words and order, which JavaFormatControls makes of a constant
;; control: the character after a % that is no specifier; an index of 0 or past an int, a
;; flag written twice, a width or a precision past an int; then what the conversion
;; refuses (%java-format-steps). What is refused where an argument is read is not.
(defun rontolisp::%java-format-walk
    (out sink control arguments to-string to-more checked given)
  (let ((at
         (if control
             (rontolisp::%java-find-char #\% control 0)
             (rontolisp::%java-npe)))
        ;; what ends it is no part of a specifier
        (ended (%string-concat control "'"))
        (writing nil)
        (text "")
        (start 0)
        (next 0)
        (place -1))
    (declare (type (signed-byte 32) start next place))
    (while (or at (and checked (not writing)))
      (if (and checked (null at))
          (progn
            (setq writing t)
            (setq at (rontolisp::%java-find-char #\% control 0)))
          ;; an index not written is -1, 0 beside a <; a width 0, a precision -1; one
          ;; past an int is -2
          (let ((j (%mask-signed-field 32 (+ (the (signed-byte 32) at) 1)))
                (k 0)
                (from 0)
                (index -1)
                (width 0)
                (precision -1)
                (suffix nil)
                (flags ""))
            (declare (type (signed-byte 32) j k from index width precision))
            (if (and checked (>= j (length control)))
                (rontolisp::%java-format-unknown "%"))
            (setq k (rontolisp::%java-format-digits ended j))
            (if (and (> k j) (char= (char ended k) #\$))
                (progn
                  (setq index (rontolisp::%java-format-number ended j k))
                  (setq j (%mask-signed-field 32 (+ k 1)))))
            (setq from j)
            (while (rontolisp::%java-find-char (char ended j) "-#+ 0,(<" 0)
              (setq j (%mask-signed-field 32 (+ j 1))))
            (setq flags (%substring ended from j))
            (setq k (rontolisp::%java-format-digits ended j))
            (setq width (rontolisp::%java-format-number ended j k))
            (setq j k)
            (if (and (char= (char ended j) #\.)
                     (or (not checked)
                         (char<= #\0
                                 (char ended (%mask-signed-field 32 (+ j 1)))
                                 #\9)))
                (progn
                  (setq j (%mask-signed-field 32 (+ j 1)))
                  (setq k (rontolisp::%java-format-digits ended j))
                  (setq precision (rontolisp::%java-format-number ended j k))
                  (setq j k)))
            (if (and (or (char= (char ended j) #\t) (char= (char ended j) #\T))
                     (or (not checked)
                         (rontolisp::%java-format-letter
                          (char ended (%mask-signed-field 32 (+ j 1))))))
                (progn
                  (setq j (%mask-signed-field 32 (+ j 1)))
                  (setq suffix (char ended j))))
            (if (and checked (not writing))
                (progn
                  (if (not (rontolisp::%java-format-letter (char ended j)))
                      (rontolisp::%java-format-unknown
                       (rontolisp::%java-char-string
                        (char-code
                         (char ended
                               (%mask-signed-field 32
                                (+ (the (signed-byte 32) at) 1)))))))
                  (if (= index -2)
                      (rontolisp::%java-raise
                       "java.util.IllegalFormatArgumentIndexException"
                       "Format argument index: (not representable as int)"))
                  (if (= index 0)
                      (rontolisp::%java-raise
                       "java.util.IllegalFormatArgumentIndexException"
                       "Illegal format argument index = 0"))
                  (setq k (rontolisp::%java-format-twice flags))
                  (if (>= k 0)
                      (rontolisp::%java-raise
                       "java.util.DuplicateFormatFlagsException"
                       (%string-concat (%string-concat "Flags = '"
                                        (%substring flags k (+ k 1))) "'")))
                  (if (= width -2)
                      (rontolisp::%java-raise
                       "java.util.IllegalFormatWidthException" "-2147483648"))
                  (if (= precision -2)
                      (rontolisp::%java-raise
                       "java.util.IllegalFormatPrecisionException"
                       "-2147483648"))))
            (if (rontolisp::%java-find-char #\< flags 0) (setq index 0))
            (let ((conversion
                   (char ended (if suffix (%mask-signed-field 32 (- j 1)) j))))
              (setq j (%mask-signed-field 32 (+ j 1)))
              (if (or (not checked) writing)
                  (let ((piece nil))
                    (if sink
                        (if (> (the (signed-byte 32) at) start)
                            (funcall sink out control start at))
                        (setq text
                         (%string-concat text (%substring control start at))))
                    (setq start j)
                    (cond ((char= conversion #\n)
                           (setq piece (rontolisp::%java-char-string 10)))
                          ((char= conversion #\%)
                           (setq piece
                                 (rontolisp::%java-pad "%" width
                                  (rontolisp::%java-find-char #\- flags 0)
                                  " ")))
                          (t
                           (if (/= index 0)
                               (if (> index 0)
                                   (setq place
                                         (%mask-signed-field 32 (- index 1)))
                                   (progn
                                     (setq place next)
                                     (setq next
                                      (%mask-signed-field 32 (+ next 1))))))
                           (if (and given (>= place 0)
                                    (or (null arguments)
                                        (< place (length arguments))))
                               (let ((argument
                                      (if arguments
                                          (aref arguments place)
                                          nil)))
                                 (setq piece
                                       (or (if to-more
                                               (funcall to-more
                                                (char-code conversion)
                                                (if suffix (char-code suffix) 0)
                                                flags width precision argument
                                                out)
                                               nil)
                                           (rontolisp::%java-format-one
                                            conversion flags width precision
                                            argument to-string))))
                               (rontolisp::%java-raise
                                "java.util.MissingFormatArgumentException"
                                ;; as a JDK spells it, or as it is written
                                (%string-concat
                                 (if checked
                                     (%string-concat "Format specifier '"
                                      (rontolisp::%java-format-spelled
                                       (rontolisp::%java-format-among flags
                                        "-#+ 0,(<") index width precision
                                       conversion suffix))
                                     (%string-concat "Format specifier '%"
                                                     (%substring control
                                                      (if (= index 0)
                                                          from
                                                          (%mask-signed-field 32
                                                           (+ (the
                                                               (signed-byte 32)
                                                               at) 1))) j)))
                                 "'")))))
                    (if sink
                        (funcall sink out piece 0 -1)
                        (setq text (%string-concat text piece))))
                  (rontolisp::%java-format-steps
                   (rontolisp::%java-format-among flags "-#+ 0,(<") index width
                   precision conversion suffix))
              (setq at (rontolisp::%java-find-char #\% control j))))))
    (if sink
        (if (< start (length control))
            (funcall sink out control start (length control)))
        (%string-concat text (%substring control start (length control))))))

;; String.format where the lowering read every control of the program and found no
;; refusal in one, and -checked where it did not.
(defun rontolisp::%java-format (control arguments to-string to-more)
  (rontolisp::%java-format-walk nil nil control arguments to-string to-more nil
                                t))

(defun rontolisp::%java-format-checked (control arguments to-string to-more)
  (rontolisp::%java-format-walk nil nil control arguments to-string to-more t
                                t))

;; String.format in a program holding a Formatter's or an argument that writes itself
;; into one, whose Formatter is of the text so far: a builder.
(defun rontolisp::%java-format-built (control arguments to-string to-more)
  (let ((builder (rontolisp::%java-sb-new)))
    (rontolisp::%java-format-walk builder #'rontolisp::%java-format-put control
                                  arguments to-string to-more nil t)
    (rontolisp::%java-sb-string builder)))

(defun rontolisp::%java-format-built-checked
    (control arguments to-string to-more)
  (let ((builder (rontolisp::%java-sb-new)))
    (rontolisp::%java-format-walk builder #'rontolisp::%java-format-put control
                                  arguments to-string to-more t t)
    (rontolisp::%java-sb-string builder)))

;; Appends TEXT from START to END, or all of it where END is -1, to the builder OUT.
(defun rontolisp::%java-format-put (out text start end)
  (let ((i start) (n (if (< end 0) (length text) end)))
    (while (< i n)
      (vector-push-extend (char text i) out)
      (setq i (+ i 1)))))

;; String.format in a program none of whose formats is given an argument: the text of
;; CONTROL, checked, and of its %n and %%. Any other specifier misses its argument, the
;; first of them once the whole control is refused nothing.
(defun rontolisp::%java-format-bare (control)
  (rontolisp::%java-format-walk nil nil control nil nil nil t nil))

;; The place of the first flag of FLAGS written before it, -1 where none is.
(defun rontolisp::%java-format-twice (flags)
  (let ((k 0) (n (length flags)) (twice -1))
    (declare (type (signed-byte 32) k n twice))
    (while (and (< k n) (< twice 0))
      (if (< (rontolisp::%java-find-char (char flags k) flags 0) k)
          (setq twice k))
      (setq k (%mask-signed-field 32 (+ k 1))))
    twice))

;; What a conversion refuses of its flags, width and precision, in the order a JDK makes
;; the refusals: what is refused is the Formatter documentation's -- a flag outside the
;; conversion's row of its table of flags, a precision where none applies (a character,
;; an integer, %%, %n, a date), a width on %n, - or 0 with no width, + with a space and
;; - with 0 --, the order a JDK's answers. FLAGS are in a JDK's order, < among them.
(defun rontolisp::%java-format-steps
    (flags index width precision conversion suffix)
  (declare (type (signed-byte 32) index width precision))
  (let ((own (rontolisp::%java-format-among flags "-#+ 0,("))
        (code (char-code conversion)))
    (declare (type (signed-byte 32) code))
    (if (and (>= code 65) (<= code 90))
        (setq code (%mask-signed-field 32 (+ code 32))))
    (cond (suffix
           (rontolisp::%java-format-no-precision precision)
           (if (not
                (rontolisp::%java-find-char suffix
                                            "HIklMSLNpzZsQBbhAaCYyjmdeRTrDFc"
                                            0))
               (rontolisp::%java-format-unknown
                (%normalize-string (%string-concat "t" (%string suffix)))))
           (rontolisp::%java-format-mismatched suffix own "#+ 0,(")
           (rontolisp::%java-format-no-width flags own "-" index width precision
                                             conversion suffix))
          ((not
            (rontolisp::%java-find-char conversion "bBhHsScCdoxXeEfgGaA%n" 0))
           (rontolisp::%java-format-unknown
            (%normalize-string (%string conversion))))
          ((or (= code 98) (= code 104))
           ;; b, h
           (rontolisp::%java-format-mismatched (code-char code) own "#")
           (rontolisp::%java-format-no-width flags own "-" index width precision
                                             conversion suffix)
           (rontolisp::%java-format-mismatched (code-char code) own "+ 0,("))
          ((= code 115)
           ;; s
           (rontolisp::%java-format-no-width flags own "-" index width precision
                                             conversion suffix)
           (rontolisp::%java-format-mismatched #\s own "+ 0,("))
          ((= code 99)
           ;; c
           (rontolisp::%java-format-no-precision precision)
           (rontolisp::%java-format-mismatched #\c own "#+ 0,(")
           (rontolisp::%java-format-no-width flags own "-" index width precision
                                             conversion suffix))
          ((= code 37)
           ;; %
           (rontolisp::%java-format-no-precision precision)
           (if (/= (length (rontolisp::%java-format-among flags "-"))
                   (length flags))
               (rontolisp::%java-format-illegal flags conversion))
           (rontolisp::%java-format-no-width flags own "-" index width precision
                                             conversion suffix))
          ((= code 110)
           ;; n
           (rontolisp::%java-format-no-precision precision)
           (if (> width 0)
               (rontolisp::%java-raise "java.util.IllegalFormatWidthException"
                                       (%decimal-piece width)))
           (if (> (length flags) 0)
               (rontolisp::%java-format-illegal flags conversion)))
          (t
           ;; a number: d, o, x, e, f, g, a
           (rontolisp::%java-format-no-width flags own "-0" index width
                                             precision conversion suffix)
           (if (or (and (rontolisp::%java-find-char #\+ own 0)
                        (rontolisp::%java-find-char #\Space own 0))
                   (and (rontolisp::%java-find-char #\- own 0)
                        (rontolisp::%java-find-char #\0 own 0)))
               (rontolisp::%java-format-illegal flags conversion))
           (if (or (= code 100) (= code 111) (= code 120))
               (rontolisp::%java-format-no-precision precision))
           (rontolisp::%java-format-mismatched (code-char code) own
                                               (cond ((or (= code 100)
                                                          (= code 103))
                                                      "#")
                                                     ((= code 97) ",(")
                                                     ((= code 102) "")
                                                     (t ",")))))))

;; Those of FLAGS that are in SET, in a JDK's order of the flags.
(defun rontolisp::%java-format-among (flags set)
  (let ((given "") (k 0))
    (declare (type (signed-byte 32) k))
    (while (< k 8)
      (let ((flag (char "-#+ 0,(<" k)))
        (if (and (rontolisp::%java-find-char flag flags 0)
                 (rontolisp::%java-find-char flag set 0))
            (setq given
                  (%string-concat given (%normalize-string (%string flag))))))
      (setq k (%mask-signed-field 32 (+ k 1))))
    given))

(defun rontolisp::%java-format-unknown (conversion)
  (rontolisp::%java-raise "java.util.UnknownFormatConversionException"
   (%string-concat (%string-concat "Conversion = '" conversion) "'")))

(defun rontolisp::%java-format-no-precision (precision)
  (declare (type (signed-byte 32) precision))
  (if (>= precision 0)
      (rontolisp::%java-raise "java.util.IllegalFormatPrecisionException"
                              (%decimal-piece precision))))

;; FormatFlagsConversionMismatchException naming those of OWN in SET, where any is.
(defun rontolisp::%java-format-mismatched (conversion own set)
  (let ((refused (rontolisp::%java-format-among own set)))
    (if (> (length refused) 0)
        (rontolisp::%java-raise
         "java.util.FormatFlagsConversionMismatchException"
         (%string-concat (%string-concat "Conversion = "
                          (%normalize-string (%string conversion)))
                         (%string-concat ", Flags = " refused))))))

;; MissingFormatWidthException where no width is given and one of OWN is in NEEDING.
(defun rontolisp::%java-format-no-width
    (flags own needing index width precision conversion suffix)
  (declare (type (signed-byte 32) index width precision))
  (if (and (= width 0)
           (> (length (rontolisp::%java-format-among own needing)) 0))
      (rontolisp::%java-raise "java.util.MissingFormatWidthException"
                              (rontolisp::%java-format-spelled flags
                               (if (char= conversion #\%) 0 index) 0 precision
                               conversion suffix))))

;; A specifier as a JDK's refusals spell it: the FLAGS, in its order, the INDEX (none
;; where it is not above 0), the WIDTH (0 for none), the PRECISION (-1 for none), the
;; conversion and a date's letter, in capitals after a T.
(defun rontolisp::%java-format-spelled
    (flags index width precision conversion suffix)
  (declare (type (signed-byte 32) index width precision))
  (%string-concat (%string-concat (%string-concat (%string-concat "%" flags)
                                                  (if (> index 0)
                                                      (%string-concat
                                                       (%decimal-piece index)
                                                       "$")
                                                      ""))
                                  (if (> width 0) (%decimal-piece width) ""))
                  (%string-concat (if (>= precision 0)
                                      (%string-concat "."
                                       (%decimal-piece precision))
                                      "")
                                  (%normalize-string
                                   (%string-concat (%string conversion)
                                                   (if suffix
                                                       (%string
                                                        (if (and (char=
                                                                  conversion
                                                                  #\T)
                                                                 (>= (char-code
                                                                      suffix)
                                                                     97))
                                                            (code-char
                                                             (-
                                                              (char-code suffix)
                                                              32))
                                                            suffix))
                                                       ""))))))

;; IllegalFormatFlagsException naming all the FLAGS, an uppercase CONVERSION among them
;; as ^, after -.
(defun rontolisp::%java-format-illegal (flags conversion)
  (let ((code (char-code conversion)))
    (declare (type (signed-byte 32) code))
    (rontolisp::%java-raise "java.util.IllegalFormatFlagsException"
                            (%string-concat (%string-concat "Flags = '"
                                                            (cond
                                                             ((or (< code 65)
                                                                  (> code 90))
                                                              flags)
                                                             ((and (> (length
                                                                       flags) 0)
                                                                   (char= (char
                                                                           flags
                                                                           0)
                                                                          #\-))
                                                              (%string-concat
                                                               "-^"
                                                               (%substring flags
                                                                1
                                                                (length
                                                                 flags))))
                                                             (t (%string-concat
                                                                 "^" flags))))
                                            "'"))))

;; The end of the digits of TEXT from START, which something else follows.
(defun rontolisp::%java-format-digits (text start)
  (declare (type (signed-byte 32) start))
  (let ((i start))
    (declare (type (signed-byte 32) i))
    (while (char<= #\0 (char text i) #\9)
      (setq i (%mask-signed-field 32 (+ i 1))))
    i))

;; The number the digits of TEXT from START to END write, -2 for one past an int.
(defun rontolisp::%java-format-number (text start end)
  (declare (type (signed-byte 32) start end))
  (let ((number 0) (i start))
    (declare (type (signed-byte 64) number) (type (signed-byte 32) i))
    (while (< i end)
      (if (< number 2147483648)
          (setq number
                (%mask-signed-field 64
                                    (+ (%mask-signed-field 64 (* number 10))
                                       (- (char-code (char text i)) 48)))))
      (setq i (%mask-signed-field 32 (+ i 1))))
    (if (< number 2147483648) number -2)))

;; A conversion's character: an ASCII letter or %.
(defun rontolisp::%java-format-letter (c)
  (let ((code (char-code c)))
    (declare (type (signed-byte 32) code))
    (or (and (>= code 97) (<= code 122)) (and (>= code 65) (<= code 90))
        (= code 37))))

;; --- threads ------------------------------------------------------------------------

;; A thread of a program is the host's where the target has threads -- the interpreter
;; and the JVM, #-rontolisp-wasm below -- and a body suspended and resumed where the
;; target has one stack -- wasm, #+rontolisp-wasm: there the lowering makes every
;; function of a program that starts threads from which a thread can wait an
;; async-defun and every call of one an await (java/JavaResumable), a thread that
;; cannot go on awaits a future of its own, and the thread the program started on
;; settles those futures in turn (.kb/java-frontend.md, "Threads"). Everything a
;; program can tell of a thread is Java source (library/java/lang/Thread.java) over the
;; functions here.
;;
;; A CARRIER is the run time's record of a thread: the Thread object it runs, what it
;; parks on (a mutex and a condition variable), whether it was interrupted, the monitor
;; it entered last and whether it waits to enter one another holds. The running
;; thread's is the value of rontolisp::%java-carrier, bound in each thread the run time
;; starts and made at its first ask for the thread the program started on. On wasm it
;; holds, for what it parks on, the future the thread awaits while it cannot go on and
;; whether it is in the line of the threads that can, and nothing of a monitor; the
;; variable is set to the thread whose turn it is.
;;
;; A MONITOR, where the target has threads: its mutex, the owner a carrier, how many
;; entries the owner has not left, the waiters the tickets (carrier . notified) of the
;; threads in wait() nothing notified yet, oldest first, the object nil once the monitor
;; left the table, how many threads are in wait(). An object has none until it is first
;; locked; it is found in a table keyed by identity under rontolisp::%java-guard. On
;; wasm nothing finds an object's monitor but while a thread is in a region of it, so
;; there is no record: what the threads hold is a list (rontolisp::%java-holds), and so
;; are the threads in wait() (rontolisp::%java-waiting). The lowering leaves out the
;; entries no thread can find held (java/JavaMonitors), and a module that enters none is
;; read without rontolisp-java-monitors: it has no list of them either.
;;
;; Both are structures: an entry and its exit read and write some twenty of their
;; slots, and a slot is a field where a vector's element is a generic access
;; (.kb/java-frontend.md, "Threads").

(defstruct (rontolisp::%java-carrier-record (:%intern-package "RONTOLISP")
            (:constructor rontolisp::%java-carrier-new
             (thread #-rontolisp-wasm mutex #-rontolisp-wasm condition))
            (:conc-name rontolisp::%java-carrier-) (:copier nil)
            (:predicate nil))
  thread
  #-rontolisp-wasm mutex
  #-rontolisp-wasm condition
  #+rontolisp-wasm (turn nil)
  #+rontolisp-wasm (queued nil)
  (interrupted nil)
  #-rontolisp-wasm (monitor nil)
  #-rontolisp-wasm (blocked nil)
  #-rontolisp-wasm (told nil))

#-rontolisp-wasm
(defstruct (rontolisp::%java-monitor-record (:%intern-package "RONTOLISP")
            (:constructor rontolisp::%java-monitor-new (mutex object))
            (:conc-name rontolisp::%java-monitor-) (:copier nil)
            (:predicate nil))
  mutex
  (owner nil)
  (count 0)
  (waiters nil)
  object
  (in-wait 0))

(defvar rontolisp::%java-carrier nil)

(defvar rontolisp::%java-guard (rontolisp:make-mutex))

#+rontolisp-java-groups
(progn
  ;; The group of a thread, by its carrier: a Java ThreadGroup object, an eq table read
  ;; and written one at a time as %java-monitors is. A program that names no group has
  ;; none.
  (defvar rontolisp::%java-thread-groups nil)

  (defun rontolisp::%java-thread-group (carrier)
    (rontolisp:mutex-acquire rontolisp::%java-guard)
    (let ((group
           (if rontolisp::%java-thread-groups
               (gethash carrier rontolisp::%java-thread-groups)
               nil)))
      (rontolisp:mutex-release rontolisp::%java-guard)
      group))

  (defun rontolisp::%java-thread-group-set (carrier group)
    (rontolisp:mutex-acquire rontolisp::%java-guard)
    (if (null rontolisp::%java-thread-groups)
        (setq rontolisp::%java-thread-groups (make-hash-table :test 'eq)))
    (setf (gethash carrier rontolisp::%java-thread-groups) group)
    (rontolisp:mutex-release rontolisp::%java-guard)
    nil)

  ;; What the main thread hands a thrown object it left uncaught to: a function a program
  ;; that names a thread's group registers (Thread.registerDispatch0), calling the main
  ;; thread's handler or its group's (.kb/java-frontend.md, "Threads").
  (defvar rontolisp::%java-main-dispatcher nil)

  (defun rontolisp::%java-register-dispatcher (dispatcher)
    (setq rontolisp::%java-main-dispatcher dispatcher)
    nil)

  ;; Whether a handler took what the main thread left uncaught.
  (defun rontolisp::%java-dispatch-main (condition)
    (let ((thrown (rontolisp::%java-thrown condition))
          (dispatcher rontolisp::%java-main-dispatcher))
      (if (and thrown dispatcher) (funcall dispatcher thrown) nil))))

;; The status System.exit was given on some thread, and the carrier of the thread the
;; program started on. Where the host ends the process at the call nothing reads them;
;; the interpreter's exit ends the thread it is called on, so the thread the program
;; started on takes the status where it next parks, or at the program's end.
(defvar rontolisp::%java-exiting nil)

(defvar rontolisp::%java-main nil)

;; What a program that started a thread does of the run time's own state: WHAT is t
;; for an object's identity number, nil for the one object a text is and :array for
;; whether an array is one of short -- KEY the array and whether it is made one --, each
;; read one thread at a time, and :exit for the status System.exit was given.
(defun rontolisp::%java-among-threads (what key)
  (if (eq what :exit)
      (progn
        (setq rontolisp::%java-exiting key)
        (if rontolisp::%java-main
            (rontolisp::%java-unpark rontolisp::%java-main nil nil)))
      (progn
        (rontolisp:mutex-acquire rontolisp::%java-guard)
        (let ((found
               (cond #+(and rontolisp-java-shorts (not rontolisp-wasm))
                     ((eq what :array)
                      (rontolisp::%java-short-array (car key) (cdr key)))
                     (what (rontolisp::%java-identity-number key))
                     (t (rontolisp::%java-interned-of key)))))
          (rontolisp:mutex-release rontolisp::%java-guard)
          found))))

;; The line a thread that left a condition uncaught writes after its name: what
;; rontolisp::%java-uncaught-thrown-line answers of it for the thread the program started on.
#-rontolisp-interpreter
(defun rontolisp::%java-thrown-text (condition)
  (if (typep condition 'rontolisp::%java-throwable)
      (funcall (rontolisp::%java-throwable-describe condition)
               (rontolisp::%java-throwable-object condition))
      (let ((text (rontolisp::%java-raised-text condition)))
        (if (null text) (setq text (rontolisp::%java-host-text condition)))
        (cond (text text)
              ((typep condition 'simple-error)
               (%string-concat "java.lang.RuntimeException: "
                               (simple-condition-format-control condition)))
              (t "java.lang.RuntimeException")))))

#+rontolisp-interpreter
(defun rontolisp::%java-thrown-text (condition)
  (cond
   ((rontolisp::%overflow-condition-p condition) "java.lang.StackOverflowError")
   ((typep condition 'rontolisp::%java-throwable)
    (funcall (rontolisp::%java-throwable-describe condition)
             (rontolisp::%java-throwable-object condition)))
   (t (let ((text (rontolisp::%java-raised-text condition)))
        (if (null text) (setq text (rontolisp::%java-host-text condition)))
        (cond (text text)
              ((typep condition 'simple-error)
               (%string-concat "java.lang.RuntimeException: "
                               (simple-condition-format-control condition)))
              (t "java.lang.RuntimeException"))))))

#-rontolisp-wasm (defvar rontolisp::%java-monitors nil)

;; How many monitors the table holds, read at every last exit.
#-rontolisp-wasm (defvar rontolisp::%java-monitors-held 0)

;; Wasm: what the threads hold, (object . carrier) for each entry of a monitor its
;; thread has not left, the last first. It is as long as the regions the threads stand
;; in, so an entry looks through the few there are and an object keeps nothing of one.
#+rontolisp-wasm (defvar rontolisp::%java-holds nil)

;; The threads waiting to enter a monitor another holds, the same way: an entry of one
;; joins the other list once its thread has the monitor.
#+(and rontolisp-wasm (not rontolisp-one-thread))
(defvar rontolisp::%java-entering nil)

;; The static initialization of a class in a program that starts threads: one thread
;; initializes a class, and any other asking for THAT class waits until it has. A
;; class's state -- nil, the carrier of the thread initializing it, :ended or, once its
;; initialization threw, the text every later use says of it -- is read and written
;; under this lock, which no initializer runs under.
(defvar rontolisp::%java-initializing-lock (rontolisp:make-mutex))

#-rontolisp-wasm
(defvar rontolisp::%java-initialized (rontolisp::%condition-variable-new))

(defun rontolisp::%java-init-enter ()
  (rontolisp:mutex-acquire rontolisp::%java-initializing-lock))

;; Whether the thread asking for a class in STATE had to wait: another thread
;; initializes it, and this one holds the lock again once some class ended. A symbol is
;; no thread's carrier: a session's buffer that starts none leaves t (JavaLowering's
;; lazyInitialization), which a later one with threads finds.
#-rontolisp-wasm
(defun rontolisp::%java-init-busy (state)
  (if (or (symbolp state) (stringp state))
      nil
      (progn
        (rontolisp::%condition-wait rontolisp::%java-initialized
                                    rontolisp::%java-initializing-lock nil)
        t)))

;; Where no suspended thread can be initializing a class -- its initialization
;; reaches nothing a thread waits in -- nothing is waited for.
#+rontolisp-wasm
(defun rontolisp::%java-init-busy (state)
  (if (or (null state) (eq state :ended) (stringp state))
      nil
      (rontolisp::%java-unforeseen)))

;; The threads waiting for a class another initializes.
#+rontolisp-wasm (defvar rontolisp::%java-initialized nil)

#+rontolisp-wasm
(rontolisp:async-defun rontolisp::%java-suspending-init (state)
  (if (or (null state) (eq state :ended) (stringp state))
      nil
      (let ((carrier (rontolisp::%java-self)))
        (setq rontolisp::%java-initialized
              (cons carrier rontolisp::%java-initialized))
        (rontolisp:await (rontolisp::%java-thread-park carrier nil))
        t)))

;; Gives the lock up; ENDED once a class's initialization has, which the threads
;; waiting for a class are told.
#-rontolisp-wasm
(defun rontolisp::%java-init-leave (ended)
  (if ended (rontolisp::%condition-notify rontolisp::%java-initialized t))
  (rontolisp:mutex-release rontolisp::%java-initializing-lock))

#+rontolisp-wasm
(defun rontolisp::%java-init-leave (ended)
  (if ended
      (let ((waiting rontolisp::%java-initialized))
        (setq rontolisp::%java-initialized nil)
        (while waiting
          (rontolisp::%java-thread-ready (car waiting))
          (setq waiting (cdr waiting)))))
  (rontolisp:mutex-release rontolisp::%java-initializing-lock))

;; What a read or a write of a volatile field holds: one access at a time, so each sees
;; what the one before it left, whatever the host does with a field no lock guards.
(defvar rontolisp::%java-volatile-lock (rontolisp:make-mutex))

(defun rontolisp::%java-volatile () rontolisp::%java-volatile-lock)

#-rontolisp-wasm
(defun rontolisp::%java-thread-carrier (thread)
  (rontolisp::%java-carrier-new thread (rontolisp:make-mutex)
                                (rontolisp::%condition-variable-new)))

#+rontolisp-wasm
(defun rontolisp::%java-thread-carrier (thread)
  (rontolisp::%java-carrier-new thread))

(defun rontolisp::%java-self ()
  (or rontolisp::%java-carrier
      (setq rontolisp::%java-carrier (rontolisp::%java-thread-carrier nil))))

;; Thread.currentThread(): nil for a thread the run time did not start until the
;; program asks, when Thread.java makes its object and hands it over. Until then the
;; carrier of a transport's thread holds the name that object is given.
(defun rontolisp::%java-thread-current ()
  (let ((thread (rontolisp::%java-carrier-thread (rontolisp::%java-self))))
    (if (stringp thread) nil thread)))

(defun rontolisp::%java-thread-named ()
  (let ((name (rontolisp::%java-carrier-thread (rontolisp::%java-self))))
    (if (stringp name) name nil)))

(defun rontolisp::%java-thread-adopt (thread)
  (let ((carrier (rontolisp::%java-self)))
    (setf (rontolisp::%java-carrier-thread carrier) thread)
    carrier))

;; Where the call of a logger the running thread makes stands, (class . method): each
;; thread's own where threads run at once (Logger.calledFrom).
#-rontolisp-wasm
(defun rontolisp::%java-logger-tell (class method)
  (setf (rontolisp::%java-carrier-told (rontolisp::%java-self))
        (cons class method))
  nil)

#-rontolisp-wasm
(defun rontolisp::%java-logger-told (method)
  (let ((told (rontolisp::%java-carrier-told (rontolisp::%java-self))))
    (if method (cdr told) (car told))))

;; Waits until the ticket is taken, the thread is interrupted or the nanoseconds have
;; passed; with no ticket and no limit, until it is interrupted.
#-rontolisp-wasm
(defun rontolisp::%java-park (carrier ticket nanos)
  (let ((deadline (if nanos (+ (%nano-time) nanos) nil))
        (waiting t)
        (mutex (rontolisp::%java-carrier-mutex carrier))
        (condition (rontolisp::%java-carrier-condition carrier)))
    (rontolisp:mutex-acquire mutex)
    (while waiting
      (cond ((or (and ticket (cdr ticket))
                 (rontolisp::%java-carrier-interrupted carrier)
                 rontolisp::%java-exiting)
             (setq waiting nil))
            (deadline (let ((left (- deadline (%nano-time))))
                        (if (<= left 0)
                            (setq waiting nil)
                            (rontolisp::%condition-wait condition mutex left))))
            (t (rontolisp::%condition-wait condition mutex nil))))
    (rontolisp:mutex-release mutex)
    (if rontolisp::%java-exiting (%host-exit rontolisp::%java-exiting))))

;; Takes a ticket, or interrupts, and wakes the thread: what it parks on is told under
;; its own mutex, so a thread about to park finds it.
#-rontolisp-wasm
(defun rontolisp::%java-unpark (carrier ticket interrupt)
  (rontolisp:mutex-acquire (rontolisp::%java-carrier-mutex carrier))
  (if ticket (rplacd ticket t))
  (if interrupt (setf (rontolisp::%java-carrier-interrupted carrier) t))
  (rontolisp::%condition-notify (rontolisp::%java-carrier-condition carrier) t)
  (rontolisp:mutex-release (rontolisp::%java-carrier-mutex carrier)))

;; The thread finds the ticket taken, or itself interrupted, at its next turn.
#+rontolisp-wasm
(defun rontolisp::%java-unpark (carrier ticket interrupt)
  (if ticket (rplacd ticket t))
  (if interrupt (setf (rontolisp::%java-carrier-interrupted carrier) t))
  (rontolisp::%java-thread-ready carrier))

(defun rontolisp::%java-thread-interrupt (carrier)
  (rontolisp::%java-unpark carrier nil t)
  nil)

;; Whether a thread waits to enter a monitor another holds (Thread.State.BLOCKED): on
;; the host what its entry said when it found the monitor held, on one stack whether
;; it is among the threads the monitor's last exit lets go on.
#-rontolisp-wasm
(defun rontolisp::%java-thread-blocked (carrier)
  (declare (optimize (speed 0)))
  (if (rontolisp::%java-carrier-blocked carrier) t nil))

#+rontolisp-wasm
(defun rontolisp::%java-thread-blocked (carrier)
  (declare (optimize (speed 0)))
  #+(and rontolisp-java-monitors (not rontolisp-one-thread))
  (if (rontolisp::%java-entry-of carrier rontolisp::%java-entering) t nil)
  #-(and rontolisp-java-monitors (not rontolisp-one-thread)) nil)

;; Whether one of the entries, (object . carrier), is the thread's.
#+rontolisp-wasm
(defun rontolisp::%java-entry-of (carrier entries)
  (while (and entries (not (eq (cdr (car entries)) carrier)))
    (setq entries (cdr entries)))
  entries)

#-rontolisp-wasm
(defun rontolisp::%java-thread-interrupted (carrier clear)
  (rontolisp:mutex-acquire (rontolisp::%java-carrier-mutex carrier))
  (let ((was (rontolisp::%java-carrier-interrupted carrier)))
    (if clear (setf (rontolisp::%java-carrier-interrupted carrier) nil))
    (rontolisp:mutex-release (rontolisp::%java-carrier-mutex carrier))
    (if was t nil)))

#+rontolisp-wasm
(defun rontolisp::%java-thread-interrupted (carrier clear)
  (let ((was (rontolisp::%java-carrier-interrupted carrier)))
    (if clear (setf (rontolisp::%java-carrier-interrupted carrier) nil))
    (if was t nil)))

;; The threads started that are no daemons, which the program's end waits for.
(defvar rontolisp::%java-threads nil)

(defvar rontolisp::%java-threads-kept 64)

#-rontolisp-wasm
(defun rontolisp::%java-thread-start (carrier daemon body)
  (if (null rontolisp::%java-shared)
      (progn
        ;; the first thread is started by the one the program started on
        (setq rontolisp::%java-main (rontolisp::%java-self))
        (setq rontolisp::%java-shared
              (function rontolisp::%java-among-threads))))
  (rontolisp:with-mutex (rontolisp::%java-guard)
    (let ((handle
           (rontolisp:make-thread body
            (list (cons 'rontolisp::%java-carrier carrier)))))
      (if (not daemon)
          (progn
            (setq rontolisp::%java-threads
                  (cons handle rontolisp::%java-threads))
            ;; a program that goes on starting threads keeps the live ones only
            (if (> (length rontolisp::%java-threads)
                   rontolisp::%java-threads-kept)
                (progn
                  (setq rontolisp::%java-threads
                        (remove-if-not (function rontolisp:thread-alive-p)
                                       rontolisp::%java-threads))
                  (setq rontolisp::%java-threads-kept
                        (+ 64 (* 2 (length rontolisp::%java-threads))))))))))
  nil)

;; A Java program's virtual thread (Thread.ofVirtual, startVirtualThread): a virtual
;; thread of the host cannot be given a stack size, so it keeps the small one the host
;; gives it ({@code .kb/interpreter-stack.md}).
#+rontolisp-interpreter
(defun rontolisp::%java-thread-start-virtual (carrier daemon body)
  (if (null rontolisp::%java-shared)
      (progn
        (setq rontolisp::%java-main (rontolisp::%java-self))
        (setq rontolisp::%java-shared
              (function rontolisp::%java-among-threads))))
  (rontolisp:with-mutex (rontolisp::%java-guard)
    (let ((handle
           (rontolisp::%make-virtual-thread body
            (list (cons 'rontolisp::%java-carrier carrier)))))
      (if (not daemon)
          (progn
            (setq rontolisp::%java-threads
                  (cons handle rontolisp::%java-threads))
            (if (> (length rontolisp::%java-threads)
                   rontolisp::%java-threads-kept)
                (progn
                  (setq rontolisp::%java-threads
                        (remove-if-not (function rontolisp:thread-alive-p)
                                       rontolisp::%java-threads))
                  (setq rontolisp::%java-threads-kept
                        (+ 64 (* 2 (length rontolisp::%java-threads))))))))))
  nil)

;; The end of the program: every thread that is no daemon ends first, the ones those
;; start included.
#-rontolisp-wasm
(defun rontolisp::%java-thread-finish ()
  (let ((waiting t))
    (while waiting
      (let ((handle nil))
        (rontolisp:with-mutex (rontolisp::%java-guard)
          (if rontolisp::%java-threads
              (progn
                (setq handle (car rontolisp::%java-threads))
                (setq rontolisp::%java-threads
                      (cdr rontolisp::%java-threads)))))
        (if handle
            (handler-case (rontolisp:join-thread handle) (error (c) nil))
            (setq waiting nil))))
    (if rontolisp::%java-exiting (%host-exit rontolisp::%java-exiting))))

#-rontolisp-wasm
(defun rontolisp::%java-thread-sleep (nanos)
  (let ((carrier (rontolisp::%java-self)))
    (if (> nanos 0) (rontolisp::%java-park carrier nil nanos))
    (rontolisp::%java-thread-interrupted carrier t)))

#-rontolisp-wasm (defun rontolisp::%java-thread-yield () nil)

;; Wasm. A program that starts no thread has one, which nothing can wake: its sleep
;; passes the time, its yield does nothing, and a wait with no limit is refused by
;; name. The functions a thread suspends in -- %java-suspending-.. -- are the ones the
;; lowering calls instead in a program that starts threads.

;; What cannot go on is refused by name, and ends the program: no handler of the
;; program takes it, and nothing goes on as if the wait had ended.
#+rontolisp-wasm
(defun rontolisp::%java-refused (text)
  (finish-output)
  (%warn text)
  (finish-output *error-output*)
  (%host-exit 1))

;; Every thread that is no daemon waits and none is left to wake one.
#+(and rontolisp-wasm (not rontolisp-one-thread))
(defun rontolisp::%java-stuck ()
  (rontolisp::%java-refused
   "every thread of the program waits for another and none can go on: the experimental Java subset ends the program here"))

;; A thread met, where the lowering had found that none can wait, what a suspended
;; thread holds: a monitor, a class it initializes.
#+(and rontolisp-wasm (not rontolisp-one-thread))
(defun rontolisp::%java-unforeseen ()
  (rontolisp::%java-refused
   "a thread met a monitor or a class a suspended thread holds where the experimental Java subset had found none could: not supported yet"))

;; What a ReentrantLock's lock() answered where the lowering had found that no
;; suspended thread can hold the lock: it took the lock at once, as a resumable function
;; that went on to its end answers -- its value, or a future settled.
#+rontolisp-wasm
(defun rontolisp::%java-locked (value)
  (cond ((not (rontolisp:futurep value)) value)
        ((rontolisp::%future-settled-p value) (rontolisp::%future-force value))
        (t (rontolisp::%java-refused
            "a thread met a lock a suspended thread holds where the experimental Java subset had found none could: not supported yet"))))

;; What a resumable function answered where the run time called it -- a toString() it
;; asks for a text, a comparator -- and nothing awaits: its value when it went on to
;; its end, which a thread that has to wait there cannot.
#+rontolisp-wasm
(defun rontolisp::%java-now (value)
  (cond ((not (rontolisp:futurep value)) value)
        ((rontolisp::%future-settled-p value) (rontolisp::%future-force value))
        (t (rontolisp::%java-refused
            "a thread waiting inside a method the run time calls, as a toString() it asks for a text, is not supported by the experimental Java subset yet"))))

#+(or (and rontolisp-wasm (not rontolisp-reactor) (not (and rontolisp-component rontolisp-one-thread))) rontolisp-host-timer)
(defun rontolisp::%java-sleep-until (time)
  (declare (optimize (speed 0)))
  (let ((left (- time (%nano-time)))) (if (> left 0) (sleep (/ left 1.0d9)))))

;; One thread of a component waits for a time on the stack, and a component's stack is
;; the host's only way in: while the thread waits, its instance takes no other request.
;; The wait is on a waitable-set of its own -- on the task's it would take an event that
;; wakes the task, and answer it to nobody -- which serves every such wait.
#+(and rontolisp-component rontolisp-one-thread)
(defvar rontolisp::%java-wait-set 0)

;; The time until which the threads running may hold the instance so: thirty seconds from
;; where a request's task began to run them, or from main's first wait once it started a
;; server -- :counted before that one, as the start itself asks its host for no time --;
;; nil for no limit, in a program that serves nothing. A wait begun past it is refused, so
;; a loop waiting again and again for what no thread here brings ends by name, and so is
;; one for another thread whose end lies past it; a sleep begun in time sleeps on, as it
;; ends by itself.
#+(and rontolisp-component rontolisp-one-thread)
(defvar rontolisp::%java-patience nil)

;; Refuses a wait for TIME that is past it.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-held-until (time)
  (if rontolisp::%java-patience
      (progn
        (if (eq rontolisp::%java-patience :counted)
            (setq rontolisp::%java-patience (+ (%nano-time) 30000000000)))
        (if (> time rontolisp::%java-patience)
            (rontolisp::%java-refused
             "a thread waits past the thirty seconds a request's threads may hold their instance for, which takes no other request meanwhile: --optimize=closed leaves no function in its middle, so the experimental Java subset ends the program here")))))

#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-sleep-until (time)
  (declare (optimize (speed 0)))
  (let* ((now (%nano-time)) (left (- time now)))
    (if (> left 0)
        (progn
          (rontolisp::%java-held-until now)
          (let ((set (rontolisp::%wait-set-swap rontolisp::%java-wait-set)))
            (sleep (/ left 1.0d9))
            (setq rontolisp::%java-wait-set
                  (rontolisp::%wait-set-swap set)))))))

;; A reactor's clock is the one its host sets before each call: no time passes within
;; a call, so a wait for a time that no other thread can end is one for ever -- unless
;; its host waits for it (--host-timer), where sleep is the host's timer.
#+(and rontolisp-reactor (not rontolisp-host-timer))
(defun rontolisp::%java-sleep-until (time)
  (declare (optimize (speed 0)))
  (declare (ignore time))
  (rontolisp::%java-refused
   "a thread waits for a time and no other can go on: a reactor answers within its host's call, where no time passes, so the experimental Java subset ends the instance here"))

;; The one thread of a program that starts none cannot go on until the ticket is
;; taken, it is interrupted or the time is up: only the time can still pass.
#+(and rontolisp-wasm (not rontolisp-one-thread))
(defun rontolisp::%java-thread-wait (carrier ticket deadline)
  (cond ((or (and ticket (cdr ticket))
             (rontolisp::%java-carrier-interrupted carrier))
         nil)
        (deadline (rontolisp::%java-sleep-until deadline))
        (t (rontolisp::%java-stuck))))

#+rontolisp-wasm
(defun rontolisp::%java-thread-sleep (nanos)
  (let ((carrier (rontolisp::%java-self)))
    (if (> nanos 0)
        (rontolisp::%java-thread-wait carrier nil (+ (%nano-time) nanos)))
    (rontolisp::%java-thread-interrupted carrier t)))

#+(and rontolisp-wasm (not rontolisp-one-thread))
(defun rontolisp::%java-thread-yield () nil)

;; --optimize=closed: no thread leaves a function in its middle. A thread the program
;; starts runs, to its end, on the stack of the thread running when that one waits,
;; yields or ends -- the one started first first --, so no function is lowered twice; a
;; pool's thread with nothing to do rests off the stack (below). A thread that would wait
;; for one below it, which cannot go on before it has ended, ends the program by name
;; (.kb/java-frontend.md, "One thread").

;; The threads started and not run yet, (carrier daemon . body), the oldest first.
#+rontolisp-one-thread (defvar rontolisp::%java-started nil)

;; The waits below the thread running, the innermost first: (ended . deadline), ENDED
;; a function answering whether the wait has ended, DEADLINE nil for none.
#+rontolisp-one-thread (defvar rontolisp::%java-waits nil)

;; The carriers of the threads resting (rontolisp::%java-thread-rest, below): never
;; any in a program none of whose threads can rest, which then has none of their wake.
#+rontolisp-one-thread (defvar rontolisp::%java-resting nil)

#+rontolisp-one-thread
(defun rontolisp::%java-stuck ()
  (rontolisp::%java-refused
   "a thread waits and no thread started after it is left to end the wait: --optimize=closed runs a started thread to its end where another waits, so the experimental Java subset ends the program here"))

#+rontolisp-one-thread
(defun rontolisp::%java-held-up ()
  (rontolisp::%java-refused
   "a thread waits while a thread below it, which cannot go on before this one has ended, could: --optimize=closed runs a started thread to its end where another waits, so the experimental Java subset ends the program here"))

#+rontolisp-one-thread
(defun rontolisp::%java-unforeseen ()
  (rontolisp::%java-refused
   "a thread met a monitor or a class another thread holds, which cannot go on before this one has ended: --optimize=closed runs a started thread to its end where another waits, so the experimental Java subset ends the program here"))

;; The carrier keeps its entry in QUEUED, which one thread uses for nothing else: a
;; thread that rests runs it again where it is woken.
#+rontolisp-one-thread
(defun rontolisp::%java-thread-start (carrier daemon body)
  (if (not daemon) (setq rontolisp::%java-live (+ rontolisp::%java-live 1)))
  (let ((entry (cons carrier (cons daemon body))))
    (setf (rontolisp::%java-carrier-queued carrier) entry)
    (setq rontolisp::%java-started
          (append rontolisp::%java-started (list entry))))
  nil)

;; The thread started longest ago runs to its end, as itself, above a wait ENDED says
;; the end of and DEADLINE bounds: nil when none waits to run.
#+rontolisp-one-thread
(defun rontolisp::%java-thread-run-above (ended deadline)
  (let ((started rontolisp::%java-started))
    (if started
        (let ((entry (car started)))
          (setq rontolisp::%java-started (cdr started))
          (let ((rontolisp::%java-carrier (car entry))
                (rontolisp::%java-waits
                 (cons (cons ended deadline) rontolisp::%java-waits)))
            (funcall (cdr (cdr entry))))
          (if (not (car (cdr entry)))
              (setq rontolisp::%java-live (- rontolisp::%java-live 1)))
          t)
        nil)))

;; Whether a wait below the thread running has ended, or ends before DEADLINE (nil:
;; never): the thread there could go on, and cannot before this one has ended.
#+rontolisp-one-thread
(defun rontolisp::%java-below-ended (deadline)
  (let ((waits rontolisp::%java-waits) (ended nil))
    (while (and waits (not ended))
      (let ((wait (car waits)))
        (setq ended
              (or (funcall (car wait))
               (and (cdr wait) (or (null deadline) (< (cdr wait) deadline))))))
      (setq waits (cdr waits)))
    ended))

;; The thread cannot go on until the ticket is taken, it is interrupted or the time is
;; up: the threads started meanwhile run first, and only then can the time pass --
;; unless a thread below could go on first.
#+rontolisp-one-thread
(defun rontolisp::%java-thread-wait (carrier ticket deadline)
  (let ((waiting t)
        (ended
         (lambda ()
           (or (and ticket (cdr ticket))
               (rontolisp::%java-carrier-interrupted carrier)))))
    (while waiting
      (cond ((or (funcall ended) (and deadline (>= (%nano-time) deadline)))
             (setq waiting nil))
            ((rontolisp::%java-thread-run-above ended deadline) nil)
            ((rontolisp::%java-below-ended deadline) (rontolisp::%java-held-up))
            ;; a thread resting whose time comes first goes on first
            ((and rontolisp::%java-resting
                  (rontolisp::%java-rest-wake deadline))
             nil)
            (deadline
             #+rontolisp-component
             (if ticket (rontolisp::%java-held-until deadline))
             (rontolisp::%java-sleep-until deadline)
             (setq waiting nil))
            (t (rontolisp::%java-stuck))))))

;; A wait that has ended at once: a thread that yields can go on whenever.
#+rontolisp-one-thread (defun rontolisp::%java-yielded () t)

#+(and rontolisp-one-thread (not rontolisp-component))
(defun rontolisp::%java-thread-yield ()
  (rontolisp::%java-thread-run-above (function rontolisp::%java-yielded) nil)
  nil)

;; A loop yielding for what nothing on the stack can bring holds the instance as a wait
;; does.
#+(and rontolisp-one-thread rontolisp-component)
(defun rontolisp::%java-thread-yield ()
  (if (not
       (rontolisp::%java-thread-run-above (function rontolisp::%java-yielded)
                                          nil))
      (rontolisp::%java-held-until (%nano-time)))
  nil)

;; The end of main: the threads started run until those that are no daemons have
;; ended -- one resting goes on at its time, and one resting with none is stuck --;
;; then a server started serves, or, where a host calls the program for each request,
;; the start ends here.
#+rontolisp-one-thread
(defun rontolisp::%java-thread-finish ()
  (while (and (> rontolisp::%java-live 0)
              (or (rontolisp::%java-thread-run-above
                   (function rontolisp::%java-ended) nil)
                  (and (not rontolisp::%java-serving) rontolisp::%java-resting
                       (rontolisp::%java-rest-wake :end)))))
  ;; a component's host calls the program for each request
  #-rontolisp-component
  (if rontolisp::%java-serving (funcall rontolisp::%java-serving nil)))

;; A wait that never ends by itself: the end of main waits for its threads.
#+rontolisp-one-thread (defun rontolisp::%java-ended () nil)

;; A thread that rests: a pool's worker, or a timetable's thread, that would wait leaves
;; the stack instead, so that the thread below it, which could go on, does. Its body ends
;; and the thread does not; the body runs again from its start, as the same thread, where
;; it is woken -- by a notify of the object it rests on, an interrupt or its deadline --
;; and takes its wait up (Thread.rest; the pool's next, the timetable's nextRested). Its
;; record is its carrier's turn, which one thread uses for nothing else: #(wait deadline
;; woken), the wait its entry among the threads in wait(), the deadline nil for none -- a
;; keep-alive's end, a task's time --, woken once its entry (the carrier's queued) is
;; among the threads started.

;; The running thread rests on OBJECT, whose monitor it holds.
#+rontolisp-one-thread
(defun rontolisp::%java-thread-rest (object deadline)
  (let ((carrier (rontolisp::%java-self)))
    (setf (rontolisp::%java-carrier-turn carrier)
          (vector (rontolisp::%java-waits-on object carrier) deadline nil))
    (setq rontolisp::%java-resting (cons carrier rontolisp::%java-resting))
    ;; the end of the body counts as the thread's, which lives on
    (if (not (car (cdr (rontolisp::%java-carrier-queued carrier))))
        (setq rontolisp::%java-live (+ rontolisp::%java-live 1)))
    nil))

;; Whether the running thread rests: its body ends, the thread does not.
#+rontolisp-one-thread
(defun rontolisp::%java-thread-resting ()
  (if (rontolisp::%java-carrier-turn (rontolisp::%java-self)) t nil))

;; A thread resting is woken, once: its entry runs among the threads started.
#+rontolisp-one-thread
(defun rontolisp::%java-thread-ready (carrier)
  (let ((record (rontolisp::%java-carrier-turn carrier)))
    (if (and record (not (aref record 2)))
        (progn
          (%aset record 2 t)
          (setq rontolisp::%java-started
                (append rontolisp::%java-started
                        (list (rontolisp::%java-carrier-queued carrier))))))))

;; The running thread runs again where it was woken: its wait ends, an interrupt spent
;; as the wait's InterruptedException would spend it.
#+rontolisp-one-thread
(defun rontolisp::%java-thread-resumed ()
  (let* ((carrier (rontolisp::%java-self))
         (record (rontolisp::%java-carrier-turn carrier)))
    (if record
        (progn
          (setf (rontolisp::%java-carrier-turn carrier) nil)
          (setq rontolisp::%java-resting
                (remove carrier rontolisp::%java-resting))
          (rontolisp::%java-waited (aref record 0) carrier)))
    nil))

;; Where a thread would sleep to DEADLINE -- nil where it has none and would be stuck,
;; :end at the end of main --: t once the threads resting whose deadline has passed are
;; woken, or the time has passed to the soonest deadline that comes first -- at the end,
;; of a thread that is no daemon, where one resting with none is stuck. Nil where
;; neither.
#+rontolisp-one-thread
(defun rontolisp::%java-rest-wake (deadline)
  (let ((soonest nil) (now (%nano-time)) (resting rontolisp::%java-resting))
    (while resting
      (let* ((carrier (car resting))
             (record (rontolisp::%java-carrier-turn carrier))
             (time (aref record 1))
             (daemon (car (cdr (rontolisp::%java-carrier-queued carrier)))))
        (if (and time (not (aref record 2)))
            (if (<= time now)
                (rontolisp::%java-thread-ready carrier)
                (if (and (or (null soonest) (< time soonest))
                         (cond ((eq deadline :end) (not daemon))
                               ((null deadline) t)
                               (t (< time deadline))))
                    (setq soonest time)))))
      (setq resting (cdr resting)))
    (cond (rontolisp::%java-started t)
          (soonest
           #+rontolisp-component (rontolisp::%java-held-until soonest)
           (rontolisp::%java-sleep-until soonest)
           t)
          ((eq deadline :end) (rontolisp::%java-stuck))
          (t nil))))

;; A program that starts threads. A thread is a body the lowering made resumable; one
;; that cannot go on awaits a future of its own (its carrier's turn) and the scheduler --
;; the thread the program started on, at its end -- settles the futures of the threads
;; that can, the one waiting longest first. The line of those is two lists, the
;; second the newest first.
#+rontolisp-wasm (defvar rontolisp::%java-ready nil)

#+rontolisp-wasm (defvar rontolisp::%java-ready-last nil)

;; The threads that wait for a time, (deadline carrier . turn), the soonest first.
;; One that went on for another reason awaits another future, or none.
#+rontolisp-wasm (defvar rontolisp::%java-timed nil)

;; How many threads that are no daemons have not ended.
#+rontolisp-wasm (defvar rontolisp::%java-live 0)

;; What passes the time until a thread waiting for one can go on: set by a sleep and
;; by a wait, so a program with neither names no sleep. Under a component it is what
;; asks the host for a timer (rontolisp::%java-thread-arm, below).
#+rontolisp-wasm (defvar rontolisp::%java-pausing nil)

;; How many more turns of a loop a thread takes before it lets another go on.
#+rontolisp-wasm (defvar rontolisp::%java-slice 1024)

;; What a started server gives the scheduler where no thread can go on: a function of
;; the soonest time a thread waits for, or nil. It serves the next request, waiting
;; for it until that time at most, and answers t when it did; :host where a host
;; calls the program for each request, so there is nothing to wait for here. Under a
;; component it is t while a server runs.
#+rontolisp-wasm (defvar rontolisp::%java-serving nil)

;; Under a component: how many replies and moments of the host's the holders hold
;; between them (rontolisp::%java-hold, below).
#+(and rontolisp-component (not rontolisp-one-thread))
(defvar rontolisp::%java-waits 0)

;; While threads wait for sockets or replies (a --native module): a function of
;; milliseconds -- 0 not to wait, -1 for no limit -- and a server of the runner's or
;; nil, that waits in the host until a socket one of them waits on has something, a
;; reply one waits for has ended, the server's next request has arrived or the time has
;; passed; it lets the thread waiting go on and answers whether one may have gone on
;; (nil only once the time has passed), :request for the request.
#+(and rontolisp-wasm (not rontolisp-component))
(defvar rontolisp::%java-polling nil)

;; The future a thread that cannot go on awaits, until DEADLINE at most.
#+rontolisp-wasm
(defun rontolisp::%java-thread-park (carrier deadline)
  (let ((turn (rontolisp::%future-new)))
    (setf (rontolisp::%java-carrier-turn carrier) turn)
    (if deadline
        (let ((entry (cons deadline (cons carrier turn)))
              (timed rontolisp::%java-timed))
          (if (or (null timed) (< deadline (car (car timed))))
              (setq rontolisp::%java-timed (cons entry timed))
              (progn
                (while (and (cdr timed) (>= deadline (car (car (cdr timed)))))
                  (setq timed (cdr timed)))
                (rplacd timed (cons entry (cdr timed)))))))
    turn))

;; A thread that awaits its turn joins the line of the threads that can go on.
#+(and rontolisp-wasm (not rontolisp-one-thread))
(defun rontolisp::%java-thread-ready (carrier)
  (if (and (rontolisp::%java-carrier-turn carrier)
           (not (rontolisp::%java-carrier-queued carrier)))
      (progn
        (setf (rontolisp::%java-carrier-queued carrier) t)
        (setq rontolisp::%java-ready-last
              (cons carrier rontolisp::%java-ready-last)))))

;; The future of a thread that lets the others go on first.
#+rontolisp-wasm
(defun rontolisp::%java-thread-queued (carrier)
  (let ((turn (rontolisp::%java-thread-park carrier nil)))
    (rontolisp::%java-thread-ready carrier)
    turn))

;; The threads whose time is up join the line, and those whose socket has something;
;; answers the soonest time one still waits for, or nil.
#+rontolisp-wasm
(defun rontolisp::%java-thread-due ()
  #-rontolisp-component
  (if rontolisp::%java-polling (funcall rontolisp::%java-polling 0 nil))
  (if (null rontolisp::%java-timed)
      nil
      (let ((now (%nano-time)) (going t))
        (while (and going rontolisp::%java-timed)
          (let ((entry (car rontolisp::%java-timed)))
            (cond ((not
                    (eq (rontolisp::%java-carrier-turn (car (cdr entry)))
                        (cdr (cdr entry))))
                   (setq rontolisp::%java-timed (cdr rontolisp::%java-timed)))
                  ((<= (car entry) now)
                   (rontolisp::%java-thread-ready (car (cdr entry)))
                   (setq rontolisp::%java-timed (cdr rontolisp::%java-timed)))
                  (t (setq going nil)))))
        (if rontolisp::%java-timed (car (car rontolisp::%java-timed)) nil))))

;; Whether another thread can go on now. Under a component the host counts as one
;; while it may have something for the program -- a request of a server's, a reply --
;; so a thread turning or yielding for ever lets it in (rontolisp::%java-thread-pump).
#+rontolisp-wasm
(defun rontolisp::%java-thread-others ()
  (rontolisp::%java-thread-due)
  (if (or rontolisp::%java-ready rontolisp::%java-ready-last
          #+rontolisp-component rontolisp::%java-serving
          #+rontolisp-component (> rontolisp::%java-waits 0))
      t
      nil))

;; The thread waiting longest for its turn takes it: nil when none can go on.
#+rontolisp-wasm
(defun rontolisp::%java-thread-next ()
  (if (and (null rontolisp::%java-ready) rontolisp::%java-ready-last)
      (progn
        (setq rontolisp::%java-ready (reverse rontolisp::%java-ready-last))
        (setq rontolisp::%java-ready-last nil)))
  (if rontolisp::%java-ready
      (let ((carrier (car rontolisp::%java-ready)))
        (setq rontolisp::%java-ready (cdr rontolisp::%java-ready))
        (let ((turn (rontolisp::%java-carrier-turn carrier)))
          (setf (rontolisp::%java-carrier-turn carrier) nil)
          (setf (rontolisp::%java-carrier-queued carrier) nil)
          (setq rontolisp::%java-carrier carrier)
          (rontolisp::%future-settle turn nil))
        t)
      nil))

;; A started thread awaits its turn first, so start() returns before the thread runs.
#+rontolisp-wasm
(rontolisp:async-defun rontolisp::%java-thread-enter (carrier daemon body)
  (rontolisp:await (rontolisp::%java-thread-queued carrier))
  (unwind-protect (rontolisp:await (funcall body))
    (if (not daemon) (setq rontolisp::%java-live (- rontolisp::%java-live 1)))))

#+(and rontolisp-wasm (not rontolisp-one-thread))
(defun rontolisp::%java-thread-start (carrier daemon body)
  (if (not daemon) (setq rontolisp::%java-live (+ rontolisp::%java-live 1)))
  (rontolisp::%java-thread-enter carrier daemon body)
  nil)

;; The thread cannot go on until the ticket is taken, it is interrupted or the time is
;; up.
#+rontolisp-wasm
(rontolisp:async-defun rontolisp::%java-suspending-park
    (carrier ticket deadline)
  (let ((waiting t))
    (while waiting
      (cond
       ((or (and ticket (cdr ticket))
            (rontolisp::%java-carrier-interrupted carrier))
        (setq waiting nil))
       ((and deadline (>= (%nano-time) deadline)) (setq waiting nil))
       (t (rontolisp:await (rontolisp::%java-thread-park carrier deadline)))))))

#+rontolisp-wasm
(rontolisp:async-defun rontolisp::%java-suspending-sleep (nanos)
  (setq rontolisp::%java-pausing
        #-rontolisp-component (function rontolisp::%java-sleep-until)
        #+rontolisp-component (function rontolisp::%java-thread-arm))
  (let ((carrier (rontolisp::%java-self)))
    (if (> nanos 0)
        (rontolisp:await
         (rontolisp::%java-suspending-park carrier nil (+ (%nano-time) nanos))))
    (rontolisp::%java-thread-interrupted carrier t)))

#+rontolisp-wasm
(rontolisp:async-defun rontolisp::%java-suspending-yield ()
  (if (rontolisp::%java-thread-others)
      (rontolisp:await
       (rontolisp::%java-thread-queued (rontolisp::%java-self))))
  nil)

;; What a loop a thread could turn in for ever does once in so many turns: another
;; thread that can go on does. A thread holding a monitor keeps its turn, so a
;; monitor held over such a loop is none a suspended thread holds.
#+rontolisp-wasm
(rontolisp:async-defun rontolisp::%java-suspending-turn ()
  (setq rontolisp::%java-slice 1024)
  (let ((carrier (rontolisp::%java-self)))
    (if (and #+rontolisp-java-monitors
             (null (rontolisp::%java-entry-of carrier rontolisp::%java-holds))
             (rontolisp::%java-thread-others))
        (rontolisp:await (rontolisp::%java-thread-queued carrier))))
  nil)

;; The milliseconds until SOONEST, rounded up: nil for no time.
#+(and rontolisp-wasm (not rontolisp-component))
(defun rontolisp::%java-millis-until (soonest)
  (declare (optimize (speed 0)))
  (if soonest
      (let ((left (- soonest (%nano-time))))
        (if (> left 0) (+ 1 (truncate left 1000000)) 0))
      nil))

;; Where no thread can go on and threads wait for sockets: the wait in the host until
;; one of the sockets has something or SOONEST has come -- not here while a server
;; runs, whose wait for its next request waits for the sockets too; whether a thread
;; can go on now.
#+(and rontolisp-wasm (not rontolisp-component))
(defun rontolisp::%java-thread-polled (soonest)
  (if (and rontolisp::%java-polling (not rontolisp::%java-serving))
      (funcall rontolisp::%java-polling
               (or (rontolisp::%java-millis-until soonest) -1) nil)
      nil))

;; The end of the program: the threads take their turns until those that are no
;; daemons have ended and no server runs. With none that can go on, the threads
;; waiting for sockets are waited for, a server's next request is served -- a request
;; is a thread, below --, or the program's start ends here where a host calls it for
;; each request; else the time passes until a thread can go on.
#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-one-thread))
(defun rontolisp::%java-thread-finish ()
  (let ((going t))
    (while (and going (or (> rontolisp::%java-live 0) rontolisp::%java-serving))
      (let ((soonest (rontolisp::%java-thread-due)))
        (cond ((rontolisp::%java-thread-next) nil)
              ((rontolisp::%java-thread-polled soonest) nil)
              (rontolisp::%java-serving
               (if (eq (funcall rontolisp::%java-serving soonest) :host)
                   (setq going nil)))
              (soonest (funcall rontolisp::%java-pausing soonest))
              (t (rontolisp::%java-stuck)))))))

;; The threads take their turns until ENDED, #(ended ..), says so or none can go on:
;; what a caller that is no thread waits with for what a thread ends -- a reactor's
;; call, for the exchange of its request. Answers whether ENDED said so.
#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native))
(defun rontolisp::%java-thread-run (ended)
  (let ((going t))
    (while (and going (null (aref ended 0)))
      (let ((soonest (rontolisp::%java-thread-due)))
        (cond ((rontolisp::%java-thread-next) nil)
              ;; threads wait for sockets (--host-sockets): the wait is the
              ;; host's, in which the time passes too
              #+rontolisp-host-sockets
              (rontolisp::%java-polling
               (funcall rontolisp::%java-polling
                        (or (rontolisp::%java-millis-until soonest) -1) nil))
              (soonest (funcall rontolisp::%java-pausing soonest))
              (t (setq going nil))))))
  (aref ended 0))

;; A component. The host has timers and replies of its own, and under `wasmtime
;; serve` it calls the program for each request, at once with the others when the
;; one it called before is suspended. So the program never waits in the host while a
;; thread could go on, and never loops over its threads to pass the time: a thread
;; waiting for a time is woken by a timer of the host's, one waiting for a reply by
;; the reply, a request's by the request, and each gives the threads their turns
;; (rontolisp::%java-thread-pump) where the host delivers it.
;;
;; What the host delivers it delivers to the one that asked: the program's start, or
;; the task of the request being answered then. That one is a HOLDER,
;; #(bell replies ended failure responder queue writer task gone answered): the future
;; it waits with while it has nothing to do, how many replies in flight it holds, and
;; -- of a request -- whether its thread ended, what failed its response (a condition
;; the thread left, or the report of a body cut short), the transport's responder,
;; what its threads wrote that the transport was not handed yet (the newest first),
;; the transport's writer once the head went out and the host's task; then whether
;; the host delivers it nothing any more, and whether the response ended. A holder
;; stays in hand until what it holds has come: a request's task ends after its
;; response, once no thread waits for a timer or a reply of its.
#+(and rontolisp-component (not rontolisp-one-thread))
(defvar rontolisp::%java-top (vector nil 0 nil nil nil nil nil nil nil nil))

;; The holders of the requests in hand.
#+rontolisp-component (defvar rontolisp::%java-holders nil)

;; A holder holds one more thing the host is to deliver, or one fewer.
#+(and rontolisp-component (not rontolisp-one-thread))
(defun rontolisp::%java-hold (holder by)
  (%aset holder 1 (+ (aref holder 1) by))
  (setq rontolisp::%java-waits (+ rontolisp::%java-waits by)))

;; The holder whose task the threads take their turns on, while they do.
#+rontolisp-component (defvar rontolisp::%java-host nil)

#+rontolisp-component (defvar rontolisp::%java-pumping nil)

;; The futures of the holders told to look again while the threads took their turns:
;; settled once they have, each on its own task.
#+rontolisp-component (defvar rontolisp::%java-rung nil)

;; The timer that wakes the scheduler, (deadline . holder), or nil.
#+rontolisp-component (defvar rontolisp::%java-armed nil)

#+rontolisp-component
(defun rontolisp::%java-holder-of (task)
  (if (null task)
      #-rontolisp-one-thread
      (if (aref rontolisp::%java-top 8) nil rontolisp::%java-top)
      #+rontolisp-one-thread nil
      (let ((holders rontolisp::%java-holders) (found nil))
        (while (and holders (null found))
          (if (eq (aref (car holders) 7) task) (setq found (car holders)))
          (setq holders (cdr holders)))
        found)))

;; The future a holder with nothing to do waits with.
#+rontolisp-component
(defun rontolisp::%java-bell (holder)
  (let ((bell (rontolisp::%future-new)))
    (%aset holder 0 bell)
    bell))

;; A holder is told to look again.
#+rontolisp-component
(defun rontolisp::%java-ring (holder)
  (let ((bell (aref holder 0)))
    (if bell
        (progn
          (%aset holder 0 nil)
          (if rontolisp::%java-pumping
              (setq rontolisp::%java-rung (cons bell rontolisp::%java-rung))
              (rontolisp::%future-settle bell nil))))))

;; Whether a thread of the program waits for what the host delivers to this holder.
#+rontolisp-component
(defun rontolisp::%java-carrying (holder)
  (or (> (aref holder 1) 0)
      (and rontolisp::%java-armed (eq (cdr rontolisp::%java-armed) holder))))

;; A timer of the host's: the threads whose time is up take their turns when it
;; fires, wherever the others are.
#+rontolisp-component
(rontolisp:async-defun rontolisp::%java-thread-alarm (armed millis)
  (rontolisp:await (rontolisp:wait-for millis))
  (if (eq rontolisp::%java-armed armed) (setq rontolisp::%java-armed nil))
  (rontolisp::%java-thread-pump)
  (rontolisp::%java-ring (cdr armed)))

#+rontolisp-component
(defun rontolisp::%java-thread-arm (deadline holder)
  (let ((left (- deadline (%nano-time)))
        (armed (cons deadline holder))
        (was rontolisp::%java-armed))
    (setq rontolisp::%java-armed armed)
    (if was (rontolisp::%java-ring (cdr was)))
    (rontolisp::%java-thread-alarm armed
     (if (> left 0) (+ 1 (truncate left 1000000)) 0))))

;; Once no thread can go on: a timer for the soonest time one waits for, unless one
;; that fires no later is armed with a holder the host still delivers to.
#+rontolisp-component
(defun rontolisp::%java-thread-timed (soonest)
  (let ((armed rontolisp::%java-armed))
    (if (and armed (or (null soonest) (aref (cdr armed) 8)))
        (progn
          (setq rontolisp::%java-armed nil)
          (rontolisp::%java-ring (cdr armed))
          (setq armed nil)))
    (if (and soonest rontolisp::%java-host
             (or (null armed) (< soonest (car armed))))
        #-rontolisp-one-thread
        (funcall rontolisp::%java-pausing soonest rontolisp::%java-host)
        #+rontolisp-one-thread
        (rontolisp::%java-thread-arm soonest rontolisp::%java-host))))

;; Threads that go on turning give the host a moment once in a while, when it may
;; have something for the program: one holder holds a timer of one millisecond, and
;; the threads take their turns again when it fires.
#+(and rontolisp-component (not rontolisp-one-thread) rontolisp-java-wait)
(defvar rontolisp::%java-napping nil)

#+(and rontolisp-component (not rontolisp-one-thread) rontolisp-java-wait)
(rontolisp:async-defun rontolisp::%java-thread-nap (holder)
  (setq rontolisp::%java-napping holder)
  (rontolisp::%java-hold holder 1)
  (rontolisp:await (rontolisp:wait-for 1))
  (rontolisp::%java-hold holder -1)
  (if (eq rontolisp::%java-napping holder) (setq rontolisp::%java-napping nil))
  (rontolisp::%java-thread-pump)
  (rontolisp::%java-ring holder))

;; The threads that can go on take their turns until none can -- or, in a program
;; that serves nothing, until those left are daemons; or for some ten milliseconds
;; when the host may have something for the program meanwhile. Their frames belong to
;; no task of the host's (rontolisp::%task-swap): a thread outlives the request it
;; was started under and is resumed wherever the host delivers what it waits for.
#+(and rontolisp-component (not rontolisp-one-thread))
(defun rontolisp::%java-thread-pump ()
  (if (null rontolisp::%java-pumping)
      (let ((task (rontolisp::%task-swap nil)) (going t) (turns 0) (since nil))
        (setq rontolisp::%java-pumping t)
        (setq rontolisp::%java-host (rontolisp::%java-holder-of task))
        (while going
          (let ((soonest (rontolisp::%java-thread-due)))
            (cond ((and (eq rontolisp::%java-host rontolisp::%java-top)
                        (not
                         (or (> rontolisp::%java-live 0)
                             rontolisp::%java-serving)))
                   (setq going nil))
                  ((not (rontolisp::%java-thread-next))
                   (setq going nil)
                   (rontolisp::%java-thread-timed soonest))
                  ((and
                    (or rontolisp::%java-serving (> rontolisp::%java-waits 0))
                    rontolisp::%java-host (> (setq turns (+ turns 1)) 64))
                   (setq turns 0)
                   (cond ((null since) (setq since (%nano-time)))
                         ((> (- (%nano-time) since) 10000000)
                          (setq going nil)
                          (rontolisp::%java-thread-timed soonest)
                          #+rontolisp-java-wait
                          (if (or (null rontolisp::%java-napping)
                                  (aref rontolisp::%java-napping 8))
                              (rontolisp::%java-thread-nap
                               rontolisp::%java-host))))))))
        (setq rontolisp::%java-host nil)
        (setq rontolisp::%java-pumping nil)
        (rontolisp::%task-swap task)
        (let ((rung rontolisp::%java-rung))
          (setq rontolisp::%java-rung nil)
          (while rung
            (rontolisp::%future-settle (car rung) nil)
            (setq rung (cdr rung))))))
  nil)

;; One thread: what the host delivers where no thread is on the stack -- a request, a
;; timer, the bell of an exchange another request answered -- reaches the holders as it
;; does above, and the threads that can go on then run, each to its end, until none is
;; left. Those that rest are woken at their time: in hand, by a timer of the host's on
;; the holder whose task runs them.

;; The threads resting whose time has come are woken; the soonest time one rests until
;; is answered, nil for none.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-rest-due ()
  (let ((soonest nil) (now (%nano-time)) (resting rontolisp::%java-resting))
    (while resting
      (let* ((carrier (car resting))
             (record (rontolisp::%java-carrier-turn carrier))
             (time (aref record 1)))
        (if (and time (not (aref record 2)))
            (if (<= time now)
                (rontolisp::%java-thread-ready carrier)
                (if (or (null soonest) (< time soonest)) (setq soonest time)))))
      (setq resting (cdr resting)))
    soonest))

#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-thread-pump ()
  (if (null rontolisp::%java-pumping)
      (let ((task (rontolisp::%task-swap nil)) (going t) (soonest nil))
        (setq rontolisp::%java-pumping t)
        (setq rontolisp::%java-host (rontolisp::%java-holder-of task))
        (setq rontolisp::%java-patience (+ (%nano-time) 30000000000))
        (while going
          (if rontolisp::%java-resting
              (setq soonest (rontolisp::%java-rest-due)))
          (setq going
                (rontolisp::%java-thread-run-above
                 (function rontolisp::%java-ended) nil)))
        (rontolisp::%java-thread-timed soonest)
        (setq rontolisp::%java-host nil)
        (setq rontolisp::%java-pumping nil)
        (rontolisp::%task-swap task)
        (let ((rung rontolisp::%java-rung))
          (setq rontolisp::%java-rung nil)
          (while rung
            (rontolisp::%future-settle (car rung) nil)
            (setq rung (cdr rung))))))
  nil)

;; The end of the program: the threads take their turns, and where none can go on
;; the program waits in the host for the timer or the reply one waits for, until
;; those that are no daemons have ended. A program serving returns to its host
;; instead, which calls it for each request: what its start held is no longer
;; delivered.
#+(and rontolisp-component (not rontolisp-one-thread))
(defun rontolisp::%java-thread-finish ()
  (let ((going t) (top rontolisp::%java-top))
    (while going
      (rontolisp::%java-thread-pump)
      (cond ((not (or (> rontolisp::%java-live 0) rontolisp::%java-serving))
             (setq going nil))
            (rontolisp::%java-serving
             (%aset top 8 t)
             (setq going nil))
            ((rontolisp::%java-carrying top)
             (rontolisp::%future-force (rontolisp::%java-bell top)))
            (t (rontolisp::%java-stuck))))))

;; What a thread writes of a condition it left uncaught, after its name: a thrown
;; object as TRACE answers it -- with its causes and what it suppressed -- any other
;; condition as the exception it is.
(defun rontolisp::%java-traced-text (condition trace)
  (let ((thrown (rontolisp::%java-thrown condition)))
    (if thrown
        (funcall trace thrown)
        (rontolisp::%java-thrown-text condition))))

;; What the main thread left uncaught: a handler or group that takes it writes it; only
;; a condition no handler took is written here, as a JDK writes it but the frames.
#+rontolisp-java-groups
(defun rontolisp::%java-report-main (condition trace)
  (if (rontolisp::%java-dispatch-main condition)
      nil
      (%warn
       (%string-concat "Exception in thread \"main\" "
                       (rontolisp::%java-traced-text condition trace)))))

;; The entry of a program that starts threads: what MAIN leaves uncaught is what a JDK
;; writes of it but the frames (TRACE), the thread the program started on ends (FINISH,
;; on its Thread object when the program asked for one), the threads that are no
;; daemons end, and the status is 1 when MAIN left something uncaught. On one thread
;; (--optimize=closed) as on the host's: the threads started run where MAIN ends.
#+(or (not rontolisp-wasm) rontolisp-one-thread)
(defun rontolisp::%java-thread-main (main finish trace)
  (let ((failed nil))
    (handler-case (funcall main)
      (error (condition)
        (finish-output)
        #+rontolisp-java-groups (rontolisp::%java-report-main condition trace)
        #-rontolisp-java-groups
        (%warn
         (%string-concat "Exception in thread \"main\" "
                         (rontolisp::%java-traced-text condition trace)))
        (setq failed t)))
    (let ((thread (rontolisp::%java-thread-current)))
      (if thread (funcall finish thread)))
    (rontolisp::%java-thread-finish)
    (if failed
        (progn
          (finish-output)
          (finish-output *error-output*)
          (%host-exit 1)))))

;; The entry of a program that starts threads and registered something for its end --
;; a shutdown hook, a file to delete: as rontolisp::%java-thread-main, with END called
;; once the threads that are no daemons have ended, before the status.
#-rontolisp-wasm
(defun rontolisp::%java-thread-ending (main finish trace end)
  (let ((failed nil))
    (handler-case (funcall main)
      (error (condition)
        (finish-output)
        #+rontolisp-java-groups (rontolisp::%java-report-main condition trace)
        #-rontolisp-java-groups
        (%warn
         (%string-concat "Exception in thread \"main\" "
                         (rontolisp::%java-traced-text condition trace)))
        (setq failed t)))
    (let ((thread (rontolisp::%java-thread-current)))
      (if thread (funcall finish thread)))
    (rontolisp::%java-thread-finish)
    (funcall end)
    (if failed
        (progn
          (finish-output)
          (finish-output *error-output*)
          (%host-exit 1)))))

;; Wasm: the thread the program started on is a body as the others are; where it
;; cannot go on, and at its end, the threads take their turns.
#+rontolisp-wasm (defvar rontolisp::%java-failed nil)

#+rontolisp-wasm
(rontolisp:async-defun rontolisp::%java-thread-first (main finish trace)
  (unwind-protect (progn
                    (handler-case (rontolisp:await (funcall main))
                      (error (condition)
                        (finish-output)
                        #+rontolisp-java-groups
                        (rontolisp::%java-report-main condition trace)
                        #-rontolisp-java-groups
                        (%warn
                         (%string-concat "Exception in thread \"main\" "
                          (rontolisp::%java-traced-text condition trace)))
                        (setq rontolisp::%java-failed t)))
                    (let ((thread (rontolisp::%java-thread-current)))
                      (if thread (rontolisp:await (funcall finish thread)))))
    (setq rontolisp::%java-live (- rontolisp::%java-live 1))))

#+(and rontolisp-wasm (not rontolisp-one-thread))
(defun rontolisp::%java-thread-main (main finish trace)
  (setq rontolisp::%java-live 1)
  (rontolisp::%java-self)
  ;; what main asks of the host before it first waits is held by the program's start
  #+rontolisp-component (setq rontolisp::%java-host rontolisp::%java-top)
  (rontolisp::%java-thread-first main finish trace)
  #+rontolisp-component (setq rontolisp::%java-host nil)
  (rontolisp::%java-thread-finish)
  (if rontolisp::%java-failed
      (progn
        (finish-output)
        (finish-output *error-output*)
        (%host-exit 1))))

;; One thread: END runs where the threads started have ended, on the thread the program
;; started on; not while a server goes on serving.
#+rontolisp-one-thread
(defun rontolisp::%java-thread-ending (main finish trace end)
  (let ((failed nil))
    (handler-case (funcall main)
      (error (condition)
        (finish-output)
        #+rontolisp-java-groups (rontolisp::%java-report-main condition trace)
        #-rontolisp-java-groups
        (%warn
         (%string-concat "Exception in thread \"main\" "
                         (rontolisp::%java-traced-text condition trace)))
        (setq failed t)))
    (let ((thread (rontolisp::%java-thread-current)))
      (if thread (funcall finish thread)))
    (rontolisp::%java-thread-finish)
    (if (not rontolisp::%java-serving)
        (progn
          (funcall end)
          (rontolisp::%java-thread-finish)))
    (if failed
        (progn
          (finish-output)
          (finish-output *error-output*)
          (%host-exit 1)))))

;; END is a body the threads take turns with, on the carrier of the thread the program
;; started on, so that it can wait for the hooks; not while a server goes on serving.
#+(and rontolisp-wasm (not rontolisp-one-thread))
(defun rontolisp::%java-thread-ending (main finish trace end)
  (setq rontolisp::%java-live 1)
  (let ((carrier (rontolisp::%java-self)))
    #+rontolisp-component (setq rontolisp::%java-host rontolisp::%java-top)
    (rontolisp::%java-thread-first main finish trace)
    #+rontolisp-component (setq rontolisp::%java-host nil)
    (rontolisp::%java-thread-finish)
    (if (not rontolisp::%java-serving)
        (progn
          (rontolisp::%java-thread-start carrier nil end)
          (rontolisp::%java-thread-finish))))
  (if rontolisp::%java-failed
      (progn
        (finish-output)
        (finish-output *error-output*)
        (%host-exit 1))))

;; The monitor of an object, made when it has none.
#-rontolisp-wasm
(defun rontolisp::%java-monitor (object)
  (rontolisp:mutex-acquire rontolisp::%java-guard)
  (if (null rontolisp::%java-monitors)
      (setq rontolisp::%java-monitors (make-hash-table :test 'eq)))
  (let ((monitor (gethash object rontolisp::%java-monitors)))
    (if (null monitor)
        (progn
          (setq monitor
                (rontolisp::%java-monitor-new (rontolisp:make-mutex) object))
          (setf (gethash object rontolisp::%java-monitors) monitor)
          (setq rontolisp::%java-monitors-held
                (+ rontolisp::%java-monitors-held 1))))
    (rontolisp:mutex-release rontolisp::%java-guard)
    monitor))

;; The monitor of an object when the thread holds it, else nil.
#-rontolisp-wasm
(defun rontolisp::%java-monitor-owned (object carrier)
  (if (null object) (rontolisp::%java-npe))
  (rontolisp:mutex-acquire rontolisp::%java-guard)
  (let ((monitor
         (if rontolisp::%java-monitors
             (gethash object rontolisp::%java-monitors)
             nil)))
    (rontolisp:mutex-release rontolisp::%java-guard)
    (if (and monitor (eq (rontolisp::%java-monitor-owner monitor) carrier))
        monitor
        nil)))

;; Wasm: whether the thread is the one holding the object's monitor.
#+rontolisp-wasm
(defun rontolisp::%java-monitor-owned (object carrier)
  (eq (rontolisp::%java-monitor-holder object) carrier))

(defun rontolisp::%java-monitor-held (object)
  (if (rontolisp::%java-monitor-owned object (rontolisp::%java-self)) t nil))

;; The monitor of an object for a thread about to enter it: the one the thread entered
;; last when that is the object's, which a thread taking one lock again and again finds
;; with no look in the table. A null is the language's exception.
#-rontolisp-wasm
(defun rontolisp::%java-monitor-of (object carrier)
  (if (null object) (rontolisp::%java-npe))
  (let ((last (rontolisp::%java-carrier-monitor carrier)))
    (if (and last (eq (rontolisp::%java-monitor-object last) object))
        last
        (let ((monitor (rontolisp::%java-monitor object)))
          (setf (rontolisp::%java-carrier-monitor carrier) monitor)
          monitor))))

;; synchronized: the monitor entered, which the exit takes. A monitor that left the
;; table while the thread waited for it, or since the thread entered it last, is no
;; longer the object's: found so under the monitor's own mutex, where it was said.
#-rontolisp-wasm
(defun rontolisp::%java-monitor-enter (object)
  (let ((carrier (rontolisp::%java-self)))
    (let ((monitor (rontolisp::%java-monitor-of object carrier)))
      ;; a thread that finds the monitor another's says so while it waits for it
      (let ((owner (rontolisp::%java-monitor-owner monitor)))
        (if (and owner (not (eq owner carrier)))
            (progn
              (setf (rontolisp::%java-carrier-blocked carrier) t)
              (rontolisp:mutex-acquire (rontolisp::%java-monitor-mutex monitor))
              (setf (rontolisp::%java-carrier-blocked carrier) nil))
            (rontolisp:mutex-acquire (rontolisp::%java-monitor-mutex monitor))))
      (while (null (rontolisp::%java-monitor-object monitor))
        (rontolisp:mutex-release (rontolisp::%java-monitor-mutex monitor))
        (setq monitor (rontolisp::%java-monitor object))
        (setf (rontolisp::%java-carrier-monitor carrier) monitor)
        (rontolisp:mutex-acquire (rontolisp::%java-monitor-mutex monitor)))
      (setf (rontolisp::%java-monitor-owner monitor) carrier)
      (let ((count (rontolisp::%java-monitor-count monitor)))
        (declare (type (signed-byte 31) count))
        (setf (rontolisp::%java-monitor-count monitor) (+ count 1)))
      monitor)))

;; Wasm: the thread holding an object's monitor, nil for none. A null is the language's
;; exception.
#+rontolisp-wasm
(defun rontolisp::%java-monitor-holder (object)
  (if (null object) (rontolisp::%java-npe))
  (let ((holds rontolisp::%java-holds))
    (while (and holds (not (eq (car (car holds)) object)))
      (setq holds (cdr holds)))
    (cdr (car holds))))

;; Takes an object's monitor for the thread unless another holds it: the object, which
;; the exit takes, or nil.
#+rontolisp-wasm
(defun rontolisp::%java-monitor-taken (object)
  (let ((holder (rontolisp::%java-monitor-holder object))
        (carrier (rontolisp::%java-self)))
    (if (or (null holder) (eq holder carrier))
        (progn
          (setq rontolisp::%java-holds
                (cons (cons object carrier) rontolisp::%java-holds))
          object)
        nil)))

;; The entry of a monitor no suspended thread can hold -- no thread waits in a region
;; of its lock but for the lock itself --, entered for a loop's turn in it or for what
;; asks who holds it: the monitor is free or the thread's own. On one thread it is one a
;; thread below may hold.
#+rontolisp-wasm
(defun rontolisp::%java-monitor-enter (object)
  (or (rontolisp::%java-monitor-taken object) (rontolisp::%java-unforeseen)))

;; The entry of a monitor a suspended thread may hold: the object, or the future of the
;; thread's wait for it.
#+rontolisp-wasm
(defun rontolisp::%java-suspending-enter (object)
  (or (rontolisp::%java-monitor-taken object)
      (rontolisp::%java-suspending-claim object)))

;; The thread waits among those the last exit of the monitor lets go on until none
;; holds it. An interrupt does not end that wait.
#+rontolisp-wasm
(rontolisp:async-defun rontolisp::%java-suspending-claim (object)
  (let* ((carrier (rontolisp::%java-self)) (entry (cons object carrier)))
    (setq rontolisp::%java-entering (cons entry rontolisp::%java-entering))
    (while (rontolisp::%java-monitor-holder object)
      (rontolisp:await (rontolisp::%java-thread-park carrier nil)))
    (setq rontolisp::%java-entering (remove entry rontolisp::%java-entering))
    (setq rontolisp::%java-holds (cons entry rontolisp::%java-holds))
    object))

;; Leaves a monitor once: the threads waiting to enter one its thread left for the last
;; time can go on. Threads take turns in their regions, so the entry need not be the
;; last one.
#+rontolisp-wasm
(defun rontolisp::%java-monitor-exit (object)
  (let ((holds rontolisp::%java-holds) (before nil))
    (while (and holds (not (eq (car (car holds)) object)))
      (setq before holds)
      (setq holds (cdr holds)))
    (if before
        (rplacd before (cdr holds))
        (setq rontolisp::%java-holds (cdr holds))))
  #-rontolisp-one-thread
  (if (and rontolisp::%java-entering
           (null (rontolisp::%java-monitor-holder object)))
      (let ((waiting rontolisp::%java-entering))
        (while waiting
          (if (eq (car (car waiting)) object)
              (rontolisp::%java-thread-ready (cdr (car waiting))))
          (setq waiting (cdr waiting)))))
  nil)

;; A table grown large keeps no monitor that nothing holds and nothing waits in: an
;; object locked once is not kept for ever. Said under the monitor's own mutex, which a
;; thread that found the monitor earlier takes before it reads it.
#-rontolisp-wasm
(defun rontolisp::%java-monitor-exit (monitor)
  (let ((count (rontolisp::%java-monitor-count monitor)))
    (declare (type (signed-byte 31) count))
    (setq count (- count 1))
    (setf (rontolisp::%java-monitor-count monitor) count)
    (if (= count 0)
        (progn
          (setf (rontolisp::%java-monitor-owner monitor) nil)
          (if (and (eql (rontolisp::%java-monitor-in-wait monitor) 0)
               (> (the (signed-byte 31) rontolisp::%java-monitors-held) 4096))
              (progn
                (rontolisp:mutex-acquire rontolisp::%java-guard)
                (remhash (rontolisp::%java-monitor-object monitor)
                         rontolisp::%java-monitors)
                (setf (rontolisp::%java-monitor-object monitor) nil)
                (setq rontolisp::%java-monitors-held
                      (- rontolisp::%java-monitors-held 1))
                (rontolisp:mutex-release rontolisp::%java-guard))))))
  (rontolisp:mutex-release (rontolisp::%java-monitor-mutex monitor)))

;; One thread: what is left of an entry whose hold nothing can find -- no thread waits
;; in the region and nothing asks there who holds the monitor (java/JavaMonitors) --: a
;; monitor a thread below holds ends the program.
#+rontolisp-one-thread
(defun rontolisp::%java-monitor-pass (object)
  (let ((holder (rontolisp::%java-monitor-holder object)))
    (if (and holder (not (eq holder (rontolisp::%java-self))))
        (rontolisp::%java-unforeseen))))

;; One more thread in wait(), or one fewer.
#-rontolisp-wasm
(defun rontolisp::%java-monitor-in-wait-by (monitor by)
  (setf (rontolisp::%java-monitor-in-wait monitor)
        (+ (rontolisp::%java-monitor-in-wait monitor) by)))

;; Object.wait of an object whose monitor the thread holds: whether it was interrupted,
;; nil when it was notified or its time is up. Every hold is given up while it waits and
;; taken again before it goes on.
#-rontolisp-wasm
(defun rontolisp::%java-monitor-wait (object millis)
  (declare (optimize (speed 0)))
  (let* ((carrier (rontolisp::%java-self))
         (monitor (rontolisp::%java-monitor-owned object carrier)))
    (if (rontolisp::%java-thread-interrupted carrier t)
        t
        (let ((count (rontolisp::%java-monitor-count monitor))
              (ticket (cons carrier nil)))
          (setf (rontolisp::%java-monitor-waiters monitor)
           (append (rontolisp::%java-monitor-waiters monitor) (list ticket)))
          (setf (rontolisp::%java-monitor-owner monitor) nil)
          (setf (rontolisp::%java-monitor-count monitor) 0)
          (rontolisp::%java-monitor-in-wait-by monitor 1)
          (rontolisp::%java-monitor-waiting monitor carrier ticket count
           (if (> millis 0) (* millis 1000000) nil))
          (rontolisp::%java-monitor-in-wait-by monitor -1)
          (setf (rontolisp::%java-monitor-owner monitor) carrier)
          (setf (rontolisp::%java-monitor-count monitor) count)
          (if (cdr ticket)
              nil
              (progn
                (setf (rontolisp::%java-monitor-waiters monitor)
                 (remove ticket (rontolisp::%java-monitor-waiters monitor)))
                (rontolisp::%java-thread-interrupted carrier t)))))))

#-rontolisp-wasm
(defun rontolisp::%java-monitor-waiting (monitor carrier ticket count nanos)
  (let ((i 0))
    (while (< i count)
      (rontolisp:mutex-release (rontolisp::%java-monitor-mutex monitor))
      (setq i (+ i 1))))
  (rontolisp::%java-park carrier ticket nanos)
  ;; finding the monitor another's blocks it as an entry does
  (setf (rontolisp::%java-carrier-blocked carrier)
        (rontolisp::%java-monitor-owner monitor))
  (let ((i 0))
    (while (< i count)
      (rontolisp:mutex-acquire (rontolisp::%java-monitor-mutex monitor))
      (setq i (+ i 1))))
  (setf (rontolisp::%java-carrier-blocked carrier) nil))

;; Wasm: the threads in wait() nothing notified yet, (object carrier . notified), the
;; first to wait first. A wait asks nothing of the object's monitor but to give up what
;; the thread holds of it, so it is the same where the monitor was not entered.
#+rontolisp-wasm (defvar rontolisp::%java-waiting nil)

;; The thread joins them: its entry, the cdr the ticket a notify takes.
#+rontolisp-wasm
(defun rontolisp::%java-waits-on (object carrier)
  (let ((entry (cons object (cons carrier nil))))
    (setq rontolisp::%java-waiting
          (append rontolisp::%java-waiting (list entry)))
    entry))

;; The wait of ENTRY is over: whether an interrupt ended it, which is spent.
#+rontolisp-wasm
(defun rontolisp::%java-waited (entry carrier)
  (declare (optimize (speed 0)))
  (if (cdr (cdr entry))
      nil
      (progn
        (setq rontolisp::%java-waiting (remove entry rontolisp::%java-waiting))
        (rontolisp::%java-thread-interrupted carrier t))))

;; Object.wait of a program that starts no thread, whose one thread nothing can notify,
;; and of one whose threads run where another waits.
#+rontolisp-wasm
(defun rontolisp::%java-monitor-wait (object millis)
  (declare (optimize (speed 0)))
  (let ((carrier (rontolisp::%java-self)))
    (if (rontolisp::%java-thread-interrupted carrier t)
        t
        (let ((entry (rontolisp::%java-waits-on object carrier))
              #+rontolisp-java-monitors
              (given (rontolisp::%java-monitor-given object carrier)))
          (rontolisp::%java-thread-wait carrier (cdr entry)
           (if (> millis 0) (+ (%nano-time) (* millis 1000000)) nil))
          #+rontolisp-java-monitors
          (while given
            (rontolisp::%java-monitor-enter object)
            (setq given (cdr given)))
          (rontolisp::%java-waited entry carrier)))))

;; What the thread holds of an object's monitor given up: a list as long as its entries,
;; nil for a monitor it did not enter.
#+(and rontolisp-wasm rontolisp-java-monitors)
(defun rontolisp::%java-monitor-given (object carrier)
  (let ((given nil))
    (while (rontolisp::%java-monitor-owned object carrier)
      (rontolisp::%java-monitor-exit object)
      (setq given (cons t given)))
    given))

;; Object.wait of a program that starts threads: the thread is suspended while it waits
;; and while a suspended thread holds the monitor after.
#+rontolisp-wasm
(rontolisp:async-defun rontolisp::%java-suspending-wait (object millis)
  (setq rontolisp::%java-pausing
        #-rontolisp-component (function rontolisp::%java-sleep-until)
        #+rontolisp-component (function rontolisp::%java-thread-arm))
  (let ((carrier (rontolisp::%java-self)))
    (if (rontolisp::%java-thread-interrupted carrier t)
        t
        (let ((entry (rontolisp::%java-waits-on object carrier))
              #+rontolisp-java-monitors
              (given (rontolisp::%java-monitor-given object carrier)))
          (rontolisp:await
           (rontolisp::%java-suspending-park carrier (cdr entry)
            (if (> millis 0) (+ (%nano-time) (* millis 1000000)) nil)))
          #+rontolisp-java-monitors
          (while given
            (rontolisp:await (rontolisp::%java-suspending-enter object))
            (setq given (cdr given)))
          (rontolisp::%java-waited entry carrier)))))

;; Object.notify and notifyAll of an object whose monitor the thread holds: the oldest
;; waiter, or every one, goes on once the monitor is left.
#-rontolisp-wasm
(defun rontolisp::%java-monitor-notify (object all)
  (let ((monitor
         (rontolisp::%java-monitor-owned object (rontolisp::%java-self)))
        (going t))
    (while (and going (rontolisp::%java-monitor-waiters monitor))
      (let ((ticket (car (rontolisp::%java-monitor-waiters monitor))))
        (setf (rontolisp::%java-monitor-waiters monitor)
              (cdr (rontolisp::%java-monitor-waiters monitor)))
        (rontolisp::%java-unpark (car ticket) ticket nil))
      (if (not all) (setq going nil)))
    nil))

#+rontolisp-wasm
(defun rontolisp::%java-monitor-notify (object all)
  (let ((waiting rontolisp::%java-waiting) (before nil))
    (while waiting
      (let ((entry (car waiting)) (after (cdr waiting)))
        (if (eq (car entry) object)
            (progn
              (if before
                  (rplacd before after)
                  (setq rontolisp::%java-waiting after))
              (rontolisp::%java-unpark (car (cdr entry)) (cdr entry) nil)
              (if (not all) (setq after nil)))
            (setq before waiting))
        (setq waiting after)))
    nil))

;; --- java.net.http ----------------------------------------------------------------

;; The client is Java source (rontolisp.internal.Http) over rontolisp:fetch, which the
;; lowered program itself calls, so every transport fetch has carries it and none is
;; new (.kb/fetch-http.md). An exchange is a vector holding the future fetch answered,
;; or the text of what it refused at the call: the future is never a value of the
;; program, since a function a thread is suspended in answers through an await, which
;; would wait for a future handed back bare.

;; The request fields as fetch takes them, from an array of names and values in turn.
(defun rontolisp::%java-http-fields (flat)
  (let ((fields nil) (i (- (length flat) 2)))
    (declare (type (signed-byte 31) i))
    (while (>= i 0)
      (setq fields (cons (cons (aref flat i) (aref flat (+ i 1))) fields))
      (setq i (- i 2)))
    fields))

;; The next chunk of a reply's body, nil at its end: a read whose chunk is in flight
;; settles to the future of it, which is waited for in turn.
(defun rontolisp::%java-http-chunk (body)
  (let ((chunk (rontolisp::%future-force (rontolisp:stream-read body))))
    (while (rontolisp:futurep chunk)
      (setq chunk (rontolisp::%future-force chunk)))
    chunk))

;; A reply all of whose body is in, #(status fields octets): the fields an array of
;; names and values in turn, as fetch lists them; the chunks the newest first.
(defun rontolisp::%java-http-answered (reply chunks total)
  (let ((flat nil))
    (dolist (field (getf reply :headers))
      (setq flat (cons (cdr field) (cons (car field) flat))))
    (vector (getf reply :status) (coerce (reverse flat) 'vector)
            (if chunks
                (rontolisp::%octets-join (reverse chunks) total)
                (make-array 0 :element-type '(unsigned-byte 8))))))

;; The reply of an exchange once all of it is in, or the text of what failed: the
;; request refused at the call, the transport, the transfer.
#-(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-http-reply (exchange)
  (if (stringp exchange)
      exchange
      (handler-case (let* ((reply (rontolisp::%future-force (aref exchange 0)))
                           (body (getf reply :body))
                           (chunks nil)
                           (total 0)
                           (reading t))
                      (while reading
                        (let ((chunk (rontolisp::%java-http-chunk body)))
                          (if (null chunk)
                              (setq reading nil)
                              (progn
                                (setq total (+ total (length chunk)))
                                (setq chunks (cons chunk chunks))))))
                      (rontolisp::%java-http-answered reply chunks total))
        (error (condition) (princ-to-string condition)))))

;; The exchange of a request sent, around the future fetch answered.
(defun rontolisp::%java-http-exchange (future) (vector future))

;; One thread of a component: a thread waits for its reply on its own stack, the threads
;; started running above that wait first, and the instance takes no other request
;; meanwhile (.kb/java-frontend.md, "One thread of a component"). What a request starts
;; -- its call, the reads of its body -- joins the waitable-set every wait on the stack
;; waits on (rontolisp::%java-wait-set), never the task's: a wait there would take an
;; event of the task's own reads.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-in-wait-set (thunk)
  (let ((set (rontolisp::%wait-set-swap rontolisp::%java-wait-set)))
    (unwind-protect (funcall thunk)
      (setq rontolisp::%java-wait-set (rontolisp::%wait-set-swap set)))))

;; The replies waited for on the stack, the innermost first, each #(future since): what
;; the wait is for now -- the head, a chunk of the body --, and when it first found a
;; thread below that could go on, nil before.
#+(and rontolisp-component rontolisp-one-thread)
(defvar rontolisp::%java-replying nil)

;; A future settled once one of FUTURES has, fulfilled or rejected.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-first (futures)
  (let ((first (rontolisp::%future-new)))
    (while futures
      (rontolisp::%java-first-arm first (car futures))
      (setq futures (cdr futures)))
    first))

#+(and rontolisp-component rontolisp-one-thread)
(rontolisp:async-defun rontolisp::%java-first-arm (first future)
  (handler-case (rontolisp:await future) (condition () nil))
  (rontolisp::%future-settle first t))

;; The sooner of two times, nil for none.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-sooner (one other)
  (cond ((null one) other) ((null other) one) ((< one other) one) (t other)))

;; A reply that would hold back a thread below which could go on for longer: it may
;; wait for what that thread does next, which comes after it.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-held-back ()
  (rontolisp::%java-refused
   "a thread waited thirty seconds for a reply while a thread below it, which cannot go on before this one has ended, could: --optimize=closed runs a started thread to its end where another waits, so the experimental Java subset ends the program here"))

;; The value of FUTURE, a step of the reply RECORD is for, once it has settled. The
;; threads started run above the wait first, and one resting whose time comes goes on
;; there; else the thread waits in the host until the step settles, a reply below comes,
;; a thread resting is due, or what bounds the wait passes -- a deadline below, whose
;; thread would go on there, the patience of a request's threads, thirty seconds from
;; where a thread below could go on --, which ends the program by name.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-reply-in (record future)
  (%aset record 0 future)
  (let ((ended (lambda () (rontolisp::%future-settled-p (aref record 0)))))
    (while (not (funcall ended))
      (if (not (rontolisp::%java-thread-run-above ended nil))
          (let ((resting
                 (if rontolisp::%java-resting (rontolisp::%java-rest-due) nil)))
            (if (null rontolisp::%java-started)
                (rontolisp::%java-reply-hold record resting))))))
  (rontolisp::%future-force future))

;; What bounds the wait of RECORD, RESTING the soonest time a thread resting waits for.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-reply-hold (record resting)
  (let ((now (%nano-time))
        (waits rontolisp::%java-waits)
        (below nil)
        (could nil))
    (rontolisp::%java-held-until now)
    (while waits
      (let ((wait (car waits)))
        (if (funcall (car wait)) (setq could t))
        (setq below (rontolisp::%java-sooner below (cdr wait))))
      (setq waits (cdr waits)))
    (if (and could (null (aref record 1))) (%aset record 1 now))
    (let ((back (and (aref record 1) (+ (aref record 1) 30000000000))))
      (cond ((and below (<= below now)) (rontolisp::%java-held-up))
            ((and back (<= back now)) (rontolisp::%java-held-back))
            (t (rontolisp::%java-reply-block record
                                             (rontolisp::%java-sooner
                                              (rontolisp::%java-sooner below
                                                                       resting)
                                              (rontolisp::%java-sooner back
                                               rontolisp::%java-patience))))))))

;; The host's timer of the last limit a wait for a reply had, (limit . future): the next
;; step with the same limit -- a chunk after the head, a reply after another -- waits for
;; it again, as no timer of the host's is withdrawn.
#+(and rontolisp-component rontolisp-one-thread)
(defvar rontolisp::%java-reply-timer nil)

;; Waits in the host until the step of RECORD has settled, one of a reply waited for
;; below has, or LIMIT, a time or nil, has passed.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-reply-block (record limit)
  (let ((set (rontolisp::%wait-set-swap rontolisp::%java-wait-set))
        (futures (list (aref record 0)))
        (replying rontolisp::%java-replying))
    (while replying
      (let ((step (aref (car replying) 0)))
        (if (and step (not (eq (car replying) record))
                 (not (rontolisp::%future-settled-p step)))
            (setq futures (cons step futures))))
      (setq replying (cdr replying)))
    (if limit
        (let ((timer rontolisp::%java-reply-timer))
          (if (not (and timer (eql (car timer) limit)))
              (let ((left (- limit (%nano-time))))
                (setq timer
                      (cons limit
                            (rontolisp:wait-for
                             (if (> left 0) (+ 1 (truncate left 1000000)) 0))))
                (setq rontolisp::%java-reply-timer timer)))
          (setq futures (cons (cdr timer) futures))))
    (handler-case (rontolisp::%future-force
                   (if (cdr futures)
                       (rontolisp::%java-first futures)
                       (car futures)))
      (condition () nil))
    (setq rontolisp::%java-wait-set (rontolisp::%wait-set-swap set))))

;; The reply read on the stack, each step waited for so.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-http-reply (exchange)
  (if (stringp exchange)
      exchange
      (let ((record (vector nil nil)))
        (setq rontolisp::%java-replying (cons record rontolisp::%java-replying))
        (unwind-protect (handler-case (let* ((reply
                                              (rontolisp::%java-reply-in record
                                               (aref exchange 0)))
                                             (body (getf reply :body))
                                             (chunks nil)
                                             (total 0)
                                             (reading t))
                                        (while reading
                                          (let ((chunk
                                                 (rontolisp::%java-reply-in
                                                  record
                                                  (rontolisp::%java-in-wait-set
                                                   (lambda ()
                                                     (rontolisp:stream-read
                                                      body))))))
                                            (while (rontolisp:futurep chunk)
                                              (setq chunk
                                                    (rontolisp::%java-reply-in
                                                     record chunk)))
                                            (if (null chunk)
                                                (setq reading nil)
                                                (progn
                                                  (setq total
                                                   (+ total (length chunk)))
                                                  (setq chunks
                                                        (cons chunk chunks))))))
                                        (rontolisp::%java-http-answered reply
                                                                        chunks
                                                                        total))
                          (error (condition) (princ-to-string condition)))
          (setq rontolisp::%java-replying
                (remove record rontolisp::%java-replying))))))

;; A thread of a program that starts threads on one stack, whose host's fetch answers
;; when it is asked (a reactor's, a browser page's): the threads that can go on take a
;; turn before the reply is waited for, and none goes on while it is.
#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native))
(defun rontolisp::%java-http-launched (future) (vector future))

#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native))
(rontolisp:async-defun rontolisp::%java-suspending-http-reply (exchange)
  (if (rontolisp::%java-thread-others)
      (rontolisp:await
       (rontolisp::%java-thread-queued (rontolisp::%java-self))))
  (rontolisp::%java-http-reply exchange))

;; A --native module: the runner reads each reply on a thread of its own, so a thread
;; waits for its reply among the others -- until the runner says the reply's transfer
;; has ended, all of it in or failed -- and where no thread can go on the scheduler
;; waits in the runner for a reply's end beside the sockets threads wait on and its
;; server's next request, until the soonest time a thread waits for
;; (rontolisp::%java-polling). The exchange is #(future reply): fetch hands over the
;; reply it started (rontolisp::%host-fetch-reply), which the thread asks about.
#+rontolisp-native
(defun rontolisp::%java-http-launched (future)
  (let ((reply rontolisp::%host-fetch-reply))
    (setq rontolisp::%host-fetch-reply nil)
    (vector future reply)))

;; The threads waiting for a reply, (carrier . reply), the first to wait first.
#+rontolisp-native (defvar rontolisp::%java-replies nil)

;; While a thread waits for a reply: the function that looks at the replies --
;; rontolisp::%java-reply-poll --, which the sockets' wait calls with no time once a
;; reply ended (rontolisp::%java-socket-poll), and which waits in the runner itself
;; while no thread waits for a socket.
#+rontolisp-native (defvar rontolisp::%java-replying nil)

#+rontolisp-native
(rontolisp:async-defun rontolisp::%java-suspending-http-reply (exchange)
  (let ((reply (if (stringp exchange) nil (aref exchange 1))))
    (if (and reply (eql (rontolisp::%host-fetch-ended reply) 0))
        (let ((entry (cons (rontolisp::%java-self) reply)))
          (setq rontolisp::%java-replies
                (append rontolisp::%java-replies (list entry)))
          (setq rontolisp::%java-replying
                (function rontolisp::%java-reply-poll))
          (if (null rontolisp::%java-polling)
              (setq rontolisp::%java-polling
                    (function rontolisp::%java-reply-poll)))
          ;; an interrupt wakes it, and leaves it waiting, as a JDK's send goes on
          (while (member entry rontolisp::%java-replies)
            (rontolisp:await (rontolisp::%java-thread-park (car entry) nil))))))
  (rontolisp::%java-http-reply exchange))

;; The threads whose reply has ended go on, once the runner says a reply ended since it
;; was last asked: whether one did.
#+rontolisp-native
(defun rontolisp::%java-replies-ended ()
  (if (eql (rontolisp::%host-fetch-replied) 0)
      nil
      (let ((went nil) (entries rontolisp::%java-replies))
        (while entries
          (let ((entry (car entries)))
            (if (not (eql (rontolisp::%host-fetch-ended (cdr entry)) 0))
                (progn
                  (setq rontolisp::%java-replies
                        (remove entry rontolisp::%java-replies))
                  (rontolisp::%java-thread-ready (car entry))
                  (setq went t))))
          (setq entries (cdr entries)))
        (if (null rontolisp::%java-replies)
            (progn
              (setq rontolisp::%java-replying nil)
              (if (eq rontolisp::%java-polling
                      (function rontolisp::%java-reply-poll))
                  (setq rontolisp::%java-polling nil))))
        went)))

;; Waits up to MILLIS (0: not at all, -1: no limit, nil: only looks) for a reply a
;; thread waits for to end, or for SERVER's next request; the threads whose reply ended
;; go on, and the answer is t once a reply ended, :request when the request came first.
#+rontolisp-native
(defun rontolisp::%java-reply-poll (millis server)
  (if (or (null millis) (and (eql millis 0) (null server)))
      (rontolisp::%java-replies-ended)
      ;; a count past 2^30 is no fixnum at an :s32 import, and traps
      (let ((at
             (rontolisp::%host-fetch-await (or server -1)
                                           (min millis 1073741823))))
        (cond ((eql at 1) :request)
              ((eql at 2)
               (rontolisp::%java-replies-ended)
               t)
              (t nil)))))

;; While a server runs (rontolisp::%java-serving): a function of no arguments that
;; takes a request that has arrived, waiting not at all, and answers t when it took
;; one -- set by the server's start (rontolisp::%java-http-turn) and nil once it
;; stopped, so a program without a server reaches nothing of the server's.
#+rontolisp-native (defvar rontolisp::%java-taking nil)

;; A --native module with a server started and no thread waiting for a socket or a
;; reply: the poller (rontolisp::%java-polling). Where no thread can go on it waits
;; in the runner for the server's next request, beside the replies a thread waits
;; for; at a thread's turn (no time, no server) it takes a request that has arrived --
;; its thread joins the line of threads that can go on, so the turning thread lets it
;; in -- and looks at the replies, as the reply poller does. A thread waiting for a
;; socket sets the socket poller as the poller instead; a served module
;; (rontolisp-java-served) takes requests in that wait's look and sets this poller
;; again once no socket is waited for (.kb/java-frontend.md, "A reply waited for among
;; the threads on --native").
#+rontolisp-native
(defun rontolisp::%java-server-poll (millis server)
  (cond
   ((and (eql millis 0) (null server))
    (let ((took
           (and rontolisp::%java-taking (funcall rontolisp::%java-taking))))
      (if rontolisp::%java-replying (funcall rontolisp::%java-replying 0 nil))
      took))
   (rontolisp::%java-replying (funcall rontolisp::%java-replying millis server))
   ;; a count past 2^30 is no fixnum at an :s32 import, and traps: the most
   ;; awaitRequest takes, past which the caller waits again
   ((eql 1
         (rontolisp::%http-serve-await server
          (if (< millis 0) 1073741823 (min millis 1073741823))))
    :request)
   (t nil)))

;; A component, a program whose threads take turns: the exchange is
;; #(future reply waiting), and its reply is read as the host delivers it, from the
;; request on, whatever the threads do meanwhile -- the reply once all of it is in,
;; or the text of what failed, then the threads waiting for it go on. The holder
;; the request was sent under holds it until then.
#+(and rontolisp-component (not rontolisp-one-thread))
(rontolisp:async-defun rontolisp::%java-http-awaited (future)
  (handler-case (let ((reply (rontolisp:await future)))
                  (let ((body (getf reply :body))
                        (chunks nil)
                        (total 0)
                        (reading t))
                    (while reading
                      (let ((chunk
                             (rontolisp:await (rontolisp:stream-read body))))
                        (if (null chunk)
                            (setq reading nil)
                            (progn
                              (setq total (+ total (length chunk)))
                              (setq chunks (cons chunk chunks))))))
                    (rontolisp::%java-http-answered reply chunks total)))
    (error (condition) (princ-to-string condition))))

#+(and rontolisp-component (not rontolisp-one-thread))
(rontolisp:async-defun rontolisp::%java-http-reading (exchange holder)
  (let ((reply
         (rontolisp:await (rontolisp::%java-http-awaited (aref exchange 0)))))
    (%aset exchange 1 reply)
    (if holder (rontolisp::%java-hold holder -1))
    (let ((waiting (aref exchange 2)))
      (%aset exchange 2 nil)
      (while waiting
        (rontolisp::%java-thread-ready (car waiting))
        (setq waiting (cdr waiting))))
    (rontolisp::%java-thread-pump)
    (if holder (rontolisp::%java-ring holder))
    nil))

#+(and rontolisp-component (not rontolisp-one-thread))
(defun rontolisp::%java-http-launched (future)
  (let ((exchange (vector future nil nil)) (holder rontolisp::%java-host))
    (if holder (rontolisp::%java-hold holder 1))
    (rontolisp::%java-http-reading exchange holder)
    exchange))

;; The thread waits for the reply among the threads that cannot go on.
#+(and rontolisp-component (not rontolisp-one-thread))
(rontolisp:async-defun rontolisp::%java-suspending-http-reply (exchange)
  (if (stringp exchange)
      exchange
      (let ((carrier (rontolisp::%java-self)))
        (while (null (aref exchange 1))
          (if (not (member carrier (aref exchange 2)))
              (%aset exchange 2 (cons carrier (aref exchange 2))))
          (rontolisp:await (rontolisp::%java-thread-park carrier nil)))
        (aref exchange 1))))

;; --- java.net.Socket and ServerSocket --------------------------------------------------

;; The program's own TCP sockets (rontolisp:tcp-*) as the library's
;; rontolisp.internal.Sockets reaches them. A socket is the handle the host answered,
;; and a call that fails answers the text of why -- the operator's words, then the
;; host's -- of which the Java makes the exception a JDK throws. A connect, an accept
;; and a read are where a thread waits: a host's thread blocks in them, and where the
;; threads of a program take turns on one stack the lowering calls the suspending
;; functions below instead (JavaResumable), which wait among the threads.

;; Why the host answered nil for a connect, a listen or an accept, in the words a JDK
;; reports the host's reason with; HOST where the name was not found. Only a
;; component answers nil: the other targets signal with the host's words.
#-rontolisp-component
(defun rontolisp::%java-socket-why (host) "no socket was made")

#+rontolisp-component
(defun rontolisp::%java-socket-why (host)
  (let ((code rontolisp::*sock-last-error*))
    (cond ((eq code :connection-refused) "Connection refused")
          ((eq code :address-in-use) "Address already in use")
          ((eq code :remote-unreachable) "No route to host")
          ((eq code :timeout) "Connection timed out")
          ((eq code :connection-reset) "Connection reset")
          ((eq code :connection-aborted) "Software caused connection abort")
          ((eq code :connection-broken) "Broken pipe")
          ((eq code :access-denied) "Permission denied")
          ((eq code :invalid-argument) "Invalid argument")
          ((eq code :address-not-bindable) "Cannot assign requested address")
          ((eq code :not-supported) "Operation not supported")
          ((eq code :connect-timed-out) "Connect timed out")
          ((eq code :closed) "Socket closed")
          ((or (eq code :name-unresolvable)
               (eq code :temporary-resolver-failure)
               (eq code :permanent-resolver-failure))
           (or host "no address"))
          (code (princ-to-string code))
          (t "no socket was made"))))

;; The text of a failure: what the operator SAID, HOST:PORT -- * for a nil HOST --
;; and WHY.
(defun rontolisp::%java-socket-said (said host port why)
  (%string-concat (%string-concat (%string-concat said (or host "*"))
                                  (%string-concat ":" (%decimal-piece port)))
                  (%string-concat ": " why)))

;; What a connect, a listen or a bind made, or, for a component's nil, the text of
;; why not.
(defun rontolisp::%java-socket-made (made said host port)
  (if made
      made
      (rontolisp::%java-socket-said said host port
                                    (rontolisp::%java-socket-why host))))

;; A socket not connected yet, bound to HOST:PORT for a PORT not below 0 -- every
;; interface for a nil HOST -- else not bound; or the text of why there is none.
(defun rontolisp::%java-socket-make (host port)
  (handler-case (rontolisp::%java-socket-made
                 (rontolisp::%tcp-socket host (if (< port 0) nil port))
                 "%tcp-socket: cannot bind to " host port)
    (error (condition) (princ-to-string condition))))

;; SOCKET connected to HOST:PORT -- a name the host looks up -- within MILLIS, 0 for
;; as long as the host's connect waits: the socket, or the text of why not.
#-(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-socket-connect (socket host port millis)
  (handler-case (rontolisp::%java-socket-made (rontolisp::%tcp-connect-socket
                                               socket host port
                                               (if (> millis 0) millis nil))
                                              "tcp-connect: cannot connect to "
                                              host port)
    (error (condition) (princ-to-string condition))))

;; A listener on HOST:PORT, on every interface for a nil HOST.
(defun rontolisp::%java-socket-listen (host port)
  (handler-case (rontolisp::%java-socket-made (rontolisp:tcp-listen port host)
                                              "tcp-listen: cannot listen on "
                                              host port)
    (error (condition) (princ-to-string condition))))

(defun rontolisp::%java-socket-accepted (made)
  (if made
      made
      (%string-concat "tcp-accept: " (rontolisp::%java-socket-why nil))))

;; The next connection LISTENER takes.
#-(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-socket-accept (listener)
  (handler-case (rontolisp::%java-socket-accepted
                 (rontolisp:tcp-accept listener))
    (error (condition) (princ-to-string condition))))

;; At least one byte of SOCKET into BYTES from START once one has come, then what
;; else has come, at most WANTED in all: the count, -1 at the end, or the text of
;; what failed. One read of the host's (rontolisp::%tcp-read-some).
#-(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-socket-read (socket bytes start wanted)
  (handler-case (let ((at
                       (rontolisp::%tcp-read-some socket bytes start
                                                  (+ start wanted) t)))
                  (if (= at start) -1 (- at start)))
    (error (condition) (princ-to-string condition))))

;; What has come of SOCKET with no wait: the count, or the text of what failed.
(defun rontolisp::%java-socket-take (socket bytes start wanted)
  (handler-case (- (rontolisp::%tcp-read-some socket bytes start
                                              (+ start wanted) nil) start)
    (error (condition) (princ-to-string condition))))

;; COUNT bytes of BYTES from START sent before it answers, as a JDK's socket sends
;; what it is given: nil, or the text of what failed.
(defun rontolisp::%java-socket-write (socket bytes start count)
  (handler-case (progn
                  (write-sequence
                   (the (simple-array (unsigned-byte 8) (*)) bytes) socket
                   :start start
                   :end (+ start count))
                  (force-output socket)
                  nil)
    (error (condition) (princ-to-string condition))))

;; Half of SOCKET ended, its output for a non-nil OUTPUT, else its input: nil, or
;; the text of what failed.
(defun rontolisp::%java-socket-shutdown (socket output)
  (handler-case (rontolisp::%tcp-shutdown socket output)
    (error (condition) (princ-to-string condition))))

;; OPTION of SOCKET given to the host, or a byte of urgent data sent
;; (LispNames.TCP_OPTION_INTERNAL): nil, or the text of what failed.
(defun rontolisp::%java-socket-option (socket option value)
  (handler-case (rontolisp::%tcp-option socket option value)
    (error (condition) (princ-to-string condition))))

;; The read deadline of SOCKET, or the accept deadline of a listener, in
;; milliseconds, 0 for none.
(defun rontolisp::%java-socket-deadline (socket millis)
  (handler-case (progn
                  (rontolisp:tcp-set-timeout socket
                                             (if (> millis 0) millis nil))
                  nil)
    (error (condition) (princ-to-string condition))))

(defun rontolisp::%java-socket-close (handle)
  (handler-case (close handle) (error (condition) nil))
  nil)

(defun rontolisp::%java-socket-local-port (handle)
  (or (handler-case (rontolisp:tcp-local-port handle) (error (condition) nil))
      -1))

(defun rontolisp::%java-socket-local-address (handle)
  (handler-case (rontolisp:tcp-local-address handle) (error (condition) nil)))

(defun rontolisp::%java-socket-peer-address (handle)
  (handler-case (rontolisp:tcp-peer-address handle) (error (condition) nil)))

(defun rontolisp::%java-socket-peer-port (handle)
  (or (handler-case (rontolisp:tcp-peer-port handle) (error (condition) nil))
      0))

;; --- java.net.InetAddress's lookups ---------------------------------------------------

;; The host's resolver as the library's rontolisp.internal.Names reaches it: the
;; addresses of NAME, a list of octet vectors, or the words of why it has none; the
;; name of an address, or nil; the host's own name and its addresses, a list, or the
;; words of why there is none. A Preview 1 module and a reactor have no resolver and
;; are told no name of their host.
#-(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native))
(defun rontolisp::%java-name-lookup (name) (rontolisp::%host-lookup name))

#-(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native))
(defun rontolisp::%java-name-of (octets) (rontolisp::%host-name-of octets))

#-(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native))
(defun rontolisp::%java-name-local () (rontolisp::%host-local))

#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native))
(defun rontolisp::%java-name-lookup (name)
  "no name is looked up by a Preview 1 module or a reactor: compile with --component or with --native")

#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native))
(defun rontolisp::%java-name-of (octets) nil)

#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native))
(defun rontolisp::%java-name-local ()
  "a Preview 1 module and a reactor are told no name of their host")

;; Preview 1, and a reactor without its host's sockets: no socket is made, so no
;; thread waits for one.
#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native) (not rontolisp-host-sockets))
(rontolisp:async-defun rontolisp::%java-suspending-socket-connect
    (socket host port millis)
  (rontolisp::%java-socket-connect socket host port millis))

#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native) (not rontolisp-host-sockets))
(rontolisp:async-defun rontolisp::%java-suspending-socket-accept (listener)
  (rontolisp::%java-socket-accept listener))

#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-native) (not rontolisp-host-sockets))
(rontolisp:async-defun rontolisp::%java-suspending-socket-read
    (socket bytes start wanted)
  (rontolisp::%java-socket-read socket bytes start wanted))

;; A --native module: every call of the runner's sockets blocks the module's one
;; thread, so a thread waits for a socket among the others -- until the runner says
;; the socket has something for a read or an accept (a byte, the peer's close, a
;; connection), that its connect has ended, or the thread's time limit has come --
;; and where no thread can go on the scheduler waits in the runner for any socket a
;; thread waits on, until the soonest time a thread waits for
;; (rontolisp::%java-polling). A connect begins with no wait and ends once the
;; socket can be written to. A reactor with its host's sockets (--host-sockets)
;; is the same program over the other host: the module is suspended in that wait,
;; and the host has something for it only then.

;; The threads waiting for a socket, (carrier . socket), the first to wait first.
#+(or rontolisp-native rontolisp-host-sockets)
(defvar rontolisp::%java-sockets nil)

;; Whether SOCKET has something for the thread, which waits among the others until it
;; has or DEADLINE, a time of %nano-time's or nil, has come: nil for the deadline.
#+(or rontolisp-native rontolisp-host-sockets)
(rontolisp:async-defun rontolisp::%java-socket-ready (socket &optional deadline)
  (if (rontolisp::%sock-wait (list socket) 0 nil)
      t
      (let ((entry (cons (rontolisp::%java-self) socket)))
        (setq rontolisp::%java-sockets
              (append rontolisp::%java-sockets (list entry)))
        (setq rontolisp::%java-polling (function rontolisp::%java-socket-poll))
        ;; an interrupt wakes it, and leaves it waiting, as a JDK's read goes on
        (while (and (member entry rontolisp::%java-sockets)
                    (or (null deadline) (< (%nano-time) deadline)))
          (rontolisp:await (rontolisp::%java-thread-park (car entry) deadline)))
        (if (member entry rontolisp::%java-sockets)
            (progn
              (setq rontolisp::%java-sockets
                    (remove entry rontolisp::%java-sockets))
              (if (null rontolisp::%java-sockets)
                  (setq rontolisp::%java-polling
                        #+(and rontolisp-native rontolisp-java-served)
                        (if rontolisp::%java-taking
                            (function rontolisp::%java-server-poll)
                            rontolisp::%java-replying)
                        #-(and rontolisp-native rontolisp-java-served)
                        #+rontolisp-native rontolisp::%java-replying
                        #-rontolisp-native nil))
              nil)
            t))))

;; The time MILLIS from now, nil for none.
#+(or rontolisp-native rontolisp-host-sockets)
(defun rontolisp::%java-socket-deadline-of (millis)
  (if (and millis (> millis 0)) (+ (%nano-time) (* millis 1000000)) nil))

;; Waits up to MILLIS (0: not at all, -1: no limit) for a socket a thread waits on to
;; have something, or for SERVER's next request -- on a --native module also for a
;; reply a thread waits for to end, whose threads then go on --; the thread waiting
;; longest on a socket that has goes on, and the answer is whether one had or a reply
;; ended, :request when the request came first. In a served --native module the look
;; takes a request that has arrived and the end hands over to the server poller while
;; a server runs.
#+(or rontolisp-native rontolisp-host-sockets)
(defun rontolisp::%java-socket-poll (millis server)
  (let* ((sockets (mapcar (function cdr) rontolisp::%java-sockets))
         #+(and rontolisp-native rontolisp-java-served)
         (took
          (if (and (eql millis 0) (null server) rontolisp::%java-taking)
              (funcall rontolisp::%java-taking)))
         (at
          (rontolisp::%sock-wait sockets millis server
                                 #+rontolisp-native rontolisp::%java-replying)))
    (cond ((null at)
           #+(and rontolisp-native rontolisp-java-served) took
           #-(and rontolisp-native rontolisp-java-served) nil)
          ((= at (length sockets)) :request)
          #+rontolisp-native
          ((> at (length sockets))
           (funcall rontolisp::%java-replying nil nil)
           t)
          (t (let ((entry (nth at rontolisp::%java-sockets)))
               (setq rontolisp::%java-sockets
                     (remove entry rontolisp::%java-sockets))
               (if (null rontolisp::%java-sockets)
                   (setq rontolisp::%java-polling
                         #+(and rontolisp-native rontolisp-java-served)
                         (if rontolisp::%java-taking
                             (function rontolisp::%java-server-poll)
                             rontolisp::%java-replying)
                         #-(and rontolisp-native rontolisp-java-served)
                         #+rontolisp-native rontolisp::%java-replying
                         #-rontolisp-native nil))
               (rontolisp::%java-thread-ready (car entry))
               t)))))

;; The connect of SOCKET begun with no wait: t once connected, nil while it goes on,
;; or the text of what failed.
#+(or rontolisp-native rontolisp-host-sockets)
(defun rontolisp::%java-socket-begin (socket host port)
  (handler-case (rontolisp::%sock-connect-begin socket host port)
    (error (condition) (princ-to-string condition))))

;; The connect of SOCKET ended once the socket can be written to: the socket, or the
;; text of what failed.
#+(or rontolisp-native rontolisp-host-sockets)
(defun rontolisp::%java-socket-end (socket host port)
  (handler-case (rontolisp::%sock-connect-end socket host port)
    (error (condition) (princ-to-string condition))))

#+(or rontolisp-native rontolisp-host-sockets)
(rontolisp:async-defun rontolisp::%java-suspending-socket-connect
    (socket host port millis)
  (let ((begun (rontolisp::%java-socket-begin socket host port)))
    (cond ((stringp begun) begun)
          (begun socket)
          ((rontolisp:await
            (rontolisp::%java-socket-ready socket
             (rontolisp::%java-socket-deadline-of millis)))
           (rontolisp::%java-socket-end socket host port))
          (t (rontolisp::%java-socket-said "tcp-connect: cannot connect to "
                                           host port "Connect timed out")))))

;; An accept waits among the threads for the listener's accept deadline at most.
#+(or rontolisp-native rontolisp-host-sockets)
(rontolisp:async-defun rontolisp::%java-suspending-socket-accept (listener)
  (if (rontolisp:await
       (rontolisp::%java-socket-ready listener
                                      (rontolisp::%java-socket-deadline-of
                                       (rontolisp::%sock-read-deadline
                                        listener))))
      (rontolisp::%java-socket-accept listener)
      "tcp-accept: Accept timed out"))

;; A read waits among the threads for the socket's read deadline at most.
#+(or rontolisp-native rontolisp-host-sockets)
(rontolisp:async-defun rontolisp::%java-suspending-socket-read
    (socket bytes start wanted)
  (if (rontolisp:await
       (rontolisp::%java-socket-ready socket
                                      (rontolisp::%java-socket-deadline-of
                                       (rontolisp::%sock-read-deadline
                                        socket))))
      (rontolisp::%java-socket-read socket bytes start wanted)
      "read-sequence: Read timed out"))

;; A component: what a thread waits for of the host on a socket -- a connect, an
;; accept, a read's first byte -- is the future sockets.lisp answers, which a frame of
;; its own awaits as a reply's is (rontolisp::%java-http-reading): it keeps what the
;; future came to in CELL, #(done value waiting), readies the threads waiting for it
;; and gives the threads their turns. The holder the wait began under holds it until
;; then.
#+(and rontolisp-component (not rontolisp-one-thread))
(rontolisp:async-defun rontolisp::%java-socket-awaited (future cell holder)
  (let ((value
         (handler-case (rontolisp:await future)
           (error (condition) (princ-to-string condition)))))
    (%aset cell 1 value)
    (%aset cell 0 t)
    (if holder (rontolisp::%java-hold holder -1))
    (let ((waiting (aref cell 2)))
      (%aset cell 2 nil)
      (while waiting
        (rontolisp::%java-thread-ready (car waiting))
        (setq waiting (cdr waiting))))
    (rontolisp::%java-thread-pump)
    (if holder (rontolisp::%java-ring holder))
    nil))

;; FUTURE's value, or the text of what it signalled; the thread waits for it among
;; the threads that cannot go on.
#+(and rontolisp-component (not rontolisp-one-thread))
(rontolisp:async-defun rontolisp::%java-socket-waited (future)
  (if (rontolisp::%future-settled-p future)
      (handler-case (rontolisp::%future-force future)
        (error (condition) (princ-to-string condition)))
      (let ((cell (vector nil nil nil))
            (holder rontolisp::%java-host)
            (carrier (rontolisp::%java-self)))
        (if holder (rontolisp::%java-hold holder 1))
        (rontolisp::%java-socket-awaited future cell holder)
        (while (null (aref cell 0))
          (if (not (member carrier (aref cell 2)))
              (%aset cell 2 (cons carrier (aref cell 2))))
          (rontolisp:await (rontolisp::%java-thread-park carrier nil)))
        (aref cell 1))))

;; Whether a read of SOCKET answers with no wait for the host: bytes are at hand, or
;; the probe failed, which the read reports.
#+(and rontolisp-component (not rontolisp-one-thread))
(defun rontolisp::%java-socket-at-hand (socket)
  (handler-case (listen socket) (error (condition) t)))

#+(and rontolisp-component (not rontolisp-one-thread))
(rontolisp:async-defun rontolisp::%java-suspending-socket-connect
    (socket host port millis)
  (let ((made
         (rontolisp:await
          (rontolisp::%java-socket-waited
           (rontolisp::%tcp-connect-socket-f socket host port
                                             (if (> millis 0) millis nil))))))
    (if (stringp made)
        made
        (rontolisp::%java-socket-made made "tcp-connect: cannot connect to "
                                      host port))))

#+(and rontolisp-component (not rontolisp-one-thread))
(rontolisp:async-defun rontolisp::%java-suspending-socket-accept (listener)
  (let ((made
         (rontolisp:await
          (rontolisp::%java-socket-waited
           (rontolisp::%tcp-accept-f listener)))))
    (if (stringp made) made (rontolisp::%java-socket-accepted made))))

#+(and rontolisp-component (not rontolisp-one-thread))
(rontolisp:async-defun rontolisp::%java-suspending-socket-read
    (socket bytes start wanted)
  (if (rontolisp::%java-socket-at-hand socket)
      (rontolisp::%java-socket-read socket bytes start wanted)
      (let ((first
             (rontolisp:await
              (rontolisp::%java-socket-waited
               (rontolisp::%read-byte-eof-future socket nil -1)))))
        (cond ((stringp first) first)
              ((< first 0) -1)
              (t
               (setf (aref bytes start) first)
               (let ((more
                      (rontolisp::%java-socket-take socket bytes (+ start 1)
                                                    (- wanted 1))))
                 (if (stringp more) more (+ 1 more))))))))

;; One thread of a component: a connect, an accept and a read's first byte are steps the
;; thread waits for on its own stack, as it waits for a reply's
;; (rontolisp::%java-reply-in): each started on the waitable-set the waits there wait on,
;; the threads started running above it first, and bounded as a reply's wait is. A limit
;; of the socket's own -- a connect's, a read's or an accept's deadline -- ends its step,
;; which sockets.lisp races against a timer of the host's. What else a socket asks of its
;; host the lowering asks in that set (JavaIntrinsics' hosted).

;; What the step THUNK starts came to, or the text of what it signalled.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-socket-waited (thunk)
  (let ((record (vector nil nil)))
    (setq rontolisp::%java-replying (cons record rontolisp::%java-replying))
    (unwind-protect (handler-case (rontolisp::%java-reply-in record
                                   (rontolisp::%java-in-wait-set thunk))
                      (error (condition) (princ-to-string condition)))
      (setq rontolisp::%java-replying
            (remove record rontolisp::%java-replying)))))

#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-socket-connect (socket host port millis)
  (let ((made
         (rontolisp::%java-socket-waited
          (lambda ()
            (rontolisp::%tcp-connect-socket-f socket host port
                                              (if (> millis 0) millis nil))))))
    (if (stringp made)
        made
        (rontolisp::%java-socket-made made "tcp-connect: cannot connect to "
                                      host port))))

#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-socket-accept (listener)
  (let ((made
         (rontolisp::%java-socket-waited
          (lambda () (rontolisp::%tcp-accept-f listener)))))
    (if (stringp made) made (rontolisp::%java-socket-accepted made))))

;; The first byte is the chunk's at hand, or the step waited for; what else has come
;; is taken with no wait.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-socket-read (socket bytes start wanted)
  (let ((first
         (rontolisp::%java-socket-waited
          (lambda () (rontolisp::%read-byte-eof-future socket nil -1)))))
    (cond ((stringp first) first)
          ((< first 0) -1)
          (t
           (setf (aref bytes start) first)
           (let ((more
                  (rontolisp::%java-in-wait-set
                   (lambda ()
                     (rontolisp::%java-socket-take socket bytes (+ start 1)
                                                   (- wanted 1))))))
             (if (stringp more) more (+ 1 more)))))))

;; --- com.sun.net.httpserver ---------------------------------------------------------

;; The server is Java source (rontolisp.internal.HttpServing) over the transport every
;; adapter serves through, rontolisp::%http-serve-begin, which the lowered program
;; itself calls (http-serve.lisp; .kb/http-server.md). The application it hands over
;; takes Clack's environment and answers Clack's DELAYED response, a function of the
;; transport's responder: an exchange answers through the responder where its handler
;; says so -- a whole response at once, or the head and then a writer of the body's
;; chunks, which a transport that can sends as they are written.

;; The request's facts, off the environment.
(defun rontolisp::%java-http-method (env) (%string (getf env :request-method)))

(defun rontolisp::%java-http-target (env) (getf env :request-uri))

(defun rontolisp::%java-http-protocol (env)
  (%string (getf env :server-protocol)))

;; The host and the port of the peer (LOCAL nil) or of the server as the request
;; names it: #(host port), each nil where the transport does not know it.
(defun rontolisp::%java-http-end (env local)
  (if local
      (vector (getf env :server-name) (getf env :server-port))
      (vector (getf env :remote-addr) (getf env :remote-port))))

;; The request fields, an array of names and values in turn, of the transport's own
;; account of them (http-serve.lisp's %http-serve-fields): a field sent more than once
;; is a name and a value for each time, where the transport tells them apart.
(defun rontolisp::%java-http-request-fields (fields)
  (let ((flat nil))
    (while fields
      (setq flat (cons (cdr (car fields)) (cons (car (car fields)) flat)))
      (setq fields (cdr fields)))
    (coerce (reverse flat) 'vector)))

;; The request body's octets: the transport's buffered body read to its end, none
;; without a body.
(defun rontolisp::%java-http-request-body (env)
  (let ((raw (getf env :raw-body)) (chunks nil) (total 0))
    (declare (type (signed-byte 31) total))
    (if raw
        (let ((reading t))
          (while reading
            (let ((chunk (make-array 4096 :element-type '(unsigned-byte 8)))
                  (n 0)
                  (b 0))
              (declare (type (signed-byte 31) n b))
              (while (and (< n 4096) (>= b 0))
                (setq b (read-byte raw nil -1))
                (if (>= b 0)
                    (progn
                      (setf (aref chunk n) b)
                      (setq n (+ n 1)))))
              (if (> n 0)
                  (progn
                    (setq chunks
                     (cons (if (< n 4096) (subseq chunk 0 n) chunk) chunks))
                    (setq total (+ total n))))
              (if (< n 4096) (setq reading nil))))))
    (if chunks
        (rontolisp::%octets-join (reverse chunks) total)
        (make-array 0 :element-type '(unsigned-byte 8)))))

;; An exchange lives until its response ended, whoever ends it: its handler, or any
;; thread once the handler returned, as a JDK's does. HttpServing answers it through
;; what the transport handed the request -- the RESPONDER below -- in four calls: a
;; whole response (%java-http-respond: the status, the fields -- an array of names and
;; values in turn -- and the body's octets), the head of a body in chunks
;; (%java-http-stream, answering the WRITER the next three take), a chunk, the end;
;; and %java-http-cut, the end of a body in chunks whose handler failed, what it threw
;; reported. %java-http-handling says that a handler of the exchange runs on a thread
;; of the executor's, or returned.

;; The socket legs (the interpreter, the JVM): the responder is the transport's reply
;; of the exchange (http-serve.lisp). A whole response goes out once it is complete; a
;; body in chunks as it is written, by the thread that writes it.
#-rontolisp-wasm
(defun rontolisp::%java-http-head (reply status flat streamed)
  (rontolisp::%http-server-head reply status
   (rontolisp::%http-response-headers-alist (rontolisp::%java-http-fields flat))
   streamed))

#-rontolisp-wasm
(defun rontolisp::%java-http-stream (reply status flat)
  (rontolisp::%java-http-head reply status flat t)
  reply)

#-rontolisp-wasm
(defun rontolisp::%java-http-write (reply octets)
  (rontolisp::%http-server-write reply octets)
  nil)

#-rontolisp-wasm
(defun rontolisp::%java-http-finish (reply)
  (rontolisp::%http-server-finish reply nil)
  nil)

#-rontolisp-wasm
(defun rontolisp::%java-http-respond (reply status flat octets)
  (rontolisp::%java-http-head reply status flat nil)
  (rontolisp::%java-http-write reply octets)
  (rontolisp::%java-http-finish reply))

;; The body is on its way: the connection closes with no last chunk, as a JDK closes
;; the connection of a handler that throws, and nothing is reported. The transport's
;; thread that dispatched the exchange closes it: the handler's own, or one waiting
;; for the handler (%java-http-handling).
#-rontolisp-wasm
(defun rontolisp::%java-http-cut (reply report)
  (declare (ignore report))
  (rontolisp::%http-server-finish reply t)
  nil)

#-rontolisp-wasm
(defun rontolisp::%java-http-handling (reply handling)
  (rontolisp::%http-server-hold reply handling)
  nil)

;; One stack: no thread waits for a handler, and a body is cut by its request's own
;; transport (below).
#+rontolisp-wasm
(defun rontolisp::%java-http-handling (responder handling)
  (declare (ignore responder handling))
  nil)

;; One stack, the transport's responder in hand (a --native module, a reactor): the
;; responder is an EXCHANGE, #(ended failure responder writer answered): whether the
;; response ended -- whole or failed --, the report of what failed it, the
;; transport's responder, the writer its head answered, and on a --native module the
;; future its transport waits for (rontolisp::%java-http-request, below). One thread
;; makes no future.
#+(and rontolisp-wasm (not rontolisp-component))
(defun rontolisp::%java-http-ended (exchange failure)
  (if (null (aref exchange 0))
      (progn
        (%aset exchange 1 failure)
        (%aset exchange 0 t)
        #-rontolisp-one-thread
        (if (aref exchange 4)
            (rontolisp::%future-settle (aref exchange 4) nil))))
  nil)

#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-host-timer))
(defun rontolisp::%java-http-respond (exchange status flat octets)
  (funcall (aref exchange 2)
           (list status (rontolisp::%java-http-fields flat) octets))
  (rontolisp::%java-http-ended exchange nil))

#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-host-timer))
(defun rontolisp::%java-http-stream (exchange status flat)
  (%aset exchange 3
         (funcall (aref exchange 2)
                  (list status (rontolisp::%java-http-fields flat))))
  exchange)

#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-host-timer))
(defun rontolisp::%java-http-write (exchange octets)
  (funcall (aref exchange 3) octets)
  nil)

#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-host-timer))
(defun rontolisp::%java-http-finish (exchange)
  (funcall (aref exchange 3) nil :close t)
  (rontolisp::%java-http-ended exchange nil))

#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-host-timer))
(defun rontolisp::%java-http-cut (exchange report)
  (rontolisp::%java-http-ended exchange report))

;; A server's gate: nil while it is bound and not started, then :started, then
;; :stopped. A request that arrives before the start waits for it, as one a JDK's
;; server has not accepted yet does.
(defun rontolisp::%java-http-gate () (vector nil))

#-rontolisp-wasm (defvar rontolisp::%java-http-guard (rontolisp:make-mutex))

#-rontolisp-wasm
(defvar rontolisp::%java-http-turned (rontolisp::%condition-variable-new))

;; The servers started and not stopped, and the ticket the thread at the program's end
;; waits with for the last of them to stop.
#-rontolisp-wasm (defvar rontolisp::%java-http-running 0)

#-rontolisp-wasm (defvar rontolisp::%java-http-waiter nil)

;; A server is bound: from here on the transport's threads run the program beside the
;; thread it started on, so the run time's own tables are read one thread at a time,
;; as in a program that started a thread.
#-rontolisp-wasm
(defun rontolisp::%java-http-shared ()
  (if (null rontolisp::%java-shared)
      (progn
        (setq rontolisp::%java-main (rontolisp::%java-self))
        (setq rontolisp::%java-shared
              (function rontolisp::%java-among-threads))))
  nil)

#+rontolisp-wasm (defun rontolisp::%java-http-shared () nil)

;; A server is started, or stopped: SERVER is the transport's.
#-rontolisp-wasm
(defun rontolisp::%java-http-turn (gate server state)
  (rontolisp:mutex-acquire rontolisp::%java-http-guard)
  (let ((was (aref gate 0)) (waiter nil))
    (%aset gate 0 state)
    (if (eq state :started)
        (setq rontolisp::%java-http-running
              (+ rontolisp::%java-http-running 1)))
    (if (and (eq state :stopped) (eq was :started))
        (progn
          (setq rontolisp::%java-http-running
                (- rontolisp::%java-http-running 1))
          (setq waiter rontolisp::%java-http-waiter)))
    (rontolisp::%condition-notify rontolisp::%java-http-turned t)
    (rontolisp:mutex-release rontolisp::%java-http-guard)
    (if waiter (rontolisp::%java-unpark (car waiter) waiter nil)))
  nil)

;; One stack: while the server runs, the scheduler serves where no thread can go on
;; (rontolisp::%java-serving). The transport takes its limit in milliseconds; while
;; threads wait for sockets (a --native module) the one wait in the runner is for the
;; request or a socket, whichever comes first, and a socket's thread goes on first.
#+rontolisp-component
(defun rontolisp::%java-http-turn (gate server state)
  (%aset gate 0 state)
  (setq rontolisp::%java-serving (eq state :started))
  #+rontolisp-one-thread (setq rontolisp::%java-patience :counted)
  nil)

#+(and rontolisp-wasm (not rontolisp-component))
(defun rontolisp::%java-http-turn (gate server state)
  (%aset gate 0 state)
  #+rontolisp-native
  (if (eq state :started)
      (progn
        (setq rontolisp::%java-taking
              (lambda () (rontolisp::%http-serve-step server 0)))
        (if (null rontolisp::%java-polling)
            (setq rontolisp::%java-polling
                  (function rontolisp::%java-server-poll))))
      (progn
        (setq rontolisp::%java-taking nil)
        (if (eq rontolisp::%java-polling
                (function rontolisp::%java-server-poll))
            (setq rontolisp::%java-polling nil))))
  (setq rontolisp::%java-serving
        (if (eq state :started)
            (lambda (soonest)
              (let ((limit (rontolisp::%java-millis-until soonest)))
                #+rontolisp-native
                (if rontolisp::%java-polling
                    (let ((got
                           (funcall rontolisp::%java-polling (or limit -1)
                                    (rontolisp::%http-serve-number server))))
                      (if (eq got :request)
                          (rontolisp::%http-serve-step server 0)
                          got))
                    (rontolisp::%http-serve-step server limit))
                ;; where the host waits for the program, the start hands on
                ;; what the threads left, as a call does
                #+rontolisp-host-timer (rontolisp::%java-hand-on nil)
                #-rontolisp-native (rontolisp::%http-serve-step server limit)))
            nil))
  nil)

;; Whether a request is let in: once the server was started, not once it was stopped.
#-rontolisp-wasm
(defun rontolisp::%java-http-admitted (gate)
  (rontolisp:mutex-acquire rontolisp::%java-http-guard)
  (while (null (aref gate 0))
    (rontolisp::%condition-wait rontolisp::%java-http-turned
                                rontolisp::%java-http-guard nil))
  (rontolisp:mutex-release rontolisp::%java-http-guard)
  (eq (aref gate 0) :started))

#+rontolisp-wasm
(defun rontolisp::%java-http-admitted (gate) (eq (aref gate 0) :started))

;; One request on the transport's thread, THUNK a function of the responder. The run
;; time never started that thread, so its carrier is bound here -- without it every
;; request would hold a monitor as the thread the program started on does --,
;; holding the name of the Thread a handler asking for it is given.
#-rontolisp-wasm
(defun rontolisp::%java-http-request (thunk responder)
  (let ((rontolisp::%java-carrier
         (rontolisp::%java-thread-carrier "HTTP-Dispatcher")))
    (funcall thunk responder)))

;; One stack: a request is a thread of the scheduler's, so its handler can wait for
;; the program's other threads. What the request left uncaught fails its exchange.
#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-host-timer))
(rontolisp:async-defun rontolisp::%java-http-thread (carrier thunk exchange)
  (rontolisp:await (rontolisp::%java-thread-queued carrier))
  (handler-case (rontolisp:await (funcall thunk exchange))
    (error (condition) (rontolisp::%java-http-ended exchange condition))))

;; What failed an exchange, signalled: a report, or the condition its thread left.
#+(and rontolisp-wasm (not rontolisp-component))
(defun rontolisp::%java-http-failed (exchange)
  (let ((failure (aref exchange 1)))
    (cond ((null failure) nil)
          ((stringp failure) (error "~A" failure))
          (t (error (the rontolisp::%condition failure))))))

;; A --native module: the transport's call answers the future of the exchange's end at
;; once, and the module goes on -- its threads take their turns, its server takes the
;; next requests -- while the request is in hand: the transport answers once that
;; future settles, from the stack of whoever ended the exchange.
#+rontolisp-native
(rontolisp:async-defun rontolisp::%java-http-ending (exchange)
  (if (null (aref exchange 0)) (rontolisp:await (aref exchange 4)))
  (rontolisp::%java-http-failed exchange)
  nil)

;; A reactor: the host's call answers once the exchange ended, the threads taking
;; their turns meanwhile; one no thread of the call can end is answered as an
;; exchange left unanswered, a 500, or, once its head went out, as one that failed.
;; A thread outlives the request that started it and is resumed by whichever request
;; runs the scheduler next, so the frames made here belong to no task of the host's
;; (rontolisp::%task-swap): one owned by a request long answered would wait for that
;; request to resume it.
#+(and rontolisp-wasm (not rontolisp-component) (not rontolisp-host-timer) (not rontolisp-one-thread))
(defun rontolisp::%java-http-request (thunk responder)
  (let ((exchange
         (vector nil nil responder nil
                 #+rontolisp-native (rontolisp::%future-new)
                 #-rontolisp-native nil))
        (task (rontolisp::%task-swap nil)))
    (unwind-protect (progn
                      (rontolisp::%java-http-thread
                       (rontolisp::%java-thread-carrier "HTTP-Dispatcher") thunk
                       exchange)
                      #-rontolisp-native
                      (if (not (rontolisp::%java-thread-run exchange))
                          (if (aref exchange 3)
                              (rontolisp::%java-http-ended exchange
                               "the exchange was left unanswered")
                              (progn
                                (funcall responder (list 500 nil nil))
                                (rontolisp::%java-http-ended exchange nil)))))
      (rontolisp::%task-swap task))
    #+rontolisp-native (rontolisp::%java-http-ending exchange)
    #-rontolisp-native (rontolisp::%java-http-failed exchange)))

;; One thread (--optimize=closed): the host's call runs the request on its own stack,
;; as the transport's thread a JDK's server dispatches it on, and the threads it started
;; run until its exchange ended; one they leave unanswered is answered as above. (A
;; component's request: below.)
#+(and rontolisp-one-thread (not rontolisp-component))
(defun rontolisp::%java-http-request (thunk responder)
  (let ((exchange (vector nil nil responder nil nil)))
    (let ((rontolisp::%java-carrier
           (rontolisp::%java-thread-carrier "HTTP-Dispatcher")))
      (handler-case (funcall thunk exchange)
        (error (condition) (rontolisp::%java-http-ended exchange condition))))
    (while (and (null (aref exchange 0))
                (rontolisp::%java-thread-run-above (lambda () (aref exchange 0))
                                                   nil)))
    (if (null (aref exchange 0))
        (if (aref exchange 3)
            (rontolisp::%java-http-ended exchange
                                         "the exchange was left unanswered")
            (progn
              (funcall responder (list 500 nil nil))
              (rontolisp::%java-http-ended exchange nil))))
    (rontolisp::%java-http-failed exchange)))

;; A reactor whose host waits for it (--host-timer): the call goes on until its
;; exchange ended, and where no thread can go on it IDLES in the host, which calls the
;; program for other requests meanwhile, until it is rung -- or, keeping the time for
;; the threads that wait for one, until the soonest such time. Any thread may end an
;; exchange, a request's or another's, but only the exchange's own call has its
;; request's body and response at the host: what a thread answers is queued in the
;; exchange, done where its call runs, and rings the call if it idles. A thread
;; outlives the request that started it and takes its turns in whichever call runs.
;;
;; The exchange is #(ended failure responder writer nil queue token idle): as above,
;; then what the threads answered and the call has not done yet (functions, the newest
;; first), the number the host knows the call by, and whether the call idles now.

;; The exchanges whose calls the host has in hand, the last number given one, and the
;; call that keeps the time, (deadline . exchange): the one idling until the soonest
;; time a thread waits for.
#+rontolisp-host-timer (defvar rontolisp::%java-calls nil)

#+rontolisp-host-timer (defvar rontolisp::%java-tokens 0)

#+rontolisp-host-timer (defvar rontolisp::%java-keeper nil)

;; A call that idles is told to look again.
#+rontolisp-host-timer
(defun rontolisp::%java-ring (exchange)
  (if (aref exchange 7)
      (progn
        (%aset exchange 7 nil)
        (rontolisp::%host-ring (aref exchange 6))))
  nil)

;; What a thread answers of an exchange, done by the exchange's own call.
#+rontolisp-host-timer
(defun rontolisp::%java-http-later (exchange thunk)
  (%aset exchange 5 (cons thunk (aref exchange 5)))
  (rontolisp::%java-ring exchange))

#+rontolisp-host-timer
(defun rontolisp::%java-http-respond (exchange status flat octets)
  (let ((fields (rontolisp::%java-http-fields flat)))
    (rontolisp::%java-http-later exchange
                                 (lambda ()
                                   (funcall (aref exchange 2)
                                            (list status fields octets))
                                   (rontolisp::%java-http-ended exchange
                                                                nil)))))

#+rontolisp-host-timer
(defun rontolisp::%java-http-stream (exchange status flat)
  (let ((fields (rontolisp::%java-http-fields flat)))
    (rontolisp::%java-http-later exchange
                                 (lambda ()
                                   (%aset exchange 3
                                          (funcall (aref exchange 2)
                                                   (list status fields))))))
  exchange)

#+rontolisp-host-timer
(defun rontolisp::%java-http-write (exchange octets)
  (rontolisp::%java-http-later exchange
                               (lambda () (funcall (aref exchange 3) octets))))

#+rontolisp-host-timer
(defun rontolisp::%java-http-finish (exchange)
  (rontolisp::%java-http-later exchange
                               (lambda ()
                                 (funcall (aref exchange 3) nil :close t)
                                 (rontolisp::%java-http-ended exchange nil))))

#+rontolisp-host-timer
(defun rontolisp::%java-http-cut (exchange report)
  (rontolisp::%java-http-later exchange
   (lambda () (rontolisp::%java-http-ended exchange report))))

;; A request is a thread of the scheduler's; what it leaves uncaught fails its
;; exchange.
#+rontolisp-host-timer
(rontolisp:async-defun rontolisp::%java-http-thread (carrier thunk exchange)
  (rontolisp:await (rontolisp::%java-thread-queued carrier))
  (handler-case (rontolisp:await (funcall thunk exchange))
    (error (condition)
      (rontolisp::%java-http-later exchange
       (lambda () (rontolisp::%java-http-ended exchange condition))))))

;; The call has nothing to do: it idles in the host until it is rung -- or, keeping
;; the time, until the soonest time a thread waits for, where no call idling waits for
;; a sooner one.
#+rontolisp-host-timer
(defun rontolisp::%java-idle (exchange)
  (let ((soonest (rontolisp::%java-thread-due))
        (keeper rontolisp::%java-keeper))
    (if (and soonest (or (null keeper) (< soonest (car keeper))))
        (setq rontolisp::%java-keeper (cons soonest exchange)))
    (%aset exchange 7 t)
    (rontolisp::%host-idle (aref exchange 6)
     (if (eq (cdr rontolisp::%java-keeper) exchange) soonest 0))
    (%aset exchange 7 nil)
    (if (eq (cdr rontolisp::%java-keeper) exchange)
        (setq rontolisp::%java-keeper nil))))

;; What leaves the threads something to do hands it on: a call idling is rung to take
;; their turns, or the time where no call idling keeps a soon enough one; with none
;; idling, the host is asked for a turn of the program's own (env.wake: at once, or at
;; that time). TURNS: this is that turn (__ronto_turn, eval/HostTimerLibrary), and the
;; threads take their turns first, until none can go on -- so they go on after the
;; last answer, as a JDK's do.
#+rontolisp-host-timer
(defun rontolisp::%java-hand-on (turns)
  (if turns
      (let ((task (rontolisp::%task-swap nil)) (going t))
        (unwind-protect (while going
                          (rontolisp::%java-thread-due)
                          (if (not (rontolisp::%java-thread-next))
                              (setq going nil)))
          (rontolisp::%task-swap task))))
  (let ((soonest (rontolisp::%java-thread-due))
        (keeper rontolisp::%java-keeper)
        (ready (or rontolisp::%java-ready rontolisp::%java-ready-last)))
    (if (or ready (and soonest (or (null keeper) (< soonest (car keeper)))))
        (let ((calls rontolisp::%java-calls) (found nil))
          (while (and calls (null found))
            (if (aref (car calls) 7) (setq found (car calls)))
            (setq calls (cdr calls)))
          (if found
              (rontolisp::%java-ring found)
              (rontolisp::%host-wake (if ready 0 soonest))))))
  nil)

;; A stop that does not drain cuts the exchanges in hand, as a JDK's closes their
;; connections: each call the host has in hand ends, its exchange failed
;; (http-serve.lisp's %http-serve-cutter).
#+rontolisp-host-timer
(defun rontolisp::%java-http-cut-in-hand ()
  (let ((calls rontolisp::%java-calls))
    (while calls
      (let ((exchange (car calls)))
        (rontolisp::%java-http-later exchange
         (lambda ()
           (rontolisp::%java-http-ended exchange
            "the server stopped with the exchange in hand"))))
      (setq calls (cdr calls))))
  nil)

;; What the threads answered of the exchange is done, they take their turns, and the
;; call idles where none can go on -- until the exchange ended.
#+rontolisp-host-timer
(defun rontolisp::%java-http-serve (exchange)
  (let ((going t))
    (while going
      (let ((queue (reverse (aref exchange 5))))
        (%aset exchange 5 nil)
        (while queue
          (funcall (car queue))
          (setq queue (cdr queue))))
      (cond ((aref exchange 0) (setq going nil))
            ((progn
               (rontolisp::%java-thread-due)
               (rontolisp::%java-thread-next))
             nil)
            ;; threads wait for sockets (--host-sockets): the call waits in the
            ;; host's sockets, for the soonest time a thread waits for at most,
            ;; and keeps the module meanwhile
            #+rontolisp-host-sockets
            (rontolisp::%java-polling
             (funcall rontolisp::%java-polling
                      (or (rontolisp::%java-millis-until
                           (rontolisp::%java-thread-due)) -1) nil))
            (t (rontolisp::%java-idle exchange))))))

#+rontolisp-host-timer
(defun rontolisp::%java-http-request (thunk responder)
  (let ((exchange
         (vector nil nil responder nil nil nil
                 (setq rontolisp::%java-tokens
                       (+ 1 (mod rontolisp::%java-tokens 1000000000))) nil))
        (task (rontolisp::%task-swap nil)))
    (setq rontolisp::%java-calls (cons exchange rontolisp::%java-calls))
    (setq rontolisp::%http-serve-cutter
          (function rontolisp::%java-http-cut-in-hand))
    (unwind-protect (progn
                      (rontolisp::%java-http-thread
                       (rontolisp::%java-thread-carrier "HTTP-Dispatcher") thunk
                       exchange)
                      (rontolisp::%java-http-serve exchange))
      (setq rontolisp::%java-calls (remove exchange rontolisp::%java-calls))
      (rontolisp::%task-swap task)
      (rontolisp::%java-hand-on nil))
    (rontolisp::%java-http-failed exchange)))

;; A component: the host calls the program for a request while others it called for
;; are suspended, and a request's thread takes its turns on whichever task the host
;; delivers something to. But a response's head leaves through the task of its own
;; request (the host's task.return). So the responder a request's threads are handed
;; is the request's holder, and what they answer is queued in it (the head a list, a
;; chunk its octets, the body's end t): sent where the request's own task runs, or
;; by anyone once the head is out, the holder told when there is something for it to
;; send. Every response goes out as a head and the chunks after it, so it is out once
;; its exchange is closed, however long its task then stays in hand.
#+rontolisp-component
(defun rontolisp::%java-http-send (holder)
  (let ((queue (reverse (aref holder 5))))
    (%aset holder 5 nil)
    (while queue
      (let ((item (car queue)))
        (cond ((consp item) (%aset holder 6 (funcall (aref holder 4) item)))
              ((eq item t) (funcall (aref holder 6) nil :close t))
              (t (funcall (aref holder 6) item))))
      (setq queue (cdr queue)))))

#+rontolisp-component
(defun rontolisp::%java-http-queue (holder item)
  (%aset holder 5 (cons item (aref holder 5)))
  (if (or (aref holder 6) (eq rontolisp::%java-host holder))
      (rontolisp::%java-http-send holder)
      (rontolisp::%java-ring holder))
  nil)

#+rontolisp-component
(defun rontolisp::%java-http-stream (holder status flat)
  (rontolisp::%java-http-queue holder
   (list status (rontolisp::%java-http-fields flat)))
  holder)

#+rontolisp-component
(defun rontolisp::%java-http-write (holder octets)
  (if (> (length octets) 0) (rontolisp::%java-http-queue holder octets))
  nil)

#+rontolisp-component
(defun rontolisp::%java-http-finish (holder)
  (%aset holder 9 t)
  (rontolisp::%java-http-queue holder t))

#+rontolisp-component
(defun rontolisp::%java-http-respond (holder status flat octets)
  (rontolisp::%java-http-stream holder status flat)
  (rontolisp::%java-http-write holder octets)
  (rontolisp::%java-http-finish holder))

;; A body whose head went out ends short: the task of the request is told, and fails
;; its transport's future.
#+rontolisp-component
(defun rontolisp::%java-http-cut (holder report)
  (%aset holder 3 report)
  (%aset holder 9 t)
  (rontolisp::%java-ring holder))

;; A request is a thread of the program's, as on every one stack. What it leaves
;; uncaught before its response ended fails the response.
#+(and rontolisp-component (not rontolisp-one-thread))
(rontolisp:async-defun rontolisp::%java-http-thread (carrier thunk holder)
  (rontolisp:await (rontolisp::%java-thread-queued carrier))
  (unwind-protect (handler-case (rontolisp:await (funcall thunk holder))
                    (error (condition)
                      (if (not (aref holder 9))
                          (progn
                            (%aset holder 3 condition)
                            (%aset holder 9 t)))))
    (progn
      (%aset holder 2 t)
      (rontolisp::%java-ring holder))))

;; One thread: a request runs on the stack of the task the host made for it, as the
;; transport's thread a JDK's server dispatches it on, ahead of the threads the start
;; left to run.
#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-http-dispatch (thunk holder)
  (handler-case (funcall thunk holder)
    (error (condition)
      (if (not (aref holder 9))
          (progn
            (%aset holder 3 condition)
            (%aset holder 9 t)))))
  (%aset holder 2 t)
  (rontolisp::%java-ring holder))

;; What the task of a request does: the threads take their turns, and it waits --
;; suspended, so the host can call the program for another request -- until its
;; request's thread has ended, its response has ended -- by its handler, or by any
;; thread once the handler returned -- and nothing it holds is waited for, sending
;; what the threads wrote. What failed the response is the transport's to answer.
#+rontolisp-component
(rontolisp:async-defun rontolisp::%java-http-held (holder)
  (rontolisp::%java-thread-pump)
  (let ((going t))
    (while going
      (rontolisp::%java-http-send holder)
      (cond ((aref holder 3) (setq going nil))
            ((or (not (aref holder 2)) (not (aref holder 9))
                 (rontolisp::%java-carrying holder))
             (rontolisp:await (rontolisp::%java-bell holder)))
            (t (setq going nil)))))
  (%aset holder 8 t)
  (setq rontolisp::%java-holders (remove holder rontolisp::%java-holders))
  (let ((failure (aref holder 3)))
    (cond ((null failure) nil)
          ((stringp failure) (error "~A" failure))
          (t (error (the rontolisp::%condition failure)))))
  nil)

;; The future of that: what the delayed response answers its transport, which waits
;; for it before it takes the response as ended (http-server.lisp).
#+(and rontolisp-component (not rontolisp-one-thread))
(defun rontolisp::%java-http-request (thunk responder)
  (let* ((task (rontolisp::%task-swap nil))
         (holder (vector nil 0 nil nil responder nil nil task nil nil)))
    (setq rontolisp::%java-holders (cons holder rontolisp::%java-holders))
    (rontolisp::%java-http-thread
     (rontolisp::%java-thread-carrier "HTTP-Dispatcher") thunk holder)
    (rontolisp::%task-swap task)
    (rontolisp::%java-http-held holder)))

#+(and rontolisp-component rontolisp-one-thread)
(defun rontolisp::%java-http-request (thunk responder)
  (let* ((task (rontolisp::%task-swap nil))
         (holder (vector nil 0 nil nil responder nil nil task nil nil)))
    (rontolisp::%task-swap task)
    (setq rontolisp::%java-holders (cons holder rontolisp::%java-holders))
    (setq rontolisp::%java-started
          (cons (cons (rontolisp::%java-thread-carrier "HTTP-Dispatcher")
                      (cons t
                            (lambda ()
                              (rontolisp::%java-http-dispatch thunk holder))))
                rontolisp::%java-started))
    (rontolisp::%java-http-held holder)))

;; The end of a program that started a server: where the host's threads serve, the
;; thread the program started on waits until the last server stopped, or for
;; System.exit on a thread of the transport's.
#-rontolisp-wasm
(defun rontolisp::%java-http-wait ()
  (let ((carrier (rontolisp::%java-self)) (waiting t))
    (while waiting
      (let ((ticket (cons carrier nil)))
        (rontolisp:mutex-acquire rontolisp::%java-http-guard)
        (if (> rontolisp::%java-http-running 0)
            (setq rontolisp::%java-http-waiter ticket)
            (setq waiting nil))
        (rontolisp:mutex-release rontolisp::%java-http-guard)
        (if waiting
            (progn
              (rontolisp::%java-park carrier ticket nil)
              (rontolisp::%java-thread-interrupted carrier t))))))
  nil)

#+rontolisp-wasm (defun rontolisp::%java-http-wait () nil)

;; Report a reflection question a class whose members the program does not keep answers as
;; an unregistered type, and a Class.forName of a name no class of the program has: a
;; line for the class and the question, once each (--java-reflection-report: the lowering
;; emits the calls only then); the question ids are those of the library Class natives
;; unregistered and unregisteredName. The lines written are the threads' as the run
;; time's other tables are, and each is one write, so no other lands inside it.
(defvar rontolisp::%java-unregistered nil)

(defun rontolisp::%java-unregistered-write (line)
  (if rontolisp::%java-shared (rontolisp:mutex-acquire rontolisp::%java-guard))
  (unless rontolisp::%java-unregistered
    (setq rontolisp::%java-unregistered (make-hash-table :test 'equal)))
  (let ((written (gethash line rontolisp::%java-unregistered)))
    (setf (gethash line rontolisp::%java-unregistered) t)
    (if rontolisp::%java-shared
        (rontolisp:mutex-release rontolisp::%java-guard))
    (unless written
      (write-string line *error-output*)
      (finish-output *error-output*))))

(defun rontolisp::%java-unregistered-question (question asked)
  (cond ((= question 0) "getDeclaredMethods()")
   ((= question 1)
    (%string-concat (%string-concat "getDeclaredMethod(\"" asked) "\")"))
   ((= question 2) (%string-concat (%string-concat "getMethod(\"" asked) "\")"))
   ((= question 3) "getMethods()")
   ((= question 4)
    (%string-concat (%string-concat "getDeclaredField(\"" asked) "\")"))
   ((= question 5) (%string-concat (%string-concat "getField(\"" asked) "\")"))
   ((= question 6) "getDeclaredFields()")
   ((= question 7) "getFields()")
   ((= question 8) "getTypeParameters()")
   ((= question 9) "getGenericSuperclass()")
   ((= question 10) "getGenericInterfaces()")
   ((= question 11) "getDeclaredClasses()")
   ((= question 12) "getDeclaredConstructor(..)")
   ((= question 13) "getConstructor(..)")
   ((= question 14) "getDeclaredConstructors()")
   (t "Class.forName")))

(defun rontolisp::%java-unregistered-report (name question asked)
  (rontolisp::%java-unregistered-write
   (%string-concat (%string-concat (%string-concat "warning: "
                                    (rontolisp::%java-unregistered-question
                                     question asked))
                                   (%string-concat " of " name))
                   ", whose members the program does not keep, answers as unregistered: declare the class in reachability metadata
")))

(defun rontolisp::%java-unregistered-name-report (name question)
  (declare (ignore question))
  (rontolisp::%java-unregistered-write
   (%string-concat (%string-concat "warning: Class.forName(\"" name)
                   "\") found no class: declare the class in reachability metadata
")))
