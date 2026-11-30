// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.concurrent;

import java.util.AbstractQueue;
import java.util.Collection;
import java.util.Iterator;
import java.util.PriorityQueue;
import java.util.Spliterator;
import rontolisp.internal.Splits;

// A queue of no bound of elements that wait for their delays: a PriorityQueue in the
// elements' order read and written under the queue's own monitor. Its head is the
// element whose delay ends first, taken once that delay is over: poll, remove and drainTo
// ask getDelay of the head alone, once each, and drainTo stops at the first head not due
// or at its count; peek and element answer the head whether it is due or not; take waits
// on the monitor for the head's delay, or for an element where there is none, and an
// element put at the head ends the wait. A JDK's queue answered as its PriorityQueue
// under the same seeded operations and delays; the getDelay calls are its answers too.
// An iterator walks the elements there were when it was made (Snapshot).
public class DelayQueue<E extends Delayed> extends AbstractQueue<E> implements BlockingQueue<E> {

    private final PriorityQueue<E> held = new PriorityQueue<>();

    public DelayQueue() {
    }

    // each element added in turn
    public DelayQueue(Collection<? extends E> c) {
        addAll(c);
    }

    public boolean add(E e) {
        return offer(e);
    }

    public synchronized boolean offer(E e) {
        this.held.offer(e);
        if (this.held.peek() == e) {
            notifyAll();
        }
        return true;
    }

    public void put(E e) {
        offer(e);
    }

    public boolean offer(E e, long timeout, TimeUnit unit) {
        return offer(e);
    }

    /** The head where its delay is over, else null. */
    private E due() {
        E first = this.held.peek();
        return first == null || first.getDelay(TimeUnit.NANOSECONDS) > 0 ? null : this.held.poll();
    }

    public synchronized E poll() {
        return due();
    }

    public E take() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        synchronized (this) {
            while (true) {
                E first = this.held.peek();
                if (first == null) {
                    wait();
                    continue;
                }
                long delay = first.getDelay(TimeUnit.NANOSECONDS);
                if (delay <= 0) {
                    return this.held.poll();
                }
                wait(Timing.millis(delay));
            }
        }
    }

    public E poll(long timeout, TimeUnit unit) throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        long deadline = Timing.deadline(timeout, unit);
        synchronized (this) {
            while (true) {
                E first = this.held.peek();
                if (first == null) {
                    if (!Timing.await(this, deadline)) {
                        return null;
                    }
                    continue;
                }
                long delay = first.getDelay(TimeUnit.NANOSECONDS);
                if (delay <= 0) {
                    return this.held.poll();
                }
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return null;
                }
                wait(Timing.millis(Math.min(delay, left)));
            }
        }
    }

    public synchronized E peek() {
        return this.held.peek();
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

    public synchronized void clear() {
        this.held.clear();
    }

    public int drainTo(Collection<? super E> c) {
        return drainTo(c, Integer.MAX_VALUE);
    }

    public int drainTo(Collection<? super E> c, int maxElements) {
        if (c == null) {
            throw new NullPointerException();
        }
        if (c == this) {
            throw new IllegalArgumentException();
        }
        if (maxElements <= 0) {
            return 0;
        }
        synchronized (this) {
            int drained = 0;
            E taken;
            while (drained < maxElements && (taken = due()) != null) {
                c.add(taken);
                drained++;
            }
            return drained;
        }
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
        return Splits.counted(this, Spliterator.SIZED | Spliterator.SUBSIZED);
    }
}
