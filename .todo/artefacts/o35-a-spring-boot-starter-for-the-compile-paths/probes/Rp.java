public class Rp {
    public static void main(String[] args) {
        RuntimePermission p = new RuntimePermission("getClassLoader");
        RuntimePermission q = new RuntimePermission("getClassLoader", null);
        System.out.println(p.getName() + " " + p.getActions().isEmpty() + " " + p.equals(q) + " " + p.implies(q)
                + " " + System.getProperty("java.version").split("[.+-]")[0] + " " + System.getProperty("java.specification.version"));
    }
}
