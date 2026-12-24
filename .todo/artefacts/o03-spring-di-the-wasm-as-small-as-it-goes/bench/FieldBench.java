// Slot reads: through this (a method's own fields) and through another reference (a list walk).
public class FieldBench {

	static final class Node {

		Node next;

		Object payload;

		Node left;

		Node right;

		Node(Node next, Object payload) {
			this.next = next;
			this.payload = payload;
			this.left = this;
			this.right = this;
		}

		// four reads through this
		Object pick(Object other) {
			Object a = this.payload;
			Node l = this.left;
			Node r = this.right;
			Node n = this.next;
			return l == r && n != this ? a : other;
		}

	}

	public static void main(String[] args) {
		Node head = null;
		Object marker = "m";
		for (int i = 0; i < 1000; i++) {
			head = new Node(head, marker);
		}
		int hits = 0;
		for (int round = 0; round < 60000; round++) {
			// reads through another reference: n.next, n.payload
			for (Node n = head; n != null; n = n.next) {
				if (n.payload == marker) {
					hits++;
				}
			}
			// reads through this
			for (Node n = head; n != null; n = n.next) {
				if (n.pick(null) == marker) {
					hits++;
				}
			}
		}
		System.out.println(hits);
	}

}
