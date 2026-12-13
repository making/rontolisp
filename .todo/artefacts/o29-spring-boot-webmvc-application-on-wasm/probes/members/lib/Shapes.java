package lib;

public class Shapes {

    static class Node {
        public String name() { return "the library's, of its package"; }
    }

    protected static class Edge {
        public Edge() { }

        public String name() { return "the library's, protected"; }
    }

    private static String told(String text) { return "private " + text; }

    public static String told(Object value) { return "public " + value; }

    private String sized(int size) { return "private " + size; }

    public String sized(long size) { return "public " + size; }
}
