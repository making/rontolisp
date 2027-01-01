package am.ik.rontolisp;

/**
 * The form a language without {@code *default-pathname-defaults*} calls a file operator
 * in, {@code (let ((*default-pathname-defaults* #P"")) FORM)}: its file is the one the
 * program names, whatever a Common Lisp caller bound the variable to. A compile takes the
 * binding out again where no caller can bind it ({@code compiler.PathnameDefaults}).
 */
public final class UnmergedPath {

	private UnmergedPath() {
	}

	/**
	 * A file operation that merges no path.
	 * @param operation the operation
	 * @return the form binding the variable around it
	 */
	public static LispVal around(LispVal operation) {
		LispVal empty = new LispInstance(LispLayout.PATHNAME, new LispVal[] { new LispString("") });
		LispVal binding = new LispCons(new LispSymbol(LispNames.DEFAULT_PATHNAME_DEFAULTS_VAR),
				new LispCons(empty, LispNil.INSTANCE));
		return new LispCons(new LispSymbol(LispNames.LET),
				new LispCons(new LispCons(binding, LispNil.INSTANCE), new LispCons(operation, LispNil.INSTANCE)));
	}

	/**
	 * The operation in a form {@link #around} makes.
	 * @param form a form
	 * @return the operation, or {@code form} itself when it is no such form
	 */
	public static LispVal operation(LispVal form) {
		return form instanceof LispCons call && call.car() instanceof LispSymbol head
				&& LispNames.LET.equals(head.name()) && call.cdr() instanceof LispCons rest && bindsToEmpty(rest.car())
				&& rest.cdr() instanceof LispCons body && body.cdr() instanceof LispNil ? body.car() : form;
	}

	// ((*default-pathname-defaults* #P""))
	private static boolean bindsToEmpty(LispVal bindings) {
		return bindings instanceof LispCons one && one.cdr() instanceof LispNil && one.car() instanceof LispCons binding
				&& binding.car() instanceof LispSymbol variable
				&& LispNames.DEFAULT_PATHNAME_DEFAULTS_VAR.equals(variable.name())
				&& binding.cdr() instanceof LispCons value && value.car() instanceof LispInstance pathname
				&& pathname.layout().kind() == LispLayout.Kind.PATHNAME
				&& pathname.slot(0) instanceof LispString namestring && namestring.value().isEmpty();
	}

}
