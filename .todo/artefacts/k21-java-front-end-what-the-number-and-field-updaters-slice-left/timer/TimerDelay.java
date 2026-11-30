import java.util.*;
import java.util.concurrent.*;

// A fixed delay from a date: what scheduledExecutionTime() answers for each run, from a
// date past and from one to come, against the date and the clock; a fixed rate's from a
// date to come; a null task on a cancelled timer.
public class TimerDelay {
    static String tried(Runnable r) {
        try { r.run(); return "ok"; } catch (RuntimeException e) { return e.getClass().getName() + ": " + e.getMessage(); }
    }

    static void delays(Timer timer, long offset, boolean rate) throws InterruptedException {
        CountDownLatch runs = new CountDownLatch(3);
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        long[] previousStart = new long[1];
        Date first = new Date(System.currentTimeMillis() + offset);
        long made = System.currentTimeMillis();
        TimerTask task = new TimerTask() {
            public void run() {
                long now = System.currentTimeMillis();
                long s = scheduledExecutionTime();
                // the time it was meant for against the date, the clock when scheduled, the previous run's start
                String line = "date" + sign(s - first.getTime()) + " made" + sign(s - made)
                    + (previousStart[0] == 0 ? "" : " sincePrevious " + bucket(s - previousStart[0]))
                    + " late " + bucket(now - s);
                previousStart[0] = now;
                seen.add(line);
                runs.countDown();
                if (runs.getCount() == 0) {
                    cancel();
                }
            }
        };
        if (rate) {
            timer.scheduleAtFixedRate(task, first, 100);
        }
        else {
            timer.schedule(task, first, 100);
        }
        runs.await();
        System.out.println((rate ? "rate " : "delay ") + offset + " " + seen.subList(0, 3));
    }

    static String sign(long d) {
        return d == 0 ? "=0" : d < 0 ? "<0" : ">0";
    }

    // to 50 ms: 0 means below 50
    static long bucket(long d) {
        return d < 0 ? -1 : d / 50 * 50;
    }

    public static void main(String[] args) throws Exception {
        Timer timer = new Timer();
        delays(timer, -1000, false);
        delays(timer, 200, false);
        delays(timer, 200, true);
        timer.cancel();
        System.out.println(tried(() -> timer.schedule(null, 5)));
        System.out.println(tried(() -> timer.schedule(null, new Date(5))));
        System.out.println(tried(() -> timer.schedule(null, 5, 0)));
        System.out.println(tried(() -> timer.schedule(null, new Date(5), 5)));
        Timer fresh = new Timer();
        System.out.println(tried(() -> fresh.schedule(null, new Date(5), 5)));
        System.out.println(tried(() -> fresh.scheduleAtFixedRate(null, new Date(5), 5)));
        System.out.println(tried(() -> fresh.scheduleAtFixedRate(null, 5, 5)));
        fresh.cancel();
    }
}
