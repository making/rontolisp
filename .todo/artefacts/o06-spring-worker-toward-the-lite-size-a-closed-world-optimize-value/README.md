# o06: what the measurements of 2026-12-17 left

`handed-or.diff`: `StartupFold` with a value handed out carrying the instances it keeps
apart (`Value.handed` with elements, `handedJoin`), against dd928ceb6, before the heap tables'
unread keys were kept apart. Measured and rejected in this form (`.kb/startup-image.md`,
"Rejected: every instance joined with what was handed out kept apart beside it"). Its
switches, for measuring only: `-Drontolisp.startup-image.fold.lazy=false` joins as before,
`.fold.apart=N` keeps N instances apart one by one and the rest by their class (-1: classes
alone, instances handed out as before), `.fold.apart-classes=N` hands all out past N classes.
