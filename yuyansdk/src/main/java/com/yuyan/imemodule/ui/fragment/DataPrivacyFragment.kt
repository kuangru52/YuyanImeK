package com.yuyan.imemodule.ui.fragment

import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.yuyan.imemodule.R
import com.yuyan.imemodule.manager.PrivacyManager
import com.yuyan.imemodule.manager.UserDataManager
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.prefs.behavior.PrivacyMode
import com.yuyan.imemodule.ui.fragment.base.CsPreferenceFragment
import com.yuyan.imemodule.utils.CardPrivacyModePreference
import com.yuyan.imemodule.utils.CardPreferenceStyler
import com.yuyan.imemodule.utils.DialogStyleUtils
import com.yuyan.imemodule.utils.TimeUtils
import com.yuyan.imemodule.utils.addCategory
import com.yuyan.imemodule.utils.addPreference
import com.yuyan.imemodule.utils.importErrorDialog
import com.yuyan.imemodule.utils.queryFileName
import com.yuyan.imemodule.view.widget.withLoadingDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

/**
 * 数据与隐私：用户数据备份（导出/导入）+ 隐私档位（正常 / 隐私 / 无痕，卡片内直接展开选择）。
 */
class DataPrivacyFragment : CsPreferenceFragment() {

    private companion object {
        const val KEY_PRIVACY_MODE = "privacy_mode"
    }

    private var exportTimestamp = System.currentTimeMillis()
    private lateinit var exportLauncher: ActivityResultLauncher<String>
    private lateinit var importLauncher: ActivityResultLauncher<String>

    private val otherPrefs get() = AppPrefs.getInstance().other

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        importLauncher =
            registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri == null) return@registerForActivityResult
                val ctx = requireContext()
                val cr = ctx.contentResolver
                lifecycleScope.withLoadingDialog(ctx) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        val name = cr.queryFileName(uri) ?: return@withContext
                        if (!name.endsWith(".zip")) {
                            ctx.importErrorDialog(R.string.exception_user_data_filename, name)
                            return@withContext
                        }
                        try {
                            val inputStream = cr.openInputStream(uri) ?: return@withContext
                            UserDataManager.import(inputStream).getOrThrow()
                            withContext(Dispatchers.Main) {
                                delay(400.milliseconds)
                                com.yuyan.imemodule.utils.AppUtil.showRestartNotification(ctx)
                                Toast.makeText(ctx, R.string.user_data_imported, Toast.LENGTH_SHORT).show()
                                com.yuyan.imemodule.utils.AppUtil.exit()
                            }
                        } catch (e: Exception) {
                            ctx.importErrorDialog(e)
                        }
                    }
                }
            }
        exportLauncher =
            registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                if (uri == null) return@registerForActivityResult
                val ctx = requireContext()
                lifecycleScope.withLoadingDialog(ctx) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        try {
                            val outputStream = ctx.contentResolver.openOutputStream(uri)!!
                            UserDataManager.export(outputStream).getOrThrow()
                        } catch (e: Exception) {
                            ctx.importErrorDialog(e)
                        }
                    }
                }
            }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addCategory(R.string.data_privacy_backup_category) {
                isIconSpaceReserved = false

                addPreference(
                    R.string.export_user_data,
                    getString(R.string.export_user_data_summary),
                    R.drawable.ic_menu_arrow_up,
                ) {
                    exportTimestamp = System.currentTimeMillis()
                    exportLauncher.launch("yuyanIme_${TimeUtils.iso8601UTCDateTime(exportTimestamp)}.zip")
                }
                addPreference(
                    R.string.import_user_data,
                    getString(R.string.import_user_data_summary),
                    R.drawable.ic_menu_arrow_down,
                ) {
                    confirmImport()
                }
            }

            addCategory(R.string.data_privacy_privacy_category) {
                isIconSpaceReserved = false

                addPreference(CardPrivacyModePreference(requireContext()).apply {
                    key = KEY_PRIVACY_MODE
                    setTitle(R.string.setting_privacy_mode)
                    setSummary(privacyModeSummary())
                    isIconSpaceReserved = true
                    setIcon(ContextCompat.getDrawable(requireContext(), R.drawable.ic_menu_touch))
                    mode = otherPrefs.privacyMode.getValue()
                    onModeChange = { newMode -> applyMode(newMode) }
                })
            }

            CardPreferenceStyler.stylePreferenceScreen(this)
        }
    }

    private fun confirmImport() {
        val dialog = AlertDialog.Builder(requireContext())
            .setIconAttribute(android.R.attr.alertDialogIcon)
            .setTitle(R.string.import_user_data)
            .setMessage(R.string.confirm_import_user_data)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                importLauncher.launch("application/zip")
            }
            .create()
        DialogStyleUtils.styleDialog(dialog, requireContext())
        dialog.show()
    }

    private fun privacyModeSummary(): String {
        val mode = otherPrefs.privacyMode.getValue()
        val res = when (mode) {
            PrivacyMode.normal -> R.string.setting_privacy_mode_summary_normal
            PrivacyMode.privacy -> R.string.setting_privacy_mode_summary_privacy
            PrivacyMode.incognito -> R.string.setting_privacy_mode_summary_incognito
        }
        return getString(res)
    }

    private fun applyMode(mode: PrivacyMode) {
        if (mode == otherPrefs.privacyMode.getValue()) return
        otherPrefs.privacyMode.setValue(mode)
        PrivacyManager.applyMode()
        preferenceScreen.findPreference<CardPrivacyModePreference>(KEY_PRIVACY_MODE)
            ?.updateMode(mode, privacyModeSummary())
        val toast = when (mode) {
            PrivacyMode.normal -> null
            PrivacyMode.privacy -> R.string.privacy_mode_applied_privacy
            PrivacyMode.incognito -> R.string.privacy_mode_applied_incognito
        }
        toast?.let { Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show() }
    }
}
