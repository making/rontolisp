import java.util.*;
import java.util.stream.*;

void main() {
    IO.println(Stream.of("b", "a", "c").sorted().collect(Collectors.joining(",")));
}
