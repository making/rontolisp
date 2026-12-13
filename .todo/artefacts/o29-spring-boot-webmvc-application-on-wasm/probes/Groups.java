import java.io.Console;

public class Groups {

    static String told(ThreadGroup group) {
        return group == null ? "null" : group.getName() + " parent=" + (group.getParent() == null ? "null" : group.getParent().getName())
                + " max=" + group.getMaxPriority() + " daemon=" + group.isDaemon() + " text=" + group;
    }

    public static void main(String[] args) throws Exception {
        Console console = System.console();
        System.out.println("console " + (console == null ? "null" : "there, terminal=" + console.isTerminal()));
        Thread main = Thread.currentThread();
        ThreadGroup group = main.getThreadGroup();
        System.out.println(told(group));
        System.out.println(told(group.getParent()));
        System.out.println(group.parentOf(group) + " " + group.getParent().parentOf(group) + " " + group.parentOf(group.getParent()) + " " + group.parentOf(null));
        ThreadGroup[] seen = new ThreadGroup[2];
        Thread made = new Thread(() -> seen[0] = Thread.currentThread().getThreadGroup(), "made");
        System.out.println((made.getThreadGroup() == group) + " " + (main.getUncaughtExceptionHandler() == group) + " " + (made.getUncaughtExceptionHandler() == group));
        made.start();
        made.join();
        System.out.println((seen[0] == group) + " " + made.getThreadGroup() + " " + made.getUncaughtExceptionHandler());
        Thread virtual = Thread.ofVirtual().unstarted(() -> seen[1] = Thread.currentThread().getThreadGroup());
        System.out.println(told(virtual.getThreadGroup()));
        virtual.start();
        virtual.join();
        System.out.println((seen[1] == null ? "null" : seen[1].getName()) + " " + virtual.getThreadGroup());
        ThreadGroup own = new ThreadGroup("own");
        ThreadGroup under = new ThreadGroup(own, "under");
        System.out.println(told(own));
        System.out.println(told(under));
        Thread grouped = new Thread(under, () -> { }, "grouped");
        System.out.println(told(grouped.getThreadGroup()) + " " + grouped);
        Thread[] inner = new Thread[1];
        Thread outer = new Thread(under, () -> inner[0] = new Thread(() -> { }, "inner"), "outer");
        outer.start();
        outer.join();
        System.out.println(told(inner[0].getThreadGroup()));
        System.out.println(main + " | " + made + " | " + virtual);
        try {
            new ThreadGroup(null, "x");
        }
        catch (RuntimeException e) {
            System.out.println(e.getClass().getName() + ": " + e.getMessage());
        }
        System.out.println(told(new ThreadGroup(null)));
        own.setMaxPriority(3);
        System.out.println(own.getMaxPriority() + " " + under.getMaxPriority() + " " + new ThreadGroup(own, "later").getMaxPriority());
        Thread low = new Thread(own, () -> { }, "low");
        System.out.println(low.getPriority() + " " + low);
        low.setPriority(9);
        System.out.println(low.getPriority());
        Thread failing = new Thread(under, () -> { throw new IllegalStateException("boom"); }, "failing");
        failing.start();
        failing.join();
        Thread.setDefaultUncaughtExceptionHandler((thread, thrown) -> System.out.println("default handler " + thread.getName() + " " + thrown.getMessage()));
        Thread handled = new Thread(under, () -> { throw new IllegalStateException("bang"); }, "handled");
        handled.start();
        handled.join();
        under.uncaughtException(main, new IllegalArgumentException("direct"));
    }
}
