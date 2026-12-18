package com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter;

import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.jayway.jsonpath.spi.json.JsonProvider;

import java.util.ArrayList;
import java.util.List;

/**
 * A path that only names properties and array indexes from the root, e.g. $.streamingData.adaptiveFormats[0].url: most of the fields'
 * paths (294 of the 344 the models have). It's read straight from Gson's tree, with what JsonPath would give or say for it:
 * <ul>
 * <li>not there: {@link #MISSING}, where JsonPath throws a PathNotFoundException. Half the paths of a TV player answer aren't there
 * (537 of 1132, 671 of 1442), and each one's throw made its message (the path so far, the model it found written out), an
 * IndexOutOfBoundsException for an index past the array's end, and went through JsonPath's cache of 400 paths under its lock: the paths
 * took 1278 and 664 ms of a cold parse on an Android 7.1 box (3ZDV41CQ), 764 ms on a 1.4 GB TV (KWBGDHPX).</li>
 * <li>a text, a number, a boolean or a null: the value, as JsonPath gives it (see {@link #read}).</li>
 * <li>an object or an array: {@link #NOT_READ}. JsonPath reads it as before: its answer is a copy of that part of the tree without
 * its null members, which the paths read from the part count on.</li>
 * </ul>
 */
final class SimpleJsonPath {
    /**
     * The path isn't in the document: what JsonPath throws a PathNotFoundException for
     */
    static final Object MISSING = new Object();
    /**
     * It's there, an object or an array: left to JsonPath
     */
    static final Object NOT_READ = new Object();
    /**
     * An index of more digits isn't one of a real array, and wouldn't fit an int
     */
    private static final int MAX_INDEX_DIGITS = 6;
    /**
     * A property's name (String) or an array's index (Integer), in the order they're read
     */
    private final Object[] mSteps;

    private SimpleJsonPath(Object[] steps) {
        mSteps = steps;
    }

    /**
     * @return null for a path that isn't one of these (a wildcard, a slice, a filter, a function, a deep scan, a quoted name, the root
     * alone…): JsonPath reads it
     */
    @Nullable
    static SimpleJsonPath parse(@Nullable String path) {
        if (path == null || path.length() < 2 || path.charAt(0) != '$') {
            return null;
        }

        List<Object> steps = new ArrayList<>();
        int length = path.length();
        int i = 1;

        while (i < length) {
            char c = path.charAt(i);
            int start = i + 1;
            int end = start;

            if (c == '.') {
                while (end < length && isNameChar(path.charAt(end), end == start)) {
                    end++;
                }

                if (end == start) {
                    return null;
                }

                steps.add(path.substring(start, end));
                i = end;
            } else if (c == '[') {
                while (end < length && path.charAt(end) >= '0' && path.charAt(end) <= '9') {
                    end++;
                }

                if (end == start || end - start > MAX_INDEX_DIGITS || end >= length || path.charAt(end) != ']') {
                    return null;
                }

                steps.add(Integer.parseInt(path.substring(start, end)));
                i = end + 1;
            } else {
                return null;
            }
        }

        return new SimpleJsonPath(steps.toArray());
    }

    private static boolean isNameChar(char c, boolean isFirst) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || (!isFirst && c >= '0' && c <= '9');
    }

    /**
     * @param root the document: Gson's tree
     * @param provider Gson's (see GsonJsonProvider): a number named by a property is given as it gives it. JsonPath reads a property's
     *                 value unwrapped (a number as an Integer, a Long or a Double) and wraps its answer again, where an array's item is
     *                 copied as it is.
     * @return {@link #MISSING}, {@link #NOT_READ}, or the value: a JsonPrimitive or a JsonNull
     */
    Object read(JsonElement root, JsonProvider provider) {
        JsonElement element = root;
        boolean isProperty = false;

        for (Object step : mSteps) {
            if (step instanceof String) {
                if (!(element instanceof JsonObject)) {
                    return MISSING;
                }

                element = ((JsonObject) element).get((String) step);
                isProperty = true;
            } else {
                int index = (Integer) step;

                if (!(element instanceof JsonArray) || index >= ((JsonArray) element).size()) {
                    return MISSING;
                }

                element = ((JsonArray) element).get(index);
                isProperty = false;
            }

            if (element == null) {
                return MISSING;
            }
        }

        if (element instanceof JsonObject || element instanceof JsonArray) {
            return NOT_READ;
        }

        if (isProperty && element instanceof JsonPrimitive && ((JsonPrimitive) element).isNumber()) {
            Object result = provider.createArray();
            provider.setArrayIndex(result, 0, provider.unwrap(element));

            return provider.getArrayIndex(result, 0);
        }

        return element;
    }
}
