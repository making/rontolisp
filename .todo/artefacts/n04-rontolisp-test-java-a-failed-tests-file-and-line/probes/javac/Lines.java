import java.util.List;
import java.util.function.Supplier;

// Which line a JDK's frame names for a throw from an expression written over lines.
public class Lines {

    static Lines make() {
        return new Lines();
    }

    Lines fails() {
        throw new IllegalStateException("fails");
    }

    Lines passes() {
        return this;
    }

    Lines given(Object value) {
        throw new IllegalStateException("given");
    }

    static Object arg() {
        return "arg";
    }

    static Object failing() {
        throw new IllegalStateException("failing");
    }

    Lines(Object value) {
        throw new IllegalStateException("constructed");
    }

    Lines() {
    }

    static void dotThenName() {
        make().
            fails();
    }

    static void nameThenParenthesis() {
        make().fails
            ();
    }

    static void argumentsOverLines() {
        make().given(
            arg());
    }

    static void argumentFailsOnItsLine() {
        make().passes().given(
            failing());
    }

    static void creationOverLines() {
        new
            Lines(
                arg());
    }

    static void throwOverLines() {
        throw
            new IllegalStateException(
                "thrown");
    }

    static void staticCallOverLines() {
        int unused = 1;
        Lines
            .failing();
    }

    static void division() {
        int zero = 0;
        int x = 10
            /
            zero;
    }

    static void arrayIndex() {
        int[] array = new int[1];
        int i = 5;
        int x = array
            [i];
    }

    static void nullReceiver() {
        String text = null;
        int n = text
            .length();
    }

    static void fieldOfNull() {
        Lines none = null;
        Object x = none
            .field;
    }

    Object field;

    static void lambdaOverLines() {
        Supplier<Object> s = () ->
            failing();
        s.get();
    }

    static void chainAfterReturn() {
        make()
            .passes()
            .passes()
            .fails();
    }

    static void conditionOverLines() {
        boolean b = true;
        Object x = b
            ? failing()
            : arg();
    }

    static void cast() {
        Object o = "text";
        Integer i = (Integer)
            o;
    }

    static void listGet() {
        Object x = List.of()
            .get(0);
    }

    static void assignmentOverLines() {
        Object x;
        x =
            failing();
    }

    static void returnOverLines() {
        returned();
    }

    static Object returned() {
        return
            failing();
    }

    public static void main(String[] args) throws Exception {
        for (String name : List.of("dotThenName", "nameThenParenthesis", "argumentsOverLines",
                "argumentFailsOnItsLine", "creationOverLines", "throwOverLines", "staticCallOverLines", "division",
                "arrayIndex", "nullReceiver", "fieldOfNull", "lambdaOverLines", "chainAfterReturn",
                "conditionOverLines", "cast", "listGet", "assignmentOverLines", "returnOverLines")) {
            try {
                Lines.class.getDeclaredMethod(name).invoke(null);
                System.out.println(name + ": nothing thrown");
            }
            catch (java.lang.reflect.InvocationTargetException ex) {
                Throwable thrown = ex.getCause();
                StringBuilder frames = new StringBuilder();
                for (StackTraceElement frame : thrown.getStackTrace()) {
                    if (frame.getClassName().equals("Lines") && !frame.getMethodName().equals("main")) {
                        frames.append(' ').append(frame.getMethodName()).append(':').append(frame.getLineNumber());
                    }
                }
                System.out.println(name + ":" + frames);
            }
        }
    }

}
