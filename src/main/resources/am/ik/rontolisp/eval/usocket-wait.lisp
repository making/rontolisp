;; The usocket package's wait-for-input, over cl:listen for a connected socket and
;; rontolisp::%tcp-pending for a listener. Apart from usocket.lisp because a program
;; that asks a listener carries what the asking takes on every target (the JDK's class
;; beside a JVM class, a component's kept connection), so it is spliced only into a
;; program that names it (UsocketLibrary); the interpreter loads it with usocket.lisp.
;; .kb/tcp-sockets.md, "Read deadlines and the usocket timeout/wait decisions".

(defun usocket::%usock-wfi-result
    (socket-or-sockets ready ready-only timeout start deadline)
  ;; Upstream's two return values: the ready sockets (the original argument
  ;; unless :ready-only) and the time remaining within :timeout (nil once it
  ;; elapsed, or when none was given).
  (declare (optimize (speed 0)))
  (let ((%wfi-now (get-internal-real-time)))
    (values (if ready-only ready socket-or-sockets)
            (if (and deadline (< %wfi-now deadline))
                (- timeout
                   (/ (- %wfi-now start) internal-time-units-per-second))
                nil))))

(defun usocket:wait-for-input
    (socket-or-sockets &key timeout ready-only &allow-other-keys)
  ;; Waits until at least one of the given sockets has readable input, or for a
  ;; listener a connection to accept, asking each every 10 ms (a timeout of 0 asks
  ;; once); without :timeout it waits indefinitely. A REAL wait on every backend with
  ;; sockets: both questions go to the kernel on the interpreter, the JVM and in a
  ;; native executable, and to the host (a read started and withdrawn) on the WASM
  ;; component. The listen is in this function's own body: a program's check of a
  ;; stream operand reaches no internal function, and a closed socket, which is no
  ;; open listener either, has no input to wait for. wait-list objects are not
  ;; supported.
  (declare (optimize (speed 0)))
  (if (null socket-or-sockets)
      (progn
        (when timeout (sleep timeout))
        nil)
      (let* ((%wfi-list
              (if (consp socket-or-sockets)
                  socket-or-sockets
                  (list socket-or-sockets)))
             (%wfi-start (get-internal-real-time))
             (%wfi-deadline
              (if timeout
                  (+ %wfi-start
                     (round (* timeout internal-time-units-per-second)))
                  nil))
             (%wfi-ready nil))
        (do ()
            ((progn
               (dolist (%wfi-s %wfi-list)
                 (let ((%wfi-n (rontolisp::%tcp-pending %wfi-s)))
                   (when (if %wfi-n (> %wfi-n 0) (listen %wfi-s))
                     (setq %wfi-ready (cons %wfi-s %wfi-ready)))))
               (or %wfi-ready
                   (if %wfi-deadline
                       (>= (get-internal-real-time) %wfi-deadline)
                       nil)))
             (usocket::%usock-wfi-result socket-or-sockets (reverse %wfi-ready)
                                         ready-only timeout %wfi-start
                                         %wfi-deadline))
          (sleep 0.01)))))
