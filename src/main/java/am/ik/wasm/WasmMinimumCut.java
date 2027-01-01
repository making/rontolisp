package am.ik.wasm;

import java.util.Arrays;
import java.util.BitSet;

/**
 * Nodes each on one of two sides at the least cost: what each pays on its side, and what
 * two pay where they differ. The cut of a flow as large as the costs let through, found a
 * layer of the shortest ways at a time.
 */
final class WasmMinimumCut {

	private final int source;

	private final int sink;

	/** The last edge from each node, then for each edge the one before it there. */
	private final int[] last;

	private int[] before = new int[1 << 10];

	/**
	 * Where each edge goes, and what it still lets through; its opposite is next to it.
	 */
	private int[] to = new int[1 << 10];

	private long[] room = new long[1 << 10];

	private int edges;

	/** How far each node is from the source, or from the sink. */
	private final int[] distance;

	WasmMinimumCut(int nodes) {
		this.source = nodes;
		this.sink = nodes + 1;
		this.last = new int[nodes + 2];
		Arrays.fill(this.last, -1);
		this.distance = new int[nodes + 2];
	}

	/**
	 * What a node pays.
	 * @param node the node
	 * @param first what on the first side
	 * @param second what on the second
	 */
	void costs(int node, long first, long second) {
		long both = Math.min(first, second);
		if (first > both) {
			edge(node, this.sink, first - both, 0);
		}
		if (second > both) {
			edge(this.source, node, second - both, 0);
		}
	}

	/**
	 * What two nodes pay where they differ.
	 * @param a the one
	 * @param b the other
	 * @param second what where the other alone is on the second side
	 * @param first what where the one alone is
	 */
	void tie(int a, int b, long second, long first) {
		if (a != b) {
			edge(a, b, second, first);
		}
	}

	private void edge(int from, int to, long there, long back) {
		if (this.edges == this.to.length) {
			this.before = Arrays.copyOf(this.before, this.edges * 2);
			this.to = Arrays.copyOf(this.to, this.edges * 2);
			this.room = Arrays.copyOf(this.room, this.edges * 2);
		}
		half(from, to, there);
		half(to, from, back);
	}

	private void half(int from, int to, long room) {
		this.to[this.edges] = to;
		this.room[this.edges] = room;
		this.before[this.edges] = this.last[from];
		this.last[from] = this.edges++;
	}

	/**
	 * Chooses the sides.
	 * @return the nodes of the second side: no more than any choice as cheap has there
	 */
	BitSet solve() {
		int nodes = this.last.length;
		int[] next = new int[nodes];
		int[] way = new int[nodes];
		while (layer(this.source, 0)) {
			System.arraycopy(this.last, 0, next, 0, nodes);
			int length = 0;
			int at = this.source;
			while (true) {
				if (at == this.sink) {
					long most = Long.MAX_VALUE;
					for (int k = 0; k < length; k++) {
						most = Math.min(most, this.room[way[k]]);
					}
					int full = length;
					for (int k = length - 1; k >= 0; k--) {
						this.room[way[k]] -= most;
						this.room[way[k] ^ 1] += most;
						if (this.room[way[k]] == 0) {
							full = k;
						}
					}
					length = full;
					at = this.to[way[full] ^ 1];
				}
				int edge = next[at];
				while (edge >= 0 && (this.room[edge] == 0 || this.distance[this.to[edge]] != this.distance[at] + 1)) {
					edge = this.before[edge];
				}
				next[at] = edge;
				if (edge >= 0) {
					way[length++] = edge;
					at = this.to[edge];
				}
				else if (length == 0) {
					break;
				}
				else {
					// no way on from here
					this.distance[at] = -1;
					at = this.to[way[--length] ^ 1];
				}
			}
		}
		layer(this.sink, 1);
		BitSet second = new BitSet();
		for (int node = 0; node < this.source; node++) {
			if (this.distance[node] >= 0) {
				second.set(node);
			}
		}
		return second;
	}

	// How far the nodes are from one over the edges with room, those into a node for an
	// opposite of 1. Whether the source and the sink are joined.
	private boolean layer(int from, int opposite) {
		Arrays.fill(this.distance, -1);
		int[] queue = new int[this.last.length];
		int end = 0;
		queue[end++] = from;
		this.distance[from] = 0;
		for (int at = 0; at < end; at++) {
			int node = queue[at];
			for (int edge = this.last[node]; edge >= 0; edge = this.before[edge]) {
				if (this.room[edge ^ opposite] > 0 && this.distance[this.to[edge]] < 0) {
					this.distance[this.to[edge]] = this.distance[node] + 1;
					queue[end++] = this.to[edge];
				}
			}
		}
		return this.distance[this.source + this.sink - from] >= 0;
	}

}
