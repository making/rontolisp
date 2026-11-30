import java.util.*;
import java.util.concurrent.*;

// The first scheduledExecutionTime() of a fixed delay from a date past, exactly: against
// the clock read just before and just after the call, and the clock where the run starts.
// The timer's thread is kept busy past the call by a task ahead, so that the run starts
// well after the call.
public class TimerFirst {
    public static void main(String[] args) throws Exception {
        Timer timer = new Timer();
        for (int round = 0; round < 5; round++) {
            CountDownLatch busy = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(1);
            timer.schedule(new TimerTask() {
                public void run() {
                    try { busy.await(); } catch (InterruptedException e) { }
                }
            }, 0);
            long[] seen = new long[2];
            long before = System.currentTimeMillis();
            TimerTask task = new TimerTask() {
                public void run() {
                    seen[0] = scheduledExecutionTime();
                    seen[1] = System.currentTimeMillis();
                    cancel();
                    done.countDown();
                }
            };
            boolean rate = round % 2 == 1;
            if (rate) {
                timer.scheduleAtFixedRate(task, new Date(before - 1000), 100);
            } else {
                timer.schedule(task, new Date(before - 1000), 100);
            }
            long after = System.currentTimeMillis();
            Thread.sleep(300);
            busy.countDown();
            done.await();
            System.out.println((rate ? "rate" : "delay") + " s-before " + (seen[0] - before) + " after-s " + (after - seen[0]) + " start-s " + (seen[1] - seen[0] >= 250));
        }
        timer.cancel();
    }
}
