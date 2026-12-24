// Dereferences: a method called on a reference read from a field and from a local, each tested for null.
public class NullBench {

	interface Shape {

		int area();

	}

	static final class Box implements Shape {

		final int side;

		Box next;

		Box(int side, Box next) {
			this.side = side;
			this.next = next;
		}

		public int area() {
			return this.side;
		}

		int twice() {
			return this.side + this.side;
		}

	}

	// dereferences that run once: the sites that make a shared null test pay
	static int cold(Box a, Box b, Box c) {
		int t = 0;
		t += a.twice() + b.twice() + c.twice();
		t += a.twice() + b.twice() + c.twice();
		t += a.twice() + b.twice() + c.twice();
		t += a.twice() + b.twice() + c.twice();
		t += a.twice() + b.twice() + c.twice();
		t += a.twice() + b.twice() + c.twice();
		t += a.twice() + b.twice() + c.twice();
		t += a.twice() + b.twice() + c.twice();
		t += a.twice() + b.twice() + c.twice();
		t += a.twice() + b.twice() + c.twice();
		t += a.twice() + b.twice() + c.twice();
		t += a.twice() + b.twice() + c.twice();
		return t;
	}

	public static void main(String[] args) {
		Box last = new Box(1, null);
		Box head = last;
		for (int i = 0; i < 999; i++) {
			head = new Box(i & 7, head);
		}
		// a ring: no reference in it is null, and no test says so
		last.next = head;
		long sum = 0;
		Box b = head;
		for (int i = 0; i < 60000000; i++) {
			b = b.next;
			sum += b.twice();
		}
		sum += cold(head.next, b.next, last.next);
		System.out.println(sum);
	}

}
