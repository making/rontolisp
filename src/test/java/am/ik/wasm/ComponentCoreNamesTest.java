package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Tests for the names a component's core modules are wired together by, over components
 * assembled here: {@code WitOracleE2eTest} and the wasmtime tests check the ones the
 * compiler makes against real readers.
 */
class ComponentCoreNamesTest {

	// A core module of functions () -> i32: the ones it imports, by module and field,
	// then one of its own, which every name of exports names, and a memory where the
	// module exports or imports one.
	private static byte[] core(List<List<String>> imports, List<String> exports) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[0], new Type[] { Type.I32 }));
		if (!imports.isEmpty()) {
			w.writeImportSection(entries -> {
				for (List<String> imported : imports) {
					entries.add(entry -> {
						ComponentWriter.plainName(entry, imported.get(0));
						ComponentWriter.plainName(entry, imported.get(1));
						if (imported.get(1).equals("memory")) {
							entry.write(WasmImports.KIND_MEMORY).write(0).write(1);
						}
						else {
							entry.write(WasmImports.KIND_FUNC).write(0);
						}
					});
				}
			});
		}
		w.writeFunction(functions -> functions.addFunction(0));
		if (exports.contains("memory")) {
			w.writeMemory(memories -> memories.addMemory(1));
		}
		int own = (int) imports.stream().filter(imported -> !imported.get(1).equals("memory")).count();
		w.writeExport(entries -> {
			for (String export : exports) {
				boolean memory = export.equals("memory");
				entries.addExport(export, memory ? ExternalKind.MEMORY : ExternalKind.FUNCTION, memory ? 0 : own);
			}
		}).writeCode(code -> code.addFunction(new byte[] { 0, 0x41, 0, 0x0b }));
		return out.toByteArray();
	}

	private static byte[] section(byte[] component, int id) {
		return WasmSections.parseSections(component)
			.stream()
			.filter(section -> section.id() == id)
			.reduce((first, second) -> second)
			.orElseThrow()
			.payload();
	}

	private static List<byte[]> coreModules(byte[] component) {
		return WasmSections.parseSections(component)
			.stream()
			.filter(section -> section.id() == ComponentWriter.SEC_CORE_MODULE)
			.map(WasmSections.Section::payload)
			.toList();
	}

	@Test
	void whatTheWiringNamesHasTheShortestNameAndWhatNothingNamesGoes() {
		// Two groups the core module alone takes, one function in both, one nothing
		// imports; a module whose memory it imports; and one of its functions lifted.
		ComponentWriter c = new ComponentWriter();
		c.rawSection(ComponentWriter.SEC_CORE_MODULE, core(List.of(), List.of("cabi_realloc", "memory")));
		c.rawSection(ComponentWriter.SEC_CORE_MODULE,
				core(List.of(List.of("mem", "memory"), List.of("local:x/types@0.1.0", "[method]thing.get"),
						List.of("local:x/types@0.1.0", "[waitable-set-new]"), List.of("$sched", "[sched-set-new]")),
						List.of("idle", "run")));
		c.rawSection(ComponentWriter.SEC_CANON, ComponentWriter
			.vec(List.of(ComponentWriter.canonContextGet(0), ComponentWriter.canonWaitableSetNew())));
		c.rawSection(ComponentWriter.SEC_CORE_INSTANCE, ComponentWriter.vec(List.of(
				ComponentWriter.coreInstanceInstantiate(0, List.of(), List.of()),
				ComponentWriter.coreInstanceFromFuncs(
						List.of("[method]thing.get", "[method]thing.set", "[waitable-set-new]"), List.of(0, 0, 1)),
				ComponentWriter.coreInstanceFromFuncs(List.of("[sched-set-new]"), List.of(1)), ComponentWriter
					.coreInstanceInstantiate(1, List.of("mem", "local:x/types@0.1.0", "$sched"), List.of(0, 1, 2)))));
		c.rawSection(ComponentWriter.SEC_ALIAS, ComponentWriter.vec(List.of(ComponentWriter.aliasCoreFunc(3, "run"))));

		byte[] component = ComponentCoreNames.shorten(c.toByteArray());

		assertThat(section(component, ComponentWriter.SEC_CORE_INSTANCE))
			.isEqualTo(ComponentWriter.vec(List.of(ComponentWriter.coreInstanceInstantiate(0, List.of(), List.of()),
					ComponentWriter.coreInstanceFromFuncs(List.of("", "a"), List.of(1, 0)),
					ComponentWriter.coreInstanceInstantiate(1, List.of("", "a"), List.of(1, 0)))));
		List<byte[]> modules = coreModules(component);
		assertThat(WasmExports.names(modules.get(0))).containsExactly("");
		assertThat(WasmImports.of(modules.get(1))).extracting(WasmImports.Entry::module, WasmImports.Entry::field)
			.containsExactly(tuple("a", ""), tuple("", "a"), tuple("", ""), tuple("", ""));
		// The empty name is the memory's and the imports', never a lifted function's: jco
		// makes a JavaScript variable of the instance's and the function's names.
		assertThat(WasmExports.names(modules.get(1))).containsExactly("a");
		assertThat(section(component, ComponentWriter.SEC_ALIAS))
			.isEqualTo(ComponentWriter.vec(List.of(ComponentWriter.aliasCoreFunc(2, "a"))));
		// and the names are at their shortest
		assertThat(ComponentCoreNames.shorten(component)).isEqualTo(component);
	}

	@Test
	void everyNameOfAWideInstanceIsItsOwn() {
		List<String> functions = IntStream.range(0, 300).mapToObj(i -> "function-" + i).toList();
		ComponentWriter c = new ComponentWriter();
		c.rawSection(ComponentWriter.SEC_CORE_MODULE, core(List.of(), functions));
		c.rawSection(ComponentWriter.SEC_CORE_MODULE,
				core(functions.stream().map(function -> List.of("functions", function)).toList(), List.of("run")));
		c.rawSection(ComponentWriter.SEC_CORE_INSTANCE,
				ComponentWriter.vec(List.of(ComponentWriter.coreInstanceInstantiate(0, List.of(), List.of()),
						ComponentWriter.coreInstanceInstantiate(1, List.of("functions"), List.of(0)))));
		c.rawSection(ComponentWriter.SEC_ALIAS, ComponentWriter
			.vec(functions.stream().limit(100).map(function -> ComponentWriter.aliasCoreFunc(0, function)).toList()));

		byte[] component = ComponentCoreNames.shorten(c.toByteArray());

		List<String> names = List.copyOf(WasmExports.names(coreModules(component).get(0)));
		assertThat(names).hasSize(300).allMatch(name -> name.length() <= 2);
		assertThat(names.subList(0, 100)).allMatch(name -> name.matches("[a-zA-Z]{1,2}"));
		assertThat(names).contains("");
		assertThat(WasmImports.of(coreModules(component).get(1))).extracting(WasmImports.Entry::field)
			.containsExactlyElementsOf(names);
	}

}
