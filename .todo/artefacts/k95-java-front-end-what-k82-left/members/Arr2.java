import java.util.*;
import java.util.function.*;

public class Arr2 {

    interface Act { Object run() throws Exception; }

    static void line(String name, Act act) {
        String text;
        try {
            Object value = act.run();
            text = value instanceof int[] a ? Arrays.toString(a) : value instanceof long[] a ? Arrays.toString(a)
                    : value instanceof double[] a ? Arrays.toString(a) : value instanceof float[] a ? Arrays.toString(a)
                    : value instanceof short[] a ? Arrays.toString(a) : value instanceof byte[] a ? Arrays.toString(a)
                    : value instanceof char[] a ? Arrays.toString(a) : value instanceof boolean[] a ? Arrays.toString(a)
                    : value instanceof Object[] a ? value.getClass().getSimpleName() + Arrays.toString(a) : String.valueOf(value);
        }
        catch (NullPointerException e) {
            text = "NullPointerException";
        }
        catch (Exception e) {
            text = e.toString();
        }
        System.out.println(name + ": " + text);
    }

    record Say(String name, int rank) implements Comparable<Say> {
        public int compareTo(Say other) {
            System.out.print("[" + name + " to " + other.name + "]");
            return rank - other.rank;
        }

        public boolean equals(Object other) {
            System.out.print("[" + name + " = " + (other instanceof Say s ? s.name : other) + "]");
            return other instanceof Say s && s.rank == rank;
        }

        public int hashCode() {
            return rank;
        }

        public String toString() {
            return name;
        }
    }

    static int asked(Say a, Say b) {
        System.out.print("{" + a + " " + b + "}");
        return (a == null ? -1 : a.rank) - (b == null ? -1 : b.rank);
    }

    static void ints() {
        int[] a = {1, 2, 3, 4};
        int[] b = {1, 2, 5};
        line("m", () -> Arrays.mismatch(a, b));
        line("m same", () -> Arrays.mismatch(a, a));
        line("m copy", () -> Arrays.mismatch(a, a.clone()));
        line("m prefix", () -> Arrays.mismatch(a, new int[] {1, 2}));
        line("m prefix 2", () -> Arrays.mismatch(new int[0], a));
        line("m empty", () -> Arrays.mismatch(new int[0], new int[0]));
        line("m null", () -> Arrays.mismatch(null, a));
        line("m null 2", () -> Arrays.mismatch(a, null));
        line("m null null", () -> Arrays.mismatch((int[]) null, null));
        line("m range", () -> Arrays.mismatch(a, 1, 3, new int[] {9, 2, 3, 4}, 1, 4));
        line("m range 2", () -> Arrays.mismatch(a, 1, 3, new int[] {9, 2, 3, 4}, 1, 3));
        line("m range 3", () -> Arrays.mismatch(a, 1, 4, new int[] {9, 2, 3, 5}, 1, 4));
        line("m range bad", () -> Arrays.mismatch(a, 3, 1, b, 0, 1));
        line("m range low", () -> Arrays.mismatch(a, -1, 1, b, 0, 1));
        line("m range high", () -> Arrays.mismatch(a, 0, 5, b, 0, 1));
        line("m range b bad", () -> Arrays.mismatch(a, 0, 1, b, 3, 1));
        line("m range b low", () -> Arrays.mismatch(a, 0, 1, b, -2, 1));
        line("m range b high", () -> Arrays.mismatch(a, 0, 1, b, 0, 9));
        line("m range both", () -> Arrays.mismatch(a, 0, 9, b, 5, 1));
        line("m range null", () -> Arrays.mismatch(null, 5, 1, b, 0, 9));
        line("m range null b", () -> Arrays.mismatch(a, 5, 1, null, 0, 9));
        line("c", () -> Arrays.compare(a, b));
        line("c back", () -> Arrays.compare(b, a));
        line("c same", () -> Arrays.compare(a, a.clone()));
        line("c longer", () -> Arrays.compare(new int[] {1, 2, 3, 4, 5, 6}, new int[] {1, 2}));
        line("c shorter", () -> Arrays.compare(new int[0], new int[] {1, 2}));
        line("c far", () -> Arrays.compare(new int[] {Integer.MIN_VALUE}, new int[] {Integer.MAX_VALUE}));
        line("c null", () -> Arrays.compare(null, a));
        line("c null 2", () -> Arrays.compare(a, null));
        line("c null null", () -> Arrays.compare((int[]) null, null));
        line("c range", () -> Arrays.compare(a, 1, 3, new int[] {9, 2, 3, 4}, 1, 4));
        line("c range bad", () -> Arrays.compare(a, 1, 9, b, 1, 4));
        line("e range", () -> Arrays.equals(a, 1, 3, new int[] {9, 2, 3, 4}, 1, 3));
        line("e range 2", () -> Arrays.equals(a, 1, 3, new int[] {9, 2, 3, 4}, 1, 4));
        line("e range bad", () -> Arrays.equals(a, 1, 9, b, 1, 4));
        line("e range null", () -> Arrays.equals(null, 1, 9, b, 1, 4));
        line("cu", () -> Arrays.compareUnsigned(new int[] {-1}, new int[] {1}));
        line("cu 2", () -> Arrays.compareUnsigned(new int[] {1}, new int[] {-1}));
        line("cu len", () -> Arrays.compareUnsigned(new int[] {1, 1, 1}, new int[] {1}));
        line("cu null", () -> Arrays.compareUnsigned(new int[] {1, 1, 1}, null));
        line("cu range", () -> Arrays.compareUnsigned(new int[] {0, -1}, 1, 2, new int[] {1}, 0, 1));
    }

    static void others() {
        line("bytes", () -> Arrays.mismatch(new byte[] {1, 2, 3}, new byte[] {1, 2, 4}));
        line("bytes c", () -> Arrays.compare(new byte[] {1, 2, 3}, new byte[] {1, 2, 9}));
        line("bytes c neg", () -> Arrays.compare(new byte[] {-128}, new byte[] {127}));
        line("bytes cu", () -> Arrays.compareUnsigned(new byte[] {-128}, new byte[] {127}));
        line("bytes cu range", () -> Arrays.compareUnsigned(new byte[] {5, -1}, 1, 2, new byte[] {4}, 0, 1));
        line("bytes e", () -> Arrays.equals(new byte[] {5, -1}, 1, 2, new byte[] {-1}, 0, 1));
        line("shorts", () -> Arrays.mismatch(new short[] {1, 2, 3}, new short[] {1, 2, 4}));
        line("shorts c", () -> Arrays.compare(new short[] {-300, 2, 3}, new short[] {300, 2, 9}));
        line("shorts cu", () -> Arrays.compareUnsigned(new short[] {-300}, new short[] {300}));
        line("shorts cu range", () -> Arrays.compareUnsigned(new short[] {-300}, 0, 1, new short[] {300}, 0, 1));
        line("shorts e", () -> Arrays.equals(new short[] {5, -1}, 1, 2, new short[] {-1}, 0, 1));
        line("chars", () -> Arrays.mismatch("abc".toCharArray(), "abd".toCharArray()));
        line("chars c", () -> Arrays.compare("abc".toCharArray(), "abz".toCharArray()));
        line("chars c range", () -> Arrays.compare("abc".toCharArray(), 1, 2, "zbc".toCharArray(), 1, 3));
        line("chars e", () -> Arrays.equals("abc".toCharArray(), 1, 2, "zbc".toCharArray(), 1, 2));
        line("longs", () -> Arrays.mismatch(new long[] {1L << 40, 2}, new long[] {1L << 40, 3}));
        line("longs c", () -> Arrays.compare(new long[] {1L << 40, 2}, new long[] {1L << 40, 1}));
        line("longs cu", () -> Arrays.compareUnsigned(new long[] {-1L}, new long[] {1}));
        line("longs cu range", () -> Arrays.compareUnsigned(new long[] {-1L}, 0, 1, new long[] {1}, 0, 1));
        line("longs e", () -> Arrays.equals(new long[] {-1L}, 0, 1, new long[] {1}, 0, 1));
        line("booleans", () -> Arrays.mismatch(new boolean[] {true, false}, new boolean[] {true, true}));
        line("booleans c", () -> Arrays.compare(new boolean[] {true, false}, new boolean[] {true, true}));
        line("booleans e", () -> Arrays.equals(new boolean[] {true, false}, 0, 1, new boolean[] {true, true}, 1, 2));
        line("doubles", () -> Arrays.mismatch(new double[] {0.0, Double.NaN}, new double[] {-0.0, Double.NaN}));
        line("doubles nan", () -> Arrays.mismatch(new double[] {Double.NaN}, new double[] {0.0 / 0.0}));
        line("doubles c", () -> Arrays.compare(new double[] {0.0}, new double[] {-0.0}));
        line("doubles c nan", () -> Arrays.compare(new double[] {Double.NaN}, new double[] {1}));
        line("doubles e", () -> Arrays.equals(new double[] {Double.NaN}, 0, 1, new double[] {Double.NaN}, 0, 1));
        line("doubles e zero", () -> Arrays.equals(new double[] {0.0}, 0, 1, new double[] {-0.0}, 0, 1));
        line("floats", () -> Arrays.mismatch(new float[] {0f, Float.NaN}, new float[] {-0f, Float.NaN}));
        line("floats c", () -> Arrays.compare(new float[] {0f}, new float[] {-0f}));
        line("floats e", () -> Arrays.equals(new float[] {Float.NaN}, 0, 1, new float[] {Float.NaN}, 0, 1));
        line("sort bytes", () -> { byte[] a = {5, -128, 127, 0, -1, 5}; Arrays.sort(a); return a; });
        line("sort bytes range", () -> { byte[] a = {5, -128, 127, 0, -1, 5}; Arrays.sort(a, 1, 4); return a; });
        line("sort bytes bad", () -> { byte[] a = {5}; Arrays.sort(a, 1, 4); return a; });
        line("sort shorts", () -> { short[] a = {5, -32768, 32767, 0, -1, 5}; Arrays.sort(a); return a; });
        line("sort shorts range", () -> { short[] a = {5, -128, 127, 0, -1, 5}; Arrays.sort(a, 2, 6); return a; });
        line("sort floats", () -> { float[] a = {5, -0f, 0f, Float.NaN, -1, Float.NEGATIVE_INFINITY, 1.1f}; Arrays.sort(a); return a; });
        line("sort floats range", () -> { float[] a = {5, -0f, 0f, Float.NaN, -1}; Arrays.sort(a, 0, 3); return a; });
        line("psort ints", () -> { int[] a = {5, 3, 1}; Arrays.parallelSort(a); return a; });
        line("psort ints range", () -> { int[] a = {5, 3, 1}; Arrays.parallelSort(a, 0, 2); return a; });
        line("psort strings", () -> { String[] a = {"c", "b", "a"}; Arrays.parallelSort(a); return a; });
        line("psort strings by", () -> { String[] a = {"c", "b", "a"}; Arrays.parallelSort(a, 1, 3, Comparator.reverseOrder()); return a; });
        line("psort null cmp", () -> { String[] a = {"c", "b", "a"}; Arrays.parallelSort(a, null); return a; });
        line("copy shorts", () -> Arrays.copyOf(new short[] {1, 2}, 3));
        line("copy shorts range", () -> Arrays.copyOfRange(new short[] {1, 2, 3}, 1, 5));
        line("copy floats", () -> Arrays.copyOf(new float[] {1, 2}, 1));
        line("copy floats range", () -> Arrays.copyOfRange(new float[] {1, 2, 3}, 1, 2));
        line("copy bad", () -> Arrays.copyOf(new short[] {1, 2}, -1));
        line("copy range bad", () -> Arrays.copyOfRange(new short[] {1, 2}, 2, 1));
        line("copy range low", () -> Arrays.copyOfRange(new short[] {1, 2}, -1, 1));
        line("copy range high", () -> Arrays.copyOfRange(new short[] {1, 2}, 3, 4));
        line("fill shorts", () -> { short[] a = new short[4]; Arrays.fill(a, (short) 7); return a; });
        line("fill shorts range", () -> { short[] a = new short[4]; Arrays.fill(a, 1, 3, (short) 7); return a; });
        line("fill floats", () -> { float[] a = new float[4]; Arrays.fill(a, 1, 3, 7f); return a; });
        line("fill floats all", () -> { float[] a = new float[2]; Arrays.fill(a, 7f); return a; });
        line("search bytes", () -> Arrays.binarySearch(new byte[] {1, 3, 5}, (byte) 4));
        line("search bytes range", () -> Arrays.binarySearch(new byte[] {1, 3, 5}, 1, 3, (byte) 5));
        line("search shorts", () -> Arrays.binarySearch(new short[] {1, 3, 5}, (short) 3));
        line("search shorts range", () -> Arrays.binarySearch(new short[] {1, 3, 5}, 0, 1, (short) 3));
        line("search floats", () -> Arrays.binarySearch(new float[] {-0f, 0f, Float.NaN}, 0f));
        line("search floats range", () -> Arrays.binarySearch(new float[] {-0f, 0f, Float.NaN}, 0, 3, Float.NaN));
    }

    static void prefixes() {
        line("prefix", () -> { int[] a = {2, 1, 0, 3}; Arrays.parallelPrefix(a, Integer::sum); return a; });
        line("prefix order", () -> { String[] a = {"a", "b", "c", "d"}; Arrays.parallelPrefix(a, (x, y) -> "(" + x + y + ")"); return a; });
        line("prefix range", () -> { long[] a = {2, 1, 0, 3}; Arrays.parallelPrefix(a, 1, 3, (x, y) -> x + y + 1); return a; });
        line("prefix doubles", () -> { double[] a = {2, 1, 0, 3}; Arrays.parallelPrefix(a, (x, y) -> x / 2 + y); return a; });
        line("prefix one", () -> { double[] a = {2}; Arrays.parallelPrefix(a, (x, y) -> x / 2 + y); return a; });
        line("prefix none", () -> { double[] a = {}; Arrays.parallelPrefix(a, (x, y) -> x / 2 + y); return a; });
        line("prefix null", () -> { double[] a = {}; Arrays.parallelPrefix(a, null); return a; });
        line("prefix null array", () -> { double[] a = null; Arrays.parallelPrefix(a, (x, y) -> x); return a; });
        line("prefix bad", () -> { double[] a = {1}; Arrays.parallelPrefix(a, 1, 0, (x, y) -> x); return a; });
        line("prefix high", () -> { double[] a = {1}; Arrays.parallelPrefix(a, 0, 2, (x, y) -> x); return a; });
        line("prefix null range", () -> { double[] a = {1}; Arrays.parallelPrefix(a, 1, 0, null); return a; });
        line("prefix objects range", () -> { String[] a = {"a", "b", "c", "d"}; Arrays.parallelPrefix(a, 1, 4, (x, y) -> x + y); return a; });
        line("setAll", () -> { int[] a = new int[4]; Arrays.parallelSetAll(a, i -> i * i); return a; });
        line("setAll longs", () -> { long[] a = new long[4]; Arrays.parallelSetAll(a, i -> 1L << i); return a; });
        line("setAll doubles", () -> { double[] a = new double[4]; Arrays.parallelSetAll(a, i -> i / 2.0); return a; });
        line("setAll objects", () -> { String[] a = new String[3]; Arrays.parallelSetAll(a, i -> "s" + i); return a; });
        line("setAll null", () -> { String[] a = new String[0]; Arrays.parallelSetAll(a, null); return a; });
    }

    static void objects() {
        Say a = new Say("a", 1);
        Say b = new Say("b", 2);
        Say b2 = new Say("b2", 2);
        Say c = new Say("c", 3);
        Say[] one = {a, b, c};
        Say[] two = {a, b2, a};
        line("o m", () -> Arrays.mismatch(one, two));
        line("o m same", () -> Arrays.mismatch(one, one));
        line("o m same 2", () -> Arrays.mismatch(one, one.clone()));
        line("o m null el", () -> Arrays.mismatch(new Say[] {null, a}, new Say[] {null, null}));
        line("o m range", () -> Arrays.mismatch(one, 1, 3, two, 1, 2));
        line("o e range", () -> Arrays.equals(one, 1, 3, two, 1, 2));
        line("o e range 2", () -> Arrays.equals(one, 1, 2, two, 1, 2));
        line("o e range bad", () -> Arrays.equals(one, 1, 9, two, 1, 2));
        line("o c", () -> Arrays.compare(one, two));
        line("o c same", () -> Arrays.compare(one, one));
        line("o c clone", () -> Arrays.compare(one, one.clone()));
        line("o c null", () -> Arrays.compare(one, null));
        line("o c null 2", () -> Arrays.compare(null, one));
        line("o c null el", () -> Arrays.compare(new Say[] {a, null}, new Say[] {a, b}));
        line("o c null el 2", () -> Arrays.compare(new Say[] {a, b}, new Say[] {a, null}));
        line("o c null els", () -> Arrays.compare(new Say[] {null, b}, new Say[] {null, c}));
        line("o c range", () -> Arrays.compare(one, 1, 3, two, 1, 2));
        line("o c range 2", () -> Arrays.compare(one, 1, 3, two, 0, 3));
        line("by m", () -> Arrays.mismatch(one, two, Arr2::asked));
        line("by m same", () -> Arrays.mismatch(one, one, Arr2::asked));
        line("by m same el", () -> Arrays.mismatch(one, one.clone(), Arr2::asked));
        line("by m null el", () -> Arrays.mismatch(new Say[] {null, a}, new Say[] {null, null}, Arr2::asked));
        line("by m null cmp", () -> Arrays.mismatch(one, one, null));
        line("by m null arr", () -> Arrays.mismatch(null, one, Arr2::asked));
        line("by m null arr 2", () -> Arrays.mismatch(null, null, Arr2::asked));
        line("by m range", () -> Arrays.mismatch(one, 1, 3, two, 1, 2, Arr2::asked));
        line("by m range null cmp", () -> Arrays.mismatch(one, 1, 9, two, 1, 2, null));
        line("by e", () -> Arrays.equals(one, two, Arr2::asked));
        line("by e same", () -> Arrays.equals(one, one, Arr2::asked));
        line("by e clone", () -> Arrays.equals(one, one.clone(), Arr2::asked));
        line("by e null", () -> Arrays.equals(one, null, Arr2::asked));
        line("by e null null", () -> Arrays.equals(null, null, Arr2::asked));
        line("by e null cmp", () -> Arrays.equals(null, null, null));
        line("by e length", () -> Arrays.equals(one, new Say[] {a}, Arr2::asked));
        line("by e range", () -> Arrays.equals(one, 0, 2, two, 0, 2, Arr2::asked));
        line("by e range length", () -> Arrays.equals(one, 0, 2, two, 0, 3, Arr2::asked));
        line("by e range bad", () -> Arrays.equals(one, 0, 2, two, 0, 9, Arr2::asked));
        line("by c", () -> Arrays.compare(one, two, Arr2::asked));
        line("by c same", () -> Arrays.compare(one, one, Arr2::asked));
        line("by c clone", () -> Arrays.compare(one, one.clone(), Arr2::asked));
        line("by c null", () -> Arrays.compare(one, null, Arr2::asked));
        line("by c null cmp", () -> Arrays.compare(null, null, null));
        line("by c null el", () -> Arrays.compare(new Say[] {a, null}, new Say[] {a, b}, Arr2::asked));
        line("by c length", () -> Arrays.compare(one, new Say[] {a}, Arr2::asked));
        line("by c range", () -> Arrays.compare(one, 1, 3, two, 1, 2, Arr2::asked));
        line("by c range 2", () -> Arrays.compare(one, 1, 3, two, 0, 3, Arr2::asked));
    }

    public static void main(String[] args) {
        ints();
        others();
        prefixes();
        objects();
    }
}
