// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

import java.io.Serializable;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import rontolisp.internal.Splits;

public final class Collections {

    // The three empty collections as fields: read where a program names one, as a call
    // of the method written here (JavaIntrinsics.ANSWERED_FIELDS), so that a program
    // naming none makes none.
    public static final List EMPTY_LIST = emptyList();

    public static final Set EMPTY_SET = emptySet();

    public static final Map EMPTY_MAP = emptyMap();

    private Collections() {
    }

    public static <T extends Comparable<? super T>> void sort(List<T> list) {
        list.sort(null);
    }

    public static <T> void sort(List<T> list, Comparator<? super T> c) {
        list.sort(c);
    }

    // The index of a key in a list in its order, or -(where it would go) - 1.
    public static <T> int binarySearch(List<? extends Comparable<? super T>> list, T key) {
        int low = 0;
        int high = list.size() - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int order = ((Comparable) list.get(middle)).compareTo(key);
            if (order < 0) {
                low = middle + 1;
            }
            else if (order > 0) {
                high = middle - 1;
            }
            else {
                return middle;
            }
        }
        return -(low + 1);
    }

    public static <T> int binarySearch(List<? extends T> list, T key, Comparator<? super T> c) {
        if (c == null) {
            List raw = list;
            return binarySearch(raw, key);
        }
        int low = 0;
        int high = list.size() - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int order = c.compare(list.get(middle), key);
            if (order < 0) {
                low = middle + 1;
            }
            else if (order > 0) {
                high = middle - 1;
            }
            else {
                return middle;
            }
        }
        return -(low + 1);
    }

    public static void swap(List<?> list, int i, int j) {
        List raw = list;
        Object moved = raw.get(i);
        raw.set(i, raw.get(j));
        raw.set(j, moved);
    }

    public static void reverse(List<?> list) {
        for (int i = 0, j = list.size() - 1; i < j; i++, j--) {
            swap(list, i, j);
        }
    }

    // From the last element down to the second, each swapped with one before it or itself.
    public static void shuffle(List<?> list, Random random) {
        for (int i = list.size(); i > 1; i--) {
            swap(list, i - 1, random.nextInt(i));
        }
    }

    public static void shuffle(List<?> list) {
        shuffle(list, new Random());
    }

    public static <T extends Object & Comparable<? super T>> T max(Collection<? extends T> c) {
        Iterator<? extends T> each = c.iterator();
        T best = each.next();
        while (each.hasNext()) {
            T next = each.next();
            if (next.compareTo(best) > 0) {
                best = next;
            }
        }
        return best;
    }

    public static <T> T max(Collection<? extends T> c, Comparator<? super T> order) {
        Iterator<? extends T> each = c.iterator();
        T best = each.next();
        while (each.hasNext()) {
            T next = each.next();
            if (order.compare(next, best) > 0) {
                best = next;
            }
        }
        return best;
    }

    public static <T extends Object & Comparable<? super T>> T min(Collection<? extends T> c) {
        Iterator<? extends T> each = c.iterator();
        T best = each.next();
        while (each.hasNext()) {
            T next = each.next();
            if (next.compareTo(best) < 0) {
                best = next;
            }
        }
        return best;
    }

    public static <T> T min(Collection<? extends T> c, Comparator<? super T> order) {
        Iterator<? extends T> each = c.iterator();
        T best = each.next();
        while (each.hasNext()) {
            T next = each.next();
            if (order.compare(next, best) < 0) {
                best = next;
            }
        }
        return best;
    }

    public static int frequency(Collection<?> c, Object o) {
        int found = 0;
        for (Object e : c) {
            if (o == null ? e == null : o.equals(e)) {
                found++;
            }
        }
        return found;
    }

    // A set among the two is asked for the other's elements, the first when both are sets;
    // of two that are no sets the longer is asked, the second when they are as long.
    public static boolean disjoint(Collection<?> c1, Collection<?> c2) {
        Collection<?> asked = c2;
        Collection<?> walked = c1;
        boolean turned = c1 instanceof Set;
        if (!turned && !(c2 instanceof Set)) {
            int first = c1.size();
            int second = c2.size();
            if (first == 0 || second == 0) {
                return true;
            }
            turned = first > second;
        }
        if (turned) {
            asked = c1;
            walked = c2;
        }
        for (Object e : walked) {
            if (asked.contains(e)) {
                return false;
            }
        }
        return true;
    }

    public static <T> void copy(List<? super T> dest, List<? extends T> src) {
        if (src.size() > dest.size()) {
            throw new IndexOutOfBoundsException("Source does not fit in dest");
        }
        ListIterator<? super T> into = dest.listIterator();
        for (T e : src) {
            into.next();
            into.set(e);
        }
    }

    @SafeVarargs
    public static <T> boolean addAll(Collection<? super T> c, T... elements) {
        boolean changed = false;
        for (T element : elements) {
            if (c.add(element)) {
                changed = true;
            }
        }
        return changed;
    }

    public static <T> void fill(List<? super T> list, T value) {
        int n = list.size();
        for (int i = 0; i < n; i++) {
            list.set(i, value);
        }
    }

    public static <T> List<T> nCopies(int n, T value) {
        if (n < 0) {
            throw new IllegalArgumentException("List length = " + n);
        }
        return new CopiesList<>(n, value);
    }

    public static <T> List<T> emptyList() {
        return (List<T>) EmptyList.SELF;
    }

    public static <T> Set<T> emptySet() {
        return (Set<T>) EmptySet.SELF;
    }

    public static <K, V> Map<K, V> emptyMap() {
        return (Map<K, V>) EmptyMap.SELF;
    }

    public static <T> Iterator<T> emptyIterator() {
        return (Iterator<T>) EmptyIterator.SELF;
    }

    public static <T> ListIterator<T> emptyListIterator() {
        return (ListIterator<T>) EmptyListIterator.EMPTY;
    }

    public static <T> Enumeration<T> emptyEnumeration() {
        return (Enumeration<T>) EmptyEnumeration.SELF;
    }

    public static <T> List<T> singletonList(T value) {
        return new SingletonList<>(value);
    }

    public static <T> Set<T> singleton(T value) {
        return new SingletonSet<>(value);
    }

    public static <K, V> Map<K, V> singletonMap(K key, V value) {
        return new SingletonMap<>(key, value);
    }

    public static <T> List<T> unmodifiableList(List<? extends T> list) {
        List<T> held = (List<T>) list;
        return new ImmutableCollections.ListView<>(held);
    }

    public static <T> Set<T> unmodifiableSet(Set<? extends T> set) {
        Set<T> held = (Set<T>) set;
        return new ImmutableCollections.SetN<>(held, ImmutableCollections.HELD);
    }

    public static <T> Collection<T> unmodifiableCollection(Collection<? extends T> c) {
        Collection<T> held = (Collection<T>) c;
        return new UnmodifiableCollection<>(held);
    }

    // The collection unmodifiableCollection answers: a view that reads and changes nothing.
    static final class UnmodifiableCollection<E> extends ImmutableCollections.Unchanging<E> implements Serializable {

        UnmodifiableCollection(Collection<E> held) {
            super(held, ImmutableCollections.HELD);
        }
    }

    public static <K, V> Map<K, V> unmodifiableMap(Map<? extends K, ? extends V> map) {
        Map<K, V> held = (Map<K, V>) map;
        return new ImmutableCollections.MapN<>(held, ImmutableCollections.HELD);
    }

    public static <T> SequencedCollection<T> unmodifiableSequencedCollection(SequencedCollection<? extends T> c) {
        SequencedCollection<T> held = (SequencedCollection<T>) Objects.requireNonNull(c);
        return new ImmutableCollections.SequencedView<>(held);
    }

    public static <T> SequencedSet<T> unmodifiableSequencedSet(SequencedSet<? extends T> s) {
        SequencedSet<T> held = (SequencedSet<T>) Objects.requireNonNull(s);
        return new ImmutableCollections.SequencedSetView<>(held);
    }

    public static <K, V> SequencedMap<K, V> unmodifiableSequencedMap(SequencedMap<? extends K, ? extends V> m) {
        SequencedMap<K, V> held = (SequencedMap<K, V>) Objects.requireNonNull(m);
        return new ImmutableCollections.SequencedMapView<>(held);
    }

    public static <E> Set<E> newSetFromMap(Map<E, Boolean> map) {
        if (!map.isEmpty()) {
            throw new IllegalArgumentException("Map is non-empty");
        }
        return new SetFromMap<>(map);
    }

    public static <E> SequencedSet<E> newSequencedSetFromMap(SequencedMap<E, Boolean> map) {
        if (!map.isEmpty()) {
            throw new IllegalArgumentException("Map is non-empty");
        }
        return new SequencedSetFromMap<>(map);
    }

    // The set newSetFromMap answers: an element is a key the map holds TRUE for.
    static class SetFromMap<E> extends AbstractSet<E> implements Serializable {

        final Map<E, Boolean> map;

        SetFromMap(Map<E, Boolean> map) {
            this.map = map;
        }

        public int size() {
            return map.size();
        }

        public boolean isEmpty() {
            return map.isEmpty();
        }

        public boolean contains(Object o) {
            return map.containsKey(o);
        }

        public boolean add(E e) {
            return map.put(e, Boolean.TRUE) == null;
        }

        public boolean remove(Object o) {
            return map.remove(o) != null;
        }

        public void clear() {
            map.clear();
        }

        public Iterator<E> iterator() {
            return map.keySet().iterator();
        }

        public Spliterator<E> spliterator() {
            return map.keySet().spliterator();
        }

        public String toString() {
            return map.keySet().toString();
        }
    }

    // newSequencedSetFromMap: its ends are the map's, reversed it is over the map reversed.
    static final class SequencedSetFromMap<E> extends SetFromMap<E> implements SequencedSet<E> {

        private final SequencedMap<E, Boolean> sequenced;

        SequencedSetFromMap(SequencedMap<E, Boolean> sequenced) {
            super(sequenced);
            this.sequenced = sequenced;
        }

        private static <E> E key(Map.Entry<E, Boolean> entry) {
            if (entry == null) {
                throw new NoSuchElementException();
            }
            return entry.getKey();
        }

        public SequencedSet<E> reversed() {
            return new SequencedSetFromMap<>(sequenced.reversed());
        }

        public void addFirst(E e) {
            sequenced.putFirst(e, Boolean.TRUE);
        }

        public void addLast(E e) {
            sequenced.putLast(e, Boolean.TRUE);
        }

        public E getFirst() {
            return key(sequenced.firstEntry());
        }

        public E getLast() {
            return key(sequenced.lastEntry());
        }

        public E removeFirst() {
            return key(sequenced.pollFirstEntry());
        }

        public E removeLast() {
            return key(sequenced.pollLastEntry());
        }
    }

    public static <T> SortedSet<T> unmodifiableSortedSet(SortedSet<T> set) {
        return new ImmutableCollections.SortedView<>(Objects.requireNonNull(set));
    }

    public static <T> NavigableSet<T> unmodifiableNavigableSet(NavigableSet<T> set) {
        return new ImmutableCollections.NavigableView<>(Objects.requireNonNull(set));
    }

    public static <K, V> SortedMap<K, V> unmodifiableSortedMap(SortedMap<K, ? extends V> map) {
        SortedMap<K, V> held = (SortedMap<K, V>) Objects.requireNonNull(map);
        return new ImmutableCollections.SortedMapView<>(held);
    }

    public static <K, V> NavigableMap<K, V> unmodifiableNavigableMap(NavigableMap<K, ? extends V> map) {
        NavigableMap<K, V> held = (NavigableMap<K, V>) Objects.requireNonNull(map);
        return new ImmutableCollections.NavigableMapView<>(held);
    }

    // The empty sorted collections: views over an empty tree that nothing changes.
    public static <E> SortedSet<E> emptySortedSet() {
        return emptyNavigableSet();
    }

    public static <E> NavigableSet<E> emptyNavigableSet() {
        return new ImmutableCollections.NavigableView<>(new TreeSet<E>());
    }

    public static <K, V> SortedMap<K, V> emptySortedMap() {
        return emptyNavigableMap();
    }

    public static <K, V> NavigableMap<K, V> emptyNavigableMap() {
        return new ImmutableCollections.NavigableMapView<>(new TreeMap<K, V>());
    }

    public static <T> Collection<T> synchronizedCollection(Collection<T> c) {
        return new Synchronized.Each<>(c, null);
    }

    public static <T> List<T> synchronizedList(List<T> list) {
        return new Synchronized.Listed<>(list, null);
    }

    public static <T> Set<T> synchronizedSet(Set<T> set) {
        return new Synchronized.SetOf<>(set, null);
    }

    public static <K, V> Map<K, V> synchronizedMap(Map<K, V> map) {
        return new Synchronized.MapOf<>(map, null);
    }

    public static <T> SortedSet<T> synchronizedSortedSet(SortedSet<T> set) {
        return new Synchronized.SortedSetOf<>(set, null);
    }

    public static <T> NavigableSet<T> synchronizedNavigableSet(NavigableSet<T> set) {
        return new Synchronized.NavigableSetOf<>(set, null);
    }

    public static <K, V> SortedMap<K, V> synchronizedSortedMap(SortedMap<K, V> map) {
        return new Synchronized.SortedMapOf<>(map, null);
    }

    public static <K, V> NavigableMap<K, V> synchronizedNavigableMap(NavigableMap<K, V> map) {
        return new Synchronized.NavigableMapOf<>(map, null);
    }

    // The element at i moves to (i + distance) mod size: three reversals.
    public static void rotate(List<?> list, int distance) {
        int size = list.size();
        if (size == 0) {
            return;
        }
        int shift = distance % size;
        if (shift < 0) {
            shift += size;
        }
        if (shift == 0) {
            return;
        }
        reverse(list.subList(0, size - shift));
        reverse(list.subList(size - shift, size));
        reverse(list);
    }

    public static <T> boolean replaceAll(List<T> list, T oldVal, T newVal) {
        boolean replaced = false;
        for (int i = 0; i < list.size(); i++) {
            T held = list.get(i);
            if (oldVal == null ? held == null : oldVal.equals(held)) {
                list.set(i, newVal);
                replaced = true;
            }
        }
        return replaced;
    }

    private static boolean sublistAt(List<?> source, List<?> target, int at) {
        for (int i = 0; i < target.size(); i++) {
            Object wanted = target.get(i);
            Object held = source.get(at + i);
            if (!(wanted == null ? held == null : wanted.equals(held))) {
                return false;
            }
        }
        return true;
    }

    public static int indexOfSubList(List<?> source, List<?> target) {
        for (int at = 0; at <= source.size() - target.size(); at++) {
            if (sublistAt(source, target, at)) {
                return at;
            }
        }
        return -1;
    }

    public static int lastIndexOfSubList(List<?> source, List<?> target) {
        for (int at = source.size() - target.size(); at >= 0; at--) {
            if (sublistAt(source, target, at)) {
                return at;
            }
        }
        return -1;
    }

    // A deque as a queue whose head is the element added last.
    public static <T> Queue<T> asLifoQueue(Deque<T> deque) {
        if (deque == null) {
            throw new NullPointerException();
        }
        return new AsLIFOQueue<>(deque);
    }

    static final class AsLIFOQueue<E> extends AbstractQueue<E> implements Serializable {

        private final Deque<E> deque;

        AsLIFOQueue(Deque<E> deque) {
            this.deque = deque;
        }

        public boolean add(E e) {
            deque.addFirst(e);
            return true;
        }

        public boolean offer(E e) {
            return deque.offerFirst(e);
        }

        public E poll() {
            return deque.pollFirst();
        }

        public E remove() {
            return deque.removeFirst();
        }

        public E peek() {
            return deque.peekFirst();
        }

        public E element() {
            return deque.getFirst();
        }

        public void clear() {
            deque.clear();
        }

        public int size() {
            return deque.size();
        }

        public boolean isEmpty() {
            return deque.isEmpty();
        }

        public boolean contains(Object o) {
            return deque.contains(o);
        }

        public boolean remove(Object o) {
            return deque.remove(o);
        }

        public Iterator<E> iterator() {
            return deque.iterator();
        }

        public Object[] toArray() {
            return deque.toArray();
        }

        public <T> T[] toArray(T[] a) {
            return deque.toArray(a);
        }

        public String toString() {
            return deque.toString();
        }

        public boolean containsAll(Collection<?> c) {
            return deque.containsAll(c);
        }

        public boolean removeAll(Collection<?> c) {
            return deque.removeAll(c);
        }

        public boolean retainAll(Collection<?> c) {
            return deque.retainAll(c);
        }

        public void forEach(Consumer<? super E> action) {
            deque.forEach(action);
        }

        public boolean removeIf(Predicate<? super E> filter) {
            return deque.removeIf(filter);
        }
    }

    public static <T> Comparator<T> reverseOrder() {
        return (Comparator<T> & Serializable) (T a, T b) -> ((Comparable) b).compareTo(a);
    }

    public static <T> Comparator<T> reverseOrder(Comparator<T> order) {
        if (order == null) {
            return reverseOrder();
        }
        return (Comparator<T> & Serializable) (T a, T b) -> order.compare(b, a);
    }

    // the elements an enumeration answers, in its order
    public static <T> ArrayList<T> list(Enumeration<T> e) {
        ArrayList<T> listed = new ArrayList<>();
        while (e.hasMoreElements()) {
            listed.add(e.nextElement());
        }
        return listed;
    }

    // the elements of a collection, in its iterator's order
    public static <T> Enumeration<T> enumeration(Collection<T> c) {
        Iterator<T> elements = c.iterator();
        return new Enumeration<T>() {
            public boolean hasMoreElements() {
                return elements.hasNext();
            }

            public T nextElement() {
                return elements.next();
            }
        };
    }

    // The collections of no element, of one, and of n copies of one: their members are
    // those of the abstract collection each extends, so a change is refused where it
    // would change something and answered where it would not; what each refuses at once,
    // and with which words, is a JDK's answer. An empty one is one object.

    static class EmptyIterator<E> implements Iterator<E> {

        static final EmptyIterator<Object> SELF = new EmptyIterator<>();

        public boolean hasNext() {
            return false;
        }

        public E next() {
            throw new NoSuchElementException();
        }

        public void remove() {
            throw new IllegalStateException();
        }

        public void forEachRemaining(Consumer<? super E> action) {
            Objects.requireNonNull(action);
        }
    }

    static final class EmptyListIterator<E> extends EmptyIterator<E> implements ListIterator<E> {

        static final EmptyListIterator<Object> EMPTY = new EmptyListIterator<>();

        public boolean hasPrevious() {
            return false;
        }

        public E previous() {
            throw new NoSuchElementException();
        }

        public int nextIndex() {
            return 0;
        }

        public int previousIndex() {
            return -1;
        }

        public void set(E e) {
            throw new IllegalStateException();
        }

        public void add(E e) {
            throw new UnsupportedOperationException();
        }
    }

    static final class EmptyEnumeration<E> implements Enumeration<E> {

        static final EmptyEnumeration<Object> SELF = new EmptyEnumeration<>();

        public boolean hasMoreElements() {
            return false;
        }

        public E nextElement() {
            throw new NoSuchElementException();
        }

        public Iterator<E> asIterator() {
            return emptyIterator();
        }
    }

    // The iterator of one element, which removes nothing.
    static final class One<E> implements Iterator<E> {

        private final E element;

        private boolean given;

        One(E element) {
            this.element = element;
        }

        public boolean hasNext() {
            return !given;
        }

        public E next() {
            if (given) {
                throw new NoSuchElementException();
            }
            given = true;
            return element;
        }

        public void remove() {
            throw new UnsupportedOperationException();
        }

        public void forEachRemaining(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            if (!given) {
                given = true;
                action.accept(element);
            }
        }
    }

    private static boolean same(Object o, Object e) {
        return o == null ? e == null : o.equals(e);
    }

    // Each has only the members whose answers are not its abstract class's; what several
    // answer alike is one member of a class above them, one arm of a dispatcher.
    abstract static class Few<E> extends AbstractList<E> implements RandomAccess, Serializable {

        // a list of no element or of one is sorted; copies are sorted and set as a list's
        // are, which refuses the set
        public void sort(Comparator<? super E> c) {
            if (this instanceof CopiesList<?>) {
                Object[] sorted = toArray();
                Arrays.sortObjects(sorted, 0, sorted.length, c);
                for (int i = 0; i < sorted.length; i++) {
                    set(i, (E) sorted[i]);
                }
            }
        }

        public Spliterator<E> spliterator() {
            if (this instanceof SingletonList<?>) {
                return Splits.one(this);
            }
            return Splits.counted(this, size() == 0 ? Spliterator.SIZED | Spliterator.SUBSIZED
                    : Spliterator.ORDERED | Spliterator.SIZED | Spliterator.SUBSIZED);
        }
    }

    static final class EmptyList<E> extends Few<E> {

        static final EmptyList<Object> SELF = new EmptyList<>();

        public int size() {
            return 0;
        }

        public E get(int index) {
            throw new IndexOutOfBoundsException("Index: " + index);
        }

        public Iterator<E> iterator() {
            return emptyIterator();
        }
    }

    static final class SingletonList<E> extends Few<E> {

        private final E element;

        SingletonList(E element) {
            this.element = element;
        }

        public int size() {
            return 1;
        }

        public E get(int index) {
            if (index != 0) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: 1");
            }
            return element;
        }

        public Iterator<E> iterator() {
            return new One<>(element);
        }

        public boolean removeIf(Predicate<? super E> filter) {
            throw new UnsupportedOperationException();
        }

        public void replaceAll(UnaryOperator<E> operator) {
            throw new UnsupportedOperationException();
        }
    }

    static final class CopiesList<E> extends Few<E> {

        private final int n;

        private final E element;

        CopiesList(int n, E element) {
            this.n = n;
            this.element = element;
        }

        public int size() {
            return n;
        }

        public boolean contains(Object o) {
            return n != 0 && same(o, element);
        }

        public int indexOf(Object o) {
            return contains(o) ? 0 : -1;
        }

        public int lastIndexOf(Object o) {
            return contains(o) ? n - 1 : -1;
        }

        public E get(int index) {
            Objects.checkIndex(index, n);
            return element;
        }

        public List<E> subList(int from, int to) {
            if (from < 0) {
                throw new IndexOutOfBoundsException("fromIndex = " + from);
            }
            if (to > n) {
                throw new IndexOutOfBoundsException("toIndex = " + to);
            }
            if (from > to) {
                throw new IllegalArgumentException("fromIndex(" + from + ") > toIndex(" + to + ")");
            }
            return new CopiesList<>(to - from, element);
        }
    }

    abstract static class FewSet<E> extends AbstractSet<E> implements Serializable {

        public Spliterator<E> spliterator() {
            return size() == 0 ? Splits.counted(this, Spliterator.SIZED | Spliterator.SUBSIZED) : Splits.one(this);
        }
    }

    static final class EmptySet<E> extends FewSet<E> {

        static final EmptySet<Object> SELF = new EmptySet<>();

        public Iterator<E> iterator() {
            return emptyIterator();
        }

        public int size() {
            return 0;
        }
    }

    static final class SingletonSet<E> extends FewSet<E> {

        private final E element;

        SingletonSet(E element) {
            this.element = element;
        }

        public Iterator<E> iterator() {
            return new One<>(element);
        }

        public int size() {
            return 1;
        }

        public boolean removeIf(Predicate<? super E> filter) {
            throw new UnsupportedOperationException();
        }
    }

    // A map of no mapping or of one: a change that may change nothing is refused.
    abstract static class FewMap<K, V> extends AbstractMap<K, V> implements Serializable {

        public boolean remove(Object key, Object value) {
            throw new UnsupportedOperationException();
        }

        public boolean replace(K key, V oldValue, V newValue) {
            throw new UnsupportedOperationException();
        }

        public V replace(K key, V value) {
            throw new UnsupportedOperationException();
        }

        public V computeIfAbsent(K key, Function<? super K, ? extends V> function) {
            throw new UnsupportedOperationException();
        }

        public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> function) {
            throw new UnsupportedOperationException();
        }

        public V compute(K key, BiFunction<? super K, ? super V, ? extends V> function) {
            throw new UnsupportedOperationException();
        }

        public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> function) {
            throw new UnsupportedOperationException();
        }
    }

    // Its views are the empty set.
    static final class EmptyMap<K, V> extends FewMap<K, V> {

        static final EmptyMap<Object, Object> SELF = new EmptyMap<>();

        public Set<K> keySet() {
            return emptySet();
        }

        public Collection<V> values() {
            return emptySet();
        }

        public Set<Map.Entry<K, V>> entrySet() {
            return emptySet();
        }
    }

    // Its views are sets of one element, its entry one nothing changes.
    static final class SingletonMap<K, V> extends FewMap<K, V> {

        private final K key;

        private final V value;

        SingletonMap(K key, V value) {
            this.key = key;
            this.value = value;
        }

        public int size() {
            return 1;
        }

        public boolean containsKey(Object k) {
            return same(k, key);
        }

        public V get(Object k) {
            return same(k, key) ? value : null;
        }

        public Set<K> keySet() {
            return singleton(key);
        }

        public Collection<V> values() {
            return singleton(value);
        }

        public Set<Map.Entry<K, V>> entrySet() {
            return singleton(new AbstractMap.SimpleImmutableEntry<>(key, value));
        }

        public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
            throw new UnsupportedOperationException();
        }

        public V putIfAbsent(K key, V value) {
            throw new UnsupportedOperationException();
        }
    }
}
