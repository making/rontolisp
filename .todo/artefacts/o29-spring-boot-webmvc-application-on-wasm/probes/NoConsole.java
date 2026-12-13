import java.io.Console;

public class NoConsole {

    public static void main(String[] args) {
        Console console = System.console();
        System.out.println(console == null ? "none" : "terminal " + console.isTerminal() + " " + console.charset());
    }
}
