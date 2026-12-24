// Trusted 32-bit reads: int fields and int results, small and past the 31-bit range.
public class IntBench {

	static final class Counter {

		int count;

		int step;

		int big;

		int last;

		Counter(int step) {
			this.step = step;
			this.big = 0x5eadbeef;
		}

		int advance() {
			this.count = this.count + this.step;
			return this.count;
		}

		int mix(int h) {
			// a hash's mixing: values past the 31-bit range
			int x = h ^ this.big;
			x = x * 31 + this.count;
			this.last = x;
			return x + this.last;
		}

	}

	public static void main(String[] args) {
		Counter c = new Counter(3);
		long sum = 0;
		for (int i = 0; i < 60000000; i++) {
			sum += c.advance() & 1023;
		}
		int h = 17;
		for (int i = 0; i < 30000000; i++) {
			h = c.mix(h);
		}
		System.out.println(sum + " " + h);
	}

}
