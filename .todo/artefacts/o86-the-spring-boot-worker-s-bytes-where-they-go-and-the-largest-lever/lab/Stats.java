import java.nio.file.Files;
import java.nio.file.Path;

/** Measurement: the matches of the lazy parse by length and distance class. */
public final class Stats {

	public static void main(String[] args) throws Exception {
		byte[] image = Files.readAllBytes(Path.of(args[0]));
		Lab6.Tokens t = Lab6.tokenize(image, 513, 4, (1 << 25) - 1);
		long[][] n = new long[4][3];
		long[][] bytes = new long[4][3];
		long literals = 0;
		long literalRuns = 0;
		boolean inRun = false;
		int[] runHist = new int[6];
		int run = 0;
		for (int i = 0; i < t.n; i++) {
			if (t.kind[i] < 0) {
				literals++;
				if (!inRun) {
					literalRuns++;
					inRun = true;
					run = 0;
				}
				run++;
				continue;
			}
			if (inRun) {
				runHist[Math.min(run, 5)]++;
				inRun = false;
			}
			int len = t.len[i];
			int dist = t.dist[i];
			int lc = len < 8 ? 0 : len <= 16 ? 1 : len <= 64 ? 2 : 3;
			int dc = dist < 8 ? 0 : dist < len ? 1 : 2;
			n[lc][dc]++;
			bytes[lc][dc] += len;
		}
		System.out.println("tokens " + t.n + " literals " + literals + " in " + literalRuns + " runs; runs of 1,2,3,4,5+: "
				+ runHist[1] + " " + runHist[2] + " " + runHist[3] + " " + runHist[4] + " " + runHist[5]);
		String[] ln = { "len<8", "8..16", "17..64", "65+" };
		String[] dn = { "dist<8", "8<=dist<len", "dist>=len" };
		for (int l = 0; l < 4; l++) {
			for (int d = 0; d < 3; d++) {
				System.out.printf("%s %s: %d matches %d bytes%n", ln[l], dn[d], n[l][d], bytes[l][d]);
			}
		}
	}

}
