package com.tvlive.tv

import android.os.Parcel
import android.os.Parcelable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class Channel(
    val id: String,
    val name: String,
    val url: String,
    val groupTitle: String? = null,
    val tvgId: String? = null,
    val tvgLogo: String? = null,
    val source: String = "",
    val localLogoPath: String? = null,
    val userAgent: String? = null,
    val referrer: String? = null
) : Parcelable {

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(id)
        parcel.writeString(name)
        parcel.writeString(url)
        parcel.writeString(groupTitle)
        parcel.writeString(tvgId)
        parcel.writeString(tvgLogo)
        parcel.writeString(source)
        parcel.writeString(localLogoPath)
        parcel.writeString(userAgent)
        parcel.writeString(referrer)
    }

    override fun describeContents(): Int = 0

    constructor(parcel: Parcel) : this(
        id = parcel.readString() ?: "",
        name = parcel.readString() ?: "",
        url = parcel.readString() ?: "",
        groupTitle = parcel.readString(),
        tvgId = parcel.readString(),
        tvgLogo = parcel.readString(),
        source = parcel.readString() ?: "",
        localLogoPath = parcel.readString(),
        userAgent = parcel.readString(),
        referrer = parcel.readString()
    )

    companion object {
        @JvmField
        val CREATOR = object : Parcelable.Creator<Channel> {
            override fun createFromParcel(source: Parcel): Channel = Channel(source)
            override fun newArray(size: Int): Array<Channel?> = arrayOfNulls(size)
        }

        fun normalizeUrl(url: String): String {
            val trimmed = url.trim()
            return trimmed.toHttpUrlOrNull()?.toString() ?: trimmed
        }

        fun identityKey(channel: Channel): String =
            channel.tvgId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                ?: normalizeUrl(channel.url)
    }
}

data class Playlist(
    val name: String,
    val channels: List<Channel>
) {
    val size: Int get() = channels.size
}
