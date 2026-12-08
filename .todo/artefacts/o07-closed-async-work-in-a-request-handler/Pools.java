import java.util.concurrent.*;

// What a program can tell of a pool's idle workers: whether the next task runs on the
// same thread, what that thread's locals hold, the pool's counts, the idle thread's state.
public class Pools {
    static final ThreadLocal<String> MARK = new ThreadLocal<>();

    static Thread mark(ExecutorService pool, String text) throws Exception {
        return pool.submit(() -> {
            MARK.set(text);
            return Thread.currentThread();
        }).get();
    }

    static String again(ExecutorService pool, Thread before) throws Exception {
        Object[] seen = pool.submit(() -> new Object[] {Thread.currentThread(), MARK.get()}).get();
        Thread now = (Thread) seen[0];
        return "same=" + (now == before) + " name=" + now.getName() + " local=" + seen[1];
    }

    public static void main(String[] args) throws Exception {
        ExecutorService single = Executors.newSingleThreadExecutor();
        Thread one = mark(single, "single's");
        Thread.sleep(200);
        System.out.println("single idle: " + one.getName() + " alive=" + one.isAlive() + " state=" + one.getState());
        System.out.println("single again: " + again(single, one));
        single.shutdown();
        System.out.println("single ended: " + single.awaitTermination(5, TimeUnit.SECONDS) + " alive=" + one.isAlive()
                + " state=" + one.getState());

        ThreadPoolExecutor fixed = (ThreadPoolExecutor) Executors.newFixedThreadPool(2);
        Thread f1 = mark(fixed, "fixed's");
        Thread.sleep(200);
        System.out.println("fixed idle: " + f1.getName() + " pool=" + fixed.getPoolSize() + " active="
                + fixed.getActiveCount() + " largest=" + fixed.getLargestPoolSize() + " completed="
                + fixed.getCompletedTaskCount() + " state=" + f1.getState());
        Thread f2 = mark(fixed, "fixed's second");
        Thread.sleep(200);
        System.out.println("fixed second: " + f2.getName() + " pool=" + fixed.getPoolSize() + " largest="
                + fixed.getLargestPoolSize());
        System.out.println("fixed third: " + again(fixed, f1).replaceAll("same=\\w+ ", ""));
        fixed.shutdown();
        System.out.println("fixed ended: " + fixed.awaitTermination(5, TimeUnit.SECONDS) + " pool="
                + fixed.getPoolSize() + " " + f1.isAlive() + " " + f2.isAlive());

        ExecutorService cached = Executors.newCachedThreadPool();
        Thread c1 = mark(cached, "cached's");
        Thread.sleep(200);
        System.out.println("cached idle: " + c1.getName() + " pool=" + ((ThreadPoolExecutor) cached).getPoolSize()
                + " state=" + c1.getState());
        System.out.println("cached again: " + again(cached, c1));
        cached.shutdown();
        System.out.println("cached ended: " + cached.awaitTermination(5, TimeUnit.SECONDS));

        ThreadPoolExecutor brief = new ThreadPoolExecutor(0, 4, 300, TimeUnit.MILLISECONDS, new SynchronousQueue<>());
        Thread b1 = mark(brief, "brief's");
        Thread.sleep(1000);
        System.out.println("brief after its keep-alive: pool=" + brief.getPoolSize() + " alive=" + b1.isAlive()
                + " state=" + b1.getState());
        System.out.println("brief again: " + again(brief, b1));
        brief.shutdown();

        ThreadPoolExecutor timing = new ThreadPoolExecutor(1, 1, 300, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>());
        timing.allowCoreThreadTimeOut(true);
        Thread t1 = mark(timing, "timing's");
        Thread.sleep(1000);
        System.out.println("core timed out: pool=" + timing.getPoolSize() + " alive=" + t1.isAlive());
        System.out.println("core again: " + again(timing, t1));
        timing.shutdown();

        Thread p1 = CompletableFuture.supplyAsync(Thread::currentThread).join();
        Thread.sleep(200);
        Thread p2 = CompletableFuture.supplyAsync(Thread::currentThread).join();
        System.out.println("common: daemon=" + p1.isDaemon() + " same=" + (p1 == p2));
    }
}
