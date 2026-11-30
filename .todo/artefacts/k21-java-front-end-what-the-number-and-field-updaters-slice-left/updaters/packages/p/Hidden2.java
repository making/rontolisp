package p;

// A class of no access modifier, whose fields another package's classes make updaters of.
class Hidden2 {
    volatile int hpack;
    protected volatile int hprot;
    public volatile int hpub;
    private volatile int hpriv;

    public static Class<?> type() {
        return Hidden2.class;
    }
}
