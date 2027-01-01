package am.ik.rontolisp;

/**
 * What a socket's reads of several octets answer over a loopback connection, on every
 * backend with sockets: the interpreter, the JVM, the WASM component and a
 * {@code --native} executable ({@code .kb/tcp-sockets.md}, "What has come, in one read").
 * A byte, then {@code rontolisp::%tcp-read-some} with no wait on a quiet socket (nothing
 * stored), then with a wait once three octets were sent (all three, in one read), then a
 * byte of three more, after which {@code listen} and a read with no wait answer the two
 * the socket's buffer holds and the host no longer does, then {@code read-sequence} of an
 * octet vector filled across the host's chunks up to the peer's close (a short read),
 * then the end. Then what is left once the sockets are closed: a close of a synonym
 * stream closes no socket, one in another task does, and every operator refuses the
 * socket and the listener alike -- a stream operator with the {@code stream-error} of a
 * closed stream ({@code .kb/error-handling.md}, "A closed stream and a stream of the
 * wrong direction"), a {@code tcp-*} one with its {@code expects a ... handle}. An
 * operator that answers anything else is printed by its name.
 */
public final class TcpReadSomeFixture {

	private TcpReadSomeFixture() {
	}

	/** The loopback exchange. */
	public static final String PROGRAM = """
			(defvar *closable* nil)
			(rontolisp:async-defun close-elsewhere (stream) (close stream))
			(let* ((listener (rontolisp:tcp-listen 0 "127.0.0.1"))
			       (client (rontolisp:tcp-connect "127.0.0.1" (rontolisp:tcp-local-port listener)))
			       (server (rontolisp:tcp-accept listener))
			       (octets (make-array 20010 :element-type '(unsigned-byte 8)))
			       (sent (make-array 20000 :element-type '(unsigned-byte 8))))
			  (dotimes (i 20000) (setf (aref sent i) (mod (* i 7) 256)))
			  (write-byte 65 client)
			  (print (read-byte server))
			  (print (rontolisp::%tcp-read-some server octets 0 4 nil))
			  (write-sequence sent client :end 3)
			  (print (list (rontolisp::%tcp-read-some server octets 1 9 t)
			               (aref octets 1) (aref octets 2) (aref octets 3)))
			  (write-sequence sent client :start 1 :end 4)
			  (print (list (read-byte server) (listen server)
			               (rontolisp::%tcp-read-some server octets 0 9 nil)
			               (aref octets 0) (aref octets 1)))
			  (write-sequence sent client)
			  (close client)
			  (let ((filled (read-sequence octets server :start 3)) (same t))
			    (dotimes (i 20000) (unless (= (aref octets (+ i 3)) (aref sent i)) (setq same nil)))
			    (print (list filled same)))
			  (print (rontolisp::%tcp-read-some server octets 0 4 t))
			  (setq *closable* server)
			  (print (list (close (make-synonym-stream '*closable*)) (open-stream-p server)))
			  (rontolisp:await (close-elsewhere server))
			  (close listener)
			  (print (handler-case (read-line server) (stream-error (c) (princ-to-string c))))
			  (dolist (probe (list (cons 'read-line (lambda () (read-line server nil :eof)))
			                       (cons 'read-char (lambda () (read-char server)))
			                       (cons 'peek-char (lambda () (peek-char nil server nil :eof)))
			                       (cons 'read-byte (lambda () (read-byte server nil :eof)))
			                       (cons 'read-sequence (lambda () (read-sequence octets server)))
			                       (cons 'listen (lambda () (listen server)))
			                       (cons 'write-line (lambda () (write-line "x" server)))
			                       (cons 'write-string (lambda () (write-string "x" server)))
			                       (cons 'write-byte (lambda () (write-byte 65 server)))
			                       (cons 'write-sequence (lambda () (write-sequence octets server)))
			                       (cons 'fresh-line (lambda () (fresh-line server)))
			                       (cons 'force-output (lambda () (force-output server)))
			                       (cons 'function-value (lambda () (funcall #'read-line server)))))
			    (let ((answer (handler-case (list (funcall (cdr probe)))
			                    (stream-error (c)
			                      (if (eq (stream-error-stream c) server) (princ-to-string c) :another))
			                    (error (c) (list :error (princ-to-string c))))))
			      (unless (equal answer "#<STREAM> is closed") (print (list (car probe) answer)))))
			  (dolist (probe (list (lambda () (rontolisp:tcp-local-port server))
			                       (lambda () (rontolisp:tcp-local-address listener))
			                       (lambda () (rontolisp:tcp-peer-port server))
			                       (lambda () (rontolisp:tcp-peer-address server))
			                       (lambda () (rontolisp:tcp-set-timeout server 50))
			                       (lambda () (rontolisp:tcp-accept listener))
			                       (lambda () (rontolisp::%tcp-read-some server octets 0 4 t))
			                       (lambda () (listen listener))))
			    (print (handler-case (list (funcall probe)) (error (c) (princ-to-string c)))))
			  (print (list (open-stream-p server) (open-stream-p listener) (close server) (close listener))))
			""";

	/** What {@link #PROGRAM} prints. */
	public static final String EXPECTED = String.join("\n", "65", "0", "(4 0 7 14)", "(7 T 2 14 21)", "(20003 T)", "0",
			"(T T)", "\"#<STREAM> is closed\"", "\"TCP-LOCAL-PORT expects a socket or listener handle\"",
			"\"TCP-LOCAL-ADDRESS expects a socket or listener handle\"",
			"\"TCP-PEER-PORT expects a connected socket handle\"",
			"\"TCP-PEER-ADDRESS expects a connected socket handle\"",
			"\"TCP-SET-TIMEOUT expects a socket or listener handle\"", "\"TCP-ACCEPT expects a listener handle\"",
			"\"%TCP-READ-SOME expects a connected socket handle\"", "\"#<STREAM> is closed\"", "(NIL NIL T T)");

}
