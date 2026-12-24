// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

import java.io.Serializable;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import rontolisp.internal.Splits;

// The keys in their order, in the red-black tree the API specification names: no red node
// has a red parent, and every way down from a node meets as many black ones. A put or a
// remove that breaks that recolours nodes on the way up and turns two or three, the cases
// of Cormen, Leiserson and Rivest's book, whose tree's shape is what a comparator can see. A
// node leaves the tree unlinked, never by taking another node's key, so an entry a
// program holds and the node an iterator stands on stay what they were. A view -- a
// range of keys, the keys against their order, or both -- is the tree and its bounds.
public class TreeMap<K, V> extends AbstractMap<K, V> implements NavigableMap<K, V>, Cloneable, Serializable {

    static final class Entry<K, V> implements Map.Entry<K, V> {

        final K key;

        V value;

        Entry<K, V> left;

        Entry<K, V> right;

        Entry<K, V> up;

        boolean red;

        Entry(K key, V value, Entry<K, V> up, boolean red) {
            this.key = key;
            this.value = value;
            this.up = up;
            this.red = red;
        }

        Entry<K, V> child(boolean onRight) {
            return onRight ? right : left;
        }

        void link(boolean onRight, Entry<K, V> child) {
            if (onRight) {
                right = child;
            }
            else {
                left = child;
            }
            if (child != null) {
                child.up = this;
            }
        }

        public K getKey() {
            return key;
        }

        public V getValue() {
            return value;
        }

        public V setValue(V replacement) {
            V old = value;
            value = replacement;
            return old;
        }

        public boolean equals(Object o) {
            return o instanceof Map.Entry<?, ?> other && Objects.equals(key, other.getKey())
                    && Objects.equals(value, other.getValue());
        }

        public int hashCode() {
            return (key == null ? 0 : key.hashCode()) ^ (value == null ? 0 : value.hashCode());
        }

        public String toString() {
            return key + "=" + value;
        }
    }

    // where near() looks from a key
    static final int LOWER = 0;

    static final int FLOOR = 1;

    static final int CEILING = 2;

    static final int HIGHER = 3;

    // what a walk gives of each node
    static final int KEYS = 0;

    static final int VALUES = 1;

    static final int ENTRIES = 2;

    private final Comparator<? super K> comparator;

    private Entry<K, V> root;

    private int count;

    int changes;

    public TreeMap() {
        comparator = null;
    }

    public TreeMap(Comparator<? super K> comparator) {
        this.comparator = comparator;
    }

    public TreeMap(Map<? extends K, ? extends V> m) {
        comparator = null;
        putAll(m);
    }

    public TreeMap(SortedMap<K, ? extends V> m) {
        comparator = m.comparator();
        fill(m.entrySet().iterator(), m.size(), false, null);
    }

    final int compare(Object a, Object b) {
        Comparator<? super K> order = comparator;
        if (order == null) {
            Comparable<Object> natural = (Comparable<Object>) a;
            return natural.compareTo(b);
        }
        return order.compare((K) a, (K) b);
    }

    private static boolean red(Entry<?, ?> n) {
        return n != null && n.red;
    }

    static <K, V> Entry<K, V> successor(Entry<K, V> n) {
        Entry<K, V> at = n.right;
        if (at != null) {
            while (at.left != null) {
                at = at.left;
            }
            return at;
        }
        at = n.up;
        while (at != null && n == at.right) {
            n = at;
            at = at.up;
        }
        return at;
    }

    static <K, V> Entry<K, V> predecessor(Entry<K, V> n) {
        Entry<K, V> at = n.left;
        if (at != null) {
            while (at.right != null) {
                at = at.right;
            }
            return at;
        }
        at = n.up;
        while (at != null && n == at.left) {
            n = at;
            at = at.up;
        }
        return at;
    }

    final Entry<K, V> first() {
        Entry<K, V> at = root;
        if (at != null) {
            while (at.left != null) {
                at = at.left;
            }
        }
        return at;
    }

    final Entry<K, V> last() {
        Entry<K, V> at = root;
        if (at != null) {
            while (at.right != null) {
                at = at.right;
            }
        }
        return at;
    }

    // The node of a key, or null. Under the keys' own order a key that has none (or is
    // null) is refused even where there is nothing to compare it with.
    final Entry<K, V> find(Object key) {
        Comparator<? super K> given = comparator;
        Comparable<Object> natural = given == null ? (Comparable<Object>) Objects.requireNonNull(key) : null;
        Entry<K, V> at = root;
        while (at != null) {
            int order = natural != null ? natural.compareTo(at.key) : given.compare((K) key, at.key);
            if (order < 0) {
                at = at.left;
            }
            else if (order > 0) {
                at = at.right;
            }
            else {
                return at;
            }
        }
        return null;
    }

    // The node of the nearest key below, at or below, at or above, or above a key.
    final Entry<K, V> near(Object key, int how) {
        boolean upward = how >= CEILING;
        Entry<K, V> best = null;
        Entry<K, V> at = root;
        while (at != null) {
            int order = compare(key, at.key);
            if (order == 0 && (how == FLOOR || how == CEILING)) {
                return at;
            }
            if (upward ? order < 0 : order > 0) {
                best = at;
                at = upward ? at.left : at.right;
            }
            else {
                at = upward ? at.right : at.left;
            }
        }
        return best;
    }

    // The node that took n's place under n's parent.
    private void replace(Entry<K, V> n, Entry<K, V> taker) {
        Entry<K, V> parent = n.up;
        if (taker != null) {
            taker.up = parent;
        }
        if (parent == null) {
            root = taker;
        }
        else if (parent.left == n) {
            parent.left = taker;
        }
        else {
            parent.right = taker;
        }
    }

    // Turns n with its child on a side: the child takes n's place, n goes below it.
    private void turn(Entry<K, V> n, boolean onRight) {
        Entry<K, V> raised = n.child(onRight);
        n.link(onRight, raised.child(!onRight));
        replace(n, raised);
        raised.link(!onRight, n);
    }

    // After the red node n was added, below a parent that may be red.
    private void added(Entry<K, V> n) {
        Entry<K, V> parent = n.up;
        while (red(parent)) {
            Entry<K, V> above = parent.up;
            boolean onRight = parent == above.right;
            Entry<K, V> beside = above.child(!onRight);
            above.red = true;
            if (!red(beside)) {
                if (n != parent.child(onRight)) {
                    turn(parent, !onRight);
                    parent = n;
                }
                parent.red = false;
                turn(above, onRight);
                return;
            }
            parent.red = false;
            beside.red = false;
            n = above;
            parent = n.up;
        }
        root.red = false;
    }

    // After a black node left the tree: n, null or the node that took its place below
    // parent, has one black node too few on every way down.
    private void removed(Entry<K, V> n, Entry<K, V> parent) {
        while (parent != null && !red(n)) {
            boolean onRight = n != parent.left;
            Entry<K, V> beside = parent.child(!onRight);
            if (beside.red) {
                beside.red = false;
                parent.red = true;
                turn(parent, !onRight);
                beside = parent.child(!onRight);
            }
            Entry<K, V> near = beside.child(onRight);
            Entry<K, V> far = beside.child(!onRight);
            if (red(far) || red(near)) {
                if (!red(far)) {
                    near.red = false;
                    turn(beside, onRight);
                    far = beside;
                    beside = near;
                }
                beside.red = parent.red;
                parent.red = false;
                far.red = false;
                turn(parent, !onRight);
                return;
            }
            beside.red = true;
            n = parent;
            parent = n.up;
        }
        if (n != null) {
            n.red = false;
        }
    }

    // Unlinks a node; a node with two children gives its place to the next node.
    final void delete(Entry<K, V> node) {
        Entry<K, V> from = node.up;
        Entry<K, V> rest = node.left;
        boolean red = node.red;
        if (rest == null || node.right == null) {
            if (rest == null) {
                rest = node.right;
            }
            replace(node, rest);
        }
        else {
            Entry<K, V> next = node.right;
            while (next.left != null) {
                next = next.left;
            }
            red = next.red;
            next.red = node.red;
            rest = next.right;
            from = next.up;
            if (from == node) {
                from = next;
            }
            else {
                from.link(false, rest);
                next.link(true, node.right);
            }
            next.link(false, node.left);
            replace(node, next);
        }
        node.left = null;
        node.right = null;
        node.up = null;
        count--;
        changes++;
        if (!red) {
            removed(rest, from);
        }
    }

    // A tree of so many items an iterator gives in order: entries, or keys of one value.
    // The middle one is the root and each half a tree of its own; the nodes below the last
    // full level are red.
    private Entry<K, V> built(Iterator<?> items, int n, boolean keys, V value, int full) {
        if (n == 0) {
            return null;
        }
        int lower = (n - 1) / 2;
        Entry<K, V> left = built(items, lower, keys, value, full >> 1);
        Object item = items.next();
        Entry<K, V> node;
        if (keys) {
            node = new Entry<>((K) item, value, null, full == 0);
        }
        else {
            Map.Entry<K, V> entry = (Map.Entry<K, V>) item;
            node = new Entry<>(entry.getKey(), entry.getValue(), null, full == 0);
        }
        Entry<K, V> right = built(items, n - 1 - lower, keys, value, full >> 1);
        node.link(false, left);
        node.link(true, right);
        return node;
    }

    // An empty tree made of items in this tree's order, with no comparison.
    // the same keys and values in a tree of its own, built from them in their order
    @SuppressWarnings("unchecked")
    public Object clone() {
        TreeMap<K, V> copy = (TreeMap<K, V>) rontolisp.internal.Support.copy(this);
        copy.root = null;
        copy.count = 0;
        copy.changes = 0;
        copy.fill(entrySet().iterator(), count, false, null);
        return copy;
    }

    final void fill(Iterator<?> items, int n, boolean keys, V value) {
        if (n > 0) {
            root = built(items, n, keys, value, n + 1 >> 1);
            count = n;
            changes++;
        }
    }

    public int size() {
        return count;
    }

    public boolean isEmpty() {
        return count == 0;
    }

    public Comparator<? super K> comparator() {
        return comparator;
    }

    public boolean containsKey(Object key) {
        return find(key) != null;
    }

    public boolean containsValue(Object value) {
        for (Entry<K, V> n = first(); n != null; n = successor(n)) {
            if (Objects.equals(value, n.value)) {
                return true;
            }
        }
        return false;
    }

    public V get(Object key) {
        Entry<K, V> node = find(key);
        return node == null ? null : node.value;
    }

    // The node of a key, or one made for it that is not in the tree yet: its own left
    // child, below the node it goes under, red where it goes on the right.
    private Entry<K, V> place(K key) {
        Entry<K, V> under = null;
        Entry<K, V> at = root;
        boolean onRight = false;
        while (at != null) {
            int order = compare(key, at.key);
            if (order == 0) {
                return at;
            }
            under = at;
            onRight = order > 0;
            at = at.child(onRight);
        }
        Entry<K, V> made = new Entry<>(key, null, under, onRight);
        made.left = made;
        return made;
    }

    // Puts a node place made into the tree.
    private void add(Entry<K, V> made, K key, V value) {
        made.left = null;
        made.value = value;
        Entry<K, V> under = made.up;
        if (under == null) {
            // a key nothing can be compared with is refused as a comparison of it would be
            compare(key, key);
            root = made;
        }
        else {
            under.link(made.red, made);
            made.red = true;
        }
        count++;
        changes++;
        added(made);
    }

    public V put(K key, V value) {
        Entry<K, V> node = place(key);
        if (node.left != node) {
            return node.setValue(value);
        }
        add(node, key, value);
        return null;
    }

    public V putIfAbsent(K key, V value) {
        Entry<K, V> node = place(key);
        if (node.left == node) {
            add(node, key, value);
            return null;
        }
        return node.value == null ? node.setValue(value) : node.value;
    }

    public V replace(K key, V value) {
        Entry<K, V> node = find(key);
        return node == null ? null : node.setValue(value);
    }

    public boolean replace(K key, V oldValue, V newValue) {
        Entry<K, V> node = find(key);
        if (node == null || !Objects.equals(oldValue, node.value)) {
            return false;
        }
        node.value = newValue;
        return true;
    }

    public void putAll(Map<? extends K, ? extends V> m) {
        if (count == 0 && m instanceof SortedMap<?, ?> sorted && Objects.equals(comparator, sorted.comparator())) {
            fill(m.entrySet().iterator(), m.size(), false, null);
            return;
        }
        super.putAll(m);
    }

    public V remove(Object key) {
        Entry<K, V> node = find(key);
        if (node == null) {
            return null;
        }
        V value = node.value;
        delete(node);
        return value;
    }

    public void clear() {
        if (root != null) {
            root = null;
            count = 0;
            changes++;
        }
    }

    // A function given the map may not change it: what it changed stays, what it
    // answered is not put.
    private V settled(Entry<K, V> node, K key, int before, V made) {
        if (changes != before) {
            throw new ConcurrentModificationException();
        }
        if (node.left == node) {
            if (made != null) {
                add(node, key, made);
            }
        }
        else if (made == null) {
            delete(node);
        }
        else {
            node.value = made;
        }
        return made;
    }

    public V computeIfAbsent(K key, Function<? super K, ? extends V> function) {
        Objects.requireNonNull(function);
        Entry<K, V> node = place(key);
        if (node.value != null) {
            return node.value;
        }
        int before = changes;
        V made = function.apply(key);
        return made == null && changes == before ? null : settled(node, key, before, made);
    }

    public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        Entry<K, V> node = find(key);
        if (node == null || node.value == null) {
            return null;
        }
        int before = changes;
        return settled(node, key, before, function.apply(key, node.value));
    }

    public V compute(K key, BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        Entry<K, V> node = place(key);
        int before = changes;
        return settled(node, key, before, function.apply(key, node.value));
    }

    public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> function) {
        Objects.requireNonNull(value);
        Objects.requireNonNull(function);
        Entry<K, V> node = place(key);
        int before = changes;
        return settled(node, key, before, node.value == null ? value : function.apply(node.value, value));
    }

    public void forEach(BiConsumer<? super K, ? super V> action) {
        Objects.requireNonNull(action);
        int expected = changes;
        for (Entry<K, V> n = first(); n != null; n = successor(n)) {
            action.accept(n.key, n.value);
            if (changes != expected) {
                throw new ConcurrentModificationException();
            }
        }
    }

    public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        int expected = changes;
        for (Entry<K, V> n = first(); n != null; n = successor(n)) {
            n.value = function.apply(n.key, n.value);
            if (changes != expected) {
                throw new ConcurrentModificationException();
            }
        }
    }

    // What the navigation answers: a copy of the entry nothing changes.
    static <K, V> Map.Entry<K, V> snapshot(Entry<K, V> n) {
        return n == null ? null : new AbstractMap.SimpleImmutableEntry<>(n.key, n.value);
    }

    static <K> K key(Entry<K, ?> n) {
        if (n == null) {
            throw new NoSuchElementException();
        }
        return n.key;
    }

    static <K> K keyOrNull(Entry<K, ?> n) {
        return n == null ? null : n.key;
    }

    final Map.Entry<K, V> taken(Entry<K, V> n) {
        if (n == null) {
            return null;
        }
        Map.Entry<K, V> entry = snapshot(n);
        delete(n);
        return entry;
    }

    public K firstKey() {
        return key(first());
    }

    public K lastKey() {
        return key(last());
    }

    public Map.Entry<K, V> firstEntry() {
        return snapshot(first());
    }

    public Map.Entry<K, V> lastEntry() {
        return snapshot(last());
    }

    public Map.Entry<K, V> pollFirstEntry() {
        return taken(first());
    }

    public Map.Entry<K, V> pollLastEntry() {
        return taken(last());
    }

    public Map.Entry<K, V> lowerEntry(K key) {
        return snapshot(near(key, LOWER));
    }

    public K lowerKey(K key) {
        return keyOrNull(near(key, LOWER));
    }

    public Map.Entry<K, V> floorEntry(K key) {
        return snapshot(near(key, FLOOR));
    }

    public K floorKey(K key) {
        return keyOrNull(near(key, FLOOR));
    }

    public Map.Entry<K, V> ceilingEntry(K key) {
        return snapshot(near(key, CEILING));
    }

    public K ceilingKey(K key) {
        return keyOrNull(near(key, CEILING));
    }

    public Map.Entry<K, V> higherEntry(K key) {
        return snapshot(near(key, HIGHER));
    }

    public K higherKey(K key) {
        return keyOrNull(near(key, HIGHER));
    }

    public Set<K> keySet() {
        return navigableKeySet();
    }

    public NavigableSet<K> navigableKeySet() {
        return new KeySet<>(this);
    }

    public NavigableSet<K> descendingKeySet() {
        return descendingMap().navigableKeySet();
    }

    public Collection<V> values() {
        return new Values<>(this, null);
    }

    public Set<Map.Entry<K, V>> entrySet() {
        return new EntrySet<>(this, null);
    }

    public NavigableMap<K, V> descendingMap() {
        return new View<>(this, true, true, null, false, true, null, false, true);
    }

    public NavigableMap<K, V> subMap(K fromKey, boolean fromInclusive, K toKey, boolean toInclusive) {
        return View.ranged(this, false, false, fromKey, fromInclusive, false, toKey, toInclusive);
    }

    public NavigableMap<K, V> headMap(K toKey, boolean inclusive) {
        return View.ranged(this, false, true, null, false, false, toKey, inclusive);
    }

    public NavigableMap<K, V> tailMap(K fromKey, boolean inclusive) {
        return View.ranged(this, false, false, fromKey, inclusive, true, null, false);
    }

    public SortedMap<K, V> subMap(K fromKey, K toKey) {
        return subMap(fromKey, true, toKey, false);
    }

    public SortedMap<K, V> headMap(K toKey) {
        return headMap(toKey, false);
    }

    public SortedMap<K, V> tailMap(K fromKey) {
        return tailMap(fromKey, true);
    }

    // The nodes of the tree or of a view, with or against the map's order.
    final Walk<K, V, ?> walk(int part, boolean down) {
        return down ? new Walk<>(this, last(), null, true, part) : new Walk<>(this, first(), null, false, part);
    }

    static <K> Iterator<K> keys(NavigableMap<K, ?> map, boolean down) {
        Walk<K, ?, ?> walk = map instanceof View ? ((View<K, ?>) map).walk(KEYS, down)
                : ((TreeMap<K, ?>) map).walk(KEYS, down);
        return (Iterator<K>) walk;
    }

    // The spliterator of the keys of the tree or of a view, as a JDK's reports: the
    // tree's sorted with its size, the descending map's of the tree with its size, any
    // other view's of a size not known, sorted where it is in the tree's order.
    static <K> Spliterator<K> keySplit(NavigableMap<K, ?> map, Collection<K> keys) {
        if (!(map instanceof View)) {
            return Splits.sorted(keys, Spliterator.ORDERED | Spliterator.DISTINCT | Spliterator.SORTED
                    | Spliterator.SIZED, map.comparator(), -1);
        }
        View<K, ?> view = (View<K, ?>) map;
        if (view.whole) {
            return Splits.of(keys, Spliterator.ORDERED | Spliterator.DISTINCT | Spliterator.SIZED);
        }
        if (view.descending) {
            return Splits.unsized(keys, Spliterator.ORDERED | Spliterator.DISTINCT);
        }
        return Splits.sorted(keys, Spliterator.ORDERED | Spliterator.DISTINCT | Spliterator.SORTED,
                view.tree.comparator, Long.MAX_VALUE);
    }

    static final class Walk<K, V, T> implements Iterator<T> {

        private final TreeMap<K, V> tree;

        private Entry<K, V> ahead;

        // the first node not to give, or null for the end of the tree
        private final Entry<K, V> fence;

        private final boolean down;

        private final int part;

        private Entry<K, V> last;

        private int expected;

        Walk(TreeMap<K, V> tree, Entry<K, V> ahead, Entry<K, V> fence, boolean down, int part) {
            this.tree = tree;
            this.ahead = ahead == fence ? null : ahead;
            this.fence = fence;
            this.down = down;
            this.part = part;
            this.expected = tree.changes;
        }

        public boolean hasNext() {
            return ahead != null;
        }

        public T next() {
            Entry<K, V> n = ahead;
            if (n == null) {
                throw new NoSuchElementException();
            }
            if (tree.changes != expected) {
                throw new ConcurrentModificationException();
            }
            Entry<K, V> next = down ? predecessor(n) : successor(n);
            ahead = next == fence ? null : next;
            last = n;
            Object given = part == KEYS ? n.key : part == VALUES ? n.value : n;
            return (T) given;
        }

        public void remove() {
            if (last == null) {
                throw new IllegalStateException();
            }
            if (tree.changes != expected) {
                throw new ConcurrentModificationException();
            }
            tree.delete(last);
            last = null;
            expected = tree.changes;
        }
    }

    // The keys of the tree or of a view: a TreeSet over the map, to which nothing is added.
    static final class KeySet<K> extends TreeSet<K> {

        KeySet(NavigableMap<K, ?> map) {
            super((NavigableMap<K, Object>) map);
        }

        NavigableSet<K> made(NavigableMap<K, Object> m) {
            return new KeySet<>(m);
        }

        public boolean add(K e) {
            throw new UnsupportedOperationException();
        }

        public boolean addAll(Collection<? extends K> c) {
            if (c.isEmpty()) {
                return false;
            }
            throw new UnsupportedOperationException();
        }
    }

    // The values of the tree or of a view.
    static final class Values<K, V> extends AbstractCollection<V> {

        private final TreeMap<K, V> tree;

        private final View<K, V> view;

        Values(TreeMap<K, V> tree, View<K, V> view) {
            this.tree = tree;
            this.view = view;
        }

        public int size() {
            return view == null ? tree.count : view.size();
        }

        public boolean isEmpty() {
            return view == null ? tree.count == 0 : view.isEmpty();
        }

        public boolean contains(Object o) {
            return view == null ? tree.containsValue(o) : view.containsValue(o);
        }

        public void clear() {
            if (view == null) {
                tree.clear();
            }
            else {
                view.clear();
            }
        }

        public Iterator<V> iterator() {
            Walk<K, V, ?> walk = view == null ? tree.walk(VALUES, false) : view.walk(VALUES, false);
            return (Iterator<V>) walk;
        }

        public Spliterator<V> spliterator() {
            return Splits.of(this, view == null ? Spliterator.ORDERED | Spliterator.SIZED
                    : Spliterator.SIZED | Spliterator.SUBSIZED);
        }
    }

    // The entries of the tree or of a view: its nodes, whose value can be set.
    static final class EntrySet<K, V> extends AbstractSet<Map.Entry<K, V>> {

        private final TreeMap<K, V> tree;

        private final View<K, V> view;

        EntrySet(TreeMap<K, V> tree, View<K, V> view) {
            this.tree = tree;
            this.view = view;
        }

        public int size() {
            return view == null ? tree.count : view.size();
        }

        public boolean isEmpty() {
            return view == null ? tree.count == 0 : view.isEmpty();
        }

        // the node of an entry equal to o, or null
        private Entry<K, V> held(Object o) {
            if (!(o instanceof Map.Entry)) {
                return null;
            }
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) o;
            Object key = entry.getKey();
            if (view != null && !view.inRange(key)) {
                return null;
            }
            Entry<K, V> node = tree.find(key);
            return node != null && Objects.equals(node.value, entry.getValue()) ? node : null;
        }

        public boolean contains(Object o) {
            return held(o) != null;
        }

        public boolean remove(Object o) {
            Entry<K, V> node = held(o);
            if (node == null) {
                return false;
            }
            tree.delete(node);
            return true;
        }

        public void clear() {
            if (view == null) {
                tree.clear();
            }
            else {
                view.clear();
            }
        }

        public Iterator<Map.Entry<K, V>> iterator() {
            Walk<K, V, ?> walk = view == null ? tree.walk(ENTRIES, false) : view.walk(ENTRIES, false);
            return (Iterator<Map.Entry<K, V>>) walk;
        }

        public Spliterator<Map.Entry<K, V>> spliterator() {
            if (view != null) {
                return Splits.of(this, Spliterator.DISTINCT | Spliterator.SIZED | Spliterator.SUBSIZED);
            }
            TreeMap<K, V> order = tree;
            Comparator<Map.Entry<K, V>> byKey = (Map.Entry<K, V> a, Map.Entry<K, V> b) -> order.compare(a.getKey(),
                    b.getKey());
            return Splits.sorted(this, Spliterator.ORDERED | Spliterator.DISTINCT | Spliterator.SORTED
                    | Spliterator.SIZED, byKey, -1);
        }
    }

    // The keys between two bounds (each one there or not, holding its key or not), in
    // the tree's order or against it. The bounds and the order are the tree's own:
    // against it, the low bound is where the view ends.
    static class View<K, V> extends AbstractMap<K, V> implements NavigableMap<K, V>, Serializable {

        final TreeMap<K, V> tree;

        final boolean descending;

        private final boolean fromStart;

        private final K lo;

        private final boolean loInclusive;

        private final boolean toEnd;

        private final K hi;

        private final boolean hiInclusive;

        // the descending map of the tree itself, whose keys report their number
        final boolean whole;

        View(TreeMap<K, V> tree, boolean descending, boolean fromStart, K lo, boolean loInclusive, boolean toEnd, K hi,
                boolean hiInclusive, boolean whole) {
            this.tree = tree;
            this.descending = descending;
            this.fromStart = fromStart;
            this.lo = lo;
            this.loInclusive = loInclusive;
            this.toEnd = toEnd;
            this.hi = hi;
            this.hiInclusive = hiInclusive;
            this.whole = whole;
        }

        // A new range: its two bounds in order, or its one bound one the order can compare.
        static <K, V> View<K, V> ranged(TreeMap<K, V> tree, boolean descending, boolean fromStart, K lo,
                boolean loInclusive, boolean toEnd, K hi, boolean hiInclusive) {
            if (!fromStart && !toEnd) {
                if (tree.compare(lo, hi) > 0) {
                    throw new IllegalArgumentException("fromKey > toKey");
                }
            }
            else if (!fromStart) {
                tree.compare(lo, lo);
            }
            else if (!toEnd) {
                tree.compare(hi, hi);
            }
            return Arrays.asked()
                    ? new Counted<>(tree, descending, fromStart, lo, loInclusive, toEnd, hi, hiInclusive)
                    : new View<>(tree, descending, fromStart, lo, loInclusive, toEnd, hi, hiInclusive, false);
        }

        private boolean tooLow(Object key) {
            if (fromStart) {
                return false;
            }
            int order = tree.compare(key, lo);
            return order < 0 || (order == 0 && !loInclusive);
        }

        private boolean tooHigh(Object key) {
            if (toEnd) {
                return false;
            }
            int order = tree.compare(key, hi);
            return order > 0 || (order == 0 && !hiInclusive);
        }

        boolean inRange(Object key) {
            return !tooLow(key) && !tooHigh(key);
        }

        // A bound of a view of this view: inside it, or on a bound of it the new one
        // leaves out too.
        private boolean bounds(Object key, boolean inclusive) {
            if (inclusive) {
                return inRange(key);
            }
            return (fromStart || tree.compare(key, lo) >= 0) && (toEnd || tree.compare(hi, key) >= 0);
        }

        private TreeMap.Entry<K, V> low() {
            TreeMap.Entry<K, V> n = fromStart ? tree.first() : tree.near(lo, loInclusive ? CEILING : HIGHER);
            return n == null || tooHigh(n.key) ? null : n;
        }

        private TreeMap.Entry<K, V> high() {
            TreeMap.Entry<K, V> n = toEnd ? tree.last() : tree.near(hi, hiInclusive ? FLOOR : LOWER);
            return n == null || tooLow(n.key) ? null : n;
        }

        // the node past the range in the tree's order, or null at the end of the tree
        private TreeMap.Entry<K, V> highFence() {
            return toEnd ? null : tree.near(hi, hiInclusive ? HIGHER : CEILING);
        }

        private TreeMap.Entry<K, V> lowFence() {
            return fromStart ? null : tree.near(lo, loInclusive ? LOWER : FLOOR);
        }

        // the node of the least key above, or at or above, a key in the range
        private TreeMap.Entry<K, V> above(Object key, boolean inclusive) {
            if (tooLow(key)) {
                return low();
            }
            TreeMap.Entry<K, V> n = tree.near(key, inclusive ? CEILING : HIGHER);
            return n == null || tooHigh(n.key) ? null : n;
        }

        private TreeMap.Entry<K, V> below(Object key, boolean inclusive) {
            if (tooHigh(key)) {
                return high();
            }
            TreeMap.Entry<K, V> n = tree.near(key, inclusive ? FLOOR : LOWER);
            return n == null || tooLow(n.key) ? null : n;
        }

        private TreeMap.Entry<K, V> first() {
            return descending ? high() : low();
        }

        private TreeMap.Entry<K, V> last() {
            return descending ? low() : high();
        }

        Walk<K, V, ?> walk(int part, boolean against) {
            if (descending != against) {
                TreeMap.Entry<K, V> start = high();
                return new Walk<>(tree, start, lowFence(), true, part);
            }
            TreeMap.Entry<K, V> start = low();
            return new Walk<>(tree, start, highFence(), false, part);
        }

        public int size() {
            if (fromStart && toEnd) {
                return tree.count;
            }
            int n = 0;
            Walk<K, V, ?> walk = walk(KEYS, false);
            while (walk.hasNext()) {
                walk.next();
                n++;
            }
            return n;
        }

        public boolean isEmpty() {
            if (fromStart && toEnd) {
                return tree.count == 0;
            }
            TreeMap.Entry<K, V> n = low();
            return n == null || tooHigh(n.key);
        }

        public boolean containsKey(Object key) {
            return inRange(key) && tree.containsKey(key);
        }

        public V get(Object key) {
            return inRange(key) ? tree.get(key) : null;
        }

        public V put(K key, V value) {
            if (!inRange(key)) {
                throw new IllegalArgumentException("key out of range");
            }
            return tree.put(key, value);
        }

        public V remove(Object key) {
            return inRange(key) ? tree.remove(key) : null;
        }

        private void inside(Object key, Object value) {
            if (value != null && !inRange(key)) {
                throw new IllegalArgumentException("key out of range");
            }
        }

        public V putIfAbsent(K key, V value) {
            inside(key, key);
            return tree.putIfAbsent(key, value);
        }

        public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> function) {
            inside(key, key);
            return tree.merge(key, value, function);
        }

        public V computeIfAbsent(K key, Function<? super K, ? extends V> function) {
            if (inRange(key)) {
                return tree.computeIfAbsent(key, function);
            }
            if (function.apply(key) != null) {
                throw new IllegalArgumentException("key out of range");
            }
            return null;
        }

        public V compute(K key, BiFunction<? super K, ? super V, ? extends V> function) {
            if (inRange(key)) {
                return tree.compute(key, function);
            }
            if (function.apply(key, null) != null) {
                throw new IllegalArgumentException("key out of range");
            }
            return null;
        }

        public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> function) {
            return inRange(key) ? tree.computeIfPresent(key, function) : null;
        }

        public void clear() {
            if (fromStart && toEnd) {
                tree.clear();
                return;
            }
            Walk<K, V, ?> walk = walk(KEYS, false);
            while (walk.hasNext()) {
                walk.next();
                walk.remove();
            }
        }

        public Comparator<? super K> comparator() {
            Comparator<? super K> order = tree.comparator;
            if (!descending) {
                return order;
            }
            return order == null ? Collections.reverseOrder() : Collections.reverseOrder(order);
        }

        public K firstKey() {
            return key(first());
        }

        public K lastKey() {
            return key(last());
        }

        public Map.Entry<K, V> firstEntry() {
            return snapshot(first());
        }

        public Map.Entry<K, V> lastEntry() {
            return snapshot(last());
        }

        public Map.Entry<K, V> pollFirstEntry() {
            return tree.taken(first());
        }

        public Map.Entry<K, V> pollLastEntry() {
            return tree.taken(last());
        }

        public Map.Entry<K, V> lowerEntry(K key) {
            return snapshot(descending ? above(key, false) : below(key, false));
        }

        public K lowerKey(K key) {
            return keyOrNull(descending ? above(key, false) : below(key, false));
        }

        public Map.Entry<K, V> floorEntry(K key) {
            return snapshot(descending ? above(key, true) : below(key, true));
        }

        public K floorKey(K key) {
            return keyOrNull(descending ? above(key, true) : below(key, true));
        }

        public Map.Entry<K, V> ceilingEntry(K key) {
            return snapshot(descending ? below(key, true) : above(key, true));
        }

        public K ceilingKey(K key) {
            return keyOrNull(descending ? below(key, true) : above(key, true));
        }

        public Map.Entry<K, V> higherEntry(K key) {
            return snapshot(descending ? below(key, false) : above(key, false));
        }

        public K higherKey(K key) {
            return keyOrNull(descending ? below(key, false) : above(key, false));
        }

        public Set<K> keySet() {
            return navigableKeySet();
        }

        public NavigableSet<K> navigableKeySet() {
            return new KeySet<>(this);
        }

        public NavigableSet<K> descendingKeySet() {
            return descendingMap().navigableKeySet();
        }

        public Collection<V> values() {
            return new TreeMap.Values<>(tree, this);
        }

        public Set<Map.Entry<K, V>> entrySet() {
            return new EntrySet<>(tree, this);
        }

        public NavigableMap<K, V> descendingMap() {
            return ranged(tree, !descending, fromStart, lo, loInclusive, toEnd, hi, hiInclusive);
        }

        // A view of this view, its bounds named as this view's order names them.
        public NavigableMap<K, V> subMap(K fromKey, boolean fromInclusive, K toKey, boolean toInclusive) {
            if (!bounds(fromKey, fromInclusive)) {
                throw new IllegalArgumentException("fromKey out of range");
            }
            if (!bounds(toKey, toInclusive)) {
                throw new IllegalArgumentException("toKey out of range");
            }
            return descending ? ranged(tree, true, false, toKey, toInclusive, false, fromKey, fromInclusive)
                    : ranged(tree, false, false, fromKey, fromInclusive, false, toKey, toInclusive);
        }

        public NavigableMap<K, V> headMap(K toKey, boolean inclusive) {
            if (!bounds(toKey, inclusive)) {
                throw new IllegalArgumentException("toKey out of range");
            }
            return descending ? ranged(tree, true, false, toKey, inclusive, toEnd, hi, hiInclusive)
                    : ranged(tree, false, fromStart, lo, loInclusive, false, toKey, inclusive);
        }

        public NavigableMap<K, V> tailMap(K fromKey, boolean inclusive) {
            if (!bounds(fromKey, inclusive)) {
                throw new IllegalArgumentException("fromKey out of range");
            }
            return descending ? ranged(tree, true, fromStart, lo, loInclusive, false, fromKey, inclusive)
                    : ranged(tree, false, false, fromKey, inclusive, toEnd, hi, hiInclusive);
        }

        public SortedMap<K, V> subMap(K fromKey, K toKey) {
            return subMap(fromKey, true, toKey, false);
        }

        public SortedMap<K, V> headMap(K toKey) {
            return headMap(toKey, false);
        }

        public SortedMap<K, V> tailMap(K fromKey) {
            return tailMap(fromKey, true);
        }
    }

    // A view whose entries are counted once until the tree changes and whose descending view is
    // made once: what a program that can tell which pairs its comparators are asked about has
    // of a range.
    static final class Counted<K, V> extends View<K, V> {

        private int size;

        // the tree's changes the count was made at
        private int at = -1;

        private NavigableMap<K, V> down;

        Counted(TreeMap<K, V> tree, boolean descending, boolean fromStart, K lo, boolean loInclusive, boolean toEnd,
                K hi, boolean hiInclusive) {
            super(tree, descending, fromStart, lo, loInclusive, toEnd, hi, hiInclusive, false);
        }

        public int size() {
            if (at != tree.changes) {
                size = super.size();
                at = tree.changes;
            }
            return size;
        }

        public NavigableMap<K, V> descendingMap() {
            if (down == null) {
                down = super.descendingMap();
            }
            return down;
        }
    }
}
