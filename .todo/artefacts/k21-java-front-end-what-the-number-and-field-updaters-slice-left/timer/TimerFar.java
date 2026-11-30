import java.util.*;
import java.util.concurrent.*;

// Times far ahead: a delay that runs past the long the clock counts in, a date at the
// last millisecond, a period that does; what each refuses or takes. The three that run
// at once are waited for, so that the lines come in one order.
public class TimerFar {
    static final CountDownLatch now = new CountDownLatch(3);

    static String tried(Runnable r) {
        try { r.run(); return "ok"; } catch (RuntimeException e) { return e.getClass().getName() + ": " + e.getMessage(); }
    }

    static TimerTask task() {
        return new TimerTask() {
            public void run() {
                now.countDown();
            }
        };
    }

    public static void main(String[] args) throws InterruptedException {
        Timer timer = new Timer();
        System.out.println(tried(() -> timer.schedule(task(), Long.MAX_VALUE)));
        System.out.println(tried(() -> timer.schedule(task(), Long.MAX_VALUE - System.currentTimeMillis() - 100_000)));
        System.out.println(tried(() -> timer.schedule(task(), Long.MAX_VALUE / 2)));
        System.out.println(tried(() -> timer.schedule(task(), Long.MAX_VALUE, Long.MAX_VALUE)));
        System.out.println(tried(() -> timer.schedule(task(), 0, Long.MAX_VALUE)));
        System.out.println(tried(() -> timer.scheduleAtFixedRate(task(), Long.MAX_VALUE, 1)));
        System.out.println(tried(() -> timer.scheduleAtFixedRate(task(), 0, Long.MAX_VALUE)));
        System.out.println(tried(() -> timer.schedule(task(), new Date(Long.MAX_VALUE), Long.MAX_VALUE)));
        System.out.println(tried(() -> timer.scheduleAtFixedRate(task(), new Date(Long.MAX_VALUE), 1)));
        System.out.println(tried(() -> timer.schedule(task(), new Date(0))));
        now.await();
        // the two periodic ones that ran wait a period far ahead, and three more never ran
        System.out.println(timer.purge());
        timer.cancel();
        System.out.println("done");
    }
}
