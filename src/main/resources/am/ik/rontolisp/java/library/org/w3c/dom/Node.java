// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// A node of a DOM tree: the interface and its constants, so that a class of it is one a
// program can hold and test a value against (no value is one). The tree's methods are
// not here; a call of one is refused by name.
package org.w3c.dom;

public interface Node {

    short ELEMENT_NODE = 1;

    short ATTRIBUTE_NODE = 2;

    short TEXT_NODE = 3;

    short CDATA_SECTION_NODE = 4;

    short ENTITY_REFERENCE_NODE = 5;

    short ENTITY_NODE = 6;

    short PROCESSING_INSTRUCTION_NODE = 7;

    short COMMENT_NODE = 8;

    short DOCUMENT_NODE = 9;

    short DOCUMENT_TYPE_NODE = 10;

    short DOCUMENT_FRAGMENT_NODE = 11;

    short NOTATION_NODE = 12;

    short DOCUMENT_POSITION_DISCONNECTED = 0x01;

    short DOCUMENT_POSITION_PRECEDING = 0x02;

    short DOCUMENT_POSITION_FOLLOWING = 0x04;

    short DOCUMENT_POSITION_CONTAINS = 0x08;

    short DOCUMENT_POSITION_CONTAINED_BY = 0x10;

    short DOCUMENT_POSITION_IMPLEMENTATION_SPECIFIC = 0x20;

}
