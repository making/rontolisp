package am.ik.rontolisp.codegen.wasm;

import java.util.Objects;

import am.ik.wit.WitFunc;
import am.ik.wit.WitItem;
import am.ik.wit.WitResolver;
import am.ik.wit.WitType;
import org.jspecify.annotations.Nullable;

/**
 * A WIT type written out as its structure: every name resolved to what it defines (a
 * record's fields, a variant's cases, the labels of an enum or flags, an alias's target),
 * in the scope of the interface defining it, and a resource as that interface and its
 * name. Two types are one component-model type exactly when their structures are equal --
 * a resource is the one type compared by name -- so a function's structure is what a host
 * checks of the function an imported instance is asked for.
 */
final class WitStructure {

	private WitStructure() {
	}

	/**
	 * A function's structure: whether it is {@code async}, each parameter's name and
	 * type, and the result.
	 * @param abi the calculator scoped to the interface declaring the function
	 * @param func the function
	 * @return the structure, as {@code async (path: string, ) -> result<_, enum{...}>}
	 */
	static String of(WitCanonicalAbi abi, WitResolver.Func func) {
		StringBuilder sig = new StringBuilder(func.def().func().async() ? "async (" : "(");
		for (WitFunc.Param param : func.def().func().params()) {
			sig.append(param.name()).append(": ").append(of(abi, param.type())).append(", ");
		}
		return sig.append(") -> ").append(of(abi, abi.resultType(func))).toString();
	}

	/**
	 * A type's structure.
	 * @param abi the calculator scoped to the interface the type is written in
	 * @param type the type, or {@code null} for none (a result arm carrying nothing)
	 * @return the structure; {@code _} for none
	 */
	static String of(WitCanonicalAbi abi, @Nullable WitType type) {
		return switch (type) {
			case null -> "_";
			case WitType.Prim prim -> prim.name();
			case WitType.ListOf list -> "list<" + of(abi, list.element()) + ">";
			case WitType.OptionOf opt -> "option<" + of(abi, opt.element()) + ">";
			case WitType.ResultOf res -> "result<" + of(abi, res.ok()) + ", " + of(abi, res.err()) + ">";
			case WitType.TupleOf tuple ->
				"tuple<" + String.join(", ", tuple.elements().stream().map(e -> of(abi, e)).toList()) + ">";
			case WitType.StreamOf stream -> "stream<" + of(abi, stream.element()) + ">";
			case WitType.FutureOf future -> "future<" + of(abi, future.element()) + ">";
			case WitType.ErrorContext ignored -> "error-context";
			case WitType.BorrowOf borrow -> "borrow<" + resource(abi, borrow.resource()) + ">";
			case WitType.OwnOf own -> "own<" + resource(abi, own.resource()) + ">";
			case WitType.Named named -> {
				WitResolver.Owned owned = abi.resolveOwned(named);
				WitCanonicalAbi in = abi.scopedTo(owned.owner());
				yield switch (owned.item()) {
					case WitItem.TypeAlias alias -> of(in, alias.target());
					case WitItem.ResourceDef ignored -> "own<" + resource(abi, named.name()) + ">";
					case WitItem.RecordDef record -> "record{"
							+ String.join(", ",
									record.fields().stream().map(f -> f.name() + ": " + of(in, f.type())).toList())
							+ "}";
					case WitItem.VariantDef variant -> "variant{" + String.join(", ",
							variant.cases().stream().map(c -> c.name() + "(" + of(in, c.payload()) + ")").toList())
							+ "}";
					case WitItem.EnumDef en ->
						"enum{" + String.join(", ", en.cases().stream().map(WitItem.Case::name).toList()) + "}";
					case WitItem.FlagsDef flags ->
						"flags{" + String.join(", ", flags.cases().stream().map(WitItem.Case::name).toList()) + "}";
					default -> throw new IllegalStateException("not a type: " + owned.item());
				};
			}
		};
	}

	// A resource by the interface defining it and its name there: the resource a `use`
	// clause renames is still that interface's.
	private static String resource(WitCanonicalAbi abi, String name) {
		WitResolver.Owned owned = abi.resolveOwned(new WitType.Named(name));
		return Objects.requireNonNull(abi.resolver().canonicalId(owned.owner())) + "#"
				+ WitComponentTypeEncoder.definedNameOf(owned.item());
	}

}
