package am.ik.rontolisp.java;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The order the structures of a program's classes are written in where its dispatches and
 * its tests search them ({@code %obj-which}): a search is as long as the runs of classes
 * it answers alike, so the classes standing one after another are those the program's
 * searches answer most alike. A class stands before the classes under it, which follow it
 * without another between, so the test of a class is one run.
 *
 * <p>
 * It is made of the classes, their names and what each search answers, whatever order the
 * lowering met them in: a change elsewhere of the lowering moves no class.
 */
final class JavaStructureOrder {

	/** The answers of a class no search finds. */
	private static final long[] NONE = {};

	/** The most sweeps over the classes looking for a shorter order. */
	private static final int SWEEPS = 20;

	/** The most blocks moved together. */
	private static final int MOVED = 3;

	private final Map<JavaClass, long[]> answers = new HashMap<>();

	private final Map<JavaClass, List<JavaClass>> under = new HashMap<>();

	/** How many searches were told. */
	private int searches;

	/** What each class answers to the searches told so far. */
	private final Map<JavaClass, List<Long>> told = new HashMap<>();

	/**
	 * Tells what a search answers.
	 * @param clauses the classes of each answer; the first that lists a class answers it
	 */
	void search(List<? extends Collection<JavaClass>> clauses) {
		long search = (long) this.searches++ << Integer.SIZE;
		Set<JavaClass> answered = new HashSet<>();
		for (int clause = 0; clause < clauses.size(); clause++) {
			for (JavaClass type : clauses.get(clause)) {
				if (answered.add(type)) {
					this.told.computeIfAbsent(type, key -> new ArrayList<>()).add(search | clause);
				}
			}
		}
	}

	/**
	 * The order of classes.
	 * @param classes the classes, the ones above each among them or in none
	 * @return each class's place
	 */
	Map<JavaClass, Integer> of(Collection<JavaClass> classes) {
		List<JavaClass> named = new ArrayList<>(classes);
		named.sort(Comparator.comparing(each -> each.binaryName));
		Set<JavaClass> known = new HashSet<>(named);
		List<JavaClass> roots = new ArrayList<>();
		for (JavaClass each : named) {
			this.answers.put(each,
					this.told.getOrDefault(each, List.of()).stream().mapToLong(Long::longValue).toArray());
			JavaClass above = each.superclass;
			if (above != null && known.contains(above)) {
				this.under.computeIfAbsent(above, key -> new ArrayList<>()).add(each);
			}
			else {
				roots.add(each);
			}
		}
		List<JavaClass> order = new ArrayList<>();
		place(NONE, roots, order);
		Map<JavaClass, Integer> places = new HashMap<>();
		for (JavaClass each : order) {
			places.put(each, places.size());
		}
		return places;
	}

	/**
	 * Classes that stand together.
	 *
	 * @param classes the classes
	 * @param first what the first answers
	 * @param last what the last answers
	 */
	private record Block(List<JavaClass> classes, long[] first, long[] last) {

		/** Whether it is the same from both ends: its classes are answered alike. */
		boolean turns() {
			return this.first == this.last;
		}

	}

	/** Places the classes under one, each with those under it, behind it. */
	private void place(long[] from, List<JavaClass> children, List<JavaClass> out) {
		// those answered alike with none under them are one block
		Map<List<Long>, Block> alike = new HashMap<>();
		List<Block> blocks = new ArrayList<>();
		for (JavaClass child : children) {
			long[] own = answers(child);
			List<JavaClass> below = this.under.getOrDefault(child, List.of());
			if (below.isEmpty()) {
				Block block = alike.computeIfAbsent(Arrays.stream(own).boxed().toList(), key -> {
					Block made = new Block(new ArrayList<>(), own, own);
					blocks.add(made);
					return made;
				});
				block.classes().add(child);
			}
			else {
				List<JavaClass> block = new ArrayList<>(List.of(child));
				place(own, below, block);
				blocks.add(new Block(block, own, answers(block.get(block.size() - 1))));
			}
		}
		for (Block block : shortened(from, nearest(from, blocks))) {
			out.addAll(block.classes());
		}
	}

	private long[] answers(JavaClass type) {
		return this.answers.getOrDefault(type, NONE);
	}

	/** The blocks, each the nearest of those left to the one before it. */
	private static List<Block> nearest(long[] from, List<Block> blocks) {
		List<Block> left = new LinkedList<>(blocks);
		List<Block> path = new ArrayList<>();
		long[] at = from;
		while (!left.isEmpty()) {
			long[] last = at;
			Block nearest = Collections.min(left, Comparator.comparingInt(block -> changes(last, block.first())));
			left.remove(nearest);
			path.add(nearest);
			at = nearest.last();
		}
		return path;
	}

	/**
	 * Moves a few blocks at a time to where fewer answers change, and turns those between
	 * two around, while either makes the whole shorter.
	 */
	private static List<Block> shortened(long[] from, List<Block> path) {
		boolean moved = path.size() > 2;
		for (int sweep = 0; moved && sweep < SWEEPS; sweep++) {
			moved = false;
			for (int length = 1; length <= MOVED; length++) {
				for (int i = 0; i + length <= path.size(); i++) {
					moved |= move(from, path, i, length);
				}
			}
			for (int i = 0; i < path.size() - 1; i++) {
				for (int j = i; j < path.size() && path.get(j).turns(); j++) {
					long[] before = lastBefore(from, path, i);
					long[] after = firstFrom(path, j + 1);
					long[] first = path.get(i).first();
					long[] last = path.get(j).last();
					if (changes(before, last) + changes(first, after) < changes(before, first) + changes(last, after)) {
						Collections.reverse(path.subList(i, j + 1));
						moved = true;
					}
				}
			}
		}
		return path;
	}

	/** Moves blocks to the place that shortens the path most, if one does. */
	private static boolean move(long[] from, List<Block> path, int at, int length) {
		long[] first = path.get(at).first();
		long[] last = path.get(at + length - 1).last();
		long[] before = lastBefore(from, path, at);
		long[] after = firstFrom(path, at + length);
		int gained = changes(before, first) + changes(last, after) - changes(before, after);
		int best = 0;
		int to = -1;
		for (int i = 0; gained > 0 && i <= path.size(); i++) {
			if (i >= at && i <= at + length) {
				continue;
			}
			long[] left = lastBefore(from, path, i);
			long[] right = firstFrom(path, i);
			int gain = gained - changes(left, first) - changes(last, right) + changes(left, right);
			if (gain > best) {
				best = gain;
				to = i;
			}
		}
		if (to < 0) {
			return false;
		}
		List<Block> blocks = path.subList(at, at + length);
		List<Block> moved = List.copyOf(blocks);
		blocks.clear();
		path.addAll(to > at ? to - length : to, moved);
		return true;
	}

	private static long[] lastBefore(long[] from, List<Block> path, int at) {
		return at == 0 ? from : path.get(at - 1).last();
	}

	private static long[] firstFrom(List<Block> path, int at) {
		return at == path.size() ? NONE : path.get(at).first();
	}

	/** How many searches answer two classes otherwise. */
	private static int changes(long[] one, long[] other) {
		if (one == other) {
			return 0;
		}
		int changes = 0;
		int i = 0;
		int j = 0;
		while (i < one.length && j < other.length) {
			long search = one[i] >> Integer.SIZE;
			long with = other[j] >> Integer.SIZE;
			if (search != with || one[i] != other[j]) {
				changes++;
			}
			i += search <= with ? 1 : 0;
			j += with <= search ? 1 : 0;
		}
		return changes + one.length - i + other.length - j;
	}

}
