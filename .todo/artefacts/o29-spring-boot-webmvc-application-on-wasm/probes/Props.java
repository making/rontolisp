import java.util.function.Supplier;

public class Props {

    static String say(Supplier<Object> asked) {
        try {
            return String.valueOf(asked.get());
        }
        catch (RuntimeException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    public static void main(String[] args) {
        String key = args.length > 0 ? args[0] : "probe.key";
        System.out.println("unset " + System.getProperty(key) + " " + System.getProperty("probe.key") + " " + System.getProperty(key, "d") + " " + Boolean.getBoolean(key) + " " + Integer.getInteger(key) + " " + Long.getLong(key, 7L));
        System.out.println("set " + System.setProperty(key, "12") + " " + System.setProperty("probe.key", "34") + " " + System.getProperty(key) + " " + System.getProperty("probe.key") + " " + System.getProperty(key, "d") + " " + Integer.getInteger(key) + " " + Long.getLong("probe.key", 7L) + " " + System.getProperties().getProperty(key));
        System.setProperty("probe.flag", "TRUE");
        System.out.println("flag " + Boolean.getBoolean("probe.flag") + " " + Boolean.getBoolean(key));
        System.out.println("through " + System.getProperties().setProperty("probe.other", "o") + " " + System.getProperty("probe.other") + " " + System.getProperties().containsKey(key));
        System.out.println("clear " + System.clearProperty(key) + " " + System.clearProperty(key) + " " + System.getProperty(key) + " " + System.getProperties().containsKey(key));
        System.out.println("fixed " + System.setProperty("line.separator", "|") + "x".equals(System.getProperty("line.separator")) + " " + System.lineSeparator().equals("\n") + " " + System.getProperty("line.separator"));
        System.out.println("refused " + say(() -> System.setProperty(null, "v")) + " | " + say(() -> System.setProperty("", "v")) + " | " + say(() -> System.setProperty("k", null)) + " | " + say(() -> System.clearProperty(null)) + " | " + say(() -> System.clearProperty("")) + " | " + say(() -> System.getProperty("")) + " | " + say(() -> System.getProperty(null)));
        System.getProperties().put("probe.number", 42);
        System.out.println("number " + System.getProperty("probe.number") + " " + System.getProperty("probe.number", "d") + " " + say(() -> System.clearProperty("probe.number")));
    }
}
