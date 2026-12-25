package com.yuyan.imemodule.ui.fragment.theme

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.yuyan.imemodule.R
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeArchiveUtils
import com.yuyan.imemodule.data.theme.ThemeFilesManager
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.data.theme.displayName
import kotlinx.coroutines.launch
import splitties.dimensions.dp

class ThemeListFragment : Fragment() {

    private lateinit var imageLauncher: ActivityResultLauncher<Theme.Custom?>
    private lateinit var importYusLauncher: ActivityResultLauncher<String>
    private lateinit var exportYusLauncher: ActivityResultLauncher<String>
    private var themeToExport: Theme? = null

    private lateinit var themeListAdapter: ThemeListAdapter

    private var followSystemDayNightTheme by ThemeManager.prefs.followSystemDayNightTheme

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        imageLauncher = registerForActivityResult(CustomThemeActivity.Contract()) { result ->
            if (result == null) return@registerForActivityResult
            when (result) {
                is CustomThemeActivity.BackgroundResult.Created -> {
                    val theme = result.theme
                    ThemeManager.refreshThemes()
                    themeListAdapter.setThemes(ThemeManager.getAllThemes())
                    updateSelectedThemes()
                    if (!followSystemDayNightTheme) {
                        ThemeManager.setNormalModeTheme(theme)
                    }
                }
                is CustomThemeActivity.BackgroundResult.Deleted -> {
                    val name = result.name
                    ThemeManager.deleteTheme(name)
                    ThemeManager.refreshThemes()
                    themeListAdapter.setThemes(ThemeManager.getAllThemes())
                    updateSelectedThemes()
                }
                is CustomThemeActivity.BackgroundResult.Updated -> {
                    ThemeManager.refreshThemes()
                    themeListAdapter.setThemes(ThemeManager.getAllThemes())
                    updateSelectedThemes()
                }
                is CustomThemeActivity.BackgroundResult.Restored -> {
                    ThemeManager.refreshThemes()
                    themeListAdapter.setThemes(ThemeManager.getAllThemes())
                    updateSelectedThemes()
                }
            }
        }

        importYusLauncher = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
            if (uris.isNotEmpty()) {
                var successCount = 0
                var failCount = 0
                var lastImportedTheme: Theme.Custom? = null

                for (uri in uris) {
                    val imported = ThemeArchiveUtils.importTheme(requireContext(), uri)
                    if (imported != null) {
                        successCount++
                        lastImportedTheme = imported
                    } else {
                        failCount++
                    }
                }

                if (successCount > 0) {
                    ThemeManager.refreshThemes()
                    themeListAdapter.setThemes(ThemeManager.getAllThemes())
                    updateSelectedThemes()
                    if (successCount == 1 && lastImportedTheme != null) {
                        android.widget.Toast.makeText(requireContext(), "已导入主题: ${lastImportedTheme.name}", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        android.widget.Toast.makeText(requireContext(), "成功导入 $successCount 个主题", android.widget.Toast.LENGTH_SHORT).show()
                    }
                } else if (failCount > 0) {
                    android.widget.Toast.makeText(requireContext(), "主题导入失败", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }

        exportYusLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
            val theme = themeToExport
            if ((uri != null) && (theme != null)) {
                try {
                    ThemeArchiveUtils.exportThemeToYus(requireContext(), theme.toCustom(), uri)

                    // 检查并自动纠正系统文件选择器追加的 "123.yus (1)" 为规范的 "123(1).yus"
                    val docFile = androidx.documentfile.provider.DocumentFile.fromSingleUri(requireContext(), uri)
                    val currentName = docFile?.name ?: ""
                    val regex = Regex("""^(.*)\.yus\s*\((.*)\)$""", RegexOption.IGNORE_CASE)
                    val match = regex.find(currentName)
                    if (match != null) {
                        val base = match.groupValues[1]
                        val num = match.groupValues[2]
                        val correctedName = "$base($num).yus"
                        try {
                            android.provider.DocumentsContract.renameDocument(requireContext().contentResolver, uri, correctedName)
                        } catch (_: Exception) {}
                    }

                    android.widget.Toast.makeText(requireContext(), "主题导出成功", android.widget.Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    android.widget.Toast.makeText(requireContext(), "主题导出失败: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            themeToExport = null
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        themeListAdapter = object : ThemeListAdapter() {
            override fun onSelectTheme(theme: Theme) = selectTheme(theme)
            override fun onEditTheme(theme: Theme) = editTheme(theme)
            override fun onExportTheme(theme: Theme) = exportTheme(theme)
            override fun onDeleteTheme(theme: Theme) = deleteTheme(theme)
        }
        ThemeManager.refreshThemes()
        themeListAdapter.setThemes(ThemeManager.getAllThemes())
        updateSelectedThemes()

        val listView = ResponsiveThemeListView(requireContext()).apply {
            adapter = themeListAdapter
            clipToPadding = false
            // 底部留出导航栏 + 悬浮按钮的高度，最后一行不会被按钮挡住
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val nav = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
                view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, nav + dp(28 + 88))
                insets
            }
        }

        // 与「用户词库」页保持一致的右下角悬浮按钮
        val fab = FloatingActionButton(requireContext()).apply {
            setImageResource(R.drawable.ic_menu_plus)
            backgroundTintList = ColorStateList.valueOf(
                if (com.yuyan.imemodule.utils.DialogStyleUtils.isDarkUiMode(requireContext()))
                    Color.parseColor("#10B981") else Color.parseColor("#047857")
            )
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            contentDescription = "新增主题"
            setOnClickListener { addTheme() }
        }

        return FrameLayout(requireContext()).apply {
            addView(listView, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            addView(fab, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                bottomMargin = dp(24)
                rightMargin = dp(24)
            })
        }
    }

    private fun updateSelectedThemes(activeTheme: Theme? = null) {
        val active = activeTheme ?: ThemeManager.activeTheme
        var light: Theme? = null
        var dark: Theme? = null
        if (followSystemDayNightTheme) {
            light = ThemeManager.prefs.lightModeTheme.getValue()
            dark = ThemeManager.prefs.darkModeTheme.getValue()
        }
        themeListAdapter.setSelectedThemes(active, light, dark)
    }

    private fun addTheme() {
        val ctx = requireContext()
        val actions = arrayOf(
            "📸  " + getString(R.string.choose_image),
            "📋  " + getString(R.string.duplicate_builtin_theme),
            "📦  导入皮肤 (.yus/.bds)"
        )

        // 自定义标题栏（包含“新增主题”标题与右上角“购物车”按钮）
        val titleLayout = RelativeLayout(ctx).apply {
            setPadding(dp(20), dp(18), dp(20), dp(8))
        }

        val titleTv = TextView(ctx).apply {
            text = getString(R.string.new_theme)
            textSize = 18f
            gravity = android.view.Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(ctx, R.color.settings_title_text))
            val params = RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.WRAP_CONTENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                addRule(RelativeLayout.CENTER_HORIZONTAL)
                addRule(RelativeLayout.CENTER_VERTICAL)
            }
            layoutParams = params
        }

        val cartBtn = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_shopping_cart)
            setColorFilter(ContextCompat.getColor(ctx, R.color.settings_icon_tint))
            val typedVal = android.util.TypedValue()
            if (ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, typedVal, true) && typedVal.resourceId != 0) {
                background = ContextCompat.getDrawable(ctx, typedVal.resourceId)
            }
            val sz = dp(30)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            val params = RelativeLayout.LayoutParams(sz, sz).apply {
                addRule(RelativeLayout.ALIGN_PARENT_RIGHT)
                addRule(RelativeLayout.CENTER_VERTICAL)
            }
            layoutParams = params
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val url = "https://github.com/kuangru52/YuyanImeK/tree/master/theme"
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                ctx.startActivity(intent)
            }
        }

        titleLayout.addView(titleTv)
        titleLayout.addView(cartBtn)

        val dialog = AlertDialog.Builder(ctx)
            .setCustomTitle(titleLayout)
            .setItems(actions) { _, i ->
                when (i) {
                    0 -> imageLauncher.launch(null)
                    1 -> {
                        val view = ResponsiveThemeListView(ctx).apply {
                            setPadding(dp(16), dp(8), dp(16), dp(16))
                            clipToPadding = false
                        }
                        val dupDialog = AlertDialog.Builder(ctx)
                            .setTitle(getString(R.string.duplicate_builtin_theme).removeSuffix("…"))
                            .setView(view)
                            .create()
                        view.adapter = object :
                            SimpleThemeListAdapter<Theme>(ThemeManager.getAllThemes()) {
                            override fun onClick(theme: Theme) {
                                val newTheme = when (theme) {
                                    is Theme.Builtin -> theme.deriveCustomNoBackground(ThemeFilesManager.generateNextThemeName())
                                    is Theme.Custom -> theme.copy(name = ThemeFilesManager.generateNextThemeName())
                                }
                                themeListAdapter.prependTheme(newTheme)
                                ThemeManager.saveTheme(newTheme)
                                dupDialog.dismiss()
                            }
                        }
                        com.yuyan.imemodule.utils.DialogStyleUtils.styleDialog(dupDialog, ctx)
                        dupDialog.show()
                    }
                    2 -> importYusLauncher.launch("*/*")
                }
            }
            .create()
        com.yuyan.imemodule.utils.DialogStyleUtils.styleDialog(dialog, ctx)
        dialog.show()
    }

    private fun selectTheme(theme: Theme) {
        if (followSystemDayNightTheme) {
            val isDark = com.yuyan.imemodule.utils.DialogStyleUtils.isDarkUiMode(requireContext())
            lifecycleScope.launch {
                ThemeManager.setDayNightModeTheme(theme, isDark)
                updateSelectedThemes()
            }
            return
        }
        ThemeManager.setNormalModeTheme(theme)
        updateSelectedThemes()
    }

    private fun editTheme(theme: Theme) {
        // 内置主题也能编辑：先转成一份可编辑的 Custom 副本，保存后才会落地成用户副本
        imageLauncher.launch(theme.toCustom())
    }

    private fun exportTheme(theme: Theme) {
        themeToExport = theme.toCustom()
        val baseName = theme.name.removeSuffix(".yus").removeSuffix(".json")
        exportYusLauncher.launch("$baseName.yus")
    }

    private fun deleteTheme(theme: Theme) {
        val ctx = requireContext()
        val name = theme.displayName
        val inUse = ThemeManager.activeTheme.name == theme.name
        val message = if (inUse) {
            "主题「$name」正在使用中，删除后会切换回默认主题，且无法恢复。"
        } else {
            "删除后无法恢复，确定要删除主题「$name」吗？"
        }
        val dialog = AlertDialog.Builder(ctx)
            .setTitle(getString(R.string.delete_theme))
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(getString(R.string.delete_theme)) { _, _ ->
                lifecycleScope.launch {
                    ThemeManager.deleteTheme(theme.name)
                    ThemeManager.refreshThemes()
                    themeListAdapter.setThemes(ThemeManager.getAllThemes())
                    updateSelectedThemes()
                    android.widget.Toast.makeText(ctx, "已删除主题：$name", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            .create()
        com.yuyan.imemodule.utils.DialogStyleUtils.styleDialog(dialog, ctx)
        dialog.show()
    }

}
