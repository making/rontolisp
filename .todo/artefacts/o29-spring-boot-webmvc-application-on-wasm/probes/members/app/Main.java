package app;

import lib.Shapes;

public class Main {

    static class Node {
        String name() { return "the program's"; }
    }

    static class Hidden {
        private static class Part {
            String name() { return "private above"; }
        }

        private static String told(String text) { return "private " + text; }

        static String told(CharSequence text) { return "of the package " + text; }
    }

    static class Part {
        String name() { return "around"; }
    }

    // a member type a class does not inherit is no name in its body: the one with no access
    // modifier of a class of another package, a private one
    static class Under extends Shapes {
        String names() { return new Node().name() + ", " + new Edge().name(); }
    }

    static class Below extends Hidden {
        String names() { return new Part().name(); }
    }

    public static void main(String[] args) {
        System.out.println(new Under().names() + ", " + new Below().names());
        // a method a call cannot access is no candidate of it
        System.out.println(Shapes.told("text") + ", " + new Shapes().sized(3) + ", " + Hidden.told("text"));
    }
}
