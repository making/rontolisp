package am.ik.rontolisp.codegen.wasm;

/**
 * Which objects of a module carry the trailing {@code (mut i32)} slot a number of their
 * identity is kept in ({@code .kb/hash-tables.md}, "The identity-hash slot"). The type
 * section declares the slot and every allocation pushes its unassigned {@code 0} by this
 * one answer.
 */
enum IdentitySlots {

	/** None does. */
	NONE(false, false),

	/**
	 * The cells, the closures and the instances: a module that asks for an object's
	 * number ({@code %identity-slot}) and places nothing by one. Its conses are the most
	 * of its allocations and are never asked for theirs.
	 */
	OBJECTS(false, true),

	/** The conses too: a module that makes an {@code eq}/{@code eql} table. */
	EVERY(true, true);

	private final boolean conses;

	private final boolean objects;

	IdentitySlots(boolean conses, boolean objects) {
		this.conses = conses;
		this.objects = objects;
	}

	/** Whether an {@code eq} or {@code eql} table places an object by its slot. */
	boolean tables() {
		return this == EVERY;
	}

	/** Whether a {@code TYPE_CONS} carries the slot. */
	boolean conses() {
		return this.conses;
	}

	/** Whether a cell, a closure and an instance carry the slot. */
	boolean objects() {
		return this.objects;
	}

}
