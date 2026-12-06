package io.github.ppigazzini.r47zen.shell

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SeekBarPreference
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.ppigazzini.r47zen.R
import io.github.ppigazzini.r47zen.core.model.AppPreferences
import io.github.ppigazzini.r47zen.core.model.MainKeyDynamicMode
import io.github.ppigazzini.r47zen.core.model.ShellSettings
import io.github.ppigazzini.r47zen.storage.ProviderLookup
import io.github.ppigazzini.r47zen.storage.SavedManualEntries
import io.github.ppigazzini.r47zen.storage.WorkDirectory

class SettingsActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(EnglishResourceContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SystemBarInsets.drawEdgeToEdge(this)
        setContentView(R.layout.settings_activity)
        SystemBarInsets.padContentToSafeArea(this)

        findViewById<MaterialToolbar>(R.id.top_app_bar)
            .configureScreenToolbar(
                titleText = getString(R.string.settings_title),
                actionLabel = getString(R.string.settings_return_action),
                onNavigateUp = ::finish,
                onAction = ::finish,
            )

        if (savedInstanceState == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.settings, SettingsFragment())
                .commit()
        }
    }
}

class SettingsFragment : PreferenceFragmentCompat() {

    private val preferenceChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == ShellSettings.KEY_MAIN_KEY_DYNAMIC_MODE) {
            updateKeypadDesignPreferences()
        }
    }

    // A device or profile with no browser has nothing to resolve ACTION_VIEW, and
    // startActivity then throws instead of failing quietly.
    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.settings_no_app_for_link, Toast.LENGTH_LONG).show()
        }
    }

    private val treeLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // takePersistableUriPermission can throw SecurityException if the grant
            // flags are absent; guard it rather than crash the Settings screen.
            val displayPath = try {
                WorkDirectory.persistSelectedTreeUri(requireContext(), uri)
            } catch (error: SecurityException) {
                Log.e("R47Settings", "Failed to persist selected work directory", error)
                null
            }

            if (displayPath != null) {
                updateStoragePreferences()

                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.settings_work_directory_set_title)
                    .setMessage(getString(R.string.settings_work_directory_set_message, displayPath))
                    .setPositiveButton(R.string.gpl_license_dialog_close, null)
                    .show()
            }
        }
    }

    private val savedManualEntries = SavedManualEntries(this) {
        openUrl(getString(R.string.about_manual_url))
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.sharedPreferencesName = AppPreferences.NAME
        setPreferencesFromResource(R.xml.root_preferences, rootKey)

        updateStoragePreferences()
        savedManualEntries.bind()
        updateKeypadDesignPreferences()
        configureHapticPreferences()

        findPreference<Preference>("view_manual")?.setOnPreferenceClickListener {
            openUrl(getString(R.string.about_manual_url))
            true
        }

        findPreference<Preference>("view_privacy_policy")?.setOnPreferenceClickListener {
            startActivity(
                NoticeAssetActivity.createIntent(
                    requireContext(),
                    getString(R.string.about_privacy_policy_title),
                    "privacy-policy.html",
                    "text/html"
                )
            )
            true
        }

        findPreference<Preference>("session_restore_storage")?.setOnPreferenceClickListener {
            showSessionStorageDialog()
            true
        }

        findPreference<Preference>("work_directory")?.setOnPreferenceClickListener {
            showWorkDirectoryBrowserDialog()
            true
        }

        findPreference<Preference>("factory_reset")?.setOnPreferenceClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_factory_reset_confirm_title)
                .setMessage(R.string.settings_factory_reset_confirm_message)
                .setNegativeButton(R.string.settings_cancel_action, null)
                .setPositiveButton(R.string.settings_factory_reset_confirm_action) { _, _ ->
                    startActivity(MainActivity.createFactoryResetIntent(requireContext()))
                    requireActivity().finish()
                }
                .show()
            true
        }

        findPreference<Preference>("view_gpl_license")?.setOnPreferenceClickListener {
            startActivity(
                NoticeAssetActivity.createIntent(
                    requireContext(),
                    getString(R.string.about_gpl_license_title),
                    "COPYING",
                    "text/plain",
                    getString(R.string.about_gpl_license_intro)
                )
            )
            true
        }

        findPreference<Preference>("view_android_source")?.setOnPreferenceClickListener {
            openUrl(getString(R.string.android_source_repository_url))
            true
        }

        findPreference<Preference>("view_repo_notices")?.setOnPreferenceClickListener {
            startActivity(Intent(requireContext(), RepoNoticeIndexActivity::class.java))
            true
        }

        findPreference<Preference>("view_android_library_licenses")?.setOnPreferenceClickListener {
            startActivity(
                RepoNoticeIndexActivity.createIntent(
                    requireContext(),
                    getString(R.string.about_android_library_licenses_title),
                    RepoNoticeIndexActivity.LIBRARY_LICENSES_INDEX,
                )
            )
            true
        }

        findPreference<Preference>("view_third_party_inventory")?.setOnPreferenceClickListener {
            startActivity(
                NoticeAssetActivity.createIntent(
                    requireContext(),
                    getString(R.string.about_spdx_inventory_title),
                    "THIRD-PARTY.spdx.json",
                    "application/json"
                )
            )
            true
        }

        findPreference<Preference>("visit_gitlab")?.setOnPreferenceClickListener {
            openUrl("https://gitlab.com/rpncalculators/c43")
            true
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val surfaceColor = MaterialColors.getColor(view, com.google.android.material.R.attr.colorSurface)
        view.setBackgroundColor(surfaceColor)
        listView.setBackgroundColor(surfaceColor)
    }

    override fun onResume() {
        super.onResume()
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(preferenceChangeListener)
        updateStoragePreferences()
        updateKeypadDesignPreferences()
        configureHapticPreferences()
    }

    override fun onPause() {
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(preferenceChangeListener)
        super.onPause()
    }

    private fun showWorkDirectoryBrowserDialog() {
        val context = requireContext()
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.settings_work_directory_browser_title)
            .setMessage(R.string.settings_work_directory_browser_message)
            .setNeutralButton(R.string.settings_cancel_action, null)
            .setPositiveButton(R.string.settings_work_directory_browser_set_action) { _, _ ->
                treeLauncher.launch(null)
            }
            .setNegativeButton(R.string.settings_work_directory_browser_default_action) { _, _ ->
                WorkDirectory.clearTreeUriString(context)
                updateStoragePreferences()
            }
            .show()
    }

    private fun showSessionStorageDialog() {
        val context = requireContext()
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.settings_session_storage_title)
            .setMessage(
                getString(
                    R.string.settings_session_storage_dialog_message,
                    context.filesDir.absolutePath,
                )
            )
            .setPositiveButton(R.string.gpl_license_dialog_close, null)
            .show()
    }

    // Whether the stored folder can still be reached is a provider's answer, and a binder
    // call to a provider can block: the summary shows the stored folder at once, and the
    // lookup worker's answer changes it only if the folder is gone and still the stored one.
    private fun updateStoragePreferences() {
        val context = requireContext()
        findPreference<Preference>("session_restore_storage")?.summary =
            getString(R.string.settings_session_storage_summary)
        val workDirectoryPreference = findPreference<Preference>("work_directory") ?: return
        val treeUriString = WorkDirectory.readTreeUriString(context)
        if (treeUriString == null) {
            workDirectoryPreference.summary = getString(R.string.settings_work_directory_summary_unset)
            return
        }
        workDirectoryPreference.summary = workDirectorySetSummary(treeUriString)
        val resolver = context.applicationContext.contentResolver
        ProviderLookup.run({ WorkDirectory.isAccessible(resolver, treeUriString) }) { accessible ->
            if (!accessible && isAdded && WorkDirectory.readTreeUriString(requireContext()) == treeUriString) {
                workDirectoryPreference.summary = getString(R.string.settings_work_directory_summary_inaccessible)
            }
        }
    }

    private fun updateKeypadDesignPreferences() {
        val sharedPreferences = preferenceManager.sharedPreferences ?: return
        // Zen blanks every key label, so neither setting has anything to style.
        val showsKeyLabels =
            ShellSettings.MAIN_KEY_DYNAMIC_MODE.valueIn(sharedPreferences) != MainKeyDynamicMode.VIRTUOSO
        findPreference<ListPreference>(ShellSettings.KEY_SOFTKEY_DYNAMIC_MODE)
            ?.isEnabled = showsKeyLabels
        findPreference<ListPreference>(ShellSettings.KEY_MENU_LABEL_MARKER)
            ?.isEnabled = showsKeyLabels
    }

    private fun configureHapticPreferences() {
        val preferences = preferenceManager.sharedPreferences ?: return
        HapticFeedbackController.normalizePreferences(preferences)
        val useAndroidDefaultPreference = findPreference<SwitchPreferenceCompat>(
            HapticFeedbackController.KEY_HAPTIC_USE_ANDROID_DEFAULT,
        )
        val hapticStrengthPreference = findPreference<SeekBarPreference>(
            HapticFeedbackController.KEY_HAPTIC_KEYPRESS_DURATION_MS,
        ) ?: return
        useAndroidDefaultPreference?.isChecked = preferences.getBoolean(
            HapticFeedbackController.KEY_HAPTIC_USE_ANDROID_DEFAULT,
            HapticFeedbackController.DEFAULT_HAPTIC_USE_ANDROID_DEFAULT,
        )
        val normalizedValue = hapticStrengthPreference.value.coerceIn(
            HapticFeedbackController.DEFAULT_HAPTIC_KEYPRESS_DURATION_MS,
            HapticFeedbackController.MAX_HAPTIC_KEYPRESS_DURATION_MS,
        )
        if (normalizedValue != hapticStrengthPreference.value) {
            hapticStrengthPreference.value = normalizedValue
        }
        hapticStrengthPreference.updatesContinuously = true
    }

    private fun workDirectorySetSummary(treeUriString: String): String {
        val unknownFolder = getString(R.string.settings_work_directory_summary_unknown_folder)
        val displayPath = try {
            WorkDirectory.formatDisplayPath(treeUriString.toUri().path, unknownFolder)
        } catch (_: Exception) {
            unknownFolder
        }
        return getString(R.string.settings_work_directory_summary_set, displayPath)
    }
}
