package am.ik.rontolisp.testsupport;

/**
 * The key a hash table hands back, pinned identically on the interpreter, the JVM and
 * both WASM backends ({@code .kb/hash-tables.md}, "The key read back"): an {@code equalp}
 * table places by the key's fold but hands back the key as it was first stored, through
 * every reader ({@code maphash}, {@code with-hash-table-iterator},
 * {@code loop ... being the hash-keys}), across a rehash, after a {@code remhash} and a
 * {@code clrhash}; and re-storing under a key the table already has keeps the first key
 * object, under every test. The answers are SBCL's. And which keys are one key of the
 * tables {@code rontolisp:plist-hash-table}, whose last value wins, and
 * {@code alist-hash-table}, whose first does, make under each test a call writes.
 */
public final class HashTableKeyPrograms {

	private HashTableKeyPrograms() {
	}

	/** The program. Entries are printed sorted, since iteration order is unspecified. */
	public static final String PROGRAM = """
			(defun htk-entries (h)
			  (let ((acc nil))
			    (maphash (lambda (k v) (push (prin1-to-string (list k v)) acc)) h)
			    (sort acc #'string<)))
			(let ((h (make-hash-table :test 'equalp)))
			  (setf (gethash "hello" h) 1 (gethash 2.0 h) 2 (gethash 0.5 h) 3
			        (gethash (list "ab" #\\c) h) 4 (gethash #\\b h) 6)
			  (setf (gethash "HELLO" h) 5)
			  (print (htk-entries h))
			  (print (list (gethash "Hello" h) (gethash 2 h) (gethash 1/2 h)
			               (gethash (list "AB" #\\C) h) (hash-table-count h)))
			  (let ((acc nil))
			    (with-hash-table-iterator (next h)
			      (loop (multiple-value-bind (more k v) (next)
			              (unless more (return))
			              (push (prin1-to-string (list k v)) acc))))
			    (print (sort acc #'string<)))
			  (print (sort (loop for k being the hash-keys of h using (hash-value v)
			                     collect (prin1-to-string (list k v)))
			               #'string<))
			  (remhash "HeLLo" h)
			  (setf (gethash "HeLLo" h) 7)
			  (print (htk-entries h))
			  (clrhash h)
			  (setf (gethash "aBc" h) 8)
			  (print (htk-entries h)))
			(let ((h (make-hash-table :test 'equalp)))
			  (dotimes (i 20) (setf (gethash (format nil "k~D" i) h) i))
			  (dotimes (i 20) (setf (gethash (format nil "K~D" i) h) (* i 10)))
			  (print (list (hash-table-count h) (gethash "k19" h)
			               (every (lambda (s) (char= (char s 2) #\\k)) (htk-entries h)))))
			(let ((h (make-hash-table :test 'equal)) (a (copy-seq "a")) (b (copy-seq "a")))
			  (setf (gethash a h) 1)
			  (setf (gethash b h) 2)
			  (maphash (lambda (k v) (print (list (eq k a) (eq k b) v))) h))
			(let* ((a (list 1 "x")) (b (list 1 "x"))
			       (plist (list a 1 b 2 "ab" 3 (copy-seq "ab") 4 "AB" 5 2 6 2.0 7 'k 8 'k 9))
			       (alist (rontolisp:plist-alist plist)))
			  (dolist (h (list (rontolisp:plist-hash-table plist)
			                   (rontolisp:plist-hash-table plist :test 'eq)
			                   (rontolisp:plist-hash-table plist :test #'eql)
			                   (rontolisp:plist-hash-table plist :size 9 :test 'equal)
			                   (rontolisp:plist-hash-table plist :test #'equalp)
			                   (rontolisp:alist-hash-table alist)
			                   (rontolisp:alist-hash-table alist :test #'eq)
			                   (rontolisp:alist-hash-table alist :test 'eql)
			                   (rontolisp:alist-hash-table alist :test #'equal)
			                   (rontolisp:alist-hash-table alist :test 'equalp)))
			    (print (list (hash-table-test h) (hash-table-count h) (gethash a h) (gethash b h)
			                 (gethash (list 1 "X") h) (gethash "ab" h) (gethash "AB" h)
			                 (gethash "Ab" h) (gethash 2 h) (gethash 2.0 h) (gethash 'k h)))))
			""";

	/** What {@link #PROGRAM} prints. */
	public static final String EXPECTED = """
			("(\\"hello\\" 5)" "(#\\\\b 6)" "((\\"ab\\" #\\\\c) 4)" "(0.5 3)" "(2.0 2)")
			(5 2 3 4 5)
			("(\\"hello\\" 5)" "(#\\\\b 6)" "((\\"ab\\" #\\\\c) 4)" "(0.5 3)" "(2.0 2)")
			("(\\"hello\\" 5)" "(#\\\\b 6)" "((\\"ab\\" #\\\\c) 4)" "(0.5 3)" "(2.0 2)")
			("(\\"HeLLo\\" 7)" "(#\\\\b 6)" "((\\"ab\\" #\\\\c) 4)" "(0.5 3)" "(2.0 2)")
			("(\\"aBc\\" 8)")
			(20 190 T)
			(T NIL 2)
			(EQL 8 1 2 NIL 3 5 NIL 6 7 9)
			(EQ 8 1 2 NIL 3 5 NIL 6 7 9)
			(EQL 8 1 2 NIL 3 5 NIL 6 7 9)
			(EQUAL 6 2 2 NIL 4 5 NIL 6 7 9)
			(EQUALP 4 2 2 2 5 5 5 7 7 9)
			(EQL 8 1 2 NIL 3 5 NIL 6 7 8)
			(EQ 8 1 2 NIL 3 5 NIL 6 7 8)
			(EQL 8 1 2 NIL 3 5 NIL 6 7 8)
			(EQUAL 6 1 1 NIL 3 5 NIL 6 7 8)
			(EQUALP 4 1 1 1 3 3 3 6 6 8)""";

}
