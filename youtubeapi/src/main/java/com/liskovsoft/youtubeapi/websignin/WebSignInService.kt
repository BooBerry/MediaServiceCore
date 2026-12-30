package com.liskovsoft.youtubeapi.websignin

import com.google.gson.JsonObject
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount
import com.liskovsoft.mediaserviceinterfaces.oauth.Account
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.sharedutils.rx.RxHelper
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import io.reactivex.Observable
import java.io.File

/**
 * An account signed in on YouTube's website as well, for what YouTube has only there and in its phone apps (Hype, see HypeService): a TV
 * app's sign-in can't ask as another client. Optional, and of the account only. Everything else stays with the TV sign-in.
 */
object WebSignInService {
    private const val FILE_NAME = "web_sign_ins.json"

    // Out of Android's backup too
    private val store = WebSessionStore {
        GlobalPreferences.sInstance?.context?.let { File(it.noBackupFilesDir, FILE_NAME) }
    }

    @JvmStatic
    fun isSignedIn(account: Account?): Boolean = getSession(account) != null

    /**
     * Keeps the sign-in with the account, once YouTube says it's the account's own. Completes with nothing.
     */
    @JvmStatic
    fun signInObserve(account: Account, signIn: WebSignIn): Observable<Void> = RxHelper.fromRunnable {
        // As the TV sign-in asks (see AuthApiHelper). The website's channel switcher asks another way, and its answer has no email.
        val fields = JsonObject().apply {
            add("accountReadMask", JsonObject().apply {
                addProperty("returnOwner", true)
                addProperty("returnBrandAccounts", true)
                addProperty("returnPersonaAccounts", false)
            })
        }
        val accounts = WebRequests.post(signIn.session, null, AppClient.WEB, "account/accounts_list", fields)

        if (WebRequests.isLoggedOut(accounts)) {
            throw IllegalStateException(RetrofitHelper.withHost("YouTube didn't take the web sign-in", "www.youtube.com"))
        }

        WebAccountCheck.check(account.email, (account as? YouTubeAccount)?.channelName, getPageId(account), accounts)

        store.put(getKey(account), signIn.session)
    }

    /**
     * Forgotten on this device. Google keeps it in the account's list of devices until it's signed out there.
     */
    @JvmStatic
    fun signOut(account: Account?) {
        account?.let { store.remove(getKey(it)) }
    }

    internal fun getSession(account: Account?): WebSession? = account?.let { store.get(getKey(it)) }

    /**
     * Whose sign-in it is, not the name of the account's profile: restored accounts (see the app's backup) may have the names of others
     */
    private fun getKey(account: Account): String = getPageId(account) ?: ServiceHelper.removeDirectionMarks(account.email) ?: account.profileName

    internal fun getPageId(account: Account?): String? = (account as? YouTubeAccount)?.pageIdToken
}
