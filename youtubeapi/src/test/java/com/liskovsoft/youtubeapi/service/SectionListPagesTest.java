package com.liskovsoft.youtubeapi.service;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.reactivex.Observable;

import static org.junit.Assert.assertEquals;

/**
 * A section's rows are read page after page for as long as the server gives a next one (see
 * YouTubeContentService#emitGroupsPartial): how far it's taken at its word.
 */
@RunWith(RobolectricTestRunner.class)
public class SectionListPagesTest {
    private final YouTubeContentService mService = (YouTubeContentService) YouTubeContentService.instance();
    /**
     * The keys of the pages asked for, in order
     */
    private final List<String> mAsked = new ArrayList<>();

    /**
     * Its last page has no next one: every page is read, and nothing asked after it
     */
    @Test
    public void aSectionIsReadToItsLastPage() {
        List<List<MediaGroup>> pages = read(numbered(3));

        assertEquals(3, pages.size());
        assertEquals(Arrays.asList("key 1", "key 2"), mAsked);
    }

    /**
     * A page that couldn't be read is the section's end, as before
     */
    @Test
    public void aPageThatFailsEndsTheSection() {
        List<List<MediaGroup>> pages = read((nextKey, groupType) -> {
            mAsked.add(nextKey);
            return null;
        });

        assertEquals(1, pages.size());
        assertEquals(Collections.singletonList("key 1"), mAsked);
    }

    /**
     * Each page says another follows, for good: it's read up to the most pages, not for as long as the section is open
     */
    @Test
    public void aSectionThatNeverEndsIsReadSoFar() {
        List<List<MediaGroup>> pages = read(numbered(Integer.MAX_VALUE));

        assertEquals(YouTubeContentService.MAX_SECTION_LIST_PAGES, pages.size());
        assertEquals(YouTubeContentService.MAX_SECTION_LIST_PAGES - 1, mAsked.size());
    }

    /**
     * A page whose next one is a page read before: asked again, the same pages would come round for good
     */
    @Test
    public void aNextPageReadBeforeEndsTheSection() {
        List<List<MediaGroup>> pages = read((nextKey, groupType) -> {
            mAsked.add(nextKey);
            // Page 3 leads back to page 2
            return page("key 2".equals(nextKey) ? "key 1" : "key 2");
        });

        assertEquals(3, pages.size());
        assertEquals(Arrays.asList("key 1", "key 2"), mAsked);
    }

    /**
     * The section was left (its subscriber disposed): no page is asked for nobody
     */
    @Test
    public void aSectionNobodyListensToIsntReadOn() {
        YouTubeContentService.SectionListPages source = numbered(Integer.MAX_VALUE);

        List<List<MediaGroup>> pages = Observable.<List<MediaGroup>>create(emitter -> {
            mService.emitGroupsPartial(emitter, page("key 1"), source);
            emitter.onComplete();
        }).take(2).toList().blockingGet();

        assertEquals(2, pages.size());
        assertEquals(Collections.singletonList("key 1"), mAsked);
    }

    /**
     * The rows of the section's group type are asked for by it, as before
     */
    @Test
    public void aPageIsAskedForByItsRowsType() {
        List<Integer> types = new ArrayList<>();

        read((nextKey, groupType) -> {
            types.add(groupType);
            return null;
        });

        assertEquals(Collections.singletonList(MediaGroup.TYPE_HOME), types);
    }

    private List<List<MediaGroup>> read(YouTubeContentService.SectionListPages source) {
        return Observable.<List<MediaGroup>>create(emitter -> {
            mService.emitGroupsPartial(emitter, page("key 1"), source);
            emitter.onComplete();
        }).toList().blockingGet();
    }

    /**
     * Pages "key 1" to the count's, each leading to the next, the last to none
     */
    private YouTubeContentService.SectionListPages numbered(int count) {
        return (nextKey, groupType) -> {
            mAsked.add(nextKey);
            int number = Integer.parseInt(nextKey.substring("key ".length())) + 1;

            return page(number < count ? "key " + number : null);
        };
    }

    /**
     * A page of one row, and the key of the page after it
     */
    private static kotlin.Pair<List<MediaGroup>, String> page(String nextKey) {
        return new kotlin.Pair<>(Collections.singletonList(row()), nextKey);
    }

    /**
     * A row of Home with videos in it
     */
    private static MediaGroup row() {
        return (MediaGroup) Proxy.newProxyInstance(MediaGroup.class.getClassLoader(), new Class<?>[]{MediaGroup.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getType":
                            return MediaGroup.TYPE_HOME;
                        case "isEmpty":
                        case "isChannelRow":
                        case "isSearchTopicRow":
                            return false;
                        case "getTopic":
                        case "getRowKind":
                            return 0;
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        case "toString":
                            return "row";
                        default:
                            return null;
                    }
                });
    }
}
