import java.util.*;
import java.util.concurrent.*;

// What scheduledExecutionTime() answers for a run that starts late, the timer's thread
// kept busy by a task ahead of it: a fixed delay and a fixed rate given a delay or a
// date, a single run given a delay or a date; the first run and a later one.
public class TimerLate {
    static void late(Timer timer, String kind) throws Exception {
        CountDownLatch busy = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        timer.schedule(new TimerTask() {
            public void run() {
                started.countDown();
                try { busy.await(); } catch (InterruptedException e) { }
            }
        }, 0);
        started.await();
        CountDownLatch done = new CountDownLatch(2);
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        long before = System.currentTimeMillis();
        long[] firstStart = new long[1];
        TimerTask task = new TimerTask() {
            public void run() {
                long now = System.currentTimeMillis();
                long s = scheduledExecutionTime();
                if (firstStart[0] == 0) {
                    firstStart[0] = now;
                    seen.add("first s-before " + bucket(s - before) + " start-s " + bucket(now - s));
                } else {
                    seen.add("second s-firstStart " + bucket(s - firstStart[0]) + " start-s " + bucket(now - s));
                }
                done.countDown();
                if (done.getCount() == 0 || kind.startsWith("once")) {
                    cancel();
                    if (kind.startsWith("once")) {
                        done.countDown();
                    }
                }
            }
        };
        switch (kind) {
            case "delay" -> timer.schedule(task, 0, 100);
            case "rate" -> timer.scheduleAtFixedRate(task, 0, 100);
            case "delay-date" -> timer.schedule(task, new Date(before), 100);
            case "rate-date" -> timer.scheduleAtFixedRate(task, new Date(before), 100);
            case "once" -> timer.schedule(task, 0);
            case "once-date" -> timer.schedule(task, new Date(before));
        }
        Thread.sleep(400);
        busy.countDown();
        done.await();
        System.out.println(kind + " " + seen);
    }

    // to 50 ms below 1000
    static long bucket(long d) {
        return d < 0 ? -1 : d / 50 * 50;
    }

    public static void main(String[] args) throws Exception {
        Timer timer = new Timer();
        for (String kind : new String[] {"delay", "rate", "delay-date", "rate-date", "once", "once-date"}) {
            late(timer, kind);
        }
        timer.cancel();
    }
}
