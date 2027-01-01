package am.ik.rontolisp.eval;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispPackage;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.PackageResolver;
import org.jspecify.annotations.Nullable;

/**
 * What the forms of a {@code .asd} leave in the image it is loaded into beside the
 * systems it defines. Real ASDF loads the systems' sources into that image; a compile
 * path's is a build-time one, so its program is given this instead ({@code .kb/asdf.md},
 * "What a {@code .asd} leaves the sources").
 *
 * @param features the features the file pushed onto {@code *features*}, oldest first,
 * without the leading colon
 * @param packages the packages it made, by name
 */
public record AsdContribution(List<String> features, List<MadePackage> packages) {

	/**
	 * The definitions of a variable, which a program gets with its value in the image.
	 */
	private static final Set<String> VARIABLE_DEFINERS = Set.of(LispNames.DEFVAR, LispNames.DEFPARAMETER,
			LispNames.DEFCONSTANT);

	/** The other definitions, which a program makes as the file does. */
	private static final Set<String> DEFINERS = Set.of(LispNames.DEFUN, LispNames.DEFMACRO, LispNames.DEFGENERIC,
			LispNames.DEFCLASS, LispNames.DEFSTRUCT, LispNames.DEFTYPE, LispNames.DEFINE_CONDITION,
			LispNames.DEFINE_COMPILER_MACRO, LispNames.DEFINE_MODIFY_MACRO, LispNames.DEFINE_SETF_EXPANDER,
			LispNames.DEFINE_SYMBOL_MACRO, LispNames.DEFSETF, LispNames.DECLAIM);

	private static final Set<String> PACKAGE_MAKERS = Set.of(LispNames.DEFPACKAGE, LispNames.DEFINE_PACKAGE,
			LispNames.MAKE_PACKAGE);

	/**
	 * A package a {@code .asd} made.
	 *
	 * @param asdPath the file
	 * @param names its name and nicknames
	 * @param definition the {@code defpackage} that makes it as the file left it
	 * @param forms the definitions the file's top-level forms made in it, each behind the
	 * {@code in-package} it is read in
	 */
	public record MadePackage(String asdPath, List<String> names, LispVal definition, List<LispVal> forms) {

		/**
		 * Whether a form makes the package itself.
		 * @param form the form
		 * @return whether it holds a definition of it
		 */
		public boolean isMadeBy(LispVal form) {
			return LispTrees.anyDatumNode(form,
					node -> node instanceof LispCons cons && isOperatorOf(cons, PACKAGE_MAKERS)
							&& cons.cdr() instanceof LispCons arguments
							&& LispTrees.anyDatumNode(arguments.car(), name -> this.names.contains(packageName(name))));
		}

	}

	/**
	 * The name a node of a form spells where a package's may stand: a symbol's qualifier,
	 * an unqualified symbol's own name, a string's text.
	 * @param node the node
	 * @return the name, or the empty string for a node that spells none
	 */
	public static String packageName(LispVal node) {
		if (node instanceof LispString string) {
			return string.value();
		}
		if (!(node instanceof LispSymbol symbol)) {
			return "";
		}
		PackageRegistry.QualifiedName qualified = symbol.qualifiedName();
		return qualified == null ? symbol.memberName() : qualified.pkg();
	}

	private static boolean isOperatorOf(LispCons form, Set<String> operators) {
		return form.car() instanceof LispSymbol operator && operators.contains(operator.unqualifiedName());
	}

	/**
	 * Follows the load of one {@code .asd} into a compile path's build image, for what it
	 * leaves there.
	 */
	static final class Recorder {

		/**
		 * A definition a top-level form of the file made.
		 *
		 * @param form the form
		 * @param readIn the package it was read in
		 * @param variable the variable it defines, or {@code null} for another definition
		 */
		private record Definition(LispCons form, String readIn, @Nullable LispSymbol variable) {
		}

		private final LispEvaluator image;

		private final String asdPath;

		/** The packages the file did not make. */
		private final Set<String> others;

		private final List<Definition> definitions = new ArrayList<>();

		Recorder(LispEvaluator image, String asdPath) {
			this.image = image;
			this.asdPath = asdPath;
			this.others = new HashSet<>(packages().packageRecords().keySet());
		}

		private PackageResolver packages() {
			return this.image.packageResolver();
		}

		/** Takes a top-level form the image has evaluated. */
		void evaluated(LispVal form) {
			if (!(form instanceof LispCons cons) || !cons.isProperList()) {
				return;
			}
			if (isOperatorOf(cons, VARIABLE_DEFINERS)) {
				LispVal name = this.image.eval(list(List.of(cl(LispNames.QUOTE), cons.toList().get(1))));
				this.definitions.add(new Definition(cons, packages().currentPackageName(), (LispSymbol) name));
			}
			else if (isOperatorOf(cons, DEFINERS)) {
				this.definitions.add(new Definition(cons, packages().currentPackageName(), null));
			}
		}

		/**
		 * Runs the load of a system the file asks for, whose packages are not the file's.
		 */
		void loading(Runnable load) {
			Set<String> before = packages().packageRecords().keySet();
			try {
				load.run();
			}
			finally {
				Set<String> after = new HashSet<>(packages().packageRecords().keySet());
				after.removeAll(before);
				this.others.addAll(after);
			}
		}

		/**
		 * What the file leaves.
		 * @param features the features it pushed, oldest first
		 */
		AsdContribution contribution(List<LispVal> features) {
			List<MadePackage> made = new ArrayList<>();
			new TreeMap<>(packages().packageRecords()).forEach((name, pkg) -> {
				if (!this.others.contains(name) && !PackageRegistry.isBuiltinPackageName(name)) {
					made.add(madePackage(pkg));
				}
			});
			return new AsdContribution(features.stream()
				.filter(feature -> feature instanceof LispSymbol symbol && symbol.isKeyword())
				.map(feature -> ((LispSymbol) feature).memberName())
				.toList(), List.copyOf(made));
		}

		private MadePackage madePackage(LispPackage pkg) {
			List<String> nicknames = packages().runtimePackageNicknames(pkg.name());
			List<String> names = new ArrayList<>(List.of(pkg.name()));
			names.addAll(nicknames);
			List<LispVal> forms = new ArrayList<>();
			for (Definition definition : this.definitions) {
				LispSymbol variable = definition.variable();
				PackageRegistry.QualifiedName home = variable == null ? null : variable.qualifiedName();
				if (!pkg.name().equals(home == null ? definition.readIn() : home.pkg())) {
					continue;
				}
				LispVal value = variable == null ? null : this.image.currentSpecialValue(variable.name());
				if (variable == null || value == null || !ReadTimeImage.isCompilable(value)) {
					forms.add(inPackage(definition.readIn()));
					forms.add(definition.form());
					continue;
				}
				// The image spells the symbols of a value as cl-user reads them.
				forms.add(inPackage(LispNames.CL_USER_PKG));
				List<LispVal> items = new ArrayList<>(definition.form().toList());
				items.set(0, cl(((LispSymbol) items.get(0)).unqualifiedName()));
				items.set(1, variable);
				items.set(2, list(List.of(cl(LispNames.QUOTE), value)));
				forms.add(list(items));
			}
			return new MadePackage(this.asdPath, List.copyOf(names), definition(pkg, nicknames), List.copyOf(forms));
		}

		private static LispVal definition(LispPackage pkg, List<String> nicknames) {
			List<LispVal> clauses = new ArrayList<>(List.of(cl(LispNames.DEFPACKAGE), new LispString(pkg.name())));
			clauses.add(clause(LispNames.USE_KEYWORD, pkg.useList()));
			clauses.add(clause(LispNames.NICKNAMES_KEYWORD, nicknames));
			Set<String> shadowed = new TreeSet<>(pkg.shadows());
			shadowed.removeAll(pkg.imports().keySet());
			clauses.add(clause(":SHADOW", shadowed));
			new TreeMap<>(pkg.imports()).forEach((member, home) -> clauses
				.add(clause(pkg.shadows().contains(member) ? ":SHADOWING-IMPORT-FROM" : LispNames.IMPORT_FROM_KEYWORD,
						List.of(home, member))));
			clauses.add(clause(LispNames.EXPORT_KEYWORD, new TreeSet<>(pkg.externals())));
			return list(clauses);
		}

		private static LispVal clause(String keyword, Iterable<String> names) {
			List<LispVal> clause = new ArrayList<>(List.of(new LispSymbol(keyword)));
			names.forEach(name -> clause.add(new LispString(name)));
			return list(clause);
		}

		private static LispVal inPackage(String name) {
			return list(List.of(cl(LispNames.IN_PACKAGE), new LispString(name)));
		}

		private static LispSymbol cl(String member) {
			return new LispSymbol(PackageRegistry.qualify(LispNames.CL_PKG, member));
		}

		private static LispVal list(List<LispVal> items) {
			LispVal list = LispNil.INSTANCE;
			for (int i = items.size() - 1; i >= 0; i--) {
				list = new LispCons(items.get(i), list);
			}
			return list;
		}

	}

}
