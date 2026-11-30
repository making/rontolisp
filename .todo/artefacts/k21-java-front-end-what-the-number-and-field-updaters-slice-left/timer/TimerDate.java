import java.util.*;
import java.util.concurrent.*;

// A Timer's schedules of a Date: a time past runs at once, scheduledExecutionTime() is
// the date's time, a fixed rate from a time past runs the times missed at once, a fixed
// delay does not; the refusals and their order.
public class TimerDate {
    static String tried(Runnable r) {
        try { r.run(); return "ok"; } catch (RuntimeException e) { return e.getClass().getName() + ": " + e.getMessage(); }
    }

    public static void main(String[] args) throws Exception {
        Timer timer = new Timer();
        CountDownLatch once = new CountDownLatch(1);
        long[] scheduled = new long[1];
        Date past = new Date(System.currentTimeMillis() - 10_000);
        timer.schedule(new TimerTask() {
            public void run() {
                scheduled[0] = scheduledExecutionTime();
                once.countDown();
            }
        }, past);
        once.await();
        System.out.println("past " + (scheduled[0] == past.getTime()));
        Date soon = new Date(System.currentTimeMillis() + 50);
        CountDownLatch later = new CountDownLatch(1);
        long[] when = new long[2];
        timer.schedule(new TimerTask() {
            public void run() {
                when[0] = scheduledExecutionTime();
                when[1] = System.currentTimeMillis();
                later.countDown();
            }
        }, soon);
        later.await();
        System.out.println("soon " + (when[0] == soon.getTime()) + " " + (when[1] >= soon.getTime()));
        // a fixed rate from 1 s ago with a period of 100 ms: the ten runs missed come at once
        long start = System.currentTimeMillis();
        Date second = new Date(start - 1000);
        CountDownLatch rate = new CountDownLatch(11);
        List<Long> times = Collections.synchronizedList(new ArrayList<>());
        TimerTask fixed = new TimerTask() {
            public void run() {
                times.add(scheduledExecutionTime() - second.getTime());
                rate.countDown();
            }
        };
        timer.scheduleAtFixedRate(fixed, second, 100);
        rate.await();
        fixed.cancel();
        long took = System.currentTimeMillis() - start;
        System.out.println("rate " + times.subList(0, 11) + " " + (took < 900));
        // a fixed delay from 1 s ago: one run at once, the next a period after it
        CountDownLatch delay = new CountDownLatch(2);
        List<Long> delayed = Collections.synchronizedList(new ArrayList<>());
        long[] firstRun = new long[1];
        TimerTask fixedDelay = new TimerTask() {
            public void run() {
                if (firstRun[0] == 0) {
                    firstRun[0] = scheduledExecutionTime();
                }
                delayed.add(scheduledExecutionTime() - firstRun[0]);
                delay.countDown();
            }
        };
        Date old = new Date(System.currentTimeMillis() - 1000);
        timer.schedule(fixedDelay, old, 100);
        delay.await();
        fixedDelay.cancel();
        System.out.println("delay first " + (firstRun[0] == old.getTime()) + " " + (delayed.get(1) >= 1000));
        TimerTask t = new TimerTask() { public void run() { } };
        System.out.println(tried(() -> timer.schedule(t, new Date(-1))));
        System.out.println(tried(() -> timer.schedule(t, new Date(-1), 0)));
        System.out.println(tried(() -> timer.schedule(t, new Date(5), 0)));
        System.out.println(tried(() -> timer.schedule(t, new Date(5), -1)));
        System.out.println(tried(() -> timer.scheduleAtFixedRate(t, new Date(-1), 0)));
        System.out.println(tried(() -> timer.scheduleAtFixedRate(t, new Date(5), 0)));
        System.out.println(tried(() -> timer.schedule(t, (Date) null)));
        System.out.println(tried(() -> timer.schedule(t, (Date) null, 0)));
        System.out.println(tried(() -> timer.schedule(t, (Date) null, 5)));
        System.out.println(tried(() -> timer.scheduleAtFixedRate(t, (Date) null, 5)));
        System.out.println(tried(() -> timer.schedule(null, new Date(5))));
        System.out.println(tried(() -> timer.schedule(null, new Date(-5))));
        System.out.println(tried(() -> timer.schedule(null, (Date) null)));
        System.out.println(tried(() -> timer.schedule(null, 5)));
        System.out.println(tried(() -> timer.schedule(null, -5)));
        System.out.println(tried(() -> timer.schedule(null, 5, 5)));
        System.out.println(tried(() -> timer.schedule(t, new Date(Long.MAX_VALUE))));
        System.out.println(tried(() -> timer.schedule(t, new Date(5))));
        System.out.println(tried(() -> timer.schedule(t, new Date(5))));
        System.out.println(tried(() -> timer.schedule(t, new Date(-5))));
        timer.cancel();
        TimerTask u = new TimerTask() { public void run() { } };
        System.out.println(tried(() -> timer.schedule(u, new Date(5))));
        System.out.println(tried(() -> timer.schedule(u, new Date(-5))));
        System.out.println(tried(() -> timer.schedule(u, (Date) null)));
        System.out.println(tried(() -> timer.schedule(u, -5)));
    }
}
