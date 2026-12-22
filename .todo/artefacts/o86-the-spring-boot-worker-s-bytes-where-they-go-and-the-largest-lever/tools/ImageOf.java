package am.ik.wasm;

import java.nio.file.Files;
import java.nio.file.Path;

/** Measurement: the memory image a pack of MODULE packs, written to OUT; prints its first address and length. */
public final class ImageOf {

	public static void main(String[] args) throws Exception {
		DataPackSegments.Image image = DataPackSegments.image(Files.readAllBytes(Path.of(args[0])));
		Files.write(Path.of(args[1]), image.bytes());
		System.out.println(image.lo() + " " + image.bytes().length);
	}

}
