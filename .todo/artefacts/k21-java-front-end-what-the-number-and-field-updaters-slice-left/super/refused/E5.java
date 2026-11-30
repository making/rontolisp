public class E5 { static class B { int x = 1; } static class O extends B { class In extends B { In() { System.out.println(O.super.x); } } } public static void main(String[] a) { new O().new In(); } }
