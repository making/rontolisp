package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * Spells the names a component wires its core modules together by as short as they go.
 * <p>
 * A component instantiates its core modules itself. What one of them imports is another's
 * export or a member of a group the component makes of functions it defines, and each end
 * writes the name out, as does an alias that takes an item out of a core instance.
 * Nothing outside the component reads any of them: a host meets the component's own
 * imports and exports, which other sections name and this class leaves alone. So, over a
 * finished component:
 * <ul>
 * <li>an item no import and no alias names is offered no longer;</li>
 * <li>the groups handed to one instantiation and to nothing else are one group, a
 * function two of them hold being one member;</li>
 * <li>the items an instance offers are numbered from the empty name on, the one spelled
 * most often first, and so are the instances a module imports from.</li>
 * </ul>
 * Everything else keeps its bytes and its index, but the core instances, whose own
 * numbers follow the groups that went.
 */
public final class ComponentCoreNames {

	private static final int SEC_IMPORT = 2;

	private static final int SEC_EXPORT = 7;

	/**
	 * What a name is spelled with: the characters such names have when nothing shortens
	 * them, so a tool that writes one into a program of its own meets no other.
	 */
	private static final String LETTERS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_$-.:/@#[]";

	/** How many of them, the first ones, a lifted function's name is spelled with. */
	private static final int WORD_LETTERS = 52;

	/** An item a core instance offers. */
	private static final class Item {

		/** Its kind and its index, as an export or a group's member encodes them. */
		private final byte[] target;

		/** The imports and the aliases that name it. */
		private int uses;

		/** Whether the component takes it out of its instance, as a function to lift. */
		private boolean lifted;

		private String name = "";

		Item(byte[] target) {
			this.target = target;
		}

	}

	/**
	 * An import of a core module.
	 *
	 * @param module the import module
	 * @param field the name in it
	 * @param type what follows the two names
	 */
	private record Import(String module, String field, byte[] type) {
	}

	/**
	 * A core module of the component.
	 *
	 * @param sections its sections
	 * @param imports what it imports
	 * @param exports the items its instance offers, by name
	 */
	private record Module(List<WasmSections.Section> sections, List<Import> imports, Map<String, Item> exports) {
	}

	/** A core instance: a module instantiated, or a group of items of the component. */
	private static final class Instance {

		/** The module, or null for a group. */
		private final @Nullable Module module;

		private final int moduleIndex;

		/** The instance a module's import module is, by the name of the argument. */
		private final Map<String, Integer> arguments;

		/** The items it offers, by the names the component was built with. */
		private final Map<String, Item> items;

		/** The group its members went to, or itself. */
		private Instance home = this;

		/** The members, of a group that is its own home. */
		private final Set<Item> members;

		/** Its index in the component written, or -1 when it is no longer in it. */
		private int index = -1;

		Instance(@Nullable Module module, int moduleIndex, Map<String, Integer> arguments, Map<String, Item> items) {
			this.module = module;
			this.moduleIndex = moduleIndex;
			this.arguments = arguments;
			this.items = items;
			this.members = new LinkedHashSet<>(items.values());
		}

		Item item(String name) {
			return Objects.requireNonNull(this.items.get(name),
					() -> "ComponentCoreNames: no core item " + name + " among " + this.items.keySet());
		}

	}

	/**
	 * An alias.
	 *
	 * @param raw its bytes
	 * @param sort its sort, one byte or a core sort's two
	 * @param instance the core instance it takes an item out of, or null for any other
	 * alias
	 * @param name the item's name, empty for any other alias
	 */
	private record Alias(byte[] raw, byte[] sort, @Nullable Instance instance, String name) {
	}

	private ComponentCoreNames() {
	}

	/**
	 * Rewrites the names a component's core modules are wired together by.
	 * @param component a component whose core modules are its own, each instantiated once
	 * @return the component with those names as short as they go
	 */
	public static byte[] shorten(byte[] component) {
		List<WasmSections.Section> sections = WasmSections.parseSections(component);
		List<Module> modules = new ArrayList<>();
		List<Instance> instances = new ArrayList<>();
		List<List<Alias>> aliases = new ArrayList<>();
		for (WasmSections.Section section : sections) {
			switch (section.id()) {
				case ComponentWriter.SEC_CORE_MODULE -> modules.add(module(section.payload()));
				case ComponentWriter.SEC_CORE_INSTANCE -> readInstances(section.payload(), modules, instances);
				case ComponentWriter.SEC_ALIAS -> aliases.add(readAliases(section.payload(), instances));
				default -> {
				}
			}
		}
		join(instances, aliases);
		for (Instance instance : instances) {
			if (instance.module != null) {
				for (Import imported : instance.module.imports()) {
					provider(instance, imported, instances).item(imported.field()).uses++;
				}
			}
		}
		for (List<Alias> section : aliases) {
			for (Alias alias : section) {
				if (alias.instance() != null) {
					Item item = alias.instance().item(alias.name());
					item.uses++;
					item.lifted |= item.target[0] == ComponentWriter.CORE_SORT_FUNC;
				}
			}
		}
		int count = 0;
		for (Instance instance : instances) {
			if (instance.module != null || instance.home == instance && offered(instance.members).length > 0) {
				instance.index = count++;
			}
			if (instance.home == instance) {
				number(offered(instance.members));
			}
		}
		Map<Module, Instance> instantiated = new IdentityHashMap<>();
		for (Instance instance : instances) {
			if (instance.module != null && instantiated.put(instance.module, instance) != null) {
				throw new IllegalStateException(
						"ComponentCoreNames: core module " + instance.moduleIndex + " is instantiated twice");
			}
		}
		ComponentWriter out = new ComponentWriter();
		int nextModule = 0;
		int nextInstance = 0;
		int nextAliases = 0;
		for (WasmSections.Section section : sections) {
			byte[] payload = section.payload();
			switch (section.id()) {
				case ComponentWriter.SEC_CORE_MODULE -> {
					Module module = modules.get(nextModule++);
					payload = write(module, instantiated.get(module), instances);
				}
				case ComponentWriter.SEC_CORE_INSTANCE -> {
					List<byte[]> entries = new ArrayList<>();
					int read = WasmSections.readU(payload, new int[] { 0 });
					for (Instance instance : instances.subList(nextInstance, nextInstance + read)) {
						if (instance.index >= 0) {
							entries.add(write(instance, instances));
						}
					}
					nextInstance += read;
					payload = ComponentWriter.vec(entries);
				}
				case ComponentWriter.SEC_ALIAS -> payload = ComponentWriter
					.vec(aliases.get(nextAliases++).stream().map(ComponentCoreNames::write).toList());
				default -> {
				}
			}
			out.rawSection(section.id(), payload);
		}
		return out.toByteArray();
	}

	private static Module module(byte[] bytes) {
		List<WasmSections.Section> sections = WasmSections.parseSections(bytes);
		List<Import> imports = new ArrayList<>();
		WasmSections.@Nullable Section importSection = WasmSections.find(sections, SEC_IMPORT);
		if (importSection != null) {
			for (WasmSections.ImportEntry entry : WasmSections.parseImports(importSection.payload())) {
				int[] p = { 0 };
				String module = WasmSections.readName(entry.raw(), p);
				String field = WasmSections.readName(entry.raw(), p);
				imports.add(new Import(module, field, WasmSections.slice(entry.raw(), p[0], entry.raw().length)));
			}
		}
		WasmSections.@Nullable Section exportSection = WasmSections.find(sections, SEC_EXPORT);
		Map<String, Item> exports = exportSection == null ? Map.of()
				: readItems(exportSection.payload(), new int[] { 0 });
		return new Module(sections, imports, exports);
	}

	// A vector of names, each with a kind and an index: a module's exports, a group's
	// members.
	private static Map<String, Item> readItems(byte[] buf, int[] p) {
		Map<String, Item> items = new LinkedHashMap<>();
		int count = WasmSections.readU(buf, p);
		for (int i = 0; i < count; i++) {
			String name = WasmSections.readName(buf, p);
			int start = p[0]++;
			WasmSections.readU(buf, p);
			items.put(name, new Item(WasmSections.slice(buf, start, p[0])));
		}
		return items;
	}

	private static void readInstances(byte[] payload, List<Module> modules, List<Instance> instances) {
		int[] p = { 0 };
		int count = WasmSections.readU(payload, p);
		for (int i = 0; i < count; i++) {
			if (payload[p[0]++] == 0x01) {
				instances.add(new Instance(null, -1, Map.of(), readItems(payload, p)));
				continue;
			}
			int module = WasmSections.readU(payload, p);
			Map<String, Integer> arguments = new LinkedHashMap<>();
			int size = WasmSections.readU(payload, p);
			for (int a = 0; a < size; a++) {
				String name = WasmSections.readName(payload, p);
				p[0]++; // core sort: instance
				arguments.put(name, WasmSections.readU(payload, p));
			}
			instances.add(new Instance(modules.get(module), module, arguments, modules.get(module).exports()));
		}
	}

	private static List<Alias> readAliases(byte[] payload, List<Instance> instances) {
		List<Alias> aliases = new ArrayList<>();
		int[] p = { 0 };
		int count = WasmSections.readU(payload, p);
		for (int i = 0; i < count; i++) {
			int start = p[0];
			if (payload[p[0]++] == 0x00) {
				p[0]++; // a core sort follows
			}
			byte[] sort = WasmSections.slice(payload, start, p[0]);
			int target = payload[p[0]++];
			int index = WasmSections.readU(payload, p);
			String name = "";
			// an export of an instance, or of a core instance, or an enclosing
			// component's
			// item
			switch (target) {
				case 0x00 -> WasmSections.skipName(payload, p);
				case 0x01 -> name = WasmSections.readName(payload, p);
				case 0x02 -> WasmSections.readU(payload, p);
				default -> throw new IllegalStateException("ComponentCoreNames: unknown alias target " + target);
			}
			aliases.add(new Alias(WasmSections.slice(payload, start, p[0]), sort,
					target == 0x01 ? instances.get(index) : null, name));
		}
		return aliases;
	}

	// The groups only one instantiation takes, one group in the place of the last.
	private static void join(List<Instance> instances, List<List<Alias>> aliases) {
		Map<Instance, Set<Instance>> takers = new IdentityHashMap<>();
		for (Instance instance : instances) {
			for (int argument : instance.arguments.values()) {
				takers.computeIfAbsent(instances.get(argument), k -> new LinkedHashSet<>()).add(instance);
			}
		}
		Set<@Nullable Instance> aliased = new LinkedHashSet<>();
		aliases.forEach(section -> section.forEach(alias -> aliased.add(alias.instance())));
		for (Instance instance : instances) {
			List<Instance> groups = instance.arguments.values()
				.stream()
				.distinct()
				.sorted()
				.map(instances::get)
				.filter(group -> group.module == null && !aliased.contains(group)
						&& Objects.requireNonNull(takers.get(group)).size() == 1)
				.toList();
			if (groups.size() < 2) {
				continue;
			}
			Instance last = groups.getLast();
			last.members.clear();
			Map<List<Byte>, Item> byTarget = new LinkedHashMap<>();
			for (Instance group : groups) {
				group.home = last;
				group.items.replaceAll((name, item) -> byTarget.computeIfAbsent(key(item.target), k -> item));
				last.members.addAll(group.items.values());
			}
		}
	}

	private static List<Byte> key(byte[] target) {
		List<Byte> key = new ArrayList<>(target.length);
		for (byte b : target) {
			key.add(b);
		}
		return key;
	}

	private static Instance provider(Instance instance, Import imported, List<Instance> instances) {
		return instances.get(Objects.requireNonNull(instance.arguments.get(imported.module()),
				() -> "ComponentCoreNames: no argument " + imported.module() + " among "
						+ instance.arguments.keySet()));
	}

	// The items something names, the one named most often first.
	private static Item[] offered(Collection<Item> items) {
		return items.stream()
			.filter(item -> item.uses > 0)
			.sorted(Comparator.comparingInt((Item item) -> -item.uses))
			.toArray(Item[]::new);
	}

	// Each item the first name no item in front of it has. A lifted function's is a word:
	// jco writes a variable of its JavaScript with it behind the instance's own.
	private static void number(Item[] items) {
		Set<String> taken = new HashSet<>();
		int next = 0;
		int nextWord = 1;
		for (Item item : items) {
			do {
				item.name = item.lifted ? spelling(nextWord++, WORD_LETTERS) : spelling(next++, LETTERS.length());
			}
			while (!taken.add(item.name));
		}
	}

	// The n-th name of these many letters, the shortest first: none, a letter, two...
	private static String spelling(int n, int letters) {
		StringBuilder name = new StringBuilder();
		for (int left = n; left > 0; left = (left - 1) / letters) {
			name.append(LETTERS.charAt((left - 1) % letters));
		}
		return name.toString();
	}

	// The instances a module's imports come from with the name of each, the one most of
	// them name first.
	private static Map<Instance, String> modules(Instance instance, List<Instance> instances) {
		Map<Instance, Integer> uses = new LinkedHashMap<>();
		for (Import imported : Objects.requireNonNull(instance.module).imports()) {
			uses.merge(provider(instance, imported, instances).home, 1, Integer::sum);
		}
		Map<Instance, String> names = new LinkedHashMap<>();
		uses.entrySet()
			.stream()
			.sorted(Map.Entry.<Instance, Integer>comparingByValue().reversed())
			.forEach(entry -> names.put(entry.getKey(), spelling(names.size(), LETTERS.length())));
		return names;
	}

	private static byte[] write(Module module, @Nullable Instance instance, List<Instance> instances) {
		List<WasmSections.Section> sections = new ArrayList<>();
		for (WasmSections.Section section : module.sections()) {
			if (section.id() == SEC_IMPORT && instance != null) {
				Map<Instance, String> modules = modules(instance, instances);
				sections.add(new WasmSections.Section(SEC_IMPORT,
						ComponentWriter.vec(module.imports().stream().map(imported -> ComponentWriter.enc(w -> {
							Instance provider = provider(instance, imported, instances);
							ComponentWriter.plainName(w, Objects.requireNonNull(modules.get(provider.home)));
							ComponentWriter.plainName(w, provider.item(imported.field()).name);
							w.write((Object) imported.type());
						})).toList())));
			}
			else if (section.id() == SEC_EXPORT) {
				byte[] items = items(module.exports().values());
				if (items.length > 1) {
					sections.add(new WasmSections.Section(SEC_EXPORT, items));
				}
			}
			else {
				sections.add(section);
			}
		}
		return WasmSections.assemble(sections);
	}

	private static byte[] items(Collection<Item> items) {
		return ComponentWriter.vec(Arrays.stream(offered(items)).map(item -> ComponentWriter.enc(w -> {
			ComponentWriter.plainName(w, item.name);
			w.write((Object) item.target);
		})).toList());
	}

	private static byte[] write(Instance instance, List<Instance> instances) {
		if (instance.module == null) {
			return ComponentWriter.enc(w -> w.write(0x01).write((Object) items(instance.members)));
		}
		Map<Instance, String> modules = modules(instance, instances);
		return ComponentWriter.coreInstanceInstantiate(instance.moduleIndex, List.copyOf(modules.values()),
				modules.keySet().stream().map(provider -> provider.index).toList());
	}

	private static byte[] write(Alias alias) {
		Instance instance = alias.instance();
		return instance == null ? alias.raw() : ComponentWriter.enc(w -> {
			w.write((Object) alias.sort()).write(0x01).writeUnsignedLeb128(instance.index);
			ComponentWriter.plainName(w, instance.item(alias.name()).name);
		});
	}

}
