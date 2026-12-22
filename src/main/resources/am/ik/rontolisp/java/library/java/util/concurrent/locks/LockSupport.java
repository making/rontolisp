// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// A thread's permit is an object of its own, kept by the thread weakly: park waits on it
// as on any monitor, so a parked thread waits where a thread in Object.wait does on
// every target. As the API has it, a permit given ahead is taken by the next park, there
// is one at most, an interrupt ends a park and stays set, and a park may return early.
package java.util.concurrent.locks;

import java.util.WeakHashMap;

public final class LockSupport {

    /** A thread's permit, and what it is parked for. */
    private static final class Permit {

        boolean available;

        Object blocker;
    }

    private static final WeakHashMap<Thread, Permit> PERMITS = new WeakHashMap<>();

    private LockSupport() {
    }

    private static Permit permit(Thread thread) {
        synchronized (PERMITS) {
            Permit permit = PERMITS.get(thread);
            if (permit == null) {
                permit = new Permit();
                PERMITS.put(thread, permit);
            }
            return permit;
        }
    }

    /** Waits for the permit, an interrupt or the time; a limit below 0 is none. */
    private static void parked(Object blocker, long nanos) {
        Thread current = Thread.currentThread();
        Permit permit = permit(current);
        synchronized (permit) {
            if (!permit.available && !current.isInterrupted()) {
                permit.blocker = blocker;
                try {
                    if (nanos < 0) {
                        permit.wait();
                    }
                    else {
                        // in whole milliseconds, a part of one counted as one
                        permit.wait(nanos / 1000000 + (nanos % 1000000 == 0 ? 0 : 1));
                    }
                }
                catch (InterruptedException interrupted) {
                    // a park ends at an interrupt and leaves it set
                    current.interrupt();
                }
                permit.blocker = null;
            }
            permit.available = false;
        }
    }

    public static void unpark(Thread thread) {
        if (thread != null) {
            Permit permit = permit(thread);
            synchronized (permit) {
                permit.available = true;
                permit.notifyAll();
            }
        }
    }

    public static void park() {
        parked(null, -1);
    }

    public static void park(Object blocker) {
        parked(blocker, -1);
    }

    public static void parkNanos(long nanos) {
        if (nanos > 0) {
            parked(null, nanos);
        }
    }

    public static void parkNanos(Object blocker, long nanos) {
        if (nanos > 0) {
            parked(blocker, nanos);
        }
    }

    public static void parkUntil(long deadline) {
        parkUntil(null, deadline);
    }

    public static void parkUntil(Object blocker, long deadline) {
        long millis = deadline - System.currentTimeMillis();
        if (millis > 0) {
            parked(blocker, millis * 1000000);
            return;
        }
        // a deadline that has passed waits for nothing; a permit there is taken
        Permit permit = permit(Thread.currentThread());
        synchronized (permit) {
            permit.available = false;
        }
    }

    public static Object getBlocker(Thread t) {
        if (t == null) {
            throw new NullPointerException();
        }
        Permit permit = permit(t);
        synchronized (permit) {
            return permit.blocker;
        }
    }

    public static void setCurrentBlocker(Object blocker) {
        Permit permit = permit(Thread.currentThread());
        synchronized (permit) {
            permit.blocker = blocker;
        }
    }
}
