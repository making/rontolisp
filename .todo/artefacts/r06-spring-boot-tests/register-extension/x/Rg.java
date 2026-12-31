package x;

import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.*;

class Rg {
    static void p(String s) { System.out.println("  " + s); }

    static class Any implements BeforeAllCallback, AfterAllCallback, BeforeEachCallback, AfterEachCallback, TestInstancePostProcessor, TestInstancePreConstructCallback, TestInstancePreDestroyCallback, BeforeTestExecutionCallback, AfterTestExecutionCallback, ExecutionCondition, TestWatcher {
        final String name;
        Any(String name) { this.name = name; p("new " + name); }
        void go(String w, ExtensionContext c) { p(name + "." + w); }
        @Override public void beforeAll(ExtensionContext c) { go("beforeAll", c); }
        @Override public void afterAll(ExtensionContext c) { go("afterAll", c); }
        @Override public void beforeEach(ExtensionContext c) { go("beforeEach", c); }
        @Override public void afterEach(ExtensionContext c) { go("afterEach", c); }
        @Override public void preConstructTestInstance(TestInstanceFactoryContext f, ExtensionContext c) { go("preConstruct", c); }
        @Override public void postProcessTestInstance(Object o, ExtensionContext c) { go("postProcess", c); }
        @Override public void preDestroyTestInstance(ExtensionContext c) { go("preDestroy", c); }
        @Override public void beforeTestExecution(ExtensionContext c) { go("beforeExec", c); }
        @Override public void afterTestExecution(ExtensionContext c) { go("afterExec", c); }
        @Override public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext c) { go("condition", c); return ConditionEvaluationResult.enabled(""); }
        @Override public void testSuccessful(ExtensionContext c) { go("successful", c); }
    }
    static class E1 extends Any { E1() { super("E1"); } }
    static class E2 extends Any { E2() { super("E2"); } }
    static class E3 extends Any { E3() { super("E3"); } }
}

class RBase {
    @RegisterExtension static Rg.Any baseStatic = new Rg.Any("baseStatic");
    @RegisterExtension Rg.Any baseField = new Rg.Any("baseField");
}

@ExtendWith(Rg.E1.class)
class R1 extends RBase {
    @RegisterExtension @org.junit.jupiter.api.Order(2) static Rg.Any second = new Rg.Any("static2");
    @RegisterExtension @org.junit.jupiter.api.Order(1) static Rg.Any first = new Rg.Any("static1");
    @RegisterExtension @org.junit.jupiter.api.Order(2) private Rg.Any two = new Rg.Any("field2");
    @RegisterExtension @org.junit.jupiter.api.Order(1) private final Rg.Any one = new Rg.Any("field1");
    R1() { Rg.p("R1()"); }
    @ExtendWith(Rg.E2.class) @Test void a() { Rg.p("a"); }
}
class R2 {
    @RegisterExtension static Rg.Any none = null;
    @Test void a() { Rg.p("a"); }
}
class R3 {
    @RegisterExtension Rg.Any none = null;
    @Test void a() { Rg.p("a"); }
}
class R4 {
    @RegisterExtension Rg.Any zz = new Rg.Any("zz");
    @RegisterExtension Rg.Any aa = new Rg.Any("aa");
    @RegisterExtension Rg.Any mm = new Rg.Any("mm");
    @RegisterExtension Rg.Any b = new Rg.Any("b");
    @ExtendWith(Rg.E3.class) int withField;
    @Test void a() { Rg.p("a"); }
}
class R5 {
    @RegisterExtension Rg.Any outer = new Rg.Any("outer");
    @RegisterExtension static Rg.Any outerStatic = new Rg.Any("outerStatic");
    @Nested class In {
        @RegisterExtension Rg.Any inner = new Rg.Any("inner");
        @Test void a() { Rg.p("a"); }
    }
}
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class R6 {
    @RegisterExtension Rg.Any field = new Rg.Any("field");
    @BeforeAll void all() { Rg.p("@BeforeAll"); }
    @Test void a() { Rg.p("a"); }
    @Test void b() { Rg.p("b"); }
}
class R7 {
    static class Text implements ParameterResolver { 
        @Override public boolean supportsParameter(ParameterContext p, ExtensionContext c) { return p.getParameter().getType() == String.class; }
        @Override public Object resolveParameter(ParameterContext p, ExtensionContext c) { return "text " + p.isAnnotated(ExtendWith.class); }
    }
    @Test void a(@ExtendWith(Text.class) String t) { Rg.p("a " + t); }
    @Test void b(TestInfo i) { Rg.p("b"); }
}
