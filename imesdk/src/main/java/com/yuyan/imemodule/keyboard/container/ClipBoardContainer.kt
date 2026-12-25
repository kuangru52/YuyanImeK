package com.yuyan.imemodule.keyboard.container

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.yuyan.imemodule.R
import com.yuyan.imemodule.adapter.ClipBoardAdapter
import com.yuyan.imemodule.application.CustomConstant
import com.yuyan.imemodule.data.theme.ThemeManager.activeTheme
import com.yuyan.imemodule.database.DataBaseKT
import com.yuyan.imemodule.database.entry.Clipboard
import com.yuyan.imemodule.keyboard.InputView
import com.yuyan.imemodule.keyboard.KeyboardManager
import com.yuyan.imemodule.libs.recyclerview.SwipeRecyclerView
import com.yuyan.imemodule.prefs.behavior.SkbMenuMode
import com.yuyan.imemodule.singleton.EnvironmentSingleton.Companion.instance
import com.yuyan.imemodule.service.PhraseLayoutPopup
import com.yuyan.imemodule.utils.AppUtil
import com.yuyan.imemodule.utils.DevicesUtils
import com.yuyan.inputmethod.PhraseLayoutKey
import com.yuyan.inputmethod.PhraseLayoutStore
import splitties.dimensions.dp
import splitties.views.textResource

/**
 * 粘贴板列表键盘容器 (选中【常用语】时右侧空白处显示加号图标，支持手动添加常用语)
 */
@SuppressLint("ViewConstructor")
class ClipBoardContainer(context: Context, inputView: InputView) : BaseContainer(context, inputView) {
    private val mRVSymbolsView: SwipeRecyclerView = SwipeRecyclerView(context)
    private var mTVLabel: TextView? = null
    private var itemMode: SkbMenuMode = SkbMenuMode.ClipBoard
    private lateinit var innerRoot: LinearLayout
    private lateinit var tabLayout: TabHeaderLayout
    private lateinit var normalTabsContainer: LinearLayout
    private lateinit var multiSelectTopContainer: LinearLayout
    private lateinit var tabClipboard: TextView
    private lateinit var tabPhrases: TextView
    private lateinit var btnAddPhrases: ImageView
    private lateinit var btnSelectAll: TextView
    private lateinit var btnDeleteSelected: TextView
    private lateinit var btnCancelSelect: TextView
    private lateinit var overlayHost: FrameLayout
    private lateinit var rowActionPanel: LinearLayout
    private lateinit var rowBtnPin: ImageView
    private lateinit var rowBtnDelete: ImageView
    private var rowActionIndex = -1
    private var currentAdapter: ClipBoardAdapter? = null

    init {
        initView(context)
    }

    private fun initView(context: Context) {
        innerRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        // 顶部总标题栏 (左侧为【剪贴板】【常用语】，右侧为常用语加号/多选按钮)
        // 高度写死 32dp：指示线由它自己在 onDraw 里画，不依赖子 View 测量
        tabLayout = TabHeaderLayout(context).apply {
            setPadding(dp(12), dp(4), dp(12), dp(4))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(32))
        }

        // 1. 左侧标签容器：【剪贴板】 【常用语】 (绝对对齐左侧)
        normalTabsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.WRAP_CONTENT, RelativeLayout.LayoutParams.WRAP_CONTENT).apply {
                addRule(RelativeLayout.ALIGN_PARENT_START, RelativeLayout.TRUE)
                addRule(RelativeLayout.CENTER_VERTICAL, RelativeLayout.TRUE)
            }
        }

        tabClipboard = TextView(context).apply {
            text = "剪切板"
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(2), dp(12), dp(4))
            setOnClickListener {
                showClipBoardView(SkbMenuMode.ClipBoard)
            }
        }

        tabPhrases = TextView(context).apply {
            text = "常用语"
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(2), dp(12), dp(4))
            setOnClickListener {
                showClipBoardView(SkbMenuMode.Phrases)
            }
        }

        normalTabsContainer.addView(tabClipboard)
        normalTabsContainer.addView(tabPhrases)

        val textColor = activeTheme.keyTextColor

        // 2. 常用语右侧设置按钮 (进入 设置 → 用户词库 → 常用语，编辑/添加短语)
        // 尺寸与下边条目行的展开箭头一致（26dp 框、4dp 内边距），右边沿对齐
        btnAddPhrases = ImageView(context).apply {
            id = generateViewId()
            setImageResource(R.drawable.ic_menu_setting)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = RelativeLayout.LayoutParams(dp(26), dp(26)).apply {
                addRule(RelativeLayout.ALIGN_PARENT_END, RelativeLayout.TRUE)
                addRule(RelativeLayout.CENTER_VERTICAL, RelativeLayout.TRUE)
                marginEnd = dp(4)
            }
            drawable?.setTint(textColor)
            visibility = GONE // 默认隐藏，仅在【常用语】选项卡下且非多选模式时显示
            setOnClickListener {
                AppUtil.launchSettingsToPhrases(context)
            }
        }

        // 3. 右侧多选模式下的按钮容器：【全选】 【删除(N)】 【取消】 (绝对对齐右侧，初始隐藏)
        multiSelectTopContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = GONE
            layoutParams = RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.WRAP_CONTENT, RelativeLayout.LayoutParams.WRAP_CONTENT).apply {
                addRule(RelativeLayout.ALIGN_PARENT_END, RelativeLayout.TRUE)
                addRule(RelativeLayout.CENTER_VERTICAL, RelativeLayout.TRUE)
            }
        }

        btnSelectAll = TextView(context).apply {
            text = "全选"
            textSize = 13f
            setTextColor(textColor)
            setPadding(dp(6), dp(4), dp(6), dp(4))
            setOnClickListener {
                currentAdapter?.let { adapter ->
                    if (adapter.selectedPositions.size == adapter.itemCount) {
                        adapter.selectedPositions.clear()
                    } else {
                        adapter.selectedPositions.addAll(0 until adapter.itemCount)
                    }
                    adapter.onMultiSelectModeChanged?.invoke(true, adapter.selectedPositions.size)
                    adapter.notifyItemRangeChanged(0, adapter.itemCount)
                }
            }
        }

        btnDeleteSelected = TextView(context).apply {
            text = "删除(0)"
            textSize = 13f
            setTextColor(0xFFFF5555.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(6), dp(4))
            setOnClickListener {
                currentAdapter?.let { adapter ->
                    val selected = adapter.selectedPositions.sortedDescending()
                    val datas = adapter.getDatas()
                    for (pos in selected) {
                        if (pos in datas.indices) {
                            val content = datas[pos].content
                            if (itemMode == SkbMenuMode.ClipBoard) {
                                DataBaseKT.instance.clipboardDao().deleteByContent(content)
                            } else {
                                com.yuyan.inputmethod.PhraseStore.remove(content)
                            }
                        }
                    }
                    adapter.isMultiSelectMode = false
                    showClipBoardView(itemMode)
                }
            }
        }

        btnCancelSelect = TextView(context).apply {
            text = "取消"
            textSize = 13f
            setTextColor(textColor)
            gravity = Gravity.END
            setPadding(dp(6), dp(4), dp(6), dp(4))
            setOnClickListener {
                currentAdapter?.isMultiSelectMode = false
            }
        }

        multiSelectTopContainer.addView(btnSelectAll)
        multiSelectTopContainer.addView(btnDeleteSelected)
        multiSelectTopContainer.addView(btnCancelSelect)

        tabLayout.addView(normalTabsContainer)
        tabLayout.addView(btnAddPhrases)
        tabLayout.addView(multiSelectTopContainer)

        innerRoot.addView(tabLayout, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(32)))

        // 下方剪贴板/常用语条目 RecyclerView
        mTVLabel = TextView(context).apply {
            textResource = R.string.clipboard_empty_ltip
            gravity = Gravity.CENTER
            setTextColor(activeTheme.keyTextColor)
            textSize = instance.candidateTextSize
        }
        mRVSymbolsView.setItemAnimator(null)
        // 分割线统一在这里画：横线正好压在「每个条目自己的底边」上，
        // 高亮底色铺的也是同一个条目边界，所以每一条、任何高度（含展开）都严格夹在两条线之间
        mRVSymbolsView.addItemDecoration(object : RecyclerView.ItemDecoration() {
            private val thickness = DevicesUtils.dip2px(1f)
            private val sideInset = dp(16)
            private val paint = android.graphics.Paint().apply {
                color = (activeTheme.keyTextColor and 0x00FFFFFF) or 0x22000000
            }

            // 用 onDrawOver：先画条目（含高亮底色），再把这条 1dp 线压在最上层，
            // 高亮就正好收在这条线上面，不会出现线被底色盖住或底色越过线的情况
            override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
                val count = parent.childCount
                for (i in 0 until count) {
                    val child = parent.getChildAt(i)
                    val lp = child.layoutParams as? RecyclerView.LayoutParams ?: continue
                    // 线的位置取「行内容」的底边：高亮底色就画在这个行内容上，
                    // 所以线和高亮永远是同一个矩形的下沿（外壳 SwipeMenuLayout 比行内容高，
                    // 不能用它的 bottom，否则线会掉到高亮下面一截）
                    val content = child.findViewById<View>(R.id.swipe_content)
                    val row = (content as? ViewGroup)?.getChildAt(0) ?: content
                    val bottom = if (row != null && row.height > 0) {
                        child.top + content.top + row.bottom
                    } else {
                        child.bottom + lp.bottomMargin
                    }
                    if (bottom <= 0) continue
                    c.drawRect(
                        (child.left + sideInset).toFloat(),
                        (bottom - thickness).toFloat(),
                        (child.right - sideInset).toFloat(),
                        bottom.toFloat(),
                        paint
                    )
                }
            }
        })
        val rvParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        mRVSymbolsView.layoutParams = rvParams
        innerRoot.addView(mRVSymbolsView)

        val containerLp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            topToTop = LayoutParams.PARENT_ID
            bottomToBottom = LayoutParams.PARENT_ID
            startToStart = LayoutParams.PARENT_ID
            endToEnd = LayoutParams.PARENT_ID
        }
        addView(innerRoot, containerLp)

        // 行尾「三个点」弹出的单条操作：一颗胶囊，左半置顶、右半删除
        val halfWidth = dp(38)
        val capsuleHeight = dp(36)
        val capsuleRadius = capsuleHeight / 2f

        rowBtnPin = ImageView(context).apply {
            setImageResource(R.drawable.ic_baseline_top_circle_32)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(9), dp(9), dp(9), dp(9))
            drawable?.setTint(activeTheme.accentKeyTextColor)
            // 左半高亮块：主题强调色，左侧圆角贴胶囊弧度，右侧直角与右半拼平
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(capsuleRadius, capsuleRadius, 0f, 0f, 0f, 0f, capsuleRadius, capsuleRadius)
                setColor(activeTheme.accentKeyBackgroundColor)
            }
            layoutParams = LinearLayout.LayoutParams(halfWidth, capsuleHeight)
            setOnClickListener { doRowPin() }
        }
        rowBtnDelete = ImageView(context).apply {
            setImageResource(R.drawable.ic_clip_delete)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(9), dp(9), dp(9), dp(9))
            drawable?.setTint(0xFFFFFFFF.toInt())
            // 右半红块：右侧圆角贴胶囊弧度，左侧直角与左半拼平
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(0f, 0f, capsuleRadius, capsuleRadius, capsuleRadius, capsuleRadius, 0f, 0f)
                setColor(0xFFF04438.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(halfWidth, capsuleHeight)
            setOnClickListener { doRowDelete() }
        }

        rowActionPanel = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = capsuleRadius
                setColor(activeTheme.keyBackgroundColor)
            }
            clipToOutline = true
            elevation = dp(6).toFloat()
            isClickable = true
            addView(rowBtnPin)
            addView(rowBtnDelete)
        }

        overlayHost = FrameLayout(context).apply {
            visibility = GONE
            isClickable = true
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setOnClickListener { hideRowActions() }
            addView(rowActionPanel)
        }
        addView(overlayHost)
    }

    /** 常用语长按：弹出「生效方案」多选框，可排除某个输入方案 */
    private fun showPhraseLayoutDialog(pos: Int) {
        val adapter = currentAdapter ?: return
        val data = adapter.getDatas().getOrNull(pos) ?: return
        val content = data.content
        val options = PhraseLayoutKey.entries.toList()
        val excluded = PhraseLayoutStore.excluded(content)
        PhraseLayoutPopup.show(
            anchor = inputView,
            title = "生效方案",
            content = content,
            options = options,
            excluded = excluded
        ) { newExcluded ->
            options.forEach { key ->
                PhraseLayoutStore.setExcluded(content, key, key in newExcluded)
            }
        }
    }

    /** 弹出某一条的单条操作：仅作用于这一条 */
    private fun showRowActions(position: Int, anchor: View) {
        val adapter = currentAdapter ?: return
        val data = adapter.getDatas().getOrNull(position) ?: return
        rowActionIndex = position
        adapter.highlightPosition = position
        rowBtnPin.setImageResource(
            if (data.isKeep == 1) R.drawable.ic_baseline_untop_circle_32
            else R.drawable.ic_baseline_top_circle_32
        )
        rowBtnPin.drawable?.setTint(activeTheme.accentKeyTextColor)

        val pw = dp(38) * 2
        val ph = dp(36)
        val anchorLoc = IntArray(2)
        val rowLoc = IntArray(2)
        val hostLoc = IntArray(2)
        anchor.getLocationInWindow(anchorLoc)
        // 整行高度会随展开变化，取行视图本身的位置来定位
        (anchor.parent as? View ?: anchor).getLocationInWindow(rowLoc)
        getLocationInWindow(hostLoc)
        val ax = anchorLoc[0] - hostLoc[0]
        val rowTop = rowLoc[1] - hostLoc[1]

        val lp = rowActionPanel.layoutParams as FrameLayout.LayoutParams
        lp.width = pw
        lp.height = ph
        lp.gravity = Gravity.TOP or Gravity.START
        val maxLeft = (width - pw - dp(8)).coerceAtLeast(dp(8))
        lp.leftMargin = (ax + anchor.width - pw).coerceIn(dp(8), maxLeft)
        // 面板坐在被选中这一条的上一行：底边压住选中行的顶边；第一行时落在「剪切板 / 常用语」那一条上
        val maxTop = (height - ph - dp(4)).coerceAtLeast(dp(4))
        lp.topMargin = (rowTop - ph).coerceIn(dp(4), maxTop)
        rowActionPanel.layoutParams = lp

        overlayHost.visibility = VISIBLE
    }

    private fun hideRowActions() {
        rowActionIndex = -1
        currentAdapter?.highlightPosition = -1
        if (::overlayHost.isInitialized) overlayHost.visibility = GONE
    }

    private fun doRowPin() {
        val adapter = currentAdapter ?: return
        val data = adapter.getDatas().getOrNull(rowActionIndex) ?: return
        if (itemMode == SkbMenuMode.ClipBoard) {
            data.isKeep = 1 - data.isKeep
            DataBaseKT.instance.clipboardDao().update(data)
            hideRowActions()
            DevicesUtils.tryVibrate(this)
            showClipBoardView(SkbMenuMode.ClipBoard)
        } else {
            val content = data.content
            val newKeep = data.isKeep != 1
            hideRowActions()
            com.yuyan.inputmethod.PhraseStore.setKeep(content, newKeep)
            DevicesUtils.tryVibrate(this)
            showClipBoardView(SkbMenuMode.Phrases)
        }
    }

    private fun doRowDelete() {
        val adapter = currentAdapter ?: return
        val data = adapter.getDatas().getOrNull(rowActionIndex)
        hideRowActions()
        if (data != null) {
            if (itemMode == SkbMenuMode.ClipBoard) {
                DataBaseKT.instance.clipboardDao().deleteByContent(data.content)
                showClipBoardView(SkbMenuMode.ClipBoard)
            } else {
                com.yuyan.inputmethod.PhraseStore.remove(data.content)
                showClipBoardView(SkbMenuMode.Phrases)
            }
        }
    }

    /**
     * 顶部标题栏：自己画「贯通底线 + 选中标签上拱的小包」（手绘稿的形状），取代原来整块白底。
     * 画在标题栏自己的 onDraw 里，坐标就是自身坐标系，不再依赖任何子 View 的测量，
     * 也就不会出现「指示条被撑成整块面板」这类问题
     */
    private inner class TabHeaderLayout(ctx: Context) : RelativeLayout(ctx) {
        private var tabLeft = 0f
        private var tabRight = 0f
        private var tabTop = 0f

        // 一根线走到底：颜色与分割线同色系，选中标签只靠文字变色，不额外加「高亮框」
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = (activeTheme.keyTextColor and 0x00FFFFFF) or 0x33000000
        }

        private val path = Path()

        init {
            setWillNotDraw(false)
        }

        fun showTab(left: Int, right: Int, top: Int) {
            tabLeft = left.toFloat()
            tabRight = right.toFloat()
            tabTop = top.toFloat()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val baseY = height.toFloat() - linePaint.strokeWidth / 2f
            val r = dp(12).toFloat()
            path.reset()
            path.moveTo(0f, baseY)

            if (tabRight - tabLeft > r * 2 + 2f) {
                // 一条直线走到选中标签处向上弯起，绕过标签后再落回直线；
                // 四个拐角都是圆角，标签下面不再有横线
                val topY = tabTop.coerceIn(linePaint.strokeWidth, baseY - r * 2f)
                path.lineTo(tabLeft - r, baseY)
                path.quadTo(tabLeft, baseY, tabLeft, baseY - r)
                path.lineTo(tabLeft, topY + r)
                path.quadTo(tabLeft, topY, tabLeft + r, topY)
                path.lineTo(tabRight - r, topY)
                path.quadTo(tabRight, topY, tabRight, topY + r)
                path.lineTo(tabRight, baseY - r)
                path.quadTo(tabRight, baseY, tabRight + r, baseY)
            }
            path.lineTo(width.toFloat(), baseY)
            canvas.drawPath(path, linePaint)
        }
    }

    /**
     * 把拱起的小包对齐到当前选中的标签（坐标就是 header 自己的坐标系）
     */
    private fun syncTabIndicator(tab: TextView) {
        val parent = tab.parent as? View ?: return
        tabLayout.showTab(
            parent.left + tab.left,
            parent.left + tab.right,
            parent.top + tab.top - dp(3)
        )
    }

    /**
     * 显示剪贴板或常用语视图
     */
    @SuppressLint("NotifyDataSetChanged", "SetTextI18n")
    fun showClipBoardView(item: SkbMenuMode) {
        itemMode = item
        // 切页/重绘前先收起任何打开的行操作面板，免得残留在新列表上
        hideRowActions()

        // 选中标签不再铺底色，也不再用短线：由标题栏自己画「贯通底线 + 上拱小包」
        val activeColor = activeTheme.accentKeyBackgroundColor
        val normalColor = activeTheme.keyTextColor
        tabClipboard.background = null
        tabPhrases.background = null

        if (itemMode == SkbMenuMode.ClipBoard) {
            tabClipboard.setTextColor(activeColor)
            tabClipboard.typeface = Typeface.DEFAULT_BOLD
            tabPhrases.setTextColor(normalColor)
            tabPhrases.typeface = Typeface.DEFAULT
            btnAddPhrases.visibility = GONE
        } else {
            tabPhrases.setTextColor(activeColor)
            tabPhrases.typeface = Typeface.DEFAULT_BOLD
            tabClipboard.setTextColor(normalColor)
            tabClipboard.typeface = Typeface.DEFAULT
            btnAddPhrases.visibility = VISIBLE
        }
        val selectedTab = if (itemMode == SkbMenuMode.ClipBoard) tabClipboard else tabPhrases
        tabLayout.post { syncTabIndicator(selectedTab) }

        mRVSymbolsView.setHasFixedSize(true)
        val copyContents = if (itemMode == SkbMenuMode.ClipBoard) {
            // 打开面板时先按「保留时间 + 数量上限」清一次，躺久了的记录不留
            com.yuyan.imemodule.manager.ClipboardRetention.trim()
            DataBaseKT.instance.clipboardDao().getAll().toMutableList()
        } else {
            com.yuyan.inputmethod.PhraseStore.list().map { line ->
                Clipboard(line.content, if (line.keep) 1 else 0)
            }.toMutableList()
        }
        val manager = LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false)
        mRVSymbolsView.layoutManager = manager
        (mTVLabel?.parent as? ViewGroup)?.removeView(mTVLabel)
        if (copyContents.isEmpty()) {
            rootLayoutAddEmptyView()
        }
        val adapter = ClipBoardAdapter(context, copyContents).apply {
            mode = itemMode
            onItemClickListener = { pos ->
                inputView.commitClipboardText(copyContents[pos].content)
                if (!CustomConstant.lockClipBoardEnable) KeyboardManager.instance.switchKeyboard()
            }
            onMultiSelectModeChanged = { active, count ->
                // 多选期间关闭行内侧滑，并收起单条操作面板：批量只走顶部这条路径
                mRVSymbolsView.setMenuEnabled(!active)
                if (active) {
                    hideRowActions()
                    btnAddPhrases.visibility = GONE
                    multiSelectTopContainer.visibility = VISIBLE
                } else {
                    btnAddPhrases.visibility = if (itemMode == SkbMenuMode.Phrases) VISIBLE else GONE
                    multiSelectTopContainer.visibility = GONE
                }
                btnDeleteSelected.text = "删除($count)"
                btnSelectAll.text = if (selectedPositions.size == itemCount && itemCount > 0) "取消全选" else "全选"
            }
            onPhrasesLongClick = { pos -> showPhraseLayoutDialog(pos) }
        }
        currentAdapter = adapter
        // 行内不再用侧滑：单条操作走行尾「三个点」弹出的小面板
        mRVSymbolsView.setMenuEnabled(false)
        adapter.onMoreClickListener = { pos, anchor -> showRowActions(pos, anchor) }
        mRVSymbolsView.adapter = adapter
    }

    private fun rootLayoutAddEmptyView() {
        (mTVLabel?.parent as? ViewGroup)?.removeView(mTVLabel)
        innerRoot.addView(mTVLabel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
    }

    fun getMenuMode(): SkbMenuMode = itemMode

    override fun updateSkbLayout() {
        super.updateSkbLayout()
        showClipBoardView(getMenuMode())
    }
}
