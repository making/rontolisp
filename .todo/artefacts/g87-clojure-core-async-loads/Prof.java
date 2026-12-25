package am.ik.rontolisp;

import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Scratch-only measurement: a shadow stack of the interpreter's compiled bodies, sampled by a thread. */
public final class Prof {

	public static final boolean ON = System.getProperty("g87.prof") != null;

	static final int MAX = 1 << 16;

	static final String[] stack = new String[MAX];

	static volatile int depth;

	static volatile Thread owner;

	public static volatile String phase = "start";

	static final Map<String, int[]> self = new HashMap<>();

	static final Map<String, int[]> incl = new HashMap<>();

	static final Map<String, int[]> folded = new HashMap<>();

	static final Map<String, int[]> phases = new HashMap<>();

	static volatile boolean running;

	static long samples;

	static final ThreadMXBean MX = ManagementFactory.getThreadMXBean();

	private Prof() {
	}

	public static String clip(String s, int n) {
		return s.length() <= n ? s : s.substring(0, n);
	}

	public static long cpu() {
		return MX.getCurrentThreadCpuTime();
	}

	public static void own() {
		if (!ON || owner != null) {
			return;
		}
		owner = Thread.currentThread();
		running = true;
		long intervalNanos = Long.getLong("g87.prof.interval.us", 1000L) * 1000L;
		String filter = System.getProperty("g87.prof.phase");
		Thread sampler = new Thread(() -> {
			String[] copy = new String[MAX];
			Set<String> seen = new HashSet<>();
			StringBuilder sb = new StringBuilder();
			long next = System.nanoTime();
			while (running) {
				next += intervalNanos;
				long wait = next - System.nanoTime();
				if (wait > 0) {
					java.util.concurrent.locks.LockSupport.parkNanos(wait);
				}
				else {
					next = System.nanoTime();
				}
				if (owner.getState() != Thread.State.RUNNABLE) {
					continue;
				}
				String ph = phase;
				if (filter != null && !ph.contains(filter)) {
					continue;
				}
				int d = Math.min(depth, MAX);
				System.arraycopy(stack, 0, copy, 0, d);
				samples++;
				bump(phases, ph);
				if (d == 0) {
					bump(self, "<none>");
					continue;
				}
				String top = copy[d - 1];
				bump(self, top == null ? "<null>" : top);
				seen.clear();
				sb.setLength(0);
				String last = null;
				for (int i = 0; i < d; i++) {
					String n = copy[i];
					if (n == null) {
						continue;
					}
					if (seen.add(n)) {
						bump(incl, n);
					}
					if (n != last && isProgram(n)) {
						if (sb.length() > 0) {
							sb.append(';');
						}
						sb.append(n);
						last = n;
					}
				}
				bump(folded, sb.toString());
			}
		}, "g87-prof");
		sampler.setDaemon(true);
		sampler.start();
		Runtime.getRuntime().addShutdownHook(new Thread(Prof::report));
	}

	static boolean isProgram(String n) {
		return n.startsWith("c%") || n.startsWith("|c%");
	}

	static void bump(Map<String, int[]> m, String k) {
		int[] c = m.get(k);
		if (c == null) {
			m.put(k, new int[] { 1 });
		}
		else {
			c[0]++;
		}
	}

	static final boolean COUNT = System.getProperty("g87.prof.count") != null;

	static final Map<String, long[]> calls = new HashMap<>();

	public static int enter(String name) {
		if (Thread.currentThread() != owner) {
			return -1;
		}
		if (COUNT) {
			long[] c = calls.get(name);
			if (c == null) {
				calls.put(name, new long[] { 1 });
			}
			else {
				c[0]++;
			}
		}
		int d = depth;
		if (d < MAX) {
			stack[d] = name;
		}
		depth = d + 1;
		return d;
	}

	public static void exit(int d) {
		if (d >= 0) {
			depth = d;
		}
	}

	static void report() {
		running = false;
		String out = System.getProperty("g87.prof");
		try (PrintStream ps = new PrintStream(out + ".txt")) {
			ps.println("samples=" + samples + " phases=" + render(phases, samples, 50));
			ps.println("== self");
			ps.print(render(self, samples, 150));
			ps.println("== inclusive");
			ps.print(render(incl, samples, 400));
			if (COUNT) {
				ps.println("== calls");
				List<Map.Entry<String, long[]>> es = new ArrayList<>(calls.entrySet());
				es.sort((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0]));
				long total = 0;
				for (Map.Entry<String, long[]> e : es) {
					total += e.getValue()[0];
				}
				ps.println("total calls=" + total);
				for (int i = 0; i < Math.min(150, es.size()); i++) {
					ps.println(String.format("%12d %s", es.get(i).getValue()[0], es.get(i).getKey()));
				}
			}
		}
		catch (Exception e) {
			e.printStackTrace();
		}
		try (PrintStream ps = new PrintStream(out + ".folded")) {
			List<Map.Entry<String, int[]>> es = new ArrayList<>(folded.entrySet());
			es.sort((x, y) -> y.getValue()[0] - x.getValue()[0]);
			for (Map.Entry<String, int[]> e : es) {
				ps.println(e.getKey() + " " + e.getValue()[0]);
			}
		}
		catch (Exception e) {
			e.printStackTrace();
		}
	}

	static String render(Map<String, int[]> m, long total, int n) {
		List<Map.Entry<String, int[]>> es = new ArrayList<>(m.entrySet());
		es.sort((x, y) -> y.getValue()[0] - x.getValue()[0]);
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < Math.min(n, es.size()); i++) {
			sb.append(String.format("%7d %5.1f%% %s%n", es.get(i).getValue()[0], 100.0 * es.get(i).getValue()[0] / total,
					es.get(i).getKey()));
		}
		return sb.toString();
	}

}
