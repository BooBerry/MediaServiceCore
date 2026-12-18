package com.liskovsoft.youtubeapi.videoinfo;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.youtubeapi.app.AppService;
import com.liskovsoft.googlecommon.common.api.FileApi;
import com.liskovsoft.youtubeapi.app.PoTokenGate;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.youtubeapi.formatbuilders.utils.MediaFormatUtils;
import com.liskovsoft.youtubeapi.service.internal.FormatInfoWrapper;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import com.liskovsoft.youtubeapi.videoinfo.V2.DashInfoApi;
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoUrlHolder;
import com.liskovsoft.youtubeapi.videoinfo.models.DashInfo;
import com.liskovsoft.youtubeapi.videoinfo.models.DashInfoSabr;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;
import com.liskovsoft.youtubeapi.videoinfo.models.formats.AdaptiveVideoFormat;
import com.liskovsoft.youtubeapi.videoinfo.models.formats.VideoFormat;

import java.util.ArrayList;
import java.util.List;

import kotlin.Pair;

public abstract class VideoInfoServiceBase {
    private static final String TAG = VideoInfoServiceBase.class.getSimpleName();
    /**
     * The detail of the stages of the dash info's second try (see getDashInfo)
     */
    private static final String DASH_INFO_RETRY = "retry";
    private final DashInfoApi mDashInfoApi;
    private final FileApi mFileApi;
    protected final AppService mAppService;

    protected VideoInfoServiceBase() {
        mAppService = AppService.instance();
        mDashInfoApi = RetrofitHelper.create(DashInfoApi.class);
        mFileApi = RetrofitHelper.create(FileApi.class);
    }

    protected void transformFormats(VideoInfo videoInfo) {
        if (videoInfo == null || videoInfo.isUnplayable()) {
            return;
        }

        // The warm-up's n-function may still load (see TclChallengeProvider#prepare)
        FetchStages.time("decipher", FormatInfoWrapper.warmUpDetail(FormatInfoWrapper.WARM_UP_PLAYER_DATA, null), () -> {
            decipherFormats(videoInfo);
            return null;
        });

        if (videoInfo.isLive()) {
            Log.d(TAG, "Enable seeking support on live streams...");
            LiveHeadProbe probe = new LiveHeadProbe();
            videoInfo.sync(FetchStages.time("dash info", null, () -> getDashInfo(videoInfo, probe)));

            // No head because its server didn't answer in time: the answer says so, it isn't one with nothing to play (see
            // VideoInfo#getLiveHeadFailure)
            if (videoInfo.getStartTimeMs() <= 0 && probe.getTimeout() != null) {
                videoInfo.setLiveHeadFailure(probe.getTimeout(), probe.isProbed());
            }
        }

        videoInfo.setVisitorCookie(getData().getVisitorCookie());
    }

    private void decipherFormats(VideoInfo videoInfo) {
        List<? extends VideoFormat> adaptiveFormats = videoInfo.getAdaptiveFormats();
        List<? extends VideoFormat> regularFormats = videoInfo.getRegularFormats();

        List<VideoUrlHolder> urlHolders = new ArrayList<>();
        if (adaptiveFormats != null)
            for (VideoFormat videoFormat : adaptiveFormats) {
                urlHolders.add(videoFormat.getUrlHolder());
            }
        if (regularFormats != null)
            for (VideoFormat videoFormat : regularFormats) {
                urlHolders.add(videoFormat.getUrlHolder());
            }
        urlHolders.add(videoInfo.getUrlHolder());

        Pair<List<String>, List<String>> result = mAppService.bulkSigExtract(videoInfo.getClient(), extractNParams(urlHolders), extractSParams(urlHolders));

        if (result != null) {
            List<String> nParams = result.getFirst();
            List<String> signatures = result.getSecond();

            applyNParams(urlHolders, nParams);
            applySignatures(urlHolders, signatures);
        }

        String poToken = PoTokenGate.getPoToken(videoInfo.getClient(), videoInfo.getVideoDetails().getVideoId());
        videoInfo.setPoToken(poToken);
        applySessionPoToken(urlHolders, poToken);
    }

    private static List<String> extractSParams(List<VideoUrlHolder> urlHolders) {
        List<String> result = new ArrayList<>();

        for (VideoUrlHolder urlHolder : urlHolders) {
            result.add(urlHolder.getSParam());
        }

        return result;
    }

    private static void applySignatures(List<VideoUrlHolder> urlHolders, List<String> signatures) {
        if (signatures == null) {
            return;
        }

        if (signatures.size() != urlHolders.size()) {
            throw new IllegalStateException("Sizes of urlHolders and signatures should match!");
        }

        for (int i = 0; i < urlHolders.size(); i++) {
            urlHolders.get(i).setSignature(signatures.get(i));
        }
    }

    private static List<String> extractNParams(List<VideoUrlHolder> urlHolders) {
        List<String> result = new ArrayList<>();

        for (VideoUrlHolder urlHolder : urlHolders) {
            result.add(urlHolder.getNParam());
            // All throttled strings has same values
        }

        return result;
    }

    private static void applyNParams(List<VideoUrlHolder> urlHolders, List<String> nParams) {
        if (nParams == null || nParams.isEmpty()) {
            return;
        }

        // All throttled strings has same values
        boolean sameSize = nParams.size() == urlHolders.size();

        for (int i = 0; i < urlHolders.size(); i++) {
            urlHolders.get(i).setNParam(nParams.get(sameSize ? i : 0));
        }
    }

    private static void applySessionPoToken(List<VideoUrlHolder> urlHolders, String poToken) {
        if (poToken == null) {
            return;
        }

        for (int i = 0; i < urlHolders.size(); i++) {
            urlHolders.get(i).setPoToken(poToken);
        }
    }

    private DashInfo getDashInfo(VideoInfo videoInfo, LiveHeadProbe probe) {
        if (videoInfo == null || videoInfo.getAdaptiveFormats() == null || videoInfo.getAdaptiveFormats().isEmpty()) {
            return null;
        }

        DashInfo info = getCumulativeDashInfo(videoInfo, null, probe);

        // Do retry. Sometimes the previous try failed? Not after a SABR head that timed out: it made its own second try already (see
        // LiveHeadProbe#isSabrHeadUnanswered)
        if (!probe.isSabrHeadUnanswered()
                && (info == null || info.getSegmentDurationUs() <= 0 || info.getStartTimeMs() <= 0 || info.getStartSegmentNum() < 0)) {
            info = getCumulativeDashInfo(videoInfo, DASH_INFO_RETRY, probe);
        }

        return info;
    }

    /**
     * Each request is a stage of the fetch's "dash info" (one took 1.2 s, against 0.2 s for the others): the headers, then the segment
     * when they don't say, then its content. Each is waited for 7.5 s at most, asked again alongside after 2.5 s (see LiveHeadProbe):
     * the headers' had the client's timeouts (VCKH1W13 #2: 20.5 s), and so had the segment's and its content's after them, where a
     * server that didn't answer cost 20 s each.
     *
     * @param detail of the stages: {@link #DASH_INFO_RETRY} for the second try
     */
    private DashInfo getCumulativeDashInfo(VideoInfo videoInfo, @Nullable String detail, LiveHeadProbe probe) {
        AdaptiveVideoFormat format = getSmallestAudio(videoInfo);

        if (format == null) {
            return null;
        }

        String url = format.getUrl();

        // Only the SABR URL: its stream tells the head (see SabrLiveHead)
        if (url == null) {
            return getDashInfoSabr(videoInfo, format, detail, probe);
        }

        try {
            return probe.getHeaders(url, () -> mFileApi.getHeaders(url), detail);
        } catch (FormatUrlRefusedException ex) {
            return getDashInfoRefused(videoInfo, format, detail, probe);
        } catch (ArithmeticException | NumberFormatException | IllegalStateException ex) {
            try {
                return probe.getInTime(LiveHeadProbe.STAGE_SEGMENT, url, () -> mDashInfoApi.getDashInfoUrl(url), detail);
            } catch (ArithmeticException | NumberFormatException exc) {
                // Empty results received. Url isn't available or something like that
                return probe.getInTime(LiveHeadProbe.STAGE_SEGMENT_CONTENT, url, () -> mDashInfoApi.getDashInfoContent(url), detail);
            }
        }
    }

    /**
     * The format URLs are refused (see FormatUrlRefusedException): the SABR URL's head, and the answer is played from it alone. Before,
     * the head was asked again (the same 403), the answer was taken for one with nothing to play, and the next client's was fetched
     * (VISIONOS, 3-6 s more to start, a message, and 2 of 4 such streams not started in 15 s).
     *
     * @return null when the SABR URL doesn't tell it either: then as before
     */
    @Nullable
    private DashInfo getDashInfoRefused(VideoInfo videoInfo, AdaptiveVideoFormat audio, @Nullable String detail, LiveHeadProbe probe) {
        DashInfo info = getDashInfoSabr(videoInfo, audio, detail, probe);

        if (info != null) {
            Log.d(TAG, "Format URLs refused, played from the SABR URL");

            for (AdaptiveVideoFormat format : videoInfo.getAdaptiveFormats()) {
                format.clearUrl();
            }
        }

        return info;
    }

    /**
     * The SABR URL's head, waited for 7.5 s at most, a second try made alongside the first after 2.5 s (see LiveHeadProbe#getSabrHead):
     * each of the two waits is a "sabr head" stage, its detail what an unanswered try waited in and its server. Once the first try has
     * gone unanswered, the fetch's own second try isn't made (see getDashInfo).
     *
     * @param detail of the stages: {@link #DASH_INFO_RETRY} for the fetch's second try
     */
    @Nullable
    private DashInfo getDashInfoSabr(VideoInfo videoInfo, AdaptiveVideoFormat audio, @Nullable String detail, LiveHeadProbe probe) {
        String sabrUrl = videoInfo.getServerAbrStreamingUrl();
        String ustreamerConfig = videoInfo.getVideoPlaybackUstreamerConfig();
        MediaItemFormatInfo.ClientInfo client = videoInfo.getClient();

        if (sabrUrl == null || ustreamerConfig == null || client == null) {
            return null;
        }

        AdaptiveVideoFormat video = getSmallestVideo(videoInfo);
        SabrLiveHead head = probe.getSabrHead(sabrUrl, ustreamerConfig, videoInfo.getPoToken(), client, toSabrFormat(audio),
                video != null ? toSabrFormat(video) : null, detail);

        return head != null ? new DashInfoSabr(head) : null;
    }

    private static SabrLiveHead.Format toSabrFormat(AdaptiveVideoFormat format) {
        return new SabrLiveHead.Format(format.getITag(), Helpers.parseLong(format.getLastModified()), format.getXtags(), format.getBitrate());
    }

    private AdaptiveVideoFormat getSmallestAudio(VideoInfo videoInfo) {
        AdaptiveVideoFormat format = Helpers.findFirst(videoInfo.getAdaptiveFormats(),
                item -> MediaFormatUtils.isAudio(item.getMimeType())); // smallest format
        return format;
    }

    private AdaptiveVideoFormat getSmallestVideo(VideoInfo videoInfo) {
        AdaptiveVideoFormat format = Helpers.findLast(videoInfo.getAdaptiveFormats(),
                item -> MediaFormatUtils.isVideo(item.getMimeType())); // smallest format
        return format;
    }
    
    private AdaptiveVideoFormat getLargestVideo(VideoInfo videoInfo) {
        AdaptiveVideoFormat format = Helpers.findFirst(videoInfo.getAdaptiveFormats(),
                item -> MediaFormatUtils.isVideo(item.getMimeType())); // first is largest
        return format;
    }

    protected static MediaServiceData getData() {
        return MediaServiceData.instance();
    }
}
