package am.ik.rontolisp.testsupport;

/**
 * A Worker's R2 bucket binding, as the JavaScript a {@code node} host of a test hands the
 * glue that answers {@code wasi:blobstore} over R2: the class {@code Bucket}, which
 * answers as {@code wrangler dev}'s local binding answers (measured with wrangler
 * 4.168.0) -- {@code null} for no object, a range holding no byte refused, a list of at
 * most 1000 keys a page, in the order of the keys.
 */
public final class R2Bucket {

	/** The class {@code Bucket}, a statement of a module. */
	public static final String JS = """
			class Bucket {
			  objects = new Map();
			  async put(key, value) {
			    const octets = new Uint8Array(await new Response(value).arrayBuffer());
			    this.objects.set(key, { size: octets.length, uploaded: new Date(), octets });
			  }
			  async head(key) {
			    return this.objects.get(key) ?? null;
			  }
			  async get(key, options = {}) {
			    const object = this.objects.get(key);
			    if (object === undefined) return null;
			    const { offset = 0, length = object.size } = options.range ?? {};
			    if (options.range && (offset >= object.size || length === 0)) {
			      throw new Error("get: The requested range is not satisfiable (10039)");
			    }
			    const octets = object.octets.slice(offset, offset + length);
			    return { ...object, body: new Response(octets).body, arrayBuffer: async () => octets.buffer };
			  }
			  async list({ limit = 1000, cursor } = {}) {
			    if (!(limit > 0 && limit <= 1000)) throw new Error("list: MaxKeys params must be positive integer <= 1000.");
			    const keys = [...this.objects.keys()].sort();
			    const from = cursor === undefined ? 0 : Number(cursor);
			    const truncated = from + limit < keys.length;
			    return {
			      objects: keys.slice(from, from + limit).map((key) => ({ key })),
			      truncated,
			      cursor: truncated ? String(from + limit) : undefined,
			    };
			  }
			  async delete(keys) {
			    for (const key of [keys].flat()) this.objects.delete(key);
			  }
			}
			""";

	private R2Bucket() {
	}

}
