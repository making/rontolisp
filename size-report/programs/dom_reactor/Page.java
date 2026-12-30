import am.ik.rontolisp.wit.WitImport;

/** The host DOM APIs, as {@code dom.wit} states them. */
@WitImport(value = "page:dom/env", wit = "dom.wit")
public interface Page {

    void jsLog(String message);

    void jsSetText(String elementId, String text);

    void jsAppendText(String elementId, String text);

    void jsSetBadgeColor(String elementId, String color);
}
