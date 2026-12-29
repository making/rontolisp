# The ci-spec corpus compiles to wasm with 2.5 times the CPU of 2026-12-22

Difficulty: Medium

CI's binaries of develop over one corpus (the `ci-spec.yaml` of `ec05f5ea62`, concatenated as `CiSpecE2eTest` does), to
wasm at the default level, `-Xmx2g`, 4 processors, 2026-12-29:

| binary | wall s | CPU s |
| --- | --- | --- |
| `ec05f5ea62` (12-22), no profile | 57.6 | 80 |
| `125947d9cf` (12-23 03:14) | 51.4 | 65 |
| `6b72cf1c9f` (12-26 09:00) | 127.8 | 199 |
| `613162f01d` (12-26 17:40) | 126.3 | 196 |
| `0dcfa2d0c8` (12-27) | 136.7 | 212 |
| `69036f5157` (12-28) | 123.1 | 187 |
| `1acb3f01ea` (12-29) | 132.2 | 206 |

So it is one or more of the size passes of 12-23 to 12-26 that run at every level, on a module of 17,573 functions and
5.1 MB. On CI's arm64 runner the corpus's `compile-wasm` went from 41 s (12-22) to 100 s (12-29), 184 s on the macOS one;
a verify makes four such compiles (`.kb/running-backends.md`, "What a leg costs").

## Plan

1. Compile the corpus on a JVM under JFR and read the CPU by pass (`.kb/spring-native-lessons.md`, "What a phase is made
   of"); find what grows faster than the module.
2. Make it linear, the bytes of the corpus and of `size-report/programs/` unchanged. A pass that stays dear for what it
   saves on a large module is a decision to record, not to take silently.
3. The Spring Workers' compile takes the same passes: measure one before and after.
