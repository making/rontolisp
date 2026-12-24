// Generic arithmetic under the operator register: double and long operations the fused paths do not take.
public class ArithBench {

	static double scale(double x, double y) {
		return x * y + 0.25;
	}

	static long blend(long a, long b) {
		return (a ^ (b << 7)) + (a >>> 3);
	}

	public static void main(String[] args) {
		double s = 0.0;
		double x = 1.5;
		for (int i = 0; i < 60000000; i++) {
			s = s + scale(x, 0.5);
			if (s > 1000000.0) {
				s = s - 1000000.0;
			}
		}
		long h = 0x9E3779B97F4A7C15L;
		for (int i = 0; i < 30000000; i++) {
			h = blend(h, i);
		}
		System.out.println(s + " " + h);
	}

}
