package am.ik.rontolisp;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@link ClosRegistry} answers a type name with: the type registered under it alone,
 * and, for the {@link ClosRegistry#descendantStructTags} it keeps between registrations,
 * as the latest one left it.
 */
class ClosRegistryTest {

	private static ClosRegistry.ClassInfo classNamed(String name) {
		return new ClosRegistry.ClassInfo(name, List.of(), List.of(name), List.of(), List.of(),
				Set.of(ClosRegistry.normalize(name)));
	}

	@Test
	void aTypeNameIsTheTypeRegisteredUnderItAlone() {
		ClosRegistry registry = new ClosRegistry();
		registry.registerClass(classNamed("PA::WIDGET"));
		registry.registerClass(classNamed("GADGET"));
		registry.registerStruct("PA::POINT", List.of(), List.of());
		registry.registerStruct("PIXEL", List.of(), List.of());
		registry.registerDeftype("INDEX", LispNil.INSTANCE);
		registry.registerConstant("LIMIT", new LispInteger(3));
		registry.registerClassAlias("PA::WIDGET-ALIAS", "PA::WIDGET");
		assertThat(registry.findClass("PA:WIDGET")).extracting(ClosRegistry.ClassInfo::name).isEqualTo("PA::WIDGET");
		assertThat(registry.findClass("PA::WIDGET-ALIAS")).extracting(ClosRegistry.ClassInfo::name)
			.isEqualTo("PA::WIDGET");
		assertThat(registry.findStructTag("PA:POINT")).isEqualTo("%struct-PA::POINT");
		// Neither cl-user's name nor another package's of the member is that type.
		assertThat(List.of("WIDGET", "PB::WIDGET", "WIDGET-ALIAS", "PB::WIDGET-ALIAS", "PB::GADGET", "PA::POINT",
				"PB::PIXEL"))
			.allSatisfy(name -> assertThat(registry.findClass(name)).isNull());
		assertThat(List.of("POINT", "PB::POINT", "PB::PIXEL", "PA::WIDGET"))
			.allSatisfy(name -> assertThat(registry.findStructTag(name)).isNull());
		assertThat(registry.findDeftype("INDEX")).isNotNull();
		assertThat(registry.findDeftype("PA::INDEX")).isNull();
		assertThat(registry.findConstant("LIMIT")).isNotNull();
		assertThat(registry.findConstant("PA::LIMIT")).isNull();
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
		assertThat(registry.structAncestorCount("DERIVED")).isEqualTo(2);
		assertThat(registry.descendantStructTags("PA::DERIVED")).isEmpty();
		assertThat(registry.structAncestorCount("PA::DERIVED")).isEqualTo(1);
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
