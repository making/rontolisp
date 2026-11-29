// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package rontolisp.internal;

import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.AbstractSequentialList;
import java.util.AbstractSet;
import java.util.Collection;
import java.util.Iterator;
import java.util.ListIterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

// How a value crosses between a Common Lisp program and the Java program it calls: a
// Lisp list or vector is a List and a hash table a Map, each a view of the Lisp value;
// a collection or a map Java hands over is a list or an EQUAL hash table, a view the
// Lisp value it shows.
public final class LispValues {

    private LispValues() {
    }

    // a cell of a Lisp list: a cons no box is (a boxed long is the cons (n . :long))
    static native boolean cell(Object value);

    static native Object first(Object cell);

    static native Object rest(Object cell);

    static native void setFirst(Object cell, Object value);

    static native void setRest(Object cell, Object value);

    static native Object cons(Object first, Object rest);

    static native boolean table(Object value);

    // a hash table of test EQUAL, the one a string key is found in
    static native Object newTable();

    static native int count(Object table);

    static native boolean has(Object table, Object key);

    static native Object lookup(Object table, Object key);

    static native void store(Object table, Object key, Object value);

    static native boolean drop(Object table, Object key);

    static native void empty(Object table);

    static native Object[] keys(Object table);

    static native boolean text(Object value);

    // a vector that is no string
    static native boolean vector(Object value);

    static native int length(Object vector);

    static native Object at(Object vector, int index);

    static native void setAt(Object vector, int index, Object value);

    // a Lisp string as the program's own
    static native String string(Object value);

    // the number a box of a long, a short, a byte or a float holds
    static native Object number(Object box);

    // A Lisp value where Java takes a Map, or an element of a view.
    public static Object in(Object value) {
        if (cell(value)) {
            return new ListView(value);
        }
        if (table(value)) {
            return new MapView(value);
        }
        if (text(value)) {
            return string(value);
        }
        return value;
    }

    // A Lisp value where Java takes an Iterable, a Collection or a List: NIL is the
    // empty list there.
    public static Object list(Object value) {
        if (value == null) {
            return new ListView(null);
        }
        if (vector(value)) {
            return new VectorView(value);
        }
        return in(value);
    }

    // A Java value where Lisp takes it.
    public static Object out(Object value) {
        if (value instanceof ListView view) {
            return view.head;
        }
        if (value instanceof VectorView view) {
            return view.vector;
        }
        if (value instanceof MapView view) {
            return view.table;
        }
        if (value instanceof Map<?, ?> map) {
            Object table = newTable();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                store(table, out(entry.getKey()), out(entry.getValue()));
            }
            return table;
        }
        if (value instanceof Collection<?> collection) {
            Object head = null;
            Object last = null;
            for (Object element : collection) {
                Object made = cons(out(element), null);
                if (last == null) {
                    head = made;
                }
                else {
                    setRest(last, made);
                }
                last = made;
            }
            return head;
        }
        if (value instanceof Long || value instanceof Short || value instanceof Byte || value instanceof Float) {
            return number(value);
        }
        if (value instanceof Boolean b && !b) {
            return null;
        }
        return value;
    }

    // A Lisp list. Its first cell is the Lisp value, so a change keeps it first: a
    // removal of the first element moves the second into it, an addition ahead of it
    // moves it into a new second cell; a change that leaves no cell or needs one where
    // there is none (an addition to NIL, the removal of the one element) is refused.
    static final class ListView extends AbstractSequentialList<Object> {

        final Object head;

        ListView(Object head) {
            this.head = head;
        }

        public int size() {
            int n = 0;
            for (Object at = this.head; cell(at); at = rest(at)) {
                n++;
            }
            return n;
        }

        public boolean isEmpty() {
            return !cell(this.head);
        }

        public Iterator<Object> iterator() {
            return new Cells(this);
        }

        public ListIterator<Object> listIterator(int index) {
            Cells walk = new Cells(this);
            if (index < 0) {
                throw new IndexOutOfBoundsException("Index: " + index);
            }
            for (int i = 0; i < index; i++) {
                if (!walk.hasNext()) {
                    throw new IndexOutOfBoundsException("Index: " + index);
                }
                walk.next();
            }
            walk.last = null;
            return walk;
        }
    }

    // A Lisp vector: its elements can be set, its length cannot change.
    static final class VectorView extends AbstractList<Object> {

        final Object vector;

        VectorView(Object vector) {
            this.vector = vector;
        }

        public int size() {
            return length(this.vector);
        }

        private void check(int index) {
            int n = length(this.vector);
            if (index < 0 || index >= n) {
                throw new IndexOutOfBoundsException("Index " + index + " out of bounds for length " + n);
            }
        }

        public Object get(int index) {
            check(index);
            return in(at(this.vector, index));
        }

        public Object set(int index, Object element) {
            check(index);
            Object old = in(at(this.vector, index));
            setAt(this.vector, index, out(element));
            return old;
        }
    }

    static final class Cells implements ListIterator<Object> {

        private final ListView list;

        // the cell before the cursor, null at the start; the cell at it, null at the end
        private Object before;

        private Object after;

        private int index;

        // the cell next() or previous() answered last, null after a change; the cell
        // before that one, null for the first
        Object last;

        private Object lastBefore;

        private boolean forward;

        Cells(ListView list) {
            this.list = list;
            this.after = cell(list.head) ? list.head : null;
        }

        public boolean hasNext() {
            return this.after != null;
        }

        public Object next() {
            if (this.after == null) {
                throw new NoSuchElementException();
            }
            this.lastBefore = this.before;
            this.last = this.after;
            this.forward = true;
            this.before = this.after;
            Object next = rest(this.after);
            this.after = cell(next) ? next : null;
            this.index++;
            return in(first(this.last));
        }

        public boolean hasPrevious() {
            return this.index > 0;
        }

        public Object previous() {
            if (this.index == 0) {
                throw new NoSuchElementException();
            }
            this.last = this.before;
            this.forward = false;
            this.after = this.before;
            this.index--;
            this.before = this.index == 0 ? null : cellAt(this.index - 1);
            this.lastBefore = this.before;
            return in(first(this.last));
        }

        private Object cellAt(int i) {
            Object at = this.list.head;
            for (int k = 0; k < i; k++) {
                at = rest(at);
            }
            return at;
        }

        public int nextIndex() {
            return this.index;
        }

        public int previousIndex() {
            return this.index - 1;
        }

        public void set(Object element) {
            if (this.last == null) {
                throw new IllegalStateException();
            }
            setFirst(this.last, out(element));
        }

        public void remove() {
            if (this.last == null) {
                throw new IllegalStateException();
            }
            Object next = rest(this.last);
            if (this.lastBefore != null) {
                setRest(this.lastBefore, next);
                if (this.forward) {
                    this.before = this.lastBefore;
                    this.index--;
                }
                else {
                    this.after = cell(next) ? next : null;
                }
            }
            else {
                if (!cell(next)) {
                    throw new UnsupportedOperationException("a Lisp list keeps its first cell");
                }
                setFirst(this.last, first(next));
                setRest(this.last, rest(next));
                if (this.forward) {
                    this.index--;
                }
                this.before = null;
                this.after = this.last;
            }
            this.last = null;
        }

        public void add(Object element) {
            Object value = out(element);
            if (this.before != null) {
                Object made = cons(value, rest(this.before));
                setRest(this.before, made);
                this.before = made;
            }
            else {
                Object head = this.list.head;
                if (!cell(head)) {
                    throw new UnsupportedOperationException("NIL has no cell to add to");
                }
                setRest(head, cons(first(head), rest(head)));
                setFirst(head, value);
                this.before = head;
                this.after = rest(head);
            }
            this.index++;
            this.last = null;
        }
    }

    // A Lisp hash table, found in by its own test. Its entries are walked over the keys
    // it held when the walk began.
    static final class MapView extends AbstractMap<Object, Object> {

        final Object table;

        MapView(Object table) {
            this.table = table;
        }

        public int size() {
            return count(this.table);
        }

        public boolean containsKey(Object key) {
            return has(this.table, out(key));
        }

        public Object get(Object key) {
            return in(lookup(this.table, out(key)));
        }

        public Object put(Object key, Object value) {
            Object k = out(key);
            Object old = in(lookup(this.table, k));
            store(this.table, k, out(value));
            return old;
        }

        public Object remove(Object key) {
            Object k = out(key);
            Object old = in(lookup(this.table, k));
            drop(this.table, k);
            return old;
        }

        public void clear() {
            empty(this.table);
        }

        public Set<Map.Entry<Object, Object>> entrySet() {
            return new Entries(this.table);
        }
    }

    static final class Entries extends AbstractSet<Map.Entry<Object, Object>> {

        private final Object table;

        Entries(Object table) {
            this.table = table;
        }

        public int size() {
            return count(this.table);
        }

        public Iterator<Map.Entry<Object, Object>> iterator() {
            return new Iterator<>() {

                private final Object[] held = keys(Entries.this.table);

                private int at;

                private boolean removable;

                public boolean hasNext() {
                    return this.at < this.held.length;
                }

                public Map.Entry<Object, Object> next() {
                    if (this.at == this.held.length) {
                        throw new NoSuchElementException();
                    }
                    this.removable = true;
                    return new Entry(Entries.this.table, this.held[this.at++]);
                }

                public void remove() {
                    if (!this.removable) {
                        throw new IllegalStateException();
                    }
                    this.removable = false;
                    drop(Entries.this.table, this.held[this.at - 1]);
                }
            };
        }
    }

    static final class Entry extends AbstractMap.SimpleEntry<Object, Object> {

        private final Object table;

        private final Object key;

        Entry(Object table, Object key) {
            super(in(key), in(lookup(table, key)));
            this.table = table;
            this.key = key;
        }

        public Object setValue(Object value) {
            store(this.table, this.key, out(value));
            return super.setValue(value);
        }
    }

}
