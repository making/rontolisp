// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.concurrent;

import java.io.Serializable;
import java.util.AbstractQueue;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.SortedSet;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Predicate;
import rontolisp.internal.Splits;

// A queue of no bound in the order of its elements or of a comparator: a PriorityQueue
// read and written under the queue's own monitor, on which a thread taking from an empty
// queue waits. What it shows -- its text, its array, which element a removal takes and
// where the others go, the order drainTo gives -- is the PriorityQueue's: a JDK's queue
// answered as its PriorityQueue under the same seeded operations. An iterator walks the
// elements there were when it was made (Snapshot).
public class PriorityBlockingQueue<E> extends AbstractQueue<E> implements BlockingQueue<E>, Serializable {

    private final PriorityQueue<E> held;

    public PriorityBlockingQueue() {
        this.held = new PriorityQueue<>();
    }

    public PriorityBlockingQueue(int initialCapacity) {
        this.held = new PriorityQueue<>(initialCapacity);
    }

    public PriorityBlockingQueue(int initialCapacity, Comparator<? super E> comparator) {
        this.held = new PriorityQueue<>(initialCapacity, comparator);
    }

    // of a sorted set or of another such queue its order and its elements as they are, of
    // any other collection -- a PriorityQueue too -- its elements made a heap in their own
    // order (a JDK's answers)
    public PriorityBlockingQueue(Collection<? extends E> c) {
        if (c instanceof SortedSet<?>) {
            this.held = new PriorityQueue<>((SortedSet<? extends E>) c);
        }
        else if (c instanceof PriorityBlockingQueue<?>) {
            PriorityBlockingQueue<? extends E> other = (PriorityBlockingQueue<? extends E>) c;
            synchronized (other) {
                this.held = new PriorityQueue<>(other.held);
            }
        }
        else {
            this.held = new PriorityQueue<>((Collection<? extends E>) Arrays.asList(c.toArray()));
        }
    }

    public boolean add(E e) {
        return offer(e);
    }

    public synchronized boolean offer(E e) {
        this.held.offer(e);
        notifyAll();
        return true;
    }

    public void put(E e) {
        offer(e);
    }

    public boolean offer(E e, long timeout, TimeUnit unit) {
        return offer(e);
    }

    public synchronized E poll() {
        return this.held.poll();
    }

    public E take() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        synchronized (this) {
            while (this.held.isEmpty()) {
                wait();
            }
            return this.held.poll();
        }
    }

    public E poll(long timeout, TimeUnit unit) throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        long deadline = Timing.deadline(timeout, unit);
        synchronized (this) {
            while (this.held.isEmpty()) {
                if (!Timing.await(this, deadline)) {
                    return null;
                }
            }
            return this.held.poll();
        }
    }

    public synchronized E peek() {
        return this.held.peek();
    }

    public synchronized Comparator<? super E> comparator() {
        return this.held.comparator();
    }

    public synchronized int size() {
        return this.held.size();
    }

    public int remainingCapacity() {
        return Integer.MAX_VALUE;
    }

    public synchronized boolean remove(Object o) {
        return this.held.remove(o);
    }

    public synchronized boolean contains(Object o) {
        return this.held.contains(o);
    }

    public synchronized boolean removeIf(Predicate<? super E> filter) {
        return this.held.removeIf(filter);
    }

    public synchronized boolean removeAll(Collection<?> c) {
        return this.held.removeAll(c);
    }

    public synchronized boolean retainAll(Collection<?> c) {
        return this.held.retainAll(c);
    }

    // the elements there are, each given to the action with the monitor given up
    public void forEach(Consumer<? super E> action) {
        Objects.requireNonNull(action);
        for (Object e : toArray()) {
            action.accept((E) e);
        }
    }

    public synchronized void clear() {
        this.held.clear();
    }

    public int drainTo(Collection<? super E> c) {
        return drainTo(c, Integer.MAX_VALUE);
    }

    public synchronized int drainTo(Collection<? super E> c, int maxElements) {
        if (c == null) {
            throw new NullPointerException();
        }
        if (c == this) {
            throw new IllegalArgumentException();
        }
        int drained = 0;
        while (drained < maxElements && !this.held.isEmpty()) {
            c.add(this.held.poll());
            drained++;
        }
        return drained;
    }

    public synchronized Object[] toArray() {
        return this.held.toArray();
    }

    public synchronized <T> T[] toArray(T[] a) {
        return this.held.toArray(a);
    }

    public synchronized String toString() {
        return this.held.toString();
    }

    public synchronized Iterator<E> iterator() {
        return new Snapshot<>(this, this.held, this.held.toArray());
    }

    public Spliterator<E> spliterator() {
        return Splits.counted(this, Spliterator.NONNULL | Spliterator.SIZED | Spliterator.SUBSIZED);
    }
}
