package am.ik.rontolisp.macro;

import java.util.Set;

import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * The program's own macros as the compiled {@code eval} can run them
 * ({@code .kb/eval-runtime.md}, "A macro of the program"): each is a definition
 * {@code (row args env)} answering the form its call expands to, built only for a macro
 * the program's evaluated forms can name.
 */
public interface UserMacroRows {

	/** No macro. */
	UserMacroRows NONE = new UserMacroRows() {
		@Override
		public Set<String> names() {
			return Set.of();
		}

		@Override
		public Set<String> programNames() {
			return Set.of();
		}

		@Override
		public @Nullable LispVal row(String name, String rowName) {
			return null;
		}

		@Override
		public int tailAfter(String name) {
			return -1;
		}

		@Override
		public LispVal trailing(LispVal form) {
			return form;
		}
	};

	/**
	 * The macros the program defined at its top level, as the compile path spells them (a
	 * name outside {@code cl-user} qualified), the libraries' included.
	 * @return the names
	 */
	Set<String> names();

	/**
	 * The macros the program defined outside any spliced system: those a form read at run
	 * time may name.
	 * @return the names
	 */
	Set<String> programNames();

	/**
	 * The definition holding a macro's row.
	 * @param name a name {@link #names} holds
	 * @param rowName the name to define
	 * @return {@code (defun rowName (args env) ...)}, its body expanded as the program's
	 * are, or null when the macro cannot be made into one
	 */
	@Nullable LispVal row(String name, String rowName);

	/**
	 * How many arguments a dotted call of a macro has ahead of the tail the macro takes.
	 * @param name a name {@link #names} holds
	 * @return the fewest, or -1 for a macro that takes no tail
	 */
	int tailAfter(String name);

	/**
	 * A form the compiler's own passes wrote, spelled to stand after the program: its
	 * bare names are those of {@code cl} and {@code cl-user}, and the package the program
	 * ends in may read them as others.
	 * @param form the form
	 * @return the form as it is to be emitted
	 */
	LispVal trailing(LispVal form);

}
