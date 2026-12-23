import java.util.*;

record Page(List<String> tags, Map<String, String> meta, Set<Integer> ids) {
}

void main(String[] args) {
    Page p = new Page(List.of(), Map.of(), Set.of());
    IO.println(p.tags().isEmpty() + " " + p.meta().size() + " " + p.ids());
}
