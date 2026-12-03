// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.regex;

import java.util.Map;

// The members asked by a group's name look the name up in namedGroups() and ask the
// member of the group's number, as the documentation states the defaults do; the words
// of their refusals are a JDK 25's answers.
public interface MatchResult {

    int start();

    int start(int group);

    int end();

    int end(int group);

    String group();

    String group(int group);

    int groupCount();

    default int start(String name) {
        return start(numbered(name));
    }

    default int end(String name) {
        return end(numbered(name));
    }

    default String group(String name) {
        return group(numbered(name));
    }

    default Map<String, Integer> namedGroups() {
        throw new UnsupportedOperationException("namedGroups()");
    }

    default boolean hasMatch() {
        throw new UnsupportedOperationException("hasMatch()");
    }

    private int numbered(String name) {
        if (name == null) {
            throw new NullPointerException("Group name");
        }
        Integer number = namedGroups().get(name);
        if (number == null) {
            throw new IllegalArgumentException("No group with name <" + name + ">");
        }
        return number;
    }
}
