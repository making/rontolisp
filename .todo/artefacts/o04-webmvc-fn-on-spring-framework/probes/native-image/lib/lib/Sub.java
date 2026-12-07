package lib;

import java.util.List;

public class Sub extends Base<String> implements Comparable<List<Sub>> {
    public int compareTo(List<Sub> o) {
        return 0;
    }

    public static final Token<List<Integer>> TOKEN = new Token<List<Integer>>() {
    };
}
