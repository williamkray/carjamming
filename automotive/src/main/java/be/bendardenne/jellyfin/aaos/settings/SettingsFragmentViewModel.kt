package be.bendardenne.jellyfin.aaos.settings

import android.util.Log
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.bendardenne.jellyfin.aaos.JellyfinAccountManager
import be.bendardenne.jellyfin.aaos.ServerType
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import be.bendardenne.jellyfin.aaos.api.LibraryInfo
import be.bendardenne.jellyfin.aaos.api.loadLibraries
import be.bendardenne.jellyfin.aaos.auth
import com.google.common.base.Strings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.api.client.extensions.systemApi
import java.io.BufferedReader
import java.util.concurrent.TimeUnit
import javax.inject.Inject

sealed interface LibrariesState {
    data object Loading : LibrariesState
    data object Error : LibrariesState
    data class Loaded(val libraries: List<LibraryInfo>) : LibrariesState
}

@HiltViewModel
class SettingsFragmentViewModel
@Inject constructor(private val accountManager: JellyfinAccountManager) : ViewModel() {

    @Inject
    lateinit var jellyfin: Jellyfin

    val logUploadStatus = MutableLiveData<String>()

    val logoutStatus = MutableLiveData<Boolean>()

    val libraries = MutableLiveData<LibrariesState>(LibrariesState.Loading)

    fun serverUrl(): String? = accountManager.server

    fun username(): String? = accountManager.username

    fun serverType(): ServerType = accountManager.serverType

    fun versionString(): CharSequence = when (serverType()) {
        ServerType.JELLYFIN ->
            "${jellyfin.clientInfo?.name}: ${jellyfin.clientInfo?.version}, Jellyfin API: ${Jellyfin.apiVersion}"

        ServerType.SUBSONIC ->
            "${jellyfin.clientInfo?.name}: ${jellyfin.clientInfo?.version}"
    }

    fun refreshLibraries() {
        libraries.value = LibrariesState.Loading
        viewModelScope.launch {
            libraries.value = try {
                val loaded = withContext(Dispatchers.IO) {
                    val api = jellyfin.createApi()
                    api.auth(accountManager)
                    loadLibraries(api)
                }
                LibrariesState.Loaded(loaded)
            } catch (e: Exception) {
                Log.w(LOG_MARKER, "Could not load the libraries", e)
                LibrariesState.Error
            }
        }
    }

    fun sendLogs() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                logUploadStatus.postValue("Uploading...")

                val api = jellyfin.createApi()
                api.auth(accountManager)


                val process = try {
                    Runtime.getRuntime().exec("logcat -t 500 -s $LOG_MARKER").also {
                        it.waitFor(10, TimeUnit.SECONDS)
                    }
                } catch (e: Exception) {
                    logUploadStatus.postValue(e.message)
                    return@withContext
                }

                val stderr = process.errorStream.bufferedReader().use(BufferedReader::readText)
                if (!Strings.isNullOrEmpty(stderr)) {
                    logUploadStatus.postValue(stderr)
                    return@withContext
                }

                val content = process.inputStream.bufferedReader().use(BufferedReader::readText)
                val response = api.systemApi.logFile(content)

                logUploadStatus.postValue("Uploaded ${response.content.fileName}")
            }

        }
    }

    fun logout() {
        accountManager.deleteAccount()
        logoutStatus.postValue(true)
    }
}