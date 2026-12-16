// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour and the probes of that behaviour; nothing here is copied or translated
// from a JDK (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The groups a program can reach: the system group, the main thread's under it, the
// virtual threads' beside it, and the groups a program makes. A group remembers its
// parent, its maximum priority and its daemon flag; the threads of a group and the
// groups under it are reached through the methods here (.kb/java-frontend.md).
package java.lang;

public class ThreadGroup implements Thread.UncaughtExceptionHandler {

    private static ThreadGroup systemRoot;

    private static ThreadGroup mainRoot;

    private static ThreadGroup virtualRoot;

    private String name;

    private ThreadGroup parent;

    private int maxPriority;

    private boolean daemon;

    /** Every group made, in the order made: what setMaxPriority caps is found by parentOf. */
    private static ThreadGroup[] made = new ThreadGroup[4];

    private static int madeCount;

    private ThreadGroup(String name, ThreadGroup parent, int maxPriority, boolean daemon) {
        this.name = name;
        this.parent = parent;
        this.maxPriority = maxPriority;
        this.daemon = daemon;
        remember(this);
    }

    private static void remember(ThreadGroup group) {
        synchronized (ThreadGroup.class) {
            if (madeCount == made.length) {
                ThreadGroup[] wider = new ThreadGroup[madeCount * 2];
                for (int i = 0; i < madeCount; i++) {
                    wider[i] = made[i];
                }
                made = wider;
            }
            made[madeCount] = group;
            madeCount++;
        }
    }

    static synchronized ThreadGroup systemGroup() {
        if (systemRoot == null) {
            systemRoot = new ThreadGroup("system", null, Thread.MAX_PRIORITY, false);
        }
        return systemRoot;
    }

    static synchronized ThreadGroup mainGroup() {
        if (mainRoot == null) {
            mainRoot = new ThreadGroup("main", systemGroup(), Thread.MAX_PRIORITY, false);
        }
        return mainRoot;
    }

    static synchronized ThreadGroup virtualGroup() {
        if (virtualRoot == null) {
            virtualRoot = new ThreadGroup("VirtualThreads", systemGroup(), Thread.MAX_PRIORITY, false);
        }
        return virtualRoot;
    }

    public ThreadGroup(String name) {
        this(Thread.currentThread().getThreadGroup(), name);
    }

    public ThreadGroup(ThreadGroup parent, String name) {
        this(name, require(parent), parent.getMaxPriority(), parent.isDaemon());
    }

    private static ThreadGroup require(ThreadGroup parent) {
        if (parent == null) {
            throw new NullPointerException("Cannot read field \"maxPriority\" because \"parent\" is null");
        }
        return parent;
    }

    public final String getName() {
        return this.name;
    }

    public final ThreadGroup getParent() {
        return this.parent;
    }

    public final int getMaxPriority() {
        return this.maxPriority;
    }

    public final boolean isDaemon() {
        return this.daemon;
    }

    public final void setDaemon(boolean daemon) {
        this.daemon = daemon;
    }

    public final boolean parentOf(ThreadGroup group) {
        ThreadGroup each = group;
        while (each != null) {
            if (each == this) {
                return true;
            }
            each = each.parent;
        }
        return false;
    }

    public final void setMaxPriority(int priority) {
        if (priority < Thread.MIN_PRIORITY || priority > Thread.MAX_PRIORITY) {
            return;
        }
        int allowed = priority;
        if (this.parent != null && this.parent.maxPriority < allowed) {
            allowed = this.parent.maxPriority;
        }
        synchronized (ThreadGroup.class) {
            for (int i = 0; i < madeCount; i++) {
                ThreadGroup each = made[i];
                if (this.parentOf(each)) {
                    each.maxPriority = allowed;
                }
            }
        }
    }

    private static native String traced(Throwable thrown);

    public void uncaughtException(Thread thread, Throwable thrown) {
        if (this.parent != null) {
            this.parent.uncaughtException(thread, thrown);
        }
        else {
            Thread.UncaughtExceptionHandler handler = Thread.getDefaultUncaughtExceptionHandler();
            if (handler != null) {
                handler.uncaughtException(thread, thrown);
            }
            else {
                System.err.println("Exception in thread \"" + thread.getName() + "\" " + traced(thrown));
            }
        }
    }

    public String toString() {
        return "java.lang.ThreadGroup[name=" + this.name + ",maxpri=" + this.maxPriority + "]";
    }
}
