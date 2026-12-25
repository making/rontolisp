import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import jdk.jfr.consumer.*;

/**
 * Top-down call tree of jdk.ExecutionSample events of the main thread below a root marker, with the frames
 * matching a drop pattern elided. args: file root-substring drop-regex min-percent max-depth [stop-regex]
 */
public class JfrTree {
	static final class Node { int count; int self; Map<String, Node> kids = new HashMap<>(); }

	public static void main(String[] a) throws Exception {
		Path p = Path.of(a[0]);
		String root = a[1];
		Pattern drop = Pattern.compile(a[2]);
		double minPct = Double.parseDouble(a[3]);
		int maxDepth = Integer.parseInt(a[4]);
		Pattern stop = a.length > 5 ? Pattern.compile(a[5]) : null;
		Node top = new Node();
		int all = 0;
		try (RecordingFile f = new RecordingFile(p)) {
			while (f.hasMoreEvents()) {
				RecordedEvent e = f.readEvent();
				if (!e.getEventType().getName().equals("jdk.ExecutionSample")) continue;
				RecordedThread t = e.getThread("sampledThread");
				if (t == null || !"main".equals(t.getJavaName())) continue;
				RecordedStackTrace st = e.getStackTrace();
				if (st == null) continue;
				all++;
				List<RecordedFrame> fr = st.getFrames();
				int rootAt = -1;
				List<String> names = new ArrayList<>(fr.size());
				for (int i = 0; i < fr.size(); i++) {
					RecordedMethod m = fr.get(i).getMethod();
					String n = m.getType().getName().replace("am.ik.rontolisp.", "").replace("java.util.", "j.u.").replace("java.lang.", "j.l.") + "." + m.getName();
					names.add(n);
					if (rootAt < 0 && n.contains(root)) rootAt = i; // leaf-most occurrence
				}
				if (rootAt < 0) continue;
				Node cur = top;
				cur.count++;
				boolean stopped = false;
				for (int i = rootAt; i >= 0 && !stopped; i--) {
					String n = names.get(i);
					if (i != rootAt && drop.matcher(n).find()) continue;
					if (stop != null && i != rootAt && stop.matcher(n).find()) stopped = true;
					cur = cur.kids.computeIfAbsent(n, k -> new Node());
					cur.count++;
				}
				cur.self++;
			}
		}
		System.out.println("main samples=" + all + " under root=" + top.count);
		print(top, "", top.count, all, minPct, maxDepth, 0);
	}

	static void print(Node n, String indent, int rootCount, int all, double minPct, int maxDepth, int depth) {
		if (depth > maxDepth) return;
		n.kids.entrySet().stream().sorted((x, y) -> y.getValue().count - x.getValue().count).forEach(e -> {
			double pct = 100.0 * e.getValue().count / all;
			if (pct < minPct) return;
			System.out.printf("%s%d (%.1f%%, self %d) %s%n", indent, e.getValue().count, pct, e.getValue().self, e.getKey());
			print(e.getValue(), indent + "  ", rootCount, all, minPct, maxDepth, depth + 1);
		});
	}
}
