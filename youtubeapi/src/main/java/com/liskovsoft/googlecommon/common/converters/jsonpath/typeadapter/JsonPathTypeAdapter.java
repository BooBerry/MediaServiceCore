package com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter;

import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.ParseContext;
import com.jayway.jsonpath.PathNotFoundException;
import com.jayway.jsonpath.spi.json.GsonJsonProvider;
import com.jayway.jsonpath.spi.json.JsonProvider;
import com.liskovsoft.googlecommon.common.converters.jsonpath.JsonPathObj;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.googlecommon.common.converters.jsonpath.JsonPath;
import com.liskovsoft.googlecommon.common.helpers.ReflectionHelper;
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages;

import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class JsonPathTypeAdapter<T> {
    private static final String TAG = JsonPathTypeAdapter.class.getSimpleName();
    /**
     * Of a fetch's response (see read): its body read to its end, with its size, then its parse into the result
     */
    private static final String STAGE_BODY = "body";
    private static final String STAGE_PARSE = "parse";
    private final ParseContext mParser;
    private final Class<?> mType;

    public JsonPathTypeAdapter(ParseContext parser, Class<?> type) {
        mParser = parser;
        mType = type;
    }

    public JsonPathTypeAdapter(ParseContext parser, Type type) {
        mParser = parser;
        mType = (Class<?>) type;
    }

    /**
     * In a fetch of a video's formats (see FetchStages), the read of the response's body and the parse are stages of their own, under
     * the request's: the request's time was the server's, the network's and the parse's in one, and a 0.4-3.1 s TV player request
     * couldn't be told apart (4A6ZHHRE, Q9Z128AF). What's before the body is the connection and the server's answer.
     */
    @SuppressWarnings("unchecked")
    public final T read(InputStream is) {
        final InputStream body = process(is);

        String jsonContent = null;

        String[] jsonPath = getJsonPath(getGenericType());

        if (jsonPath != null) { // annotation on the same collection class
            DocumentContext parser = mParser.parse(body);
            for (String path : jsonPath) {
                try {
                    jsonContent = parser.read(path).toString();
                    break;
                } catch (PathNotFoundException e) {
                    Log.e(TAG, e.getMessage());
                }
            }
        } else { // annotation on field
            FetchStages.Span bodySpan = FetchStages.begin(STAGE_BODY);

            try {
                jsonContent = Helpers.toString(body);
            } finally {
                bodySpan.end(jsonContent != null ? FetchStages.formatBytes(jsonContent.length()) : null);
            }
        }

        ParseCost cost = new ParseCost();
        FetchStages.Span parseSpan = FetchStages.begin(STAGE_PARSE);
        T result = null;

        try {
            result = (T) readType(getGenericType(), jsonContent, cost);
        } finally {
            parseSpan.end(cost.describe());
        }

        //if (result == null) {
        //    // Dump root object
        //    ReflectionHelper.dumpDebugInfo(getGenericType(), jsonContent);
        //}

        return result;
    }

    /**
     * Enable additional processing like skipping first line etc
     */
    protected InputStream process(InputStream is) {
        return is;
    }

    private Class<?> getGenericType() {
        return mType;
    }

    /**
     * Where a parse's time went (see read): its document's tree made, and the parts of it each read for the class of a field (see
     * processField). The rest is the fields' paths read and set. A TV player answer of 100-110 KB took 0.8-1.0 s to parse on an Amlogic
     * box, 20-33 KB 0.1-0.3 s (NBFFQG45).
     */
    private static final class ParseCost {
        long documentNs = -1;
        int parts;
        long partsNs;
        /**
         * The fields' paths read, the ones not there, and the time the reads took. One not there was a PathNotFoundException thrown
         * each: now only for a path JsonPath reads (see SimpleJsonPath).
         */
        int paths;
        int missing;
        long pathsNs;

        void onParsed(long tookNs) {
            if (documentNs < 0) {
                documentNs = tookNs;
            } else {
                partsNs += tookNs;
            }
        }

        /**
         * E.g. "document 120 ms, 230 parts 40 ms, 900 paths 300 ms (520 missing)": the rest of the parse's time is the fields'
         * classes made and set. Null for nothing parsed.
         */
        @Nullable
        String describe() {
            if (documentNs < 0) {
                return null;
            }

            StringBuilder result = new StringBuilder("document ").append(toMs(documentNs)).append(" ms");

            if (parts > 0) {
                result.append(", ").append(parts).append(" parts ").append(toMs(partsNs)).append(" ms");
            }

            if (paths > 0) {
                result.append(", ").append(paths).append(" paths ").append(toMs(pathsNs)).append(" ms (").append(missing)
                        .append(" missing)");
            }

            return result.toString();
        }

        private static long toMs(long ns) {
            return Math.round(ns / 1_000_000.0);
        }
    }

    /**
     * Of a class read (see readType): its constructor and its fields that have paths, with what they need, got once. Got for each object
     * (every format of a TV player answer, every part of them), the reflection of their fields and annotations was most of a parse's time
     * on a slow box: 0A4V80D1 21:19:12, 969 ms for a 97 KB answer, ~430 ms of it outside the document, the parts and the paths; 27P3799C
     * 1.78 s for 51 KB on a 1.4 GB TV.
     */
    private static final class ClassInfo {
        final Constructor<?> constructor;
        final List<FieldInfo> fields;

        ClassInfo(Constructor<?> constructor, List<FieldInfo> fields) {
            this.constructor = constructor;
            this.fields = fields;
        }
    }

    private static final class FieldInfo {
        final Field field;
        final String[] paths;
        final boolean isPathObj;
        /**
         * Of a list's items, null for a field that isn't a list of one class
         */
        @Nullable
        final Class<?> itemType;

        /**
         * Of each path: read from Gson's tree without JsonPath (see SimpleJsonPath), null for one only JsonPath reads
         */
        final SimpleJsonPath[] simplePaths;
        /**
         * Of each path JsonPath read: compiled once, at its first read (see #compiled). Read by its text, each read looked it up in
         * JsonPath's cache of 400 paths, under its lock, and compiled it again once the other requests' paths had pushed it out.
         */
        private final com.jayway.jsonpath.JsonPath[] compiledPaths;

        FieldInfo(Field field, String[] paths) {
            this.field = field;
            this.paths = paths;
            isPathObj = JsonPathObj.class.isAssignableFrom(field.getType());
            itemType = getItemType(field);
            simplePaths = new SimpleJsonPath[paths.length];
            compiledPaths = new com.jayway.jsonpath.JsonPath[paths.length];

            for (int i = 0; i < paths.length; i++) {
                simplePaths[i] = SimpleJsonPath.parse(paths[i]);
            }
        }

        /**
         * Any thread: two that compile it at once keep either's, the same
         *
         * @throws com.jayway.jsonpath.InvalidPathException for a path that can't be compiled, as its read by its text threw
         */
        com.jayway.jsonpath.JsonPath compiled(int index) {
            com.jayway.jsonpath.JsonPath path = compiledPaths[index];

            if (path == null) {
                path = com.jayway.jsonpath.JsonPath.compile(paths[index]);
                compiledPaths[index] = path;
            }

            return path;
        }

        /**
         * As it was read for each list value: a type it can't tell (e.g. a wildcard) is none, the field's list not read
         */
        @Nullable
        private static Class<?> getItemType(Field field) {
            try {
                return ReflectionHelper.getGenericParamType(field);
            } catch (ClassCastException e) {
                return null;
            }
        }
    }

    private static final Map<Class<?>, ClassInfo> sClassInfos = new ConcurrentHashMap<>();

    private static ClassInfo getClassInfo(Class<?> type) throws NoSuchMethodException {
        ClassInfo info = sClassInfos.get(type);

        if (info != null) {
            return info;
        }

        List<FieldInfo> fields = new ArrayList<>();

        for (Field field : ReflectionHelper.getAllFields(type)) {
            String[] paths = getJsonPath(field.getAnnotations());

            if (paths != null) {
                field.setAccessible(true);
                fields.add(new FieldInfo(field, paths));
            }
        }

        info = new ClassInfo(type.getConstructor(), fields);
        ClassInfo kept = sClassInfos.putIfAbsent(type, info);

        return kept != null ? kept : info;
    }

    /**
     * A part of the document, read as the class of a field (see readType) from the document's own tree: it was written out as text and
     * parsed again for each part, and each part of a part again.
     */
    private static Object part(Object jsonVal, ParseCost cost) {
        cost.parts++;

        return jsonVal;
    }

    /**
     * @param json the response's text, or a part of its document (see part)
     */
    private Object readType(Class<?> type, Object json, ParseCost cost) {
        if (type == null || json == null) {
            return null;
        }

        Object obj = null;
        boolean done = false;

        try {
            ClassInfo info = getClassInfo(type);
            obj = info.constructor.newInstance();

            long parseStartNs = System.nanoTime();
            DocumentContext parser = json instanceof String ? mParser.parse((String) json) : mParser.parse(json);
            cost.onParsed(System.nanoTime() - parseStartNs);

            for (FieldInfo field : info.fields) {
                boolean result = processField(field, obj, type, parser, cost);

                // At least one field is set
                if (result) {
                    done = true;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        return done ? obj : null;
    }

    private boolean processField(FieldInfo info, Object obj, Class<?> type, DocumentContext parser, ParseCost cost) {
        //Log.d(TAG, "Processing on thread: %s", Thread.currentThread().getName());

        boolean done = false;
        Field field = info.field;
        Object jsonVal = null;

        for (int i = 0; i < info.paths.length; i++) {
            long readStartNs = System.nanoTime();
            cost.paths++;

            try {
                jsonVal = readPath(info, i, parser);
                cost.pathsNs += System.nanoTime() - readStartNs;

                // Not there, told without a throw (see SimpleJsonPath): the next path, as after one
                if (jsonVal == SimpleJsonPath.MISSING) {
                    jsonVal = null;
                    cost.missing++;
                    continue;
                }

                break;
            } catch (PathNotFoundException e) {
                cost.pathsNs += System.nanoTime() - readStartNs;
                // Counted, not logged: 1600-1900 of a TV player answer's paths aren't there, each one's line made even unwritten
                cost.missing++;
            }
        }

        if (jsonVal == null) {
            return false;
        }

        try {
            if (info.isPathObj) {
                Object val = readType(field.getType(), part(jsonVal, cost), cost);
                field.set(obj, val);
            } else if (jsonVal instanceof JsonArray) {
                List<Object> list = null;
                Class<?> myType = info.itemType;

                if (myType == null) {
                    Log.e(TAG, "Please, supply generic field for the list type: " + field);
                    return false;
                }

                for (Object jsonObj : (JsonArray) jsonVal) {
                    Object item;

                    if (jsonObj instanceof JsonPrimitive) {
                        item = parsePrimitive((JsonPrimitive) jsonObj);
                    } else {
                        item = readType(myType, part(jsonObj, cost), cost);
                    }

                    if (item != null) {
                        if (list == null) {
                            list = new ArrayList<>();
                        }

                        list.add(item);
                    }
                }

                field.set(obj, list);
            } else if (jsonVal instanceof JsonPrimitive) {
                Object val = parsePrimitive((JsonPrimitive) jsonVal);

                field.set(obj, val);
            } else if (jsonVal instanceof JsonObject) {
                Object val = readType(field.getType(), part(jsonVal, cost), cost);
                field.set(obj, val);
            }

            done = field.get(obj) != null; // field is set
        } catch (IllegalArgumentException e) {
            Log.d(TAG, "%s: Incompatible json value found %s. Same path on different types?", field.getType().getSimpleName(), jsonVal);
        } catch (IllegalAccessException e) {
            Log.d(TAG, "%s: Illegal access with value %s.", field.getType().getSimpleName(), jsonVal);
        }

        return done;
    }

    /**
     * The field's path read from the document: straight from Gson's tree when it only names properties and indexes and isn't there, or
     * is a plain value (see SimpleJsonPath); by JsonPath otherwise, compiled once (see FieldInfo#compiled).
     *
     * @return the value, or {@link SimpleJsonPath#MISSING}
     * @throws PathNotFoundException from JsonPath, for one that isn't there
     */
    private static Object readPath(FieldInfo info, int index, DocumentContext parser) {
        SimpleJsonPath simple = info.simplePaths[index];

        if (simple != null) {
            Object json = parser.json();
            JsonProvider provider = parser.configuration().jsonProvider();

            // What a simple path gives and misses is told for Gson's provider only: another one's is JsonPath's to read
            if (json instanceof JsonElement && provider instanceof GsonJsonProvider) {
                Object value = simple.read((JsonElement) json, provider);

                if (value != SimpleJsonPath.NOT_READ) {
                    return value;
                }
            }
        }

        return parser.read(info.compiled(index));
    }

    private String[] getJsonPath(Class<?> type) {
        Annotation[] annotations = type.getAnnotations();

        return getJsonPath(annotations);
    }

    private static String[] getJsonPath(Annotation[] annotations) {
        for (Annotation annotation : annotations) {
            if (annotation instanceof JsonPath) {
                return ((JsonPath) annotation).value();
            }
        }

        return null;
    }

    private Object parsePrimitive(JsonPrimitive jsonVal) {
        Object val;

        if (jsonVal.isNumber()) {
            if (jsonVal.toString().contains(".")) {
                val = jsonVal.getAsFloat(); // Float
            } else {
                val = jsonVal.getAsInt(); // Integer
            }
        } else if (jsonVal.isBoolean()) {
            val = jsonVal.getAsBoolean(); // Boolean
        } else {
            val = jsonVal.getAsString(); // String
        }

        return val;
    }
}
