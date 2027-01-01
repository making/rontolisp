package am.ik.wasm;

import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;

import am.ik.wasm.WasmCodeModel.Instr;

/** What keeps the places of WasmRawIntegers references: the module it takes, the boxer, the `[func-size]` lines. */
public final class RawBlame {
	static Object get(Object o, String f) throws Exception {
		Field x = o.getClass().getDeclaredField(f);
		x.setAccessible(true);
		return x.get(o);
	}
	static Object call(Object o, String m, Object... a) throws Exception {
		for (Method x : o.getClass().getDeclaredMethods()) {
			if (x.getName().equals(m) && x.getParameterCount() == a.length) {
				x.setAccessible(true);
				return x.invoke(o, a);
			}
		}
		throw new IllegalStateException(m);
	}
	public static void main(String[] a) throws Exception {
		byte[] in = Files.readAllBytes(Path.of(a[0]));
		int boxer = Integer.parseInt(a[1]);
		Map<Integer, String> names = new HashMap<>();
		if (a.length > 2) {
			for (String l : Files.readAllLines(Path.of(a[2]))) {
				String[] p = l.split("\t");
				try { names.put(Integer.parseInt(p[1]), p[2]); } catch (RuntimeException e) { }
			}
		}
		List<WasmSections.Section> sections = WasmSections.parseSections(in);
		WasmCodeModel.TypeSection types = WasmCodeModel.parseTypeSection(WasmSections.find(sections, 1).payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(WasmSections.find(sections, 10).payload());
		int imported = WasmSections.importedFunctionCount(in);
		int box = WasmValuesOnce.box(entries.get(boxer - imported), types);
		Constructor<?> c = WasmRawIntegers.class.getDeclaredConstructors()[0];
		c.setAccessible(true);
		Object pass = c.newInstance(sections, types, entries, boxer, box, new WasmCodeModel.Body[0]);
		System.out.println("pin " + call(pass, "pin"));
		call(pass, "choose");
		BitSet integers = (BitSet) get(pass, "integers"), raw = (BitSet) get(pass, "raw"), pinned = (BitSet) get(pass, "pinned"), unknown = (BitSet) get(pass, "unknown");
		int[] base = (int[]) get(pass, "base"), answers = (int[]) get(pass, "answers"), widths = (int[]) get(pass, "widths"), asked = (int[]) get(pass, "asked");
		int[] functionTypes = (int[]) get(pass, "functionTypes");
		WasmCodeModel.Body[] bodies = (WasmCodeModel.Body[]) get(pass, "bodies");
		int[] n = new int[4];
		int traps = 0;
		for (int p = raw.nextSetBit(0); p >= 0; p = raw.nextSetBit(p + 1)) {
			n[kind(p, base, answers, types, functionTypes)]++;
		}
		System.out.println("raw params " + n[0] + " locals " + n[1] + " answers " + n[2] + " frames " + n[3]);
		long[] cost = new long[base[base.length - 1]];
		String[] why = new String[cost.length];
		int[] from1 = new int[cost.length];
		Arrays.fill(from1, -1);
		Map<String, long[]> sum = new HashMap<>();
		for (int d = 0; d < bodies.length; d++) {
			if (bodies[d] == null) continue;
			Object facts = call(pass, "gather", d);
			List<Instr> code = bodies[d].code();
			for (Object t : (List<?>) get(facts, "taken")) {
				int place = (Integer) call(t, "place");
				Object v = call(t, "value");
				String kind = call(v, "kind").toString();
				int at = (Integer) call(v, "at"), from = (Integer) call(v, "from"), of = (Integer) call(v, "place");
				if (kind.equals("BOXED")) cost[place] += at == from ? 3 : 22;
				boolean bad = !(Boolean) call(pass, "isInteger", t);
				if (bad && why[place] == null) {
					Instr i = code.get(at);
					String w = kind.equals("PLACE") ? "a " + K[kind(of, base, answers, types, functionTypes)] + (pinned.get(of) ? " pinned" : "") : kind + " " + op(i);
					if (kind.equals("PLACE") && kind(of, base, answers, types, functionTypes) == 2) w += " of " + names.get(owner(of, base));
					if (kind.equals("PLACE")) from1[place] = of;
					why[place] = w + " || in " + names.get(imported + d) + (asked[place] > 0 ? " not calm" : "");
				}
			}
			for (Object r : (List<?>) get(facts, "reads")) {
				int place = (Integer) call(r, "place");
				cost[place] += (Integer) call(r, "width") == 31 ? 6 : 18;
				if (raw.get(place) && !(Boolean) call(r, "leaves") && widths[place] > (Integer) call(r, "width")) traps++;
			}
		}
		System.out.println("traps left " + traps);
		Map<String, List<Integer>> ex = new HashMap<>();
		for (int p = 0; p < cost.length; p++) {
			if (cost[p] > 0 && !integers.get(p)) {
				int k = kind(p, base, answers, types, functionTypes);
				String w = why[p] == null ? (unknown.get(p) ? "unknown" : pinned.get(p) ? "pinned" : "tie") : why[p].substring(0, why[p].indexOf(" || "));
				if (pinned.get(p)) w = (unknown.get(p) ? "UNKNOWN " : "PINNED ") + w;
				if (!pinned.get(p) && Boolean.getBoolean("roots")) {
					int q = p;
					for (int g = 0; g < 200 && from1[q] >= 0 && !pinned.get(q); g++) q = from1[q];
					w = "root " + K[kind(q, base, answers, types, functionTypes)] + (pinned.get(q) ? unknown.get(q) ? " UNKNOWN" : " PINNED" : "") + " " + (why[q] == null ? "tie/none" : why[q].substring(0, why[q].indexOf(" || "))) + (kind(q, base, answers, types, functionTypes) == 2 ? " of " + names.get(owner(q, base)) : "");
				}
				String key = K[k] + " <- " + w;
				long[] s = sum.computeIfAbsent(key, x -> new long[2]);
				s[0] += cost[p]; s[1]++;
				ex.computeIfAbsent(key, x -> new ArrayList<>()).add(p);
			}
		}
		sum.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0])).limit(Integer.getInteger("top", 40)).forEach(e -> {
			System.out.println(e.getValue()[0] + " B at " + e.getValue()[1] + " places: " + e.getKey());
			List<Integer> l = ex.get(e.getKey());
			l.sort((x, y) -> Long.compare(cost[y], cost[x]));
			for (int p : l.subList(0, Math.min(Integer.getInteger("ex", 3), l.size()))) {
				int f = owner(p, base);
				System.out.println("      " + cost[p] + " B " + f + " " + names.get(f) + " place " + (p - base[f]) + "/" + (answers[f] - base[f]) + (why[p] == null ? "" : why[p].substring(why[p].indexOf(" || "))));
			}
		});
	}

	static final String[] K = { "param", "local", "answer", "frame" };
	static String op(Instr i) {
		return i.op == 0xFB ? "gc " + Integer.toHexString(i.sub) + " " + i.a + (i.sub == 2 || i.sub == 3 ? "." + i.b : "") : i.op == 0x23 ? "global " + i.a : "op " + Integer.toHexString(i.op);
	}
	static int owner(int p, int[] base) {
		int f = Arrays.binarySearch(base, p);
		if (f < 0) f = -f - 2;
		while (base[f + 1] == base[f]) f++;
		return f;
	}
	static int kind(int p, int[] base, int[] answers, WasmCodeModel.TypeSection types, int[] ft) {
		int f = owner(p, base);
		return p == answers[f] ? 2 : p > answers[f] ? 3 : p - base[f] < types.func(ft[f]).params().size() ? 0 : 1;
	}
}
