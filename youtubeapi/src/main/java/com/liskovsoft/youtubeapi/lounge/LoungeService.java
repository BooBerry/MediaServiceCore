package com.liskovsoft.youtubeapi.lounge;

import com.liskovsoft.mediaserviceinterfaces.RemoteControlService;
import com.liskovsoft.sharedutils.helpers.AppInfoHelpers;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.sharedutils.okhttp.ProxyAuthenticator;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter.JsonPathTypeAdapter;
import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.youtubeapi.lounge.models.bind.ScreenId;
import com.liskovsoft.youtubeapi.lounge.models.commands.CommandItem;
import com.liskovsoft.youtubeapi.lounge.models.commands.CommandList;
import com.liskovsoft.youtubeapi.lounge.models.commands.PlaylistParams;
import com.liskovsoft.youtubeapi.lounge.models.info.PairingCodeV2;
import com.liskovsoft.youtubeapi.lounge.models.info.TokenInfo;
import com.liskovsoft.youtubeapi.lounge.models.info.TokenInfoList;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Request.Builder;
import okhttp3.Response;
import retrofit2.Call;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.net.ProxySelector;
import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class LoungeService {
    private static final String TAG = LoungeService.class.getSimpleName();
    private static final long TOKEN_ACTIVE_TIME_MS = 30 * 60 * 1_000;
    /**
     * Between two sessions (see #getPauseMs): fix too frequent request
     */
    private static final long MIN_PAUSE_MS = 3_000;
    private static final long MAX_PAUSE_MS = 30_000;
    private static LoungeService sInstance;
    private final BindManager mBindManager;
    private final InfoManager mInfoManager;
    private final CommandManager mCommandManager;
    private final JsonPathTypeAdapter<CommandList> mLineSkipAdapter;
    private String mScreenName;
    /**
     * Set last, after the screen id and its secret, by initConstants: a thread that sees it sees them too
     */
    private volatile String mLoungeToken;
    private String mDeviceId;
    private long mTokenInitTimeMs;
    private String mScreenId;
    /**
     * Of mScreenId: every screen request of the lounge carries it (see BindParams#SCREEN_ID_SECRET)
     */
    private String mScreenIdSecret;
    private String mSessionId;
    private String mGSessionId;
    /**
     * Of the sessions' reads (see #getSessionClient), and what it was made with. The listening thread's.
     */
    private OkHttpClient mSessionClient;
    private OkHttpClient mSessionClientOf;
    private ProxySelector mSessionClientProxy;
    /**
     * Whether the last try opened a session. The listening thread's.
     */
    private boolean mIsSessionOpened;
    /**
     * Guards the playlist of the phone (mCtt, mPlaylistIndex, mPlaylistId, mQueueIds): written by the listening thread, read by the
     * posts. Not the instance's lock, which initConstants holds through its requests.
     */
    private final Object mPlaylistLock = new Object();
    private String mCtt;
    private String mPlaylistIndex;
    private String mPlaylistId;
    /**
     * The videos of the phone's queue, by which nowPlaying gives the index of the video playing: the TV moves on by itself (autoplay),
     * and the index of the phone's last command is then out of date
     */
    private String[] mQueueIds;

    private LoungeService() {
        mBindManager = RetrofitHelper.create(BindManager.class);
        mInfoManager = RetrofitHelper.create(InfoManager.class);
        mCommandManager = RetrofitHelper.create(CommandManager.class);
        mLineSkipAdapter = RetrofitHelper.adaptJsonPathSkip(CommandList.class);
    }

    public static LoungeService instance() {
        if (sInstance == null) {
            sInstance = new LoungeService();
        }

        return sInstance;
    }

    public String getPairingCode() {
        initConstants();

        return getPairingCodeInt();
    }

    private String getPairingCodeInt() {
        if (mLoungeToken == null || mScreenId == null) {
            return null;
        }

        Call<PairingCodeV2> pairingCodeWrapper = mBindManager.getPairingCodeV2(
                mLoungeToken,
                mScreenId,
                mScreenName,
                BindParams.ACCESS_TYPE,
                BindParams.APP,
                mDeviceId,
                BindParams.QR,
                mScreenIdSecret,
                BindParams.ENFORCE_SCREEN_ID_SECRET_VALUE);
        PairingCodeV2 pairingCode = RetrofitHelper.get(pairingCodeWrapper);

        mLoungeToken = null; // apply changes (restart the service)

        // Pairing code XXX-XXX-XXX-XXX
        return pairingCode != null ? pairingCode.getPairingCode() : null;
    }

    /**
     * Pairs a sender with this screen by a pairing code the sender made, as a DIAL launch request has it (pairingCode=...). The sender
     * then joins the lounge of this screen, the one the commands are listened for in.
     *
     * @return true when the code was accepted
     */
    public boolean registerPairingCode(String pairingCode) {
        if (pairingCode == null || pairingCode.isEmpty()) {
            return false;
        }

        initConstants();

        if (mLoungeToken == null || mScreenId == null || mScreenIdSecret == null) {
            Log.e(TAG, "Can't register the pairing code: no screen id");
            return false;
        }

        Call<Void> wrapper = mInfoManager.registerPairingCode(
                BindParams.ACCESS_TYPE,
                BindParams.APP,
                pairingCode,
                mScreenId,
                mScreenName,
                mDeviceId,
                mScreenIdSecret,
                BindParams.ENFORCE_SCREEN_ID_SECRET_VALUE);
        retrofit2.Response<Void> response = RetrofitHelper.getResponse(wrapper);

        boolean isAccepted = response != null && response.isSuccessful();
        Log.d(TAG, "Register pairing code: %s", isAccepted ? "accepted" : "refused");

        return isAccepted;
    }

    /**
     * Process couldn't be stopped, only interrupted.
     */
    public void startListening(OnCommand callback) {
        int failures = 0;

        // It's common to stream to be interrupted multiple times
        while (true) {
            mIsSessionOpened = false;
            LoungeSessions.onTry();

            try {
                initConstants();
                startListeningInt(callback);
            } catch (SocketTimeoutException e) {
                Log.e(TAG, "Connection hanged. Reconnecting...");
            } catch (InterruptedIOException e) {
                Log.e(TAG, "Oops. Stopping. Listening thread interrupted.");
                break;
            } catch (NullPointerException e) {
                Log.e(TAG, "Oops. Stopping. Got NPE.");
                e.printStackTrace();
                break;
            } catch (Exception e) {
                Log.e(TAG, e.getMessage());
                // Continue to listen whichever is happening.

                // A request that didn't connect or timed out, before the session's read, which tells its own (see startListeningInt)
                String reason = e instanceof IOException ? null : ConnectionErrors.describeWithHost(e);

                if (reason != null) {
                    LoungeSessions.onFailed(reason);
                }
            }

            failures = mIsSessionOpened ? 0 : failures + 1;

            try {
                Thread.sleep(getPauseMs(failures));
            } catch (InterruptedException e) {
                Log.e(TAG, "Oops. Stopping. Listening thread interrupted.");
                break;
            }
        }
    }

    /**
     * Before the next session: longer with each try in a row that opened none. A connection that failed was tried again at once, for as
     * long as it failed: the network of a TV turned off can be gone for hours (CW46K6EB #1).
     */
    static long getPauseMs(int failures) {
        return Math.min(MAX_PAUSE_MS, MIN_PAUSE_MS * Math.max(1, failures));
    }

    /**
     * One thread at a time (the listening loop, the pairing code, DIAL's): two making a screen id each would keep one's id with the
     * other's secret, which the lounge refuses for good
     */
    private synchronized void initConstants() {
        if (mScreenName == null) {
            mScreenName = String.format(
                    "%s (%s)",
                    Helpers.getUserDeviceName(GlobalPreferences.context()),
                    AppInfoHelpers.getAppLabel(GlobalPreferences.context())
            );
        }

        if (mLoungeToken == null || isTokenOutdated()) {
            // No session is opened with an outdated token while a new one is asked for
            mLoungeToken = null;
            MediaServiceData data = MediaServiceData.instance();
            String screenId = data.getScreenId();
            String screenIdSecret = data.getScreenIdSecret();

            // The lounge refuses a screen id without its secret (HTTP 403 "Invalid or missing screen id secret.", since 2026-12-15). An id
            // made before has none: a new one replaces it, and the phones linked to the old one, which YouTube already dropped, link again.
            if (screenId == null || screenIdSecret == null) {
                ScreenId created = createScreenId();
                screenId = created != null ? created.getScreenId() : null;
                screenIdSecret = created != null ? created.getScreenIdSecret() : null;
            }

            TokenInfo screen = getTokenInfo(screenId);

            if (screen != null) {
                mScreenId = screen.getScreenId();
                mScreenIdSecret = screenIdSecret;
                mTokenInitTimeMs = System.currentTimeMillis();
                mLoungeToken = screen.getLoungeToken();
            }
        }

        if (mDeviceId == null) {
            mDeviceId = MediaServiceData.instance().getDeviceId();
        }
    }

    private void startListeningInt(OnCommand callback) throws IOException {
        if (mLoungeToken == null) {
            // No screen yet (initConstants failed): the loop asks again after its pause
            LoungeSessions.onFailed(RetrofitHelper.takeFailureReason());
            return;
        }

        Log.d(TAG, "Opening session...");

        CommandList sessionInfos = getSessionBind();
        String sessionId = sessionInfos != null ? sessionInfos.getParam(CommandItem.TYPE_SESSION_ID) : null;
        String gSessionId = sessionInfos != null ? sessionInfos.getParam(CommandItem.TYPE_G_SESSION_ID) : null;

        if (sessionId == null || gSessionId == null) {
            Log.e(TAG, "Can't open a session because it's empty. Expired lounge token or too frequent request?");
            LoungeSessions.onFailed(RetrofitHelper.takeFailureReason());
            mLoungeToken = null;
            return;
        }

        mSessionId = sessionId;
        mGSessionId = gSessionId;

        Log.d(TAG, "SID: %s, gsessionid: %s", mSessionId, mGSessionId);

        String url = BindParams.createBindRpcUrl(
                mScreenName,
                mDeviceId,
                mLoungeToken,
                mSessionId,
                mGSessionId,
                mScreenIdSecret);
        Request request = new Builder().url(url).build();
        OkHttpClient client = getSessionClient();

        Log.d(TAG, "Starting read session...");

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                String reason = RetrofitHelper.withHost("HTTP " + response.code(), request.url().host());
                Log.e(TAG, "Can't read the session: %s", reason);
                LoungeSessions.onFailed(reason);
                return;
            }

            mIsSessionOpened = true;
            LoungeSessions.onOpened();
            InputStream in = response.body().byteStream();
            BufferedReader reader = new BufferedReader(new InputStreamReader(in));
            String result = "";
            String line;

            // The opening commands (session ids, loungeStatus) aren't replayed, except the lounge's getNowPlaying: it asks for the
            // screen's state when a session opens, and gets it once the session reads
            notifySessionReady(sessionInfos, callback);

            while((line = reader.readLine()) != null) {
                if (mLoungeToken == null) {
                    // restart service
                    break;
                }

                result += line + "\n";

                boolean isLastLine = line.equals("]") && !result.endsWith("\"noop\"]\n]\n");

                if (isLastLine) {
                    Log.d(TAG, "New command: \n" + result);

                    CommandList infos = toCommandInfos(result);

                    processCommands(infos, callback);

                    result = "";
                }
            }
        } catch (IOException e) {
            String reason = ConnectionErrors.describe(e);
            LoungeSessions.onFailed(RetrofitHelper.withHost(reason != null ? reason : e.getClass().getSimpleName(), request.url().host()));
            throw e;
        } finally {
            Log.d(TAG, "Closing session...");
        }
    }

    /**
     * One for all the sessions, till the app's client or its proxy is another one: a client made for each kept its connections, their
     * threads and its TLS context for minutes after its session.
     */
    private OkHttpClient getSessionClient() {
        OkHttpClient appClient = OkHttpManager.instance().getClient();
        ProxySelector proxySelector = ProxySelector.getDefault();

        if (mSessionClient == null || mSessionClientOf != appClient || mSessionClientProxy != proxySelector) {
            mSessionClientOf = appClient;
            mSessionClientProxy = proxySelector;
            mSessionClient = new OkHttpClient.Builder()
                    // The app's lookups, e.g. IPv4 only when IPv6 doesn't connect (see OkHttpManager.isIpv6Disabled)
                    .dns(appClient.dns())
                    // Through the app's proxy, as the app's client: its login too
                    .proxyAuthenticator(ProxyAuthenticator.INSTANCE)
                    // No command during one minute could be a sign of hanged connection.
                    .readTimeout(60_000, TimeUnit.MILLISECONDS)
                    .build();
        }

        return mSessionClient;
    }

    /**
     * The opening getNowPlaying of a session to the callback, or, when the lounge sent none, the session's gsessionid, which asks for the
     * state the same way (see YouTubeCommand#from)
     */
    private static void notifySessionReady(CommandList opening, OnCommand callback) {
        if (opening.getCommands() == null) {
            return;
        }

        CommandItem ready = null;

        for (CommandItem item : opening.getCommands()) {
            if (item == null) {
                continue;
            }

            if (CommandItem.TYPE_GET_NOW_PLAYING.equals(item.getType())) {
                callback.onCommand(item);
                return;
            }

            if (CommandItem.TYPE_G_SESSION_ID.equals(item.getType())) {
                ready = item;
            }
        }

        if (ready != null) {
            callback.onCommand(ready);
        }
    }

    private void processCommands(CommandList commandList, OnCommand callback) {
        if (commandList == null || commandList.getCommands() == null) {
            return;
        }

        for (CommandItem commandItem : commandList.getCommands()) {
            if (commandItem == null || commandItem.getType() == null) {
                continue;
            }

            updateData(commandItem);
            callback.onCommand(commandItem);
        }
    }

    public void postStartPlaying(String videoId, long positionMs, long durationMs, int state) {
        Log.d(TAG, "Post nowPlaying id: %s, pos: %s, dur: %s...", videoId, positionMs, durationMs);
        //postCommand(
        //        CommandParams.getNowPlaying(videoId, positionMs, durationMs, CommandParams.STATE_IDLE, mCtt, mPlaylistId, mPlaylistIndex),
        //        createStateChange(positionMs, durationMs, toLoungeState(state))
        //);

        Map<String, String> nowPlaying;

        synchronized (mPlaylistLock) {
            if (videoId == null) {
                // An empty player: no playlist, index or tracking token of an earlier video
                nowPlaying = CommandParams.getNowPlaying(null, 0, 0, CommandParams.STATE_PAUSED, null, null, null);
            } else {
                // Live stream fix (negative position)
                long position = positionMs < 0 ? durationMs : positionMs;
                nowPlaying = CommandParams.getNowPlaying(videoId, position, durationMs, toLoungeState(state), mCtt, mPlaylistId,
                        currentIndex(videoId, mQueueIds, mPlaylistIndex));
            }
        }

        postCommand(nowPlaying);
    }

    /**
     * The index of the video in the phone's queue, by its id: the index of the phone's last command once the TV moved on by itself is
     * out of date. Without a queue, that index. A video in the queue twice keeps that index when it's one of them, else none.
     */
    static String currentIndex(String videoId, String[] queueIds, String fallback) {
        if (queueIds == null || queueIds.length == 0) {
            return fallback;
        }

        int found = -1;

        for (int i = 0; i < queueIds.length; i++) {
            if (!videoId.equals(queueIds[i])) {
                continue;
            }

            if (found >= 0) {
                // Twice: only the one the phone chose is certain
                for (int j = 0; j < queueIds.length; j++) {
                    if (String.valueOf(j).equals(fallback) && videoId.equals(queueIds[j])) {
                        return fallback;
                    }
                }

                return null;
            }

            found = i;
        }

        return found < 0 ? null : String.valueOf(found);
    }

    public void postStateChange(long positionMs, long durationMs, int state) {
        Map<String, String> stateChange = createStateChange(positionMs, durationMs, toLoungeState(state));
        postCommand(stateChange);
    }

    private Map<String, String> createStateChange(long positionMs, long durationMs, int state) {
        // Live stream fix (negative position)
        if (positionMs < 0) {
            //positionMs = Math.abs(positionMs);
            // Live stream has no duration, so we can set position to duration to avoid negative value.
            // In fact, if you want to keep the time on the phone consistent with the time on the TV,
            // you need to synchronize the duration every second; otherwise, the effect will be very poor, and the time will keep flickering.
            // So it's better to set the position directly to duration.
            // Anyway, there is no duration for live broadcasts, and the phone will directly display "live broadcasting" instead of showing the time.
            positionMs = durationMs;
        }

        Map<String, String> stateChange = null;

        // A paused position past the end (a saved one, after the TV app restarted) is reported as the end, not dropped
        if (state == CommandParams.STATE_PAUSED && durationMs > 0 && positionMs > durationMs) {
            positionMs = durationMs;
        }

        if (durationMs > 0 && positionMs <= durationMs) {
            Log.d(TAG, "Post onStateChange pos: %s, dur: %s, state: %s...", positionMs, durationMs, state);

            stateChange = CommandParams.getOnStateChange(
                    positionMs,
                    durationMs,
                    state
            );
        }

        return stateChange;
    }

    public void postVolumeChange(int volume) {
        if (volume == -1) {
            return;
        }
        Log.d(TAG, "Post onVolumeChanged: %s...", volume);
        postCommand(CommandParams.getOnVolumeChanged(volume));
    }

    public void postSubtitleChange(String vssId, String languageCode) {
        vssId = vssId != null ? vssId.trim() : "";

        if (vssId.isEmpty()) {
            Log.d(TAG, "Post onSubtitleChange: cc off");
            postCommand(CommandParams.getOnSubtitlesTrackChanged(null, null));
        } else {
            Log.d(TAG, "Post onSubtitleChange: %s", languageCode);
            postCommand(CommandParams.getOnSubtitlesTrackChanged(vssId, languageCode));
        }
    }

    public synchronized void resetData() {
        mLoungeToken = null;
        mScreenId = mScreenIdSecret = mSessionId = mGSessionId = mDeviceId = null;

        synchronized (mPlaylistLock) {
            mCtt = mPlaylistIndex = mPlaylistId = null;
            mQueueIds = null;
        }

        MediaServiceData.instance().setScreenId(null);
        MediaServiceData.instance().setScreenIdSecret(null);
        MediaServiceData.instance().setDeviceId(null);
    }

    private void postOnPrevNextChange() {
        if (!ServiceHelper.checkNonNull(mSessionId, mGSessionId, mLoungeToken, mScreenIdSecret)) {
            return;
        }

        Log.d(TAG, "Post onPrevNextChange...");

        postCommand(CommandParams.getOnPrevNextChange());
    }

    /**
     * The phone's playlist, from setPlaylist (a new one: replaces all of it) and updatePlaylist (a change: its fields, or all of it for
     * another list). Other commands carry no playlist: a subtitle change's would overwrite it with nothing.
     */
    private void updateData(CommandItem info) {
        boolean isNew = CommandItem.TYPE_SET_PLAYLIST.equals(info.getType());

        if (!isNew && !CommandItem.TYPE_UPDATE_PLAYLIST.equals(info.getType())) {
            return;
        }

        PlaylistParams playlistData = info.getPlaylistParams();

        if (playlistData == null) {
            return;
        }

        synchronized (mPlaylistLock) {
            String playlistId = playlistData.getPlaylistId();
            boolean isOtherList = playlistId != null && !playlistId.isEmpty() && !playlistId.equals(mPlaylistId);
            boolean replace = isNew || isOtherList;
            String[] queueIds = playlistData.getVideoIds();

            if (replace || playlistData.getCtt() != null) {
                mCtt = playlistData.getCtt();
            }
            if (replace || playlistData.getPlaylistIndex() != null) {
                mPlaylistIndex = playlistData.getPlaylistIndex();
            }
            if (replace || (playlistId != null && !playlistId.isEmpty())) {
                mPlaylistId = playlistId;
            }
            if (replace || queueIds != null) {
                mQueueIds = queueIds;
            }

            Log.d(TAG, "Phone's playlist: %s, %s videos", isNew ? "new" : "changed", queueIds != null ? queueIds.length : -1);
        }
    }

    /**
     * A new screen id with its secret, both kept: null when either didn't come, with why (see RetrofitHelper#setFailureReason)
     */
    private ScreenId createScreenId() {
        Call<ScreenId> screenIdWrapper = mBindManager.createScreenId();
        ScreenId screenId = RetrofitHelper.get(screenIdWrapper);

        if (screenId == null || screenId.getScreenId() == null || screenId.getScreenIdSecret() == null) {
            // An answer without the secret (the plain id the endpoint gives without the flag) is no use: the lounge refuses its id. It
            // says so, as a failed request would, so the pairing code's "fromNullable result is null" isn't left without a reason.
            String failure = RetrofitHelper.takeFailureReason();
            String reason = failure != null ? failure : RetrofitHelper.withHost("no screen id secret", screenIdWrapper.request().url().host());
            Log.e(TAG, "Can't create a screen id: %s", reason);
            RetrofitHelper.setFailureReason(reason);
            return null;
        }

        MediaServiceData.instance().setScreenId(screenId.getScreenId());
        MediaServiceData.instance().setScreenIdSecret(screenId.getScreenIdSecret());

        return screenId;
    }

    private TokenInfo getTokenInfo(String screenId) {
        TokenInfo tokenInfo = null;

        if (screenId != null) {
            Call<TokenInfoList> tokenInfoListWrapper = mInfoManager.getTokenInfo(screenId);
            TokenInfoList tokenInfoList = RetrofitHelper.get(tokenInfoListWrapper);

            if (tokenInfoList != null && tokenInfoList.getTokenInfos() != null) {
                tokenInfo = tokenInfoList.getTokenInfos().get(0);
            }
        }

        return tokenInfo;
    }

    private CommandList getSessionBind() {
        Call<CommandList> bindDataWrapper = mCommandManager.getSessionData(mScreenName, mDeviceId, mLoungeToken,
                mScreenIdSecret, BindParams.ENFORCE_SCREEN_ID_SECRET_VALUE, 0);

        return RetrofitHelper.get(bindDataWrapper);
    }

    private CommandList toCommandInfos(String result) {
        return mLineSkipAdapter.read(new ByteArrayInputStream(result.getBytes(Charset.forName("UTF-8"))));
    }

    @SafeVarargs
    private final void postCommand(Map<String, String>... commands) {
        if (!ServiceHelper.checkNonNull(mSessionId, mGSessionId, mLoungeToken, mScreenIdSecret)) {
            Log.e(TAG, "Can't send command. Error: no session");
            return;
        }

        Map<String, String> packaged = CommandParams.packageCommands(commands);

        if (packaged == null) {
            return;
        }

        Call<Void> wrapper = mCommandManager.postCommand(
                mScreenName, mDeviceId, mLoungeToken, mSessionId, mGSessionId, mScreenIdSecret, BindParams.ENFORCE_SCREEN_ID_SECRET_VALUE,
                packaged);
        RetrofitHelper.get(wrapper);
    }

    private boolean isTokenOutdated() {
        return System.currentTimeMillis() - mTokenInitTimeMs > TOKEN_ACTIVE_TIME_MS;
    }

    public interface OnCommand {
        void onCommand(CommandItem info);
    }

    private int toLoungeState(int state) {
        switch (state) {
            case RemoteControlService.STATE_PLAYING:
                return CommandParams.STATE_PLAYING;
            case RemoteControlService.STATE_PAUSED:
                return CommandParams.STATE_PAUSED;
            default:
                return CommandParams.STATE_IDLE;
        }
    }
}
