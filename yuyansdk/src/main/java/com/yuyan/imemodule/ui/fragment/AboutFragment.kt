package com.yuyan.imemodule.ui.fragment

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.preference.PreferenceFragmentCompat
import com.yuyan.imemodule.BuildConfig
import com.yuyan.imemodule.R
import com.yuyan.imemodule.application.CustomConstant
import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.utils.CardPreferenceStyler
import com.yuyan.imemodule.utils.TimeUtils
import com.yuyan.imemodule.utils.addCategory
import com.yuyan.imemodule.utils.addPreference
import com.yuyan.imemodule.view.widget.withLoadingDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AboutFragment : PreferenceFragmentCompat() {
    private var exportTimestamp = System.currentTimeMillis()
    private lateinit var exportLauncher: ActivityResultLauncher<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exportLauncher =
            registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                if (uri == null) return@registerForActivityResult
                val ctx = requireContext()
                lifecycleScope.withLoadingDialog(requireContext()) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        val outputStream = ctx.contentResolver.openOutputStream(uri)!!
                        export(outputStream).getOrThrow()
                    }
                }
            }
    }

    fun export(dest: OutputStream) = runCatching {
        val outputDir = File(Launcher.instance.context.filesDir, "crash_logs")
        ZipOutputStream(dest.buffered()).use { zipStream ->
            writeFileTree(outputDir, zipStream)
            zipStream.closeEntry()
        }
    }

    private fun writeFileTree(srcDir: File, dest: ZipOutputStream) {
        srcDir.walkTopDown().forEach { f ->
            val related = f.relativeTo(srcDir)
            if (related.path != "") {
                if (f.isDirectory) {
                    dest.putNextEntry(ZipEntry("${related.path}/"))
                } else if (f.isFile) {
                    dest.putNextEntry(ZipEntry("${related.path}"))
                    f.inputStream().use { it.copyTo(dest) }
                }
            }
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addPreference(R.string.privacy_policy) {
                findNavController().navigate(R.id.action_aboutFragment_to_privacyPolicyFragment)
            }
            addPreference(R.string.license, "GPL-3.0 license ") {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CustomConstant.LICENSE_URL)))
            }
            addCategory(R.string.app_version) {
                isIconSpaceReserved = false
                val fullVersionName = try {
                    val pInfo = requireContext().packageManager.getPackageInfo(requireContext().packageName, 0)
                    pInfo.versionName ?: BuildConfig.versionName
                } catch (_: Exception) {
                    BuildConfig.versionName
                }
                val displayVersionName = if (fullVersionName.contains("K") || fullVersionName.contains("k")) fullVersionName else "$fullVersionName (K1)"
                val versionSummary = "$displayVersionName (点击更新)"

                addPreference(R.string.version, versionSummary) {
                    val uri = Uri.parse("${CustomConstant.YUYAN_IME_REPO}/releases/")
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                }
                addPreference("K版源代码", getString(R.string.github_repo)) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CustomConstant.YUYAN_IME_REPO)))
                }
                // 与原版一致：把构建哈希和构建时间直接摊在版本信息里，方便反馈问题时对齐版本
                addPreference("构建哈希", BuildConfig.AppCommitHead)
                addPreference("构建时间", BuildConfig.AppBuildTime)
                addPreference(R.string.feedback, "反馈建议与社区互动") {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CustomConstant.FEEDBACK_TXC_REPO)))
                }
                // 小米/MIUI 上点“设置”可能被系统拦下，需要手动允许“后台弹出界面”
                val manufacturer = (Build.MANUFACTURER ?: "").lowercase()
                val brand = (Build.BRAND ?: "").lowercase()
                if (listOf("xiaomi", "redmi", "poco").any { manufacturer.contains(it) || brand.contains(it) }) {
                    addPreference(
                        "小米机型：键盘打不开设置？",
                        "在应用信息 → 权限管理里允许「后台弹出界面」，否则键盘菜单点设置可能没反应。点击进入应用信息"
                    ) {
                        try {
                            startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${requireContext().packageName}")
                                )
                            )
                        } catch (_: Exception) {
                        }
                    }
                }
            }

            addCategory(R.string.app_log) {
                isIconSpaceReserved = false
                addPreference(R.string.export_crash_log) {
                    lifecycleScope.launch {
                        exportTimestamp = System.currentTimeMillis()
                        exportLauncher.launch("yuyanIme_crash_log${TimeUtils.iso8601UTCDateTime(exportTimestamp)}.zip")
                    }
                }
            }

            addCategory("鸣谢") {
                isIconSpaceReserved = false
                addPreference("语燕输入法原版开源仓库", CustomConstant.ORIGINAL_YUYAN_REPO) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CustomConstant.ORIGINAL_YUYAN_REPO)))
                }
                addPreference("曦码输入法开源仓库", CustomConstant.XIME_REPO) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CustomConstant.XIME_REPO)))
                }
            }
            CardPreferenceStyler.stylePreferenceScreen(this)
        }
    }
}
