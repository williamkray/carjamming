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
import androidx.preference.DropDownPreference
import be.bendardenne.jellyfin.aaos.JellyfinMediaLibrarySessionCallback.Companion.LOGOUT_COMMAND
import be.bendardenne.jellyfin.aaos.JellyfinMusicService
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import kotlinx.coroutines.launch
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import be.bendardenne.jellyfin.aaos.LibraryMode
import be.bendardenne.jellyfin.aaos.R
import be.bendardenne.jellyfin.aaos.ServerType
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_TAB_LABELS
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_TABS
import be.bendardenne.jellyfin.aaos.parseLibraryTab
import androidx.preference.SwitchPreferenceCompat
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

        val librariesStatus = findPreference<Preference>("tab_libraries_status")!!
        if (viewModel.serverType() == ServerType.JELLYFIN) {
            librariesStatus.onPreferenceClickListener = Preference.OnPreferenceClickListener {
                if (viewModel.libraries.value is LibrariesState.Error) viewModel.refreshLibraries()
                true
            }
            PREF_TABS.forEachIndexed { i, key ->
                findPreference<DropDownPreference>(key)!!.setOnPreferenceChangeListener { _, value ->
                    saveTabLabel(i, value as String)
                    true
                }
            }
            viewModel.refreshLibraries()
        } else {
            librariesStatus.isVisible = false
            findPreference<PreferenceCategory>("libraries")!!.isVisible = false
        }

        val logout = findPreference<Preference>("logout")
        logout?.onPreferenceClickListener = Preference.OnPreferenceClickListener {
            logout()
            true
        }
    }

    private fun saveTabLabel(tab: Int, value: String) {
        val libraries = (viewModel.libraries.value as? LibrariesState.Loaded)?.libraries.orEmpty()
        val editor = preferenceManager.sharedPreferences!!.edit()
        val tabLibrary = parseLibraryTab(value)
        val name = libraries.find { it.id == tabLibrary?.libraryId }?.name
        if (name != null) editor.putString(PREF_TAB_LABELS[tab], name) else editor.remove(PREF_TAB_LABELS[tab])
        editor.apply()
    }

    private val tabSummary = Preference.SummaryProvider<DropDownPreference> { pref ->
        val hint = when (pref.value?.let(::parseLibraryTab)?.mode) {
            LibraryMode.NEWEST -> R.string.tab_newest_hint
            LibraryMode.ORDERED -> R.string.tab_ordered_hint
            else -> null
        }
        listOfNotNull(pref.entry, hint?.let(::getString)).joinToString("\n")
    }

    private fun showLibraries(state: LibrariesState) {
        val status = findPreference<Preference>("tab_libraries_status")!!
        status.isVisible = state !is LibrariesState.Loaded
        status.setTitle(
            if (state is LibrariesState.Error) R.string.libraries_error else R.string.libraries_loading
        )

        val names = TabEntryNames(
            getString(R.string.tab_library_newest),
            getString(R.string.tab_library_ordered),
            getString(R.string.tab_library_offline),
            getString(R.string.tab_library_not_found)
        )
        val prefs = preferenceManager.sharedPreferences!!
        PREF_TABS.forEachIndexed { i, key ->
            val pref = findPreference<DropDownPreference>(key)!!
            val (entries, values) = TabEntries.build(
                resources.getStringArray(R.array.tabView).toList(),
                resources.getStringArray(R.array.tabViewValues).toList(),
                state,
                pref.value,
                prefs.getString(PREF_TAB_LABELS[i], null),
                names
            )
            pref.entries = entries.toTypedArray()
            pref.entryValues = values.toTypedArray()
            pref.summaryProvider = tabSummary
        }

        showMusicLibraries(state)
    }

    private fun showMusicLibraries(state: LibrariesState) {
        val category = findPreference<PreferenceCategory>("libraries")!!
        category.removeAll()
        if (state is LibrariesState.Loaded) {
            state.libraries.filter { it.type == CollectionType.MUSIC }.forEach { library ->
                category.addPreference(SwitchPreferenceCompat(requireContext()).apply {
                    key = libraryEnabledKey(library.id)
                    title = library.name
                    setDefaultValue(true)
                })
            }
        }
        category.isVisible = category.preferenceCount > 0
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
