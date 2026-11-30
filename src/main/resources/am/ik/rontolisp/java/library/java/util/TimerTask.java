// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

// What a Timer runs. The task's state is read and written under the task's monitor.
public abstract class TimerTask implements Runnable {

    static final int NEW = 0;

    static final int SCHEDULED = 1;

    static final int EXECUTED = 2;

    static final int CANCELLED = 3;

    int state;

    /** When the task runs next, as System.nanoTime() counts and as the clock tells. */
    long time;

    long clock;

    /** Above 0 the time from one run's time to the next's, below 0 from one's start; 0 for one run. */
    long period;

    /** The time on the clock the run last started was meant for. */
    private long ran;

    protected TimerTask() {
    }

    public abstract void run();

    /** Whether a run that was to come will not. */
    public synchronized boolean cancel() {
        boolean pending = this.state == SCHEDULED;
        this.state = CANCELLED;
        return pending;
    }

    public synchronized long scheduledExecutionTime() {
        return this.ran;
    }

    /**
     * A run starts: whether the task is to run, and its next time when it repeats. A run of
     * a fixed delay is for the time it starts at -- the time it was due and the whole
     * milliseconds it is late --, the next a period after it; any other is for the time it
     * was due (a JDK's answers, for runs that start late and runs that do not).
     */
    synchronized boolean starts() {
        if (this.state == CANCELLED) {
            return false;
        }
        this.ran = this.clock;
        if (this.period == 0) {
            this.state = EXECUTED;
        }
        else if (this.period > 0) {
            this.time = later(this.time, this.period);
            this.clock += this.period / 1000000L;
        }
        else {
            long now = System.nanoTime();
            this.ran = this.clock + Math.max(0, (now - this.time) / 1000000L);
            this.time = later(now, -this.period);
            this.clock = this.ran - this.period / 1000000L;
        }
        return true;
    }

    // Times far ahead -- a delay or a period near the largest long -- are a long way
    // ahead, held below where adding to them would wrap: the table compares two times by
    // their difference. Nothing of the program runs that long.

    /** The longest wait the table is given, in nanoseconds: some 73 years. */
    private static final long FAR = Long.MAX_VALUE / 4;

    /** Milliseconds as nanoseconds, held between -FAR and FAR. */
    static long nanos(long millis) {
        return millis >= FAR / 1000000L ? FAR : millis <= -FAR / 1000000L ? -FAR : millis * 1000000L;
    }

    /** A time so many nanoseconds after another, held to FAR after the clock's reading. */
    static long later(long time, long nanos) {
        long now = System.nanoTime();
        return time - now >= FAR - nanos ? now + FAR : time + nanos;
    }
}
