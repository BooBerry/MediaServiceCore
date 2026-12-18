package com.liskovsoft.mediaserviceinterfaces;

import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import io.reactivex.Observable;

import java.util.List;
import java.util.concurrent.Callable;

public interface SignInService {
    interface OnAccountChange {
        void onAccountChanged(Account account);
    }
    boolean isSigned();
    List<Account> getAccounts();
    Account getSelectedAccount();
    void addOnAccountChange(OnAccountChange listener);
    void selectAccount(Account account);
    void removeAccount(Account account);
    String printDebugInfo();

    /**
     * Runs the callable on this thread as the account, whichever is selected: the requests it makes on this thread are the
     * account's.
     * @param account null: signed out
     */
    <T> T callAs(Account account, Callable<T> callable) throws Exception;

    // RxJava interfaces
    /**
     * Trying to login using 2-factor authentication
     * @return user code, user should apply this code on service web page (e.g. <a href="https://yt.be/activate">https://yt.be/activate</a>)
     */
    Observable<String> signInObserve();

    /**
     * Signs the account in to the YouTube VR app as well, a sign-in of its own: the ANDROID_VR clients refuse the TV one's token, and
     * play the videos a bot check or an age check stops signed out with this one's. Kept with this account only: the VR clients go with
     * the sign-in of the account in use.
     * @return the user code, to enter on Google's device page (www.google.com/device). Completes once it's signed in; fails when the code
     * was entered for another Google account than the account's.
     */
    default Observable<String> vrSignInObserve(Account account) {
        return Observable.error(new UnsupportedOperationException("No VR sign-in"));
    }

    /**
     * Its VR sign-in (see vrSignInObserve) is forgotten: the ANDROID_VR clients go without the account again
     */
    default void removeVrSignIn(Account account) {
    }

    /**
     * Why the VR clients' authorization couldn't be made last, with the host, e.g. "AuthError: invalid_grant (www.youtube.com)" (the
     * sign-in was taken back, and is forgotten). Null when it could since.
     */
    default String getVrSignInError() {
        return null;
    }
}
