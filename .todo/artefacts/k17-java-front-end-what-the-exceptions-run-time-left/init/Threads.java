// A class whose initialization fails in a thread, used by main afterwards.
class Table {
    static final int[] CELLS = new int[2];

    static {
        System.out.println("filling");
        CELLS[2] = 1;
    }
}

public class Threads {
    public static void main(String[] args) throws Exception {
        Thread worker = new Thread(() -> {
            try {
                System.out.println(Table.CELLS.length);
            } catch (Throwable t) {
                System.out.println("worker: " + t + " | " + t.getCause());
            }
        }, "worker");
        worker.start();
        worker.join();
        try {
            System.out.println(Table.CELLS.length);
        } catch (Throwable t) {
            System.out.println("main: " + t + " | " + t.getCause());
        }
    }
}
