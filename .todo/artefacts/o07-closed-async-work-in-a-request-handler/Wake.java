import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

// A task handed to a pool whose idle worker and an awaitTermination() wait on the pool
// at once, the awaitTermination() waiting first: does the worker take the task?
public class Wake {
    public static void main(String[] args) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1);
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        pool.submit(() -> {
            running.countDown();
            release.await();
            return null;
        });
        running.await();
        Thread awaiting = new Thread(() -> {
            try {
                System.out.println("awaitTermination: " + pool.awaitTermination(3, TimeUnit.SECONDS));
            }
            catch (InterruptedException e) {
                System.out.println("interrupted");
            }
        });
        awaiting.start();
        Thread.sleep(300);
        release.countDown();
        Thread.sleep(300);
        long start = System.nanoTime();
        Future<String> second = pool.submit(() -> "second");
        try {
            String got = second.get(6, TimeUnit.SECONDS);
            System.out.println(got + " within " + ((System.nanoTime() - start) < 1_000_000_000L ? "a second" : "more than a second"));
        }
        catch (Exception e) {
            System.out.println("not run: " + e);
        }
        pool.shutdown();
        awaiting.join();
    }
}
