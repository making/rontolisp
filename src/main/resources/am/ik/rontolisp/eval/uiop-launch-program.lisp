;;;; Third-party: contains code from ASDF 3.3.1 / UIOP (MIT), Copyright (c) 2001-2016
;;;; Daniel Barlow and contributors.
;;;; Notice: THIRD-PARTY-NOTICES.txt, "ASDF".
;;;;
;;;; uiop/launch-program -- a program started and left running, and escaping a
;;;; command line for a shell.
;;;;
;;;; The escape family is upstream's, and pure string work on every backend: it
;;;; quotes a token or a whole command for /bin/sh or for a Windows command line
;;;; and starts nothing. Upstream's private helpers (requires-escaping-p,
;;;; easy-windows-character-p and the two within-double-quotes escapers) are
;;;; local functions of their one caller each, since a resource defines only
;;;; what uiop exports (.kb/uiop.md). An escaper argument is any function
;;;; designator, as upstream's.
;;;;
;;;; launch-program is real on the JVM family and on neither WASM backend. It
;;;; starts the program through rontolisp::%launch-program -- runtime/RontoProcess
;;;; on the interpreter and in a compiled class alike. WASI has no process API,
;;;; so there it and every function acting on a running program signal
;;;; not-implemented-error with that reason; the process-info class, its stream
;;;; readers and close-streams are the same Lisp everywhere.

(defun uiop/launch-program:easy-sh-character-p (%esc-x)
  (or (alphanumericp %esc-x) (find %esc-x "+-_.,%@:/=")))

;; ESCAPER is called with the token, the stream and, given a QUOTE, :quote QUOTE.
(defun uiop/launch-program:escape-token (%et-token &key
                                         ((:stream %et-stream) nil)
                                         ((:quote %et-quote) nil)
                                         ((:good-chars %et-good-chars) nil)
                                         ((:bad-chars %et-bad-chars) nil)
                                         ((:escaper %et-escaper) nil))
  (let ((%et-needs
         (cond ((and %et-good-chars %et-bad-chars)
                (uiop/utility:parameter-error
                 "~S: only one of good-chars and bad-chars can be provided"
                 'uiop/launch-program:escape-token))
               ((functionp %et-good-chars) (complement %et-good-chars))
               ((functionp %et-bad-chars) %et-bad-chars)
               ((and %et-good-chars (typep %et-good-chars 'sequence))
                (lambda (%et-c) (not (find %et-c %et-good-chars))))
               ((and %et-bad-chars (typep %et-bad-chars 'sequence))
                (lambda (%et-c) (find %et-c %et-bad-chars)))
               (t (uiop/utility:parameter-error "~S: no good-char criterion"
                   'uiop/launch-program:escape-token)))))
    (if (some %et-needs %et-token)
        (uiop/stream:with-output (%et-stream)
          (apply %et-escaper %et-token %et-stream
                 (when %et-quote (list :quote %et-quote))))
        (uiop/stream:output-string %et-token %et-stream))))

;; Within double quotes, a backslash before each of $ ` \ and ".
(defun uiop/launch-program:escape-sh-token (%est-token &optional %est-s)
  (uiop/launch-program:escape-token %est-token
   :stream %est-s
   :quote #\"
   :good-chars #'uiop/launch-program:easy-sh-character-p
   :escaper (lambda (%est-x %est-out &key ((:quote %est-quote) t))
              (when %est-quote (princ #\" %est-out))
              (loop for %est-c across %est-x
                    do (when (find %est-c "$`\\\"") (princ #\\ %est-out))
                      (princ %est-c %est-out))
              (when %est-quote (princ #\" %est-out)))))

;; CommandLineToArgv's rules: a backslash run is doubled before a quote and at
;; the end, kept as it is anywhere else.
(defun uiop/launch-program:escape-windows-token (%ewt-token &optional %ewt-s)
  (uiop/launch-program:escape-token %ewt-token
                                    :stream %ewt-s
                                    :good-chars
                                    (lambda (%ewt-c)
                                      (or (alphanumericp %ewt-c)
                                          (find %ewt-c "+-_.,@:/=")))
                                    :quote nil
                                    :escaper
                                    (lambda (%ewt-x &optional %ewt-out)
                                      (flet ((%ewt-issue (%ewt-c)
                                               (princ %ewt-c %ewt-out))
                                             (%ewt-backslashes (%ewt-n)
                                               (loop repeat %ewt-n
                                                     do (princ #\\ %ewt-out))))
                                        (let ((%ewt-l (length %ewt-x))
                                              (%ewt-i 0))
                                          (%ewt-issue #\")
                                          (loop while (< %ewt-i %ewt-l)
                                                do
                                                  (let ((%ewt-c
                                                         (char %ewt-x %ewt-i)))
                                                    (cond ((eql %ewt-c #\")
                                                           (%ewt-backslashes 1)
                                                           (%ewt-issue #\")
                                                           (setq %ewt-i
                                                                 (+ %ewt-i 1)))
                                                          ((eql %ewt-c #\\)
                                                           (let* ((%ewt-j
                                                                   (and (<
                                                                         (+
                                                                          %ewt-i
                                                                          1)
                                                                         %ewt-l)
                                                                        (position-if-not
                                                                         (lambda (%ewt-d)
                                                                           (eql %ewt-d
                                                                                #\\))
                                                                         %ewt-x
                                                                         :start
                                                                         (+
                                                                          %ewt-i
                                                                          1))))
                                                                  (%ewt-n
                                                                   (- (or %ewt-j
                                                                       %ewt-l)
                                                                      %ewt-i)))
                                                             (cond
                                                              ((null %ewt-j)
                                                               (%ewt-backslashes
                                                                (* 2 %ewt-n))
                                                               (setq %ewt-i
                                                                     %ewt-l))
                                                              ((eql (char %ewt-x
                                                                     %ewt-j)
                                                                    #\")
                                                               (%ewt-backslashes
                                                                (+ 1
                                                                 (* 2 %ewt-n)))
                                                               (%ewt-issue #\")
                                                               (setq %ewt-i
                                                                (+ %ewt-j 1)))
                                                              (t
                                                               (%ewt-backslashes
                                                                %ewt-n)
                                                               (setq %ewt-i
                                                                     %ewt-j)))))
                                                          (t
                                                           (%ewt-issue %ewt-c)
                                                           (setq %ewt-i
                                                            (+ %ewt-i 1))))))
                                          (%ewt-issue #\"))))))

(defun uiop/launch-program:escape-shell-token (%esht-token &optional %esht-s)
  (cond ((uiop/os:os-unix-p)
         (uiop/launch-program:escape-sh-token %esht-token %esht-s))
        ((uiop/os:os-windows-p)
         (uiop/launch-program:escape-windows-token %esht-token %esht-s))))

;; A string is a command line already; a list is its tokens, escaped and spaced.
(defun uiop/launch-program:escape-command (%ec-command &optional %ec-s
                                                       (%ec-escaper
                                                        #'uiop/launch-program:escape-shell-token))
  (etypecase %ec-command
    (string (uiop/stream:output-string %ec-command %ec-s))
    (list (uiop/stream:with-output (%ec-s)
            (let ((%ec-first t))
              (dolist (%ec-token %ec-command)
                (unless %ec-first (princ #\Space %ec-s))
                (setq %ec-first nil)
                (funcall %ec-escaper %ec-token %ec-s)))))))

(defun uiop/launch-program:escape-windows-command
    (%ewc-command &optional %ewc-s)
  (uiop/launch-program:escape-command %ewc-command %ewc-s
   #'uiop/launch-program:escape-windows-token))

(defun uiop/launch-program:escape-sh-command (%esc-command &optional %esc-s)
  (uiop/launch-program:escape-command %esc-command %esc-s
                                      #'uiop/launch-program:escape-sh-token))

(defun uiop/launch-program:escape-shell-command
    (%eshc-command &optional %eshc-stream)
  (uiop/launch-program:escape-command %eshc-command %eshc-stream
                                      #'uiop/launch-program:escape-shell-token))

;; Upstream's slots, PROCESS the host's handle and the two codes filled in by the
;; wait-process that saw the program exit. SIGNALS holds what terminate-process
;; sent, and COPIES what wait-process still has to write into a Lisp stream: a
;; stream over what the program wrote, consed onto its target.
(defclass uiop/launch-program:process-info ()
  ((process :initform nil :initarg :process)
   (input-stream :initform nil :initarg :input-stream)
   (output-stream :initform nil :initarg :output-stream)
   (error-output-stream :initform nil :initarg :error-output-stream)
   (exit-code :initform nil) (signal-code :initform nil) (signals :initform nil)
   (copies :initform nil :initarg :copies)))

(defun uiop/launch-program:process-info-input (%pii-info)
  (slot-value %pii-info 'input-stream))

(defun uiop/launch-program:process-info-output (%pio-info)
  (slot-value %pio-info 'output-stream))

(defun uiop/launch-program:process-info-error-output (%pie-info)
  (slot-value %pie-info 'error-output-stream))

(defun uiop/launch-program:close-streams (%cst-info)
  (dolist (%cst-slot '(error-output-stream input-stream output-stream))
    (let ((%cst-stream (slot-value %cst-info %cst-slot)))
      (when %cst-stream (close %cst-stream)))))

;; COMMAND is a list of tokens run as they are, or a string /bin/sh runs. A
;; stream argument is nil (the null device), :interactive (this process's own),
;; :stream (a pipe, whose other end the process-info answers), a string or a
;; pathname (a file), t or a Lisp stream, and for the error output also :output
;; (where the output goes). A Lisp stream over the process's own descriptor is
;; that descriptor; of any other the program reads a copy of what is left, taken
;; before it starts, and what it writes for one wait-process copies. The pipes
;; move characters, or octets under :element-type '(unsigned-byte 8).
#-rontolisp-wasm
(defun uiop/launch-program:launch-program (%lp-command &key
                                           ((:input %lp-input) nil)
                                           ((:if-input-does-not-exist
                                             %lp-if-input-does-not-exist)
                                            :error) ((:output %lp-output) nil)
                                           ((:if-output-exists
                                             %lp-if-output-exists) :supersede)
                                           ((:error-output %lp-error-output)
                                            nil)
                                           ((:if-error-output-exists
                                             %lp-if-error-output-exists)
                                            :supersede)
                                           ((:element-type %lp-element-type)
                                            uiop/stream:*default-stream-element-type*)
                                           ((:directory %lp-directory) nil)
                                           &allow-other-keys)
  (let ((%lp-octets (equal %lp-element-type '(unsigned-byte 8)))
        (%lp-modes 0)
        (%lp-paths (list nil nil nil))
        (%lp-temporaries nil)
        (%lp-copies nil)
        (%lp-process nil))
    (labels ((%lp-token (%lp-x)
               (let ((%lp-s
                      (if (pathnamep %lp-x)
                          (uiop/filesystem:native-namestring %lp-x)
                          %lp-x)))
                 (unless (stringp %lp-s)
                   (uiop/utility:parameter-error "~S: ~S is no command token"
                    'uiop/launch-program:launch-program %lp-x))
                 (when (find (code-char 0) %lp-s)
                   (uiop/utility:parameter-error
                    "~S: a command token cannot hold a NUL character: ~S"
                    'uiop/launch-program:launch-program %lp-s))
                 %lp-s))
             ;; Whether the stream is this process's own descriptor INDEX.
             (%lp-own-p (%lp-index %lp-stream)
               (and (if (eq %lp-stream t)
                        (< %lp-index 2)
                        (and (%obj-is %lp-stream '%stream)
                             (eq (%obj-ref %lp-stream 1)
                                 (nth %lp-index
                                      '(:standard-input
                                        :standard-output :standard)))))
                    (rontolisp::%own-standard-p %lp-index)))
             ;; The file an argument names, there and emptied as its option says.
             ;; The merge is what makes the program open the file probed here, which
             ;; must not be merged again.
             (%lp-file (%lp-index %lp-spec %lp-if)
               (let ((%lp-name
                      (uiop/filesystem:native-namestring
                       (merge-pathnames %lp-spec))))
                 (let ((*default-pathname-defaults* #P""))
                   (cond ((> %lp-index 0)
                          (ecase %lp-if ((:supersede :append :error)))
                          (uiop/stream:call-with-output-file %lp-name #'identity
                                                             :if-exists %lp-if
                                                             :if-does-not-exist
                                                             (if (eq %lp-if
                                                                     :append)
                                                                 :error
                                                                 :create)))
                         (t
                          (ecase %lp-if ((:error :create)))
                          (unless (probe-file %lp-name)
                            (when (eq %lp-if :error)
                              (error 'file-error
                                     :pathname %lp-name
                                     :format-control
                                     "~S: the input file ~A does not exist"
                                     :format-arguments
                                     (list 'uiop/launch-program:launch-program
                                           %lp-name)))
                            (uiop/stream:call-with-output-file %lp-name
                                                               #'identity)))))
                 %lp-name))
             (%lp-redirect (%lp-index %lp-role %lp-spec %lp-if)
               (let ((%lp-stream
                      (if (eq %lp-spec t)
                          (nth %lp-index
                               (list *standard-input* *standard-output*
                                     *error-output*))
                          %lp-spec)))
                 (cond ((null %lp-stream))
                       ((or (stringp %lp-stream) (pathnamep %lp-stream))
                        (setf (nth %lp-index %lp-paths)
                              (%lp-file %lp-index %lp-stream %lp-if)))
                       ((eq %lp-stream :stream)
                        (setq %lp-modes (logior %lp-modes (ash 16 %lp-index))))
                       ((or (eq %lp-stream :interactive)
                            (%lp-own-p %lp-index %lp-stream))
                        (setq %lp-modes (logior %lp-modes (ash 1 %lp-index))))
                       ((eq %lp-stream :output)
                        (unless (eql %lp-index 2)
                          (uiop/utility:parameter-error
                           "~S IO specifier invalid for ~S"
                           :output %lp-role))
                        (setq %lp-modes (logior %lp-modes 8)))
                       ((not (streamp %lp-stream))
                        (uiop/utility:parameter-error
                         "Incorrect I/O specifier ~S for ~S" %lp-stream
                         %lp-role))
                       (t (%lp-through-file %lp-index %lp-stream)))))
             ;; The file standing for a Lisp stream: written now, or read once
             ;; the program has exited.
             (%lp-through-file (%lp-index %lp-stream)
               (let ((%lp-type
                      (if (equal (stream-element-type %lp-stream)
                                 '(unsigned-byte 8))
                          '(unsigned-byte 8)
                          'character))
                     (%lp-file
                      (%temp-file-name
                       (namestring
                        (uiop/pathname:ensure-directory-pathname
                         (uiop/stream:default-temporary-directory)))
                       "uiop-launch-program-" "" "tmp")))
                 (push %lp-file %lp-temporaries)
                 (setf (nth %lp-index %lp-paths) %lp-file)
                 (uiop/stream:call-with-output-file %lp-file
                  (lambda (%lp-out)
                    (when (eql %lp-index 0)
                      (uiop/stream:copy-stream-to-stream %lp-stream %lp-out
                       :element-type %lp-type)))
                  :element-type %lp-type)
                 (unless (eql %lp-index 0)
                   (push (cons (if (eq %lp-type 'character)
                                   (open %lp-file)
                                   (open %lp-file
                                         :element-type '(unsigned-byte 8)))
                               %lp-stream) %lp-copies))))
             (%lp-pipe (%lp-index)
               (when (logtest %lp-modes (ash 16 %lp-index))
                 (let ((%lp-stream
                        (%obj-new '%stream
                                  (rontolisp::%process-stream %lp-process
                                                              %lp-index
                                                              %lp-octets)
                                  :file nil nil nil
                                  (logior (if (eql %lp-index 0) 2 1)
                                          (if %lp-octets 8 4)))))
                   ;; what stream-element-type answers, which the interpreter's
                   ;; stream table knows of itself
                   #+rontolisp-jvm
                   (when %lp-octets
                     (%file-stream-register %lp-stream 1 nil
                                            '(unsigned-byte 8)))
                   %lp-stream))))
      (unwind-protect (let ((%lp-argv
                             (cond ((stringp %lp-command)
                                    (list "/bin/sh" "-c"
                                          (%lp-token %lp-command)))
                                   ((consp %lp-command)
                                    (mapcar #'%lp-token %lp-command))
                                   (t (error 'type-error
                                       :datum %lp-command
                                       :expected-type '(or string cons))))))
                        (%lp-redirect 0
                                      :input %lp-input
                                      %lp-if-input-does-not-exist)
                        (%lp-redirect 1 :output %lp-output %lp-if-output-exists)
                        (%lp-redirect 2
                                      :error-output %lp-error-output
                                      %lp-if-error-output-exists)
                        ;; What this process wrote before the program writes to
                        ;; the same descriptors comes first.
                        (finish-output *standard-output*)
                        (finish-output *error-output*)
                        (setq %lp-process
                              (rontolisp::%launch-program
                               (with-output-to-string (%lp-joined)
                                 (let ((%lp-first t))
                                   (dolist (%lp-arg %lp-argv)
                                     (unless %lp-first
                                       (write-char (code-char 0) %lp-joined))
                                     (setq %lp-first nil)
                                     (write-string %lp-arg %lp-joined))))
                               (and %lp-directory
                                    (uiop/filesystem:native-namestring
                                     %lp-directory)) (nth 0 %lp-paths)
                               (nth 1 %lp-paths) (nth 2 %lp-paths) %lp-modes)))
        ;; The program and the copies hold their files open, so no name of one
        ;; outlives the start.
        (unless %lp-process
          (dolist (%lp-copied %lp-copies) (close (car %lp-copied))))
        (mapc #'uiop/filesystem:delete-file-if-exists %lp-temporaries))
      (make-instance 'uiop/launch-program:process-info
                     :process %lp-process
                     :copies %lp-copies
                     :input-stream (%lp-pipe 0)
                     :output-stream (%lp-pipe 1)
                     :error-output-stream (%lp-pipe 2)))))

;; The second value is the number of the signal terminate-process ended the
;; program with. The host answers 128 plus the number for any other signal too,
;; which an exit code of the program's own reads like: those give the code alone.
#-rontolisp-wasm
(defun uiop/launch-program:wait-process (%wp-info)
  (let ((%wp-process (slot-value %wp-info 'process)))
    (when (and %wp-process (null (slot-value %wp-info 'exit-code)))
      (let ((%wp-code
             (or (rontolisp::%process-wait %wp-process)
                 (error "~S: interrupted while waiting for the program to exit"
                        'uiop/launch-program:wait-process))))
        (setf (slot-value %wp-info 'exit-code) %wp-code)
        (when (member (- %wp-code 128) (slot-value %wp-info 'signals))
          (setf (slot-value %wp-info 'signal-code) (- %wp-code 128)))
        (loop while (slot-value %wp-info 'copies)
              do
                (let ((%wp-copy (pop (slot-value %wp-info 'copies))))
                  (unwind-protect (uiop/stream:copy-stream-to-stream
                                   (car %wp-copy) (cdr %wp-copy)
                                   :element-type
                                   (stream-element-type (car %wp-copy)))
                    (close (car %wp-copy))))))))
  (let ((%wp-signal (slot-value %wp-info 'signal-code)))
    (if %wp-signal
        (values (slot-value %wp-info 'exit-code) %wp-signal)
        (slot-value %wp-info 'exit-code))))

#-rontolisp-wasm
(defun uiop/launch-program:process-alive-p (%pa-info)
  (and (null (slot-value %pa-info 'exit-code)) (slot-value %pa-info 'process)
       (rontolisp::%process-alive-p (slot-value %pa-info 'process))))

#-rontolisp-wasm
(defun uiop/launch-program:process-info-pid (%pip-info)
  (and (slot-value %pip-info 'process)
       (rontolisp::%process-pid (slot-value %pip-info 'process))))

#-rontolisp-wasm
(defun uiop/launch-program:terminate-process
    (%tp-info &key ((:urgent %tp-urgent) nil))
  (when (and (slot-value %tp-info 'process)
             (rontolisp::%process-terminate (slot-value %tp-info 'process)
                                            %tp-urgent))
    (push (if %tp-urgent 9 15) (slot-value %tp-info 'signals))
    t))

#+rontolisp-wasm
(defun uiop/launch-program:launch-program (%lp-command &rest %lp-keys)
  (declare (ignore %lp-command %lp-keys))
  (uiop/utility:not-implemented-error "UIOP/LAUNCH-PROGRAM:LAUNCH-PROGRAM"
   "-- no WASM backend starts a process: WASI has no process API"))

#+rontolisp-wasm
(defun uiop/launch-program:wait-process (%wp-info)
  (declare (ignore %wp-info))
  (uiop/utility:not-implemented-error "UIOP/LAUNCH-PROGRAM:WAIT-PROCESS"
   "-- no WASM backend starts a process: WASI has no process API"))

#+rontolisp-wasm
(defun uiop/launch-program:process-alive-p (%pa-info)
  (declare (ignore %pa-info))
  (uiop/utility:not-implemented-error "UIOP/LAUNCH-PROGRAM:PROCESS-ALIVE-P"
   "-- no WASM backend starts a process: WASI has no process API"))

#+rontolisp-wasm
(defun uiop/launch-program:process-info-pid (%pip-info)
  (declare (ignore %pip-info))
  (uiop/utility:not-implemented-error "UIOP/LAUNCH-PROGRAM:PROCESS-INFO-PID"
   "-- no WASM backend starts a process: WASI has no process API"))

#+rontolisp-wasm
(defun uiop/launch-program:terminate-process
    (%tp-info &key ((:urgent %tp-urgent) nil))
  (declare (ignore %tp-info %tp-urgent))
  (uiop/utility:not-implemented-error "UIOP/LAUNCH-PROGRAM:TERMINATE-PROCESS"
   "-- no WASM backend starts a process: WASI has no process API"))
