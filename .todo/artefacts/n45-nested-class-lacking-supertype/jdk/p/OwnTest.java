package p;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

// A run of the project's own AssertJ, read from its sources jar: what passes, what each
// failing check says and the class of what it throws.
class OwnTest {

    @Test
    void passes() {
        assertThat(1 + 1).isEqualTo(2);
        assertThat("abc").startsWith("a").contains("b").hasSize(3);
        assertThat(List.of(1, 2, 3)).containsExactly(1, 2, 3).doesNotContain(4);
        assertThat(Map.of("k", 1)).containsEntry("k", 1);
        assertThat(Optional.of("v")).contains("v");
        assertThat(0.1 + 0.2).isCloseTo(0.3, within(1e-9));
        assertThat(new int[] { 1, 2 }).contains(2);
        assertThat((Object) "s").isInstanceOf(String.class);
        assertThatThrownBy(() -> Integer.parseInt("x")).isInstanceOf(NumberFormatException.class)
            .hasMessageContaining("x");
        assertThat(List.of("a", "bb")).extracting(String::length).containsExactly(1, 2);
    }

    @Test
    void a1isEqualTo() {
        assertThat(1).isEqualTo(2);
    }

    @Test
    void a2isEqualToText() {
        assertThat("a").as("the text").isEqualTo("b");
    }

    @Test
    void a3contains() {
        assertThat("abc").contains("x");
    }

    @Test
    void a4containsExactly() {
        assertThat(List.of(1)).containsExactly(2);
    }

    @Test
    void a5isNull() {
        assertThat("a").isNull();
    }

    @Test
    void a6hasSize() {
        assertThat(List.of(1)).hasSize(2);
    }

    @Test
    void a7containsEntry() {
        assertThat(Map.of("k", 1)).containsEntry("k", 2);
    }

    @Test
    void a8isCloseTo() {
        assertThat(1.0).isCloseTo(2.0, within(0.5));
    }

    @Test
    void a9isInstanceOf() {
        assertThat((Object) "s").isInstanceOf(Integer.class);
    }

    @Test
    void b1thrownBy() {
        assertThatThrownBy(() -> {
        }).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void b4isEmpty() {
        assertThat(Optional.of(1)).isEmpty();
    }

    @Test
    void b5isTrue() {
        assertThat(false).isTrue();
    }

    @Test
    void b6satisfies() {
        assertThat("abc").satisfies(s -> assertThat(s).hasSize(1), s -> assertThat(s).startsWith("x"));
    }

    @Test
    void b7containsEntries() {
        assertThat(Map.of("k", 1)).containsExactly(entry("j", 1));
    }

    @Test
    void z0classes() throws Throwable {
        OwnTest t = new OwnTest();
        Executable[] checks = { t::a1isEqualTo, t::a2isEqualToText, t::a3contains, t::a4containsExactly, t::a5isNull,
                t::a6hasSize, t::a7containsEntry, t::a8isCloseTo, t::a9isInstanceOf, t::b1thrownBy, t::b4isEmpty,
                t::b5isTrue, t::b6satisfies, t::b7containsEntries };
        for (int i = 0; i < checks.length; i++) {
            try {
                checks[i].execute();
                System.out.println(i + " passed");
            }
            catch (Throwable thrown) {
                System.out.println(i + " " + thrown.getClass().getName());
            }
        }
    }

}
