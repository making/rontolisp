public class Misses {

	static final class Node {

		int value;

		Node next;

		String name;

		Node(int value) {
			this.value = value;
		}

	}

	static final Object LOCK = new Object();

	static int read(Node node) {
		return node.value;
	}

	static void store(Node node, int value) {
		node.value = value;
	}

	static int chain(Node node) {
		return node.next.next.value + node.next.value + node.value;
	}

	static int lengths(String a, String b) {
		return a.length() + b.trim().length() + a.trim().length();
	}

	// misses under a try: its own catch takes them, and its finally runs
	static String tried(Node node, String text) {
		try {
			int value = node.value + node.next.value;
			node.next.value = value;
			return "value " + (value + text.length() + text.trim().length());
		}
		catch (NullPointerException e) {
			return "caught inside";
		}
		finally {
			System.out.println("finally");
		}
	}

	// two regions in one body: the first's catch must not take the second's miss
	static String twice(Node first, Node second, String text) {
		String out;
		try {
			out = "first " + (first.value + first.next.value + text.length());
		}
		catch (NullPointerException e) {
			out = "first caught";
		}
		int outside = second.value + second.next.value + text.trim().length();
		try {
			synchronized (LOCK) {
				out = out + ", second " + (second.next.next.value + second.next.next.next.value + text.length());
			}
		}
		catch (NullPointerException e) {
			out = out + ", second caught";
		}
		return out + ", outside " + outside;
	}

	// two null tests under a try and two behind it: a landing each
	static String texts(String a, String b, String c, String d) {
		String out;
		try {
			out = "in " + (a.length() + b.length());
		}
		catch (NullPointerException e) {
			out = "caught in";
		}
		return out + ", out " + (c.length() + d.length());
	}

	// a miss in a loop leaves the loop and the body
	static int summed(Node[] nodes, String[] texts) {
		int sum = 0;
		for (int i = 0; i < nodes.length; i++) {
			sum += nodes[i].value + texts[i].length();
			nodes[i].value = sum;
		}
		return sum;
	}

	public static void main(String[] args) {
		Node a = new Node(1);
		a.next = new Node(2);
		a.next.next = new Node(3);
		System.out.println(read(a) + " " + chain(a) + " " + lengths("ab ", " c"));
		store(a, 5);
		System.out.println(read(a));
		try {
			read(null);
		}
		catch (NullPointerException e) {
			System.out.println("npe of a read");
		}
		try {
			store(null, 1);
		}
		catch (NullPointerException e) {
			System.out.println("npe of a store");
		}
		try {
			chain(a.next);
		}
		catch (NullPointerException e) {
			System.out.println("npe of a chain");
		}
		try {
			lengths("a", null);
		}
		catch (NullPointerException e) {
			System.out.println("npe of a call");
		}
		System.out.println(tried(a, "x "));
		System.out.println(tried(null, "x"));
		System.out.println(tried(a, null));
		System.out.println(tried(a.next.next, "x"));
		Node b = new Node(10);
		b.next = new Node(20);
		b.next.next = new Node(30);
		b.next.next.next = new Node(40);
		System.out.println(twice(a, b, "t "));
		System.out.println(twice(null, b, "t "));
		System.out.println(twice(a, a, "t "));
		try {
			System.out.println(twice(a, null, "t "));
		}
		catch (NullPointerException e) {
			System.out.println("npe outside the regions");
		}
		try {
			System.out.println(twice(a, b, null));
		}
		catch (NullPointerException e) {
			System.out.println("npe of the text outside the regions");
		}
		System.out.println(texts("a", "bb", "ccc", "dddd"));
		System.out.println(texts(null, "bb", "ccc", "dddd"));
		System.out.println(texts("a", null, "ccc", "dddd"));
		try {
			System.out.println(texts("a", "bb", null, "dddd"));
		}
		catch (NullPointerException e) {
			System.out.println("npe behind the try");
		}
		try {
			System.out.println(texts(null, "bb", "ccc", null));
		}
		catch (NullPointerException e) {
			System.out.println("npe behind the try that caught one");
		}
		System.out.println(summed(new Node[] { a, b }, new String[] { "p", "qq" }));
		try {
			summed(new Node[] { a, null, b }, new String[] { "p", "qq", "r" });
		}
		catch (NullPointerException e) {
			System.out.println("npe in a loop, after " + a.value);
		}
		try {
			summed(new Node[] { a, b }, new String[] { "p", null });
		}
		catch (NullPointerException e) {
			System.out.println("npe of a text in a loop, after " + a.value);
		}
		System.out.println(lengths("uncaught", null));
	}

}
