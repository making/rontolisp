# The bytes a compiled string's bounds check added to every Worker

Difficulty: Medium

The compiled backends now check a string subscript's bounds (`.kb/error-handling.md`, "String
index paths on the compile backends"), and every module paid for it: hello-servlet lite
+242 B raw, hello-mvcfn-spring +294, rest-controller +290 (gzip -9 +1,046), spring-boot-webmvc
+251, hello-ningle +1,991, the mvcfn `-Pspring` component +3,957 (the table under "Cost" in the
same file). Raw bytes come first, so the check is to cost as little as it can while signalling
the same condition on the four backends.

## Plan

1. **Per site**: a string store place carries 2 `setq`s and a `%check-string-slot` call
   (~15-20 B). Move the check into the helper (`%schar-set-runtime` given the operator as an
   argument, or one helper per place operator), so a site adds at most one argument. Measure
   which shape is smallest across the corpus.
2. **Fixed helpers**: the `_str_char_ref` rewrite, the string arms of `_idx_ref` / `_idx_bound`
   and `_str_char_at`'s -1 (~200-300 B on a small Worker). See whether one bounds path can serve
   all of them, and whether a program that never indexes a string with a non-literal subscript
   can keep the old, unchecked shape.
3. **The packed data's boundaries** (`--optimize=size`): the added texts move them. Check whether
   the index arm's text can share an existing one.

## Exit

The Workers (hello-servlet, hello-mvcfn-spring, rest-controller, spring-boot-rest-client, Boot)
and the ningle and clack modules back to within a few bytes of their size before the check, with
the same output on the four backends; or each step measured and recorded in
`.kb/error-handling.md` with what it costs.
