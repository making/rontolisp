// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK (.kb/java-frontend-provenance.md). Its name is all a compile reads
// (JavaClasses.MARKS).
package rontolisp.internal;

// Marks what a program runs seldom: once, or once for each class, locale, zone or file it
// asks for, and what a call of the host's outweighs. Of a class it marks every method and
// constructor declared in it, those of the classes inside it too. Their functions are
// written for their bytes at every level (JavaLowering.isCold), which takes such code
// about twice the time: never what a loop of a program calls for each element.
public @interface Cold {
}
