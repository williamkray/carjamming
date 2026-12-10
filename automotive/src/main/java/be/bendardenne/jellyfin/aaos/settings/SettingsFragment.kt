package be.bendardenne.jellyfin.aaos.settings

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.concurrent.futures.await
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import be.bendardenne.jellyfin.aaos.JellyfinMediaLibrarySessionCallback.Companion.LOGOUT_COMMAND
import be.bendardenne.jellyfin.aaos.JellyfinMusicService
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import kotlinx.coroutines.launch
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import be.bendardenne.jellyfin.aaos.R
import be.bendardenne.jellyfin.aaos.ServerType
import be.bendardenne.jellyfin.aaos.libraryEnabledKey
import be.bendardenne.jellyfin.aaos.signin.SignInActivity
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import org.jellyfin.sdk.model.api.CollectionType

@AndroidEntryPoint
class SettingsFragment : PreferenceFragmentCompat() {

    private lateinit var viewModel: SettingsFragmentViewModel

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences, rootKey)

        viewModel = ViewModelProvider(this)[SettingsFragmentViewModel::class.java]
        val version = findPreference<Preference>("version")
        version?.summary = viewModel.versionString()

        findPreference<Preference>("server_url")?.summary =
            "${viewModel.serverUrl()} (${viewModel.serverType()})"

        findPreference<Preference>("username")?.summary = viewModel.username()

        val uploadLogs = findPreference<Preference>("upload_logs")
        uploadLogs?.isVisible = viewModel.serverType() == ServerType.JELLYFIN
        uploadLogs?.onPreferenceClickListener = Preference.OnPreferenceClickListener {
            viewModel.sendLogs()
            true
        }

        val librariesStatus = findPreference<Preference>("libraries_status")!!
        if (viewModel.serverType() == ServerType.JELLYFIN) {
            librariesStatus.onPreferenceClickListener = Preference.OnPreferenceClickListener {
                if (viewModel.libraries.value is LibrariesState.Error) viewModel.refreshLibraries()
                true
            }
            viewModel.refreshLibraries()
        } else {
            findPreference<PreferenceCategory>("libraries")!!.isVisible = false
        }

        val logout = findPreference<Preference>("logout")
        logout?.onPreferenceClickListener = Preference.OnPreferenceClickListener {
            logout()
            true
        }
    }

    private fun showLibraries(state: LibrariesState) {
        val category = findPreference<PreferenceCategory>("libraries")!!
        val status = findPreference<Preference>("libraries_status")!!
        status.isVisible = state !is LibrariesState.Loaded
        status.setTitle(
            if (state is LibrariesState.Error) R.string.libraries_error else R.string.libraries_loading
        )

        category.removeAll()
        category.addPreference(status)
        if (state is LibrariesState.Loaded) {
            state.libraries.filter { it.type == CollectionType.MUSIC }.forEach { library ->
                category.addPreference(SwitchPreferenceCompat(requireContext()).apply {
                    key = libraryEnabledKey(library.id)
                    title = library.name
                    setDefaultValue(true)
                })
            }
        }
    }

    private fun logout() {
        val appContext = requireContext().applicationContext
        val token = SessionToken(appContext, ComponentName(appContext, JellyfinMusicService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()

        lifecycleScope.launch {
            try {
                val controller = future.await()
                // Stops playback and clears the play queue.
                controller.sendCustomCommand(SessionCommand(LOGOUT_COMMAND, Bundle()), Bundle()).await()
                controller.release()
            } catch (e: Exception) {
                Log.w(LOG_MARKER, "Failed to stop playback on logout", e)
            }
            viewModel.logout()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        if (viewModel.serverType() == ServerType.JELLYFIN) {
            viewModel.libraries.observe(viewLifecycleOwner, ::showLibraries)
        }

        viewModel.logUploadStatus.observe(viewLifecycleOwner) { status ->
            Snackbar.make(view, status, Snackbar.LENGTH_LONG).show()
        }

        viewModel.logoutStatus.observe(viewLifecycleOwner) { loggedOut ->
            if (loggedOut) {
                Snackbar.make(view, R.string.logged_out, Snackbar.LENGTH_LONG).show()
                val intent = Intent(requireContext(), SignInActivity::class.java)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                requireContext().startActivity(intent)
                requireActivity().finish()
            }
        }
    }
}
