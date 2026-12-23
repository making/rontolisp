(module
  ;; Shared memory + the canonical-ABI allocator of a rontolisp component -- a served one's
  ;; too, raised to the sixteen pages its preview1 bridge imports.
  ;;
  ;; cabi_realloc bumps the rontolisp core's OWN heap pointer (the HEAP_PTR cell at
  ;; linear address 84) instead of keeping a private bump region: the component's one
  ;; memory has several writers (this allocator, the preview1 adapter's page-5 scratch,
  ;; the core's static data / intern pool / heap), and a private region starting at a
  ;; fixed address collides with the core's static data as soon as the program is big
  ;; enough to reach it. Advancing HEAP_PTR puts the bytes under the core's own
  ;; discipline, that of its __ronto_alloc: the core's transient string scratch sits
  ;; above HEAP_PTR, and what a call lowered is popped with the staging of the wrapper
  ;; that made the call, once lifted. The old/old-size params are ignored (a UTF-8 guest
  ;; is only ever asked for fresh exact-size allocations).
  ;;
  ;; The cell is zero until the core module's data segments install the program's
  ;; heapBase at instantiation; canonical calls only happen after instantiation, so
  ;; the allocator never runs against the uninitialized cell.
  (type (;0;) (func (param i32 i32 i32 i32) (result i32)))
  (memory (;0;) 6)
  (export "memory" (memory 0))
  (export "cabi_realloc" (func 0))
  (export "async" (func 1))
  ;; Local 4 is the address answered. It goes unnamed: a name would cost every component
  ;; a name section.
  (func (;0;) (type 0) (param i32 i32 i32 i32) (result i32)
    (local i32)
    ;; r = (mem[84] + align-1) & ~(align-1)
    (local.set 4
      (i32.and
        (i32.add (i32.load (i32.const 84)) (i32.sub (local.get 2) (i32.const 1)))
        (i32.xor (i32.sub (local.get 2) (i32.const 1)) (i32.const -1))))
    ;; mem[84] = (r + size + 7) & ~7 -- keep HEAP_PTR 8-aligned like __ronto_alloc
    (i32.store (i32.const 84)
      (i32.and
        (i32.add (i32.add (local.get 4) (local.get 3)) (i32.const 7))
        (i32.const -8)))
    ;; grow so [r, r+size) is in-bounds before the host writes into it
    (if (i32.gt_u
          (i32.shr_u (i32.add (i32.add (local.get 4) (local.get 3)) (i32.const 0xffff))
            (i32.const 16))
          (memory.size))
      (then
        (drop (memory.grow
          (i32.sub
            (i32.shr_u (i32.add (i32.add (local.get 4) (local.get 3)) (i32.const 0xffff))
              (i32.const 16))
            (memory.size))))))
    (local.get 4))
  ;; "async": the allocator an ASYNC-lowered call's answer is lowered through. The host
  ;; lowers that answer when the callee returns (the canonical ABI's on_resolve), which
  ;; can be while the guest waits inside ANOTHER call's wrapper -- a :blocking call, a
  ;; stream write, a future read, a -wait -- and that wrapper pops HEAP_PTR to its mark on
  ;; its way out, handing these bytes out again before the answer is lifted. So this one
  ;; also raises the floor no wrapper pops below -- the cell at 172, the interned-symbol
  ;; high-water a component's core never writes -- to the heap top past the answer.
  (func (;1;) (type 0) (param i32 i32 i32 i32) (result i32)
    (call 0 (local.get 0) (local.get 1) (local.get 2) (local.get 3))
    (i32.store (i32.const 172) (i32.load (i32.const 84))))
)
