package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import am.ik.wit.WitFunc;
import am.ik.wit.WitItem;
import am.ik.wit.WitResolver;
import org.jspecify.annotations.Nullable;

/**
 * Checks a program's import of an interface of the base component's own WASI surface --
 * which {@link WasmComponentBuilder} binds from its import block instead of importing it
 * a second time -- against that surface.
 * <p>
 * The block is the component's one import of the interface: a function the program binds
 * is lowered from the block's instance, with the block's function type, and the host
 * checks that type, never the program's WIT. So the check a host makes of an instance it
 * is asked for is made here, of the program's WIT against the surface's
 * ({@link WasiWitDefinitions}, the block as {@code wasm-tools component wit} reads it): a
 * function the program binds is one the surface declares, declared alike -- {@code async}
 * or not, the parameters' names and types, the result, every type of the same
 * {@link WitStructure structure}. A binding that agrees reads the host's values as the
 * host writes them; one that does not would read an error-code case by another case's
 * discriminant, or fail validation with a byte offset.
 */
final class WasiSurfaceBindings {

	// The surface of each variant, read once.
	private static final Map<String, WitResolver> SURFACES = new java.util.concurrent.ConcurrentHashMap<>();

	private WasiSurfaceBindings() {
	}

	/**
	 * Refuses a binding of the import the surface cannot answer.
	 * @param imported a program's import of an interface the surface imports
	 * @param variant the blob variant whose surface it is ({@code WitEmitter.VARIANT_*})
	 */
	static void check(WasmComponentImportCompiler.Import imported, String variant) {
		WitResolver resolver = SURFACES.computeIfAbsent(variant, v -> new WitResolver(WasiWitDefinitions.document(v)));
		WitItem.InterfaceDef iface = Objects.requireNonNull(resolver.findInterface(imported.ifaceId()),
				imported.ifaceId());
		WitCanonicalAbi surface = new WitCanonicalAbi(resolver, iface);
		Map<String, WitResolver.Func> declared = new LinkedHashMap<>();
		for (WitResolver.Func func : WitResolver.functions(iface)) {
			declared.put(WasmComponentImportCompiler.cabiFieldName(func), func);
		}
		List<Member> bound = new ArrayList<>();
		imported.distinctDecls().forEach(decl -> bound.add(new Member(decl.field(), decl.abi(), decl.func())));
		imported.distinctCalls().forEach(call -> bound.add(new Member(call.field(), call.abi(), call.func())));
		for (Member member : bound) {
			WitResolver.Func func = declared.get(member.field());
			if (func == null) {
				throw refused(imported, member.field(), "and that import declares only " + declared.keySet());
			}
			String difference = difference(member, new Member(member.field(), surface, func));
			if (difference != null) {
				throw refused(imported, member.field(), difference);
			}
		}
		for (WasmComponentImportCompiler.Drop drop : imported.distinctDrops()) {
			if (!(resolver.resolveOwned(iface, drop.resource()) instanceof WitResolver.Owned owned
					&& owned.item() instanceof WitItem.ResourceDef)) {
				throw refused(imported, drop.field(), "where it has no resource '" + drop.resource() + "'");
			}
		}
		for (WasmComponentImportCompiler.Async async : imported.asyncs()) {
			List<WitComponentTypeEncoder.ForeignResource> reached = new ArrayList<>();
			WitComponentLevelTypes.collectResources(imported.resolver(), async.abi(), async.type(), reached);
			for (WitComponentTypeEncoder.ForeignResource resource : reached) {
				if (resolver.findInterface(resource.ownerIfaceId()) == null) {
					throw refused(imported, async.lispName(),
							"and its type reaches the resource '" + resource.resource() + "' of '"
									+ resource.ownerIfaceId() + "', an interface that surface does not import");
				}
			}
		}
	}

	// Where the program's declaration of a function parts from the surface's, or null.
	private static @Nullable String difference(Member program, Member surface) {
		boolean async = surface.func().def().func().async();
		if (program.func().def().func().async() != async) {
			return async ? "where it is an async func, the WIT's a func"
					: "where it is a func, the WIT's an async func";
		}
		List<WitFunc.Param> theirs = surface.func().def().func().params();
		List<WitFunc.Param> ours = program.func().def().func().params();
		if (ours.size() != theirs.size()) {
			return "where it takes " + theirs.size() + " parameters, not the WIT's " + ours.size();
		}
		for (int i = 0; i < theirs.size(); i++) {
			String name = theirs.get(i).name();
			if (!ours.get(i).name().equals(name)) {
				return "where its parameter " + (i + 1) + " is " + name + ", not the WIT's " + ours.get(i).name();
			}
			String type = WitStructure.of(surface.abi(), theirs.get(i).type());
			String written = WitStructure.of(program.abi(), ours.get(i).type());
			if (!written.equals(type)) {
				return "where its parameter " + name + " is " + parted(type, written);
			}
		}
		String result = WitStructure.of(surface.abi(), surface.abi().resultType(surface.func()));
		String written = WitStructure.of(program.abi(), program.abi().resultType(program.func()));
		return written.equals(result) ? null : "where its result is " + parted(result, written);
	}

	// The two structures from the element where they part, each cut short: an
	// error-code of thirty-seven cases differs in one.
	private static String parted(String surface, String program) {
		int at = 0;
		while (at < surface.length() && at < program.length() && surface.charAt(at) == program.charAt(at)) {
			at++;
		}
		int from = at;
		while (from > 0 && "{<, ".indexOf(surface.charAt(from - 1)) < 0) {
			from--;
		}
		return (from > 0 ? "..." : "") + cut(surface.substring(from)) + ", not the WIT's " + (from > 0 ? "..." : "")
				+ cut(program.substring(from));
	}

	private static String cut(String text) {
		return text.length() <= 60 ? text : text.substring(0, 60) + "...";
	}

	private static UnsupportedOperationException refused(WasmComponentImportCompiler.Import imported, String member,
			String why) {
		return new UnsupportedOperationException("rontolisp:wit-import of '" + imported.ifaceId() + "' cannot bind '"
				+ member + "': the component imports that interface for its own WASI surface, " + why);
	}

	/**
	 * A function of an interface as one document declares it.
	 *
	 * @param field the canonical name the instance exports it by
	 * @param abi the calculator scoped to the interface in that document
	 * @param func the function
	 */
	private record Member(String field, WitCanonicalAbi abi, WitResolver.Func func) {
	}

}
