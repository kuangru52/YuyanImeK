package com.yuyan.imemodule.adapter

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import com.yuyan.imemodule.R
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.data.theme.bds.BdsCapDrawable
import com.yuyan.imemodule.data.theme.bds.BdsSkinApplier
import com.yuyan.imemodule.data.theme.bds.BdsSkinRepository
import com.yuyan.imemodule.data.theme.bds.BdsVariant
import com.yuyan.imemodule.utils.StringUtils.sbc2dbcCase
import com.yuyan.imemodule.view.popup.AutoScaleTextView

/**
 * 拼音与侧边符号选择 Adapter
 */
class PrefixAdapter(
    context: Context?,
    var mDatas: Array<String>,
    var isPrefixs: Boolean = false,
    private val themeProvider: () -> Theme = { ThemeManager.activeTheme },
    var onSettingClick: (() -> Unit)? = null,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    /** 预览页要按“正在编辑的布局”取颜色；真实键盘留空，用当前实际布局 */
    var layoutModeProvider: (() -> Int)? = null

    /**
     * 预览页专用：点某一格胶囊回调它的格子位置和符号。
     * 只在预览页（KeyboardPreviewView 自己的 adapter 实例）赋值；
     * 真实键盘这一项永远是 null，所以绝不会顶掉 SwipeRecyclerView 的 item 点击。
     */
    var onPreviewItemClick: ((Int, String) -> Unit)? = null

    // 编辑器改色时主题对象会被替换；这里必须每次绑定实时取值，
    // 不能把创建时的 Theme 快照存下来。
    private val theme: Theme get() = themeProvider()

    var selectedIndex: Int = -1

    /**
     * 底筛（横向符号/拼音栏）一屏显示的数量：
     * 符号、笔画 5 个；拼音 3 个，避免长拼音挤成一团或折行。
     */
    var horizontalVisibleCount: Int = VISIBLE_COUNT

    /** 取某一项的符号，供预览页按点击位置选出单个胶囊 */
    fun labelAt(position: Int): String? = mDatas.getOrNull(position)

    companion object {
        private const val TYPE_SYMBOL = 0
        private const val TYPE_SETTING = 1

        /** 侧栏（顶栏、左栏、中栏、底栏）一屏固定显示 5 个 */
        private const val VISIBLE_COUNT = 5
    }

    private val inflater: LayoutInflater = LayoutInflater.from(context)
    private var mRecyclerView: RecyclerView? = null

    private var themeListenerRegistered = false
    private val themeListener = ThemeManager.OnThemeChangeListener {
        if (itemCount > 0) notifyDataSetChanged()
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        mRecyclerView = recyclerView
        if (!themeListenerRegistered) {
            ThemeManager.addOnChangedListener(themeListener)
            themeListenerRegistered = true
        }
        // 竖排侧栏高度第一次量出来（或随键盘高度变化）后重新绑定一次，
        // 否则首次绑定读到高度 0，会按屏幕高度的 28% 估一个偏大的项高，导致第 5 个被裁掉
        recyclerView.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val h = v.height
            v.post {
            }
            if (h > 0 && h != lastColumnHeight) {
                lastColumnHeight = h
                v.post { if (itemCount > 0) notifyDataSetChanged() }
            }
        }
    }

    private var lastColumnHeight = -1

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        mRecyclerView = null
        if (themeListenerRegistered) {
            ThemeManager.removeOnChangedListener(themeListener)
            themeListenerRegistered = false
        }
    }

    private fun getItemWidth(recyclerView: RecyclerView?, visibleCount: Int = VISIBLE_COUNT): Int {
        val ctx = recyclerView?.context ?: mRecyclerView?.context
        if (recyclerView == null && ctx == null) return 120
        val density = ctx?.resources?.displayMetrics?.density ?: 2f
        val totalWidth = recyclerView?.width?.takeIf { it > 0 }
            ?: com.yuyan.imemodule.singleton.EnvironmentSingleton.instance.skbWidth.takeIf { it > 0 }
            ?: ctx?.resources?.displayMetrics?.widthPixels ?: 1080
        val paddingLeft = recyclerView?.paddingLeft ?: 0
        val paddingRight = recyclerView?.paddingRight ?: 0
        val availableWidth = (totalWidth - paddingLeft - paddingRight).coerceAtLeast(1)
        val count = visibleCount.coerceAtLeast(1)
        // 每个 item 左右各留 2dp 间距，把间距预先从宽度里扣掉，
        // 保证一屏正好显示 count 个，不会挤出第 count+1 个的半个。
        val totalMargin = (count * 2 * 2 * density).toInt()
        return ((availableWidth - totalMargin) / count).coerceAtLeast(1)
    }

    private fun getItemHeight(recyclerView: RecyclerView?): Int {
        val ctx = recyclerView?.context ?: mRecyclerView?.context
        if (recyclerView == null && ctx == null) return 100
        val totalHeight = recyclerView?.height?.takeIf { it > 0 }
            ?: recyclerView?.layoutParams?.height?.takeIf { it > 0 }
            ?: ((ctx?.resources?.displayMetrics?.heightPixels ?: 1920) * 0.28f).toInt()
        val paddingTop = recyclerView?.paddingTop ?: 0
        val paddingBottom = recyclerView?.paddingBottom ?: 0
        val availableHeight = (totalHeight - paddingTop - paddingBottom).coerceAtLeast(1)
        // 竖排侧栏固定容纳 5 个：整栏等分，不留额外外边距，保证第 5 个不被裁掉
        return (availableHeight / VISIBLE_COUNT).coerceAtLeast(1)
    }

    /** 顶栏筛选胶囊条也要能右滑出设置齿轮：这时 isPrefixs 是 true，默认不会加设置项 */
    var showSettingEntry: Boolean = false

    fun updateData(
        newDatas: Array<String>,
        isPrefixs: Boolean = false,
        selectedIdx: Int = -1,
        horizontalCount: Int = VISIBLE_COUNT,
        settingEntry: Boolean = false,
    ) {
        if (this.isPrefixs == isPrefixs && this.selectedIndex == selectedIdx &&
            this.horizontalVisibleCount == horizontalCount &&
            this.showSettingEntry == settingEntry && this.mDatas.contentEquals(newDatas)
        ) {
            return
        }
        this.mDatas = newDatas
        this.isPrefixs = isPrefixs
        this.selectedIndex = selectedIdx
        this.horizontalVisibleCount = horizontalCount
        this.showSettingEntry = settingEntry
        notifyDataSetChanged()
    }

    private val hasSettingEntry: Boolean
        get() = onSettingClick != null && (!isPrefixs || showSettingEntry)

    override fun getItemViewType(position: Int): Int {
        if (hasSettingEntry && position == mDatas.size) {
            return TYPE_SETTING
        }
        return TYPE_SYMBOL
    }

    override fun getItemCount(): Int {
        return if (hasSettingEntry) mDatas.size + 1 else mDatas.size
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        if (viewType == TYPE_SETTING) {
            val isHorizontal = (parent as? RecyclerView)?.layoutManager?.canScrollHorizontally() == true
            val density = parent.context.resources.displayMetrics.density
            val ivAddSymbol = ImageView(parent.context).apply {
                setPadding((6 * density).toInt(), (6 * density).toInt(), (6 * density).toInt(), (6 * density).toInt())
                setImageResource(R.drawable.ic_menu_setting)
                layoutParams = LinearLayout.LayoutParams((36 * density).toInt(), (36 * density).toInt())
                drawable?.setTint(theme.keyTextColor)
            }
            val container = LinearLayout(parent.context).apply {
                if (isHorizontal) {
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    ).apply {
                        val margin = (4 * density).toInt()
                        setMargins(margin, margin, margin, margin)
                    }
                } else {
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        val margin = (4 * density).toInt()
                        setMargins(margin, (8 * density).toInt(), margin, (8 * density).toInt())
                    }
                }
                gravity = Gravity.CENTER
                addView(ivAddSymbol)
            }
            return SettingHolder(container, ivAddSymbol)
        }

        val view = inflater.inflate(R.layout.sdk_item_list_alpha_symbol_noraml, parent, false)
        val recyclerView = (parent as? RecyclerView) ?: mRecyclerView
        if (recyclerView?.layoutManager?.canScrollHorizontally() == true) {
            val itemWidth = getItemWidth(recyclerView, horizontalVisibleCount)
            view.layoutParams = RecyclerView.LayoutParams(
                itemWidth,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            view.setPadding(0, 0, 0, 0)
        } else {
            view.layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        return SymbolTypeHolder(view)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is SettingHolder) {
            holder.ivSetting.drawable?.setTint(theme.keyTextColor)
            holder.ivSetting.setOnClickListener { onSettingClick?.invoke() }
            return
        }
        if (holder is SymbolTypeHolder && position in mDatas.indices) {
            val rv = mRecyclerView ?: (holder.itemView.parent as? RecyclerView)
            val isHorizontal = rv?.layoutManager?.canScrollHorizontally() == true
            val density = holder.itemView.context.resources.displayMetrics.density
            val isSelected = position == selectedIndex
            val isLx17 = com.yuyan.imemodule.manager.InputModeSwitcher.skbLayout == com.yuyan.imemodule.manager.InputModeSwitcher.MASK_SKB_LAYOUT_LX17
            val isQwertyPinyin = com.yuyan.imemodule.manager.InputModeSwitcher.skbLayout == com.yuyan.imemodule.manager.InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_PINYIN
            val prefixMode = com.yuyan.imemodule.prefs.AppPrefs.getInstance().keyboardSetting.lx17PrefixMode.getValue()
            val isStrokeFilterEnabled = com.yuyan.imemodule.prefs.AppPrefs.getInstance().keyboardSetting.filterMode.getValue() == com.yuyan.imemodule.prefs.behavior.FilterMode.STROKE
            val label = mDatas[position]

            // 严格区分顶筛模式与左筛、中筛、底筛模式
            val isTopFilterMode = if (isLx17) {
                prefixMode == com.yuyan.imemodule.prefs.behavior.Lx17PrefixMode.Top
            } else if (isQwertyPinyin) {
                isStrokeFilterEnabled
            } else {
                isHorizontal && isPrefixs
            }

            // 顶筛胶囊的常态底色（未选中时为 null，表示这类栏位本来就没有胶囊底）
            var capsuleFillColor: Int? = null

            if (isTopFilterMode) {
                // 1. 顶筛模式（乱序17顶筛、拼音全键/小鹤双拼首笔筛选）：
                // 专属绘制 5 个带清晰 14dp 圆角与外框的独立胶囊型按键
                val ctx = holder.itemView.context
                val layoutKey = com.yuyan.imemodule.manager.SlideUpSymbolManager.getLayoutKey(
                    layoutModeProvider?.invoke()
                        ?: com.yuyan.imemodule.manager.InputModeSwitcher.skbLayout
                )
                // 颜色一律按「第几格」取，不按符号文字取：
                // ① 用户把这一格的符号改成别的字符后，仍是同一格、同一个颜色（不会再掉回主题默认色）；
                // ② 这一格换成笔画（一丨丿丶乙）时也用本格的颜色，不会跟着字形变。
                val customColor = com.yuyan.imemodule.manager.SingleKeyColorManager
                    .getSideSymbolColorBySlot(ctx, layoutKey, position)
                    // 主题里也可以逐个指定 5 个胶囊的颜色（第 1 个到第 5 个），这里做兜底
                    ?: com.yuyan.imemodule.data.theme.parseThemeColorHex(
                        theme.sideSymbolColors.getOrNull(position)
                    )
                val itemWidth = getItemWidth(rv)
                val itemMargin = (2 * density).toInt()
                val lp = (holder.itemView.layoutParams as? RecyclerView.LayoutParams)
                    ?: RecyclerView.LayoutParams(itemWidth, ViewGroup.LayoutParams.MATCH_PARENT)
                lp.width = itemWidth
                lp.setMargins(itemMargin, itemMargin, itemMargin, itemMargin)
                holder.itemView.layoutParams = lp
                val paddingPx = (4 * density).toInt()
                holder.tvSymbolType.setPadding(0, paddingPx, 0, paddingPx)
                holder.tvSymbolType.gravity = Gravity.CENTER

                // 常态一律是普通底色：不再用「选中」常亮（那样松手后颜色不会恢复）。
                // 笔画筛选进行到第几笔，由候选栏的笔画序列显示，胶囊只负责按下反馈。
                val capsuleFill = if (customColor != null) {
                    // 单个符号胶囊的自定义颜色（按键客制化里逐个设的）
                    customColor
                } else {
                    val bg = theme.sideSymbolKeyBackgroundColor
                    if (bg != 0 && (bg and 0xFF000000.toInt()) != 0) {
                        bg
                    } else if (theme.keyBackgroundColor != 0 && (theme.keyBackgroundColor and 0xFF000000.toInt()) != 0) {
                        theme.keyBackgroundColor
                    } else {
                        if (theme.isDark) 0x44FFFFFF.toInt() else 0x22000000.toInt()
                    }
                }

                // 跟普通按键一样受「按键不透明度」控制，顶筛胶囊不能是死板的不透明色
                capsuleFillColor = applyKeyAlpha(capsuleFill)
                holder.tvSymbolType.background = roundRectFill(capsuleFillColor!!, 14f * density)
            } else if (isHorizontal) {
                // 2. 底筛模式（乱序17底筛）：横向布局，无胶囊框，文本居中，
                // 一屏正好显示 horizontalVisibleCount 个（符号/笔画 5、拼音 3），
                // 每个左右留 2dp 间距，第 N+1 个不会再露半个进来
                val count = horizontalVisibleCount
                val itemWidth = getItemWidth(rv, count)
                val itemMargin = (2 * density).toInt()
                val lp = (holder.itemView.layoutParams as? RecyclerView.LayoutParams)
                    ?: RecyclerView.LayoutParams(itemWidth, ViewGroup.LayoutParams.MATCH_PARENT)
                lp.width = itemWidth
                lp.setMargins(itemMargin, 0, itemMargin, 0)
                holder.itemView.layoutParams = lp
                holder.tvSymbolType.setPadding(0, 0, 0, 0)
                holder.tvSymbolType.gravity = Gravity.CENTER
                holder.tvSymbolType.background = null
            } else {
                // 3. 竖排模式（拼音9键侧边栏 / 乱序17左筛、中筛）：
                // 宽度 MATCH_PARENT，高度为整栏的 1/5，文本居中浮在底层大底板上，无胶囊框
                if (rv != null) {
                    val itemHeight = getItemHeight(rv)
                    if (itemHeight > 0) {
                        val lp = (holder.itemView.layoutParams as? RecyclerView.LayoutParams)
                            ?: RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, itemHeight)
                        lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                        lp.height = itemHeight
                        // 外边距为 0，5 个加起来正好等于整栏高度，第 5 个不会被挤出可视区
                        lp.setMargins(0, 0, 0, 0)
                        holder.itemView.layoutParams = lp
                    }
                }
                holder.tvSymbolType.setPadding(0, 0, 0, 0)
                holder.tvSymbolType.gravity = Gravity.CENTER
                holder.tvSymbolType.background = null
            }
            holder.tvSymbolType.setText(sbc2dbcCase(label))
            // 文字色也只用常态色：常亮/加粗会让「松手恢复」看起来失败
            holder.tvSymbolType.setTextColor(theme.sideSymbolKeyTextColor)
            holder.tvSymbolType.typeface = android.graphics.Typeface.DEFAULT

            // 按下颜色 + 松手恢复：这 5 个胶囊（以及侧边、底筛符号）要和下方按键一样有触摸反馈。
            // 常态色叠一层【侧边符号区】按键按下高亮色，松手时换回常态色。
            val restFill = capsuleFillColor
            val cornerPx = if (isTopFilterMode) 14f * density else 8f * density
            val pressOverlay = theme.sideSymbolKeyPressColor
            val pressedFill = if (restFill != null) {
                androidx.core.graphics.ColorUtils.compositeColors(pressOverlay, restFill)
            } else {
                pressOverlay
            }
            val restBg = restFill?.let { roundRectFill(it, cornerPx) }
            val pressBg = roundRectFill(pressedFill, cornerPx)
            holder.itemView.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> holder.tvSymbolType.background = pressBg
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        holder.tvSymbolType.background = restBg
                }
                false
            }

            val previewHandler = onPreviewItemClick
            if (previewHandler != null) {
                holder.itemView.setOnClickListener { previewHandler.invoke(position, label) }
            }
        }
    }

    /** 圆角纯色底：胶囊用 14dp，无胶囊框的符号栏用 8dp，只为按下那一刻的即时反馈 */
    private fun roundRectFill(color: Int, cornerPx: Float): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = cornerPx
            setColor(color)
        }

    /** 与 TextKeyboard 一致的按键透明度换算，保证顶筛胶囊和其它按键同步 */
    private fun applyKeyAlpha(color: Int): Int {
        val factor = com.yuyan.imemodule.prefs.AppPrefs.getInstance().keyboardBlur.keyAlpha.getValue() / 100f
        val a = (android.graphics.Color.alpha(color) * factor).toInt().coerceIn(0, 255)
        return android.graphics.Color.argb(a, android.graphics.Color.red(color), android.graphics.Color.green(color), android.graphics.Color.blue(color))
    }

    inner class SymbolTypeHolder(view: View) : RecyclerView.ViewHolder(view) {
        var tvSymbolType: AutoScaleTextView = view.findViewById(android.R.id.text1)
        init {
            // 关掉 TextView 自带的滚动条：它会在首帧把一条小灰条画在胶囊右边缘，
            // 约两秒后随滚动条淡出才消失（预览里看起来像两根竖线）。
            view.isVerticalScrollBarEnabled = false
            view.isHorizontalScrollBarEnabled = false
            tvSymbolType.isVerticalScrollBarEnabled = false
            tvSymbolType.isHorizontalScrollBarEnabled = false
            tvSymbolType.scaleMode = AutoScaleTextView.Mode.Proportional
            tvSymbolType.gravity = Gravity.CENTER
            tvSymbolType.setTextColor(theme.sideSymbolKeyTextColor)
            // 一律单行：拼音再长也只在格子内横向缩放，不会折成两行
            tvSymbolType.maxLines = 1
            tvSymbolType.isSingleLine = true
        }
    }

    inner class SettingHolder(view: View, val ivSetting: ImageView) : RecyclerView.ViewHolder(view)
}
