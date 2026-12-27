package am.ik.rontolisp.eval;

import java.util.ArrayList;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.SourceProvenance;
import org.jspecify.annotations.Nullable;

/**
 * Reads the names of the implementation's packages the way a reader does, ahead of the
 * passes of the compile path that match them by their spelling ({@code .kb/packages.md},
 * "The names the passes match"). Those run before the packages are resolved, so a
 * {@code json-parse} in a package that uses {@code rontolisp} and an {@code l:mul} under
 * {@code (:local-nicknames (:l :linalg))} have to reach them as
 * {@code RONTOLISP:JSON-PARSE} and {@code LINALG:MUL}, and a {@code boundp} or an
 * {@code ffi:} the package has for something else must not reach them as the
 * implementation's. Every other token stays as it is spelled, for the resolution.
 * <p>
 * It follows the package directives of the forms it is given, so a package only the run
 * time makes is not known to it, and one a macro makes is once the macro is expanded.
 */
public final class ImplementationNameRead {

	/**
	 * The packages the tokens are read in, from the first form that names one on;
	 * {@code null} until then, every token reading in {@code cl-user}, which uses none of
	 * the libraries' packages.
	 */
	@Nullable private PackageResolver packages;

	/**
	 * Reads a whole program.
	 * @param program the top-level forms
	 * @return the program, the same list when every token of it stays
	 */
	public static List<LispVal> read(List<LispVal> program) {
		if (program.stream().noneMatch(PackageResolver::isReadPackageDirective)) {
			return program;
		}
		ImplementationNameRead read = new ImplementationNameRead();
		List<LispVal> out = new ArrayList<>(program.size());
		boolean changed = false;
		for (LispVal form : program) {
			LispVal named = read.read(form);
			changed |= named != form;
			out.add(named);
			read.follow(named);
		}
		return changed ? out : program;
	}

	/**
	 * Whether a {@code t} or {@code nil} token is {@code cl}'s constant where the read
	 * stands ({@link PackageResolver#readsClTOrNil}).
	 * @param name the token
	 * @return whether it is
	 */
	public boolean readsClTOrNil(String name) {
		PackageResolver read = this.packages;
		return read == null || read.readsClTOrNil(name);
	}

	/**
	 * Follows a top-level form's effect on what the forms after it read as.
	 * @param form the form, as {@link #read(LispVal)} gave it
	 */
	public void follow(LispVal form) {
		if (PackageResolver.isReadPackageDirective(form)) {
			PackageResolver read = this.packages;
			if (read == null) {
				read = new PackageResolver();
				// The forms of one program: a datum two of them share stays shared.
				read.holdDatumCopies();
				this.packages = read;
			}
			read.followReadPackageDirective(form);
		}
	}

	/**
	 * Reads one top-level form where the read stands. A package directive in a
	 * {@code progn} or an {@code eval-when} governs the members after it, which are
	 * top-level forms too.
	 * @param form the form as read
	 * @return the form, itself when every token of it stays
	 */
	public LispVal read(LispVal form) {
		boolean directive = PackageResolver.isReadPackageDirective(form);
		if (directive && form instanceof LispCons cons && cons.car() instanceof LispSymbol op
				&& (isOperator(op, LispNames.PROGN) || isOperator(op, LispNames.EVAL_WHEN))) {
			List<LispVal> parts = cons.toList();
			for (int i = isOperator(op, LispNames.PROGN) ? 1 : 2; i < parts.size(); i++) {
				LispVal member = read(parts.get(i));
				parts.set(i, member);
				follow(member);
			}
			return SourceProvenance.inherit(cons, LispCons.rebuiltList(cons, parts));
		}
		PackageResolver read = this.packages;
		if (read == null) {
			return form;
		}
		LispVal nicknamed = read.readLocalNicknames(form);
		return directive && !read.callsOwnFunction(nicknamed) ? nicknamed : read.readImplementationNames(nicknamed);
	}

	private static boolean isOperator(LispSymbol op, String name) {
		PackageRegistry.QualifiedName qn = op.qualifiedName();
		return name.equals(qn == null ? op.name() : qn.member());
	}

}
