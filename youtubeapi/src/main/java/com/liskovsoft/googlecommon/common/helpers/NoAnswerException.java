package com.liskovsoft.googlecommon.common.helpers;

/**
 * A request that got nothing to read: its message says why and from where (see RetrofitHelper#takeNoAnswerReason), e.g. "HTTP 429
 * (www.youtube.com)", "refused (www.youtube.com)". Told apart from a parse's failure, which is the app's: the user is told this one
 * names the network or the server (electriceel#157).
 */
public class NoAnswerException extends IllegalStateException {
    public NoAnswerException(String reason) {
        super(reason);
    }
}
