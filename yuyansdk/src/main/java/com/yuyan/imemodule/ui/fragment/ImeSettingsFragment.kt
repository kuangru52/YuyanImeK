package com.yuyan.imemodule.ui.fragment

import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import androidx.navigation.fragment.findNavController
import androidx.preference.PreferenceGroup
import com.yuyan.imemodule.R
import com.yuyan.imemodule.utils.InputMethodUtil
import com.yuyan.imemodule.utils.TestInputBoxPreference
import com.yuyan.imemodule.utils.addCategory
import com.yuyan.imemodule.utils.addPreference
import com.yuyan.imemodule.ui.fragment.base.CsPreferenceFragment

class ImeSettingsFragment : CsPreferenceFragment() {

    private fun PreferenceGroup.addDestinationPreference(
        @StringRes title: Int,
        summary: String? = null,
        @DrawableRes icon: Int,
        @IdRes destination: Int,
    ) {
        if (summary != null) {
            addPreference(title, summaryStr = summary, icon = icon) {
                findNavController().navigate(destination)
            }
        } else {
            addPreference(title, icon = icon) {
                findNavController().navigate(destination)
            }
        }
    }

    private fun PreferenceGroup.addDestinationPreference(
        title: String,
        summary: String? = null,
        @DrawableRes icon: Int,
        @IdRes destination: Int,
    ) {
        if (summary != null) {
            addPreference(title, summary = summary, icon = icon) {
                findNavController().navigate(destination)
            }
        } else {
            addPreference(title, icon = icon) {
                findNavController().navigate(destination)
            }
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            // 1. 输入法
            addCategory(R.string.input_methods) {
                isIconSpaceReserved = false

                addPreference(
                    R.string.enable_ime,
                    "在系统设置中启用语燕输入法",
                    R.drawable.ic_menu_language,
                ) {
                    InputMethodUtil.startSettingsActivity(requireContext())
                }
                addPreference(
                    "选择输入法",
                    "将语燕输入法设为当前输入法",
                    R.drawable.ic_menu_keyboard_switcher,
                ) {
                    InputMethodUtil.showPicker()
                }
                addPreference(TestInputBoxPreference(requireContext()))
            }

            // 2. 外观与交互
            addCategory(R.string.keyboard) {
                isIconSpaceReserved = false

                addDestinationPreference(
                    R.string.theme,
                    "皮肤壁纸、按键配色与外观定制",
                    R.drawable.ic_menu_theme,
                    R.id.action_settingsFragment_to_themeSettingsFragment,
                )
                addDestinationPreference(
                    R.string.keyboard_feedback,
                    "按键音效和振动反馈",
                    R.drawable.ic_menu_touch,
                    R.id.action_settingsFragment_to_keyboardFeedbackFragment,
                )
                addDestinationPreference(
                    R.string.setting_ime_keyboard,
                    "键盘布局、按键高度与划动设置",
                    R.drawable.ic_menu_keyboard,
                    R.id.action_settingsFragment_to_keyboardSettingFragment,
                )
                addDestinationPreference(
                    R.string.full_display_keyboard,
                    "底部边距与全面屏适配",
                    R.drawable.ic_menu_keyboard_full,
                    R.id.action_settingsFragment_to_fullDisplayKeyboardFragment,
                )
                addDestinationPreference(
                    R.string.keyboard_blur_title,
                    "键盘背景高斯模糊与透明度设置",
                    R.drawable.ic_menu_theme,
                    R.id.action_settingsFragment_to_keyboardBlurFragment,
                )
                addDestinationPreference(
                    "按键客制化",
                    "单个按键上滑符号、手势与外观独立定制",
                    R.drawable.ic_menu_keyboard,
                    R.id.action_settingsFragment_to_keyCustomizationFragment,
                )
            }

            // 3. 方案与数据 (新设大分类)
            addCategory("方案与数据") {
                isIconSpaceReserved = false

                addDestinationPreference(
                    R.string.setting_ime_input,
                    "拼音、双拼方案与出词习惯",
                    R.drawable.ic_menu_language,
                    R.id.action_settingsFragment_to_inputSettingsFragment,
                )
                addDestinationPreference(
                    "语音识别设置",
                    "离线语音识别引擎与模型设置",
                    R.drawable.ic_menu_voice,
                    R.id.action_settingsFragment_to_voiceSettingsFragment,
                )
                addDestinationPreference(
                    R.string.clipboard,
                    "剪切板历史与快捷常用语",
                    R.drawable.ic_menu_clipboard,
                    R.id.action_settingsFragment_to_clipboardSettingsFragment,
                )
                addDestinationPreference(
                    "用户词库",
                    "扩展词库导入与个性化短语设置",
                    R.drawable.ic_menu_phrases,
                    R.id.action_settingsFragment_to_dictSettingsFragment,
                )

                // 数据与隐私：点击进入独立页面（备份导入导出 + 隐私模式）
                addDestinationPreference(
                    R.string.data_privacy,
                    getString(R.string.data_privacy_summary),
                    R.drawable.ic_menu_reset,
                    R.id.action_settingsFragment_to_dataPrivacyFragment,
                )
            }

            // 4. 关于 (独立白色圆角矩形卡片，带 18dp 分栏间距)
            addCategory("") {
                isIconSpaceReserved = false

                addDestinationPreference(
                    R.string.about,
                    "版本信息、开源协议与团队",
                    R.drawable.ic_menu_feedback,
                    R.id.action_settingsFragment_to_aboutFragment,
                )
            }
            com.yuyan.imemodule.utils.CardPreferenceStyler.stylePreferenceScreen(this)
        }
    }
}
