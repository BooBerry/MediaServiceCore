package com.liskovsoft.googlecommon.common.helpers;

import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.okhttp.CallConnection;
import com.liskovsoft.sharedutils.okhttp.RequestScope;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import retrofit2.Call;
import retrofit2.Response;

/**
 * A request a start waits for, asked again alongside when it isn't answered in {@link #ALONE_MS}, on a connection of its own (see
 * RetrofitHelper#createOnNewConnections): the first answer of the two is taken. Of 5,131 /player requests in the submissions to
 * 2026-12-31, half were answered in 0.23 s and 98.4 % in 2 s; 17 took 10 s or more, and one got no answer in its one try of 20 s
 * (NN79NGR2 #1), the app's wait for the video.<br/>
 * The first is made on the caller's thread, as RetrofitHelper#getAuthResponse makes it: what it leaves for the thread (why nothing came,
 * its host) is as before, and the second's answer, when it's taken, leaves its own. The caller's cancel (see RequestScope) ends both.
 */
public final class HedgedResponse<T> {
    private static final String TAG = HedgedResponse.class.getSimpleName();
    /**
     * The first has this long alone
     */
    static final long ALONE_MS = 2_000;
    /**
     * Since it was made, the second is waited for this long once the first failed
     */
    static final long SECOND_MS = 8_000;
    private static final ExecutorService sExecutor = Executors.newCachedThreadPool(runnable -> newThread(runnable, "HedgedResponse"));
    private static final ScheduledThreadPoolExecutor sTimer =
            new ScheduledThreadPoolExecutor(1, runnable -> newThread(runnable, "HedgedResponseTimer"));
    private final Call<T> mFirst;
    @Nullable
    private final CallMaker<T> mMaker;
    private final boolean mIsAuth;
    private final CallConnection mFirstConnection = new CallConnection();
    private final CallConnection mSecondConnection = new CallConnection();
    /**
     * On the thread that asks again, once the second is being made
     */
    @Nullable
    private volatile Runnable mOnAskedAgain;
    // Guarded by this, all below
    /**
     * The first answered, or the wait for the second is over: a second made now isn't wanted
     */
    private boolean mIsDone;
    /**
     * Null for not asked again
     */
    @Nullable
    private Call<T> mSecond;
    private long mSecondStartMs;
    private boolean mIsSecondEnded;
    @Nullable
    private Response<T> mSecondResponse;
    private boolean mIsSecondTaken;
    private boolean mIsAnswered;
    private boolean mIsCancelled;

    static {
        // A request answered in time leaves nothing waiting
        sTimer.setRemoveOnCancelPolicy(true);
    }

    public interface CallMaker<T> {
        /**
         * The same request again, on a connection of its own. On a background thread.
         */
        Call<T> make();
    }

    /**
     * @param maker null for a request that isn't asked again
     * @param auth it may go with the account (see RetrofitHelper#getAuthResponse)
     */
    public HedgedResponse(Call<T> first, @Nullable CallMaker<T> maker, boolean auth) {
        mFirst = first;
        mMaker = maker;
        mIsAuth = auth;
    }

    private static Thread newThread(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);

        return thread;
    }

    public void setOnAskedAgain(@Nullable Runnable onAskedAgain) {
        mOnAskedAgain = onAskedAgain;
    }

    /**
     * Once, as RetrofitHelper#getAuthResponse: null when the server is down, and it throws what that throws
     */
    @Nullable
    public Response<T> get() {
        // The thread's own (another account's, see RetrofitOkHttpHelper#callWithAuthHeaders): the second runs on another one
        Map<String, String> authHeaders = RetrofitOkHttpHelper.getThreadAuthHeaders();
        RequestScope scope = RequestScope.current();
        Runnable onCancel = this::cancel;
        ScheduledFuture<?> timer = mMaker != null
                ? sTimer.schedule(() -> sExecutor.execute(() -> askAgain(authHeaders)), ALONE_MS, TimeUnit.MILLISECONDS) : null;

        if (scope != null) {
            scope.addOnCancel(onCancel);
        }

        Response<T> response = null;
        RuntimeException failure = null;

        try {
            CallConnection previous = mFirstConnection.enter();

            try {
                response = RetrofitHelper.getAuthResponse(mFirst, mIsAuth);
            } catch (RuntimeException e) {
                failure = e;
            } finally {
                mFirstConnection.exit(previous);
            }

            if (timer != null) {
                timer.cancel(false);
            }

            if (response == null) {
                Response<T> second = awaitSecond();

                if (second != null) {
                    // What the first left for this thread is of a request nobody waits for any more
                    RetrofitHelper.noteAnswer(second);

                    return second;
                }

                if (failure != null) {
                    throw failure;
                }
            }

            return response;
        } finally {
            finish(response != null);

            if (scope != null) {
                scope.removeOnCancel(onCancel);
            }
        }
    }

    private void askAgain(@Nullable Map<String, String> authHeaders) {
        Response<T> response = null;
        CallConnection previous = mSecondConnection.enter();

        try {
            Call<T> second = mMaker.make();

            synchronized (this) {
                if (mIsDone || mIsCancelled) {
                    return;
                }

                mSecond = second;
                mSecondStartMs = SystemClock.elapsedRealtime();
            }

            Log.d(TAG, "No answer in %s ms (%s): asked again", ALONE_MS, mFirstConnection.describe());
            Runnable onAskedAgain = mOnAskedAgain;

            if (onAskedAgain != null) {
                onAskedAgain.run();
            }

            response = authHeaders != null
                    ? RetrofitOkHttpHelper.callWithAuthHeaders(authHeaders, () -> RetrofitHelper.getAuthResponse(second, mIsAuth))
                    : RetrofitHelper.getAuthResponse(second, mIsAuth);
        } catch (Exception e) { // the first goes on, its own failure is the one told
            Log.e(TAG, "Asked again, failed: %s", e.getMessage());
        } finally {
            mSecondConnection.exit(previous);

            if (onSecondEnded(response)) {
                // Its thread waits for it: it takes the second's answer once its call ends
                mFirst.cancel();
            }
        }
    }

    /**
     * @return the first isn't waited for any more. An answer that the server failed (e.g. HTTP 503) leaves it its time.
     */
    private synchronized boolean onSecondEnded(@Nullable Response<T> response) {
        mIsSecondEnded = true;
        mSecondResponse = mIsDone || mIsCancelled ? null : response;
        notifyAll();

        return mSecondResponse != null && mSecondResponse.code() < 500;
    }

    /**
     * The first got no answer: the second's, null for none (not asked again, failed too, cancelled, or not in its time)
     */
    @Nullable
    private synchronized Response<T> awaitSecond() {
        if (mSecond == null) {
            return null;
        }

        long untilMs = mSecondStartMs + SECOND_MS;

        while (!mIsSecondEnded && !mIsCancelled) {
            long leftMs = untilMs - SystemClock.elapsedRealtime();

            if (leftMs <= 0) {
                break;
            }

            try {
                wait(leftMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        mIsSecondTaken = mSecondResponse != null && !mIsCancelled;
        mIsAnswered = mIsSecondTaken;

        return mIsSecondTaken ? mSecondResponse : null;
    }

    private void finish(boolean isFirstAnswered) {
        Call<T> second;

        synchronized (this) {
            mIsDone = true;
            mIsAnswered = mIsAnswered || isFirstAnswered;
            second = mIsSecondEnded ? null : mSecond;
        }

        if (second != null) {
            second.cancel();
        }
    }

    /**
     * The caller's task was cancelled: its first call is by its scope
     */
    private void cancel() {
        Call<T> second;

        synchronized (this) {
            mIsCancelled = true;
            second = mSecond;
            notifyAll();
        }

        if (second != null) {
            second.cancel();
        }
    }

    public synchronized boolean isAnswered() {
        return mIsAnswered;
    }

    public synchronized boolean isAskedAgain() {
        return mSecond != null;
    }

    /**
     * What it went on so far, e.g. "connection idle 79 s", "connection idle 79 s, asked again after 2000 ms on new connection, which
     * answered". Any thread.
     */
    @NonNull
    public synchronized String describe() {
        String first = mFirstConnection.describe();

        return mSecond == null ? first : first + ", asked again after " + ALONE_MS + " ms on " + mSecondConnection.describe()
                + (mIsSecondTaken ? ", which answered" : "");
    }
}
