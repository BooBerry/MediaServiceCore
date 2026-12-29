package com.liskovsoft.youtubeapi.feedback;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.mylogger.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Removes videos from History by their feedback tokens: all with one request, then each one its answer didn't confirm on its own. One
 * request is done at once, so leaving the app right after doesn't lose the rest. What's removed is what YouTube says it took, not what
 * was sent.
 */
final class HistoryRemoval {
    private static final String TAG = HistoryRemoval.class.getSimpleName();

    interface Sender {
        /**
         * Sends the tokens with one request
         * @return whether YouTube took each of them, in their order. Null when its answer doesn't say.
         * @throws RuntimeException the request failed
         */
        @Nullable
        List<Boolean> send(List<String> feedbackTokens);
    }

    private HistoryRemoval() {
    }

    /**
     * @return the tokens of the videos removed
     * @throws RuntimeException the request failed, and none was removed
     */
    static List<String> remove(List<String> feedbackTokens, Sender sender) {
        Set<String> left = new LinkedHashSet<>(feedbackTokens);
        List<String> removed = new ArrayList<>();

        if (left.size() > 1) {
            List<String> tokens = new ArrayList<>(left);
            List<Boolean> results = sender.send(tokens);

            // Fewer answers than tokens don't tell which ones they're of
            if (results != null && results.size() == tokens.size()) {
                for (int i = 0; i < tokens.size(); i++) {
                    if (results.get(i)) {
                        removed.add(tokens.get(i));
                    }
                }
            }

            left.removeAll(removed);
        }

        for (String token : left) {
            List<Boolean> results;

            try {
                results = sender.send(Collections.singletonList(token));
            } catch (RuntimeException e) {
                if (removed.isEmpty()) {
                    throw e;
                }

                // The next ones aren't sent: they'd fail the same way (e.g. no network, HTTP 429)
                Log.e(TAG, "Removed %s of %s videos from history: %s", removed.size(), feedbackTokens.size(), e.getMessage());
                break;
            }

            // An answer that doesn't say is a yes: YouTube took the request, and it was about this video only
            if (results == null || results.size() != 1 || results.get(0)) {
                removed.add(token);
            }
        }

        return removed;
    }
}
