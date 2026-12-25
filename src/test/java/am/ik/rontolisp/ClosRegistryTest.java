package am.ik.rontolisp;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The lookups {@link ClosRegistry} keeps between registrations -- the member-name indexes
 * behind {@link ClosRegistry#findClass} and the {@link ClosRegistry#descendantStructTags}
 * answers -- must follow every registration that can move them.
 */
class ClosRegistryTest {

	private static ClosRegistry.ClassInfo classNamed(String name) {
		return new ClosRegistry.ClassInfo(name, List.of(), List.of(name), List.of(), List.of(),
				Set.of(ClosRegistry.normalize(name)));
	}

	@Test
	void aMemberLookupFollowsEveryClassRegistration() {
		ClosRegistry registry = new ClosRegistry();
		assertThat(registry.findClass("WIDGET")).isNull();
		registry.registerClass(classNamed("PA::WIDGET"));
		assertThat(registry.findClass("WIDGET")).extracting(ClosRegistry.ClassInfo::name).isEqualTo("PA::WIDGET");
		assertThat(registry.findClass("PC::WIDGET")).extracting(ClosRegistry.ClassInfo::name).isEqualTo("PA::WIDGET");
		// A second package defining the member makes the bare spelling ambiguous.
		registry.registerClass(classNamed("PB::WIDGET"));
		assertThat(registry.findClass("WIDGET")).isNull();
		assertThat(registry.findClass("PC::WIDGET")).isNull();
		assertThat(registry.findClass("PB:WIDGET")).extracting(ClosRegistry.ClassInfo::name).isEqualTo("PB::WIDGET");
		// A redefinition replaces the entry the index answers with.
		ClosRegistry.ClassInfo redefined = new ClosRegistry.ClassInfo("PA::GADGET", List.of("PA::WIDGET"),
				List.of("PA::GADGET", "PA::WIDGET"), List.of(), List.of(), Set.of("PA::GADGET", "PA::WIDGET"));
		registry.registerClass(classNamed("PA::GADGET"));
		assertThat(registry.findClass("GADGET")).extracting(ClosRegistry.ClassInfo::ancestors)
			.isEqualTo(Set.of("PA::GADGET"));
		registry.registerClass(redefined);
		assertThat(registry.findClass("GADGET")).isSameAs(redefined);
		// A struct of exactly the spelled name is the type it designates, however unique
		// the member is among the classes.
		registry.registerClass(classNamed("PA::MIXED"));
		assertThat(registry.findClass("PB::MIXED")).extracting(ClosRegistry.ClassInfo::name).isEqualTo("PA::MIXED");
		registry.registerStruct("PB::MIXED", List.of(), List.of());
		assertThat(registry.findClass("PB::MIXED")).isNull();
		assertThat(registry.findClass("PA::MIXED")).extracting(ClosRegistry.ClassInfo::name).isEqualTo("PA::MIXED");
		assertThat(registry.findStructTag("PB:MIXED")).isEqualTo("%struct-PB::MIXED");
		assertThat(registry.findStructTag("PA::MIXED")).isNull();
		// So is a deftype.
		registry.registerDeftype("PC::MIXED", LispNil.INSTANCE);
		assertThat(registry.findClass("PC::MIXED")).isNull();
		assertThat(registry.findStructTag("PC::MIXED")).isNull();
		// A standard type's name is no other package's class of the member.
		registry.registerClass(classNamed("PA::FIXNUM"));
		assertThat(registry.findClass("FIXNUM")).isNull();
		assertThat(registry.findClass("PC::FIXNUM")).isNull();
		assertThat(registry.findClass("PA:FIXNUM")).extracting(ClosRegistry.ClassInfo::name).isEqualTo("PA::FIXNUM");
		assertThat(registry.ownTypesNamedAsStandard()).containsExactly("PA::FIXNUM");
	}

	@Test
	void anAliasMemberLookupFollowsEveryAliasRegistration() {
		ClosRegistry registry = new ClosRegistry();
		registry.registerClass(classNamed("PA::SOLO"));
		registry.registerClass(classNamed("PB::OTHER"));
		assertThat(registry.findClass("SOLO-ALIAS")).isNull();
		registry.registerClassAlias("PA::SOLO-ALIAS", "PA::SOLO");
		assertThat(registry.findClass("SOLO-ALIAS")).extracting(ClosRegistry.ClassInfo::name).isEqualTo("PA::SOLO");
		// Two packages aliasing the member make the bare spelling ambiguous.
		registry.registerClassAlias("PB::SOLO-ALIAS", "PB::OTHER");
		assertThat(registry.findClass("SOLO-ALIAS")).isNull();
		assertThat(registry.findClass("PB::SOLO-ALIAS")).extracting(ClosRegistry.ClassInfo::name)
			.isEqualTo("PB::OTHER");
	}

	@Test
	void descendantStructTagsFollowEveryStructRegistration() {
		ClosRegistry registry = new ClosRegistry();
		assertThat(registry.descendantStructTags("BASE")).isEmpty();
		registry.registerStruct("BASE", List.of("A"), List.of(LispNil.INSTANCE));
		assertThat(registry.descendantStructTags("BASE")).containsExactly("%struct-BASE");
		registry.registerStruct("DERIVED", "BASE", List.of("A", "B"), List.of(LispNil.INSTANCE, LispNil.INSTANCE));
		assertThat(registry.descendantStructTags("BASE")).containsExactly("%struct-BASE", "%struct-DERIVED");
		assertThat(registry.descendantStructTags("DERIVED")).containsExactly("%struct-DERIVED");
		// A qualified spelling reaches the plain struct until a class holds that
		// spelling.
		assertThat(registry.descendantStructTags("PA::DERIVED")).containsExactly("%struct-DERIVED");
		assertThat(registry.structAncestorCount("PA::DERIVED")).isEqualTo(2);
		registry.registerClass(classNamed("PA::DERIVED"));
		assertThat(registry.descendantStructTags("PA::DERIVED")).isEmpty();
		assertThat(registry.structAncestorCount("PA::DERIVED")).isEqualTo(1);
		assertThat(registry.findStructTag("PA::DERIVED")).isNull();
		assertThat(registry.findStructTag("PB::DERIVED")).isEqualTo("%struct-DERIVED");
		// a parent registered after its child keeps definition order, and a redefinition
		// drops the struct from a parent it no longer includes
		registry.registerStruct("LATE-CHILD", "LATE-PARENT", List.of("A", "B"),
				List.of(LispNil.INSTANCE, LispNil.INSTANCE));
		registry.registerStruct("LATE-PARENT", List.of("A"), List.of(LispNil.INSTANCE));
		assertThat(registry.descendantStructTags("LATE-PARENT")).containsExactly("%struct-LATE-CHILD",
				"%struct-LATE-PARENT");
		registry.registerStruct("BASE", List.of("A"), List.of(LispNil.INSTANCE));
		assertThat(registry.descendantStructTags("BASE")).containsExactly("%struct-BASE", "%struct-DERIVED");
		registry.registerStruct("LATE-CHILD", List.of("A"), List.of(LispNil.INSTANCE));
		assertThat(registry.descendantStructTags("LATE-PARENT")).containsExactly("%struct-LATE-PARENT");
		assertThat(registry.descendantStructTags("LATE-CHILD")).containsExactly("%struct-LATE-CHILD");
	}

}
