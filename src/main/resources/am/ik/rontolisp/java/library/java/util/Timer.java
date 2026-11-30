// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// One thread running tasks at their times, out of the table a scheduled pool also uses
// (rontolisp.internal.Timetable), which counts them as System.nanoTime() does: a time on
// the clock is the delay to it from the clock's reading. A task that throws ends the
// thread, and the timer with it.
package java.util;

import rontolisp.internal.Timetable;

public class Timer {

    /** How many timers were made with no name: the number the next one's thread carries. */
    private static int unnamed;

    private final Timetable table;

    private boolean cancelled;

    public Timer() {
        this("Timer-" + number(), false);
    }

    public Timer(boolean isDaemon) {
        this("Timer-" + number(), isDaemon);
    }

    public Timer(String name) {
        this(name, false);
    }

    public Timer(String name, boolean isDaemon) {
        if (name == null) {
            throw new NullPointerException();
        }
        this.table = new Timetable(1, (Runnable body) -> {
            Thread thread = new Thread(body, name);
            thread.setDaemon(isDaemon);
            return thread;
        });
        this.table.open();
    }

    private static synchronized int number() {
        return unnamed++;
    }

    /** One task's place in the table: the same for every run of a task that repeats. */
    private static final class Firing implements Runnable {

        private final Timetable table;

        final TimerTask task;

        Firing(Timetable table, TimerTask task) {
            this.table = table;
            this.task = task;
        }

        public void run() {
            if (this.task.starts()) {
                if (this.task.period != 0) {
                    this.table.add(this, this.task.time);
                }
                this.task.run();
            }
        }
    }

    public void schedule(TimerTask task, long delay) {
        if (delay < 0) {
            throw new IllegalArgumentException("Negative delay.");
        }
        after(task, delay, 0);
    }

    public void schedule(TimerTask task, long delay, long period) {
        if (delay < 0) {
            throw new IllegalArgumentException("Negative delay.");
        }
        if (period <= 0) {
            throw new IllegalArgumentException("Non-positive period.");
        }
        after(task, delay, -period);
    }

    public void scheduleAtFixedRate(TimerTask task, long delay, long period) {
        if (delay < 0) {
            throw new IllegalArgumentException("Negative delay.");
        }
        if (period <= 0) {
            throw new IllegalArgumentException("Non-positive period.");
        }
        after(task, delay, period);
    }

    // A time on the clock: one past is run at once, and a fixed rate from it runs the
    // times it missed at once too. The period is refused first, then the time, then
    // what the timer and the task say (a JDK's order).

    public void schedule(TimerTask task, Date time) {
        at(task, time.getTime(), 0);
    }

    public void schedule(TimerTask task, Date firstTime, long period) {
        if (period <= 0) {
            throw new IllegalArgumentException("Non-positive period.");
        }
        at(task, firstTime.getTime(), -period);
    }

    public void scheduleAtFixedRate(TimerTask task, Date firstTime, long period) {
        if (period <= 0) {
            throw new IllegalArgumentException("Non-positive period.");
        }
        at(task, firstTime.getTime(), period);
    }

    /** A delay from now: the time on the clock it ends at, which may run past a long. */
    private void after(TimerTask task, long delay, long period) {
        long now = System.currentTimeMillis();
        at(task, now + delay, period, now);
    }

    private void at(TimerTask task, long time, long period) {
        at(task, time, period, System.currentTimeMillis());
    }

    private void at(TimerTask task, long time, long period, long now) {
        if (time < 0) {
            throw new IllegalArgumentException("Illegal execution time.");
        }
        synchronized (this) {
            if (this.cancelled || this.table.isDead()) {
                throw new IllegalStateException("Timer already cancelled.");
            }
        }
        synchronized (task) {
            if (task.state != TimerTask.NEW) {
                throw new IllegalStateException("Task already scheduled or cancelled");
            }
            task.state = TimerTask.SCHEDULED;
            task.time = System.nanoTime() + TimerTask.nanos(time - now);
            task.clock = time;
            task.period = TimerTask.nanos(period);
        }
        if (!this.table.add(new Firing(this.table, task), task.time)) {
            throw new IllegalStateException("Timer already cancelled.");
        }
    }

    /** No task runs any more; the one running goes on to its end. */
    public void cancel() {
        synchronized (this) {
            this.cancelled = true;
        }
        this.table.drop(false);
    }

    /** Takes the cancelled tasks out of the table: how many. */
    public int purge() {
        int removed = 0;
        for (Runnable waiting : this.table.tasks()) {
            TimerTask task = ((Firing) waiting).task;
            boolean cancelled;
            synchronized (task) {
                cancelled = task.state == TimerTask.CANCELLED;
            }
            if (cancelled && this.table.remove(waiting)) {
                removed++;
            }
        }
        return removed;
    }
}
