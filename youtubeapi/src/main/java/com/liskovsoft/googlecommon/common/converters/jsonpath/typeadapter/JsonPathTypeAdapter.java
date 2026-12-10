package com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter;

import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.ParseContext;
import com.jayway.jsonpath.PathNotFoundException;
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
     * Where a parse's time went (see read): its document's tree made, and the parts of it each written out again and parsed again for
     * the class of a field (see processField). The rest is the fields' paths read and set. A TV player answer of 100-110 KB took
     * 0.8-1.0 s to parse on an Amlogic box, 20-33 KB 0.1-0.3 s (NBFFQG45).
     */
    private static final class ParseCost {
        long documentNs = -1;
        int parts;
        long partChars;
        long partsNs;
        /**
         * The fields' paths read, the ones not there (each a PathNotFoundException thrown), and the time the reads took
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
         * E.g. "document 120 ms, 230 parts 410 ms (310 KB), 900 paths 300 ms (520 missing)": the rest of the parse's time is the
         * fields' classes made and set. Null for nothing parsed.
         */
        @Nullable
        String describe() {
            if (documentNs < 0) {
                return null;
            }

            StringBuilder result = new StringBuilder("document ").append(toMs(documentNs)).append(" ms");

            if (parts > 0) {
                result.append(", ").append(parts).append(" parts ").append(toMs(partsNs)).append(" ms (")
                        .append(FetchStages.formatBytes(partChars)).append(")");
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
     * A part of the document, written out again to be parsed as the class of a field (see readType)
     */
    private static String writeOut(Object jsonVal, ParseCost cost) {
        long startNs = System.nanoTime();
        String part = jsonVal.toString();
        cost.parts++;
        cost.partChars += part.length();
        cost.partsNs += System.nanoTime() - startNs;

        return part;
    }

    private Object readType(Class<?> type, String jsonContent, ParseCost cost) {
        if (type == null || jsonContent == null) {
            return null;
        }

        Object obj = null;
        boolean done = false;

        try {
            Constructor<?> constructor = type.getConstructor();
            obj = constructor.newInstance();

            long parseStartNs = System.nanoTime();
            DocumentContext parser = mParser.parse(jsonContent);
            cost.onParsed(System.nanoTime() - parseStartNs);

            List<Field> fields = ReflectionHelper.getAllFields(type);

            for (Field field : fields) {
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

    private boolean processField(Field field, Object obj, Class<?> type, DocumentContext parser, ParseCost cost) {
        //Log.d(TAG, "Processing on thread: %s", Thread.currentThread().getName());

        boolean done = false;
        field.setAccessible(true);
        String[] jsonPath = getJsonPath(field);

        if (jsonPath == null) {
            return false;
        }

        Object jsonVal = null;

        for (String path : jsonPath) {
            long readStartNs = System.nanoTime();
            cost.paths++;

            try {
                jsonVal = parser.read(path);
                cost.pathsNs += System.nanoTime() - readStartNs;
                break;
            } catch (PathNotFoundException e) {
                cost.pathsNs += System.nanoTime() - readStartNs;
                cost.missing++;
                Log.d(TAG, type.getSimpleName() + ": Path not found: " + path);
            }
        }

        if (jsonVal == null) {
            return false;
        }

        try {
            if (JsonPathObj.class.isAssignableFrom(field.getType())) {
                Object val = readType(field.getType(), writeOut(jsonVal, cost), cost);
                field.set(obj, val);
            } else if (jsonVal instanceof JsonArray) {
                List<Object> list = null;
                Class<?> myType = ReflectionHelper.getGenericParamType(field);

                if (myType == null) {
                    Log.e(TAG, "Please, supply generic field for the list type: " + field);
                    return false;
                }

                for (Object jsonObj : (JsonArray) jsonVal) {
                    Object item;

                    if (jsonObj instanceof JsonPrimitive) {
                        item = parsePrimitive((JsonPrimitive) jsonObj);
                    } else {
                        item = readType(myType, writeOut(jsonObj, cost), cost);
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
                Object val = readType(field.getType(), writeOut(jsonVal, cost), cost);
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

    private String[] getJsonPath(Class<?> type) {
        Annotation[] annotations = type.getAnnotations();

        return getJsonPath(annotations);
    }

    private String[] getJsonPath(Field field) {
        Annotation[] annotations = field.getAnnotations();

        return getJsonPath(annotations);
    }

    private String[] getJsonPath(Annotation[] annotations) {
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
