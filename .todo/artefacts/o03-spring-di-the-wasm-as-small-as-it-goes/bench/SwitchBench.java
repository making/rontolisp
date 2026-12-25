public class SwitchBench {
    // A switch over an int its method computes with: cases side by side, then cases
    // far apart.
    static int step(int op, int acc) {
        int mixed = op + (op >> 1) + (op >> 2) + (op >> 3) + op * 3 + (op ^ acc) + (op & 5) + (op | 9) + op % 7 + (op << 2);
        switch (op) {
            case 0: return acc + mixed;
            case 1: return acc - mixed;
            case 2: return acc ^ mixed;
            case 3: return acc + 3;
            case 4: return acc * 3;
            case 5: return acc - 5;
            case 6: return acc + (mixed >> 1);
            case 7: return acc | 1;
            default: return acc;
        }
    }

    static int far(int key, int acc) {
        int mixed = key + (key >> 3) + (key ^ acc) + key * 5 + (key & 255) + (key >>> 7);
        switch (key) {
            case -2000000: return acc + mixed;
            case 0: return acc - 1;
            case 70000: return acc ^ mixed;
            case 2000000: return acc + 7;
            default: return acc + 1;
        }
    }

    public static void main(String[] args) {
        int acc = 1;
        for (int i = 0; i < 30000000; i++) {
            acc = step(i & 15, acc);
            acc = far((i & 3) * 70000 - 70000, acc);
        }
        System.out.println(acc);
    }
}
