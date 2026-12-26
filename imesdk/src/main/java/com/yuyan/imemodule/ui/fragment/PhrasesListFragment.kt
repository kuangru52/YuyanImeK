package com.yuyan.imemodule.ui.fragment

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.yuyan.imemodule.R
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.ui.fragment.base.CsPreferenceFragment
import com.yuyan.imemodule.utils.CardPreferenceStyler
import com.yuyan.imemodule.utils.DialogStyleUtils
import com.yuyan.imemodule.utils.PhraseItemPreference
import com.yuyan.imemodule.utils.addCategory
import com.yuyan.imemodule.utils.addPreference
import com.yuyan.imemodule.view.widget.KeyCaptureEditText
import com.yuyan.inputmethod.PhraseLayoutKey
import com.yuyan.inputmethod.PhraseLayoutStore
import com.yuyan.inputmethod.PhraseStore
import splitties.dimensions.dp

class PhrasesListFragment : CsPreferenceFragment() {

    override fun onResume() {
        super.onResume()
        (activity as AppCompatActivity).supportActionBar?.title = "用户词库"
        onCreatePreferences(null, null)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        // 常用语统一存在引擎原生短语库（yuyan_phrases.txt），与原版三端共用同一份数据
        val phrases = runCatching { PhraseStore.list() }.getOrDefault(emptyList())

        preferenceScreen = preferenceManager.createPreferenceScreen(ctx).apply {

            addCategory("") {
                isIconSpaceReserved = false

                if (phrases.isEmpty()) {
                    addPreference(
                        "暂无常用语",
                        "点击右下角加号按钮创建常用语",
                        null
                    )
                } else {
                    for (phrase in phrases) {
                        val summary = if (phrase.codes.isEmpty()) {
                            "未设编码"
                        } else {
                            "输入码: ${phrase.displayCodes}"
                        }

                        addPreference(PhraseItemPreference(ctx).apply {
                            this.phrase = phrase
                            setTitle(phrase.content)
                            setSummary(summary)
                            onEdit = { showAddPhraseDialog(phrase) }
                            onDelete = { deletePhrase(phrase) }
                        })
                    }
                }
            }

            CardPreferenceStyler.stylePreferenceScreen(this)
        }
    }

    private fun deletePhrase(phrase: PhraseStore.Entry) {
        val context = requireContext()
        val removed = runCatching { PhraseStore.remove(phrase.content) }.getOrDefault(false)
        PhraseLayoutStore.remove(phrase.content)
        Toast.makeText(
            context,
            if (removed) "已删除短语" else "删除失败",
            Toast.LENGTH_SHORT
        ).show()
        onCreatePreferences(null, null)
    }

    fun showAddPhraseDialog(existingPhrase: PhraseStore.Entry? = null) {
        val context = requireContext()
        // 进入前的原始布局与方案；输入码框强制全键，切到短语内容框即恢复，弹窗关闭再兜底恢复
        val savedMode = InputModeSwitcher.capturePhraseEditMode()
        val isDarkUi = DialogStyleUtils.isDarkUiMode(context)

        val labelTextColor = if (isDarkUi) Color.parseColor("#E5E7EB") else Color.parseColor("#374151")
        val inputTextColor = if (isDarkUi) Color.WHITE else Color.parseColor("#111827")
        val inputHintColor = if (isDarkUi) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280")
        val inputBgColor = if (isDarkUi) Color.parseColor("#33353A") else Color.parseColor("#F3F4F6")
        val strokeColor = if (isDarkUi) 0x30FFFFFF.toInt() else Color.parseColor("#E5E7EB")

        val rootLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(20), context.dp(20), context.dp(20), context.dp(16))
        }

        val tvCodeLabel = TextView(context).apply {
            text = "输入码（可选，多码用逗号分隔）"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(labelTextColor)
            setPadding(context.dp(4), context.dp(14), context.dp(4), context.dp(6))
        }

        val existingCodes = existingPhrase?.codes?.joinToString(",").orEmpty()
        val etQuickCode = KeyCaptureEditText(context).apply {
            hint = "输入编码"
            textSize = 15f
            setTextColor(inputTextColor)
            setHintTextColor(inputHintColor)
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
            isFocusable = true
            isFocusableInTouchMode = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = context.dp(10f)
                setColor(inputBgColor)
                setStroke(context.dp(1), strokeColor)
            }
            setText(existingCodes)
            setSelection(existingCodes.length)
            setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) InputModeSwitcher.applyQwertyForPhraseEdit()
            }
        }

        val tvContentLabel = TextView(context).apply {
            text = "常用语内容"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(labelTextColor)
            setPadding(context.dp(4), context.dp(14), context.dp(4), context.dp(6))
        }

        val etContent = EditText(context).apply {
            hint = "短语内容"
            textSize = 15f
            setTextColor(inputTextColor)
            setHintTextColor(inputHintColor)
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
            minLines = 2
            gravity = Gravity.TOP or Gravity.START
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = context.dp(10f)
                setColor(inputBgColor)
                setStroke(context.dp(1), strokeColor)
            }
            existingPhrase?.let { setText(it.content) }
            setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) InputModeSwitcher.restorePhraseEditMode(savedMode)
            }
        }

        val layoutOptions = listOf(
            PhraseLayoutKey.T9,
            PhraseLayoutKey.QWERTY,
            PhraseLayoutKey.LS17,
            PhraseLayoutKey.GEDAO
        )
        val excluded = existingPhrase?.let { PhraseLayoutStore.excluded(it.content) } ?: emptySet()
        val selectedStates = layoutOptions.map { !excluded.contains(it) }.toMutableList()

        val accentBg = ThemeManager.activeTheme.accentKeyBackgroundColor
        val accentText = ThemeManager.activeTheme.accentKeyTextColor

        fun pillBackground(selected: Boolean) = GradientDrawable().apply {
            cornerRadius = context.dp(24).toFloat()
            if (selected) {
                setColor(accentBg)
                setStroke(context.dp(1), accentBg)
            } else {
                setColor(inputBgColor)
                setStroke(context.dp(1), strokeColor)
            }
        }

        val pills = layoutOptions.mapIndexed { index, key ->
            TextView(context).apply {
                text = key.label
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(context.dp(8), context.dp(12), context.dp(8), context.dp(12))
                fun render() {
                    val selected = selectedStates[index]
                    background = pillBackground(selected)
                    setTextColor(if (selected) accentText else labelTextColor)
                    typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                }
                render()
                setOnClickListener {
                    selectedStates[index] = !selectedStates[index]
                    render()
                }
            }
        }

        val tvLayoutLabel = TextView(context).apply {
            text = "生效布局"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(labelTextColor)
            setPadding(context.dp(4), context.dp(14), context.dp(4), context.dp(6))
        }
        val layoutBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val pillRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        layoutBox.addView(
            pillRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        pills.forEach { pill ->
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(4)
                marginEnd = context.dp(4)
            }
            pillRow.addView(pill, lp)
        }

        // 输入码留空时不选「生效布局」：空码短语只存本地、不按码匹配，布局归属无意义
        fun syncLayoutVisibility(show: Boolean) {
            tvLayoutLabel.visibility = if (show) View.VISIBLE else View.GONE
            layoutBox.visibility = if (show) View.VISIBLE else View.GONE
        }
        syncLayoutVisibility(existingCodes.isNotBlank())
        etQuickCode.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                syncLayoutVisibility(!s.toString().trim().isEmpty())
            }
        })

        rootLayout.addView(tvCodeLabel)
        rootLayout.addView(etQuickCode)
        rootLayout.addView(tvContentLabel)
        rootLayout.addView(etContent)
        rootLayout.addView(tvLayoutLabel)
        rootLayout.addView(layoutBox)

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
                    PhraseLayoutStore.remove(it.content)
                }

                val saved = runCatching { PhraseStore.add(codes, content) }.getOrDefault(false)
                if (saved) {
                    if (codes.isNotEmpty()) {
                        layoutOptions.forEachIndexed { index, key ->
                            PhraseLayoutStore.setExcluded(content, key, !selectedStates[index])
                        }
                    }
                    Toast.makeText(context, "保存成功", Toast.LENGTH_SHORT).show()
                    onCreatePreferences(null, null)
                } else {
                    Toast.makeText(context, "保存失败", Toast.LENGTH_SHORT).show()
                }
            }
            .create()

        InputModeSwitcher.applyQwertyForPhraseEdit()
        dialog.setOnDismissListener {
            InputModeSwitcher.restorePhraseEditMode(savedMode)
        }

        DialogStyleUtils.styleDialog(dialog, context)
        dialog.show()
    }
}
