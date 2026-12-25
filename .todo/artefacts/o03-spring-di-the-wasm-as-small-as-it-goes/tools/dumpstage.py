#!/usr/bin/env python3
"""dumpstage.py WasmLispCompiler.java: edits a COPY of the compiler to write the module in front of the misses' landings
to DIR/stage.wasm (-Dstage.dir=DIR), and the functions that run once beside it, for tools/Replay.java."""
import sys

path = sys.argv[1]
source = open(path, encoding='utf-8').read()


def replace(old, new):
    global source
    assert source.count(old) == 1, (source.count(old), old)
    source = source.replace(old, new)


LANDINGS = '\t\t\tshaken = am.ik.wasm.WasmMissLandings.rewrite(shaken);\n'
replace(LANDINGS, '''\t\t\tstage(shaken, finished(runOnce, finalRemap));
''' + LANDINGS)
CORE = '\tprivate static byte[] shakeCore(byte[] coreModule,\n'
replace(CORE, '''	private static void stage(byte[] module, java.util.BitSet once) {
		String dir = System.getProperty("stage.dir");
		if (dir == null) {
			return;
		}
		try {
			java.nio.file.Files.write(java.nio.file.Path.of(dir, "stage.wasm"), module);
			java.nio.file.Files.writeString(java.nio.file.Path.of(dir, "stage.wasm.once"), once.toString());
		}
		catch (java.io.IOException ex) {
			throw new java.io.UncheckedIOException(ex);
		}
	}

''' + CORE)
open(path, 'w', encoding='utf-8').write(source)
