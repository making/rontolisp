import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class IdleWorkers {

    static final ThreadLocal<String> MARK = new ThreadLocal<>();

    static Thread marked(ExecutorService pool, String text) throws Exception {
        return pool.submit(() -> {
            MARK.set(text);
            return Thread.currentThread();
        }).get();
    }

    static String again(ExecutorService pool, Thread before) throws Exception {
        Object[] seen = pool.submit(() -> new Object[] { Thread.currentThread(), MARK.get() }).get();
        return "the same thread " + (seen[0] == before) + ", its mark " + seen[1];
    }

    public static void main(String[] args) throws Exception {
        // an idle worker waits for the next task: the same thread runs it, its locals kept
        ExecutorService single = Executors.newSingleThreadExecutor();
        Thread one = marked(single, "single");
        Thread.sleep(200);
        System.out.println(one.getName() + " " + one.isAlive() + " " + one.getState());
        System.out.println(again(single, one));
        one.interrupt();
        Thread.sleep(200);
        System.out.println("interrupted while idle: " + again(single, one) + " " + one.isInterrupted());
        single.shutdown();
        boolean ended = single.awaitTermination(5, TimeUnit.SECONDS);
        one.join();
        System.out.println(ended + " " + one.getState());

        ThreadPoolExecutor fixed = (ThreadPoolExecutor) Executors.newFixedThreadPool(2);
        Thread f1 = marked(fixed, "fixed");
        Thread.sleep(200);
        System.out.println(fixed.getPoolSize() + " " + fixed.getActiveCount() + " " + fixed.getCompletedTaskCount()
                + " " + f1.getState());
        fixed.shutdown();
        System.out.println(fixed.awaitTermination(5, TimeUnit.SECONDS) + " " + fixed.getPoolSize());

        ExecutorService cached = Executors.newCachedThreadPool();
        Thread c1 = marked(cached, "cached");
        Thread.sleep(200);
        System.out.println(c1.getState() + " " + again(cached, c1));
        cached.shutdown();

        // a worker idle past its keep-alive has ended, and the next task has a new one
        ThreadPoolExecutor brief = new ThreadPoolExecutor(0, 4, 300, TimeUnit.MILLISECONDS, new SynchronousQueue<>());
        Thread b1 = marked(brief, "brief");
        Thread.sleep(1000);
        System.out.println(brief.getPoolSize() + " " + b1.isAlive() + " " + b1.getState() + " "
                + again(brief, b1));
        brief.shutdown();

        System.out.println("the common pool's: " + CompletableFuture.supplyAsync(() -> Thread.currentThread().isDaemon()).join());

        // a worker that is no daemon, idle at the end: the program ends once its time is up
        ThreadPoolExecutor left = new ThreadPoolExecutor(1, 1, 300, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>());
        left.allowCoreThreadTimeOut(true);
        Thread l1 = marked(left, "left");
        System.out.println("main ends with " + left.getPoolSize() + " " + l1.isDaemon());
    }
}
