package com.liskovsoft.youtubeapi.notifications

import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.NotificationState
import com.liskovsoft.youtubeapi.common.models.impl.NotificationStateImpl

internal object NotificationsServiceIntWrapper: NotificationsServiceInt() {
    override fun getItems(): MediaGroup? {
        return try {
            super.getItems()
        } catch (e: IllegalStateException) {
            // The inbox doesn't take the TV sign-in: the videos of the channels with the bell on All among the Subscriptions instead.
            // Not their RSS feeds, which fail most of the time. Its refusal isn't why they're empty: taken here, the reason told is the
            // fallback's own, or none (see RetrofitHelper#takeFailureReason). GBVGB0R9 #1, 835A3C7V #4, PHWFHRH5 #3-#4: no bell channel
            // on the account, and the empty section showed "HTTP 400 (www.youtube.com)", the users retrying 3-4 times a minute.
            RetrofitHelper.takeFailureReason()
            NotificationStorage.syncWithAccount()
            NotificationStorage.getChannels()?.takeIf { it.isNotEmpty() }?.let { NotificationFeed.getItems(it.toSet()) }
        }
    }

    override fun modifyNotification(notificationState: NotificationState?) {
        if (notificationState is NotificationStateImpl) {
            if (notificationState.index == NotificationStorage.STATE_ALL)
                NotificationStorage.addChannel(notificationState.channelId)
            else
                NotificationStorage.removeChannel(notificationState.channelId)
        }

        try {
            super.modifyNotification(notificationState)
        } catch (e: IllegalStateException) {
            // Notification cannot be modified
        }
    }
}
