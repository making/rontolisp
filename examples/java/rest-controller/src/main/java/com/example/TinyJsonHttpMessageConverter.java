// Reads and writes application/json with tiny-json (https://github.com/making/tiny-json): its
// own values (a JsonObject, a JsonArray, a JsonNode), and a Map or a List of plain Java values
// -- a String, a Boolean, a number, null, a Map, a List -- as a JSON object or array. Nothing
// maps one of the application's classes to JSON by reflection: the converter claims no class
// but those, so another converter may take the rest.
package com.example;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import am.ik.json.Json;
import am.ik.json.JsonArray;
import am.ik.json.JsonLexerException;
import am.ik.json.JsonNode;
import am.ik.json.JsonObject;
import am.ik.json.JsonParseException;

import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.AbstractHttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;

public class TinyJsonHttpMessageConverter extends AbstractHttpMessageConverter<Object> {

    public TinyJsonHttpMessageConverter() {
        super(MediaType.APPLICATION_JSON);
    }

    @Override
    protected boolean supports(Class<?> clazz) {
        return clazz == JsonObject.class || clazz == JsonArray.class || clazz == JsonNode.class
                || Map.class.isAssignableFrom(clazz) || List.class.isAssignableFrom(clazz);
    }

    // A Map is read as a LinkedHashMap and a List as an ArrayList: only into a type they are.
    @Override
    public boolean canRead(Class<?> clazz, MediaType mediaType) {
        if (Map.class.isAssignableFrom(clazz)) {
            return clazz.isAssignableFrom(LinkedHashMap.class) && canRead(mediaType);
        }
        if (List.class.isAssignableFrom(clazz)) {
            return clazz.isAssignableFrom(ArrayList.class) && canRead(mediaType);
        }
        return super.canRead(clazz, mediaType);
    }

    // A body that is no JSON, or JSON of another kind than the class asked for, is a 400.
    @Override
    protected Object readInternal(Class<?> clazz, HttpInputMessage inputMessage) throws IOException {
        String text = new String(inputMessage.getBody().readAllBytes(), StandardCharsets.UTF_8);
        Object value;
        try {
            JsonNode node = Json.parse(text);
            value = (clazz == JsonObject.class) ? node.asObject()
                    : (clazz == JsonArray.class) ? node.asArray() : (clazz == JsonNode.class) ? node : plain(node);
        }
        catch (JsonParseException | JsonLexerException | IllegalStateException | NumberFormatException ex) {
            throw new HttpMessageNotReadableException("JSON parse error: " + ex.getMessage(), ex, inputMessage);
        }
        if (!clazz.isInstance(value)) {
            throw new HttpMessageNotReadableException(
                    "JSON parse error: " + ((value != null) ? "no " + clazz.getSimpleName() : "null"), inputMessage);
        }
        return value;
    }

    @Override
    protected void writeInternal(Object value, HttpOutputMessage outputMessage) throws IOException {
        outputMessage.getBody().write(node(value).toString().getBytes(StandardCharsets.UTF_8));
    }

    // A JSON value as plain Java values, the numbers as Jackson binds them to an Object: an
    // integer as the first of Integer, Long and BigInteger that holds it, any other number as a
    // Double. A Double is made from the number's text, so java.math is reached only by an
    // integer no long holds.
    private static Object plain(JsonNode node) {
        if (node.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            node.asObject().asMap().forEach((name, member) -> map.put(name, plain(member)));
            return map;
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonNode element : node.asArray().values()) {
                list.add(plain(element));
            }
            return list;
        }
        if (node.isInteger()) {
            return node.asInteger();
        }
        if (node.isLong()) {
            return node.asLong();
        }
        if (node.isBigInteger()) {
            return node.asBigInteger();
        }
        if (node.isDecimal()) {
            return Double.valueOf(node.toString());
        }
        if (node.isString()) {
            return node.asString();
        }
        return node.isBoolean() ? node.asBoolean() : null;
    }

    // Plain Java values, or tiny-json's, as a JSON value.
    private static JsonNode node(Object value) {
        if (value instanceof Map<?, ?> map) {
            JsonObject object = new JsonObject();
            map.forEach((name, member) -> object.put(String.valueOf(name), node(member)));
            return object.toNode();
        }
        if (value instanceof List<?> list) {
            JsonArray array = new JsonArray();
            list.forEach(element -> array.add(node(element)));
            return array.toNode();
        }
        if (value instanceof JsonObject object) {
            return object.toNode();
        }
        if (value instanceof JsonArray array) {
            return array.toNode();
        }
        if (value instanceof JsonNode node) {
            return node;
        }
        if (value == null || value instanceof String || value instanceof Boolean || value instanceof Number) {
            return new JsonNode(value);
        }
        throw new HttpMessageNotWritableException("No JSON for a " + value.getClass().getName());
    }
}
