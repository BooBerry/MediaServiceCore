package com.liskovsoft.youtubeapi.videoinfo.V2;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.youtubeapi.app.potokennp2.visitor.VisitorService;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;

/**
 * The visitor VISIONOS is asked as: it goes without the account. Of some visitors, 3 in 10 (2027-01-01), its URLs give the first minute of
 * most videos only, and answer 403 for the rest without a poToken, which it has none of: of every video, while another visitor's play
 * to the end. DMXQ7KWJ: five videos in nine days stopped 24-36 s in, their buffer a minute's, and went on with another client after a
 * reload. Such a visitor is changed for another one, for the rest of the run.
 */
final class DirectVisitor {
    private static final String TAG = DirectVisitor.class.getSimpleName();
    /**
     * In the fexp of the URLs held back so: in the 47 that were refused past the first minute, in none of the 115 that weren't (2027-01-01)
     */
    private static final String HELD_EXPERIMENT = "52227522";
    /**
     * Asked as before the run stays with the first one, 0.35 s each: with 3 in 10 held, all five are once in 400 times
     */
    private static final int MAX_VISITORS = 5;
    /**
     * Null for the app's own
     */
    @Nullable
    private volatile String mVisitorData;
    private volatile boolean mIsGivenUp;

    interface Request {
        /**
         * @param visitorData null for the app's own visitor
         */
        @Nullable
        VideoInfo ask(@Nullable String visitorData);
    }

    /**
     * @return the answer given to a visitor whose URLs aren't held back. The first one when no such visitor is found: it plays its first
     * minute, and the player moves on from there.
     */
    @Nullable
    VideoInfo ask(Request request) {
        VideoInfo first = request.ask(mVisitorData);

        if (mIsGivenUp || !isHeld(first)) {
            return first;
        }

        VideoInfo other = FetchStages.time("another visitor", null, () -> askAsAnother(request));

        return other != null ? other : first;
    }

    @Nullable
    private VideoInfo askAsAnother(Request request) {
        try {
            for (int i = 1; i <= MAX_VISITORS; i++) {
                Log.d(TAG, "This visitor's URLs are held back after their first minute: asking as another (%s of %s)", i, MAX_VISITORS);
                String visitorData = VisitorService.INSTANCE.getVisitorData();
                VideoInfo info = visitorData != null ? request.ask(visitorData) : null;

                // Not answered, or refused to this visitor (e.g. the bot check)
                if (info == null || info.isUnplayable()) {
                    return null;
                }

                if (!isHeld(info)) {
                    mVisitorData = visitorData;
                    return info;
                }
            }

            mIsGivenUp = true;
        } catch (RuntimeException e) { // no connection: there's an answer already
            Log.e(TAG, "Can't ask as another visitor: %s", e.getMessage());
        }

        return null;
    }

    /**
     * Not a live stream's: such a visitor gets all of its segments
     */
    private static boolean isHeld(@Nullable VideoInfo info) {
        if (info == null || info.isLive() || Helpers.isNullOrEmpty(info.getAdaptiveFormats())) {
            return false;
        }

        String experiments = info.getAdaptiveFormats().get(0).getUrlHolder().getParam("fexp");

        return experiments != null && experiments.contains(HELD_EXPERIMENT);
    }
}
