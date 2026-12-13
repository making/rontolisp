package geo;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
public @interface Tag {

    String value() default "tag";

    int[] counts() default { 1, 2 };

    boolean on() default true;

    Class<?> type();
}
