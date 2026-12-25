// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

import java.io.Serializable;
import java.util.function.Predicate;
import rontolisp.internal.Splits;

// A ring in an array that doubles as soon as an element fills it: no element is null.
public class ArrayDeque<E> extends AbstractCollection<E> implements Deque<E>, Cloneable, Serializable {

    private Object[] ring;

    private int head;

    private int count;

    public ArrayDeque() {
        ring = new Object[17];
    }

    public ArrayDeque(int capacity) {
        ring = new Object[capacity < 1 ? 1 : capacity + 1];
    }

    public ArrayDeque(Collection<? extends E> c) {
        ring = new Object[c.size() < 16 ? 17 : c.size() + 1];
        for (E e : c) {
            addLast(e);
        }
    }

    // the same elements in a ring of its own
    @SuppressWarnings("unchecked")
    public ArrayDeque<E> clone() {
        ArrayDeque<E> copy = (ArrayDeque<E>) rontolisp.internal.Support.copy(this);
        copy.ring = ring.clone();
        return copy;
    }

    // a larger ring has the elements from the head at its end, and the others where they were
    private void room() {
        if (count == ring.length) {
            Object[] larger = new Object[count << 1];
            System.arraycopy(ring, 0, larger, 0, head);
            System.arraycopy(ring, head, larger, head + count, count - head);
            ring = larger;
            head += count;
        }
    }

    private int slot(int offset) {
        int index = head + offset;
        return index >= ring.length ? index - ring.length : index;
    }

    public int size() {
        return count;
    }

    public boolean isEmpty() {
        return count == 0;
    }

    public void addFirst(E e) {
        if (e == null) {
            throw new NullPointerException();
        }
        head = head == 0 ? ring.length - 1 : head - 1;
        ring[head] = e;
        count++;
        room();
    }

    public void addLast(E e) {
        if (e == null) {
            throw new NullPointerException();
        }
        ring[slot(count)] = e;
        count++;
        room();
    }

    public boolean offerFirst(E e) {
        addFirst(e);
        return true;
    }

    public boolean offerLast(E e) {
        addLast(e);
        return true;
    }

    public E pollFirst() {
        if (count == 0) {
            return null;
        }
        E first = (E) ring[head];
        ring[head] = null;
        head = slot(1);
        count--;
        return first;
    }

    public E pollLast() {
        if (count == 0) {
            return null;
        }
        int index = slot(count - 1);
        E last = (E) ring[index];
        ring[index] = null;
        count--;
        return last;
    }

    public E removeFirst() {
        if (count == 0) {
            throw new NoSuchElementException();
        }
        return pollFirst();
    }

    public E removeLast() {
        if (count == 0) {
            throw new NoSuchElementException();
        }
        return pollLast();
    }

    public E peekFirst() {
        return count == 0 ? null : (E) ring[head];
    }

    public E peekLast() {
        return count == 0 ? null : (E) ring[slot(count - 1)];
    }

    public E getFirst() {
        if (count == 0) {
            throw new NoSuchElementException();
        }
        return (E) ring[head];
    }

    public E getLast() {
        if (count == 0) {
            throw new NoSuchElementException();
        }
        return (E) ring[slot(count - 1)];
    }

    public boolean add(E e) {
        addLast(e);
        return true;
    }

    public boolean offer(E e) {
        addLast(e);
        return true;
    }

    public E remove() {
        return removeFirst();
    }

    public E poll() {
        return pollFirst();
    }

    public E element() {
        return getFirst();
    }

    public E peek() {
        return peekFirst();
    }

    public void push(E e) {
        addFirst(e);
    }

    public E pop() {
        return removeFirst();
    }

    public void clear() {
        for (int i = 0; i < count; i++) {
            ring[slot(i)] = null;
        }
        head = 0;
        count = 0;
    }

    public boolean contains(Object o) {
        if (o != null) {
            for (int i = 0; i < count; i++) {
                if (o.equals(ring[slot(i)])) {
                    return true;
                }
            }
        }
        return false;
    }

    // Takes out the element at an offset from the head, the fewer elements beside it moved
    // over its place: those before it (the answer) or those behind.
    private boolean removeAt(int offset) {
        if (offset < count - 1 - offset) {
            for (int i = offset; i > 0; i--) {
                ring[slot(i)] = ring[slot(i - 1)];
            }
            pollFirst();
            return true;
        }
        for (int i = offset; i < count - 1; i++) {
            ring[slot(i)] = ring[slot(i + 1)];
        }
        pollLast();
        return false;
    }

    // every element is asked about before one goes: a predicate that throws takes out none
    public boolean removeIf(Predicate<? super E> filter) {
        Objects.requireNonNull(filter);
        Object[] kept = new Object[ring.length];
        int left = 0;
        for (int i = 0; i < count; i++) {
            E e = (E) ring[slot(i)];
            if (!filter.test(e)) {
                kept[left++] = e;
            }
        }
        if (left == count) {
            return false;
        }
        ring = kept;
        head = 0;
        count = left;
        return true;
    }

    public boolean removeAll(Collection<?> c) {
        Objects.requireNonNull(c);
        return removeIf(e -> c.contains(e));
    }

    public boolean retainAll(Collection<?> c) {
        Objects.requireNonNull(c);
        return removeIf(e -> !c.contains(e));
    }

    public boolean remove(Object o) {
        if (o != null) {
            for (int i = 0; i < count; i++) {
                if (o.equals(ring[slot(i)])) {
                    removeAt(i);
                    return true;
                }
            }
        }
        return false;
    }

    public boolean removeFirstOccurrence(Object o) {
        return remove(o);
    }

    public boolean removeLastOccurrence(Object o) {
        if (o != null) {
            for (int i = count - 1; i >= 0; i--) {
                if (o.equals(ring[slot(i)])) {
                    removeAt(i);
                    return true;
                }
            }
        }
        return false;
    }

    public Iterator<E> iterator() {
        return new Each<>(this, false);
    }

    public Spliterator<E> spliterator() {
        return Splits.counted(this,
                Spliterator.ORDERED | Spliterator.SIZED | Spliterator.NONNULL | Spliterator.SUBSIZED);
    }

    public Iterator<E> descendingIterator() {
        return new Each<>(this, true);
    }

    // As many elements as there were when it was made, from the slots they were in: one
    // added later is not walked, and a slot that no longer holds its element is refused.
    static final class Each<E> implements Iterator<E> {

        private final ArrayDeque<E> deque;

        private final Object[] ring;

        private final boolean backward;

        private int left;

        private int ahead;

        private int last = -1;

        Each(ArrayDeque<E> deque, boolean backward) {
            this.deque = deque;
            this.ring = deque.ring;
            this.backward = backward;
            this.left = deque.count;
            this.ahead = backward ? deque.slot(left - 1) : deque.head;
        }

        public boolean hasNext() {
            return left > 0;
        }

        public E next() {
            if (left <= 0) {
                throw new NoSuchElementException();
            }
            E e = (E) ring[ahead];
            if (e == null || deque.ring[ahead] != e) {
                throw new ConcurrentModificationException();
            }
            last = ahead;
            if (backward) {
                ahead = ahead == 0 ? ring.length - 1 : ahead - 1;
            }
            else {
                ahead = ahead + 1 == ring.length ? 0 : ahead + 1;
            }
            left--;
            return e;
        }

        public void remove() {
            if (last < 0) {
                throw new IllegalStateException();
            }
            int offset = last - deque.head;
            if (deque.removeAt(offset < 0 ? offset + ring.length : offset) == backward) {
                ahead = last;
            }
            last = -1;
        }
    }
}
