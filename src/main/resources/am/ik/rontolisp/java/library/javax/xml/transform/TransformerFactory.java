// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package javax.xml.transform;

// What makes transformers: a program holds one, as Spring's XML message converters do as
// soon as they are made, and the subset has no transformation behind it, so that asking it
// for one says that it cannot be made.
public abstract class TransformerFactory {

    protected TransformerFactory() {
    }

    public static TransformerFactory newInstance() {
        return new None();
    }

    public static TransformerFactory newDefaultInstance() {
        return new None();
    }

    public abstract Transformer newTransformer(Source source) throws TransformerConfigurationException;

    public abstract Transformer newTransformer() throws TransformerConfigurationException;

    private static final class None extends TransformerFactory {

        @Override
        public Transformer newTransformer(Source source) throws TransformerConfigurationException {
            return newTransformer();
        }

        @Override
        public Transformer newTransformer() throws TransformerConfigurationException {
            throw new TransformerConfigurationException(
                    "an XML transformation is not supported by the experimental Java subset yet");
        }

    }

}
