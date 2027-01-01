package am.ik.rontolisp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PackageResolverTest {

	private static String resolve(PackageResolver resolver, String src) {
		// Read as source is read: a t or nil token in the package resolving it.
		LispReader.ReadPrefix read = LispReader.readPrefixIn(src, Features.INTERPRETER, false, null,
				resolver::readsClTOrNil);
		if (read.error() != null) {
			throw read.error();
		}
		return resolver.resolve(read.forms().getFirst()).print();
	}

	private static String resolve(String src) {
		return resolve(new PackageResolver(), src);
	}

	@Test
	void pipeAndBackslashEscapedSymbolsSurviveCanonicalization() {
		// postmodern exports symbol names starting with an escaped "!" and s-sql
		// dispatches on pipe-escaped keywords, including the empty-name one. The
		// resolver must leave every escaped spelling alone: an escaped character keeps
		// its case and is never treated as a package marker.
		assertThat(resolvedSymbol(":|a b|").name()).isEqualTo(":a b");
		assertThat(resolvedSymbol("|foo bar|").name()).isEqualTo("foo bar");
		assertThat(resolvedSymbol(":||").name()).isEqualTo(":");
		assertThat(resolvedSymbol(":|\\||").name()).isEqualTo(":|");
		assertThat(resolvedSymbol("\\!dao-def").name()).isEqualTo("!DAO-DEF");
		assertThat(resolvedSymbol("\\!index").name()).isEqualTo("!INDEX");
		// and a defun of such a name resolves its head the same way
		assertThat(resolve("(defun \\!index (x) x)")).isEqualTo("(DEFUN !INDEX (X) X)");
	}

	private static LispSymbol resolvedSymbol(String src) {
		return (LispSymbol) new PackageResolver().resolve(LispReader.readFromString(src));
	}

	@Test
	void clQualifiedSymbolNormalizesToBare() {
		assertThat(resolve("(cl:car x)")).isEqualTo("(CAR X)");
	}

	@Test
	void clUserSingleColonIsRejectedBecauseNothingIsExported() {
		// cl-user exports nothing, like the Common Lisp COMMON-LISP-USER package.
		assertThatThrownBy(() -> resolve("cl-user:foo")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("The symbol FOO is not external in the CL-USER package")
			.hasMessageContaining("use CL-USER::FOO");
	}

	@Test
	void clUserDoubleColonNormalizesToBare() {
		assertThat(resolve("cl-user::foo")).isEqualTo("FOO");
	}

	@Test
	void clDoubleColonNormalizesToBare() {
		assertThat(resolve("(cl::car x)")).isEqualTo("(CAR X)");
	}

	@Test
	void clCarCdrCompositionIsExternal() {
		assertThat(resolve("(cl:cadr x)")).isEqualTo("(CADR X)");
	}

	@Test
	void clInternalHelperRequiresDoubleColon() {
		assertThatThrownBy(() -> resolve("(cl:%remf-tail x y)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("The symbol %REMF-TAIL is not external in the CL package")
			.hasMessageContaining("use CL::%REMF-TAIL");
		assertThat(resolve("(cl::%remf-tail x y)")).isEqualTo("(%REMF-TAIL X Y)");
	}

	@Test
	void rontolispInternalSingleColonIsRejected() {
		assertThatThrownBy(() -> resolve("(rontolisp:%json-parse s nil)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("The symbol %JSON-PARSE is not external in the RONTOLISP package")
			.hasMessageContaining("use RONTOLISP::%JSON-PARSE");
	}

	@Test
	void rontolispInternalDoubleColonIsKept() {
		assertThat(resolve("(rontolisp::%json-parse s nil)")).isEqualTo("(RONTOLISP::%JSON-PARSE S NIL)");
	}

	@Test
	void rontolispExternalDoubleColonNormalizesToSingleColon() {
		assertThat(resolve("(rontolisp::version)")).isEqualTo("(RONTOLISP:VERSION)");
	}

	@Test
	void unqualifiedInternalInRontolispCanonicalizesToDoubleColon() {
		// An unregistered (user-defined) symbol is internal to its package, so the
		// canonical spelling uses the double colon.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(in-package :rontolisp)");
		assertThat(resolve(resolver, "(%my-helper x)")).isEqualTo("(RONTOLISP::%MY-HELPER RONTOLISP::X)");
	}

	@Test
	void clVisibleSymbolsStayBareInClUser() {
		assertThat(resolve("(if a b c)")).isEqualTo("(IF A B C)");
	}

	@Test
	void unqualifiedVersionInRontolispBecomesQualified() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(in-package :rontolisp)");
		assertThat(resolve(resolver, "(version)")).isEqualTo("(RONTOLISP:VERSION)");
	}

	@Test
	void rontolispVersionQualifiedIsKept() {
		assertThat(resolve("(RONTOLISP:VERSION)")).isEqualTo("(RONTOLISP:VERSION)");
	}

	@Test
	void wasmExportQualifiedIsKeptWithQuotedDatumAndKeywords() {
		assertThat(resolve("(rontolisp:wasm-export 'fact :params '(:int) :returns :int)"))
			.isEqualTo("(RONTOLISP:WASM-EXPORT 'FACT :PARAMS '(:INT) :RETURNS :INT)");
	}

	@Test
	void wasmImportQuotedNameResolvesInCurrentPackage() {
		// The quoted name of a wasm-import directive is a function name, not inert
		// data: inside a user package it must resolve like a defun name so call
		// sites (canonicalized to pkg:name) find the synthetic defun.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :gl (:use :cl) (:export :create-shader))");
		resolve(resolver, "(in-package :gl)");
		assertThat(resolve(resolver,
				"(RONTOLISP:WASM-IMPORT 'create-shader :from \"gl\" :as \"createShader\" :params '(:int) :returns :int)"))
			.isEqualTo("(RONTOLISP:WASM-IMPORT 'GL:CREATE-SHADER :FROM \"gl\" :AS \"createShader\""
					+ " :PARAMS '(:INT) :RETURNS :INT)");
		// An unexported name is internal to the package.
		assertThat(resolve(resolver, "(RONTOLISP:WASM-IMPORT 'fail :from \"ui\" :params '(:string) :returns :void)"))
			.isEqualTo("(RONTOLISP:WASM-IMPORT 'GL::FAIL :FROM \"ui\" :PARAMS '(:STRING) :RETURNS :VOID)");
	}

	@Test
	void wasmImportQualifiedQuotedNameIsAFixedPoint() {
		// An explicitly qualified name (the pre-resolution workaround spelling)
		// re-resolves to itself, from any current package.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :gl (:use :cl) (:export :create-shader))");
		assertThat(resolve(resolver, "(rontolisp:wasm-import 'gl:create-shader :params '(:int) :returns :int)"))
			.isEqualTo("(RONTOLISP:WASM-IMPORT 'GL:CREATE-SHADER :PARAMS '(:INT) :RETURNS :INT)");
	}

	@Test
	void wasmExportQuotedNameResolvesInCurrentPackage() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :gl (:use :cl) (:export :frame))");
		resolve(resolver, "(in-package :gl)");
		assertThat(resolve(resolver, "(rontolisp:wasm-export 'frame :as \"frame\" :params '(:float))"))
			.isEqualTo("(RONTOLISP:WASM-EXPORT 'GL:FRAME :AS \"frame\" :PARAMS '(:FLOAT))");
	}

	@Test
	void wasmExportQuotedSymbolAliasIsLeftUntouched() {
		// The :as value may leniently be a quoted symbol naming the WASM export
		// field; it is host-facing data, not a package-scoped symbol.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :gl (:use :cl) (:export :frame))");
		resolve(resolver, "(in-package :gl)");
		assertThat(resolve(resolver, "(rontolisp:wasm-export 'frame :as 'tick :params '(:float))"))
			.isEqualTo("(RONTOLISP:WASM-EXPORT 'GL:FRAME :AS 'TICK :PARAMS '(:FLOAT))");
		assertThat(resolve(resolver, "(rontolisp:wasm-export 'frame :as #(tick))"))
			.isEqualTo("(RONTOLISP:WASM-EXPORT 'GL:FRAME :AS #(TICK))");
	}

	@Test
	void packageVarStaysARuntimeVariableRead() {
		// *package* is a genuine dynamic variable read when the form RUNS -- never
		// folded to the package this pass has current (the model before 2026-08-15
		// resolved it to 'CL-USER); the quoted spelling is the same symbol.
		assertThat(resolve("*package*")).isEqualTo("*PACKAGE*");
		assertThat(resolve("(cl:car cl:*package*)")).isEqualTo("(CAR *PACKAGE*)");
		assertThat(resolve("'*package*")).isEqualTo("'*PACKAGE*");
	}

	@Test
	void inPackageAcceptsKeywordAndBareSymbolAndAssignsTheRuntimeVariable() {
		// The directive is consumed here, and leaves the run-time assignment in its
		// place so a defun reading *package* at CALL time sees the switch.
		assertThat(resolve("(in-package :rontolisp)")).isEqualTo("(SETQ *PACKAGE* :RONTOLISP)");
		assertThat(resolve("(in-package rontolisp)")).isEqualTo("(SETQ *PACKAGE* :RONTOLISP)");
		// KEYWORD is no registration, but a package a file can be in.
		PackageResolver keyword = new PackageResolver();
		assertThat(resolve(keyword, "(in-package :keyword)")).isEqualTo("(SETQ *PACKAGE* :KEYWORD)");
		assertThat(resolve(keyword, "(cl:list foo :foo)")).isEqualTo("(LIST :FOO :FOO)");
	}

	@Test
	void popPackageMarkerRestoresTheRuntimeVariableToo() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :loaded (:use :cl))");
		assertThat(resolve(resolver, "(%push-package)")).isEqualTo("'CL-USER");
		assertThat(resolve(resolver, "(in-package :loaded)")).isEqualTo("(SETQ *PACKAGE* :LOADED)");
		assertThat(resolve(resolver, "(%pop-package)")).isEqualTo("(SETQ *PACKAGE* :CL-USER)");
		assertThat(resolve(resolver, "(f x)")).isEqualTo("(F X)");
	}

	@Test
	void quoteDatumInClUserKeepsBareNames() {
		// Quoted data resolves like any other symbol position; in cl-user (which uses cl
		// and whose own canonical spelling is bare) that is the identity.
		assertThat(resolve("'(car x if)")).isEqualTo("'(CAR X IF)");
	}

	// Data position is more permissive than code position: the same two names are an
	// error to CALL in a package that does not use cl (the test below), but reading them
	// quoted just interns them in that package, as Common Lisp's reader does.
	@Test
	void aStandardNameReadInAPackageUsingNoClIsItsOwnWhereverItStands() {
		// This pass runs ahead of the expansion that tells a call from a binding or a
		// loop keyword, so none of the positions is special: every one is the reader
		// interning in the current package, the undefined call (.kb/packages.md)
		// included.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(in-package :rontolisp)");
		assertThat(resolve(resolver, "'(car x)")).isEqualTo("'(RONTOLISP::CAR RONTOLISP::X)");
		assertThat(resolve(resolver, "(car x)")).isEqualTo("(RONTOLISP::CAR RONTOLISP::X)");
		assertThat(resolve(resolver, "*package*")).isEqualTo("RONTOLISP::*PACKAGE*");
		assertThat(resolve(resolver, "(cl:let ((car 1)) car)")).isEqualTo("(LET ((RONTOLISP::CAR 1)) RONTOLISP::CAR)");
		assertThat(resolve(resolver, "(cl:defun second (first) first)"))
			.isEqualTo("(DEFUN RONTOLISP::SECOND (RONTOLISP::FIRST) RONTOLISP::FIRST)");
		assertThat(resolve(resolver, "(cl:loop while x)")).isEqualTo("(LOOP RONTOLISP::WHILE RONTOLISP::X)");
		// t and nil too, where nothing makes cl's accessible; () and cl:nil are cl's.
		assertThat(resolve(resolver, "'(t nil cl:nil cl:t ())")).isEqualTo("'(RONTOLISP::T RONTOLISP::NIL NIL T NIL)");
		assertThat(resolve(resolver, "(cl:let ((t 1)) t)")).isEqualTo("(LET ((RONTOLISP::T 1)) RONTOLISP::T)");
		// quote is no exception, at the head of a form either: the operator is cl's
		// symbol, which the reader writes for 'x.
		assertThat(resolve(resolver, "(cl:let ((quote 1)) quote)"))
			.isEqualTo("(LET ((RONTOLISP::QUOTE 1)) RONTOLISP::QUOTE)");
		assertThat(resolve(resolver, "(cl:list 'quote 'cl:quote '(quote x) ''x (quote x) (cl:quote x) `(quote ,x))"))
			.isEqualTo("(LIST 'RONTOLISP::QUOTE 'QUOTE '(RONTOLISP::QUOTE RONTOLISP::X) ''RONTOLISP::X"
					+ " (RONTOLISP::QUOTE RONTOLISP::X) 'RONTOLISP::X (LIST 'RONTOLISP::QUOTE RONTOLISP::X))");
		// What makes cl's t or nil accessible, spelled with a qualifier too: a use of cl
		// (cl-user::nil, a cl-using package's), an import, a re-export; a shadow or
		// another
		// package's export names that one.
		PackageResolver cl = new PackageResolver();
		resolve(cl, "(defpackage :tn-shadow (:use :cl) (:shadow #:t))");
		resolve(cl, "(defpackage :tn-own (:use) (:export #:nil))");
		resolve(cl, "(defpackage :tn-heir (:use :tn-own) (:import-from :cl #:t))");
		resolve(cl, "(defpackage :tn-cl (:use :cl) (:export #:nil))");
		resolve(cl, "(defpackage :tn-reheir (:use :tn-cl))");
		assertThat(resolve(cl, "'(cl-user::nil tn-shadow::nil tn-shadow::t tn-heir::t tn-heir::nil tn-cl:nil)"))
			.isEqualTo("'(NIL NIL TN-SHADOW::T T TN-OWN:NIL NIL)");
		resolve(cl, "(in-package :tn-heir)");
		assertThat(resolve(cl, "'(t nil)")).isEqualTo("'(T TN-OWN:NIL)");
		resolve(cl, "(cl:in-package :tn-reheir)");
		assertThat(resolve(cl, "'(t nil)")).isEqualTo("'(TN-REHEIR::T NIL)");
	}

	@Test
	void theCompilePathsReadKnowsTheLiteralPackagesAheadOfAToken() {
		// LoadInliner's read reads a form before the forms ahead of it ran: what it
		// follows
		// of them decides a t or nil token, and a package it has no definition of reads
		// cl's, as every pass took them (.kb/packages.md).
		PackageResolver read = new PackageResolver();
		for (String directive : List.of("(defpackage :rd-nocl (:use))",
				"(eval-when (:execute) (in-package :rd-nocl))")) {
			read.followReadPackageDirective(LispReader.readFromString(directive));
		}
		assertThat(read.readsClTOrNil("NIL")).isFalse();
		read.followReadPackageDirective(LispReader.readFromString("(cl:in-package :rd-a-macros)"));
		assertThat(read.readsClTOrNil("T")).isTrue();
		for (String directive : List.of("(cl:defpackage :rd-heir (:use :rd-unseen))", "(cl:in-package :rd-heir)")) {
			read.followReadPackageDirective(LispReader.readFromString(directive));
		}
		assertThat(read.readsClTOrNil("NIL")).isTrue();
		assertThat(PackageResolver.isReadPackageDirective(LispReader.readFromString("(progn (defun f () nil))")))
			.isFalse();
		// The names of a library's package, and a standard name the package has for
		// something else, are told too: what the passes ahead of the resolution match.
		// Any other token stays as spelled, a used package nobody defined yet or not.
		read.followReadPackageDirective(LispReader.readFromString("(cl:in-package :cl-user)"));
		read.followReadPackageDirective(LispReader.readFromString("""
				(defpackage :rd-lib (:use :cl :rontolisp :rd-unseen) (:import-from :rd-unseen #:x)
				  (:shadow #:boundp #:url-encode) (:export #:json-parse) (:local-nicknames (:l :linalg)))"""));
		LispVal named = LispReader
			.readFromString("(f rd-lib:json-parse rd-lib::boundp json-parse 'car \"json-parse\")");
		assertThat(read.readImplementationNames(named).print())
			.isEqualTo("(F RONTOLISP:JSON-PARSE RD-LIB::BOUNDP JSON-PARSE 'CAR \"json-parse\")");
		read.followReadPackageDirective(LispReader.readFromString("(in-package :rd-lib)"));
		assertThat(read.readImplementationNames(LispReader.readFromString(
				"(let ((json-parse x)) (boundp 'json-parse) (url-encode t #'json-stringify cl:boundp uiop:getenv))"))
			.print())
			.isEqualTo("(LET ((RONTOLISP:JSON-PARSE X)) (RD-LIB::BOUNDP 'RONTOLISP:JSON-PARSE) (URL-ENCODE T"
					+ " #'RONTOLISP:JSON-STRINGIFY CL:BOUNDP UIOP:GETENV))");
		LispVal unnamed = LispReader.readFromString("(defun f (x) (quote (a . b)) (cl:quote y) (car x))");
		assertThat(read.readImplementationNames(unnamed)).isSameAs(unnamed);
		read.followReadPackageDirective(LispReader.readFromString("(shadow '(#:json-stringify #:car))"));
		assertThat(read.readImplementationNames(LispReader.readFromString("(car (json-stringify json-parse))")).print())
			.isEqualTo("(RD-LIB::CAR (JSON-STRINGIFY RONTOLISP:JSON-PARSE))");
	}

	@Test
	void aDatumKeepsItsBareSymbolsAndItsDirectivesTakeEffect() {
		// What eval and compile are handed has been read: a bare symbol is cl's or
		// cl-user's under any current package, not a token for that package to read.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :dnc (:use))");
		resolve(resolver, "(defpackage :dsh (:use :cl) (:shadow #:car))");
		resolve(resolver, "(in-package :dnc)");
		assertThat(resolver.resolveDatum(LispReader.readFromString("(car '(mine dnc::x))")).print())
			.isEqualTo("(CAR '(MINE DNC::X))");
		resolver.resolveDatum(LispReader.readFromString("(in-package :dsh)"));
		assertThat(resolver.currentPackageName()).isEqualTo("DSH");
		assertThat(resolver.resolveDatum(LispReader.readFromString("(car x)")).print()).isEqualTo("(CAR X)");
		assertThat(resolve(resolver, "(car x)")).isEqualTo("(DSH::CAR DSH::X)");
	}

	@Test
	void inPackageUnknownPackageIsRejected() {
		assertThatThrownBy(() -> resolve("(in-package foo)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("No such package: FOO");
	}

	@Test
	void gensymStyleSymbolIsNotPackageQualified() {
		// A gensym-generated "#:g1" contains a colon but must not be parsed as the
		// package "#"; it stays a plain user symbol (expanded macro bodies reach the
		// resolver on the compile path).
		assertThat(resolve("(let ((#:g1 1)) #:g1)")).isEqualTo("(LET ((#:G1 1)) #:G1)");
	}

	@Test
	void jsonLibraryFormsAreAResolverFixedPoint() {
		// JsonLibrary splices its forms into programs both before resolution (the
		// compile-path pre-pass) and after it (the interpreter's lazy load), which is
		// only sound while json.lisp and the wrappers are written in canonical shape:
		// resolving them must be a no-op.
		PackageResolver resolver = new PackageResolver();
		for (LispVal form : am.ik.rontolisp.eval.JsonLibrary.forms()) {
			assertThat(resolver.resolve(form).print()).isEqualTo(form.print());
		}
	}

	@Test
	void torchLibraryFormsAreAResolverFixedPoint() {
		// TorchLibrary splices its forms both before resolution (the compile-path
		// pre-pass) and after it (the interpreter's lazy load), which is only sound
		// while torch.lisp is written in canonical shape: resolving it must be a
		// no-op.
		PackageResolver resolver = new PackageResolver();
		for (LispVal form : am.ik.rontolisp.eval.TorchLibrary.forms()) {
			assertThat(resolver.resolve(form).print()).isEqualTo(form.print());
		}
	}

	@Test
	void linalgLibraryFormsAreAResolverFixedPoint() {
		// LinalgLibrary splices its forms into programs both before resolution (the
		// compile-path pre-pass) and after it (the interpreter's lazy load), which is
		// only sound while linalg.lisp is written in canonical shape: resolving it
		// must be a no-op.
		PackageResolver resolver = new PackageResolver();
		for (LispVal form : am.ik.rontolisp.eval.LinalgLibrary.forms()) {
			assertThat(resolver.resolve(form).print()).isEqualTo(form.print());
		}
	}

	@Test
	void geomLibraryFormsAreAResolverFixedPoint() {
		// GeomLibrary splices its forms into programs both before resolution (the
		// compile-path pre-pass) and after it (the interpreter's lazy load), which is
		// only sound while geom.lisp is written in canonical shape: resolving it must
		// be a no-op.
		PackageResolver resolver = new PackageResolver();
		for (LispVal form : am.ik.rontolisp.eval.GeomLibrary.forms()) {
			assertThat(resolver.resolve(form).print()).isEqualTo(form.print());
		}
	}

	@Test
	void metalLibraryFormsAreAResolverFixedPoint() {
		// MetalLibrary splices its forms into programs both before resolution (the
		// compile-path pre-pass) and after it (the interpreter's lazy load), which is
		// only sound while metal.lisp is written in canonical shape: resolving it must
		// be a no-op.
		PackageResolver resolver = new PackageResolver();
		for (LispVal form : am.ik.rontolisp.eval.MetalLibrary.forms()) {
			assertThat(resolver.resolve(form).print()).isEqualTo(form.print());
		}
	}

	@Test
	void sceneLibraryFormsAreAResolverFixedPoint() {
		// SceneLibrary, the same way.
		PackageResolver resolver = new PackageResolver();
		for (LispVal form : am.ik.rontolisp.eval.SceneLibrary.forms()) {
			assertThat(resolver.resolve(form).print()).isEqualTo(form.print());
		}
	}

	@Test
	void urlLibraryFormsAreAResolverFixedPoint() {
		// UrlLibrary splices its forms into programs both before resolution (the
		// compile-path pre-pass) and after it (the interpreter's lazy load), which is
		// only sound while url.lisp is written in canonical shape: resolving it must
		// be a no-op.
		PackageResolver resolver = new PackageResolver();
		for (LispVal form : am.ik.rontolisp.eval.UrlLibrary.forms()) {
			assertThat(resolver.resolve(form).print()).isEqualTo(form.print());
		}
	}

	@Test
	void usocketLibraryFormsAreAResolverFixedPoint() {
		// UsocketLibrary splices its forms into programs both before resolution (the
		// compile-path pre-pass and the LoadInliner built-in-system hook) and after it
		// (the interpreter's lazy load), which is only sound while usocket.lisp is
		// written in canonical shape: resolving it must be a no-op. So are its name
		// service (usocket-names.lisp), its wait (usocket-wait.lisp) and its server
		// (usocket-server.lisp).
		PackageResolver resolver = new PackageResolver();
		List<LispVal> forms = new java.util.ArrayList<>(am.ik.rontolisp.eval.UsocketLibrary.forms());
		forms.addAll(am.ik.rontolisp.eval.UsocketLibrary.nameForms());
		forms.addAll(am.ik.rontolisp.eval.UsocketLibrary.waitForms());
		for (am.ik.rontolisp.reader.Features features : List.of(am.ik.rontolisp.reader.Features.INTERPRETER,
				am.ik.rontolisp.reader.Features.WASM)) {
			forms.addAll(am.ik.rontolisp.eval.UsocketLibrary.serverForms(features, false));
			forms.addAll(am.ik.rontolisp.eval.UsocketLibrary.serverForms(features, true));
		}
		for (LispVal form : forms) {
			assertThat(resolver.resolve(form).print()).isEqualTo(form.print());
		}
	}

	@Test
	void defpackageRegistersPackageAndResolvesQuoted() {
		PackageResolver resolver = new PackageResolver();
		assertThat(resolve(resolver, "(defpackage :mypkg (:use :cl) (:export :greet))")).isEqualTo(":MYPKG");
		// defpackage does not switch the current package.
		assertThat(resolve(resolver, "(f)")).isEqualTo("(F)");
		assertThat(resolve(resolver, "(in-package :mypkg)")).isEqualTo("(SETQ *PACKAGE* :MYPKG)");
		assertThat(resolve(resolver, "(f)")).isEqualTo("(MYPKG::F)");
	}

	@Test
	void definePackageIsConsumedLikeDefpackage() {
		// dbi spells its package headers uiop:define-package and trivial-utf-8 spells
		// pax:define-package -- both are defpackage in the variant's clothing and are
		// consumed exactly like one.
		PackageResolver resolver = new PackageResolver();
		assertThat(resolve(resolver, "(uiop:define-package :dp1 (:use :cl) (:export :f))")).isEqualTo(":DP1");
		assertThat(resolve(resolver, "(pax:define-package :dp2 (:use :cl))")).isEqualTo(":DP2");
		resolve(resolver, "(in-package :dp1)");
		assertThat(resolve(resolver, "(defun f (x) x)")).isEqualTo("(DEFUN DP1:F (DP1::X) DP1::X)");
	}

	@Test
	void aBareDefinePackageIsNotTheVariant() {
		// Only the uiop/mgl-pax qualified spellings are the defpackage variant; a bare
		// define-package is an ordinary user symbol and stays a call form.
		assertThat(resolve("(define-package :x)")).isEqualTo("(DEFINE-PACKAGE :X)");
	}

	@Test
	void definePackageUseReexportUsesAndReexports() {
		// dbi's package header: (:use-reexport #:dbi.error ...) uses the packages AND
		// re-exports their external symbols, so a dbi:connection-error reference
		// resolves to the dbi.error symbol. define-package only -- the clause stays
		// unsupported in plain defpackage.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :re-src (:use :cl) (:export :frob))");
		resolve(resolver, "(uiop:define-package :re-facade (:use :cl) (:use-reexport :re-src))");
		resolve(resolver, "(in-package :cl-user)");
		assertThat(resolve(resolver, "(re-facade:frob 1)")).isEqualTo("(RE-SRC:FROB 1)");
		assertThatThrownBy(() -> resolve(resolver, "(defpackage :plain (:use-reexport :re-src))"))
			.isInstanceOf(LispPackageException.class)
			.hasMessageContaining(":USE-REEXPORT");
		// coalton's headers: :mix-reexport takes the externals without using the package,
		// an earlier package winning a name two share, and exports them; a shadow wins.
		resolve(resolver, "(defpackage :re-other (:use :cl) (:export :frob :bar :baz))");
		resolve(resolver, "(uiop:define-package :re-mix (:shadow :baz) (:mix-reexport :re-src :re-other))");
		resolve(resolver, "(in-package :cl-user)");
		assertThat(resolve(resolver, "(re-mix:frob re-mix:bar)")).isEqualTo("(RE-SRC:FROB RE-OTHER:BAR)");
		assertThat(resolve(resolver, "(re-mix:baz)")).isEqualTo("(RE-MIX:BAZ)");
		// generic-cl.sequence mixes its own name in, which the first definition must
		// take.
		resolve(resolver, "(uiop:define-package :re-mix-only (:mix :re-mix-only :re-src))");
		resolve(resolver, "(in-package :re-mix-only)");
		assertThat(resolve(resolver, "(frob)")).isEqualTo("(RE-SRC:FROB)");
		resolve(resolver, "(in-package :cl-user)");
		assertThatThrownBy(() -> resolve(resolver, "(re-mix-only:frob)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("not external");
		resolve(resolver, "(uiop:define-package :re-only (:use :re-other) (:reexport :re-other))");
		resolve(resolver, "(in-package :cl-user)");
		assertThat(resolve(resolver, "(re-only:bar)")).isEqualTo("(RE-OTHER:BAR)");
		assertThatThrownBy(() -> resolve(resolver, "(uiop:define-package :re-gone (:mix :no-such-package))"))
			.isInstanceOf(LispPackageException.class)
			.hasMessageContaining("NO-SUCH-PACKAGE");
	}

	@Test
	void shadowingImportFromWinsOverTheUseList() {
		// dbd-postgres takes database-error-message from cl-postgres-error over the
		// one its use list inherits: the shadowing import must resolve to the named
		// source package's symbol.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :err-a (:use :cl) (:export :oops))");
		resolve(resolver, "(defpackage :err-b (:use :cl) (:export :oops))");
		resolve(resolver, "(defpackage :consumer (:use :cl :err-a) (:shadowing-import-from :err-b :oops))");
		resolve(resolver, "(in-package :consumer)");
		assertThat(resolve(resolver, "(oops 1)")).isEqualTo("(ERR-B:OOPS 1)");
	}

	@Test
	void paxDefsectionExportsItsEntries() {
		// mgl-pax's defsection autoexports each (SYMBOL LOCATIVE) entry -- and that is
		// trivial-utf-8's ONLY export mechanism (its define-package has no :export
		// clause), so uuid's trivial-utf-8:string-to-utf-8-bytes reference depends on
		// this. Docstrings and the (:title ...) option are not entries.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(pax:define-package :tu8 (:use :cl))");
		resolve(resolver, "(in-package :tu8)");
		resolve(resolver, "(pax:defsection @manual (:title \"Manual\") \"docs\" (frob function) (@sub pax:section))");
		resolve(resolver, "(in-package :cl-user)");
		// The autoexport is an export DIRECTIVE, so it grants accessibility under the
		// single colon while the symbol keeps the spelling its package was declared with
		// (no :export clause here, so the internal one). That is what makes the reference
		// name the package's own defun wherever the section sits in the file -- upstream
		// puts it at the END, after the definitions it documents.
		assertThat(resolve(resolver, "(tu8:frob 1)")).isEqualTo("(TU8::FROB 1)");
		assertThat(resolve(resolver, "tu8:@sub")).isEqualTo("TU8::@SUB");
	}

	@Test
	void defpackageExportedDefunIsExternalUnexportedIsInternal() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :mypkg (:use :cl) (:export :greet))");
		resolve(resolver, "(in-package :mypkg)");
		// The exported name is owned and external: the canonical spelling is
		// single-colon.
		assertThat(resolve(resolver, "(defun greet (x) (car x))"))
			.isEqualTo("(DEFUN MYPKG:GREET (MYPKG::X) (CAR MYPKG::X))");
		// A name interned later (not in the :export clause) is internal.
		assertThat(resolve(resolver, "(defun helper (x) x)")).isEqualTo("(DEFUN MYPKG::HELPER (MYPKG::X) MYPKG::X)");
		resolve(resolver, "(in-package :cl-user)");
		assertThat(resolve(resolver, "(mypkg:greet '(1))")).isEqualTo("(MYPKG:GREET '(1))");
		assertThat(resolve(resolver, "#'mypkg:greet")).isEqualTo("#'MYPKG:GREET");
		assertThatThrownBy(() -> resolve(resolver, "(mypkg:helper 1)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("The symbol HELPER is not external in the MYPKG package")
			.hasMessageContaining("use MYPKG::HELPER");
		assertThat(resolve(resolver, "(mypkg::helper 1)")).isEqualTo("(MYPKG::HELPER 1)");
	}

	@Test
	void defpackageWithoutUseClauseReachesClOnlyByQualification() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :bare (:export :f :second))");
		resolve(resolver, "(in-package :bare)");
		assertThat(resolve(resolver, "(car x)")).isEqualTo("(BARE::CAR BARE::X)");
		assertThat(resolve(resolver, "(second x)")).isEqualTo("(BARE:SECOND BARE::X)");
		assertThat(resolve(resolver, "(cl:car cl:*package*)")).isEqualTo("(CAR *PACKAGE*)");
	}

	@Test
	void defpackageUseMakesOnlyExportedSymbolsVisible() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :base (:use :cl) (:export :pub))");
		resolve(resolver, "(in-package :base)");
		resolve(resolver, "(defun pub () 1)");
		resolve(resolver, "(defun priv () 2)");
		resolve(resolver, "(defpackage :client (:use :cl :base))");
		resolve(resolver, "(in-package :client)");
		// The exported symbol is inherited from the used package ...
		assertThat(resolve(resolver, "(pub)")).isEqualTo("(BASE:PUB)");
		// ... but the internal one is not: an unqualified priv interns as client's own
		// symbol instead (CL: use makes only external symbols accessible).
		assertThat(resolve(resolver, "(priv)")).isEqualTo("(CLIENT::PRIV)");
		assertThat(resolve(resolver, "(base::priv)")).isEqualTo("(BASE::PRIV)");
	}

	@Test
	void babelSpellingsOfTheBabelEncodingsMembersResolveToTheirHome() {
		// Real babel's package :uses babel-encodings and re-exports
		// *default-character-encoding* / list-character-encodings, so both spellings
		// are ONE symbol. The shim's defvar spells babel-encodings:, http-body's
		// detect-charset defaults from babel: -- without the import redirect the
		// babel: spelling minted a distinct global nothing binds (a loud undefined
		// symbol on the compile paths, an unbound-variable landmine on the
		// interpreter).
		assertThat(resolve("babel:*default-character-encoding*"))
			.isEqualTo("BABEL-ENCODINGS:*DEFAULT-CHARACTER-ENCODING*");
		assertThat(resolve("(babel:list-character-encodings)")).isEqualTo("(BABEL-ENCODINGS:LIST-CHARACTER-ENCODINGS)");
		// The redirect covers EVERY babel-encodings external, not a hand-picked pair:
		// the mapping protocol and the condition hierarchy are spelled both ways by
		// one consumer (dexador imports character-decoding-error from babel and
		// *suppress-character-coding-errors* from babel-encodings), and a
		// handler-case naming the babel: spelling must select the type the shim's
		// define-condition defined under the babel-encodings: one.
		assertThat(resolve("(babel:lookup-mapping m e)")).isEqualTo("(BABEL-ENCODINGS:LOOKUP-MAPPING M E)");
		assertThat(resolve("(babel:decoder m)")).isEqualTo("(BABEL-ENCODINGS:DECODER M)");
		assertThat(resolve("babel:character-decoding-error")).isEqualTo("BABEL-ENCODINGS:CHARACTER-DECODING-ERROR");
		assertThat(resolve("babel:*suppress-character-coding-errors*"))
			.isEqualTo("BABEL-ENCODINGS:*SUPPRESS-CHARACTER-CODING-ERRORS*");
		// babel's own two: the mapping table and the character type are defined in
		// babel proper upstream, so they stay owned here (and stay external, since a
		// defpackage :import-from resolves through the external list).
		assertThat(resolve("babel:*string-vector-mappings*")).isEqualTo("BABEL:*STRING-VECTOR-MAPPINGS*");
		assertThat(resolve("'babel:unicode-char")).isEqualTo("'BABEL:UNICODE-CHAR");
	}

	@Test
	void shimPackagesExportEveryExternalOfTheRealLibrary() {
		// The real packages' lists (babel 20260101, trivial-gray-streams 20241012): a
		// missing name is a load that stops at a defpackage or a qualified symbol.
		Map.of("babel-encodings", """
				list-character-encodings character-encoding *default-character-encoding* get-character-encoding
				enc-name enc-aliases enc-code-unit-size enc-codespace enc-max-units-per-char enc-native-endianness
				enc-decode-literal-code-unit-limit enc-encode-literal-code-unit-limit enc-use-bom enc-bom-encoding
				enc-nul-encoding enc-default-replacement encodable-code-point-p ambiguous-encoding-p
				instantiate-concrete-mappings encoder decoder octet-counter code-point-counter lookup-mapping
				with-simple-vector with-checked-simple-vector *suppress-character-coding-errors*
				character-coding-error character-coding-error-encoding character-coding-error-buffer
				character-coding-error-position character-decoding-error character-decoding-error-octets
				character-encoding-error character-encoding-error-code end-of-input-in-character
				character-out-of-range invalid-utf8-starter-byte invalid-utf8-continuation-byte
				overlong-utf8-sequence""", "babel", """
				unicode-char unicode-char-code-limit unicode-string simple-unicode-string
				enable-sharp-backslash-syntax set-sharp-backslash-syntax-in-readtable external-format
				make-external-format ensure-external-format external-format-encoding external-format-eol-style
				external-format-equal *default-eol-style* *default-character-encoding* encodable-character-p
				encodable-string-p list-character-encodings string-to-octets octets-to-string
				concatenate-strings-to-octets string-size-in-octets vector-size-in-chars character-coding-error
				character-coding-error-encoding character-coding-error-buffer character-coding-error-position
				character-decoding-error character-decoding-error-octets character-encoding-error
				character-encoding-error-code end-of-input-in-character character-out-of-range
				invalid-utf8-starter-byte invalid-utf8-continuation-byte overlong-utf8-sequence""",
				"trivial-gray-streams", """
						fundamental-stream fundamental-input-stream fundamental-output-stream
						fundamental-character-stream fundamental-binary-stream fundamental-character-input-stream
						fundamental-character-output-stream fundamental-binary-input-stream
						fundamental-binary-output-stream stream-read-char stream-unread-char stream-read-char-no-hang
						stream-peek-char stream-listen stream-read-line stream-clear-input stream-write-char
						stream-line-column stream-start-line-p stream-write-string stream-terpri stream-fresh-line
						stream-finish-output stream-force-output stream-clear-output stream-advance-to-column
						stream-read-byte stream-write-byte stream-read-sequence stream-write-sequence
						stream-file-position trivial-gray-stream-mixin""")
			.forEach((pkg, members) -> {
				for (String member : members.trim().split("\\s+")) {
					assertThat(resolve(pkg + ":" + member)).endsWith(":" + member.toUpperCase());
				}
			});
		// ASDF's inventory, the same: asdf exports what real asdf/interface does, and a
		// sub-package's member, internal in asdf or not, is one symbol with asdf's.
		assertThat(AsdfExports.externals()).hasSize(230);
		for (AsdfExports.Entry entry : AsdfExports.entries()) {
			String expected = entry.isUiopHomed() ? entry.home() + ":" + entry.symbol()
					: AsdfExports.externals().containsKey(entry.symbol()) ? "ASDF:" + entry.symbol()
							: "ASDF::" + entry.symbol();
			assertThat(resolve(entry.exporter() + ":" + entry.symbol())).isEqualTo(expected);
		}
	}

	@Test
	void closerCommonLispQualifiedMembersResolveToTheirHomePackages() {
		// closer-common-lisp (nickname c2cl) is the flat re-export of the cl externals
		// overlaid with the closer-mop externals: each member resolves to its HOME
		// package's canonical spelling, closer-mop winning collisions (class-name).
		assertThat(resolve("(c2cl:mapcar f x)")).isEqualTo("(MAPCAR F X)");
		assertThat(resolve("(closer-common-lisp:class-slots c)")).isEqualTo("(CLOSER-MOP:CLASS-SLOTS C)");
		assertThat(resolve("(c2cl:class-name c)")).isEqualTo("(CLOSER-MOP:CLASS-NAME C)");
		assertThat(resolve("(c2cl:defclass foo nil nil)")).isEqualTo("(DEFCLASS FOO NIL NIL)");
		// Exported though not implemented: rutils names it in code loading never runs.
		assertThat(resolve("(c2mop:intern-eql-specializer x)")).isEqualTo("(CLOSER-MOP:INTERN-EQL-SPECIALIZER X)");
		// closer-mop itself re-exports the cl metaobject names (collectors' shape).
		assertThat(resolve("(find-class 'closer-mop:standard-object)")).isEqualTo("(FIND-CLASS 'STANDARD-OBJECT)");
		assertThat(resolve("(find-class 'c2mop:funcallable-standard-class)"))
			.isEqualTo("(FIND-CLASS 'CLOSER-MOP:FUNCALLABLE-STANDARD-CLASS)");
	}

	@Test
	void usingCloserCommonLispMakesClAndCloserMopVisible() {
		// (:use :closer-common-lisp) -- postmodern's DAO package shape -- implies
		// (:use :cl), and the closer-mop members inherit through the re-export.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :dao (:use :closer-common-lisp))");
		resolve(resolver, "(in-package :dao)");
		assertThat(resolve(resolver, "(defun probe (c) (mapcar #'slot-definition-name (class-slots c)))")).isEqualTo(
				"(DEFUN DAO::PROBE (DAO::C) (MAPCAR #'CLOSER-MOP:SLOT-DEFINITION-NAME (CLOSER-MOP:CLASS-SLOTS DAO::C)))");
		// The inherited-cl double-colon tolerance follows the implied use too.
		assertThat(resolve(resolver, "(dao::car dao::x)")).isEqualTo("(CAR DAO::X)");
	}

	@Test
	void useListReExportResolvesToTheHomePackage() {
		// A defpackage :export of a symbol inherited from a used package is a
		// re-export (recorded as an import); a package USING the re-exporter must
		// resolve the name to its home package, not the re-exporter's spelling.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :home (:use :cl) (:export :thing))");
		resolve(resolver, "(defpackage :facade (:use :cl :home) (:export :thing))");
		resolve(resolver, "(defpackage :client (:use :cl :facade))");
		resolve(resolver, "(in-package :client)");
		assertThat(resolve(resolver, "(thing)")).isEqualTo("(HOME:THING)");
	}

	@Test
	void reExportOfARedirectedMemberRecordsItsTrueHome() {
		// postmodern's MOP-build shape: (:use :closer-common-lisp) + (:export
		// #:class-finalized-p). c2cl holds class-finalized-p only as a REDIRECT to
		// closer-mop, so the re-export must follow that chain to the true home --
		// recording c2cl itself would spell the package's own references
		// CLOSER-COMMON-LISP:CLASS-FINALIZED-P, a spelling no definition lives under.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :pomo (:use :closer-common-lisp) (:export :class-finalized-p))");
		resolve(resolver, "(in-package :pomo)");
		assertThat(resolve(resolver, "(class-finalized-p c)")).isEqualTo("(CLOSER-MOP:CLASS-FINALIZED-P POMO::C)");
		assertThat(resolve(resolver, "(pomo:class-finalized-p c)")).isEqualTo("(CLOSER-MOP:CLASS-FINALIZED-P POMO::C)");
		// A package using the re-exporter follows the same chain through usedExport.
		resolve(resolver, "(defpackage :pomo-client (:use :cl :pomo))");
		resolve(resolver, "(in-package :pomo-client)");
		assertThat(resolve(resolver, "(class-finalized-p c)"))
			.isEqualTo("(CLOSER-MOP:CLASS-FINALIZED-P POMO-CLIENT::C)");
	}

	@Test
	void exportOfAStandardNameReExportsTheClSymbol() {
		// (:use :cl) + (:export #:car) exports cl's CAR (CLHS 11.1.1.2), so the qualified
		// spelling and a package using this one -- even without cl -- reach the bare
		// name. rontolisp's own while is not a standard name: exporting it makes the
		// package's own symbol, which a package using cl as well inherits (parenscript).
		// Defining it unexported makes it the package's own from the definition on
		// (arnesi); cl-user keeps cl's.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :rsa (:use :cl) (:export :car :boole :while))");
		assertThat(resolve(resolver, "(rsa:car x)")).isEqualTo("(CAR X)");
		assertThat(resolve(resolver, "(rsa::boole x)")).isEqualTo("(BOOLE X)");
		resolve(resolver, "(defpackage :rsb (:use :rsa))");
		resolve(resolver, "(defpackage :rsc (:use :cl :rsa))");
		resolve(resolver, "(in-package :rsb)");
		assertThat(resolve(resolver, "(car x)")).isEqualTo("(CAR RSB::X)");
		assertThat(resolve(resolver, "'(car boole)")).isEqualTo("'(CAR BOOLE)");
		resolve(resolver, "(in-package :rsc)");
		assertThat(resolve(resolver, "(while x)")).isEqualTo("(RSA:WHILE RSC::X)");
		resolve(resolver, "(in-package :rsa)");
		assertThat(resolve(resolver, "(while x)")).isEqualTo("(RSA:WHILE RSA::X)");
		resolve(resolver, "(defpackage :rsd (:use :cl))");
		resolve(resolver, "(in-package :rsd)");
		assertThat(resolve(resolver, "(while x)")).isEqualTo("(WHILE RSD::X)");
		assertThat(resolve(resolver, "(defmacro while (x) x)")).isEqualTo("(DEFMACRO RSD::WHILE (RSD::X) RSD::X)");
		assertThat(resolve(resolver, "(while x)")).isEqualTo("(RSD::WHILE RSD::X)");
		resolve(resolver, "(in-package :cl-user)");
		assertThat(resolve(resolver, "(defun while (x) x)")).isEqualTo("(DEFUN WHILE (X) X)");
		assertThat(resolve(resolver, "(while x)")).isEqualTo("(WHILE X)");
	}

	@Test
	void aDefpackageOverAPackageThatOwnsAStandardNameKeepsItsOwnSymbol() {
		// The name is already present in the package, so exporting it again exports that
		// symbol -- a pre-seeded package's own sin is not cl's.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :rso (:use) (:export :car))");
		resolve(resolver, "(defpackage :rso (:use :cl) (:export :car))");
		assertThat(resolve(resolver, "(rso:car x)")).isEqualTo("(RSO:CAR X)");
	}

	@Test
	void aStandardNameInAPackageWithoutClResolvesThroughItsUseList() {
		// A package that does not use cl inherits a used package's own symbol of a
		// standard name; a name nothing provides is its own.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :lin (:use) (:export :sin))");
		resolve(resolver, "(defpackage :lu (:use :lin))");
		resolve(resolver, "(in-package :lu)");
		assertThat(resolve(resolver, "(sin x)")).isEqualTo("(LIN:SIN LU::X)");
		assertThat(resolve(resolver, "(cos x)")).isEqualTo("(LU::COS LU::X)");
		// An implementation-internal cl name is injected by expansions wherever they run
		// -- the macro-function table appended under contextl-user, which uses only
		// cxcl -- so it resolves in every package.
		assertThat(resolve(resolver, "(%macro-fn x cl:nil)")).isEqualTo("(%MACRO-FN LU::X NIL)");
	}

	@Test
	void importFromARedirectedMemberRecordsItsTrueHome() {
		// The :import-from spelling of the same chain: importing a member the source
		// package itself holds only as a redirect must land on the true home.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :impdao (:use :cl) (:import-from :closer-common-lisp :class-finalized-p))");
		resolve(resolver, "(in-package :impdao)");
		assertThat(resolve(resolver, "(class-finalized-p c)")).isEqualTo("(CLOSER-MOP:CLASS-FINALIZED-P IMPDAO::C)");
	}

	@Test
	void defpackageAcceptsStringAndBareSymbolDesignators() {
		PackageResolver resolver = new PackageResolver();
		assertThat(resolve(resolver, "(defpackage \"STRPKG\" (:use cl) (:export \"F\" g :h))")).isEqualTo(":STRPKG");
		resolve(resolver, "(in-package :strpkg)");
		assertThat(resolve(resolver, "(defun f () 1)")).isEqualTo("(DEFUN STRPKG:F NIL 1)");
		assertThat(resolve(resolver, "(defun g () 2)")).isEqualTo("(DEFUN STRPKG:G NIL 2)");
		assertThat(resolve(resolver, "(defun h () 3)")).isEqualTo("(DEFUN STRPKG:H NIL 3)");
		// A qualified symbol designates its NAME only (misc-extensions: (:shadow
		// cl:let)).
		resolve(resolver, "(defpackage :qualpkg (:use :cl) (:shadow cl:let) (:export strpkg:own)"
				+ " (:intern cl-user::hidden) (:shadowing-import-from :strpkg strpkg:f))");
		resolve(resolver, "(in-package :qualpkg)");
		assertThat(resolve(resolver, "(let (own hidden) (f))"))
			.isEqualTo("(QUALPKG::LET (QUALPKG:OWN QUALPKG::HIDDEN) (STRPKG:F))");
	}

	@Test
	void defpackageOverAnExistingPackageModifiesIt() {
		// CLHS 11.1.2.1: defpackage over a package that already exists modifies it.
		// Upstream cl+ssl opens with its own (defpackage :cl+ssl ...) over the CL+SSL
		// package rontolisp pre-seeds for the shim, and a file re-read in one session
		// declares its package twice.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :mypkg (:use :cl) (:export #:foo))");
		assertThat(resolve(resolver, "(defpackage :mypkg (:export #:bar))")).isEqualTo(":MYPKG");
		// Both the first definition's export and the second's are external.
		assertThat(resolve(resolver, "(mypkg:foo)")).isEqualTo("(MYPKG:FOO)");
		assertThat(resolve(resolver, "(mypkg:bar)")).isEqualTo("(MYPKG:BAR)");
		// The first definition's use list survives a second that does not repeat it.
		resolve(resolver, "(in-package :mypkg)");
		assertThat(resolve(resolver, "(car x)")).isEqualTo("(CAR MYPKG::X)");
	}

	@Test
	void defpackageRepeatingItsOwnNicknameIsAccepted() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :mypackage (:nicknames :mp) (:export :greet))");
		assertThat(resolve(resolver, "(defpackage :mypackage (:nicknames :mp))")).isEqualTo(":MYPACKAGE");
		assertThat(resolve(resolver, "(mp:greet)")).isEqualTo("(MYPACKAGE:GREET)");
	}

	@Test
	void usePackageMakesTheExternalSymbolsOfAPackageVisibleUnqualified() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :mypkg (:use :cl) (:export #:foo))");
		resolve(resolver, "(in-package :mypkg)");
		resolve(resolver, "(defun foo () 1)");
		resolve(resolver, "(in-package :cl-user)");
		// Before the use-package the bare name is a cl-user symbol of its own.
		assertThat(resolve(resolver, "(foo)")).isEqualTo("(FOO)");
		assertThat(resolve(resolver, "(use-package :mypkg)")).isEqualTo("T");
		assertThat(resolve(resolver, "(foo)")).isEqualTo("(MYPKG:FOO)");
		assertThat(resolve(resolver, "(cl-user::foo cl-user::bar)")).isEqualTo("(MYPKG:FOO BAR)");
		// An internal symbol stays invisible: only externals are inherited.
		assertThat(resolve(resolver, "(bar)")).isEqualTo("(BAR)");
		// A shadowed one gives way to the package's own, until that is uninterned.
		assertThat(resolve(resolver, "(shadow '#:foo)")).isEqualTo("T");
		assertThat(resolve(resolver, "(foo)")).isEqualTo("(FOO)");
		assertThat(resolve(resolver, "(unintern 'foo)")).isEqualTo("T");
		assertThat(resolve(resolver, "(foo)")).isEqualTo("(MYPKG:FOO)");
		assertThat(resolve(resolver, "(unintern 'foo)")).isEqualTo("NIL");
	}

	@Test
	void aGrayStreamNameIsTheProtocolsInAClUserThatDefinesNoneOfItsOwn() {
		// SBCL's cl-user uses sb-gray: a program that spells one of the names there, as a
		// symbol or as find-symbol's string, has it use the package.
		String use = "(USE-PACKAGE '(\"SB-GRAY\") \"CL-USER\")";
		assertThat(grayDirectives("(defclass s (fundamental-stream) ())")).containsExactly(use);
		assertThat(grayDirectives("(progn (print (find-symbol \"STREAM-LISTEN\")))")).containsExactly(use);
		assertThat(grayDirectives("(in-package :rontolisp) (list 'cl-user::stream-listen)")).containsExactly(use);
		// None of these is cl-user's symbol, and what a defpackage spells is a string.
		assertThat(grayDirectives("""
				(defpackage :p (:use :cl) (:export stream-listen))
				(list 'rontolisp:stream-listen :stream-listen '#:stream-listen '|stream-listen| "stream-listen")
				(in-package :p)
				(defun stream-listen (x) x)
				""")).isEmpty();
		// A name the program defines is its own, wherever the definition stands.
		String own = """
				(defun f (x) (stream-listen x))
				(let ((n 0)) (defun stream-listen (x) (incf n x)))
				(defstruct (fundamental-stream (:constructor s)) x)
				""";
		assertThat(grayDirectives(own)).isEmpty();
		assertThat(grayDirectives(own + "(defmethod stream-terpri ((s fundamental-stream)) nil)")).containsExactly(use,
				"(SHADOW '(\"FUNDAMENTAL-STREAM\" \"STREAM-LISTEN\") \"CL-USER\")");
		// Asked of one form at a time, the forms read ahead count.
		PackageResolver resolver = new PackageResolver();
		resolver.useGrayNames(LispReader.readAllFromString(own));
		assertThat(resolver.useGrayNames(LispReader.readAllFromString("(stream-listen 1)"))).isEmpty();
		assertThat(resolve(resolver, "(stream-listen 1)")).isEqualTo("(STREAM-LISTEN 1)");
		resolver.useGrayNames(LispReader.readAllFromString("(stream-terpri s)"));
		assertThat(resolve(resolver, "(list (stream-terpri s) (cl-user::stream-terpri s) (sb-gray:stream-terpri s))"))
			.isEqualTo("(LIST (RONTOLISP:STREAM-TERPRI S) (RONTOLISP:STREAM-TERPRI S) (RONTOLISP:STREAM-TERPRI S))");
		assertThat(resolve(resolver, "(list (stream-listen 1) '|stream-terpri|)"))
			.isEqualTo("(LIST (STREAM-LISTEN 1) '|stream-terpri|)");
		assertThat(PackageResolver.mentionsGrayName("(my-stream s) stream- (stream-listens s)")).isFalse();
		assertThat(PackageResolver.mentionsGrayName("(foo rontolisp:Stream-Listen)")).isTrue();
	}

	private static List<String> grayDirectives(String src) {
		return new PackageResolver().useGrayNames(LispReader.readAllFromString(src))
			.stream()
			.map(LispVal::print)
			.toList();
	}

	@Test
	void usePackageAcceptsADesignatorListAndATargetPackage() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :apkg (:use :cl) (:export #:af))");
		resolve(resolver, "(defpackage :bpkg (:use :cl) (:export #:bf))");
		resolve(resolver, "(defpackage :cpkg (:use :cl))");
		assertThat(resolve(resolver, "(use-package '(:apkg \"BPKG\") :cpkg)")).isEqualTo("T");
		// The target package took both, and the current package (cl-user) took none.
		assertThat(resolve(resolver, "(af)")).isEqualTo("(AF)");
		resolve(resolver, "(in-package :cpkg)");
		assertThat(resolve(resolver, "(list (af) (bf))")).isEqualTo("(LIST (APKG:AF) (BPKG:BF))");
		// shadow takes any string designators, and reads its symbols where it stands.
		resolve(resolver, "(in-package :cl-user)");
		assertThat(resolve(resolver, "(shadow '(apkg:af #:bf \"CAR\" #\\C t nil) :cpkg)")).isEqualTo("T");
		assertThat(resolve(resolver, "(shadow \"CDR\" \"CPKG\")")).isEqualTo("T");
		assertThat(resolve(resolver, "(list (af) (car c) (cdr t))")).isEqualTo("(LIST (AF) (CAR C) (CDR T))");
		assertThat(resolver.shadowingSymbols("CPKG")).containsExactly("CPKG::AF", "CPKG::BF", "CPKG::C", "CPKG::CAR",
				"CPKG::CDR", "CPKG::NIL", "CPKG::T");
		resolve(resolver, "(in-package :cpkg)");
		assertThat(resolve(resolver, "(list (af) (bf) (car c) (cdr t))"))
			.isEqualTo("(LIST (CPKG::AF) (CPKG::BF) (CPKG::CAR CPKG::C) (CPKG::CDR CPKG::T))");
	}

	@Test
	void usePackageIsIdempotentAndAcceptsNicknames() {
		PackageResolver resolver = new PackageResolver();
		assertThat(resolve(resolver, "(use-package :common-lisp)")).isEqualTo("T");
		assertThat(resolve(resolver, "(use-package :cl)")).isEqualTo("T");
		assertThat(resolve(resolver, "(car x)")).isEqualTo("(CAR X)");
	}

	@Test
	void usePackageUnknownPackageIsRejected() {
		assertThatThrownBy(() -> resolve("(use-package :nosuch)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("No such package: NOSUCH");
		assertThatThrownBy(() -> resolve("(use-package :cl :nosuch)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("No such package: NOSUCH");
		// A package that uses itself inherits nothing by it.
		assertThat(resolve("(use-package :cl-user)")).isEqualTo("T");
		// The arity is the FUNCTION's to check (a catchable program-error at run
		// time), so a bad-arity call is left alone here, like unuse-package's.
		assertThat(resolve("(use-package)")).isEqualTo("(USE-PACKAGE)");
	}

	@Test
	void usePackageWithAComputedDesignatorStaysARuntimeCall() {
		// Nothing to consume at compile time: the call is left for the interpreter.
		assertThat(resolve("(use-package (find-my-package))")).isEqualTo("(USE-PACKAGE (FIND-MY-PACKAGE))");
	}

	@Test
	void importMakesASymbolAccessibleUnqualified() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :srcpkg (:use :cl) (:export #:pub))");
		resolve(resolver, "(in-package :srcpkg)");
		resolve(resolver, "(in-package :cl-user)");
		// Before the import the bare name is a cl-user symbol of its own.
		assertThat(resolve(resolver, "(pub)")).isEqualTo("(PUB)");
		assertThat(resolve(resolver, "(import 'srcpkg:pub)")).isEqualTo("T");
		assertThat(resolve(resolver, "(pub)")).isEqualTo("(SRCPKG:PUB)");
		// A QUOTED list, an INTERNAL symbol, and an explicit target package.
		resolve(resolver, "(defpackage :tgtpkg (:use :cl))");
		assertThat(resolve(resolver, "(import '(srcpkg::priv) :tgtpkg)")).isEqualTo("T");
		assertThat(resolve(resolver, "(priv)")).isEqualTo("(PRIV)");
		resolve(resolver, "(in-package :tgtpkg)");
		assertThat(resolve(resolver, "(priv)")).isEqualTo("(SRCPKG::PRIV)");
		// shadow marks a symbol that is present, imported or not, as it is.
		assertThat(resolve(resolver, "(shadow 'priv)")).isEqualTo("T");
		assertThat(resolve(resolver, "(priv)")).isEqualTo("(SRCPKG::PRIV)");
		assertThat(resolve(resolver, "(cl:unintern 'srcpkg::priv :tgtpkg)")).isEqualTo("T");
		assertThat(resolve(resolver, "(priv)")).isEqualTo("(TGTPKG::PRIV)");
	}

	@Test
	void exportAfterTheDefinitionKeepsOneSpellingForTheSymbol() {
		// A symbol IS its canonical spelling here, so export must not re-key it: it
		// grants ACCESSIBILITY under the single colon, and the symbol keeps the spelling
		// its package was DECLARED with. Otherwise the defun below is SPIKE::MY-FN while
		// every later spike:my-fn call site names a symbol nothing defines.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :spike (:use :cl))");
		assertThat(resolve(resolver, "(defun spike::my-fn (x) x)")).isEqualTo("(DEFUN SPIKE::MY-FN (X) X)");
		// Before the export the single colon is an error, as in Common Lisp.
		assertThatThrownBy(() -> resolve(resolver, "(spike:my-fn 1)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("is not external");
		assertThat(resolve(resolver, "(export '(spike::my-fn) :spike)")).isEqualTo("T");
		assertThat(resolve(resolver, "(spike:my-fn 1)")).isEqualTo("(SPIKE::MY-FN 1)");
		assertThat(resolve(resolver, "(spike::my-fn 1)")).isEqualTo("(SPIKE::MY-FN 1)");
		// A definition made AFTER the export spells the same way, so the two agree
		// whichever side of the directive they sit on.
		assertThat(resolve(resolver, "(defvar spike::*v* 1)")).isEqualTo("(DEFVAR SPIKE::*V* 1)");
		assertThat(resolve(resolver, "(export '(spike::*v*) :spike)")).isEqualTo("T");
		assertThat(resolve(resolver, "spike:*v*")).isEqualTo("SPIKE::*V*");
	}

	@Test
	void unexportKeepsTheDeclaredSpellingToo() {
		// The mirror image: unexport drops accessibility under the single colon, and the
		// symbol keeps the spelling the :export clause declared -- so a definition made
		// after it still names the same symbol as one made before.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :unexp (:use :cl) (:export #:a))");
		assertThat(resolve(resolver, "(defun unexp::a () 1)")).isEqualTo("(DEFUN UNEXP:A NIL 1)");
		assertThat(resolve(resolver, "(unexport '(unexp::a) :unexp)")).isEqualTo("T");
		assertThat(resolve(resolver, "(unexp::a)")).isEqualTo("(UNEXP:A)");
		assertThatThrownBy(() -> resolve(resolver, "(unexp:a)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("is not external");
	}

	@Test
	void importOfAnUnqualifiedSymbolIsANoOp() {
		// The symbol is already the current package's own, as in Common Lisp.
		PackageResolver resolver = new PackageResolver();
		assertThat(resolve(resolver, "(import 'plain)")).isEqualTo("T");
		assertThat(resolve(resolver, "(plain)")).isEqualTo("(PLAIN)");
		// '() is the empty list of symbols, not the symbol NIL: NIL stays unexported.
		resolve(resolver, "(defpackage :rsd (:use :cl))");
		resolve(resolver, "(in-package :rsd)");
		assertThat(resolve(resolver, "(export '())")).isEqualTo("T");
		assertThatThrownBy(() -> resolve(resolver, "rsd:nil")).isInstanceOf(LispPackageException.class);
	}

	@Test
	void importUnknownPackageIsRejectedAndAComputedArgumentStaysARuntimeCall() {
		assertThatThrownBy(() -> resolve("(import 'nosuch:f)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("No such package: NOSUCH");
		assertThat(resolve("(import (compute-symbol))")).isEqualTo("(IMPORT (COMPUTE-SYMBOL))");
	}

	@Test
	void runtimePackageUseTableCarriesEveryRegisteredPackage() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :upkg (:use :cl))");
		java.util.Map<String, java.util.List<String>> table = resolver.runtimePackageUseTable();
		assertThat(table).containsEntry("UPKG", java.util.List.of("CL"))
			.containsEntry("CL", java.util.List.of())
			.containsEntry("CL-USER", java.util.List.of("CL"))
			.containsEntry("KEYWORD", java.util.List.of());
	}

	@Test
	void defpackageUnknownUsedPackageIsRejected() {
		assertThatThrownBy(() -> resolve("(defpackage :mypkg (:use :nosuch))")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("No such package: NOSUCH");
	}

	@Test
	void defpackageUnsupportedClauseIsRejected() {
		// :shadowing-import-from names a package that must exist, like :import-from.
		assertThatThrownBy(() -> resolve("(defpackage :mypkg (:shadowing-import-from :no-such-pkg :f))"))
			.isInstanceOf(LispPackageException.class)
			.hasMessageContaining("No such package");
		assertThatThrownBy(() -> resolve("(defpackage :mypkg (:mix :cl))")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("Unsupported DEFPACKAGE clause: :MIX");
	}

	@Test
	void defpackageDocumentationAndSizeAreIgnored() {
		PackageResolver resolver = new PackageResolver();
		assertThat(resolve(resolver, "(defpackage :mypkg (:use :cl) (:documentation \"doc\") (:size 10))"))
			.isEqualTo(":MYPKG");
	}

	@Test
	void defpackageNicknamesResolveLikeTheCanonicalName() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver,
				"(defpackage :mypackage (:use :cl) (:nicknames :mp :mypkg2) (:export :greet \"%GREET--new\"))");
		assertThat(resolve(resolver, "(mp:greet)")).isEqualTo("(MYPACKAGE:GREET)");
		assertThat(resolve(resolver, "(mypkg2:greet)")).isEqualTo("(MYPACKAGE:GREET)");
		// A name in the shape of those the compiler makes of a canonical one, which keep
		// the one colon of an exported owner, is no exception where a program writes it.
		assertThat(resolve(resolver, "(mypackage:|%GREET--m0| mypackage::|%HELPER--new|)"))
			.isEqualTo("(MYPACKAGE:|%GREET--m0| MYPACKAGE::|%HELPER--new|)");
		assertThat(resolve(resolver, "(mypackage::|%GREET--new| mp:|%GREET--new| mp::|%HELPER--new|)"))
			.isEqualTo("(MYPACKAGE:|%GREET--new| MYPACKAGE:|%GREET--new| MYPACKAGE::|%HELPER--new|)");
		assertThat(resolve(resolver, "(in-package :mp)")).isEqualTo("(SETQ *PACKAGE* :MYPACKAGE)");
		// A defpackage whose NAME is another package's nickname is still refused:
		// modifying through it would silently apply the definition to a package of a
		// different name.
		assertThatThrownBy(() -> resolve(resolver, "(defpackage :mp)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("Package already exists: MP");
	}

	@Test
	void defpackageNicknameCollidingWithExistingPackageIsRejected() {
		assertThatThrownBy(() -> resolve("(defpackage :mypkg (:nicknames :cl-user))"))
			.isInstanceOf(LispPackageException.class)
			.hasMessageContaining("Package already exists: CL-USER");
	}

	@Test
	void commonLispNicknamesResolveToClAndClUser() {
		PackageResolver resolver = new PackageResolver();
		assertThat(resolve(resolver, "(common-lisp:car x)")).isEqualTo("(CAR X)");
		assertThat(resolve(resolver, "(in-package :common-lisp-user)")).isEqualTo("(SETQ *PACKAGE* :CL-USER)");
		resolve(resolver, "(defpackage :mypkg (:use :common-lisp) (:export :f))");
		resolve(resolver, "(in-package :mypkg)");
		assertThat(resolve(resolver, "(car x)")).isEqualTo("(CAR MYPKG::X)");
	}

	@Test
	void builtinNicknamesResolveToRontolispAndLinalg() {
		PackageResolver resolver = new PackageResolver();
		assertThat(resolve(resolver, "(rl:version)")).isEqualTo("(RONTOLISP:VERSION)");
		assertThat(resolve(resolver, "(rl:json-parse s)")).isEqualTo("(RONTOLISP:JSON-PARSE S)");
		assertThat(resolve(resolver, "(la:zeros 2 2)")).isEqualTo("(LINALG:ZEROS 2 2)");
		assertThat(resolve(resolver, "(in-package :rl)")).isEqualTo("(SETQ *PACKAGE* :RONTOLISP)");
	}

	@Test
	void builtinNicknamesAreReservedLikePackageNames() {
		assertThatThrownBy(() -> resolve("(defpackage :rl)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("Package already exists: RL");
		assertThatThrownBy(() -> resolve("(defpackage :mypkg (:nicknames :la))"))
			.isInstanceOf(LispPackageException.class)
			.hasMessageContaining("Package already exists: LA");
	}

	@Test
	void defpackageUninternedSymbolDesignatorsAreAccepted() {
		// The portable defpackage idiom spells every designator #:name.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage #:mypkg (:use #:common-lisp) (:nicknames #:mp) (:export #:greet))");
		resolve(resolver, "(in-package #:mypkg)");
		assertThat(resolve(resolver, "(defun greet () (car x))")).isEqualTo("(DEFUN MYPKG:GREET NIL (CAR MYPKG::X))");
		assertThat(resolve(resolver, "(mp:greet)")).isEqualTo("(MYPKG:GREET)");
	}

	@Test
	void defpackageImportFromMapsToTheSourcePackage() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :base (:use :cl) (:export :pub))");
		resolve(resolver, "(defpackage :client (:use :cl) (:import-from :base :pub))");
		resolve(resolver, "(in-package :client)");
		// The imported name resolves unqualified to the source package's canonical
		// spelling, and client:pub redirects there too.
		assertThat(resolve(resolver, "(pub)")).isEqualTo("(BASE:PUB)");
		assertThat(resolve(resolver, "(client::pub)")).isEqualTo("(BASE:PUB)");
	}

	@Test
	void defpackageExportOfAnInheritedNameReExportsTheSourceSymbol() {
		// Common Lisp's (:use :base) + (:export #:pub) re-exports the very same BASE:PUB.
		// Resolution here is textual and resolveUnqualified checks the package's own
		// export list BEFORE the use list, so without the defpackage-time redirect
		// FRONT:PUB was a distinct name and every call to it was undefined -- which is
		// what postmodern (:use :s-sql) + (:export #:sql #:sql-compile) hit.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :base (:use :cl) (:export :pub))");
		resolve(resolver, "(defpackage :front (:use :cl :base) (:export :pub :own))");
		resolve(resolver, "(in-package :front)");
		assertThat(resolve(resolver, "(pub)")).isEqualTo("(BASE:PUB)");
		assertThat(resolve(resolver, "(front:pub)")).isEqualTo("(BASE:PUB)");
		// A name the package really owns is unaffected.
		assertThat(resolve(resolver, "(own)")).isEqualTo("(FRONT:OWN)");
	}

	@Test
	void quotedDataResolvesAgainstTheCurrentPackage() {
		// The reader interns a quoted datum's symbols in the current package, so a data
		// TABLE naming a macro of that package still names it after resolution.
		// postmodern's *result-styles* is exactly this: a defparameter of triples whose
		// third element the `query` macro splices into its own expansion.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :styles (:use :cl) (:export :run))");
		resolve(resolver, "(in-package :styles)");
		assertThat(resolve(resolver, "(defparameter *table* '((:rows reader all-rows)))"))
			.isEqualTo("(DEFPARAMETER STYLES::*TABLE* '((:ROWS STYLES::READER STYLES::ALL-ROWS)))");
		assertThat(resolve(resolver, "(defmacro all-rows (form) form)")).startsWith("(DEFMACRO STYLES::ALL-ROWS");
		// Keywords, t/nil and cl symbols keep their canonical spelling.
		assertThat(resolve(resolver, "'(:a nil t car)")).isEqualTo("'(:A NIL T CAR)");
		// Inside an instance or array literal too, quoted or not: a literal evaluates to
		// itself, so its contents are data wherever it stands.
		assertThat(resolve(resolver, "'#S(pt :x foo)")).isEqualTo("'#S(STYLES::PT :X STYLES::FOO)");
		assertThat(resolve(resolver, "(f #S(pt :x (foo #S(pt :y bar))))"))
			.isEqualTo("(STYLES::F #S(STYLES::PT :X (STYLES::FOO #S(STYLES::PT :Y STYLES::BAR))))");
		assertThat(resolve(resolver, "'#(foo #(bar) #S(pt))"))
			.isEqualTo("'#(STYLES::FOO #(STYLES::BAR) #S(STYLES::PT))");
		assertThat(resolve(resolver, "(f #(:a nil car foo) #2A((bar)))"))
			.isEqualTo("(STYLES::F #(:A NIL CAR STYLES::FOO) #2A((STYLES::BAR)))");
	}

	@Test
	void defpackageImportFromClWorksWithoutUsingCl() {
		// The (:import-from #:common-lisp ...) idiom of use-nothing libraries.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :bare (:import-from #:common-lisp #:car #:defun))");
		resolve(resolver, "(in-package :bare)");
		assertThat(resolve(resolver, "(car x)")).isEqualTo("(CAR BARE::X)");
		assertThat(resolve(resolver, "(cdr x)")).isEqualTo("(BARE::CDR BARE::X)");
	}

	@Test
	void defpackageImportFromUnknownPackageIsRejected() {
		assertThatThrownBy(() -> resolve("(defpackage :mypkg (:import-from :nosuch :f))"))
			.isInstanceOf(LispPackageException.class)
			.hasMessageContaining("No such package: NOSUCH");
		assertThatThrownBy(() -> resolve("(defpackage :mypkg (:import-from))")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining(":IMPORT-FROM expects a package name");
	}

	@Test
	void uninternedSymbolPassesThroughUnresolved() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(in-package :rontolisp)");
		assertThat(resolve(resolver, "#:g1")).isEqualTo("#:G1");
	}

	@Test
	void defpackageMalformedClauseIsRejected() {
		assertThatThrownBy(() -> resolve("(defpackage :mypkg :use)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("expects (:use ...) / (:export ...) clauses");
		assertThatThrownBy(() -> resolve("(defpackage)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("DEFPACKAGE expects at least 1 argument, got 0");
		assertThatThrownBy(() -> resolve("(defpackage (car x))")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("DEFPACKAGE expects a package name");
		// A dotted clause or option list is a type-error of LIST carrying the value that
		// ends it (SBCL), not an accepted form.
		assertThatThrownBy(() -> resolve("(defpackage :mypkg (:use . :cl))")).isInstanceOf(LispPackageException.class)
			.satisfies(
					ex -> assertThat(java.util.Objects.requireNonNull(((LispPackageException) ex).dottedTail()).print())
						.isEqualTo(":CL"));
		assertThatThrownBy(() -> resolve("(defpackage :mypkg . :use)")).isInstanceOf(LispPackageException.class)
			.satisfies(
					ex -> assertThat(java.util.Objects.requireNonNull(((LispPackageException) ex).dottedTail()).print())
						.isEqualTo(":USE"));
		assertThatThrownBy(() -> resolve("(in-package :cl-user :cl)")).isInstanceOf(LispPackageException.class)
			.satisfies(ex -> assertThat(((LispPackageException) ex).programFailure()).isTrue());
	}

	@Test
	void defpackageNestedIsLeftVerbatimForTheRuntimeTier() {
		// A non-top-level defpackage runs when its enclosing form runs, so the pass
		// leaves it exactly as written -- clauses included, since they are literal
		// data the registration reads, not code. The interpreter registers it then
		// (LispEvaluatorTest#nonTopLevelDefpackageRegistersARuntimePackage).
		assertThat(resolve("(print (defpackage :mypkg (:use :cl) (:export #:go)))"))
			.isEqualTo("(PRINT (DEFPACKAGE :MYPKG (:USE :CL) (:EXPORT #:GO)))");
		// The compile path defines it when it reads it, so the forms after it spell its
		// symbols, and the form answers the package -- or, in a program that can delete
		// a package of its own, runs the definition again, which brings a deleted one
		// back.
		String program = "(defun set-up () (defpackage :mypkg (:use :cl) (:export #:hello)))\n(print 'mypkg:hello)\n";
		assertThat(new PackageResolver().resolveProgram(LispReader.readAllFromString(program, Features.INTERPRETER))
			.stream()
			.map(LispVal::print)).containsExactly("(DEFUN SET-UP NIL :MYPKG)", "(PRINT 'MYPKG:HELLO)");
		assertThat(new PackageResolver()
			.resolveProgram(LispReader.readAllFromString(program + "(delete-package :mypkg)", Features.INTERPRETER))
			.getFirst()
			.print()).isEqualTo("(DEFUN SET-UP NIL (%DEFPACKAGE-RUN '(\"MYPKG\" (:USE \"CL\") (:EXPORT \"HELLO\"))))");
	}

	@Test
	void defpackageInternClauseOwnsTheNamesWithoutExportingThem() {
		PackageResolver resolver = new PackageResolver();
		assertThat(resolve(resolver, "(defpackage :dspkg (:use) (:intern \"C\" \"D\") (:export \"A\"))"))
			.isEqualTo(":DSPKG");
		assertThat(resolver.memberStatus("DSPKG", "C")).isEqualTo(":INTERNAL");
		assertThat(resolver.memberStatus("DSPKG", "A")).isEqualTo(":EXTERNAL");
		assertThat(resolver.memberStatus("DSPKG", "ZZ")).isNull();
	}

	@Test
	void defpackageClauseViolationsAreHardErrorsAtTopLevel() {
		// A TOP-LEVEL defpackage is the read/compile-time directive: its clause
		// violations stay LispPackageException (no handler exists yet), now typed so
		// a non-top-level one can become the condition CL names.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :dcv-g (:use) (:export \"A\"))");
		assertThatThrownBy(() -> resolve(resolver, "(defpackage :dcv1 (:use) (:size 1) (:size 2))"))
			.isInstanceOf(DefpackageException.class)
			.hasMessageContaining(":SIZE");
		assertThatThrownBy(
				() -> resolve(resolver, "(defpackage :dcv2 (:use) (:shadow \"A\") (:import-from :dcv-g \"A\"))"))
			.isInstanceOfSatisfying(DefpackageException.class,
					ex -> assertThat(ex.kind()).isEqualTo(DefpackageException.Kind.PROGRAM_ERROR))
			.hasMessageContaining("disjoint");
		assertThatThrownBy(() -> resolve(resolver, "(defpackage :dcv3 (:use) (:import-from :dcv-g \"NOPE\"))"))
			.isInstanceOfSatisfying(DefpackageException.class, ex -> {
				assertThat(ex.kind()).isEqualTo(DefpackageException.Kind.PACKAGE_ERROR);
				assertThat(ex.designator()).isEqualTo("DCV-G");
				assertThat(ex.missingSymbol()).isEqualTo("NOPE");
			});
		assertThat(resolver.findPackageName("DCV2")).isNull();
		// A built-in (pre-seeded) package is never checked: its declared members are
		// not the whole of it.
		assertThat(resolve(resolver, "(defpackage :dcv4 (:use) (:import-from :cl-user #:dcv-anything))"))
			.isEqualTo(":DCV4");
	}

	@Test
	void defpackageDesignatorsAcceptCharacters() {
		// CLHS glossary: a character is a string designator, so #\H names the
		// package "H" and #\F the symbol "F" -- the spelling the defpackage tests
		// of the ANSI suite use for every clause.
		PackageResolver resolver = new PackageResolver();
		assertThat(resolve(resolver, "(defpackage #\\H (:use) (:nicknames #\\J) (:export #\\F))")).isEqualTo(":H");
		assertThat(resolver.findPackageName("J")).isEqualTo("H");
		assertThat(resolver.memberStatus("H", "F")).isEqualTo(":EXTERNAL");
	}

	@Test
	void interpreterDefpackageProductsJoinTheRuntimeTier() {
		// Resolved one form at a time (the interpreter's live registry, nothing
		// baked), so the package may be renamed and deleted again. The compile
		// path's resolveProgram mints read/compile-time packages instead.
		PackageResolver live = new PackageResolver();
		resolve(live, "(defpackage :tearable)");
		assertThat(live.deleteRuntimePackage("TEARABLE")).isEqualTo("TEARABLE");
		PackageResolver compiled = new PackageResolver();
		compiled.resolveProgram(LispReader.readAllFromString("(defpackage :baked)", Features.INTERPRETER));
		assertThatThrownBy(() -> compiled.deleteRuntimePackage("BAKED")).isInstanceOf(RuntimePackageException.class)
			.hasMessageContaining("DELETE-PACKAGE: cannot delete read/compile-time package: BAKED");
	}

	@Test
	void unusePackageDirectiveNarrowsTheUseList() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :upkg (:use :cl) (:export #:foo))");
		resolve(resolver, "(use-package :upkg)");
		assertThat(resolve(resolver, "(foo)")).isEqualTo("(UPKG:FOO)");
		assertThat(resolve(resolver, "(unuse-package :upkg)")).isEqualTo("T");
		assertThat(resolve(resolver, "(foo)")).isEqualTo("(FOO)");
		// Unusing something that is not used is a no-op, as in Common Lisp.
		assertThat(resolve(resolver, "(unuse-package :upkg)")).isEqualTo("T");
	}

	@Test
	void unusePackageAcceptsADesignatorListATargetAndRejectsUnknownNames() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :uapkg (:use :cl) (:export #:af))");
		resolve(resolver, "(defpackage :ubpkg (:use :cl) (:export #:bf))");
		resolve(resolver, "(defpackage :ucpkg (:use :cl :uapkg :ubpkg))");
		resolve(resolver, "(in-package :ucpkg)");
		assertThat(resolve(resolver, "(list (af) (bf))")).isEqualTo("(LIST (UAPKG:AF) (UBPKG:BF))");
		resolve(resolver, "(in-package :cl-user)");
		assertThat(resolve(resolver, "(unuse-package '(:uapkg \"UBPKG\") :ucpkg)")).isEqualTo("T");
		resolve(resolver, "(in-package :ucpkg)");
		assertThat(resolve(resolver, "(list (af) (bf))")).isEqualTo("(LIST (UCPKG::AF) (UCPKG::BF))");
		assertThatThrownBy(() -> resolve("(unuse-package :nosuch)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("No such package: NOSUCH");
	}

	@Test
	void aPackageDirectiveOfAComputedDesignatorABadArityOrADottedListStaysARuntimeCall() {
		// Nothing to consume at compile time; and the arity and the dotted list are the
		// FUNCTION's errors to signal (a catchable program-error, a type-error), not
		// this pass's.
		for (String call : List.of("(UNUSE-PACKAGE (FIND-MY-PACKAGE))", "(UNUSE-PACKAGE)",
				"(USE-PACKAGE '(:CL . :KEYWORD))", "(EXPORT '(A . B))", "(IMPORT '(A . B))", "(SHADOW (NAMES))",
				"(SHADOW 'A (TARGET))", "(SHADOW)", "(SHADOW '(A . B))", "(SHADOW '(A 1))", "(UNINTERN (NAME))",
				"(UNINTERN \"A\")", "(UNINTERN '(A))")) {
			assertThat(resolve(call)).isEqualTo(call);
		}
		assertThatThrownBy(() -> resolve("(shadow 'a :nosuch)")).isInstanceOf(LispPackageException.class)
			.hasMessageContaining("No such package: NOSUCH");
	}

	@Test
	void aPackagesOwnFunctionOfAPackageOperatorsNameIsNoDirective() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :own-ops (:use :cl) (:shadow #:export #:import #:shadow #:shadowing-import"
				+ " #:unexport #:unintern #:unuse-package #:use-package))");
		resolve(resolver, "(defpackage :no-cl (:use))");
		for (String operator : List.of("EXPORT", "IMPORT", "SHADOW", "SHADOWING-IMPORT", "UNEXPORT", "UNINTERN",
				"UNUSE-PACKAGE", "USE-PACKAGE")) {
			resolve(resolver, "(in-package :own-ops)");
			assertThat(resolve(resolver, "(" + operator + " 'cl)"))
				.isEqualTo("(OWN-OPS::" + operator + " 'OWN-OPS::CL)");
			assertThat(resolve(resolver, "(cl:" + operator + " 'cl)")).isEqualTo("T");
			resolve(resolver, "(in-package :no-cl)");
			assertThat(resolve(resolver, "(" + operator + " \"CL\")")).isEqualTo("(NO-CL::" + operator + " \"CL\")");
			resolve(resolver, "(cl:in-package :cl-user)");
			assertThat(resolve(resolver, "(own-ops::" + operator + " 'cl)"))
				.isEqualTo("(OWN-OPS::" + operator + " 'CL)");
			// What an eval is handed has been read: a bare operator is cl's anywhere.
			resolve(resolver, "(in-package :own-ops)");
			assertThat(resolver.resolveDatum(LispReader.readFromString("(" + operator + " 'cl)")).print())
				.isEqualTo("UNINTERN".equals(operator) ? "NIL" : "T");
		}
	}

	@Test
	void defpackageQuotedDatumIsLeftUntouched() {
		assertThat(resolve("'(defpackage :mypkg)")).isEqualTo("'(DEFPACKAGE :MYPKG)");
	}

	@Test
	void aLocalNicknameReadsInThePackageThatHasIt() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage #:t1 (:use #:cl) (:export #:run))");
		resolve(resolver, "(defpackage #:t2 (:use #:cl) (:export #:run))");
		resolve(resolver, "(defpackage #:a (:use #:cl) (:local-nicknames (#:n #:t1) (#:bt #:t1) (#:t2 #:t1)))");
		resolve(resolver, "(defpackage #:b (:use #:cl) (:local-nicknames (#:n #:t2)))");
		assertThatThrownBy(() -> resolve(resolver, "(n:run)")).isInstanceOf(LispPackageException.class);
		assertThat(resolve(resolver, "(bt:make-lock)")).isEqualTo("(BORDEAUX-THREADS:MAKE-LOCK)");
		resolve(resolver, "(in-package #:a)");
		assertThat(resolve(resolver, "'(n:run bt:run t2:run t1:run)")).isEqualTo("'(T1:RUN T1:RUN T1:RUN T1:RUN)");
		assertThat(resolver.findPackageName("N")).isEqualTo("T1");
		assertThat(resolver.findGlobalPackageName("N")).isNull();
		resolve(resolver, "(in-package #:b)");
		assertThat(resolve(resolver, "(n:run)")).isEqualTo("(T2:RUN)");
		assertThat(resolver.findGlobalPackageName("BT")).isEqualTo("BORDEAUX-THREADS");
	}

	@Test
	void aReadThroughLocalNicknamesReadsTheSameAgainAndAResolvedSymbolIsSpelledToReadAsItself() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage #:t1 (:use #:cl) (:export #:run))");
		resolve(resolver, "(defpackage #:t2 (:use #:cl) (:export #:run))");
		resolve(resolver, "(defpackage #:swap (:use #:cl) (:local-nicknames (#:t1 #:t2) (#:t2 #:t1)))");
		resolve(resolver, "(in-package #:swap)");
		LispVal once = resolver.readLocalNicknames(LispReader.readFromString("(t1:run t2::run)"));
		assertThat(resolver.readLocalNicknames(once)).isSameAs(once);
		assertThat(resolver.resolve(once).print()).isEqualTo("(T2:RUN T1:RUN)");
		String emitted = resolver.emittedSpelling(new LispSymbol("T1:RUN"));
		assertThat(emitted).isNotEqualTo("T1:RUN");
		assertThat(resolver.resolve(new LispSymbol(emitted)).print()).isEqualTo("T1:RUN");
		assertThat(resolver.emittedSpelling(new LispSymbol("OTHER:RUN"))).isEqualTo("OTHER:RUN");
		assertThat(resolver.emittedSpelling(new LispSymbol("CAR"))).isEqualTo("CAR");
		assertThat(resolver.emittedSpelling(new LispSymbol("FROM-CL-USER"))).isEqualTo("CL-USER::FROM-CL-USER");
		assertThat(resolver.emittedSpelling(new LispSymbol(":KEY"))).isEqualTo(":KEY");
		assertThat(resolver.emittedSpelling(new LispSymbol("#:UNINTERNED"))).isEqualTo("#:UNINTERNED");
	}

	@Test
	void aPackageCannotHaveEveryLocalNickname() {
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage #:t1 (:use #:cl))");
		resolve(resolver, "(defpackage #:t2 (:use #:cl))");
		for (String clause : List.of("(#:short #:no-such-package)", "(#:cl #:t1)", "(#:common-lisp #:t1)",
				"(#:keyword #:t1)", "(#:my-app #:t1)", "(#:x #:t1) (#:x #:t2)")) {
			assertThatThrownBy(
					() -> resolve(resolver, "(defpackage #:my-app (:use #:cl) (:local-nicknames " + clause + "))"))
				.isInstanceOf(DefpackageException.class);
		}
		resolve(resolver, "(defpackage #:me (:use #:cl) (:local-nicknames (#:self #:me) (#:x #:t1) (#:x #:t1)))");
		assertThat(resolver.localNicknames("ME")).containsOnly(Map.entry("SELF", "ME"), Map.entry("X", "T1"));
		// A definition over the package states them all again.
		resolve(resolver, "(defpackage #:me (:use #:cl) (:local-nicknames (#:y #:t2)))");
		assertThat(resolver.localNicknames("ME")).containsOnly(Map.entry("Y", "T2"));
		resolve(resolver, "(defpackage #:me (:use #:cl))");
		assertThat(resolver.localNicknames("ME")).isEmpty();
	}

	@Test
	void aLiteralLocalNicknameDirectiveIsConsumedAndNamesThePackageThatHasIt() {
		// A literal top-level add or remove takes effect for the forms after it, and is
		// replaced by the function's answer. The second argument of a remove is the
		// package that has the nickname, not the one it names.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage #:com.example.a (:use #:cl) (:export #:run))");
		resolve(resolver, "(defpackage #:com.example.b (:use #:cl))");
		assertThat(resolve(resolver, "(uiop:add-package-local-nickname '#:s '#:com.example.a)")).isEqualTo("':CL-USER");
		assertThat(resolve(resolver, "(s:run)")).isEqualTo("(COM.EXAMPLE.A:RUN)");
		assertThat(resolve(resolver, "(uiop:remove-package-local-nickname '#:s '#:com.example.a)")).isEqualTo("NIL");
		assertThat(resolve(resolver, "(uiop:remove-package-local-nickname '#:s)")).isEqualTo("T");
		assertThatThrownBy(() -> resolve(resolver, "(s:run)")).isInstanceOf(LispPackageException.class);
		assertThat(resolve(resolver, "(uiop:remove-package-local-nickname '#:s)")).isEqualTo("NIL");
		assertThat(resolve(resolver, "(uiop:add-package-local-nickname '#:s '#:com.example.a '#:com.example.b)"))
			.isEqualTo("':COM.EXAMPLE.B");
		assertThat(resolver.localNicknames("COM.EXAMPLE.B")).containsOnly(Map.entry("S", "COM.EXAMPLE.A"));
		assertThat(resolve(resolver, "(uiop:remove-package-local-nickname '#:s '#:com.example.b)")).isEqualTo("T");
		assertThatThrownBy(() -> resolve(resolver, "(uiop:add-package-local-nickname \"CL\" '#:com.example.a)"))
			.isInstanceOf(RuntimePackageException.class);
	}

	@Test
	void aCompiledProgramLeavesEntriesForItsNicknamesAndFoldsNoDesignatorThatMayBeOne() {
		List<LispVal> resolved = new PackageResolver().resolveProgram(LispReader.readAllFromString("""
				(defpackage #:t1 (:use #:cl))
				(defpackage #:a (:use #:cl) (:local-nicknames (#:n #:t1)))
				(uiop:add-package-local-nickname '#:m '#:t1)
				(uiop:remove-package-local-nickname '#:m)
				(find-package "N")
				(find-package "M")
				(find-package :t1)
				(intern "X" "N")
				(intern "X" :t1)
				""", Features.INTERPRETER));
		assertThat(resolved.stream().map(LispVal::print)).containsExactly(":T1",
				"(%LOCAL-NICKNAME-DEFINE \"A\" '((\"N\" . \"T1\")))", "(%LOCAL-NICKNAME-PUT \"CL-USER\" \"M\" \"T1\")",
				"(%LOCAL-NICKNAME-PUT \"CL-USER\" \"M\" NIL)", "(FIND-PACKAGE \"N\")", "(FIND-PACKAGE \"M\")", "':T1",
				"(IF (%LOCAL-NICKNAME-FIND \"N\") (INTERN \"X\" (FIND-PACKAGE \"N\")) (INTERN \"X\" \"N\"))",
				"(INTERN \"X\" :T1)");
		// A computed add can name anything but the three no package can have.
		resolved = new PackageResolver().resolveProgram(LispReader.readAllFromString("""
				(defpackage #:t1 (:use #:cl))
				(uiop:add-package-local-nickname (car '("N")) '#:t1)
				(find-package :t1)
				(find-package :keyword)
				""", Features.INTERPRETER));
		assertThat(resolved.get(2).print()).isEqualTo("(FIND-PACKAGE :T1)");
		assertThat(resolved.get(3).print()).isEqualTo("':KEYWORD");
	}

	@Test
	void uiopRemovePackageLocalNicknameWithAComputedNicknameStaysACall() {
		// A non-literal nickname is a runtime call only the interpreter serves, so
		// resolution leaves it alone.
		assertThat(resolve("(uiop:remove-package-local-nickname (car '(#:s)))"))
			.isEqualTo("(UIOP/PACKAGE-LOCAL-NICKNAMES:REMOVE-PACKAGE-LOCAL-NICKNAME (CAR '(#:S)))");
	}

	@Test
	void variableNamedQuoteDoesNotSwallowTheFollowingArgument() {
		// A call tail beginning with a variable named `quote` must not be re-read as
		// the (quote DATUM) special form: the following argument is code (s-sql's
		// :copy op binds a `quote` group and does (when quote (sql-expand ...))).
		PackageRegistry registry = new PackageRegistry();
		registry.define(new LispPackage("RP", List.of(LispNames.CL_PKG), Set.of()));
		PackageResolver resolver = new PackageResolver(registry);
		resolve(resolver, "(in-package rp)");
		assertThat(resolve(resolver, "(when quote (my-fn (car quote)))"))
			.isEqualTo("(WHEN QUOTE (RP::MY-FN (CAR QUOTE)))");
		// A lambda list (quote) is data in binding position, not a quote form.
		assertThat(resolve(resolver, "(defun use-q (quote) (my-fn (car quote)))"))
			.isEqualTo("(DEFUN RP::USE-Q (QUOTE) (RP::MY-FN (CAR QUOTE)))");
		// A genuine (quote DATUM) element keeps the data exemption.
		assertThat(resolve(resolver, "(my-fn 'some-list)")).isEqualTo("(RP::MY-FN 'RP::SOME-LIST)");
		// Nor is a list a variable named like an operator the resolver lowers heads.
		assertThat(resolve(resolver,
				"(defun f (defpackage &optional (in-package \"A\")) (let ((find-package \"A\") (defstruct 1))"
						+ " (cond (defstruct (list defpackage in-package find-package)))))"))
			.isEqualTo(
					"(DEFUN RP::F (DEFPACKAGE &OPTIONAL (IN-PACKAGE \"A\")) (LET ((FIND-PACKAGE \"A\") (DEFSTRUCT 1))"
							+ " (COND (DEFSTRUCT (LIST DEFPACKAGE IN-PACKAGE FIND-PACKAGE)))))");
		assertThat(resolve(resolver, "(loop for a = 1 and (in-package b) in l collect (list a in-package b))"))
			.isEqualTo("(LOOP RP::FOR RP::A = 1 AND (IN-PACKAGE RP::B) RP::IN RP::L RP::COLLECT"
					+ " (LIST RP::A IN-PACKAGE RP::B))");
	}

	@Test
	void doubleColonReachesTheInheritedClSymbol() {
		// pkg::name reaches any symbol ACCESSIBLE in pkg, including one inherited
		// from cl: cl-postgres::write-string IS cl:write-string (s-sql spells it so).
		PackageRegistry registry = new PackageRegistry();
		registry.define(new LispPackage("RP", List.of(LispNames.CL_PKG), Set.of()));
		PackageResolver resolver = new PackageResolver(registry);
		assertThat(resolve(resolver, "(rp::write-string s)")).isEqualTo("(WRITE-STRING S)");
		// A member the package owns stays its own internal symbol.
		resolve(resolver, "(in-package rp)");
		resolve(resolver, "(defun my-own (x) x)");
		resolve(resolver, "(in-package cl-user)");
		assertThat(resolve(resolver, "(rp::my-own 1)")).isEqualTo("(RP::MY-OWN 1)");
	}

	@Test
	void newPackageInRegistryResolvesViaUseListAndQualifiesOwnSymbols() {
		// Extensibility: registering a package that uses rontolisp makes its symbols
		// (version) visible unqualified, and the resolution logic is unchanged.
		PackageRegistry registry = new PackageRegistry();
		registry.define(new LispPackage("MYPKG", List.of(LispNames.RONTOLISP_PKG), Set.of("GREET")));
		PackageResolver resolver = new PackageResolver(registry);
		resolve(resolver, "(in-package mypkg)");
		assertThat(resolve(resolver, "(version)")).isEqualTo("(RONTOLISP:VERSION)");
		assertThat(resolve(resolver, "(greet)")).isEqualTo("(MYPKG:GREET)");
		// x is not registered in MYPKG, so it is internal: the canonical spelling is
		// MYPKG::X.
		assertThat(resolve(resolver, "(cl:car x)")).isEqualTo("(CAR MYPKG::X)");
	}

	@Test
	void bareLowerKebabWitImportNameResolvesAgainstAHandWrittenUppercaseExport() {
		// A HAND-WRITTEN defpackage -- read through the normal upcasing reader, so its
		// :export entry is CREATE-SHADER -- with a lower-kebab definition injected into
		// it as AST rather than read from source, which is how a name reaches this
		// method without having passed the reader at all (unlike
		// wasmImportQuotedNameResolvesInCurrentPackage above, whose `'create-shader` is
		// SOURCE TEXT and therefore already upcased). A call site `(gl:create-shader
		// ...)` elsewhere in the program resolves to GL:CREATE-SHADER (external,
		// uppercase member); the bare reference must resolve to the exact same symbol,
		// or the compiled function is defined under one name and called under another --
		// undefined-function silently downgraded to a WASM "call-time error" stub that
		// traps at runtime.
		//
		// A safety net rather than the wit-import path: the directive itself now names a
		// package-less binding the READER's spelling of its WIT label (.kb/wit.md),
		// because the retry here only reaches a name the package DECLARES -- gl.lisp's
		// unexported `fail` matched neither retry, and the error path behind it was
		// shaken out of every browser demo unnoticed.
		PackageResolver resolver = new PackageResolver();
		resolve(resolver, "(defpackage :gl (:use :cl) (:export :create-shader))");
		resolve(resolver, "(in-package :gl)");
		assertThat(resolver.resolve(new LispSymbol("create-shader"))).isEqualTo(new LispSymbol("GL:CREATE-SHADER"));
	}

	@Test
	void aRewrittenFormKeepsTheSourcePositionOfTheFormItResolved() {
		// The cons-identity rule (.kb/source-positions.md) covers a form nothing
		// resolved differently; this is the other half. Under (in-package :probe)
		// essentially every form IS rewritten -- an unqualified name resolves to the
		// package's canonical spelling -- so
		// without inheritance the whole file, from the top-level form down, is conses
		// the provenance table has never seen, and every post-read error about it
		// reports with no position at all.
		SourceProvenance.startRecording();
		try {
			List<LispVal> program = LispReader.readAllFromString("""
					(defpackage :probe
					  (:use :cl))
					(in-package :probe)
					(defun g (x)
					  (list *package* (helper x)))
					""", Features.JVM, "prog.lisp");
			List<LispVal> resolved = new PackageResolver().resolveProgram(program);
			LispVal defun = resolved.get(2);
			assertThat(defun.print())
				.isEqualTo("(DEFUN PROBE::G (PROBE::X) (LIST *PACKAGE* (PROBE::HELPER PROBE::X)))");
			assertThat(SourceProvenance.locate(defun)).isEqualTo(new SourceLocation("prog.lisp", 4, 1));
			LispVal body = ((LispCons) ((LispCons) ((LispCons) defun).cdr()).cdr()).cdr();
			assertThat(SourceProvenance.locate(((LispCons) body).car()))
				.isEqualTo(new SourceLocation("prog.lisp", 5, 3));
		}
		finally {
			SourceProvenance.stopRecording();
		}
	}

	@Test
	void printsBareFollowsAccessibilityInTheCurrentPackage() {
		// The printer's question (CLHS 22.1.3.3.1), answered the way a reference is
		// resolved: a qualified symbol prints bare when an unqualified reference to its
		// name in the current package resolves to it.
		PackageResolver resolver = new PackageResolver();
		resolver.resolveProgram(LispReader.readAllFromString("""
				(defpackage :spa-lib (:use :cl) (:export #:fn) (:intern #:helper))
				(defpackage :spa-lib2 (:use :cl) (:export #:other))
				(defpackage :spa-mid (:use :cl :spa-lib) (:export #:fn))
				(defpackage :spa-app (:use :cl :spa-lib :spa-lib2) (:import-from :spa-lib #:helper) (:shadow #:other))
				(defpackage :spa-app2 (:use :cl :spa-mid))
				"""));
		resolver.setCurrentPackage("SPA-APP");
		assertThat(resolver.printsBare("SPA-APP::OWN-FN")).isTrue();
		assertThat(resolver.printsBare("SPA-LIB:FN")).isTrue();
		assertThat(resolver.printsBare("SPA-LIB::HELPER")).isTrue();
		assertThat(resolver.printsBare("SPA-LIB::INTERNAL")).isFalse();
		assertThat(resolver.printsBare("SPA-LIB2:OTHER")).isFalse();
		assertThat(resolver.printsBare(":KW")).isTrue();
		assertThat(resolver.printsBare("#:G1")).isTrue();
		assertThat(resolver.printsBare("CAR")).isTrue();
		assertThat(resolver.currentPackageIsPristineClUser()).isFalse();
		resolver.setCurrentPackage("SPA-APP2");
		assertThat(resolver.printsBare("SPA-LIB:FN")).isTrue();
		assertThat(resolver.printsBare("SPA-APP::OWN-FN")).isFalse();
		resolver.setCurrentPackage("CL-USER");
		assertThat(resolver.printsBare("SPA-LIB:FN")).isFalse();
		assertThat(resolver.currentPackageIsPristineClUser()).isTrue();
	}

	@Test
	void aBareSymbolPrintsTheQualifierOfItsHomeWhereThePackageReadsAnother() {
		// A bare spelling is a cl or a cl-user symbol. A package using cl inherits nil, t
		// and the standard names without an operator; a package that uses no cl, or
		// shadows a name, reads another symbol; a cl-user symbol is nobody else's.
		PackageResolver resolver = new PackageResolver();
		resolver.resolveProgram(LispReader.readAllFromString("""
				(defpackage :bsp-none (:use) (:import-from :cl #:cons))
				(defpackage :bsp-shadow (:use :cl) (:shadow #:car))
				(defpackage :bsp-exporter (:use :cl) (:export #:car #:list))
				(defpackage :bsp-via (:use :bsp-exporter))
				"""));
		String cl = SymbolPrintTable.CL_PREFIX;
		String clUser = SymbolPrintTable.CL_USER_PREFIX;
		resolver.setCurrentPackage("CL-USER");
		assertThat(resolver.bareSymbolPrefix("CAR")).isNull();
		assertThat(resolver.bareSymbolPrefix("FOO")).isNull();
		resolver.setCurrentPackage("BSP-NONE");
		assertThat(resolver.bareSymbolPrefix("CAR")).isEqualTo(cl);
		assertThat(resolver.bareSymbolPrefix("NIL")).isEqualTo(cl);
		assertThat(resolver.bareSymbolPrefix("FOO")).isEqualTo(clUser);
		assertThat(resolver.bareSymbolPrefix("CONS")).isNull();
		assertThat(resolver.bareSymbolPrefix("QUOTE")).isEqualTo(cl);
		assertThat(resolver.bareSymbolPrefix("&OPTIONAL")).isNull();
		// An instance's tag is what the type name is peeled off of, no symbol of a home,
		// and a spelling holding a qualifier is not a bare one.
		assertThat(resolver.bareSymbolPrefix("%class-FOO")).isNull();
		assertThat(resolver.bareSymbolPrefix("%struct-FOO")).isNull();
		assertThat(resolver.bareSymbolPrefix("%class-GEOM:SOLID")).isNull();
		assertThat(resolver.bareSymbolPrefix("a:b")).isNull();
		resolver.setCurrentPackage("BSP-SHADOW");
		assertThat(resolver.bareSymbolPrefix("CAR")).isEqualTo(cl);
		assertThat(resolver.bareSymbolPrefix("CDR")).isNull();
		assertThat(resolver.bareSymbolPrefix("NIL")).isNull();
		assertThat(resolver.bareSymbolPrefix("FIND-METHOD")).isNull();
		assertThat(resolver.bareSymbolPrefix("FOO")).isEqualTo(clUser);
		resolver.setCurrentPackage("BSP-VIA");
		assertThat(resolver.bareSymbolPrefix("CAR")).isNull();
		assertThat(resolver.bareSymbolPrefix("CDR")).isEqualTo(cl);
	}

	@Test
	void symbolPrintTableCarriesTheCorrectionsForTheSymbolsTheProgramSpells() {
		// The compile paths bake the use lists and, per package, the symbols the
		// structural rule (own, or used-and-external) gets wrong: an imported internal
		// and a symbol re-exported through an intermediate package are EXTRA, a shadowed
		// name is EXCLUDED. Computed over the symbols that occur in the resolved program.
		PackageResolver resolver = new PackageResolver();
		List<LispVal> resolved = resolver.resolveProgram(LispReader.readAllFromString("""
				(defpackage :spa-lib (:use :cl) (:export #:fn) (:intern #:helper))
				(defpackage :spa-lib2 (:use :cl) (:export #:other))
				(defpackage :spa-mid (:use :cl :spa-lib) (:export #:fn))
				(defpackage :spa-app (:use :cl :spa-lib :spa-lib2) (:import-from :spa-lib #:helper) (:shadow #:other))
				(defpackage :spa-app2 (:use :cl :spa-mid))
				(defpackage :spa-none (:use) (:import-from :cl #:cons))
				(defpackage :spa-shadow (:use :cl) (:shadow #:car))
				(defpackage :spa-exporter (:use :cl) (:export #:car))
				(defpackage :spa-via (:use :spa-exporter))
				(in-package :spa-app)
				(print (list 'fn 'helper 'other 'spa-lib2:other 'spa-lib::internal))
				(in-package :spa-app2)
				(print 'spa-lib:fn)
				(in-package :cl-user)
				(defstruct spa-struct a)
				(print (list 'spa-quoted 'car 'uiop:getenv 'closer-mop:class-slots))
				(defun spa-code (spa-variable) spa-variable)
				"""));
		SymbolPrintTable table = resolver.symbolPrintTable(resolved,
				new CurrentPackages(Set.of(CurrentPackages.KEYWORD), true, false, false), Map.of());
		// The bare half: what the program can print of cl-user's and of cl's, and per
		// package what differs from the rule.
		assertThat(table.clUserSymbols()).containsExactly("SPA-STRUCT", "SPA-QUOTED");
		assertThat(table.standardSymbols()).containsExactly("NIL", "T", "STREAM", "CAR");
		assertThat(table.noClPackages()).containsExactly("KEYWORD", "SPA-NONE", "SPA-VIA");
		assertThat(table.clPackages()).contains("SPA-SHADOW", "CL").doesNotContain("SPA-NONE", "CL-USER");
		assertThat(table.bareExtra()).containsOnly(Map.entry("SPA-VIA", List.of("CAR")));
		assertThat(table.bareExcluded()).containsEntry("SPA-SHADOW", List.of("CAR"));
		assertThat(table.rows()).containsEntry("SPA-APP", List.of("SPA-APP", "SPA-LIB", "SPA-LIB2"))
			.containsEntry("SPA-APP2", List.of("SPA-APP2", "SPA-MID"))
			.doesNotContainKeys("CL-USER", "SPA-NONE");
		assertThat(table.extra()).containsEntry("SPA-APP", List.of("SPA-LIB::HELPER"))
			.containsEntry("SPA-APP2", List.of("SPA-LIB:FN"));
		assertThat(table.excluded()).containsEntry("SPA-APP", List.of("SPA-LIB2:OTHER"));
		assertThat(table.excluded()).doesNotContainKey("SPA-APP2");
		assertThat(table.clUserPristine()).isTrue();
		// Nothing of a package the program cannot make current. Where it can print a name
		// it does not spell, the table of the standard names in the place of the spelled
		// ones, and what a package imports of them.
		SymbolPrintTable named = resolver.symbolPrintTable(resolved,
				new CurrentPackages(Set.of("SPA-NONE", "SPA-VIA"), false, false, true), Map.of());
		assertThat(named.noClPackages()).containsExactly("SPA-NONE", "SPA-VIA");
		assertThat(named.bareExtra()).containsEntry("SPA-NONE", List.of("CONS"));
		assertThat(named.standardNames()).isTrue();
		assertThat(named.standardSymbols()).isEmpty();
		assertThat(named.rows()).containsOnlyKeys("SPA-VIA");
		assertThat(named.extra()).isEmpty();
		// An evaluated form can enter any package the program defines, and a built-in one
		// a value names.
		SymbolPrintTable evaluated = resolver.symbolPrintTable(resolved,
				new CurrentPackages(Set.of("UIOP"), false, true, false), Map.of());
		assertThat(evaluated.extra()).containsOnlyKeys("SPA-APP", "SPA-APP2", "UIOP");
		assertThat(table.extra()).containsKeys("UIOP", "CLOSER-COMMON-LISP");
		// A name a string literal spells is a symbol of each package it can be read in.
		// One that prints in cl-user alone needs no telling, nor does one beside the
		// table of the standard names.
		Map<String, Set<String>> held = new LinkedHashMap<>();
		List.of("CAR", "HELPER", "SPA-LIB2:OTHER", ":K", "#:U").forEach(name -> held.put(name, Set.of()));
		List.of("SPA-INSIDE", "CL-USER::SPA-USER", "CL-USER::a:b").forEach(name -> held.put(name, Set.of("CL-USER")));
		held.put("SPA-EARLY", Set.of("SPA-APP"));
		SymbolPrintTable read = resolver.symbolPrintTable(List.of(),
				new CurrentPackages(Set.of("SPA-APP"), false, false, true), held);
		assertThat(read.extra()).containsOnly(Map.entry("SPA-APP", List.of("SPA-LIB::HELPER")));
		assertThat(read.excluded()).containsOnly(Map.entry("SPA-APP", List.of("SPA-LIB2:OTHER")));
		assertThat(read.clUserSymbols()).containsExactly("HELPER", "SPA-USER", "a:b");
		assertThat(
				resolver.symbolPrintTable(List.of(), new CurrentPackages(Set.of("SPA-NONE"), false, false, true), held)
					.clUserSymbols())
			.isEmpty();
	}

	@Test
	void runtimePackageCreateDeleteRename() {
		// The runtime tier (.kb/packages.md): an empty package with a use list and
		// nicknames, all upcased like the reader would, rename replacing the
		// nicknames, delete dropping the registration and its nicknames.
		PackageResolver resolver = new PackageResolver();
		assertThat(resolver.createRuntimePackage("rp", List.of("CL"), List.of("rpn"))).isEqualTo("RP");
		assertThat(resolver.findPackageName("RPN")).isEqualTo("RP");
		assertThat(resolver.runtimePackageNicknames("RP")).containsExactly("RPN");
		assertThatThrownBy(() -> resolver.createRuntimePackage("rp", List.of(), List.of()))
			.isInstanceOf(RuntimePackageException.class)
			.hasMessageContaining("MAKE-PACKAGE: package already exists: RP");
		assertThatThrownBy(() -> resolver.createRuntimePackage("rp2", List.of("nope"), List.of()))
			.isInstanceOf(RuntimePackageException.class)
			.hasMessageContaining("MAKE-PACKAGE: no such package: nope");
		assertThat(resolver.renameRuntimePackage("RPN", "rp2", List.of("rpn2"))).isEqualTo("RP2");
		assertThat(resolver.findPackageName("RPN")).isNull();
		assertThat(resolver.findPackageName("RPN2")).isEqualTo("RP2");
		assertThat(resolver.deleteRuntimePackage("RPN2")).isEqualTo("RP2");
		assertThat(resolver.findPackageName("RP2")).isNull();
		assertThat(resolver.findPackageName("rpn2")).isNull();
	}

	@Test
	void runtimePackageRefusesStaticPackages() {
		// Read/compile-time packages (built-ins and defpackage products) are
		// immutable at run time on every backend, so the resolver refuses them the
		// same way everywhere -- only make-package products may move.
		PackageResolver resolver = new PackageResolver();
		assertThatThrownBy(() -> resolver.deleteRuntimePackage("CL")).isInstanceOf(RuntimePackageException.class)
			.hasMessageContaining("DELETE-PACKAGE: cannot delete read/compile-time package: CL");
		assertThatThrownBy(() -> resolver.renameRuntimePackage("CL-USER", "x", List.of()))
			.isInstanceOf(RuntimePackageException.class)
			.hasMessageContaining("RENAME-PACKAGE: cannot rename read/compile-time package: CL-USER");
		assertThatThrownBy(() -> resolver.deleteRuntimePackage("nope")).isInstanceOf(RuntimePackageException.class)
			.hasMessageContaining("DELETE-PACKAGE: no such package: nope");
		assertThatThrownBy(() -> resolver.runtimePackageNicknames("nope")).isInstanceOf(RuntimePackageException.class)
			.hasMessageContaining("PACKAGE-NICKNAMES: no such package: nope");
	}

	@Test
	void resolveProgramTracksRuntimePackageMutation() {
		// The gate the backends read for their lowerings: a program that can create
		// packages keeps an unknown literal (find-package X) dynamic, while any
		// other program folds it to nil as before.
		PackageResolver quiet = new PackageResolver();
		List<LispVal> folded = quiet
			.resolveProgram(LispReader.readAllFromString("(print (find-package :late))", Features.INTERPRETER));
		assertThat(quiet.runtimePackagesMutable()).isFalse();
		assertThat(folded.get(0).print()).isEqualTo("(PRINT NIL)");
		// A defpackage clause naming make-package is a name, not a call (contextl's cxcl
		// re-exports every closer-common-lisp external).
		PackageResolver reexporting = new PackageResolver();
		reexporting.resolveProgram(LispReader.readAllFromString(
				"(defpackage :reex (:use :cl) (:export make-package)) (print (find-package :late))",
				Features.INTERPRETER));
		assertThat(reexporting.runtimePackagesMutable()).isFalse();
		// A mutating program keeps a directive naming an unknown package too, which is an
		// error in any other. The macro-time resolver gets one form at a time and reads
		// ahead.
		List<LispVal> program = LispReader.readAllFromString(
				"(make-package :late) (print (find-package :late)) (use-package :late)", Features.INTERPRETER);
		PackageResolver loud = new PackageResolver();
		List<LispVal> kept = loud.resolveProgram(program);
		assertThat(loud.runtimePackagesMutable()).isTrue();
		assertThat(kept.get(1).print()).isEqualTo("(PRINT (FIND-PACKAGE :LATE))");
		assertThat(kept.get(2).print()).isEqualTo("(USE-PACKAGE :LATE)");
		PackageResolver ahead = new PackageResolver();
		ahead.readingAhead(program);
		assertThat(ahead.resolve(program.get(2)).print()).isEqualTo("(USE-PACKAGE :LATE)");
	}

	@Test
	void runtimeBakedPackagesCarriesUniverseAndImports() {
		// The injected %baked-packages% rows: upcased names, nickname strings, the
		// canonically spelled universes and the import redirects (member verbatim,
		// home upcased) the compiled enumeration normalizes through.
		PackageResolver resolver = new PackageResolver();
		List<PackageResolver.BakedPackage> baked = resolver.runtimeBakedPackages();
		PackageResolver.BakedPackage cl = baked.stream()
			.filter(entry -> "CL".equals(entry.name()))
			.findFirst()
			.orElseThrow();
		assertThat(cl.use()).isEmpty();
		assertThat(cl.nicknames()).contains("COMMON-LISP");
		assertThat(cl.accessible()).contains(new LispSymbol("CAR"));
		PackageResolver.BakedPackage c2cl = baked.stream()
			.filter(entry -> "CLOSER-COMMON-LISP".equals(entry.name()))
			.findFirst()
			.orElseThrow();
		assertThat(c2cl.imports()).contains(List.of("CAR", "CL"));
	}

}
