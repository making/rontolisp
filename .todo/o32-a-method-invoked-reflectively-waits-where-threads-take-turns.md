# A method invoked reflectively waits where threads take turns

Difficulty: High

Filed 2026-12-13 from o29 (the Spring Boot probe as a component).

Where threads take turns on one stack -- a Preview 1 module or a component of a program
that starts threads or serves -- a method called through `Method.invoke` is called where
nothing awaits: the member's function is a lambda the lowering wrote for the run time,
wrapped in `%java-now`, and a thread that has to wait in it is refused. A JDK, the
interpreter and the JVM print `waited` for this program; a Preview 1 module prints
`a thread waiting inside a method the run time calls, as a toString() it asks for a text,
is not supported by the experimental Java subset yet` and ends with the status 1:

```java
import java.lang.reflect.Method;

public class Reflected {

    static final Object LOCK = new Object();

    public static String waited(String s) throws InterruptedException {
        synchronized (LOCK) {
            LOCK.wait(1);
        }
        return s;
    }

    public static void main(String[] args) throws Exception {
        Thread other = new Thread(() -> {
        });
        other.start();
        Method method = Reflected.class.getMethod("waited", String.class);
        System.out.println(method.invoke(null, "waited"));
        other.join();
    }

}
```

A turn is such a wait: a loop holding a synchronization action gives its turn once in
1,024 rounds while another thread can go on (`%java-suspending-turn`).

Measured 2026-12-13 on o29's probe as a component (its artefacts' `README.md`): of the
members' functions the program keeps, 171 of methods and 21 of constructors are resumable
and so wrapped; the refusal came under `BeanInstanceSupplier.instantiate` ->
`Method.invoke` of a `@Bean` method once the server's thread could go on. The probe is
past it by beginning to serve where Spring Boot starts its web server (o29, step 2): no
other thread can go on while the beans are made. What stays is every handler method of a
Spring MVC example on a Preview 1 module or a component: `InvocableHandlerMethod.doInvoke`
is a `Method.invoke`, refused where the handler waits, or takes a turn while another
request's thread can go on.

Plan, each measured first:

1. The program above as a `standalone:` case of `java-spec.yaml`, failing on the two wasm
   legs; then a constructor (`Constructor.newInstance`) and a field whose read initializes
   a class another thread is initializing.
2. The member's function as one the analysis knows (`JavaResumable`): the `funcall` of
   `AccessibleObject.use0` and `write0` reaches the members' functions (today
   `JavaLowering.madeCall`: it reaches none of the program's lambdas) and awaits where one
   is resumable; `test0`, the same function asked whether a value is one it can be used
   on, answers at once. What the lowering tells the analysis is keyed by a form's identity
   and the tables over the class objects are rewritten after the lowering
   (`.kb/java-frontend.md`, "Threads", the trap): tell the rewrites, or know the functions
   by their parameters (`%v`, `%a`).
3. The cost before the decision: `Method.invoked` and its callers resumable in every
   program that reflects and takes turns. The corpus's servers on Preview 1 (guestbook,
   mvcfn, the shiori) raw and gzip -9; `JavaLowering.jdkSuspending` is the precedent for
   keeping the arms that can suspend apart from the others.
