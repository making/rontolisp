import java.util.*;

List<String> pick(boolean some) {
    if (some) {
        return List.of("a", "b");
    }
    return List.of();
}

void main(String[] args) {
    for (String s : pick(args.length > 0)) {
        IO.println(s);
    }
    IO.println(pick(false).size());
}
