package com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.PathNotFoundException;
import com.jayway.jsonpath.spi.json.GsonJsonProvider;
import com.jayway.jsonpath.spi.mapper.GsonMappingProvider;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Half the paths of a TV player answer aren't there (3ZDV41CQ: 537 of 1132, 1278 ms of a cold parse; KWBGDHPX: 671 of 1442), and
 * JsonPath threw for each. A path of names and indexes is read from Gson's tree instead (see SimpleJsonPath): it must give what
 * JsonPath gives, and miss what JsonPath misses.
 */
public class SimpleJsonPathTest {
    private static final String DOCUMENT = "{"
            + "\"a\": {\"b\": {\"c\": \"text\", \"n\": 5, \"big\": 1700000000000, \"dec\": 1.5, \"exp\": 1.5e3, \"e3\": 1e3,"
            + " \"neg\": -2, \"zero\": 0.0, \"t\": true, \"f\": false, \"nul\": null, \"obj\": {\"x\": 1},"
            + " \"arr\": [1, \"two\", null, {\"y\": 2}, [3], 2.50, 4e2, true]}},"
            + "\"empty\": [], \"emptyObj\": {}, \"nullTop\": null, \"str\": \"s\", \"num\": 7, \"_under1\": \"u\","
            + "\"list\": [{\"id\": 1}, {\"id\": 2, \"gone\": null}]"
            + "}";
    /**
     * There, not there, and through every kind of value that isn't an object or an array where the path wants one
     */
    private static final String[] PATHS = {
            "$.a", "$.a.b", "$.a.b.c", "$.a.b.n", "$.a.b.big", "$.a.b.dec", "$.a.b.exp", "$.a.b.e3", "$.a.b.neg", "$.a.b.zero",
            "$.a.b.t", "$.a.b.f", "$.a.b.nul", "$.a.b.nul.x", "$.a.b.nul[0]", "$.a.b.obj", "$.a.b.obj.x", "$.a.b.obj.z",
            "$.a.b.arr", "$.a.b.arr[0]", "$.a.b.arr[1]", "$.a.b.arr[2]", "$.a.b.arr[2].x", "$.a.b.arr[3]", "$.a.b.arr[3].y",
            "$.a.b.arr[3].z", "$.a.b.arr[4]", "$.a.b.arr[4][0]", "$.a.b.arr[4][1]", "$.a.b.arr[5]", "$.a.b.arr[6]", "$.a.b.arr[7]",
            "$.a.b.arr[8]", "$.a.b.arr[100]", "$.a.b.arr.x", "$.a.b.c.x", "$.a.b.c[0]", "$.a.b.obj[0]", "$.a.b.n[0]", "$.a.b.n.x",
            "$.a.b.t.x", "$.a.x", "$.a.x.y", "$.x", "$.x.y.z", "$.x[0]", "$.empty", "$.empty[0]", "$.empty.x", "$.emptyObj",
            "$.emptyObj.x", "$.emptyObj[0]", "$.nullTop", "$.nullTop.x", "$.nullTop[0]", "$.str", "$.num", "$._under1",
            "$.list", "$.list[0]", "$.list[0].id", "$.list[1].id", "$.list[1].gone", "$.list[2].id", "$.list[2]", "$[0]", "$[0].a",
    };
    private final Configuration mConfiguration = Configuration.builder()
            .mappingProvider(new GsonMappingProvider())
            .jsonProvider(new GsonJsonProvider())
            .build();

    @Test
    public void aPathOfNamesAndIndexesIsRead() {
        for (String path : new String[] {"$.a", "$.a.b.c", "$.a.b[0].c", "$[1]", "$[1][0]", "$._under1", "$.a1.B2[12].c_d"}) {
            assertNotNull(path, SimpleJsonPath.parse(path));
        }
    }

    /**
     * A wildcard, a slice, a filter, a function, a deep scan, a quoted or unusual name, a negative index, the root alone: JsonPath's
     */
    @Test
    public void anyOtherPathIsLeftToJsonPath() {
        for (String path : new String[] {"$", "$.a[*]", "$.a[*].b", "$[*]", "$..a", "$.a..b", "$['a']", "$.a['b']", "$.a[-1]",
                "$.a[1:]", "$.a[0,1]", "$.a[?(@.b)]", "$.a.length()", "a.b", "@.a", "$.a-b", "$.1a", "$.a.", "$.", "$.a[1",
                "$.a[]", "$.a[1234567]", "$.a b", "$.a[ 1 ]", "$a", ""}) {
            assertNull(path, SimpleJsonPath.parse(path));
        }

        assertNull(SimpleJsonPath.parse(null));
    }

    /**
     * What decides it: for each path, the same value as JsonPath's read, or missing where JsonPath throws that it isn't there. An
     * object or an array is left to JsonPath, whose answer is its copy of that part.
     */
    @Test
    public void aPathGivesWhatJsonPathGivesAndMissesWhatItMisses() {
        DocumentContext document = JsonPath.using(mConfiguration).parse(DOCUMENT);
        JsonElement root = (JsonElement) document.json();

        for (String path : PATHS) {
            SimpleJsonPath simple = SimpleJsonPath.parse(path);
            assertNotNull(path, simple);
            Object actual = simple.read(root, mConfiguration.jsonProvider());
            Object expected;

            try {
                expected = document.read(path);
            } catch (PathNotFoundException e) {
                assertSame(path, SimpleJsonPath.MISSING, actual);
                continue;
            }

            if (expected instanceof JsonObject || expected instanceof JsonArray) {
                assertSame(path, SimpleJsonPath.NOT_READ, actual);
                continue;
            }

            assertNotNull(path, expected);
            assertEquals(path, expected, actual);
            assertEquals(path, expected.getClass(), actual.getClass());
            // As JsonPathTypeAdapter#parsePrimitive reads it: by its text, a number with a point a float, any other an int
            assertEquals(path, expected.toString(), actual.toString());

            if (expected instanceof JsonPrimitive && ((JsonPrimitive) expected).isNumber()) {
                assertEquals(path, ((JsonPrimitive) expected).getAsNumber().getClass(), ((JsonPrimitive) actual).getAsNumber().getClass());
                assertEquals(path, ((JsonPrimitive) expected).getAsInt(), ((JsonPrimitive) actual).getAsInt());
                assertEquals(path, ((JsonPrimitive) expected).getAsFloat(), ((JsonPrimitive) actual).getAsFloat(), 0f);
            }
        }
    }

    /**
     * The cases the list above must hold, so that it can't pass by testing nothing
     */
    @Test
    public void theComparedPathsCoverEveryKind() {
        DocumentContext document = JsonPath.using(mConfiguration).parse(DOCUMENT);
        JsonElement root = (JsonElement) document.json();
        int missing = 0;
        int notRead = 0;
        int values = 0;

        for (String path : PATHS) {
            Object actual = SimpleJsonPath.parse(path).read(root, mConfiguration.jsonProvider());

            if (actual == SimpleJsonPath.MISSING) {
                missing++;
            } else if (actual == SimpleJsonPath.NOT_READ) {
                notRead++;
            } else {
                values++;
            }
        }

        assertTrue("missing " + missing, missing >= 25);
        assertTrue("not read " + notRead, notRead >= 10);
        assertTrue("values " + values, values >= 20);
        assertEquals(PATHS.length, missing + notRead + values);
    }

    @Test
    public void aValueThatIsThereIsGivenAndOneThatIsntIsMissing() {
        JsonElement root = (JsonElement) JsonPath.using(mConfiguration).parse(DOCUMENT).json();

        assertEquals(new JsonPrimitive("text"), SimpleJsonPath.parse("$.a.b.c").read(root, mConfiguration.jsonProvider()));
        assertEquals(new JsonPrimitive(true), SimpleJsonPath.parse("$.a.b.arr[7]").read(root, mConfiguration.jsonProvider()));
        assertSame(SimpleJsonPath.MISSING, SimpleJsonPath.parse("$.a.b.missing").read(root, mConfiguration.jsonProvider()));
        assertSame(SimpleJsonPath.MISSING, SimpleJsonPath.parse("$.missing.b.c").read(root, mConfiguration.jsonProvider()));
        assertSame(SimpleJsonPath.NOT_READ, SimpleJsonPath.parse("$.a.b").read(root, mConfiguration.jsonProvider()));
    }

    /**
     * A part of the document read as the class of a field is its own document (see JsonPathTypeAdapter#part): the paths are read from
     * its root, whatever kind it is
     */
    @Test
    public void aPartIsReadFromItsOwnRoot() {
        JsonElement root = (JsonElement) JsonPath.using(mConfiguration).parse(DOCUMENT).json();
        JsonElement list = root.getAsJsonObject().get("list");
        JsonElement item = list.getAsJsonArray().get(1);

        assertEquals(new JsonPrimitive(2).getAsInt(),
                ((JsonPrimitive) SimpleJsonPath.parse("$.id").read(item, mConfiguration.jsonProvider())).getAsInt());
        assertEquals(1, ((JsonPrimitive) SimpleJsonPath.parse("$[0].id").read(list, mConfiguration.jsonProvider())).getAsInt());
        assertSame(SimpleJsonPath.MISSING, SimpleJsonPath.parse("$.id").read(list, mConfiguration.jsonProvider()));
        assertSame(SimpleJsonPath.MISSING, SimpleJsonPath.parse("$.id").read(new JsonPrimitive("text"), mConfiguration.jsonProvider()));
    }
}
