package p;

// The fields another package's classes make updaters of.
public class Holder {
    protected volatile int prot;
    volatile int pack;
    public volatile int pub;
    protected volatile String protS;
    protected static volatile int protStatic;
    protected int protPlain;
    protected volatile long protLong;
    private volatile int priv;

    public static class Nested {
        protected volatile int nprot;
        public volatile int npub;
    }

    protected static class Guarded {
        public volatile int gpub;
        protected volatile int gprot;
    }

    static class Hidden {
        public volatile int hpub;
    }

    public static Class<?> hidden() {
        return Hidden.class;
    }
}
