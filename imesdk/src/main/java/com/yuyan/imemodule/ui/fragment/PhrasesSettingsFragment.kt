package com.yuyan.imemodule.ui.fragment

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceFragmentCompat
import com.yuyan.imemodule.R
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.utils.CardPreferenceStyler
import com.yuyan.imemodule.utils.DialogStyleUtils
import com.yuyan.imemodule.utils.addCategory
import com.yuyan.imemodule.utils.addPreference
import com.yuyan.imemodule.view.widget.KeyCaptureEditText
import com.yuyan.inputmethod.PhraseStore
import splitties.dimensions.dp

class PhrasesSettingsFragment : PreferenceFragmentCompat() {

    override fun onResume() {
        super.onResume()
        (activity as AppCompatActivity).supportActionBar?.title = "常用语"
        onCreatePreferences(null, null)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {

            // 1. 添加短语管理卡片
            addCategory("短语管理") {
                isIconSpaceReserved = false

                addPreference(
                    "添加常用语",
                    "输入内容，可填写输入码（可选）",
                    R.drawable.ic_menu_plus
                ) {
                    showAddPhraseDialog()
                }
            }

            // 2. 已保存的常用语列表卡片（数据来自引擎原生短语库）
            val phrases = runCatching { PhraseStore.list() }.getOrDefault(emptyList())
            addCategory("已保存的常用语 (${phrases.size})") {
                isIconSpaceReserved = false

                if (phrases.isEmpty()) {
                    addPreference(
                        "暂无常用语",
                        "点击上方按钮添加，打字时即可在候选栏显示常用语",
                        R.drawable.ic_menu_phrases
                    )
                } else {
                    for (phrase in phrases) {
                        val modeLabel = if (phrase.codes.isEmpty()) "未设编码" else "键码: ${phrase.displayCodes}"
                        addPreference(
                            phrase.content,
                            modeLabel,
                            R.drawable.ic_menu_phrases
                        ) {
                            showEditOrDeleteDialog(phrase)
                        }
                    }
                }
            }

            // 应用与主设置一模一样的白色圆角卡片化统一样式
            CardPreferenceStyler.stylePreferenceScreen(this)
        }
    }

    private fun showAddPhraseDialog(existingPhrase: PhraseStore.Entry? = null) {
        val context = requireContext()
        val isDarkUi = DialogStyleUtils.isDarkUiMode(context)

        // 高清晰度文字与背景配色自适应
        val labelTextColor = if (isDarkUi) Color.parseColor("#E5E7EB") else Color.parseColor("#374151")
        val inputTextColor = if (isDarkUi) Color.WHITE else Color.parseColor("#111827")
        val inputHintColor = if (isDarkUi) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280")
        val inputBgColor = if (isDarkUi) Color.parseColor("#33353A") else Color.parseColor("#F3F4F6")
        val strokeColor = if (isDarkUi) 0x30FFFFFF.toInt() else Color.parseColor("#E5E7EB")

        val rootLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(16))
        }

        // 输入码标签与输入框
        val tvCodeLabel = TextView(context).apply {
            text = "输入码（可选，多码用逗号分隔）"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(labelTextColor)
            setPadding(dp(4), dp(14), dp(4), dp(6))
        }

        val existingCodes = existingPhrase?.codes?.joinToString(",").orEmpty()
        val etQuickCode = KeyCaptureEditText(context).apply {
            hint = "输入编码"
            textSize = 15f
            setTextColor(inputTextColor)
            setHintTextColor(inputHintColor)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isFocusable = true
            isFocusableInTouchMode = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10f)
                setColor(inputBgColor)
                setStroke(dp(1), strokeColor)
            }
            setText(existingCodes)
            setSelection(existingCodes.length)
        }

        // 短语内容标签与输入框
        val tvContentLabel = TextView(context).apply {
            text = "常用语内容"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(labelTextColor)
            setPadding(dp(4), dp(14), dp(4), dp(6))
        }

        val etContent = EditText(context).apply {
            hint = "短语内容"
            textSize = 15f
            setTextColor(inputTextColor)
            setHintTextColor(inputHintColor)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            minLines = 2
            gravity = Gravity.TOP or Gravity.START
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10f)
                setColor(inputBgColor)
                setStroke(dp(1), strokeColor)
            }
            existingPhrase?.let { setText(it.content) }
        }

        rootLayout.addView(tvCodeLabel)
        rootLayout.addView(etQuickCode)
        rootLayout.addView(tvContentLabel)
        rootLayout.addView(etContent)

        val dialogTitle = if (existingPhrase != null) "编辑常用语" else "添加常用语"

        val dialog = AlertDialog.Builder(context)
            .setTitle(dialogTitle)
            .setView(rootLayout)
            .setPositiveButton("保存") { _, _ ->
                val content = etContent.text.toString().trim()
                if (content.isBlank()) {
                    Toast.makeText(context, "短语内容不能为空", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                val code = etQuickCode.text.toString().trim()
                // 输入码可留空，不再强制非空
                val codes = code.split(",").map { it.trim() }.filter { it.isNotEmpty() }

                existingPhrase?.let {
                    runCatching { PhraseStore.remove(it.content) }
                }

                val saved = runCatching { PhraseStore.add(codes, content) }.getOrDefault(false)
                if (!saved) {
                    Toast.makeText(context, "保存失败", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                Toast.makeText(context, "保存成功", Toast.LENGTH_SHORT).show()
                onCreatePreferences(null, null)
            }
            .create()

        val savedMode = InputModeSwitcher.capturePhraseEditMode()
        InputModeSwitcher.applyQwertyForPhraseEdit()
        dialog.setOnDismissListener {
            InputModeSwitcher.restorePhraseEditMode(savedMode)
        }

        DialogStyleUtils.styleDialog(dialog, context)
        dialog.show()
    }

    private fun showEditOrDeleteDialog(phrase: PhraseStore.Entry) {
        val options = arrayOf("✏️ 编辑短语", "🗑️ 删除短语")

        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(phrase.content)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showAddPhraseDialog(phrase)
                    1 -> {
                        val removed = runCatching { PhraseStore.remove(phrase.content) }.getOrDefault(false)
                        Toast.makeText(
                            requireContext(),
                            if (removed) "已删除短语" else "删除失败",
                            Toast.LENGTH_SHORT
                        ).show()
                        onCreatePreferences(null, null)
                    }
                }
            }
            .create()

        DialogStyleUtils.styleDialog(dialog, requireContext())
        dialog.show()
    }
}
