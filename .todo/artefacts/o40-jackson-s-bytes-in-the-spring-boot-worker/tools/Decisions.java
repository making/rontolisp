// java Decisions.java CONTEXTS NAMES.tsv ENTERED.tsv [N] [FILTER]: the walks of the fold
// (-Drontolisp.startup-image.fold.contexts=FILE) reached from its roots through walks of
// functions the requests enter alone (the walks a request may be), and the calls those make
// of functions no request enters (a function the module holds no body of by its name, inlined
// or one with another, is passed through), each caller and callee by the code only those calls lead
// to (bytes of the module's functions all of whose walks go away): what one decision in the
// caller, or all of a caller's such decisions, would cut. FILTER: only names holding it.
import java.io.*;
import java.nio.file.*;
import java.util.*;

public class Decisions {
	static int[] head, next, to; static int edges;
	static void edge(int a, int b) {
		if (edges == to.length) { to = Arrays.copyOf(to, edges * 2); next = Arrays.copyOf(next, edges * 2); }
		to[edges] = b; next[edges] = head[a]; head[a] = edges++;
	}
	static String module(String n) {
		int i = n.indexOf(" in ");
		return n.startsWith("_lambda_") && i > 0 ? "a closure of " + n.substring(i + 4) : n;
	}
	public static void main(String[] a) throws Exception {
		int top = a.length > 3 ? Integer.parseInt(a[3]) : 60;
		String filter = a.length > 4 ? a[4] : "";
		Map<String, Long> size = new HashMap<>(); Set<String> entered = new HashSet<>();
		for (String l : Files.readAllLines(Path.of(a[1]))) { String[] q = l.split("\t", 3); size.merge(module(q[2]), Long.parseLong(q[1]), Long::sum); }
		for (String l : Files.readAllLines(Path.of(a[2]))) entered.add(module(l.split("\t", 3)[2]));
		List<String> names = new ArrayList<>(List.of("")); int items = 0; List<int[]> il = new ArrayList<>();
		long[] calls = new long[1 << 20]; int nc = 0; long[] reach = new long[1 << 20]; int nr = 0;
		try (BufferedReader r = Files.newBufferedReader(Path.of(a[0]))) {
			for (String l; (l = r.readLine()) != null;) {
				String[] q = l.split("\t", 4);
				switch (q[0]) {
					case "I" -> { il.add(new int[] { Integer.parseInt(q[1]), Integer.parseInt(q[2]) }); items = Math.max(items, Integer.parseInt(q[1])); }
					case "F" -> { int id = Integer.parseInt(q[1]); while (names.size() <= id) names.add(""); names.set(id, q[2]); }
					case "C", "E" -> { if (nc == calls.length) calls = Arrays.copyOf(calls, nc * 2); calls[nc++] = Long.parseLong(q[1]) << 32 | Long.parseLong(q[2]); }
					case "R" -> { if (nr == reach.length) reach = Arrays.copyOf(reach, nr * 2); reach[nr++] = Long.parseLong(q[1]) << 32 | Long.parseLong(q[2]); }
					default -> { }
				}
			}
		}
		int F = names.size(); int[] code = new int[items + 1];
		for (int[] i : il) code[i[0]] = i[1];
		boolean[] known = new boolean[F]; for (int f = 1; f < F; f++) known[f] = entered.contains(names.get(f)) || !size.containsKey(names.get(f)) || names.get(f).equals("a root");
		known[0] = true;
		// the walks a request may be
		head = new int[items + 1]; Arrays.fill(head, -1); next = new int[nc + 1]; to = new int[nc + 1]; edges = 0;
		for (int i = 0; i < nc; i++) edge((int) (calls[i] >>> 32), (int) calls[i]);
		boolean[] p = new boolean[items + 1]; int[] work = new int[items + 1]; int w = 0;
		p[0] = true; work[w++] = 0; for (int i = 1; i <= items; i++) if (names.get(code[i]).equals("a root")) { p[i] = true; work[w++] = i; }
		while (w > 0) { int i = work[--w]; for (int e = head[i]; e >= 0; e = next[e]) { int j = to[e]; if (!p[j] && known[code[j]]) { p[j] = true; work[w++] = j; } } }
		int plausible = 0; for (boolean b : p) if (b) plausible++;
		// nodes: 0 the root; items 1..items; codes items+F; callers; decisions
		int base = items + 1, callers = base + F; Map<Long, Integer> decisions = new HashMap<>(); List<long[]> dl = new ArrayList<>();
		int max = callers + F; List<int[]> extra = new ArrayList<>();
		for (int pass = 0; pass < 2; pass++) {
			int n = pass == 0 ? nc : nr; long[] from = pass == 0 ? calls : reach;
			for (int i = 0; i < n; i++) {
				int u = (int) (from[i] >>> 32), v = (int) from[i]; int cv = pass == 0 ? code[v] : v;
				if (!p[u] || known[cv]) continue;
				long key = (long) code[u] << 32 | cv; Integer d = decisions.get(key);
				if (d == null) { d = max++; decisions.put(key, d); dl.add(new long[] { key, d }); }
				extra.add(new int[] { d, pass == 0 ? v : base + v });
			}
		}
		int N = max; head = new int[N]; Arrays.fill(head, -1); next = new int[nc + nr + items * 2 + 16]; to = new int[next.length]; edges = 0;
		BitSet callerSeen = new BitSet();
		for (long[] d : dl) { int c = (int) (d[0] >>> 32); if (!callerSeen.get(c)) { callerSeen.set(c); edge(0, callers + c); } edge(callers + c, (int) d[1]); }
		for (int[] e : extra) edge(e[0], e[1]);
		for (int i = 0; i < nc; i++) { int u = (int) (calls[i] >>> 32), v = (int) calls[i]; if (u > 0 && !p[u] && !p[v]) edge(u, v); }
		for (int i = 0; i < nr; i++) { int u = (int) (reach[i] >>> 32), v = (int) reach[i]; if (u > 0 && !p[u] && !known[v]) edge(u, base + v); }
		for (int i = 1; i <= items; i++) if (!p[i] && !known[code[i]]) edge(i, base + code[i]);
		// dominators (semi-NCA)
		int[] dfn = new int[N]; int[] vertex = new int[N + 1]; int[] parent = new int[N + 1]; int cnt = 0; int[] it = Arrays.copyOf(head, N); int[] st = new int[N + 1]; int sp = 0;
		st[sp++] = 0; dfn[0] = ++cnt; vertex[cnt] = 0;
		while (sp > 0) { int u = st[sp - 1]; int e = it[u]; if (e < 0) { sp--; continue; } it[u] = next[e]; int v = to[e]; if (dfn[v] == 0) { dfn[v] = ++cnt; vertex[cnt] = v; parent[cnt] = dfn[u]; st[sp++] = v; } }
		int[] ph = new int[cnt + 1]; Arrays.fill(ph, -1); int[] pn = new int[edges]; int[] pv = new int[edges]; int pe = 0;
		for (int x = 1; x <= cnt; x++) for (int e = head[vertex[x]]; e >= 0; e = next[e]) { int v = dfn[to[e]]; pv[pe] = x; pn[pe] = ph[v]; ph[v] = pe++; }
		int[] semi = new int[cnt + 1], label = new int[cnt + 1], anc = new int[cnt + 1], idom = new int[cnt + 1];
		for (int i = 0; i <= cnt; i++) { semi[i] = i; label[i] = i; }
		int[] path = new int[cnt + 1];
		for (int x = cnt; x > 1; x--) {
			int s = semi[x];
			for (int e = ph[x]; e >= 0; e = pn[e]) {
				int v = pv[e]; int b;
				if (v <= x) b = v; else { // eval with path compression
					int n = 0; int y = v; while (anc[y] != 0 && anc[anc[y]] != 0) { path[n++] = y; y = anc[y]; }
					while (--n >= 0) { int z = path[n]; int an = anc[z]; if (semi[label[an]] < semi[label[z]]) label[z] = label[an]; anc[z] = anc[an]; }
					b = semi[label[v]];
				}
				if (b < s) s = b;
			}
			semi[x] = s; label[x] = x; anc[x] = parent[x]; idom[x] = parent[x];
		}
		for (int x = 2; x <= cnt; x++) { int d = idom[x]; while (d > semi[x]) d = idom[d]; idom[x] = d; }
		long[] bytes = new long[cnt + 1], jack = new long[cnt + 1]; int[] funcs = new int[cnt + 1];
		for (int x = cnt; x >= 1; x--) {
			int v = vertex[x];
			if (v >= base && v < callers) { String n = names.get(v - base); long s = size.getOrDefault(n, 0L); bytes[x] += s; if (n.startsWith("tools.jackson") || n.startsWith("com.fasterxml")) jack[x] += s; funcs[x]++; }
			if (x > 1) { bytes[idom[x]] += bytes[x]; jack[idom[x]] += jack[x]; funcs[idom[x]] += funcs[x]; }
		}
		long viaOne = 0; List<int[]> cs = new ArrayList<>(); for (int c = 0; c < F; c++) { int x = dfn[callers + c]; if (x > 0) { viaOne += bytes[x]; cs.add(new int[] { c, x }); } }
		System.out.printf("%d walks, %d a request may be; reached and not entered %d functions, %d B (Jackson %d); through one caller's decisions %d B%n", il.size(), plausible, funcs[1], bytes[1], jack[1], viaOne);
		System.out.println("-- callers, by what all their calls no request makes alone lead to");
		cs.sort((q, r) -> Long.compare(bytes[r[1]], bytes[q[1]])); int k = 0;
		for (int[] c : cs) { if (!names.get(c[0]).contains(filter)) continue; if (k++ >= top) break; System.out.printf("%8d B %8d J %5d f  %s%n", bytes[c[1]], jack[c[1]], funcs[c[1]], cut(names.get(c[0]))); }
		System.out.println("-- calls: caller -> callee");
		dl.sort((q, r) -> Long.compare(bytes[dfn[(int) r[1]]], bytes[dfn[(int) q[1]]])); k = 0;
		for (long[] d : dl) { int x = dfn[(int) d[1]]; String u = names.get((int) (d[0] >>> 32)), v = names.get((int) d[0]); if (!u.contains(filter) && !v.contains(filter)) continue; if (k++ >= top) break; System.out.printf("%8d B %8d J %5d f  %s%n             -> %s%n", bytes[x], jack[x], funcs[x], cut(u), cut(v)); }
	}
	static String cut(String s) { return s.length() > 170 ? s.substring(0, 170) : s; }
}
