import java.util.*;

record Person(String name, int age) {
}

void main() {
    List<Person> people = new ArrayList<>();
    for (int i = 0; i < 40; i++) {
        people.add(new Person("n" + i, i * 7 % 41));
    }
    people.sort(Comparator.comparingInt(Person::age));
    for (Person p : people) {
        IO.println(p.name());
    }
}
