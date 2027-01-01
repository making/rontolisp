;;;; Third-party: contains code from ASDF 3.3.1 / UIOP (MIT), Copyright (c) 2001-2016
;;;; Daniel Barlow and contributors.
;;;; Notice: THIRD-PARTY-NOTICES.txt, "ASDF".
;;;;
;;;; uiop/run-program -- a program run to completion, and the stream pumps its
;;;; output goes to and its input comes from.
;;;;
;;;; run-program is real on the JVM family and on neither WASM backend:
;;;; launch-program (uiop-launch-program.lisp) starts the program, this waits for
;;;; it. An output to slurp is read through a pipe while the program runs -- one
;;;; of them, as upstream does; the other, and an input to vomit, go through a
;;;; temporary file. WASI has no process API, so there the definition signals
;;;; not-implemented-error with that reason (.kb/uiop.md).
;;;;
;;;; slurp-input-stream and vomit-output-stream are upstream's method tables as
;;;; one dispatch each, like call-with-output (uiop-stream.lisp), so a program
;;;; cannot add a method to them. vomit-output-stream reads a pathname into the
;;;; stream; upstream's pathname method writes the stream to the file, which no
;;;; caller can mean of a source.

(defun uiop/run-program:slurp-input-stream
    (%sis-processor %sis-input &rest %sis-keys &key &allow-other-keys)
  (cond ((functionp %sis-processor) (funcall %sis-processor %sis-input))
        ((consp %sis-processor)
         (apply (first %sis-processor) %sis-input (rest %sis-processor)))
        ((streamp %sis-processor)
         (uiop/stream:copy-stream-to-stream %sis-input %sis-processor
          :linewise (getf %sis-keys :linewise)
          :prefix (getf %sis-keys :prefix)
          :element-type (getf %sis-keys :element-type 'character)
          :buffer-size (getf %sis-keys :buffer-size)))
        ((or (eq %sis-processor 'string) (eq %sis-processor :string))
         (uiop/stream:slurp-stream-string %sis-input
                                          :stripped (getf %sis-keys :stripped)))
        ((eq %sis-processor :lines)
         (uiop/stream:slurp-stream-lines %sis-input
                                         :count (getf %sis-keys :count)))
        ((eq %sis-processor :line)
         (uiop/stream:slurp-stream-line %sis-input :at (getf %sis-keys :at 0)))
        ((eq %sis-processor :forms)
         (uiop/stream:slurp-stream-forms %sis-input
                                         :count (getf %sis-keys :count)))
        ((eq %sis-processor :form)
         (uiop/stream:slurp-stream-form %sis-input :at (getf %sis-keys :at 0)))
        ((eq %sis-processor t)
         (apply #'uiop/run-program:slurp-input-stream *standard-output*
                %sis-input %sis-keys))
        ((null %sis-processor) nil)
        ((pathnamep %sis-processor)
         (uiop/stream:call-with-output-file %sis-processor
                                            (lambda (%sis-out)
                                              (uiop/stream:copy-stream-to-stream
                                               %sis-input %sis-out
                                               :linewise
                                               (getf %sis-keys :linewise)))
                                            :if-exists :supersede))
        (t (uiop/utility:parameter-error "Invalid ~S destination ~S"
                                         'uiop/run-program:slurp-input-stream
                                         %sis-processor))))

(defun uiop/run-program:vomit-output-stream
    (%vos-processor %vos-output &rest %vos-keys &key &allow-other-keys)
  (cond ((functionp %vos-processor) (funcall %vos-processor %vos-output))
        ((consp %vos-processor)
         (apply (first %vos-processor) %vos-output (rest %vos-processor)))
        ((streamp %vos-processor)
         (uiop/stream:copy-stream-to-stream %vos-processor %vos-output
          :linewise (getf %vos-keys :linewise)
          :prefix (getf %vos-keys :prefix)
          :element-type (getf %vos-keys :element-type 'character)
          :buffer-size (getf %vos-keys :buffer-size)))
        ((stringp %vos-processor)
         (princ %vos-processor %vos-output)
         (when (getf %vos-keys :fresh-line) (fresh-line %vos-output))
         (when (getf %vos-keys :terpri) (terpri %vos-output))
         (values))
        ((eq %vos-processor t)
         (apply #'uiop/run-program:vomit-output-stream *standard-input*
                %vos-output %vos-keys))
        ((null %vos-processor) (values))
        ((pathnamep %vos-processor)
         (uiop/stream:call-with-input-file %vos-processor
                                           (lambda (%vos-in)
                                             (uiop/stream:copy-stream-to-stream
                                              %vos-in %vos-output
                                              :linewise
                                              (getf %vos-keys :linewise)))))
        (t (uiop/utility:parameter-error "Invalid ~S source ~S"
                                         'uiop/run-program:vomit-output-stream
                                         %vos-processor))))

;; The readers are defuns over internal ones: each is a member of its own, which
;; a reader the condition defined would not be (UiopLibrary keys a definition by
;; the name it defines).
(define-condition uiop/run-program:subprocess-error (error)
  ((code :initform nil
         :initarg :code
         :reader uiop/run-program::%subprocess-error-code)
   (command :initform nil
            :initarg :command
            :reader uiop/run-program::%subprocess-error-command)
   (process :initform nil
            :initarg :process
            :reader uiop/run-program::%subprocess-error-process))
  (:report
   (lambda (%se-c %se-s)
     (write-string "Subprocess " %se-s)
     (when (uiop/run-program::%subprocess-error-process %se-c)
       (format %se-s "~S~% "
               (uiop/run-program::%subprocess-error-process %se-c)))
     (when (uiop/run-program::%subprocess-error-command %se-c)
       (format %se-s "with command ~S~% "
               (uiop/run-program::%subprocess-error-command %se-c)))
     (write-string "exited with error" %se-s)
     (when (uiop/run-program::%subprocess-error-code %se-c)
       (format %se-s " code ~D"
               (uiop/run-program::%subprocess-error-code %se-c))))))

(defun uiop/run-program:subprocess-error-code (%sec-c)
  (uiop/run-program::%subprocess-error-code %sec-c))

(defun uiop/run-program:subprocess-error-command (%secm-c)
  (uiop/run-program::%subprocess-error-command %secm-c))

(defun uiop/run-program:subprocess-error-process (%sep-c)
  (uiop/run-program::%subprocess-error-process %sep-c))

;; COMMAND and the stream arguments are launch-program's, but for :stream, which
;; only a program left running has a use for, and with anything else a processor
;; the output is slurped into or the input vomited from; a list also goes through
;; /bin/sh under :force-shell. The process value of a subprocess-error is nil
;; where a shell ran the command, as upstream's.
#-rontolisp-wasm
(defun uiop/run-program:run-program (%rp-command &rest %rp-keys &key
                                     ((:ignore-error-status
                                       %rp-ignore-error-status) nil)
                                     ((:force-shell %rp-force-shell) nil)
                                     ((:input %rp-input) nil)
                                     ((:if-input-does-not-exist
                                       %rp-if-input-does-not-exist) :error)
                                     ((:output %rp-output) nil)
                                     ((:if-output-exists %rp-if-output-exists)
                                      :supersede)
                                     ((:error-output %rp-error-output) nil)
                                     ((:if-error-output-exists
                                       %rp-if-error-output-exists) :supersede)
                                     ((:element-type %rp-element-type)
                                      uiop/stream:*default-stream-element-type*)
                                     ((:directory %rp-directory) nil)
                                     &allow-other-keys)
  (declare (ignore %rp-keys))
  (let ((%rp-shell-p (or %rp-force-shell (stringp %rp-command)))
        (%rp-files (list nil nil nil))
        (%rp-results (list nil nil nil))
        (%rp-code nil))
    (labels ((%rp-processor-p (%rp-spec)
               (not
                (or (member %rp-spec '(nil t :interactive :output))
                    (stringp %rp-spec) (pathnamep %rp-spec)
                    (streamp %rp-spec))))
             (%rp-call (%rp-fun %rp-spec %rp-stream)
               (if (consp %rp-spec)
                   (apply %rp-fun (first %rp-spec) %rp-stream (rest %rp-spec))
                   (funcall %rp-fun %rp-spec %rp-stream)))
             (%rp-slurp (%rp-index %rp-spec %rp-stream)
               (setf (nth %rp-index %rp-results)
                     (%rp-call #'uiop/run-program:slurp-input-stream %rp-spec
                               %rp-stream)))
             (%rp-file (%rp-index)
               (setf (nth %rp-index %rp-files)
                     (%temp-file-name
                      (namestring
                       (uiop/pathname:ensure-directory-pathname
                        (uiop/stream:default-temporary-directory)))
                      "uiop-run-program-" "" "tmp"))))
      (let ((%rp-active
             (cond ((%rp-processor-p %rp-output) 1)
                   ((%rp-processor-p %rp-error-output) 2))))
        (when (member :stream (list %rp-input %rp-output %rp-error-output))
          (uiop/utility:parameter-error
           "~S: ~S is not allowed as synchronous I/O redirection argument"
           'uiop/run-program:run-program :stream))
        (when (or (eq %rp-input :output) (eq %rp-output :output))
          (uiop/utility:parameter-error "~S does not allow ~S as a ~S spec"
           'uiop/run-program:run-program
           :output (if (eq %rp-output :output) :output :input)))
        (unwind-protect (let ((%rp-process
                               (uiop/launch-program:launch-program
                                (if (and %rp-force-shell (consp %rp-command))
                                    (uiop/launch-program:escape-sh-command
                                     (cons "exec"
                                           (mapcar
                                            (lambda (%rp-token)
                                              (if (pathnamep %rp-token)
                                                  (uiop/filesystem:native-namestring
                                                   %rp-token)
                                                  %rp-token)) %rp-command)))
                                    %rp-command)
                                :input (cond ((not (%rp-processor-p %rp-input))
                                              %rp-input)
                                             (t
                                              (uiop/stream:call-with-output-file
                                               (%rp-file 0)
                                               (lambda (%rp-out)
                                                 (%rp-call #'uiop/run-program:vomit-output-stream
                                                           %rp-input %rp-out))
                                               :element-type %rp-element-type)
                                              (nth 0 %rp-files)))
                                :if-input-does-not-exist
                                %rp-if-input-does-not-exist
                                :output (if (eql %rp-active 1)
                                            :stream %rp-output)
                                :if-output-exists %rp-if-output-exists
                                :error-output
                                (cond ((not (%rp-processor-p %rp-error-output))
                                       %rp-error-output)
                                      ((eql %rp-active 2) :stream)
                                      (t (%rp-file 2)))
                                :if-error-output-exists
                                (if (nth 2 %rp-files)
                                    :supersede %rp-if-error-output-exists)
                                :element-type %rp-element-type
                                :directory %rp-directory)))
                          (unwind-protect (case %rp-active
                                            (1 (%rp-slurp 1 %rp-output
                                                          (uiop/launch-program:process-info-output
                                                           %rp-process)))
                                            (2 (%rp-slurp 2 %rp-error-output
                                                          (uiop/launch-program:process-info-error-output
                                                           %rp-process))))
                            (uiop/launch-program:close-streams %rp-process)
                            (setq %rp-code
                                  (values
                                   (uiop/launch-program:wait-process
                                    %rp-process))))
                          (when (nth 2 %rp-files)
                            (uiop/stream:call-with-input-file (nth 2 %rp-files)
                             (lambda (%rp-in)
                               (%rp-slurp 2 %rp-error-output %rp-in))
                             :element-type %rp-element-type))
                          (unless (or %rp-ignore-error-status (eql %rp-code 0))
                            (cerror "IGNORE-ERROR-STATUS"
                                    'uiop/run-program:subprocess-error
                                    :command %rp-command
                                    :code %rp-code
                                    :process (if %rp-shell-p nil %rp-process))))
          (dolist (%rp-name %rp-files)
            (when %rp-name (uiop/filesystem:delete-file-if-exists %rp-name))))))
    (values (nth 1 %rp-results) (nth 2 %rp-results) %rp-code)))

#+rontolisp-wasm
(defun uiop/run-program:run-program (%rp-command &rest %rp-keys)
  (declare (ignore %rp-command %rp-keys))
  (uiop/utility:not-implemented-error "UIOP/RUN-PROGRAM:RUN-PROGRAM"
   "-- no WASM backend starts a process: WASI has no process API"))
