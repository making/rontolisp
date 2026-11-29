package am.ik.servlet.httpserver;

import java.io.IOException;

import jakarta.servlet.http.Part;

/**
 * Where {@link Part#write(String)} keeps a part of a {@code multipart/form-data} body. A
 * server writes a part through the first store its class loader's service providers of
 * this interface name ({@code META-INF/services}); with none, to a file: the name as
 * given where it is absolute, else in the directory of the servlet's multipart
 * configuration.
 *
 * <p>
 * A store may be asked by several requests at once.
 */
public interface PartStore {

	/**
	 * Keeps a part, as {@code part.write(fileName)} asks.
	 * @param part the part, whose octets {@link Part#getInputStream()} reads; still the
	 * request's after the call
	 * @param location the {@code location} of the servlet's multipart configuration, as
	 * given: {@code ""} where it gives none
	 * @param fileName the name the servlet gave
	 * @throws IOException if the part cannot be kept
	 */
	void write(Part part, String location, String fileName) throws IOException;

}
