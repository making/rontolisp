;; Stub core whose only purpose is to make `wasm-tools component new` emit the WASI 0.3
;; imports for import-block.bin. Imports every function of each interface the block
;; imports: those the adapter binds, and the rest, which a program's own binding of the
;; interface takes from the block (WasmComponentBuilder.BLOCK_INTERFACES) -- a second import
;; of it being invalid. A function nothing binds is pruned out of every --optimize build,
;; so the rest are declared after the adapter's in each interface, where they leave its
;; members' order as it was. Exports a memory + cabi_realloc + run.
(module
  (import "wasi:cli/stdout@0.3.0" "write-via-stream" (func (param i32) (result i32)))
  (import "wasi:cli/stderr@0.3.0" "write-via-stream" (func (param i32) (result i32)))
  (import "wasi:cli/stdin@0.3.0" "read-via-stream" (func (param i32)))
  (import "wasi:cli/environment@0.3.0" "get-environment" (func (param i32)))
  ;; get-arguments is bound by environment.lisp (%host-argv), not by the adapter --
  ;; the block declares it so a program that reads its command line can bind it FROM
  ;; the block, a second import of this interface being invalid.
  (import "wasi:cli/environment@0.3.0" "get-arguments" (func (param i32)))
  (import "wasi:cli/environment@0.3.0" "get-initial-cwd" (func (param i32)))
  (import "wasi:clocks/system-clock@0.3.0" "now" (func (param i32)))
  (import "wasi:clocks/system-clock@0.3.0" "get-resolution" (func (result i64)))
  (import "wasi:clocks/monotonic-clock@0.3.0" "now" (func (result i64)))
  (import "wasi:clocks/monotonic-clock@0.3.0" "[async-lower]wait-for" (func (param i64) (result i32)))
  (import "wasi:clocks/monotonic-clock@0.3.0" "get-resolution" (func (result i64)))
  (import "wasi:clocks/monotonic-clock@0.3.0" "[async-lower]wait-until" (func (param i64) (result i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.read-via-stream" (func (param i32 i64 i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.append-via-stream" (func (param i32 i32) (result i32)))
  ;; write-via-stream is what an :io / :if-exists :overwrite stream writes through:
  ;; it takes the byte OFFSET, which append-via-stream cannot express, and the
  ;; adapter tracks that offset per fd anyway for the read side.
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.write-via-stream" (func (param i32 i32 i64) (result i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.open-at" (func (param i32 i32 i32 i32 i32 i32 i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.read-directory" (func (param i32 i32)))
  ;; descriptor.stat is an async func with no params; the SYNC (blocking) lowering
  ;; flattens to (self, retptr) and the adapter reads descriptor-stat out of the retptr.
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.stat" (func (param i32 i32)))
  ;; create-directory-at / unlink-file-at are async funcs taking one string; the SYNC
  ;; lowering flattens to (self, path_ptr, path_len, retptr) and the adapter reads the
  ;; result<_, error-code> discriminant out of the retptr.
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.create-directory-at" (func (param i32 i32 i32 i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.unlink-file-at" (func (param i32 i32 i32 i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.remove-directory-at" (func (param i32 i32 i32 i32)))
  ;; stat-at is an async func taking path-flags and a string; the SYNC lowering flattens
  ;; to (self, path_flags, path_ptr, path_len, retptr), the result<descriptor-stat,
  ;; error-code> landing in the retptr like descriptor.stat's.
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.stat-at" (func (param i32 i32 i32 i32 i32)))
  ;; readlink-at is an async func taking one string and answering one; the SYNC
  ;; lowering flattens to (self, path_ptr, path_len, retptr), the result<string,
  ;; error-code> landing in the retptr with the string lifted through cabi_realloc.
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.readlink-at" (func (param i32 i32 i32 i32)))
  ;; rename-at is an async func taking two strings and a borrowed descriptor; the SYNC
  ;; lowering flattens to (self, old_ptr, old_len, new_desc, new_ptr, new_len, retptr).
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.rename-at" (func (param i32 i32 i32 i32 i32 i32 i32)))
  ;; set-times-at is an async func taking path-flags, a string and two new-timestamp
  ;; variants (a case, then an instant's seconds and nanoseconds); the SYNC lowering
  ;; flattens to (self, path_flags, path_ptr, path_len, 2 x (case, seconds, nanoseconds),
  ;; retptr).
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.set-times-at" (func (param i32 i32 i32 i32 i32 i64 i32 i32 i64 i32 i32)))
  ;; symlink-at is an async func taking two strings; the SYNC lowering flattens to
  ;; (self, old_ptr, old_len, new_ptr, new_len, retptr).
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.symlink-at" (func (param i32 i32 i32 i32 i32 i32)))
  ;; link-at is an async func taking path-flags, a string, a borrowed descriptor and a
  ;; string; the SYNC lowering flattens to (self, old_flags, old_ptr, old_len, new_desc,
  ;; new_ptr, new_len, retptr).
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.link-at" (func (param i32 i32 i32 i32 i32 i32 i32 i32)))
  ;; metadata-hash-at is an async func taking path-flags and a string; the SYNC lowering
  ;; flattens to (self, path_flags, path_ptr, path_len, retptr), the result<
  ;; metadata-hash-value, error-code> landing in the retptr (lower @8, upper @16).
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.metadata-hash-at" (func (param i32 i32 i32 i32 i32)))
  ;; The descriptor's functions no adapter member binds, each lowered SYNCHRONOUSLY
  ;; where it is an async func: (self, its parameters flat, retptr).
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.advise" (func (param i32 i64 i64 i32 i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.sync-data" (func (param i32 i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.get-flags" (func (param i32 i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.get-type" (func (param i32 i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.set-size" (func (param i32 i64 i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.set-times" (func (param i32 i32 i64 i32 i32 i64 i32 i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.sync" (func (param i32 i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.is-same-object" (func (param i32 i32) (result i32)))
  (import "wasi:filesystem/types@0.3.0" "[method]descriptor.metadata-hash" (func (param i32 i32)))
  (import "wasi:filesystem/preopens@0.3.0" "get-directories" (func (param i32)))
  (import "wasi:random/random@0.3.0" "get-random-u64" (func (result i64)))
  (import "wasi:random/random@0.3.0" "get-random-bytes" (func (param i64 i32)))
  ;; get-terminal-* answer option<terminal-*>, two flat values, so the lowering returns
  ;; through a retptr; the handle is dropped through its resource's own drop.
  (import "wasi:cli/terminal-stdin@0.3.0" "get-terminal-stdin" (func (param i32)))
  (import "wasi:cli/terminal-stdout@0.3.0" "get-terminal-stdout" (func (param i32)))
  (import "wasi:cli/terminal-stderr@0.3.0" "get-terminal-stderr" (func (param i32)))
  (import "wasi:cli/terminal-input@0.3.0" "[resource-drop]terminal-input" (func (param i32)))
  (import "wasi:cli/terminal-output@0.3.0" "[resource-drop]terminal-output" (func (param i32)))
  (memory (export "memory") 6)
  (global $hp (mut i32) (i32.const 65536))
  (func (export "cabi_realloc") (param i32 i32 i32 i32) (result i32) (global.get $hp))
  (func (export "run") (result i32) (i32.const 0)))
