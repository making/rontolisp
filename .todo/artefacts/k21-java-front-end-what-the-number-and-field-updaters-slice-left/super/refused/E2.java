public class E2 { static class B { B(String s) { } String m() { return "b"; } } static class O extends B { O() { super(O.super.m()); } } public static void main(String[] a) { } }
