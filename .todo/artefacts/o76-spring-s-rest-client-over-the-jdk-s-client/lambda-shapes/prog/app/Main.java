package app;

public class Main {

    public static void main(String[] args) {
        for (int asked = 1; asked <= 3; asked++) {
            try {
                System.out.println(asked + " " + geo.Shapes.shape(asked));
            }
            catch (NoClassDefFoundError error) {
                System.out.println(asked + " " + error);
            }
        }
    }
}
