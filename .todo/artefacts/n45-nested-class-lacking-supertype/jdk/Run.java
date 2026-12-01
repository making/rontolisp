import java.lang.reflect.Method;

// Calls each test method of p.OwnTest directly, as the run of tests does, and says what
// it threw; the class loading and the methods invoked are logged by run.sh.
public class Run {

    public static void main(String[] args) throws Exception {
        Class<?> tests = Class.forName("p.OwnTest");
        var made = tests.getDeclaredConstructor();
        made.setAccessible(true);
        Object instance = made.newInstance();
        String[] names = { "passes", "a1isEqualTo", "a2isEqualToText", "a3contains", "a4containsExactly", "a5isNull",
                "a6hasSize", "a7containsEntry", "a8isCloseTo", "a9isInstanceOf", "b1thrownBy", "b4isEmpty", "b5isTrue",
                "b6satisfies", "b7containsEntries", "z0classes" };
        for (String name : names) {
            Method method = tests.getDeclaredMethod(name);
            method.setAccessible(true);
            try {
                method.invoke(instance);
                System.out.println(name + " passed");
            }
            catch (java.lang.reflect.InvocationTargetException ex) {
                System.out.println(name + " " + ex.getCause().getClass().getName());
            }
        }
    }

}
