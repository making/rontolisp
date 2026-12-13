import java.io.File;
import java.io.FileFilter;
import java.io.FilenameFilter;

public class Refs {

    interface One { boolean accept(File file); }
    interface Two { boolean accept(File dir, String name); }

    static String pick(One one) { return "one"; }
    static String pick(Two two) { return "two"; }

    private boolean isVisibleDirectory(File file) {
        return file.isDirectory() && !file.getName().startsWith("..");
    }

    static boolean named(File dir, String name) { return name.length() > 0; }

    String run() {
        File here = new File(".");
        File[] found = here.listFiles(this::isVisibleDirectory);
        File[] named = here.listFiles(Refs::named);
        return pick(this::isVisibleDirectory) + " " + pick(Refs::named) + " " + (found != null) + " " + (named != null);
    }

    public static void main(String[] args) {
        System.out.println(new Refs().run());
    }
}
