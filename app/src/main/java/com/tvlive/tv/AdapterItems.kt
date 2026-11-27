package com.tvlive.tv

/** Common interface for any row item that has a display title. */
interface TitledItem {
    val title: String
}

/** A playable channel item used in Leanback rows. */
class ChannelItem(val channel: Channel)

/** A clickable action row item used in Leanback rows. */
class ActionItem(val type: String, override val title: String) : TitledItem {
    companion object {
        const val TYPE_RECHECK = "recheck"
        const val TYPE_UPLOAD = "upload"
        const val TYPE_LOCAL_FILES = "local_files"
        const val TYPE_CATEGORIES = "categories"
        const val TYPE_SETTINGS = "settings"
    }
}
