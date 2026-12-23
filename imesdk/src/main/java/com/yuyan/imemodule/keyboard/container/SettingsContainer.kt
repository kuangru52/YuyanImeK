package com.yuyan.imemodule.keyboard.container

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.yuyan.imemodule.R
import com.yuyan.imemodule.adapter.MenuAdapter
import com.yuyan.imemodule.application.CustomConstant
import com.yuyan.imemodule.data.menuSkbFunsPreset
import com.yuyan.imemodule.data.soundMuteMenuLabel
import com.yuyan.imemodule.data.soundMuteMenuItem
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager.activeTheme
import com.yuyan.imemodule.database.DataBaseKT
import com.yuyan.imemodule.database.entry.SkbFun
import com.yuyan.imemodule.entity.SkbFunItem
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.prefs.InputFeedbacks
import com.yuyan.imemodule.prefs.behavior.DoublePinyinSchemaMode
import com.yuyan.imemodule.prefs.behavior.Lx17SchemaMode
import com.yuyan.imemodule.prefs.behavior.SkbMenuMode
import com.yuyan.imemodule.service.InputDispatcher
import com.yuyan.imemodule.service.SchemePickerPopup
import com.yuyan.imemodule.utils.AppUtil
import com.yuyan.imemodule.utils.InputMethodUtil
import com.yuyan.imemodule.utils.KeyboardLoaderUtil
import com.yuyan.imemodule.singleton.EnvironmentSingleton
import com.yuyan.imemodule.keyboard.InputView
import com.yuyan.imemodule.keyboard.KeyboardManager
import com.yuyan.imemodule.keyboard.Lx17Scheme
import com.yuyan.imemodule.manager.layout.CustomGridLayoutManager
import splitties.dimensions.dp
import kotlin.math.max
import java.util.Collections
import java.util.LinkedList

/**
 * 设置键盘容器
 *
 * 设置键盘、切换键盘界面容器。使用RecyclerView + GridLayoutManager。
 */
@SuppressLint("ViewConstructor")
class SettingsContainer(context: Context, inputView: InputView) : BaseContainer(context, inputView) {
    private var mRVMenuLayout: RecyclerView? = null
    private var mTheme: Theme? = null
    var adapter:MenuAdapter? = null
    val funItems: MutableList<SkbFunItem> = LinkedList()   //键盘菜单对象
    init {
        initView(context)
    }

    /**
     * 菜单面板每行图标数。
     *
     * 旧算法是「键盘宽度 / 100dp」取整：同样 1080p 的机器，density 稍大（dp 宽度更小）就会从 4 列掉成 3 列，
     * 甚至同尺寸同分辨率的机器也会因为「显示大小/字体缩放」不同而算出不同列数。
     * 现在手机上固定 4 列，只有平板这类超宽屏（≥600dp）才按 100dp 一列向上递增。
     */
    private fun menuColumnCount(): Int {
        val width = EnvironmentSingleton.instance.skbWidth
        if (width < dp(600)) return 4
        return max(4, width / dp(100))
    }

    private fun initView(context: Context) {
        mTheme = activeTheme
        mRVMenuLayout = RecyclerView(context)
        mRVMenuLayout!!.setHasFixedSize(true)
        mRVMenuLayout!!.setItemAnimator(null)
        val count = menuColumnCount()
        val layoutManager = CustomGridLayoutManager(context, count)
        mRVMenuLayout!!.setLayoutManager(layoutManager)
        val layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            topToTop = LayoutParams.PARENT_ID
            bottomToBottom = LayoutParams.PARENT_ID
            startToStart = LayoutParams.PARENT_ID
            endToEnd = LayoutParams.PARENT_ID
        }
        mRVMenuLayout!!.layoutParams = layoutParams
        this.addView(mRVMenuLayout)
    }

    var isSelectModeView = false
    var isDragEnabled = false

    /**
     * 弹出键盘设置界面
     */
    fun showSettingsView() {
        isSelectModeView = false
        isDragEnabled = false
        funItems.clear()
        for(item in DataBaseKT.instance.skbFunDao().getAllMenu()){
            val skbMenuMode = menuSkbFunsPreset[SkbMenuMode.decode(item.name)]
            if(skbMenuMode != null){
                // 「静音30分」按钮文案随剩余时间变化，用独立条目，避免污染共享的预置菜单
                funItems.add(if (skbMenuMode.skbMenuMode == SkbMenuMode.Feedback) soundMuteMenuItem() else skbMenuMode)
            }
        }
        if (funItems.none { it.skbMenuMode == SkbMenuMode.Theme }) {
            menuSkbFunsPreset[SkbMenuMode.Theme]?.let { funItems.add(it) }
        }
        if (funItems.none { it.skbMenuMode == SkbMenuMode.Custom }) {
            menuSkbFunsPreset[SkbMenuMode.Custom]?.let { funItems.add(it) }
        }
        if (funItems.none { it.skbMenuMode == SkbMenuMode.VoiceInput }) {
            menuSkbFunsPreset[SkbMenuMode.VoiceInput]?.let { funItems.add(it) }
        }

        // 严格按照用户指定的顺序列队重排！
        val preferredOrder = listOf(
            SkbMenuMode.Phrases,          // 1. 常用语
            SkbMenuMode.Settings,         // 2. 设置
            SkbMenuMode.KeyboardHeight,   // 3. 键盘调节
            SkbMenuMode.VoiceInput,       // 4. 语音输入
            SkbMenuMode.Theme,            // 5. 主题皮肤
            SkbMenuMode.OneHanded,        // 6. 单手模式
            SkbMenuMode.Feedback,         // 7. 按键效果
            SkbMenuMode.Mnemonic,         // 8. 双拼提示
            SkbMenuMode.FloatKeyboard,    // 9. 悬浮键盘
            SkbMenuMode.NumberRow,        // 10. 数字行
            SkbMenuMode.JianFan,          // 11. 繁体输入
            SkbMenuMode.Custom,           // 12. 定制工具栏
        )
        funItems.sortBy { item ->
            val idx = preferredOrder.indexOf(item.skbMenuMode)
            if (idx != -1) idx else 100
        }

        adapter = MenuAdapter(context, funItems)
        adapter?.setOnItemClickLitener { _: RecyclerView.Adapter<*>?, _: View?, position: Int ->
            inputView.onSettingsMenuClick(funItems[position].skbMenuMode)
        }
        mRVMenuLayout!!.setAdapter(adapter)
        startMuteCountdown()
    }

    // --- 「静音30分」按钮倒计时刷新 ---
    private val muteCountdownRunnable = object : Runnable {
        override fun run() {
            refreshMuteMenuItem()
            if (InputFeedbacks.isTemporaryMuteActive()) {
                postDelayed(this, 1_000L)
            }
        }
    }

    /** 静音中时每秒刷新「静音30分」按钮上的剩余时间；未静音则停止刷新 */
    private fun startMuteCountdown() {
        removeCallbacks(muteCountdownRunnable)
        refreshMuteMenuItem()
        if (InputFeedbacks.isTemporaryMuteActive()) {
            postDelayed(muteCountdownRunnable, 1_000L)
        }
    }

    private fun refreshMuteMenuItem() {
        val index = funItems.indexOfFirst { it.skbMenuMode == SkbMenuMode.Feedback }
        if (index < 0) return
        val item = funItems[index]
        val label = soundMuteMenuLabel()
        if (item.funName != label) {
            item.funName = label
            if (!isDragEnabled) adapter?.notifyItemChanged(index)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(muteCountdownRunnable)
        SchemePickerPopup.dismiss()
        super.onDetachedFromWindow()
    }

    fun enableDragItem(enable: Boolean) {
        isDragEnabled = enable
        if (enable) {
            val itemTouchHelper = ItemTouchHelper(object : ItemTouchHelper.Callback() {
                override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int {
                    return makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.START or ItemTouchHelper.END, 0)
                }
                override fun onMove(recyclerView: RecyclerView, oldHolder: RecyclerView.ViewHolder, targetHolder: RecyclerView.ViewHolder): Boolean {
                    //使用集合工具类Collections，分别把中间所有的item的位置重新交换
                    val fromPosition: Int = oldHolder.bindingAdapterPosition //得到拖动ViewHolder的position
                    val toPosition: Int = targetHolder.bindingAdapterPosition //得到目标ViewHolder的position
                    if (fromPosition < toPosition) {
                        for (i in fromPosition until toPosition) {
                            Collections.swap(funItems, i, i + 1)
                        }
                    } else {
                        for (i in fromPosition downTo toPosition + 1) {
                            Collections.swap(funItems, i, i - 1)
                        }
                    }
                    adapter?.notifyItemMoved(fromPosition, toPosition)
                    funItems.forEachIndexed {index, item ->
                        DataBaseKT.instance.skbFunDao().update(SkbFun(name = item.skbMenuMode.name, isKeep = 0, position = index))
                    }
                    return true
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

                override fun canDropOver(recyclerView: RecyclerView, current: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = true

                override fun isLongPressDragEnabled() = false
            })

            adapter?.dragOverListener = object : MenuAdapter.DragOverListener {
                override fun startDragItem(holder: RecyclerView.ViewHolder) {
                    itemTouchHelper.startDrag(holder)
                }
                override fun onOptionClick(parent: RecyclerView.Adapter<*>?, v: SkbFunItem, position: Int) {
                    if (com.yuyan.imemodule.manager.SkbMenuOrderManager.isInBarMenu(v.skbMenuMode)) {
                        com.yuyan.imemodule.manager.SkbMenuOrderManager.removeBarMenu(v.skbMenuMode)
                    } else {
                        com.yuyan.imemodule.manager.SkbMenuOrderManager.addBarMenu(v.skbMenuMode)
                    }
                    inputView.updateCandidateBar()
                    adapter?.notifyItemChanged(position)
                }
            }
            itemTouchHelper.attachToRecyclerView(mRVMenuLayout)
        } else {
            adapter?.dragOverListener = null
        }
        adapter?.notifyDataSetChanged()
    }

    /**
     * 弹出键盘界面
     */
    fun showSkbSelelctModeView() {
        isSelectModeView = true
        isDragEnabled = false
        SchemePickerPopup.dismiss()
        funItems.clear()
        funItems.add(
            SkbFunItem(
                mContext.getString(R.string.keyboard_name_t9),
                R.drawable.selece_input_mode_py9,
                SkbMenuMode.PinyinT9
            )
        )
        funItems.add(
            SkbFunItem(
                mContext.getString(R.string.keyboard_name_pinyin_14),
                R.drawable.selece_input_mode_lx17,
                SkbMenuMode.Pinyin14
            )
        )
        funItems.add(
            SkbFunItem(
                mContext.getString(R.string.keyboard_name_cn26),
                R.drawable.selece_input_mode_py26,
                SkbMenuMode.Pinyin26Jian
            )
        )
        val doublePYSchemaMode = AppPrefs.getInstance().input.doublePYSchemaMode.getValue()
        val doublePinyinSchemaName = when (doublePYSchemaMode) {
            DoublePinyinSchemaMode.flypy -> R.string.double_pinyin_flypy_plus
            DoublePinyinSchemaMode.natural -> R.string.double_pinyin_natural
            DoublePinyinSchemaMode.abc -> R.string.double_pinyin_abc
            DoublePinyinSchemaMode.mspy -> R.string.double_pinyin_mspy
            DoublePinyinSchemaMode.sogou -> R.string.double_pinyin_sougou
            DoublePinyinSchemaMode.ziguang -> R.string.double_pinyin_ziguang
            DoublePinyinSchemaMode.shoudao -> R.string.double_pinyin_shoudao
        }
        funItems.add(
            SkbFunItem(
                mContext.getString(doublePinyinSchemaName),
                R.drawable.selece_input_mode_dpy26,
                SkbMenuMode.Pinyin26Double
            )
        )
        funItems.add(
            SkbFunItem(
                // 17 键上挂的是乱序17 还是格道17，直接在面板上标出来，免得看不出当前是哪套
                mContext.getString(R.string.keyboard_name_pinyin_lx_17) + "·" +
                        mContext.getString(
                            if (Lx17Scheme.isGedao) R.string.lx17_schema_gedao
                            else R.string.lx17_schema_ls17
                        ),
                R.drawable.selece_input_mode_lx17,
                SkbMenuMode.PinyinLx17
            )
        )
        // 格道17 与乱序17 共用这一套 17 键键盘，用「输入设置 → 17键双拼方案」切换，不再单列一个入口

        funItems.add(
            SkbFunItem(
                mContext.getString(R.string.keyboard_name_stroke),
                R.drawable.selece_input_mode_stroke,
                SkbMenuMode.PinyinStroke
            )
        )
        funItems.add(
            SkbFunItem(
                // 面板上叫「语音键盘」，与工具栏菜单里的「语音输入」区分
                mContext.getString(R.string.keyboard_name_voice),
                R.drawable.ic_menu_voice,
                SkbMenuMode.VoiceInput
            )
        )
        funItems.add(
            SkbFunItem(
                "切换输入法",
                R.drawable.ic_menu_language,
                SkbMenuMode.SwitchIME
            )
        )
        val count = menuColumnCount()
        val layoutManager = CustomGridLayoutManager(context, count).apply {
            spanSizeLookup = object : androidx.recyclerview.widget.GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int {
                    val total = funItems.size
                    val remainder = total % count
                    if (remainder > 0 && position >= total - remainder) {
                        return count / remainder
                    }
                    return 1
                }
            }
        }
        mRVMenuLayout!!.layoutManager = layoutManager

        adapter = MenuAdapter(context, funItems)
        adapter?.setOnItemClickLitener { _: RecyclerView.Adapter<*>?, _: View?, position: Int ->
            onKeyboardMenuClick(funItems[position])
        }
        // 长按「小鹤双拼 / 17键」就地选方案，弹窗位置与「删除自造词」一致
        adapter?.setOnItemLongClickListener { _: RecyclerView.Adapter<*>?, _: View?, position: Int ->
            showSchemePickerFor(funItems[position])
        }
        mRVMenuLayout!!.setAdapter(adapter)
    }

    /**
     * 长按切换面板里的「小鹤双拼」或「17键」时，弹出对应双拼方案的选择框。
     *
     * 弹窗沿用「删除自造词」那套（非聚焦 PopupWindow，以键盘视图为中心）。
     * 选中哪一项就直接按那套方案进入键盘，不再需要「取消」二次确认。
     *
     * @return true 表示这次长按已被消费
     */
    private fun showSchemePickerFor(item: SkbFunItem): Boolean {
        val ctx = inputView.context
        when (item.skbMenuMode) {
            SkbMenuMode.Pinyin26Double -> {
                // 全键双拼：方案决定「键→韵母」映射，键面助记也跟着变
                val current = AppPrefs.getInstance().input.doublePYSchemaMode.getValue()
                val modes = listOf(
                    DoublePinyinSchemaMode.flypy to R.string.double_pinyin_flypy_plus,
                    DoublePinyinSchemaMode.natural to R.string.double_pinyin_natural,
                    DoublePinyinSchemaMode.abc to R.string.double_pinyin_abc,
                    DoublePinyinSchemaMode.mspy to R.string.double_pinyin_mspy,
                    DoublePinyinSchemaMode.sogou to R.string.double_pinyin_sougou,
                    DoublePinyinSchemaMode.ziguang to R.string.double_pinyin_ziguang,
                    DoublePinyinSchemaMode.shoudao to R.string.double_pinyin_shoudao
                )
                SchemePickerPopup.show(
                    anchor = inputView,
                    title = ctx.getString(R.string.double_pinyin_schema_mode),
                    options = modes.map { ctx.getString(it.second) },
                    selectedIndex = modes.indexOfFirst { it.first == current }
                ) { index ->
                    val picked = modes.getOrNull(index) ?: return@show
                    val mode = picked.first
                    AppPrefs.getInstance().input.doublePYSchemaMode.setValue(mode)
                    // 键面助记、26 键双拼码表、引擎 schema 必须一起换。
                    // 只换键面不换引擎，就会出现「助记已经改成新方案、出字还是旧方案」的错位。
                    applySchemeChoice(
                        InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_PINYIN,
                        CustomConstant.SCHEMA_ZH_DOUBLE_FLYPY + mode,
                        ctx.getString(picked.second)
                    )
                }
                return true
            }
            SkbMenuMode.PinyinLx17 -> {
                // 17 键：乱序17 与格道17 共用同一套格子，只有键位映射不同
                val current = Lx17Scheme.mode()
                val modes = listOf(
                    Lx17SchemaMode.ls17 to R.string.lx17_schema_ls17,
                    Lx17SchemaMode.gedao to R.string.lx17_schema_gedao
                )
                SchemePickerPopup.show(
                    anchor = inputView,
                    title = ctx.getString(R.string.lx17_schema_mode_title),
                    options = modes.map { ctx.getString(it.second) },
                    selectedIndex = modes.indexOfFirst { it.first == current }
                ) { index ->
                    val picked = modes.getOrNull(index) ?: return@show
                    val mode = picked.first
                    AppPrefs.getInstance().input.lx17SchemaMode.setValue(mode)
                    // 乱序17 / 格道17 共用同一套键位格子，但声韵映射不同：
                    // 只换键面而不换引擎 schema，就会出现「键面写 iang、出字是 ang」
                    applySchemeChoice(
                        InputModeSwitcher.MASK_SKB_LAYOUT_LX17,
                        mode.rimeId,
                        ctx.getString(picked.second)
                    )
                }
                return true
            }
            else -> return false
        }
    }

    /**
     * 选完方案就地进键盘：关弹窗 → 写偏好 → 换 rime 方案（force）→ 重建键面 → 收起切换面板 → 提示所选项。
     *
     * 走的是和面板里点普通模式完全相同的一条路（[InputModeSwitcher.switchModeForSetting]），
     * 保证「键面助记 / 双拼码表 / 引擎 schema」永远是同一套方案，不会再出现只换键面的半切换。
     *
     * [schemeLabel] 是给用户看的方案名（如「格道17」），回到主键盘后用键盘内轻提示显示，
     * 和「静音30分」用的是同一套 [InputView.showTransientTip]，不用系统 Toast。
     */
    private fun applySchemeChoice(layout: Int, schemaId: String, schemeLabel: String) {
        SchemePickerPopup.dismiss()
        val targetType = when (layout) {
            InputModeSwitcher.MASK_SKB_LAYOUT_LX17 -> KeyboardManager.KeyboardType.LX17
            else -> KeyboardManager.KeyboardType.QWERTY
        }
        InputModeSwitcher.switchModeForSetting(Pair(layout, schemaId))
        KeyboardManager.instance.clearNonMainKeyboards(targetType)
        KeyboardManager.instance.switchKeyboard()
        inputView.resetToIdleState()
        inputView.showTransientTip(
            inputView.context.getString(R.string.scheme_switched_tip, schemeLabel)
        )
    }

    private fun onKeyboardMenuClick(data: SkbFunItem) {
        if (inputView.imeService.isSpaceVoiceActive) {
            inputView.imeService.stopSpaceVoiceRecognition()
        }
        if (data.skbMenuMode == SkbMenuMode.VoiceInput) {
            InputModeSwitcher.switchModeForSetting(Pair(InputModeSwitcher.MASK_SKB_LAYOUT_VOICE, CustomConstant.SCHEMA_ZH_T9))
            KeyboardManager.instance.clearNonMainKeyboards(KeyboardManager.KeyboardType.VOICE)
            KeyboardManager.instance.switchKeyboard()
            inputView.resetToIdleState()
            return
        }
        if (data.skbMenuMode == SkbMenuMode.SwitchIME) {
            InputMethodUtil.showPicker()
            return
        }
        val value = when (data.skbMenuMode) {
            SkbMenuMode.Pinyin26Jian -> Pair(InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_PINYIN, CustomConstant.SCHEMA_ZH_QWERTY)
            // 17 键：乱序17 / 格道17 共用同一套键盘，具体方案由「输入设置 → 17键双拼方案」决定
            SkbMenuMode.PinyinLx17 -> Pair(InputModeSwitcher.MASK_SKB_LAYOUT_LX17, Lx17Scheme.rimeId())
            SkbMenuMode.PinyinStroke -> Pair(InputModeSwitcher.MASK_SKB_LAYOUT_STROKE, CustomConstant.SCHEMA_ZH_STROKE)
            // 14 键全拼：全拼方案，走拼音全键同一套 qwerty 码表
            SkbMenuMode.Pinyin14 -> Pair(InputModeSwitcher.MASK_SKB_LAYOUT_PINYIN14, CustomConstant.SCHEMA_ZH_PINYIN14)
            SkbMenuMode.Pinyin26Double -> Pair(InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_PINYIN, CustomConstant.SCHEMA_ZH_DOUBLE_FLYPY + AppPrefs.getInstance().input.doublePYSchemaMode.getValue())
            else -> Pair(InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN, CustomConstant.SCHEMA_ZH_T9)
        }
        val targetType = when (value.first) {
            InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_PINYIN -> KeyboardManager.KeyboardType.QWERTY
            InputModeSwitcher.MASK_SKB_LAYOUT_LX17 -> KeyboardManager.KeyboardType.LX17
            InputModeSwitcher.MASK_SKB_LAYOUT_STROKE -> KeyboardManager.KeyboardType.STROKE
            InputModeSwitcher.MASK_SKB_LAYOUT_PINYIN14 -> KeyboardManager.KeyboardType.PINYIN14
            else -> KeyboardManager.KeyboardType.T9
        }
        InputModeSwitcher.switchModeForSetting(value)
        KeyboardManager.instance.clearNonMainKeyboards(targetType)
        KeyboardManager.instance.switchKeyboard()
        inputView.resetToIdleState()
    }
}