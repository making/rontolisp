# uiop/run-program and uiop/launch-program

Two sub-packages start another program. `uiop:run-program` waits for it and
answers what it printed; `uiop:launch-program` leaves it running and answers a
`process-info` to talk to it through. **All 7 and all 19 exports are
implemented.**

The interpreter, the native binary and a compiled `.class`/`.jar` start
programs. Neither WASM backend can, since WASI has no process API: there both
functions, and everything acting on a running program, signal
`uiop:not-implemented-error` with that reason.
[Building a command line](#building-a-command-line) works everywhere.

Every name is reachable through either spelling: `uiop:run-program` and
`uiop/run-program:run-program` are the same function
([The uiop Package](../uiop.md#sub-packages)).

## Running a program to completion

| Function | What it does |
|----------|--------------|
| `uiop:run-program` | run a program, wait for it, and answer its output, its error output and its exit code |
| `uiop:subprocess-error` | the condition a nonzero exit signals, unless `:ignore-error-status` is true |
| `uiop:subprocess-error-code`, `uiop:subprocess-error-command`, `uiop:subprocess-error-process` | its readers. The process is the `process-info`, or `nil` where a shell ran the command |
| `uiop:slurp-input-stream`, `uiop:vomit-output-stream` | read a stream as a string, its lines, its forms, into another stream or through a function; write a string, a stream or a file's contents into one. Upstream's method tables as one dispatch each, so a program cannot add a method |

The command is a list of tokens, run as they are, or a string, which `/bin/sh`
runs. `:force-shell` sends a list through the shell too, and `:directory` is the
working directory.

```console
$ rontolisp -e '(print (uiop:run-program (list "sh" "-c" "echo $((6 * 7))") :output (list :string :stripped t)))'

"42"
```

## Keeping a program running

| Function | What it does |
|----------|--------------|
| `uiop:launch-program` | start a program and answer its `process-info` at once. The command and `:directory` are `run-program`'s |
| `uiop:process-info` | the class of that answer |
| `uiop:process-info-input`, `uiop:process-info-output`, `uiop:process-info-error-output` | the streams to the program's input and from its outputs, each `nil` unless it was started with `:stream` |
| `uiop:process-info-pid` | the process id |
| `uiop:process-alive-p` | whether the program is still running |
| `uiop:wait-process` | wait for the program to exit and answer its exit code |
| `uiop:terminate-process` | ask the program to exit, or kill it with `:urgent t`. `nil` when it had exited already |
| `uiop:close-streams` | close the streams the `process-info` holds |

```console
$ cat talk.lisp
(let* ((process (uiop:launch-program '("tr" "a-z" "A-Z") :input :stream :output :stream))
       (in (uiop:process-info-input process)))
  (write-line "hello" in)
  (close in)
  (print (read-line (uiop:process-info-output process)))
  (print (uiop:wait-process process))
  (uiop:close-streams process))
$ rontolisp talk.lisp

"HELLO"
0
```

- **Read the output before you wait.** A pipe holds a fixed amount, 64 KiB on
  Linux. A program stops when the pipe is full, so `wait-process` on one whose
  output nobody reads can wait for ever. Read the output first, send it to a
  file, or leave it `nil`.
- What you write reaches the program once you call `finish-output` or `close` on
  the stream. Writing to a program that no longer reads signals an error.
- `wait-process` answers 128 plus the signal's number for a program a signal
  ended. Where `terminate-process` sent the signal, its number is the second
  value.

## The stream arguments

Both functions take `:input`, `:output` and `:error-output`:

| Value | What the program reads or writes |
|-------|----------------------------------|
| `nil` (the default) | the null device |
| `:interactive` | this process's own stream |
| a string or a pathname | that file. `:if-input-does-not-exist` is `:error` or `:create`; `:if-output-exists` and `:if-error-output-exists` are `:supersede`, `:append` (the file must exist) or `:error` |
| `t` | `*standard-input*`, `*standard-output*` or `*error-output*` |
| a stream | that stream |
| `:output` | where the output goes, for `:error-output` only |
| `:stream` | a pipe, for `launch-program` only |
| anything else | what `slurp-input-stream` or `vomit-output-stream` makes of it, for `run-program` only: `:string`, `:lines`, `(:string :stripped t)`, a function |

The pipes carry UTF-8 characters, or octets under
`:element-type '(unsigned-byte 8)`.

Only this process's own standard streams can be shared with another program. For
any other stream, the program reads a copy of what is left in it, taken before
the start, and what the program writes is copied into it once the program has
exited: by `run-program` before it returns, by `wait-process` after
`launch-program`.

## Building a command line

| Function | What it does |
|----------|--------------|
| `uiop:escape-sh-command`, `uiop:escape-windows-command`, `uiop:escape-shell-command` | a list of tokens as one command line, for `/bin/sh`, for Windows, or for the host's own shell. A string is a command line already |
| `uiop:escape-sh-token`, `uiop:escape-windows-token`, `uiop:escape-shell-token` | one token, quoted only where it needs it |
| `uiop:escape-command`, `uiop:escape-token`, `uiop:easy-sh-character-p` | what those are written in |

These are string functions, and run on all four backends:

```lisp
(uiop:escape-sh-command '("cc" "-o" "out file" "a$b"))   ; => "cc -o \"out file\" \"a\\$b\""
```
