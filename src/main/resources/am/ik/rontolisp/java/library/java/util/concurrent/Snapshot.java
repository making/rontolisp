// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.concurrent;

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.PriorityQueue;

// The iterator of a queue held in a PriorityQueue under the queue's monitor
// (PriorityBlockingQueue, DelayQueue): the elements there were when it was made, in the
// heap's order, read from a copy. remove takes the element given last itself out of the
// queue, the first place holding it, where it is still there (a JDK's answers).
final class Snapshot<E> implements Iterator<E> {

    private final Object queue;

    private final PriorityQueue<E> held;

    private final Object[] elements;

    private int next;

    // the element given last; the iterator itself where there is none to remove
    private Object last = this;

    Snapshot(Object queue, PriorityQueue<E> held, Object[] elements) {
        this.queue = queue;
        this.held = held;
        this.elements = elements;
    }

    public boolean hasNext() {
        return next < elements.length;
    }

    public E next() {
        if (next >= elements.length) {
            throw new NoSuchElementException();
        }
        E e = (E) elements[next++];
        last = e;
        return e;
    }

    public void remove() {
        Object e = last;
        if (e == this) {
            throw new IllegalStateException();
        }
        last = this;
        synchronized (queue) {
            // the heap's walk gives its places in order: the first holding the element
            for (Iterator<E> walk = held.iterator(); walk.hasNext();) {
                if (walk.next() == e) {
                    walk.remove();
                    return;
                }
            }
        }
    }
}
