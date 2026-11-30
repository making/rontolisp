public class E1 { static class B { int x; B(int x) { this.x = x; } String m() { return "b"; } } static class O extends B { O() { super(O.super.x); } } public static void main(String[] a) { } }
