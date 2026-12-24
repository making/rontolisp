# null5.py JAVA LISP: a null text refused by the members of String and StringBuilder that take one
import sys
j,l=sys.argv[1:3]
s=open(j).read()
def rep(a,b):
    global s
    assert s.count(a)==1,(a[:90],s.count(a))
    s=s.replace(a,b)
rep('''					(lowering, call) -> call("or", call("search", call.argument(0), call.self()), integer(-1)), string)
''','''					(lowering, call) -> call("or", call("search", present(call.argument(0)), call.self()), integer(-1)),
					string)
''')
rep('''					(lowering, call) -> call("if", call("search", text(lowering, call, 0), call.self()), JavaForms.T,
							JavaForms.NIL),
					object)
''','''					(lowering, call) -> call("if", call("search", presentText(lowering, call, 0), call.self()),
							JavaForms.T, JavaForms.NIL),
					object)
''')
rep('''					(lowering, call) -> runtimeCall("replace-text", call.self(), text(lowering, call, 0),
							text(lowering, call, 1)),
''','''					(lowering, call) -> runtimeCall("replace-text", call.self(), presentText(lowering, call, 0),
							presentText(lowering, call, 1)),
''')
rep('''					(lowering, call) -> runtimeCall("join", text(lowering, call, 0), call.argument(1),
''','''					(lowering, call) -> runtimeCall("join", presentText(lowering, call, 0), call.argument(1),
''')
rep('''			.constructor((lowering, call) -> runtimeCall("sb-append", characters(), call.argument(0)), string)
			.constructor((lowering, call) -> runtimeCall("sb-append", characters(), text(lowering, call, 0)), object)
''','''			.constructor((lowering, call) -> runtimeCall("sb-append", characters(), present(call.argument(0))), string)
			.constructor((lowering, call) -> runtimeCall("sb-append", characters(), presentText(lowering, call, 0)),
					object)
''')
rep('''	private static JavaClass string(Builder builder, JavaClasses classes) {
''','''	/** The text of an argument the API refuses where it is {@code null}. */
	private static LispVal presentText(Context lowering, Invocation call, int index) {
		Typed argument = call.arguments().get(index);
		LispVal present = present(argument.form());
		return argument.type() instanceof ClassType type && type.declaration().name.equals(STRING) ? present
				: lowering.stringOf(new Typed(present, argument.type()), call.pos());
	}

	private static JavaClass string(Builder builder, JavaClasses classes) {
''')
open(j,'w').write(s)
s=open(l).read()
rep('''(defun rontolisp::%java-index-of (s text from)
''','''(defun rontolisp::%java-index-of (s text from)
  (if (null text) (rontolisp::%java-npe))
''')
rep('''(defun rontolisp::%java-last-index-of (s text)
''','''(defun rontolisp::%java-last-index-of (s text)
  (if (null text) (rontolisp::%java-npe))
''')
rep('''(defun rontolisp::%java-last-index-of-from (s text from)
''','''(defun rontolisp::%java-last-index-of-from (s text from)
  (if (null text) (rontolisp::%java-npe))
''')
rep('''(defun rontolisp::%java-starts-with (s prefix offset)
  (let ((n (length prefix)))
''','''(defun rontolisp::%java-starts-with (s prefix offset)
  (if (and (null prefix) (>= offset 0)) (rontolisp::%java-npe))
  (let ((n (length prefix)))
''')
rep('''(defun rontolisp::%java-string-copy (s)
''','''(defun rontolisp::%java-string-copy (s)
  (if (null s) (rontolisp::%java-npe))
''')
rep('''(defun rontolisp::%java-sb-index-of (builder text)
''','''(defun rontolisp::%java-sb-index-of (builder text)
  (if (null text) (rontolisp::%java-npe))
''')
open(l,'w').write(s)
