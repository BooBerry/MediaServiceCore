package com.liskovsoft.youtubeapi.videoinfo.V2;

import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.mediaserviceinterfaces.ServiceManager;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.app.AppService;
import com.liskovsoft.youtubeapi.app.PoTokenGate;
import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors;
import com.liskovsoft.googlecommon.common.helpers.ErrorAnswers;
import com.liskovsoft.googlecommon.common.helpers.HedgedResponse;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;
import com.liskovsoft.youtubeapi.service.internal.FormatInfoWrapper;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import com.liskovsoft.youtubeapi.innertube.initialresponse.InitialResponseService;
import com.liskovsoft.youtubeapi.innertube.ytcfg.YtCfgService;
import com.liskovsoft.youtubeapi.videoinfo.V2.ClientAttempts.Attempt;
import com.liskovsoft.youtubeapi.videoinfo.VideoInfoServiceBase;
import com.liskovsoft.youtubeapi.videoinfo.models.CaptionTrack;
import com.liskovsoft.youtubeapi.videoinfo.models.EndScreenElement;
import com.liskovsoft.youtubeapi.videoinfo.models.TranslationLanguage;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfoHls;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfoReel;
import com.liskovsoft.youtubeapi.videoinfo.models.formats.AdaptiveVideoFormat;

import java.net.ConnectException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import kotlin.Lazy;
import kotlin.LazyKt;
import retrofit2.Call;
import retrofit2.Response;

public class VideoInfoService extends VideoInfoServiceBase {
    private static final String TAG = VideoInfoService.class.getSimpleName();
    private static final AppClient IOS_CLIENT = AppClient.VISIONOS;
    /**
     * Asked for the subtitles of a video whose client's answer had none (see getCaptionTracks)
     */
    public static final AppClient SUBTITLES_CLIENT = AppClient.VISIONOS;
    private static final AppClient TV_CLIENT = AppClient.TV_DOWNGRADED;
    /**
     * Needs no poToken and no player script (see askReadyClientFirst)
     */
    private static final AppClient READY_CLIENT = AppClient.VISIONOS;
    private static final AppClient WEB_CLIENT = AppClient.WEB_EMBED;
    private static VideoInfoService sInstance;
    private final VideoInfoApi mVideoInfoApi;
    private final DirectVisitor mDirectVisitor = new DirectVisitor();
    private final WebStoryboardLookup mWebStoryboardLookup =
            new WebStoryboardLookup(videoId -> getVideoInfo(AppClient.WEB_DUMMY, videoId, null), SystemClock::elapsedRealtime);
    // TODO: TV clients are broken because of recently introduced '-tcl' player variant (different nParam and nSignature)
    // The default order. The one chosen in the settings is the one used (see getVideoInfoTypes)
    private final static AppClient[] VIDEO_INFO_TYPE_LIST = {
            AppClient.TV, // Supports auth. Fixes "please sign in" bug! (the best for Premium users)
            // With the VR app's own sign-in (see YouTubeSignInService#getVrAuthHeaders): every audio track, AV1, SABR only, no poToken,
            // and the videos a bot check or an age check stops signed out. Without it, it and ANDROID_VR aren't asked (see
            // withoutVrClients). Never a made-for-kids video ("This video is not available", signed in too).
            AppClient.ANDROID_XR,
            // DASH formats. No account and no poToken, so it isn't refused for TV's reasons. In the 425 submissions analyzed to
            // 2026-12-08, 95.6% of its formats played while it was second (114 tries), 81.2% of TV_SAMSUNG's while that was (144).
            // Signed out, its formats were taken in all 33 fetches TV got the bot check in; TV_SAMSUNG, asked in 5 of them, got it too.
            AppClient.VISIONOS,
            // Supports auth. Still contains DASH formats. Signed in, it's asked where VISIONOS gets the bot check: VISIONOS goes after
            // the others then (see BOT_CHECK_SKIP_MS)
            // ANDROID_XR's sign-in, on a Quest 3: direct URLs and AV1, the original audio only
            AppClient.ANDROID_VR,
            AppClient.TV_SAMSUNG,
            AppClient.TV_DOWNGRADED, // works with old UAs like old Cobalt and old Xbox (non-tcl players)
            AppClient.WEB, // Fix video clip blocked in current location
            AppClient.WEB_EMBED, // Restricted (18+) videos (not working)
            //AppClient.ANDROID_REEL, // doesn't require pot and cipher (hangs on all engines)
            AppClient.WEB_SAFARI,
            AppClient.IOS,
            AppClient.GEO, // Fix video clip blocked in current location
            AppClient.MWEB, // single audio language
            //AppClient.TV_LEGACY,
            //AppClient.TV_EMBED, // single audio language
            //AppClient.TV_SIMPLY, // hangs?
            //AppClient.ANDROID_SDK_LESS, // doesn't require pot (hangs on Cronet!)
    };
    /**
     * The order's first client answered LOGIN_REQUIRED or ERROR (see isRefusal) for this many videos running, each played by a client
     * after it: the session is refused (e.g. "Sign in to confirm you're not a bot" signed out), or the client doesn't work for the user,
     * and the fetches begin at the one that played (see noteAnswers). Counted per open, the same video's again too: one refusal moves
     * nothing.
     */
    @VisibleForTesting
    static final int LOGIN_REFUSALS_TO_SKIP = 2;
    /**
     * How long the fetches begin past the refusing client (see LOGIN_REFUSALS_TO_SKIP). Then it's asked again: refused once more, the
     * skip is back at once.
     */
    @VisibleForTesting
    static final long LOGIN_SKIP_MS = 10 * 60 * 1_000;
    /**
     * How long a client at the attestation wall is asked after the others (see onAttestationWall), across runs
     */
    @VisibleForTesting
    static final long WALL_SKIP_MS = 60 * 60 * 1_000;
    /**
     * After the attempt of a client not asked for the web poToken that couldn't be got for one before it (see WebPoTokenFailure)
     */
    private static final String WEB_POTOKEN_FAILED_BEFORE = "web poToken failed before";
    /**
     * The fetch waits this long at most for this run's check of the languages that subtitles translate to, when none were kept (see
     * applyFixesIfNeeded): they're only for the subtitle menu, and the check goes on for the next video. EV8S1ENN zqT0j13dZx4 waited
     * 4.3 s for it with subtitles off (the warm-up's check took 18.0 s).
     */
    private static final long TRANSLATION_LANGUAGES_WAIT_MS = 1_000;
    /**
     * A /player request this long or longer tells its connection (see timeRequest)
     */
    private static final long SLOW_REQUEST_MS = 1_000;
    /**
     * After the subtitles stage's detail when the check wasn't waited for to its end (see TRANSLATION_LANGUAGES_WAIT_MS)
     */
    private static final String NOT_WAITED_FOR = "not waited for";
    /**
     * How long a client at the bot check is asked after the others (see noteBotChecks). Then it's asked in its place again: at the bot
     * check still, it's back after the others at once.
     */
    @VisibleForTesting
    static final long BOT_CHECK_SKIP_MS = 10 * 60 * 1_000;
    @Nullable
    private AppClient mActualInfoType = null;
    @Nullable
    private AppClient mNextInfoType = null;
    /**
     * Of one video, the client its formats are asked of first (see pickClient), null for none. Picked on the main thread, read by the
     * fetch.
     */
    @Nullable
    private volatile PickedClient mPickedClient;
    /**
     * Of the video playing, the client its streams are fetched again from (see refreshWithClient), null for none. Set on the main thread,
     * read by the fetch.
     */
    @Nullable
    private volatile PickedClient mRefreshClient;
    private volatile long mRefreshClientUntilMs;
    /**
     * For the fetch asked for with it, which may wait for the fetches' lock first
     */
    private static final long REFRESH_CLIENT_MS = 30_000;
    /**
     * Of one video, the stream type its formats are wanted for (see pickStreamType), null for none. Picked on the main thread, read by
     * the fetch.
     */
    @Nullable
    private volatile PickedStreamType mPickedStreamType;
    private boolean mUseAuth;
    /**
     * Off (e.g. Child mode): the videos are fetched without the account, see ServiceManager#allowRestrictedVideos
     */
    private volatile boolean mIsRestrictedVideosAllowed = true;
    /**
     * The languages that subtitles translate to: the ones kept by a run before, till this run's check gets them (see
     * checkTranslationLanguages)
     */
    private volatile List<TranslationLanguage> mCachedTranslationLanguages;
    /**
     * This run's check of the languages got them
     */
    private volatile boolean mAreTranslationLanguagesChecked;
    /**
     * The check running, one at a time
     */
    @Nullable
    private FutureTask<Void> mTranslationLanguagesCheck;
    private final Object mTranslationLanguagesLock = new Object();
    private boolean mIsUnplayable;
    /**
     * Of the resets of the client (see resetInfoTypeToDefault): a state taken before one isn't put back (see setFetchState). A reset
     * runs on any thread (e.g. the settings', an account switch), the state is put back on a fetch's: both under mFetchStateLock.
     */
    private int mInfoTypeResets;
    private final Object mFetchStateLock = new Object();
    /**
     * Of the first client's refusals (see LOGIN_REFUSALS_TO_SKIP): the fetches of the next video run on other threads
     */
    private final Object mLoginSkipLock = new Object();
    private int mLoginRefusals;
    @Nullable
    private AppClient mLoginSkipClient;
    private long mLoginSkipUntilMs;
    /**
     * Of each client at the bot check (see noteBotChecks), till when it's asked after the others, elapsed realtime. The fetches of the
     * next video run on other threads: guarded by itself.
     */
    private final Map<AppClient, Long> mBotChecks = new HashMap<>();
    private final MediaRefusals mMediaRefusals = new MediaRefusals();
    /**
     * The clients whose answer for a live stream had SABR's formats only, no DASH (see noteLiveAnswer), and the video last known to be
     * live: by its card (see setLiveVideo), or by a client's answer. Guarded by the first.
     */
    private final Set<AppClient> mNoLiveDashClients = EnumSet.noneOf(AppClient.class);
    @Nullable
    private String mLiveVideoId;
    /**
     * Of each client at the attestation wall (see onAttestationWall), till when it's asked last, on the device's clock: read from the
     * data kept by the runs before once, null till then
     */
    @Nullable
    private Map<AppClient, Long> mWalls;
    private final Object mWallLock = new Object();
    /**
     * Of the last video info request on the thread, 0 when it got no response (see firstInfoWith). Per thread: the history's
     * auth info (see getAuthVideoInfo) is fetched while the next video's formats are.
     */
    private final ThreadLocal<Integer> mLastResponseCode = new ThreadLocal<>();
    /**
     * Of the last video info request on the thread that the server answered with an error: how (see ErrorAnswers#describe), null for
     * none
     */
    private final ThreadLocal<String> mLastErrorAnswer = new ThreadLocal<>();
    /**
     * Of the last video info request on the thread: it went with the account, the TV sign-in's or the VR one's (see getVrVideoInfo).
     * Its attempt says so (see toAttempt), whatever it got.
     */
    private final ThreadLocal<Boolean> mLastSignedIn = new ThreadLocal<>();

    private VideoInfoService() {
        mVideoInfoApi = RetrofitHelper.create(VideoInfoApi.class);
    }

    public static VideoInfoService instance() {
        if (sInstance == null) {
            sInstance = new VideoInfoService();
        }

        return sInstance;
    }

    public VideoInfo getVideoInfo(String videoId, String clickTrackingParams) {
        if (videoId == null || isFetchSuperseded()) {
            return null;
        }

        AppService.instance().resetClientPlaybackNonce(); // history fix: unique value per each video info

        if (!writeUnlessSuperseded(() -> mUseAuth = mIsRestrictedVideosAllowed)) {
            return null;
        }

        NoAnswerReason noAnswerReason = new NoAnswerReason();
        VideoInfo result = firstPlayable(videoId, clickTrackingParams, noAnswerReason);

        if (getRefreshClient(videoId) != null) {
            // Of that one fetch
            mRefreshClient = null;
        }

        // Nothing of it is kept, nor fixed with more requests (see isFetchSuperseded)
        if (isFetchSuperseded()) {
            return null;
        }

        if (result == null) {
            Log.e(TAG, "Can't get video info. videoId: %s", videoId);
            // Of the fetch's error (see RxHelper#NULL_RESULT)
            RetrofitHelper.setFailureReason(noAnswerReason.get());
            return null;
        }

        // Its streams' server looked up now, while the fetch deciphers and fixes (see FormatInfoWrapper#resolveHostAhead). Its URL got
        // on this thread: the URL holders aren't for two at once.
        if (!result.isUnplayable()) {
            FormatInfoWrapper.resolveHostAhead(getStreamUrl(result));
        }

        applyFixesIfNeeded(result, videoId, clickTrackingParams);

        // Meanwhile (e.g. in the HLS fix's request): as above
        if (isFetchSuperseded()) {
            return null;
        }

        transformFormats(result);

        applyLiveStartFix(result, videoId, clickTrackingParams);

        // The client in use and its answer: the ones of the fetch beside it, when one went on
        boolean isKept = writeUnlessSuperseded(() -> {
            persistRecentTypeIfNeeded(result);
            mIsUnplayable = result.isUnplayable();
        });

        return isKept ? result : null;
    }

    /**
     * The fetch running on this thread held the fetches' lock when another fetch stopped waiting for it and went on beside it (see
     * FormatInfoWrapper#takeLock): nobody waits for what it gets, its requests are cancelled, and what this service keeps of a fetch
     * (the client in use, whether its requests go with the account, a video's attempts, the playback nonce) is that other one's now.
     * It stops where it is: woken from what it was stuck in, it asked every client in turn, each request cancelled at once, beside
     * the fetch of the video the user opened. Never so for a call outside a fetch (e.g. the subtitles').<br/>
     * Asked to stop early, before more requests. What it writes of those isn't guarded by this: it may be superseded between the
     * answer and the write (see writeUnlessSuperseded).
     */
    private static boolean isFetchSuperseded() {
        return FormatInfoWrapper.isSuperseded();
    }

    /**
     * Writes what this service keeps of a fetch (see isFetchSuperseded), unless another fetch went on beside the one on this thread:
     * the check and the write as one step (see FormatInfoWrapper#writeUnlessSuperseded)
     *
     * @return false when it wasn't written: the fetch stops there
     */
    private static boolean writeUnlessSuperseded(Runnable write) {
        return FormatInfoWrapper.writeUnlessSuperseded(write);
    }

    public VideoInfo getAuthVideoInfo(String videoId, String clickTrackingParams) {
        if (videoId == null) {
            return null;
        }

        // Only the TV client supports auth features. Not through mUseAuth: a fetch running meanwhile reads it (e.g. Child mode's, which
        // goes without the account, see allowRestrictedVideos)
        String videoInfoQuery = VideoInfoApiHelper.getVideoInfoQuery(TV_CLIENT, videoId, clickTrackingParams);
        VideoInfo result = getVideoInfo(TV_CLIENT, videoInfoQuery, true);

        if (result != null) {
            result.setClient(TV_CLIENT);
        }

        return result;
    }

    /**
     * @param noAnswerReason of the fetch, told the clients' failures
     */
    private VideoInfo firstPlayable(String videoId, String clickTrackingParams, NoAnswerReason noAnswerReason) {
        // Of each client asked, its answer (null for none, e.g. its request failed)
        Map<AppClient, VideoInfo> answers = new HashMap<>();
        // Of both rounds: the web poToken that couldn't be got isn't made again for the clients after it
        WebPoTokenFailure webPoTokenFailure = new WebPoTokenFailure();
        int pickedStreamType = getPickedStreamType(videoId);
        boolean isLiveDashPreferred = MediaServiceData.instance().isLiveDashPreferred();
        // A live stream with nothing to play it from is skipped for the next client's, which may have it. So is an answer whose formats
        // aren't of the stream type wanted for the video (see isStreamTypeWanted).
        VideoInfo result = firstInfoWith(videoId, clickTrackingParams,
                info -> isPlayable(info) && isStreamTypeWanted(info, pickedStreamType, isLiveDashPreferred), answers, webPoTokenFailure,
                noAnswerReason);

        // No client has formats of that type: the first answer given already that plays it the other way. The clients that gave none
        // aren't asked again: one that timed out would take as long again before an answer at hand is played.
        if (result == null) {
            result = firstAnswerWith(videoId, VideoInfoService::isPlayable, answers);
        }

        // A members' video the account can't watch, or one the TV clients said is gone or refused for the viewer's age: no other client
        // plays it (see isMembersOnlyAnswer, isGoneOnTvClients, isAgeGatedOnTvClients)
        if (result != null || hasMembersOnlyAnswer(answers) || isGoneOnTvClients(getVideoInfoTypes(), answers)
                || isAgeGatedOnTvClients(getVideoInfoTypes(), answers)) {
            return result;
        }

        // No client has it: its answer still is one, the player tries again later (see VideoLoaderController#processFormatInfo). Of the
        // answers given already: a client is asked again only when it gave none. A video no client plays (e.g. members-only) was asked
        // of every client a second time, which took as long again.
        return firstInfoWith(videoId, clickTrackingParams,
                info -> info.getRegularFormats() != null || (!info.isUnplayable() && info.hasNoLiveMedia()), answers, webPoTokenFailure,
                noAnswerReason);
    }

    /**
     * Of a fetch (see firstPlayable): the web poToken whose making failed on its connection, or whose request BotGuard's server answered
     * with an error (e.g. HTTP 429: it backs off then, see PoTokenBackoff), null for none. WEB's poToken couldn't reach
     * BotGuard's script at www.google.com from a CN network that reached youtube.com, and that ended the fetch at WEB, after four clients
     * had answered the video was blocked in the user's country: the app showed a stack trace for 6 opens of it instead of that reason,
     * and IOS and ANDROID_VR were never asked (N888ND4C #25-#36). The clients after it that need one make it with the same BotGuard, and
     * would wait as long for the same failure (WEB's took 0.76-2.07 s): they aren't asked.
     */
    private static final class WebPoTokenFailure {
        @Nullable
        private RuntimeException error;
        /**
         * The clients told it in this fetch's attempts already: the second round doesn't add another attempt for them
         */
        private final Set<AppClient> clients = new HashSet<>();
    }

    /**
     * Of a fetch: why a client asked gave nothing, with the host, e.g. "refused (www.youtube.com)", the first of them. A fetch that no
     * client gives anything for says it. With the network refusing every request, each client's attempt took its own reason and the
     * fetch failed with none: the player stayed black, saying nothing.
     */
    @VisibleForTesting
    static final class NoAnswerReason {
        @Nullable
        private String reason;

        /**
         * @param reason null for a client that failed otherwise (e.g. an empty answer), which says nothing
         */
        void note(@Nullable String reason) {
            if (this.reason == null) {
                this.reason = reason;
            }
        }

        @Nullable
        String get() {
            return reason;
        }
    }

    /**
     * The answer of a client that sent the account (see AppClient#isAuthSupported), or would have, says only the channel's members
     * watch the video: the account isn't one, or there's none. The other clients don't send it, so none plays it. Asking all of them
     * took ten requests, twenty with the second pass.
     */
    private static boolean isMembersOnlyAnswer(@Nullable VideoInfo info) {
        return info != null && info.isUnplayable() && info.isMembersOnly() && info.isAuth();
    }

    /**
     * The TV clients of the order (TV, TV_SAMSUNG, VISIONOS, TV_DOWNGRADED) were all asked, and each said the video is gone (status
     * ERROR, e.g. removed, or an ID of no video): no other client plays it. In the 1,432 starts of the submissions analyzed to
     * 2026-11-23, no client played a video after one of them had said so. Not WEB_EMBED's ERROR: it says that of a video that can't be
     * embedded, which WEB_SAFARI and IOS played (97MSK8B6, H8ZP1GPV). Asking the others too took 7-9 s, WEB's poToken 4.9-5.7 s of it
     * (4Z0TV6X2 #1, #2). None of them in the order: the others are asked as before.<br/>
     * One that doesn't send the account (VISIONOS, see AppClient#isAuthSupported) asking for a sign-in, not for the viewer's age,
     * doesn't say otherwise: a private video is refused so to a client with no account. YYPVQBK7 #1: TV, TV_SAMSUNG and TV_DOWNGRADED
     * said "This video is private", VISIONOS "Please sign in", and the fetch asked all 11 clients for 4.7 s, 3.4 s of it WEB's poToken.
     * At least one of them said it's gone.
     *
     * @param answers of the clients asked, null for one whose request got none
     */
    @VisibleForTesting
    static boolean isGoneOnTvClients(AppClient[] types, Map<AppClient, VideoInfo> answers) {
        int gone = 0;

        for (AppClient type : types) {
            if (!isTvClient(type)) {
                continue;
            }

            VideoInfo answer = answers.get(type);

            if (answer == null) {
                return false;
            }

            if (answer.isVisibilityRestricted()) {
                gone++;
            } else if (type.isAuthSupported() || !answer.isLoginRequired() || answer.isAgeGated()) {
                return false;
            }
        }

        return gone > 0;
    }

    /**
     * The TV clients of the order (see isGoneOnTvClients) were all asked, and each refused the video for the viewer's age (see
     * VideoInfo#isAgeGated): the account isn't old enough to watch it, or isn't verified, and the clients after them refuse it the same
     * way, those that send it (WEB) and those that don't (they ask for a sign-in). 38SJBX4C #2: TV, TV_SAMSUNG and TV_DOWNGRADED said
     * "Sign in to your primary account to confirm your age", and the fetch asked all 11 clients, each refusing it for the age, in 4.0 s,
     * WEB's poToken 2.8 s of it. None of them in the order: the others are asked as before.
     *
     * @param answers of the clients asked, null for one whose request got none
     */
    @VisibleForTesting
    static boolean isAgeGatedOnTvClients(AppClient[] types, Map<AppClient, VideoInfo> answers) {
        boolean isAsked = false;

        for (AppClient type : types) {
            if (!isTvClient(type)) {
                continue;
            }

            VideoInfo answer = answers.get(type);

            if (answer == null || !answer.isAgeGated()) {
                return false;
            }

            isAsked = true;
        }

        return isAsked;
    }

    private static boolean isTvClient(AppClient client) {
        return client == AppClient.TV || client == AppClient.TV_SAMSUNG || client == AppClient.VISIONOS
                || client == AppClient.TV_DOWNGRADED;
    }

    /**
     * Its request takes the web poToken (see VideoInfoApiHelper, PoTokenGate#getPoToken): INITIAL's doesn't (see getVideoInfo)
     */
    private static boolean isWebPoTokenClient(AppClient client) {
        return client.isWebPotRequired() && client != AppClient.INITIAL;
    }

    private static boolean hasMembersOnlyAnswer(Map<AppClient, VideoInfo> answers) {
        for (VideoInfo answer : answers.values()) {
            if (isMembersOnlyAnswer(answer)) {
                return true;
            }
        }

        return false;
    }

    /**
     * It plays: not unplayable, and a live stream with something to play it from
     */
    @VisibleForTesting
    static boolean isPlayable(VideoInfo info) {
        return !info.isUnplayable() && !info.hasNoLiveMedia();
    }

    /**
     * Its formats are of the stream type wanted for the video: the one picked for it in the player (see pickStreamType), else DASH for a
     * live stream with "Prefer DASH for live streams" on (see MediaServiceData#isLiveDashPreferred), else any. A live stream's SABR
     * can't be rewound when its DVR is off: its server plays it at one position only (electriceel #244), while its formats' URLs give
     * any segment of its DVR window. Off by default: the clients that have them (e.g. VISIONOS) fail more often than TV.
     *
     * @param pickedStreamType see ServiceManager#STREAM_TYPE_SABR, 0 for none
     */
    @VisibleForTesting
    static boolean isStreamTypeWanted(VideoInfo info, int pickedStreamType, boolean isLiveDashPreferred) {
        if (pickedStreamType == ServiceManager.STREAM_TYPE_SABR) {
            return info.hasSabrFormats();
        }

        if (pickedStreamType == ServiceManager.STREAM_TYPE_DASH || (isLiveDashPreferred && info.isLive())) {
            return info.hasDashFormats();
        }

        return true;
    }

    /**
     * Of the answers given already (see firstInfoWith), the first one of the ask order the tester takes, played as one asked then would
     * be: no client is asked. Null for none.
     */
    @Nullable
    private VideoInfo firstAnswerWith(String videoId, InfoTester infoTester, Map<AppClient, VideoInfo> answers) {
        if (isFetchSuperseded()) {
            return null;
        }

        AppClient[] types = getVideoInfoTypes();

        for (AppClient type : getAskOrder(videoId, types, getFirstClient(videoId, types))) {
            VideoInfo answer = answers.get(type);

            if (answer == null || !infoTester.test(answer)) {
                continue;
            }

            ClientAttempts.record(videoId, toAttempt(videoId, type, answer, true));
            // The clients asked after it had nonces of their own
            usePlaybackNonceOf(answer);
            // As of an answer played when it was asked (see firstInfoWith)
            boolean isNoted = writeUnlessSuperseded(() -> {
                noteAnswers(videoId, type, types[0], isRefusal(answers.get(types[0])));

                if (!answer.isUnplayable()) {
                    noteBotChecks(videoId, answers, type);
                }
            });

            return isNoted ? answer : null;
        }

        return null;
    }

    private interface InfoTester {
        boolean test(VideoInfo info);
    }

    /**
     * The nonce its request went with is kept with a client's answer: each client asked has its own (see firstInfoWith), and the
     * playback's is the one of the answer played (see usePlaybackNonceOf).
     *
     * @param answer null for none
     */
    @VisibleForTesting
    static void keepPlaybackNonce(@Nullable VideoInfo answer) {
        if (answer != null) {
            answer.setPlaybackNonce(AppService.instance().peekClientPlaybackNonce());
        }
    }

    /**
     * An answer got before the last request is the one played (see firstPlayable's second round): the playback's nonce is its
     * request's again. The history goes with the nonce of the player request (see TrackingService#updateWatchTime): with another
     * client's, the video's wouldn't.
     */
    @VisibleForTesting
    static void usePlaybackNonceOf(VideoInfo answer) {
        AppService.instance().setClientPlaybackNonce(answer.getPlaybackNonce());
    }

    /**
     * @param answers of the clients asked before (see firstPlayable): one given is tested, not asked for again. Those asked now are
     *                added.
     * @param webPoTokenFailure of the fetch's rounds (see WebPoTokenFailure)
     * @param noAnswerReason of the fetch's rounds (see NoAnswerReason)
     */
    private VideoInfo firstInfoWith(String videoId, String clickTrackingParams, InfoTester infoTester, Map<AppClient, VideoInfo> answers,
                                    WebPoTokenFailure webPoTokenFailure, NoAnswerReason noAnswerReason) {
        final AppClient[] types = getVideoInfoTypes();
        //final AppClient beginType = getDefaultClient();
        final AppClient beginType = getFirstClient(videoId, types);
        final List<AppClient> askOrder = getAskOrder(videoId, types, beginType);
        final AppClient notReady = askReadyClientFirst(videoId, askOrder);

        for (final AppClient type : askOrder) {
            // No client is asked for a fetch nobody waits for, beside the one that went on (see isFetchSuperseded)
            if (isFetchSuperseded()) {
                return null;
            }

            // Not without the account (see withoutVrClients): no attempt
            if (isVrSkipped(type)) {
                continue;
            }

            VideoInfo answer = answers.get(type);

            if (answer != null) {
                if (infoTester.test(answer)) {
                    // Which one is played, as when it was asked again
                    ClientAttempts.record(videoId, toAttempt(videoId, type, answer, true));
                    // The clients asked after it had nonces of their own
                    usePlaybackNonceOf(answer);
                    return answer;
                }

                continue;
            }

            if (webPoTokenFailure.error != null && isWebPoTokenClient(type)) {
                // Its attempt is the same failure, without the wait (see WebPoTokenFailure)
                if (webPoTokenFailure.clients.add(type)) {
                    Attempt attempt = Attempt.exception(type.name(), webPoTokenFailure.error);
                    ClientAttempts.record(videoId, attempt);
                    FetchStages.mark(type.name() + " attempt", attempt.describe() + ", " + WEB_POTOKEN_FAILED_BEFORE);
                }

                continue;
            }

            mLastResponseCode.set(0);
            mLastErrorAnswer.remove();
            mLastSignedIn.remove();
            // Of a request before (e.g. another client's): this attempt's is its own
            RetrofitHelper.takeFailureReason();
            PoTokenGate.takePoTokenRequestFailure();
            FetchStages.Span span = FetchStages.begin(type.name() + " attempt");
            VideoInfo result;

            // Its own playback nonce, as each client has for a playback: the one before's was sent with this one's request too, two
            // clients naming one playback
            AppService.instance().resetClientPlaybackNonce();

            try {
                result = ClientAttempts.recordException(videoId, type.name(),
                        () -> getVideoInfoWithRentFix(type, videoId, clickTrackingParams));
            } catch (RuntimeException e) {
                // One that couldn't connect says so, e.g. "exception: refused", as its attempt does (see Attempt#describe): its class
                // alone (IllegalStateException) said nothing of why
                String connectionError = ConnectionErrors.describe(e);
                // Its poToken's request, refused by BotGuard's server, e.g. "HTTP 429 (www.youtube.com)"
                String httpError = connectionError == null ? PoTokenGate.describeHttpError(e) : null;
                String requestError = connectionError != null ? connectionError : httpError;
                span.end(requestError != null ? ClientAttempts.RESULT_EXCEPTION + ": " + requestError : e.getClass().getSimpleName());
                noAnswerReason.note(httpError != null ? httpError : ConnectionErrors.describeWithHost(e));

                // Only the client's own poToken couldn't be got (it didn't connect, or BotGuard's server answered with an error), its
                // request never went: the client's failure, not the network's. The order goes on, its attempt recorded as an exception
                // as before, and a fetch that no client gives formats for ends with the others' answers, e.g. why the video is blocked
                // (see WebPoTokenFailure).
                if (requestError != null && PoTokenGate.takePoTokenRequestFailure() == e && isWebPoTokenClient(type)) {
                    Log.e(TAG, "%s's poToken couldn't be got (%s): the next client is asked", type, requestError);
                    webPoTokenFailure.error = e;
                    webPoTokenFailure.clients.add(type);
                    continue;
                }

                // Only its VR sign-in's authorization couldn't be made (see getVrVideoInfo), e.g. "AuthError: invalid_grant": the client's
                // failure, as its attempt says, and the next one is asked. Thrown on, it ended the fetch, TV failing before it.
                if (e instanceof VrSignInException) {
                    Log.e(TAG, "%s's VR sign-in failed (%s): asking the next client", type, e.getMessage());
                    continue;
                }

                if (!isOwnConnectionFailure(e, answers)) {
                    throw e;
                }

                // It's asked again by the second pass, as one that got no answer
                Log.e(TAG, "%s couldn't connect (%s): asking the next client", type, connectionError);
                continue;
            }

            // While its request ran (see isFetchSuperseded): its answer isn't an attempt of the video's, nor a client's to note
            if (isFetchSuperseded()) {
                return null;
            }

            keepPlaybackNonce(result);
            answers.put(type, result);
            noteLiveAnswer(videoId, type, result);
            boolean accepted = result != null && infoTester.test(result);
            Attempt attempt = toAttempt(videoId, type, result, accepted);

            if (accepted && notReady != null && type == READY_CLIENT) {
                // Why the formats aren't the order's first client's, for the diagnostics and for a failure of theirs, the video's own
                ClientAttempts.record(videoId, Attempt.playerNotReady(notReady.name()));
            }

            ClientAttempts.record(videoId, attempt);
            span.end(attempt.describe());

            if (result == null) {
                noAnswerReason.note(RetrofitHelper.takeFailureReason());
            }

            if (accepted) {
                VideoInfo played = result;
                // The clients that refuse the session are noted by the fetch somebody waits for (see writeUnlessSuperseded)
                boolean isNoted = writeUnlessSuperseded(() -> {
                    noteAnswers(videoId, type, types[0], isRefusal(answers.get(types[0])));

                    if (!played.isUnplayable()) {
                        noteBotChecks(videoId, answers, type);
                    }
                });

                return isNoted ? result : null;
            }

            if (isMembersOnlyAnswer(result) || isGoneOnTvClients(types, answers) || isAgeGatedOnTvClients(types, answers)) {
                return null;
            }
        }

        return null;
    }

    /**
     * A client's attempt failed on its connection after another client answered this fetch: YouTube is reached, the failure is the
     * client's own (e.g. its poToken's request to another host), and the next client is asked. N888ND4C #25-#36: TV, TV_SAMSUNG,
     * VISIONOS and TV_DOWNGRADED said the video is blocked in the country, WEB's poToken failed TLS to www.google.com, and the clients
     * after it (GEO among them) were never asked: the app waited for a network that was there, and reloaded every 2-30 s. With no answer
     * yet, the network may be down: the fetch fails with it, as before, not asking every client in turn.
     *
     * @param answers of the clients asked, null for one whose request got none
     */
    @VisibleForTesting
    static boolean isOwnConnectionFailure(RuntimeException error, Map<AppClient, VideoInfo> answers) {
        if (!ConnectionErrors.isConnectionError(error)) {
            return false;
        }

        for (VideoInfo answer : answers.values()) {
            if (answer != null) {
                return true;
            }
        }

        return false;
    }

    /**
     * The order's clients from the one asked first round to the one before it, those at the attestation wall (see onAttestationWall)
     * or the bot check (see noteBotChecks) after them, and those whose servers refused the video's media (see onMediaRefused) last. Not
     * the one picked for the video: it's asked first as it was picked. Of a live stream wanted as DASH, the ones that never had it (see
     * isWithoutLiveDash) after the others.
     */
    @VisibleForTesting
    List<AppClient> getAskOrder(@Nullable String videoId, AppClient[] types, AppClient beginType) {
        List<AppClient> result = new ArrayList<>();
        List<AppClient> withoutDash = new ArrayList<>();
        List<AppClient> walled = new ArrayList<>();
        List<AppClient> refused = new ArrayList<>();
        AppClient refresh = getRefreshClient(videoId);
        AppClient picked = refresh != null ? refresh : getPickedClient(videoId);
        AppClient type = beginType;

        // Bounded: a first one not of the order (e.g. the order changed since) is never come round to again, the order's all follow it
        for (int i = 0; i <= types.length; i++) {
            List<AppClient> clients = type == picked ? result
                    : mMediaRefusals.contains(videoId, type) ? refused
                    : isAtAttestationWall(type) || isAtBotCheck(type) ? walled
                    : isWithoutLiveDash(videoId, type) ? withoutDash : result;
            clients.add(type);
            type = Helpers.getNextValue(types, type);

            if (type == beginType) {
                break;
            }
        }

        result.addAll(withoutDash);
        result.addAll(walled);
        result.addAll(refused);

        return result;
    }

    /**
     * The video about to be opened is a live stream, as its card says, null for one that isn't: whose formats are asked of the clients
     * that have DASH for one first, when that's wanted (see isWithoutLiveDash)
     */
    public void setLiveVideo(@Nullable String videoId) {
        synchronized (mNoLiveDashClients) {
            mLiveVideoId = videoId;
        }
    }

    /**
     * Whether the client that answered has DASH for a live stream: remembered for this run (see isWithoutLiveDash)
     *
     * @param answer null for none
     */
    @VisibleForTesting
    void noteLiveAnswer(String videoId, AppClient client, @Nullable VideoInfo answer) {
        if (answer == null || !isPlayable(answer)) {
            return;
        }

        synchronized (mNoLiveDashClients) {
            if (!answer.isLive()) {
                // It ended since: any client's formats will do
                if (videoId.equals(mLiveVideoId)) {
                    mLiveVideoId = null;
                }

                return;
            }

            mLiveVideoId = videoId;

            if (answer.hasDashFormats()) {
                mNoLiveDashClients.remove(client);
            } else if (answer.hasSabrFormats()) {
                mNoLiveDashClients.add(client);
            }
        }
    }

    /**
     * The video is a live stream wanted as DASH (see isStreamTypeWanted), and the client gave a live stream none before: its answer
     * would be passed over. CSVJSWNZ: with "Prefer DASH for live streams" on, TV was asked first for each of 12 live starts, its SABR
     * passed over 0.2-0.6 s later and VISIONOS asked, for one stream five times in an hour. Not of a video that isn't known to be live,
     * nor when another type was picked for it.
     */
    private boolean isWithoutLiveDash(@Nullable String videoId, AppClient client) {
        int pickedStreamType = getPickedStreamType(videoId);

        if (videoId == null || pickedStreamType == ServiceManager.STREAM_TYPE_SABR
                || (pickedStreamType == 0 && !isLiveDashPreferred())) {
            return false;
        }

        synchronized (mNoLiveDashClients) {
            return videoId.equals(mLiveVideoId) && mNoLiveDashClients.contains(client);
        }
    }

    /**
     * See MediaServiceData#isLiveDashPreferred. Not the settings': a test's.
     */
    @VisibleForTesting
    boolean isLiveDashPreferred() {
        return GlobalPreferences.isInitialized() && MediaServiceData.instance().isLiveDashPreferred();
    }

    /**
     * While the player of the client asked first is being preprocessed, with none to stand in for it (the first run after an install, see
     * AppServiceCoreCached#isPlayerToPreprocess), the client that needs none is asked before it: the first video plays meanwhile. When it
     * refuses the video, the others follow as usual. KERE6R1E: a first video, 15 s after the first launch, waited 14.6 s for the TV player
     * (654 KB of script); S1TJNCED 9.8 s.<br/>
     * Not for a video whose client or stream type was picked, nor a run a fix moved to a client.
     *
     * @param askOrder changed
     * @return the client that would have been asked first, null for no change
     */
    @Nullable
    private AppClient askReadyClientFirst(@Nullable String videoId, List<AppClient> askOrder) {
        AppClient first = askOrder.get(0);

        if (!first.isPlayerJsRequired() || mNextInfoType != null || getPickedClient(videoId) != null || getPickedStreamType(videoId) != 0
                || getRefreshClient(videoId) != null || !askOrder.contains(READY_CLIENT) || isAtAttestationWall(READY_CLIENT)
                || isAtBotCheck(READY_CLIENT) || mMediaRefusals.contains(videoId, READY_CLIENT)
                || !AppService.instance().isPlayerToPreprocess(first)) {
            return null;
        }

        Log.d(TAG, "%s's player isn't preprocessed yet: %s is asked first", first, READY_CLIENT);
        FetchStages.mark(READY_CLIENT.name() + " first", first.name() + "'s player isn't preprocessed yet");
        askOrder.remove(READY_CLIENT);
        askOrder.add(0, READY_CLIENT);

        return first;
    }

    /**
     * The client's SABR stream held back the media pending its poToken's attestation, past its grace period (the app switched the client,
     * see ErrorFixerController#applyAttestationWallSwitch in the app): it's asked after the order's others for WALL_SKIP_MS, in this run
     * and the ones after it. The DuneHD (WebView 83: 0VE934JH #1, EZTWPPQ3 #1, 5VDGKNSN #1) never got WEB's attestation, and each open
     * began at the user's WEB_EMBED and WEB again: a 13.6 s start of WEB_EMBED's poToken (3.3-3.6 s, for "Видео недоступно"), two server
     * backoffs of WEB's (4.8 s each), its wall a minute in, then TV.
     */
    public void onAttestationWall(AppClient client) {
        synchronized (mWallLock) {
            Map<AppClient, Long> walls = getWalls();
            walls.put(client, System.currentTimeMillis() + WALL_SKIP_MS);

            if (GlobalPreferences.isInitialized()) {
                getData().setAttestationWalls(writeWalls(walls));
            }
        }
    }

    /**
     * The client's server refused the video's media (HTTP 401 or 403, the attestation wall, its SABR session): asked last for it for a
     * while (see MediaRefusals)
     *
     * @param isPlainFile it was the client's plain file: asked last for every video played from one
     */
    public void onMediaRefused(String videoId, AppClient client, boolean isPlainFile) {
        mMediaRefusals.add(videoId, client, isPlainFile);
    }

    /**
     * See MediaRefusals#setPlainFilePlayed
     */
    public void setPlainFilePlayed(boolean isPlayed) {
        mMediaRefusals.setPlainFilePlayed(isPlayed);
    }

    /**
     * A video played on a client after others had asked for a sign-in, not for the viewer's age (see isBotCheck): those refuse the
     * session, not the video ("Sign in to confirm you're not a bot"), and are asked after the order's others for BOT_CHECK_SKIP_MS (see
     * getAskOrder). The one that played isn't at the bot check any more. N888ND4C #9-#15: TV_SAMSUNG's streams answered 403, the app
     * moved each video to VISIONOS, the next client, which asked for a sign-in every time, 140-270 ms, and TV_DOWNGRADED played.
     *
     * @param answers of the clients asked for the video, null for one whose request got none
     */
    @VisibleForTesting
    void noteBotChecks(Map<AppClient, VideoInfo> answers, AppClient played) {
        noteBotChecks(null, answers, played);
    }

    /**
     * As #noteBotChecks(Map, AppClient), each check kept for the diagnostics with its video and answer (see BotChecks)
     */
    private void noteBotChecks(@Nullable String videoId, Map<AppClient, VideoInfo> answers, AppClient played) {
        long untilMs = SystemClock.elapsedRealtime() + BOT_CHECK_SKIP_MS;

        synchronized (mBotChecks) {
            mBotChecks.remove(played);

            for (Map.Entry<AppClient, VideoInfo> answer : answers.entrySet()) {
                VideoInfo info = answer.getValue();

                if (answer.getKey() != played && isBotCheck(info)) {
                    Log.d(TAG, "%s is at the bot check: asked after the others for %s min", answer.getKey(), BOT_CHECK_SKIP_MS / 60_000);
                    mBotChecks.put(answer.getKey(), untilMs);
                    BotChecks.record(answer.getKey().name(), played.name(), videoId, info.getPlayabilityStatusName(),
                            info.getPlayabilityStatus());
                }
            }
        }
    }

    /**
     * A sign-in asked for, not for the viewer's age (see VideoInfo#isAgeGated): a bot check when another client plays the video, a
     * private video when none does
     */
    private static boolean isBotCheck(@Nullable VideoInfo answer) {
        return answer != null && answer.isLoginRequired() && !answer.isAgeGated();
    }

    /**
     * Asked for a sign-in of a video another client played, lately (see noteBotChecks)
     */
    public boolean isAtBotCheck(AppClient client) {
        synchronized (mBotChecks) {
            Long untilMs = mBotChecks.get(client);

            return untilMs != null && SystemClock.elapsedRealtime() < untilMs;
        }
    }

    /**
     * The clients at the bot check now, in the order's order of AppClient, and how long ago the last of them was noted there, e.g. "TV,
     * TV_SAMSUNG at the bot check 3 min ago": a start fetched with the run's client says why it isn't the order's first (PQ34S8DM:
     * VISIONOS and WEB read "the run's client" for 3 h with TV, TV_SAMSUNG and TV_DOWNGRADED at the bot check, signed out). Null for none.
     */
    @Nullable
    public String describeBotChecks() {
        long nowMs = SystemClock.elapsedRealtime();
        List<String> clients = new ArrayList<>();
        long lastNotedMs = -1;

        synchronized (mBotChecks) {
            for (AppClient client : AppClient.values()) {
                Long untilMs = mBotChecks.get(client);

                if (untilMs != null && nowMs < untilMs) {
                    clients.add(client.name());
                    lastNotedMs = Math.max(lastNotedMs, untilMs - BOT_CHECK_SKIP_MS);
                }
            }
        }

        if (clients.isEmpty()) {
            return null;
        }

        long agoS = Math.max(0, nowMs - lastNotedMs) / 1_000;

        return TextUtils.join(", ", clients) + " at the bot check " + (agoS < 60 ? agoS + " s" : agoS / 60 + " min") + " ago";
    }

    @VisibleForTesting
    void clearBotChecks() {
        synchronized (mBotChecks) {
            mBotChecks.clear();
        }
    }

    @VisibleForTesting
    boolean isAtAttestationWall(AppClient client) {
        synchronized (mWallLock) {
            Long untilMs = getWalls().get(client);

            return untilMs != null && System.currentTimeMillis() < untilMs;
        }
    }

    @VisibleForTesting
    void clearAttestationWalls() {
        synchronized (mWallLock) {
            getWalls().clear();

            if (GlobalPreferences.isInitialized()) {
                getData().setAttestationWalls(null);
            }
        }
    }

    private Map<AppClient, Long> getWalls() {
        if (mWalls == null) {
            mWalls = readWalls(GlobalPreferences.isInitialized() ? getData().getAttestationWalls() : null);
        }

        return mWalls;
    }

    /**
     * "WEB:1796264039279,…" (see MediaServiceData#getAttestationWalls): the ones whose time has passed, or of no client, left out
     */
    @VisibleForTesting
    static Map<AppClient, Long> readWalls(@Nullable String value) {
        Map<AppClient, Long> result = new HashMap<>();

        if (value == null || value.isEmpty()) {
            return result;
        }

        long now = System.currentTimeMillis();

        for (String item : value.split(",")) {
            int colon = item.indexOf(':');

            if (colon <= 0) {
                continue;
            }

            long untilMs = Helpers.parseLong(item.substring(colon + 1));

            for (AppClient client : AppClient.values()) {
                if (client.name().equals(item.substring(0, colon)) && untilMs > now) {
                    result.put(client, untilMs);
                }
            }
        }

        return result;
    }

    @VisibleForTesting
    static String writeWalls(Map<AppClient, Long> walls) {
        StringBuilder result = new StringBuilder();
        long now = System.currentTimeMillis();

        for (Map.Entry<AppClient, Long> wall : walls.entrySet()) {
            if (wall.getValue() <= now) {
                continue;
            }

            if (result.length() > 0) {
                result.append(',');
            }

            result.append(wall.getKey().name()).append(':').append(wall.getValue());
        }

        return result.toString();
    }

    private Attempt toAttempt(String videoId, AppClient client, @Nullable VideoInfo result, boolean accepted) {
        // An answer given before (see firstPlayable's second round) says how it was asked
        boolean isSignedIn = result != null ? result.isSignedIn() : Boolean.TRUE.equals(mLastSignedIn.get());

        return toAttemptOf(videoId, client, result, accepted).withSignedIn(isSignedIn);
    }

    private Attempt toAttemptOf(String videoId, AppClient client, @Nullable VideoInfo result, boolean accepted) {
        if (accepted) {
            return Attempt.ok(client.name());
        }

        if (result == null) {
            Integer code = mLastResponseCode.get();
            // No response: it couldn't connect, which RetrofitHelper doesn't throw. Not the server answering with nothing. Left there for
            // the fetch's own reason (see NoAnswerReason).
            ConnectException connectException = code == null || code == 0 ? RetrofitHelper.peekConnectException() : null;

            if (connectException != null) {
                return Attempt.exception(client.name(), connectException);
            }

            return code != null && code != 0 && code != 200 ? Attempt.http(client.name(), code, mLastErrorAnswer.get())
                    : Attempt.nullResponse(client.name());
        }

        if (result.isUnplayable()) {
            return Attempt.unplayable(client.name(), result.getPlayabilityStatusName(), result.getPlayabilityStatus(), result.isMembersOnly(),
                    result.getUnplayableCause(), result.isAgeGated(), result.isRegionBlocked());
        }

        if (result.hasNoLiveMedia()) {
            return Attempt.noLiveManifest(client.name());
        }

        // It plays, passed over for the stream type wanted (see isStreamTypeWanted): the type its formats lack. Not when none is wanted:
        // the third round passes over an answer with no regular formats, whatever its type (see firstPlayable).
        if (result.hasSabrFormats() != result.hasDashFormats()
                && !isStreamTypeWanted(result, getPickedStreamType(videoId), MediaServiceData.instance().isLiveDashPreferred())) {
            return result.hasSabrFormats() ? Attempt.noDashFormats(client.name()) : Attempt.noSabrFormats(client.name());
        }

        return Attempt.noRegularFormats(client.name());
    }

    public boolean switchNextFormat(boolean force) {
        // Try to reset pot cache for the last video
        if (!force && !mIsUnplayable && mActualInfoType != null && PoTokenGate.resetCache(mActualInfoType)) {
            // The client that refused the video is asked again, with another poToken
            mMediaRefusals.remove(mActualInfoType);
            return false;
        }

        // And last, try to switch the client. Past the one picked for the video too: it failed, the ones after it are tried. So is the
        // stream type picked: its client failed, and the others may have the other type only.
        mPickedClient = null;
        mRefreshClient = null;
        mPickedStreamType = null;
        nextVideoInfoType();
        return mNextInfoType == getVideoInfoTypes()[0];
    }

    /**
     * The client tried first by the next video info request (see firstInfoWith)
     */
    public AppClient getNextClient() {
        return getFirstClient(null, getVideoInfoTypes());
    }

    /**
     * The client tried first by the video's info request: the one picked for it (see pickClient), else the next one
     */
    public AppClient getNextClient(@Nullable String videoId) {
        return getFirstClient(videoId, getVideoInfoTypes());
    }

    /**
     * The video's formats are asked of the client first, then of the order's others after it, as usual (see firstInfoWith). For that
     * video only, till another one is picked, it's cleared (see clearPickedClient), or the client is switched past it (see
     * switchNextFormat). One that isn't of the order is left out (see getFirstClient).
     */
    public void pickClient(String videoId, AppClient client) {
        mPickedClient = videoId != null && client != null ? new PickedClient(videoId, client) : null;
    }

    /**
     * The video's streams are fetched again to be played on with, by the next fetch of the video: asked first of the client they're
     * from, whatever the order and the run say by now. Another client's can't be swapped in. PYPESHJF #1: VISIONOS, first in the user's
     * order, was at the bot check as an eight-hour video began on TV, and answered again by its refresh 6 h later: both refreshes came
     * back with VISIONOS's formats, and the video stopped for a reload. The others are asked when it refuses.
     */
    public void refreshWithClient(String videoId, AppClient client) {
        mRefreshClientUntilMs = SystemClock.elapsedRealtime() + REFRESH_CLIENT_MS;
        mRefreshClient = new PickedClient(videoId, client);
    }

    @Nullable
    private AppClient getRefreshClient(@Nullable String videoId) {
        PickedClient refresh = mRefreshClient;

        return refresh != null && refresh.videoId.equals(videoId) && SystemClock.elapsedRealtime() < mRefreshClientUntilMs
                ? refresh.client : null;
    }

    /**
     * The videos are asked of the order's clients again, from the next one (see pickClient)
     */
    public void clearPickedClient() {
        mPickedClient = null;
    }

    /**
     * The video's formats are asked for the stream type: an answer that has no formats of that type is passed over for the next client's,
     * and played only when no client has them (see isStreamTypeWanted). For that video only, till another type is picked, it's cleared
     * (see clearPickedStreamType), or the client is switched past the one that gave them (see switchNextFormat).
     *
     * @param streamType ServiceManager#STREAM_TYPE_SABR or ServiceManager#STREAM_TYPE_DASH
     */
    public void pickStreamType(String videoId, int streamType) {
        boolean isType = streamType == ServiceManager.STREAM_TYPE_SABR || streamType == ServiceManager.STREAM_TYPE_DASH;
        mPickedStreamType = videoId != null && isType ? new PickedStreamType(videoId, streamType) : null;
    }

    /**
     * The videos are asked for any stream type again (see pickStreamType)
     */
    public void clearPickedStreamType() {
        mPickedStreamType = null;
    }

    /**
     * The stream type picked for the video (see pickStreamType), 0 for none
     */
    public int getPickedStreamType(@Nullable String videoId) {
        PickedStreamType picked = mPickedStreamType;

        return picked != null && picked.videoId.equals(videoId) ? picked.streamType : 0;
    }

    /**
     * For a video, any (see pickClient)
     */
    public boolean hasPickedClient() {
        return mPickedClient != null;
    }

    /**
     * For a video, any (see pickStreamType)
     */
    public boolean hasPickedStreamType() {
        return mPickedStreamType != null;
    }

    /**
     * The client picked for the video (see pickClient), null for none
     */
    @Nullable
    public AppClient getPickedClient(@Nullable String videoId) {
        PickedClient picked = mPickedClient;

        return picked != null && picked.videoId.equals(videoId) ? picked.client : null;
    }

    /**
     * Of the video, the client its formats are asked of first: the one its streams are refreshed from, else the one picked for it, else
     * the one switched to, else the first of the order
     */
    private AppClient getFirstClient(@Nullable String videoId, AppClient[] types) {
        AppClient refresh = getRefreshClient(videoId);

        if (refresh != null && Arrays.asList(types).contains(refresh)) {
            return refresh;
        }

        AppClient picked = getPickedClient(videoId);

        // Not one of the order's (e.g. the order changed since): the others would be asked round and round, never back to it
        if (picked != null && Arrays.asList(types).contains(picked)) {
            return picked;
        }

        // A VR client the run went on to with the VR sign-in, which it doesn't have now (see withoutVrClients): the order's first instead
        if (mNextInfoType != null && !isVrSkipped(mNextInfoType)) {
            return mNextInfoType;
        }

        AppClient loginSkip = getLoginSkipClient(types);

        return loginSkip != null ? loginSkip : types[0];
    }

    /**
     * The answer of the order's first client refused a video that a client after it played (see noteAnswers): LOGIN_REQUIRED, or ERROR
     * ("Video unavailable"). An ERROR may be the video's own (e.g. removed), and then no client plays it: it's never counted. DuneHD's
     * WEB_EMBED, first in the user's own order, answered "Видео недоступно" ("Video unavailable") 8 times of 8, each video played by WEB
     * after it, about 19 s in all, one request 8.0 s (R71TW3F4, 65FDWR9C, KK7V463C).
     *
     * @param answer of the order's first client, null when it wasn't asked or gave none
     */
    @VisibleForTesting
    static boolean isRefusal(@Nullable VideoInfo answer) {
        return answer != null && (answer.isLoginRequired() || answer.isVisibilityRestricted());
    }

    /**
     * A video's formats were accepted from a client (see firstInfoWith): whether the order's first one refused it (see
     * LOGIN_REFUSALS_TO_SKIP). Each open counts, the same video's again too: the DuneHD's WEB_EMBED refused one video opened again and
     * again (0VE934JH, EZTWPPQ3, 5VDGKNSN), and counted once, the skip never came.
     *
     * @param isFirstRefused the order's first client was asked for this video and refused it (see isRefusal)
     */
    @VisibleForTesting
    void noteAnswers(String videoId, AppClient accepted, AppClient first, boolean isFirstRefused) {
        synchronized (mLoginSkipLock) {
            if (accepted == first) {
                // It plays again: the refusal is over
                mLoginRefusals = 0;
                mLoginSkipClient = null;
                return;
            }

            if (!isFirstRefused) {
                return;
            }

            if (++mLoginRefusals >= LOGIN_REFUSALS_TO_SKIP) {
                Log.d(TAG, "%s refused %s videos running (LOGIN_REQUIRED or ERROR): %s is asked first for %s min", first, mLoginRefusals,
                        accepted, LOGIN_SKIP_MS / 60_000);
                mLoginSkipClient = accepted;
                mLoginSkipUntilMs = SystemClock.elapsedRealtime() + LOGIN_SKIP_MS;
            }
        }
    }

    /**
     * The client the fetches begin at while the order's first one refuses the session (see noteAnswers), null for none
     */
    @Nullable
    private AppClient getLoginSkipClient(AppClient[] types) {
        synchronized (mLoginSkipLock) {
            if (mLoginSkipClient == null || SystemClock.elapsedRealtime() >= mLoginSkipUntilMs
                    || !Arrays.asList(types).contains(mLoginSkipClient)) {
                return null;
            }

            return mLoginSkipClient;
        }
    }

    private void clearLoginSkip() {
        synchronized (mLoginSkipLock) {
            mLoginRefusals = 0;
            mLoginSkipClient = null;
        }
    }

    private static final class PickedClient {
        private final String videoId;
        private final AppClient client;

        private PickedClient(String videoId, AppClient client) {
            this.videoId = videoId;
            this.client = client;
        }
    }

    private static final class PickedStreamType {
        private final String videoId;
        private final int streamType;

        private PickedStreamType(String videoId, int streamType) {
            this.videoId = videoId;
            this.streamType = streamType;
        }
    }

    /**
     * The full list of the languages that subtitles translate to (see applyFixesIfNeeded), checked ahead of the first video, on the
     * warm-up's thread. Nothing when the video has no subtitles.
     */
    public void warmUpTranslationLanguages(String videoId) {
        // Its request timed as the warm-up's step (see FetchStages#describeWarmUp): its detail had nothing (D0NKKXXQ: "translation
        // languages checked (7.8 s)", TT9GX87Y 15.3 s, QZYS3XHS 9.1 s and 11.6 s), what the time went to (its request, the visitor
        // data, the parse) not told. A check already running (e.g. a fetch's ahead) is waited for as it is.
        awaitCheck(checkTranslationLanguages(videoId, FetchStages.fork()));
    }

    /**
     * Once a run, on its own thread, the languages that subtitles translate to are fetched again: YouTube may have added one since the
     * run that kept them, which are used meanwhile (see applyFixesIfNeeded). Only the request of a video with subtitles gets them: the
     * next video checks again when this one has none.
     *
     * @param fork of the fetch that starts it ahead (see FetchStages#fork), null for none
     * @return the check running, null when this run has checked them
     */
    @Nullable
    public FutureTask<Void> checkTranslationLanguages(String videoId, @Nullable FetchStages.Fork fork) {
        if (videoId == null || mAreTranslationLanguagesChecked) {
            return null;
        }

        FutureTask<Void> check;

        synchronized (mTranslationLanguagesLock) {
            if (mTranslationLanguagesCheck != null && !mTranslationLanguagesCheck.isDone()) {
                return mTranslationLanguagesCheck;
            }

            check = new FutureTask<>(() -> {
                if (fork != null) {
                    fork.run(() -> FetchStages.time("subtitles", AppClient.WEB_DUMMY.name(), () -> fetchTranslationLanguages(videoId)));
                } else {
                    fetchTranslationLanguages(videoId);
                }

                return null;
            });
            mTranslationLanguagesCheck = check;
        }

        RxHelper.runAsync(check);

        return check;
    }

    /**
     * The end screen of a video whose formats came from a client that doesn't send it (see VideoInfo#getEndScreen), asked of the web
     * client without the account. Empty when the video has none or the response is unplayable.
     */
    public List<EndScreenElement> getEndScreen(String videoId) {
        VideoInfo webInfo = getVideoInfo(AppClient.WEB_DUMMY, videoId, null);
        List<EndScreenElement> endScreen = webInfo != null ? webInfo.getEndScreen() : null;

        return endScreen != null ? endScreen : new ArrayList<>();
    }

    /**
     * The storyboard with the largest frames (see WebStoryboardLookup)
     */
    @Nullable
    public String getWebStoryboardSpec(String videoId) {
        return mWebStoryboardLookup.getSpec(videoId);
    }

    /**
     * The subtitles of a video whose client's answer had no captions at all, asked of VISIONOS without the account. TV leaves them
     * out for some videos: UyZ2OXwtpI0's English and Japanese styled captions (#174), which WEB, MWEB, ANDROID, iOS and VISIONOS
     * listed, were in neither TV's answer, signed in, nor TVHTML5_SIMPLY's or ANDROID_VR's, while each of them listed dQw4w9WgXcQ's
     * (2026-12-09). VISIONOS needs no poToken and no player script, which WEB's answer did. Its caption URLs are signed apart from
     * the streams: TV's streams play with them.
     *
     * @return with the translations to the full list of languages (see applyTranslationLanguagesFix), empty when VISIONOS has none
     * either
     * @throws IllegalStateException when VISIONOS didn't answer, e.g. "fromNullable result is null: HTTP 429 (www.youtube.com)", or
     * its answer was unplayable (e.g. its bot check): whether the video has any isn't known, it's asked again on its next load
     */
    public List<CaptionTrack> getCaptionTracks(String videoId) {
        VideoInfo info = getPlayableInfo(SUBTITLES_CLIENT, videoId);

        if (!info.hasSubtitles()) {
            return new ArrayList<>();
        }

        applyTranslationLanguagesFix(info, videoId);

        return info.getCaptionTracks();
    }

    /**
     * The answer of VISIONOS, whose formats have direct URLs, without the account: of a video TV's SABR plays, for its edge to be asked by
     * them (see MediaItemService#getDirectFormatsObserve). It needs no poToken and no player script.
     *
     * @throws IllegalStateException when VISIONOS didn't answer, or its answer was unplayable (see getCaptionTracks)
     */
    public VideoInfo getDirectInfo(String videoId) {
        return getPlayableInfo(IOS_CLIENT, videoId);
    }

    private VideoInfo getPlayableInfo(AppClient client, String videoId) {
        VideoInfo info = getVideoInfo(client, videoId, null);

        if (info == null) {
            throw new IllegalStateException(RxHelper.NULL_RESULT + ": " + RetrofitHelper.takeNoAnswerReason());
        }

        if (info.isUnplayable()) {
            throw new IllegalStateException(RxHelper.NULL_RESULT + ": " + client + " " + info.getPlayabilityStatusName() + " "
                    + info.getPlayabilityStatus());
        }

        return info;
    }

    /**
     * @return whether the video's request got them
     */
    private boolean fetchTranslationLanguages(String videoId) {
        VideoInfo webInfo = null;

        try {
            webInfo = getVideoInfo(AppClient.WEB_DUMMY, videoId, null);
        } catch (Exception e) {
            Log.e(TAG, "Can't check the translation languages: %s", e.getMessage());
        }

        List<TranslationLanguage> languages = webInfo != null ? webInfo.getTranslationLanguages() : null;

        if (Helpers.isNullOrEmpty(languages)) {
            return false;
        }

        synchronized (mTranslationLanguagesLock) {
            mCachedTranslationLanguages = languages;
            mAreTranslationLanguagesChecked = true;
        }

        TranslationLanguagesCache.store(languages);

        return true;
    }

    private static void awaitCheck(@Nullable FutureTask<Void> check) {
        if (check == null) {
            return;
        }

        try {
            check.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.e(TAG, "Can't check the translation languages: %s", e.getMessage());
        }
    }

    /**
     * Waits no longer than that: the check goes on without the caller, and keeps the languages for the next fetch
     *
     * @return false when it hadn't ended by then
     */
    private static boolean awaitCheck(@Nullable FutureTask<Void> check, long timeoutMs) {
        if (check == null) {
            return true;
        }

        try {
            check.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            Log.d(TAG, "The translation languages' check goes on after %s ms without the fetch", timeoutMs);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.e(TAG, "Can't check the translation languages: %s", e.getMessage());
        }

        return true;
    }

    /**
     * The client switched to (tried first next), else the one the last formats came from, else the first of the order
     */
    public String getClientName() {
        AppClient client = mNextInfoType != null ? mNextInfoType : mActualInfoType;

        return client != null ? client.name() : getVideoInfoTypes()[0].name();
    }

    public void switchNextSubtitle() {
        CaptionTrack.sFormat = Helpers.getNextValue(CaptionTrack.CaptionFormat.values(), CaptionTrack.sFormat);
    }

    /**
     * @param poTokenResetReason why the poToken is made after this (see PoTokenGate#getTvPotMakeReason)
     */
    public void resetInfoType(String poTokenResetReason) {
        resetInfoTypeToDefault();
        PoTokenGate.resetCache(poTokenResetReason);
    }

    /**
     * The first one of the new order is tried next (see MediaServiceData#setClientOrder)
     */
    public void resetClient() {
        resetInfoTypeToDefault();
        // The new order's first one is asked again, refused or not before
        clearLoginSkip();
        mMediaRefusals.clear();
    }

    public boolean isRestrictedVideosAllowed() {
        return mIsRestrictedVideosAllowed;
    }

    public void setRestrictedVideosAllowed(boolean allow) {
        mIsRestrictedVideosAllowed = allow;
    }

    /**
     * The names of the clients in their default order
     */
    public static List<String> getDefaultClientOrder() {
        List<String> result = new ArrayList<>();

        for (AppClient client : VIDEO_INFO_TYPE_LIST) {
            result.add(client.name());
        }

        return result;
    }

    /**
     * The clients in the order they're tried, see MediaServiceData#getClientOrder
     */
    private static AppClient[] getVideoInfoTypes() {
        List<AppClient> result = new ArrayList<>();

        for (String name : getData().getClientOrder()) {
            result.add(AppClient.valueOf(name));
        }

        return result.toArray(new AppClient[0]);
    }

    private void nextVideoInfoType() {
        mNextInfoType = Helpers.getNextValue(getVideoInfoTypes(), mActualInfoType);
    }

    private VideoInfo getVideoInfoWithRentFix(AppClient client, String videoId, String clickTrackingParams) {
        VideoInfo result = getVideoInfo(client, videoId, clickTrackingParams);

        if (result != null && result.isRent()) {
            Log.e(TAG, "Found rent content. Show trailer instead...");
            result = getVideoInfo(client, result.getTrailerVideoId(), clickTrackingParams);
        }

        // Live, which the app didn't know (e.g. opened from a link): it isn't played from its beginning, all the server gives without a
        // poToken (see PoTokenGate#START_WAIT_MS)
        if (result != null && result.isLive() && !result.isUnplayable() && PoTokenGate.awaitInFull(client)) {
            Log.d(TAG, "%s's answer is live and came without the poToken: asking again with it", client);
            result = getVideoInfo(client, videoId, clickTrackingParams);
        }

        return result;
    }

    private VideoInfo getVideoInfo(AppClient client, String videoId, String clickTrackingParams) {
        VideoInfo result;

        if (client == AppClient.INITIAL) {
            result = InitialResponseService.getVideoInfo(videoId, client.isAuthSupported() && mUseAuth);
        } else if (client == AppClient.VISIONOS) {
            result = mDirectVisitor.ask(visitorData -> getVideoInfo(client,
                    VideoInfoApiHelper.getVideoInfoQuery(client, videoId, clickTrackingParams, visitorData), false, visitorData));
        } else {
            String videoInfoQuery = VideoInfoApiHelper.getVideoInfoQuery(client, videoId, clickTrackingParams);
            result = getVideoInfo(client, videoInfoQuery);
        }

        if (result != null) {
            result.setClient(client);
        }

        return result;
    }

    private VideoInfo getVideoInfo(AppClient client, String videoInfoQuery) {
        if (client.isVrClient()) {
            return getVrVideoInfo(client, videoInfoQuery);
        }

        return getVideoInfo(client, videoInfoQuery, client.isAuthSupported() && mUseAuth);
    }

    /**
     * Asked with the account of the VR app's sign-in (see YouTubeSignInService#getVrAuthHeaders), never without it: a VR client refuses the
     * TV sign-in's (HTTP 400 INVALID_ARGUMENT), and without the account it's skipped (see isVrSkipped). Its answer isn't the TV sign-in's
     * (see VideoInfo#isAuth): the history goes with that one's, as a VISIONOS answer's does (see FormatInfoWrapper#shouldBeSynced).
     *
     * @return null without the VR sign-in, asking nothing (it was taken back since the client was picked)
     * @throws RuntimeException when the VR authorization can't be made (e.g. "AuthError: invalid_grant (www.youtube.com)"): the attempt
     * fails so
     */
    @Nullable
    private VideoInfo getVrVideoInfo(AppClient client, String videoInfoQuery) {
        Map<String, String> vrHeaders;

        try {
            vrHeaders = mUseAuth ? FetchStages.time("vr sign-in", null, () -> getSignInService().getVrAuthHeaders()) : null;
        } catch (RuntimeException e) {
            throw new VrSignInException(e);
        }

        if (vrHeaders == null) {
            Log.d(TAG, "%s isn't asked: no VR sign-in", client);
            return null;
        }

        VideoInfo result;

        try {
            result = RetrofitOkHttpHelper.callWithAuthHeaders(vrHeaders, () -> getVideoInfo(client, videoInfoQuery, true));
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        if (result != null) {
            result.setAuth(false);
        }

        return result;
    }

    private static YouTubeSignInService getSignInService() {
        return YouTubeSignInService.instance();
    }

    /**
     * A VR client's attempt failed making its VR sign-in's authorization (see getVrVideoInfo), with why, e.g. "AuthError: invalid_grant
     * (www.youtube.com)": not the network's failure, nor the fetch's
     */
    private static final class VrSignInException extends IllegalStateException {
        private VrSignInException(RuntimeException cause) {
            super(cause.getMessage(), cause);
        }
    }

    /**
     * The order without the VR clients when they'd go without the account (see getVrVideoInfo): signed out, none of their 108 attempts in
     * the 112 submissions to 2026-12-18 played (each a made-for-kids video, which they never play), and a bot check or an age check stops
     * them where signed in they play. With the VR sign-in, in their place. The order of the settings keeps them (see
     * MediaServiceData#getChosenClientOrder).
     */
    public static List<String> withoutVrClients(List<String> order) {
        return withoutVrClients(order, isVrSignedIn());
    }

    @VisibleForTesting
    static List<String> withoutVrClients(List<String> order, boolean isVrSignedIn) {
        if (isVrSignedIn) {
            return order;
        }

        List<String> result = new ArrayList<>();

        for (String client : order) {
            if (!isVrClient(client)) {
                result.add(client);
            }
        }

        return result;
    }

    /**
     * A VR client this fetch would ask without the account (see withoutVrClients): e.g. the run's client from before the VR sign-in was
     * forgotten, or one of the order the fetch began with before Child mode went on (see mUseAuth)
     */
    private boolean isVrSkipped(AppClient client) {
        return client.isVrClient() && !(mUseAuth && getSignInService().isVrSignedIn());
    }

    /**
     * The VR clients go with the account (see getVrVideoInfo): it has the VR app's sign-in, and the videos aren't fetched without it (e.g.
     * Child mode, see allowRestrictedVideos)
     */
    public static boolean isVrSignedIn() {
        return instance().mIsRestrictedVideosAllowed && getSignInService().isVrSignedIn();
    }

    private static boolean isVrClient(String client) {
        try {
            return AppClient.valueOf(client).isVrClient();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private VideoInfo getVideoInfo(AppClient client, String videoInfoQuery, boolean auth) {
        return getVideoInfo(client, videoInfoQuery, auth, null);
    }

    /**
     * @param askedAs the visitor of the query, null for the client's own
     */
    private VideoInfo getVideoInfo(AppClient client, String videoInfoQuery, boolean auth, @Nullable String askedAs) {
        String visitorData = askedAs != null ? askedAs : getVisitorData(client);
        VideoInfo result;

        if (client.isReelClient()) {
            HedgedResponse<VideoInfoReel> request = toRequest(api -> api.getVideoInfoReel(videoInfoQuery, visitorData,
                    client.getUserAgent(), client.getInnerTubeName(), client.getClientVersion()), auth);
            result = timeRequest(request, () -> getVideoInfoReel(request, auth));
        } else {
            HedgedResponse<VideoInfo> request = toRequest(api -> api.getVideoInfo(videoInfoQuery, visitorData,
                    client.getUserAgent(), client.getInnerTubeName(), client.getClientVersion()), auth);
            result = timeRequest(request, () -> getVideoInfo(request, auth));
        }

        // The answer to a request sent with visitor data has none of its own: the one sent tells the country (see
        // VideoInfo#isRegionBlocked)
        if (result != null) {
            result.setRequestVisitorData(visitorData);
        }

        return result;
    }

    /**
     * Asked again alongside, on a connection of its own, when it isn't answered in 2 s (see HedgedResponse)
     */
    private <T> HedgedResponse<T> toRequest(PlayerCall<T> call, boolean auth) {
        return new HedgedResponse<>(call.of(mVideoInfoApi), () -> call.of(getNewConnectionApi()), auth);
    }

    private interface PlayerCall<T> {
        Call<T> of(VideoInfoApi api);
    }

    private static VideoInfoApi getNewConnectionApi() {
        return NewConnectionApi.INSTANCE;
    }

    /**
     * Made when a request is first asked again
     */
    private static final class NewConnectionApi {
        static final VideoInfoApi INSTANCE = RetrofitHelper.createOnNewConnections(VideoInfoApi.class);
    }

    /**
     * The "request" stage: one that was slow, asked again, or not answered says what connection it went on, and while it hangs. NN79NGR2
     * #1: no answer for 20 s, and whether its connection was one of the pool, idle since the video before, wasn't told. The class of what
     * it threw comes first, as FetchStages#time tells it.
     */
    private static VideoInfo timeRequest(HedgedResponse<?> request, FetchStages.Timed<VideoInfo> timed) {
        FetchStages.Span span = FetchStages.begin("request");
        long startMs = SystemClock.elapsedRealtime();
        String failure = null;
        request.setOnAskedAgain(() -> span.describe(request.describe()));

        try {
            return timed.run();
        } catch (RuntimeException e) {
            failure = e.getClass().getSimpleName();
            throw e;
        } finally {
            String connection = !request.isAnswered() || request.isAskedAgain()
                    || SystemClock.elapsedRealtime() - startMs >= SLOW_REQUEST_MS ? request.describe() : null;
            span.end(failure != null && connection != null ? failure + ", " + connection : failure != null ? failure : connection);
        }
    }

    /**
     * Timed: it waits for the app info's lock, which its refresh holds through a request of its own (see
     * AppServiceCoreCached#preparePlayerDataRefresh), and gets it when it expired. Untimed, an attempt's time before its request had no
     * name: QC5736E5 0.5-0.65 s in 3 of 8 starts, 35T6R91C 6.6 s.
     */
    private String getVisitorData(AppClient client) {
        // An embedded client's is its embed page's own: the encryptedHostFlags in its query, got with the query, are valid only with it
        // (see YtCfgService#getCachedEmbedVisitorData)
        String embedVisitorData = client.isEmbedded() ? YtCfgService.getCachedEmbedVisitorData() : null;

        return embedVisitorData != null ? embedVisitorData : FetchStages.time("visitor data", null, mAppService::getVisitorData);
    }

    /**
     * @param auth it may go with the account (see VideoInfo#isAuth): signed out, it goes without one all the same
     */
    @VisibleForTesting
    @Nullable
    VideoInfo getVideoInfo(Call<VideoInfo> wrapper, boolean auth) {
        return getVideoInfo(new HedgedResponse<>(wrapper, null, auth), auth);
    }

    @Nullable
    private VideoInfo getVideoInfo(HedgedResponse<VideoInfo> request, boolean auth) {
        boolean isSignedIn = auth && hasAccountHeader();
        mLastSignedIn.set(isSignedIn);
        VideoInfo videoInfo = getBody(request.get());

        if (videoInfo == null) {
            return null;
        }

        videoInfo.setAuth(auth);
        videoInfo.setSignedIn(isSignedIn);

        return videoInfo;
    }

    /**
     * The requests of this thread that may go with an account have one's authorization: the selected account's, or the one of the call
     * (see getVrVideoInfo). None signed out: the 250 starts of signed-out users on the TV clients in the submissions to 2026-12-31 that
     * said how they were asked all read signed in.
     */
    private static boolean hasAccountHeader() {
        return RetrofitOkHttpHelper.getRequestAuthHeaders().containsKey("Authorization");
    }

    private @Nullable VideoInfo getVideoInfoReel(HedgedResponse<VideoInfoReel> request, boolean auth) {
        VideoInfoReel videoInfo = getBody(request.get());

        if (videoInfo == null || videoInfo.getVideoInfo() == null) {
            return null;
        }

        videoInfo.getVideoInfo().setAuth(auth);

        return videoInfo.getVideoInfo();
    }

    /**
     * The code is kept for the client's attempt (see firstInfoWith)
     */
    private @Nullable <T> T getBody(@Nullable Response<T> response) {
        mLastResponseCode.set(response != null ? response.code() : 0);
        mLastErrorAnswer.set(response != null && !response.isSuccessful() ? ErrorAnswers.describe(response) : null);

        return response != null ? response.body() : null;
    }

    @Nullable
    private VideoInfoHls getVideoInfoIOSHls(String videoId, String clickTrackingParams) {
        // The fetch waits for it: asked again as its other /player requests are
        Response<VideoInfoHls> response = toRequest(createVideoInfoIOSHlsCall(videoId, clickTrackingParams),
                IOS_CLIENT.isAuthSupported() && mUseAuth).get();

        return response != null ? response.body() : null;
    }

    private PlayerCall<VideoInfoHls> createVideoInfoIOSHlsCall(String videoId, String clickTrackingParams) {
        String videoInfoQuery = VideoInfoApiHelper.getVideoInfoQuery(IOS_CLIENT, videoId, clickTrackingParams);
        String visitorData = mAppService.getVisitorData();

        return api -> api.getVideoInfoHls(videoInfoQuery, visitorData,
                IOS_CLIENT.getUserAgent(), IOS_CLIENT.getInnerTubeName(), IOS_CLIENT.getClientVersion());
    }

    /**
     * The seek previews a response lacks, from the iOS client: asked for once the player wants them (see
     * YouTubeMediaItemFormatInfo#createStoryboard), on its thread. The start doesn't wait for them (115-207 ms on 5 of 6138 starts in
     * the diagnostics of 2026-12), nor fails with them. The request is made up now, of the fetch's own session: by the time it's sent,
     * another video may have its own playback nonce (see AppService#resetClientPlaybackNonce). An answer is kept, one without
     * previews too, while a request that threw is made again by the next ask.
     */
    private Lazy<String> createStoryboardFallback(String videoId, String clickTrackingParams) {
        Call<VideoInfoHls> call = createVideoInfoIOSHlsCall(videoId, clickTrackingParams).of(mVideoInfoApi);

        return LazyKt.lazy(() -> {
            // Signed out, as the fixes' requests (see applyFixesIfNeeded). A call is only good for one try.
            VideoInfoHls videoInfoHls = RetrofitHelper.get(call.clone(), false);

            return videoInfoHls != null ? videoInfoHls.getStoryboardSpec() : null;
        });
    }

    private void applyFixesIfNeeded(VideoInfo result, String videoId, String clickTrackingParams) {
        if (result == null || result.isUnplayable()) {
            return;
        }

        boolean oldUseAuth = mUseAuth;

        // The high bitrate formats come in the iOS client's HLS manifest, which the player plays only merged with DASH formats (see the
        // app's VideoLoaderController#processFormatInfo): with SABR formats, which a SABR start plays without it, its request was waited
        // for and unused, 83-606 ms on many starts and 12.2 s once, a web player load in it (RFH1606Q jZ5fuS2R0eE, 4A6ZHHRE, AX3FKJJ1,
        // X1VT1GQG). The seek previews a response lacks come with them, or later (see createStoryboardFallback).
        boolean isFormatsFix = shouldObtainExtendedFormats(result) && !result.isSabrFormats();
        boolean isStoryboardFix = result.isStoryboardBroken();

        if (isFormatsFix) {
            Log.d(TAG, "Enable high bitrate formats...");

            // No fix asked for a fetch another one went on beside (see writeUnlessSuperseded)
            if (!writeUnlessSuperseded(() -> mUseAuth = false)) {
                return;
            }

            // What it's for: the high bitrate formats, and the seek previews the response lacks
            String reason = isStoryboardFix ? "formats, storyboard" : "formats";
            VideoInfoHls videoInfoHls = FetchStages.time("HLS fix", reason, () -> getVideoInfoIOSHls(videoId, clickTrackingParams));
            if (videoInfoHls != null) {
                result.setHlsManifestUrl(videoInfoHls.getHlsManifestUrl());

                if (isStoryboardFix) {
                    result.setStoryboardSpec(videoInfoHls.getStoryboardSpec());
                }
            }
        } else if (isStoryboardFix) {
            result.setStoryboardFallback(createStoryboardFallback(videoId, clickTrackingParams));
        }

        applyTranslationLanguagesFix(result, videoId);

        // Not over the one of the fetch that went on beside it (see writeUnlessSuperseded), which may be in its own fix
        writeUnlessSuperseded(() -> mUseAuth = oldUseAuth);
    }

    /**
     * TV and others have a limited number of languages to translate the subtitles to: the full list (see checkTranslationLanguages)
     */
    private void applyTranslationLanguagesFix(VideoInfo result, String videoId) {
        if (!needMoreSubtitles(result)) {
            return;
        }

        Log.d(TAG, "Enable full list of auto generated subtitles...");

        if (!hasTranslationLanguages()) {
            // None kept (e.g. the first run): this run's check is waited for, started now when the fetch didn't start it ahead, for
            // TRANSLATION_LANGUAGES_WAIT_MS at most. Whether the user has subtitles on isn't known here.
            FutureTask<Void> check = checkTranslationLanguages(videoId, null);
            // "warm-up" while the warm-up runs the check: the stage waits for it, its stages are shown under it (see FetchStages)
            String warmUp = FormatInfoWrapper.warmUpDetail(FormatInfoWrapper.WARM_UP_LANGUAGES, null);
            FetchStages.Span span = FetchStages.begin("subtitles");
            boolean isDone = true;

            try {
                isDone = awaitCheck(check, TRANSLATION_LANGUAGES_WAIT_MS);
            } finally {
                String detail = isDone ? AppClient.WEB_DUMMY.name()
                        : AppClient.WEB_DUMMY.name() + ", " + NOT_WAITED_FOR + " past " + TRANSLATION_LANGUAGES_WAIT_MS + " ms";
                span.end(warmUp != null ? detail + ", " + warmUp : detail);
            }
        }

        List<TranslationLanguage> languages = mCachedTranslationLanguages;

        if (languages != null) {
            result.setTranslationLanguages(languages);
        }
    }

    /**
     * A live stream whose head the dash info didn't tell (no start time, see VideoInfoServiceBase#getDashInfo): the app plays neither its
     * SABR nor its DASH formats without one (see VideoLoaderController#acceptAdaptiveFormats), and switched the client for each, the
     * next one's formats refused the same way before an iOS client's HLS played (F9X2KJM4 #1-#3: TV, then TV_SAMSUNG, then VISIONOS,
     * starts of 9.4 and 12 s; XPE94F8T #1, #2, #5, #21). The iOS client's HLS manifest for it now, as the formats fix's (see
     * applyFixesIfNeeded): one request, with no client switched.
     */
    private void applyLiveStartFix(VideoInfo result, String videoId, String clickTrackingParams) {
        if (!isLiveStartFixNeeded(result.isLive(), result.isUnplayable(), result.getStartTimeMs(), result.getHlsManifestUrl() != null,
                result.getDashManifestUrl() != null, !Helpers.isNullOrEmpty(result.getAdaptiveFormats()))) {
            return;
        }

        boolean oldUseAuth = mUseAuth;

        // As applyFixesIfNeeded
        if (!writeUnlessSuperseded(() -> mUseAuth = false)) {
            return;
        }

        try {
            VideoInfoHls videoInfoHls = FetchStages.time("HLS fix", "live start", () -> getVideoInfoIOSHls(videoId, clickTrackingParams));

            if (videoInfoHls != null && videoInfoHls.getHlsManifestUrl() != null) {
                Log.d(TAG, "Live stream with no start time: its HLS manifest");
                result.setHlsManifestUrl(videoInfoHls.getHlsManifestUrl());
            }
        } finally {
            writeUnlessSuperseded(() -> mUseAuth = oldUseAuth);
        }
    }

    /**
     * A live stream that plays, whose adaptive formats can't be played for want of a start time, and that has no manifest to play instead
     */
    static boolean isLiveStartFixNeeded(boolean isLive, boolean isUnplayable, long startTimeMs, boolean hasHls, boolean hasDash,
            boolean hasAdaptiveFormats) {
        return isLive && !isUnplayable && startTimeMs <= 0 && !hasHls && !hasDash && hasAdaptiveFormats;
    }

    private boolean hasTranslationLanguages() {
        if (mCachedTranslationLanguages == null) {
            // The ones kept by a run before, till this run's check gets them
            List<TranslationLanguage> kept = TranslationLanguagesCache.load();

            synchronized (mTranslationLanguagesLock) {
                // Not over the ones the check got meanwhile
                if (mCachedTranslationLanguages == null) {
                    mCachedTranslationLanguages = kept;
                }
            }
        }

        return !Helpers.isNullOrEmpty(mCachedTranslationLanguages);
    }

    private void resetInfoTypeToDefault() {
        synchronized (mFetchStateLock) {
            mInfoTypeResets++;
            mNextInfoType = null;
            mActualInfoType = getVideoInfoTypes()[0];
        }

        persistVideoInfoType();
    }

    /**
     * What the last video info request left for the error fixer of its video: the client its formats came from, and whether it was
     * unplayable (see switchNextFormat, getClientName)
     */
    public static final class FetchState {
        @Nullable
        private final AppClient mActualInfoType;
        private final boolean mIsUnplayable;
        private final int mResets;

        private FetchState(@Nullable AppClient actualInfoType, boolean isUnplayable, int resets) {
            mActualInfoType = actualInfoType;
            mIsUnplayable = isUnplayable;
            mResets = resets;
        }
    }

    public FetchState getFetchState() {
        synchronized (mFetchStateLock) {
            return new FetchState(mActualInfoType, mIsUnplayable, mInfoTypeResets);
        }
    }

    /**
     * The state of another request again: the one of the video playing after a request for the next video, or that one's when that
     * video takes its formats (see FormatInfoWrapper#prefetchFormatInfo). Not over a reset of the client made since.
     */
    public void setFetchState(FetchState state) {
        boolean isClientChanged;

        synchronized (mFetchStateLock) {
            if (state.mResets != mInfoTypeResets) {
                return;
            }

            mIsUnplayable = state.mIsUnplayable;
            isClientChanged = mActualInfoType != state.mActualInfoType;
            mActualInfoType = state.mActualInfoType;
        }

        if (isClientChanged) {
            persistVideoInfoType();
        }
    }

    private void persistVideoInfoType() {
        if (!GlobalPreferences.isInitialized()) {
            return;
        }

        getData().setVideoInfoType(mActualInfoType != null ? mActualInfoType.ordinal() : -1);
    }

    private void persistRecentTypeIfNeeded(VideoInfo videoInfo) {
        if (videoInfo == null || videoInfo.isUnplayable() || videoInfo.getClient() == mActualInfoType) {
            return;
        }

        mActualInfoType = videoInfo.getClient();
        persistVideoInfoType();
    }

    /**
     * The URL its formats stream from, the SABR one first, as for the formats fetched ahead (see FormatInfoWrapper#resolvePrefetchedHost),
     * null for none
     */
    @Nullable
    private static String getStreamUrl(VideoInfo info) {
        String sabrUrl = info.getServerAbrStreamingUrl();

        if (sabrUrl != null || info.getAdaptiveFormats() == null) {
            return sabrUrl;
        }

        for (AdaptiveVideoFormat format : info.getAdaptiveFormats()) {
            String url = format.getUrl();

            if (url != null) {
                return url;
            }
        }

        return null;
    }

    private static boolean shouldObtainExtendedFormats(VideoInfo result) {
        return getData().isFormatEnabled(MediaServiceData.FORMATS_EXTENDED_HLS) && result.isExtendedHlsFormatsBroken();
    }

    private static boolean shouldUnlockMoreSubtitles(VideoInfo videoInfo) {
        return videoInfo != null && videoInfo.hasSubtitles() && getData().isMoreSubtitlesUnlocked();
    }

    private static boolean needMoreSubtitles(VideoInfo videoInfo) {
        return videoInfo != null && videoInfo.hasSubtitles() && (videoInfo.getTranslationLanguages() == null || videoInfo.getTranslationLanguages().size() < 100);
    }

    private static boolean isAuthSupported(AppClient client) {
        return client != null && client.isAuthSupported();
    }
}
