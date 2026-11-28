package shop;

import java.util.LinkedHashMap;
import java.util.Map;

public class Cart {

    private static final Map<String, Integer> PRICES = Map.of("tea", 450, "cup", 1200);

    private final Map<String, Integer> lines = new LinkedHashMap<>();

    public Cart add(String item, int count) {
        Integer price = PRICES.get(item);
        if (price == null) {
            throw new IllegalArgumentException("no such item: " + item);
        }
        this.lines.merge(item, count, Integer::sum);
        return this;
    }

    public int total() {
        int total = 0;
        for (Map.Entry<String, Integer> line : this.lines.entrySet()) {
            total += PRICES.get(line.getKey()) * line.getValue();
        }
        return total;
    }

}
