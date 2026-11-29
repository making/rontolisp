package am.ik.rontolisp.wasi.io;

import am.ik.rontolisp.wit.WitImport;

/**
 * The error of {@code wasi:io/error@0.2.2}: what a host says about a failed call on a
 * stream ({@link Streams.StreamError.LastOperationFailed}).
 */
@WitImport(value = "wasi:io/error", wit = "/am/ik/rontolisp/wasi/blobstore/wit")
public interface Errors {

	/**
	 * A host's error, a resource the program closes once it has read it.
	 */
	interface Error extends AutoCloseable {

		/**
		 * What the host says, for a person to read: no program should parse it.
		 * @return the text
		 */
		String toDebugString();

		/**
		 * Gives the error back.
		 */
		@Override
		void close();

	}

}
