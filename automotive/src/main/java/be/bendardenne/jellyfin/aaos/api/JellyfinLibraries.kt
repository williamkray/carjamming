package be.bendardenne.jellyfin.aaos.api

import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userViewApi
import org.jellyfin.sdk.model.api.CollectionType

data class LibraryInfo(val id: String, val name: String, val type: CollectionType)

/** The account's Music and Books libraries. */
suspend fun loadLibraries(api: ApiClient): List<LibraryInfo> {
    val views = api.userViewApi.getUserViews(includeHidden = false).content.items
    return views.mapNotNull { view ->
        val type = view.collectionType
        if (type == CollectionType.MUSIC || type == CollectionType.BOOKS) {
            LibraryInfo(view.id.toString(), view.name.orEmpty(), type)
        } else {
            null
        }
    }
}
