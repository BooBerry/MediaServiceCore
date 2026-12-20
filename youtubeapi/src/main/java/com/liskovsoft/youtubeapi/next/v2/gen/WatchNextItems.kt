package com.liskovsoft.youtubeapi.next.v2.gen

import com.liskovsoft.youtubeapi.browse.v2.gen.ChipItemWrapper
import com.liskovsoft.youtubeapi.browse.v2.gen.GridRenderer
import com.liskovsoft.youtubeapi.browse.v2.gen.SectionWrapper
import com.liskovsoft.youtubeapi.browse.v2.gen.Shelf
import com.liskovsoft.youtubeapi.common.models.gen.*

internal data class NextVideoItem(
    val item: Item?,
    val endpoint: Endpoint?
) {
    data class Item(val previewButtonRenderer: PreviewButtonRenderer?) {
        data class PreviewButtonRenderer(val thumbnail: ThumbnailItem?, val title: TextItem?, val byline: TextItem?)
    }

    data class Endpoint(val watchEndpoint: WatchEndpointItem?)
}

internal data class ShelfRenderer(
    val title: TextItem?,
    val content: Content?,
    val headerRenderer: HeaderRenderer?,
    val endpoint: NavigationEndpointItem?,
    val tvhtml5ShelfRendererType: String?,
    val icon: IconItem?
) {
    data class Content(
        val gridRenderer: GridRenderer?,
        val expandedShelfContentsRenderer: ExpandedShelfContentsRenderer?,
        val horizontalListRenderer: HorizontalListRenderer?
    ) {
        data class ExpandedShelfContentsRenderer(
            val items: List<ItemWrapper?>?
        )

        data class HorizontalListRenderer(
            val items: List<ItemWrapper?>?,
            val continuations: List<ContinuationItem?>?
        )
    }

    data class HeaderRenderer(
        val shelfHeaderRenderer: ShelfHeaderRenderer?,
        val chipCloudRenderer: ChipCloudRenderer?
    ) {
        data class ShelfHeaderRenderer(
                val title: TextItem?,
                val avatarLockup: AvatarLockup?,
                val buttons: List<ButtonContentWrapper?>?
        ) {
            data class AvatarLockup(
                val avatarLockupRenderer: AvatarLockupRenderer?
            ) {
                data class AvatarLockupRenderer(
                    val title: TextItem?
                )
            }
        }

        data class ChipCloudRenderer(
             val chips: List<ChipItemWrapper?>?
        )
    }
}

internal data class GridContinuationWrapper(
    val items: List<ItemWrapper?>?,
    val contents: List<ItemWrapper?>?, // TV
    val continuations: List<ContinuationItem?>?
)

internal data class TvSurfaceContentContinuation(
    val content: Content?
) {
    data class Content(
        val gridRenderer: GridContinuationWrapper?,
        val sectionListRenderer: SectionListContinuation?
    )
}

internal data class SectionListContinuation(
    val contents: List<Shelf?>?,
    val continuations: List<ContinuationItem?>?
)

internal data class ContinuationItem(
    val reloadContinuationData: ReloadContinuationData?,
    val nextContinuationData: NextContinuationData?,
    val nextRadioContinuationData: NextContinuationData?,
    val invalidationContinuationData: LiveChatContinuationData?, // live chats
    val timedContinuationData: LiveChatContinuationData? // live chats
) {
    data class ReloadContinuationData(
            val continuation: String?
    )

    data class NextContinuationData(
            val continuation: String?,
            val label: TextItem?
    )

    data class LiveChatContinuationData(
            val timeoutMs: Int?,
            val continuation: String?
    )
}

internal data class VideoOwnerItem(
    val thumbnail: ThumbnailItem?,
    val title: TextItem?,
    val subscribed: Boolean?,
    val subscriberCountText: TextItem?,
    val subscriptionButton: SubscriptionButton?,
    val subscribeButton: SubscribeButton?,
    val navigationEndpoint: NavigationEndpointItem?
) {
    data class SubscriptionButton(
            val subscribed: Boolean?
    )

    data class SubscribeButton(
            val subscribeButtonRenderer: SubscribeButtonRenderer?
    )
}

internal data class VideoMetadataRenderer(
    val owner: Owner?,
    val title: TextItem?,
    val byline: TextItem?,
    val albumName: TextItem?,
    val videoId: String?,
    val description: TextItem?,
    val publishedTimeText: TextItem?,
    val publishedTime: TextItem?,
    val dateText: TextItem?,
    val viewCountText: TextItem?,
    val shortViewCountText: TextItem?,
    val viewCount: ViewCount?,
    val likeStatus: String?,
    val likeButton: LikeButton?,
    val badges: List<Badge?>?,
    val thumbnailOverlays: List<ThumbnailOverlayItem?>?
) {
    data class Owner(
            val videoOwnerRenderer: VideoOwnerItem?
    )

    data class ViewCount(
            val videoViewCountRenderer: VideoViewCountRenderer?
    ) {
        data class VideoViewCountRenderer(
                val viewCount: TextItem?,
                val shortViewCount: TextItem?,
                val isLive: Boolean?
        )
    }

    data class LikeButton(
            val likeButtonRenderer: LikeButtonRenderer?
    )

    data class Badge(
            val upcomingEventBadge: UpcomingEventBadge?,
            val metadataBadgeRenderer: MetadataBadgeRenderer? // e.g. "Members only"
    ) {
        data class UpcomingEventBadge(
                val label: TextItem?
        )

        data class MetadataBadgeRenderer(
                val label: String?,
                val style: String?
        )
    }
}

internal data class LikeButtonRenderer(
    val likeStatus: String?,
    val likeCount: Int?,
    val likeCountText: TextItem?
)

internal data class ButtonStateItem(
    val subscribeButton: SubscribeButton?,
    val likeButton: LikeButton?,
    val dislikeButton: DislikeButton?,
    val channelButton: ChannelButton?,
    val buttons: List<GenericButton?>?
) {
    data class SubscribeButton(
            val toggleButtonRenderer: ToggleButtonRenderer?
    )

    data class LikeButton(
            val toggleButtonRenderer: ToggleButtonRenderer?
    )

    data class DislikeButton(
            val toggleButtonRenderer: ToggleButtonRenderer?
    )

    data class ChannelButton(
            val videoOwnerRenderer: VideoOwnerItem?
    )

    data class GenericButton(
            val type: String?,
            val button: ButtonContentWrapper?
    )
}

internal data class PlaylistInfo(
    val title: String?,
    val currentIndex: Int?,
    val playlistId: String?,
    val totalVideos: Int?,
    val ownerName: TextItem?,
    val isEditable: Boolean?
)

//////////

internal data class EngagementPanel(
    val engagementPanelSectionListRenderer: EngagementPanelSectionListRenderer?
) {
    data class EngagementPanelSectionListRenderer(
        val panelIdentifier: String?,
        val header: Header?,
        val content: Content?,
        val identifier: Identifier?
    ) {
        data class Header(
            val engagementPanelTitleHeaderRenderer: EngagementPanelTitleHeaderRenderer?,
            val overlayPanelHeaderRenderer: OverlayPanelHeaderRenderer?
        )
        data class Content(
            val structuredDescriptionContentRenderer: StructuredDescriptionContentRenderer?,
            val macroMarkersListRenderer: MacroMarkersListRenderer?,
            val sectionListRenderer: SectionListRenderer?,
            val listViewModel: ListViewModel?,
            val itemSectionRenderer: ItemSectionRenderer?,
            val aboutChannelViewModel: AboutChannelViewModel? = null
        ) {
            /**
             * The panel of a channel's description, of its page: the whole description and its info ("Joined Jun 24, 2019", "230
             * videos"). Plain strings in it, kept as Any: a page isn't lost if one ever comes as an object (e.g. {"content": ...}).
             */
            data class AboutChannelViewModel(
                val description: Any?,
                val infoRows: Any? // FIX: read loosely (see BrowseHelper.getInfo): a list typed lost the whole page to another shape of it
            )
            /**
             * The buttons of a collaborator's panel: its subscribe button, then "Go to channel"
             */
            data class ItemSectionRenderer(
                val contents: List<Item?>?
            ) {
                data class Item(
                    val subscribeButtonRenderer: SubscribeButtonRenderer?
                )
            }
            data class StructuredDescriptionContentRenderer(
                 val items: List<Item?>?
            ) {
                data class Item(
                    val videoDescriptionHeaderRenderer: VideoDescriptionHeaderRenderer?,
                    val expandableVideoDescriptionBodyRenderer: ExpandableVideoDescriptionBodyRenderer?,
                    val howThisWasMadeSectionViewModel: HowThisWasMadeSectionViewModel?
                )
            }
            data class MacroMarkersListRenderer(
                val contents: List<ChapterItemWrapper?>
            )
            data class SectionListRenderer(
                val contents: List<SectionWrapper?>?
            )
        }
        data class Identifier(
            val tag: String?
        )
    }
}

internal data class VideoDescriptionHeaderRenderer(
    val title: TextItem?,
    val channel: TextItem?,
    val views: TextItem?,
    val publishDate: TextItem,
    val channelNavigationEndpoint: NavigationEndpointItem?,
    val factoid: List<Factoid?>?
)

internal data class ExpandableVideoDescriptionBodyRenderer(
    val descriptionBodyText: TextItem?,
    val label: TextItem?
)

/**
 * "How this was made" of the description, in the language of the app: e.g. "Made with AI" over "Sounds or visuals were altered or
 * fully generated.", or "Auto-dubbed" over "Audio tracks for some languages were automatically generated."
 */
internal data class HowThisWasMadeSectionViewModel(
    val sectionTitle: TextItem?,
    val bodyHeader: TextItem?,
    val bodyText: TextItem?
)

internal data class Factoid(
    val factoidRenderer: FactoidRenderer?
) {
    data class FactoidRenderer(
        val value: TextItem?,
        val label: TextItem?,
        val accessibilityText: String?
    )
}

internal data class Menu(
    val sortFilterSubMenuRenderer: SortFilterSubMenuRenderer?
) {
    data class SortFilterSubMenuRenderer(
        val subMenuItems: List<SubMenuItem>
    )
}

internal data class SubMenuItem(
    val continuation: ContinuationItem?
)

///////// Chapters V1

internal data class ChapterItem(
    val chapterRenderer: ChapterRenderer?
)

internal data class ChapterRenderer(
    val title: TextItem?,
    val timeRangeStartMillis: Long?,
    val thumbnail: ThumbnailItem?
)

///////// Chapters V2

internal data class ChapterItemWrapper(
    val chapterRenderer: ChapterRenderer?,
    val macroMarkersListItemRenderer: MacroMarkersListItemRenderer?,

    // Chapters V3
    val title: TextItem?,
    val startMillis: String?,
    val durationMillis: String?,
    val thumbnailDetails: ThumbnailItem?,

    // A part of the most replayed graph (MARKER_TYPE_HEATMAP): how much it's watched again, from 0 to 1
    val intensityScoreNormalized: Double?
)

internal data class MacroMarkersListItemRenderer(
    val title: TextItem?,
    val timeDescription: TextItem?,
    val thumbnail: ThumbnailItem?,
    val onTap: TapItem?
)

internal data class TapItem(
    val watchEndpoint: WatchEndpointItem?
)

///////// Chapters V3

internal data class Marker(
    val title: TextItem?,
    val startMillis: String?,
    val durationMillis: String?,
    val thumbnailDetails: ThumbnailItem?
)

//////////

internal data class NextVideoRenderer(
    val maybeHistoryEndpointRenderer: NextVideoItem?,
    val autoplayEndpointRenderer: NextVideoItem?,
    val autoplayVideoWrapperRenderer: AutoplayVideoWrapperRenderer?
) {
    data class AutoplayVideoWrapperRenderer(
        val primaryEndpointRenderer: PrimaryEndpointRenderer?
    ) {
        data class PrimaryEndpointRenderer(
            val autoplayEndpointRenderer: NextVideoItem?
        )
    }
}