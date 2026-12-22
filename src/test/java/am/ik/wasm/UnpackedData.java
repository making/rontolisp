package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.List;

import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A module's bytes with the data {@link WasmDataPack} packed written out, for a test that
 * looks for a text in a module whatever its target packs.
 */
public final class UnpackedData {

	private static final int SEC_DATA = 11;

	/** Past a linear memory's 4 GiB a stream is not one this pack wrote. */
	private static final int MAX_IMAGE = 1 << 30;

	private UnpackedData() {
	}

	/**
	 * The module's bytes, followed by its last passive data segment decoded from the LZ4
	 * sequences {@link WasmDataPack} writes where they decode as such: the packed segment
	 * is the last one. Only the LZ4 stream is read, which every level but the size levels
	 * ({@code --optimize=size}, {@code --optimize=closed}) packs with.
	 * @param module a finished core module
	 * @return the module's bytes, and its packed data unpacked
	 */
	public static byte[] of(byte[] module) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.writeBytes(module);
		@Nullable Section data = WasmSections.find(WasmSections.parseSections(module), SEC_DATA);
		if (data == null) {
			return out.toByteArray();
		}
		List<DataPackSegments.Segment> segments = DataPackSegments.parseData(data.payload());
		if (segments == null || segments.isEmpty() || segments.getLast().active()) {
			return out.toByteArray();
		}
		byte @Nullable [] image = decode(segments.getLast().bytes());
		if (image != null) {
			out.writeBytes(image);
		}
		return out.toByteArray();
	}

	// LZ4 sequences: a token of a literal count (high nibble) and a match length less
	// four (low nibble), each 15 extended by bytes while they are 255, the literals, a
	// two-byte little-endian distance and the match; the last sequence ends after its
	// literals. Null where the bytes are not such sequences.
	private static byte @Nullable [] decode(byte[] in) {
		byte[] out = new byte[Math.max(16, in.length * 4)];
		int n = 0;
		int p = 0;
		while (p < in.length) {
			int token = in[p++] & 0xff;
			int[] at = { p };
			int literals = length(in, at, token >>> 4);
			p = at[0];
			if (literals < 0 || p + literals > in.length) {
				return null;
			}
			out = room(out, n + literals);
			System.arraycopy(in, p, out, n, literals);
			n += literals;
			p += literals;
			if (p == in.length) {
				break;
			}
			if (p + 2 > in.length) {
				return null;
			}
			int distance = (in[p] & 0xff) | (in[p + 1] & 0xff) << 8;
			at[0] = p + 2;
			int match = length(in, at, token & 0x0f);
			p = at[0];
			if (match < 0 || distance == 0 || distance > n || n + match > MAX_IMAGE) {
				return null;
			}
			out = room(out, n + match + 4);
			for (int i = 0; i < match + 4; i++, n++) {
				out[n] = out[n - distance];
			}
		}
		return Arrays.copyOf(out, n);
	}

	private static byte[] room(byte[] out, int size) {
		return size <= out.length ? out : Arrays.copyOf(out, Math.max(size, out.length * 2));
	}

	private static int length(byte[] in, int[] at, int nibble) {
		int n = nibble;
		if (nibble == 15) {
			int b;
			do {
				if (at[0] >= in.length) {
					return -1;
				}
				b = in[at[0]++] & 0xff;
				n += b;
			}
			while (b == 255);
		}
		return n;
	}

}
