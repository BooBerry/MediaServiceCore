package com.liskovsoft.youtubeapi.playlistgroups

import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup
import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup.Item
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.sharedutils.helpers.Helpers
import com.liskovsoft.sharedutils.rx.RxHelper
import com.liskovsoft.youtubeapi.channelgroups.models.ItemGroupImpl
import com.liskovsoft.youtubeapi.service.internal.MediaServicePrefs
import io.reactivex.disposables.Disposable

internal object PlaylistGroupServiceImpl : MediaServicePrefs.ProfileChangeListener {
    const val PLAYLIST_GROUP_DATA = "playlist_group_data"
    private lateinit var mPlaylists: MutableList<ItemGroup>
    private var mPersistAction: Disposable? = null
    /**
     * One write of the playlists at a time (see persistDataReal), apart from the lock of the playlists
     */
    private val mWriteLock = Any()
    @JvmField
    var cachedItem: MediaItem? = null
    /**
     * A playlist kept on this device by an id from before its id came from its title: a number or 12 random characters
     * (see ServiceHelper.generateRandomId). A YouTube playlist's (a copy of one was keyed by it) never is: it's longer, e.g. PL
     * and 16 or 32 characters, or WL and LL.
     */
    private val RANDOM_ID = Regex("[A-Za-z0-9]{12}|[0-9]+")

    init {
        MediaServicePrefs.addListener(this)
        restoreData()
    }

    override fun onProfileChanged() {
        restoreData()
    }

    /**
     * Each read and edit of the playlists holds the lock of this object, as restoreData and persistDataReal's read do: they're read on
     * background threads (the playlists' list, a video's playlists, their titles) while a video added to one moves it to the top, and
     * the list changed under a reader that went through it (see ChannelGroupServiceImpl.getChannelGroups). A block on the object, not
     * the Synchronized annotation: a JvmStatic function of an object is a static method, and the annotation would lock the class.
     */
    @JvmStatic
    fun addPlaylistGroup(group: ItemGroup?) {
        if (group == null)
            return

        synchronized(PlaylistGroupServiceImpl) {
            // Move to the top
            (group as ItemGroupImpl).onChange = { persistData() }
            mPlaylists.remove(group)
            mPlaylists.add(0, group)
        }

        persistData()
    }

    @JvmStatic
    fun removePlaylistGroup(group: ItemGroup) {
        synchronized(PlaylistGroupServiceImpl) {
            mPlaylists.remove(group)
        }

        persistData()
    }

    @JvmStatic
    fun removePlaylistGroup(id: String?) {
        if (id == null)
            return

        val result = synchronized(PlaylistGroupServiceImpl) { Helpers.removeIf(mPlaylists) { ItemGroupImpl.hasId(it, id) } }
        if (!result.isNullOrEmpty()) {
            persistData()
        }
    }

    /**
     * The id stays: what refers to the playlist keeps finding it
     */
    @JvmStatic
    fun renamePlaylistGroup(itemGroup: ItemGroup, title: String) {
        addPlaylistGroup(ItemGroupImpl(itemGroup.id, title, itemGroup.iconUrl, itemGroup.items, aliases = ItemGroupImpl.aliasesOf(itemGroup)))
    }

    @JvmStatic
    fun createPlaylistGroup(title: String, iconUrl: String?, items: List<Item>): ItemGroup {
        // From the title, not random: the same group made on two devices of one account has one id
        return ItemGroupImpl(id = ItemGroupImpl.playlistGroupId(title, ::findPlaylistGroup), title = title, iconUrl = iconUrl,
            items = items.toMutableList())
    }

    /**
     * A copy (see addPlaylistGroup)
     */
    @JvmStatic
    fun getPlaylistGroups(): List<ItemGroup> {
        return synchronized(PlaylistGroupServiceImpl) { ArrayList(mPlaylists) }
    }

    @JvmStatic
    fun findPlaylistGroup(id: String?): ItemGroup? {
        if (id == null)
            return null

        // Else by an id the playlist had before its id came from its title: a reference made before, here or on another device
        return synchronized(PlaylistGroupServiceImpl) {
            mPlaylists.firstOrNull { it.id == id } ?: mPlaylists.firstOrNull { ItemGroupImpl.hasId(it, id) }
        }
    }

    private fun restoreData() {
        val data = MediaServicePrefs.getProfileData(PLAYLIST_GROUP_DATA)
        restoreData(data)
    }

    /**
     * A playlist kept on this device by a random id gets its title's (see ItemGroupImpl.normalized): the same playlist on two
     * devices of an account has one id, so what refers to it, synced from the other device, finds it. A copy of a YouTube
     * playlist, kept by its YouTube id before, is a playlist of this device (see separated).
     */
    @Synchronized
    private fun restoreData(data: String?) {
        val split = Helpers.splitData(data)
        val (groups, separated) = separated(Helpers.parseList(split, 0, ItemGroupImpl::fromString))
        val (playlists, changed) = ItemGroupImpl.normalized(groups,
            { !RANDOM_ID.matches(it.id.orEmpty()) }) { title, groupOf -> ItemGroupImpl.playlistGroupId(title, groupOf) }

        mPlaylists = playlists
        mPlaylists.forEach {
            it as ItemGroupImpl
            it.onChange = { persistData() }
        }

        if (changed || separated) {
            persistData()
        }
    }

    /**
     * The copies of YouTube playlists, made by the app before (of one created, imported, copied to YouTube or saved in the app, or a
     * video was added to), keyed by the YouTube ids: playlists of this device of their own, apart from the YouTube ones. Edits made
     * elsewhere never reached them, so they're kept as they are, under ids of their own (see ItemGroupImpl.playlistCopyId): a
     * YouTube playlist's id never finds one, and two of one title stay two. Without YouTube's video count.
     * @return the groups, and whether any changed
     */
    private fun separated(groups: List<ItemGroup>): Pair<List<ItemGroup>, Boolean> {
        var changed = false

        val result = groups.map { group ->
            val id = group.id

            if (id == null || RANDOM_ID.matches(id) || ItemGroupImpl.isTitleId(id)) {
                group
            } else {
                changed = true
                ItemGroupImpl(ItemGroupImpl.playlistCopyId(id), group.title, group.iconUrl, group.items.toMutableList(),
                    aliases = ItemGroupImpl.aliasesOf(group))
            }
        }

        return Pair(result, changed)
    }

    /**
     * The groups were changed by another device (see ServiceProfileData): taken, and saved again
     */
    fun onDataSynced(data: String?) {
        restoreData(data)
        persistData()
    }

    private fun persistData() {
        RxHelper.disposeActions(mPersistAction)
        mPersistAction = RxHelper.runAsync(::persistDataReal)
    }

    // One write at a time, each taking the groups as they are when it starts: the one that runs last writes the newest. The file is
    // written outside the lock of the playlists (see addPlaylistGroup): a lookup on the main thread doesn't wait for the disk.
    private fun persistDataReal() {
        synchronized(mWriteLock) {
            val data = synchronized(PlaylistGroupServiceImpl) { Helpers.mergeData(mPlaylists) }
            MediaServicePrefs.setProfileData(PLAYLIST_GROUP_DATA, data)
        }
    }
}