import java.io.*;
import java.util.*;
public class Put {
    static class Told extends Properties {
        final StringBuilder told = new StringBuilder();
        @Override public synchronized Object put(Object key, Object value) {
            told.append('[').append(key).append("]=[").append(value).append(']');
            return super.put(key, "<" + value + ">");
        }
    }
    static class ToldSet extends Properties {
        final StringBuilder told = new StringBuilder();
        @Override public synchronized Object setProperty(String key, String value) {
            told.append("set ").append(key);
            return super.setProperty(key, value);
        }
        @Override public synchronized Object putIfAbsent(Object key, Object value) {
            told.append("pia ").append(key);
            return super.putIfAbsent(key, value);
        }
        @Override public synchronized void putAll(Map<?, ?> all) {
            told.append("all ").append(all.size());
            super.putAll(all);
        }
    }
    public static void main(String[] args) throws Exception {
        Told told = new Told();
        told.load(new StringReader("b=1\na=2\nb=3\nbad=\\u00G1\nc=4".replace("bad=\\u00G1\n", "")));
        System.out.println(told.told + " " + new TreeMap<>(told));
        Told bad = new Told();
        try { bad.load(new StringReader("b=1\na=\\u00G1\nc=4")); } catch (IllegalArgumentException e) { System.out.println(bad.told + " " + bad + " " + e.getMessage()); }
        Told octets = new Told();
        octets.load(new ByteArrayInputStream("x=y\n".getBytes()));
        System.out.println(octets.told + " " + octets);
        Told xml = new Told();
        xml.loadFromXML(new ByteArrayInputStream("<!DOCTYPE properties SYSTEM \"http://java.sun.com/dtd/properties.dtd\"><properties><entry key=\"k\">v</entry><entry key=\"k\">w</entry></properties>".getBytes()));
        System.out.println(xml.told + " " + xml);
        xml.setProperty("s", "t");
        System.out.println(xml.told + " " + new TreeMap<>(xml));
        ToldSet set = new ToldSet();
        set.load(new StringReader("b=1"));
        set.loadFromXML(new ByteArrayInputStream("<!DOCTYPE properties SYSTEM \"http://java.sun.com/dtd/properties.dtd\"><properties><entry key=\"k\">v</entry></properties>".getBytes()));
        System.out.println("(" + set.told + ") " + new TreeMap<>(set));
        Told all = new Told();
        all.putAll(new TreeMap<>(Map.of("p", "q", "r", "s")));
        all.putIfAbsent("i", "j");
        all.computeIfAbsent("m", k -> "n");
        System.out.println(all.told + " " + new TreeMap<>(all));
    }
}
