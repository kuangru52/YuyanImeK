package com.yuyan.imemodule.adapter

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.emoji2.widget.EmojiTextView
import androidx.recyclerview.widget.RecyclerView
import com.yuyan.imemodule.R
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.data.theme.ThemeManager.activeTheme
import com.yuyan.imemodule.database.entry.Clipboard
import com.yuyan.imemodule.libs.recyclerview.SwipeMenuLayout
import com.yuyan.imemodule.prefs.behavior.SkbMenuMode
import com.yuyan.imemodule.singleton.EnvironmentSingleton.Companion.instance
import com.yuyan.imemodule.utils.DevicesUtils.dip2px

/**
 * 剪切板界面适配器 (去卡片化平铺设计：单行显示，底部分割线隔开，超紧凑布局)
 */
class ClipBoardAdapter(context: Context, datas: MutableList<Clipboard>) :
    RecyclerView.Adapter<ClipBoardAdapter.SymbolHolder>() {
    private var mDatas : MutableList<Clipboard> = datas
    private val mContext: Context
    private var textColor: Int
    private val expandedSet = HashSet<Int>()

    var isMultiSelectMode = false
        set(value) {
            field = value
            if (!value) selectedPositions.clear()
            onMultiSelectModeChanged?.invoke(value, selectedPositions.size)
            notifyDataSetChanged()
        }

    val selectedPositions = HashSet<Int>()
    var onMultiSelectModeChanged: ((Boolean, Int) -> Unit)? = null
    var onItemClickListener: ((Int) -> Unit)? = null

    /** 当前所在分栏：剪贴板 / 常用语，行尾三点都出置顶 / 删除 */
    var mode: SkbMenuMode = SkbMenuMode.ClipBoard

    /** 常用语长按回调：弹「生效布局」排除弹窗 */
    var onPhrasesLongClick: ((Int) -> Unit)? = null

    /** 单条操作：点行尾「三个点」回调，参数为条目位置和锚点视图 */
    var onMoreClickListener: ((Int, View) -> Unit)? = null

    /** 当前正在弹操作面板的那一条，用于高亮，-1 表示没有 */
    var highlightPosition = -1
        set(value) {
            if (field == value) return
            val old = field
            field = value
            if (old >= 0 && old < mDatas.size) notifyItemChanged(old)
            if (value >= 0 && value < mDatas.size) notifyItemChanged(value)
        }

    /** 选中/操作中的行底色：主题强调色淡底，深浅色主题都能看出来 */
    private fun highlightBackground(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dip2px(10).toFloat()
        setColor((activeTheme.accentKeyBackgroundColor and 0x00FFFFFF) or 0x24000000)
    }

    init {
        val theme = activeTheme
        textColor = theme.keyTextColor
        mContext = context
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SymbolHolder {
        val mContainer = RelativeLayout(mContext)
        mContainer.gravity = Gravity.CENTER_VERTICAL
        mContainer.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dip2px(44))
        mContainer.setPadding(dip2px(16), 0, dip2px(16), 0)

        // 左侧圆形选中指示器 (未选中空心圆圈，选中带对勾的填充圆圈)
        val viewCircleCheck = ImageView(mContext).apply {
            id = View.generateViewId()
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dip2px(3), dip2px(3), dip2px(3), dip2px(3))
            layoutParams = RelativeLayout.LayoutParams(dip2px(22), dip2px(22)).apply {
                addRule(RelativeLayout.ALIGN_PARENT_START, RelativeLayout.TRUE)
                addRule(RelativeLayout.CENTER_VERTICAL, RelativeLayout.TRUE)
                marginEnd = dip2px(10)
            }
        }
        val circleId = viewCircleCheck.id

        val viewIvTopTips = ImageView(mContext).apply {
            id = R.id.clipboard_adapter_top_tips
            setImageResource(R.drawable.ic_baseline_top_tips_32)
            layoutParams = RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.WRAP_CONTENT, RelativeLayout.LayoutParams.WRAP_CONTENT).apply {
                addRule(RelativeLayout.ALIGN_PARENT_TOP, RelativeLayout.TRUE)
                addRule(RelativeLayout.ALIGN_PARENT_END, RelativeLayout.TRUE)
            }
        }

        // 右侧按钮组：箭头 + 三点，整体固定贴右。三点隐藏（GONE）时箭头仍留在右侧，
        // 不会因 RelativeLayout 对 GONE 锚点失效而退回左边；文本框只让位到这个容器左边，
        // 文字和图标也不会互相压叠
        val rightGroup = LinearLayout(mContext).apply {
            id = View.generateViewId()
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.WRAP_CONTENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                addRule(RelativeLayout.ALIGN_PARENT_END, RelativeLayout.TRUE)
                addRule(RelativeLayout.CENTER_VERTICAL, RelativeLayout.TRUE)
            }
        }
        val rightGroupId = rightGroup.id

        // 行尾展开箭头（三点左边）
        val viewIvExpand = ImageView(mContext).apply {
            setImageResource(R.drawable.ic_arrow_down_pretty)
            setPadding(dip2px(4), dip2px(4), dip2px(4), dip2px(4))
            layoutParams = LinearLayout.LayoutParams(dip2px(26), dip2px(26))
        }

        // 行尾「三个点」：最右，点开只针对这一条，出置顶 / 删除
        val viewIvMore = ImageView(mContext).apply {
            id = View.generateViewId()
            setImageResource(R.drawable.ic_menu_more_vert)
            setPadding(dip2px(2), dip2px(2), dip2px(2), dip2px(2))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dip2px(26), dip2px(26))
        }
        rightGroup.addView(viewIvExpand)
        rightGroup.addView(viewIvMore)

        val viewContext = EmojiTextView(mContext).apply {
            id = R.id.clipboard_adapter_content
            maxLines = 1
            includeFontPadding = false
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.WRAP_CONTENT).apply {
                addRule(RelativeLayout.CENTER_VERTICAL, RelativeLayout.TRUE)
                addRule(RelativeLayout.START_OF, rightGroupId)
                addRule(RelativeLayout.END_OF, circleId)
                marginStart = dip2px(8)
                marginEnd = dip2px(4)
            }
        }

        // 分割线不再画在行内部：改由 RecyclerView 的 ItemDecoration 画在「条目底边」上，
        // 和高亮底色共用同一个矩形（条目边界），两者就不可能再对不上
        mContainer.addView(viewCircleCheck)
        mContainer.addView(viewContext)
        mContainer.addView(viewIvTopTips)
        mContainer.addView(rightGroup)
        return SymbolHolder(mContainer, viewCircleCheck, viewIvExpand, viewIvMore)
    }
    override fun onBindViewHolder(holder: SymbolHolder, position: Int) {
        val data = mDatas[position]
        // 侧滑菜单已由行尾 ⋯ 胶囊取代：直接关掉外壳的侧滑手势，
        // 免得 SwipeMenuLayout 在 ACTION_UP 里把点击当成「关菜单」吃掉
        (holder.itemView as? SwipeMenuLayout)?.setSwipeEnable(false)
        holder.textView.text = data.content.replace("\n", "\\n")
        val customTypeface = com.yuyan.imemodule.data.theme.CustomFontManager.getTypeface(holder.itemView.context)
        holder.textView.typeface = customTypeface ?: android.graphics.Typeface.DEFAULT
        holder.ivTopTips.visibility = if(data.isKeep == 1 && !isMultiSelectMode)View.VISIBLE else View.GONE

        // 高亮：多选看勾选，单条操作看正在操作的那一条
        // 底色画在「行内容」上（不能画在外壳 SwipeMenuLayout 上：SwipeMenuView 会把 menu item 的
        // 背景 setBackground 到外壳上，等于把高亮冲掉，所以外壳背景一律不碰）。
        // 分割线由 ItemDecoration 画在同一条「行内容」的底边上，两者共用同一矩形
        val highlighted = if (isMultiSelectMode) selectedPositions.contains(position) else position == highlightPosition
        holder.rowContainer.background = if (highlighted) highlightBackground() else null

        if (isMultiSelectMode) {
            holder.circleCheck.visibility = View.VISIBLE
            val checked = selectedPositions.contains(position)
            holder.circleCheck.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (checked) {
                    setColor(activeTheme.accentKeyBackgroundColor) // 选中主题色填充
                } else {
                    setColor(0x00000000)
                    setStroke(dip2px(2), textColor) // 未选中空心圆圈
                }
            }
            if (checked) {
                holder.circleCheck.setImageResource(R.drawable.ic_menu_done)
                holder.circleCheck.drawable?.setTint(android.graphics.Color.WHITE)
            } else {
                holder.circleCheck.setImageDrawable(null)
            }
            holder.ivExpand.visibility = View.GONE
            holder.ivMore.visibility = View.GONE
        } else {
            holder.circleCheck.visibility = View.GONE
            holder.ivExpand.visibility = View.VISIBLE
            // 剪切板与常用语行尾都保留三点：出置顶 / 删除
            holder.ivMore.visibility = View.VISIBLE
        }

        val isExpanded = expandedSet.contains(position) && !isMultiSelectMode
        // 折叠态把条目高度钉死 44dp：外壳（SwipeMenuLayout）和内容行都按这个高度走，
        // 各条高度一致，分割线间距才会一致；展开态才交给 wrap_content 由内容撑高
        val contLp = holder.rowContainer.layoutParams
        val itemLp = holder.itemView.layoutParams
        itemLp.height = if (isExpanded) ViewGroup.LayoutParams.WRAP_CONTENT else dip2px(44)
        if (isExpanded) {
            holder.textView.maxLines = Int.MAX_VALUE
            contLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            holder.rowContainer.setPadding(dip2px(16), dip2px(8), dip2px(16), dip2px(8))
            holder.ivExpand.setImageResource(R.drawable.ic_arrow_up_pretty)
        } else {
            holder.textView.maxLines = 1
            contLp.height = dip2px(44)
            holder.rowContainer.setPadding(dip2px(16), 0, dip2px(16), 0)
            holder.ivExpand.setImageResource(R.drawable.ic_arrow_down_pretty)
        }
        holder.rowContainer.layoutParams = contLp
        holder.itemView.layoutParams = itemLp
        holder.ivExpand.drawable?.setTint(textColor)
        holder.ivMore.drawable?.setTint(textColor)
        holder.ivMore.setOnClickListener {
            if (!isMultiSelectMode) onMoreClickListener?.invoke(position, holder.ivMore)
        }

        val rowClick = View.OnClickListener {
            if (isMultiSelectMode) {
                if (selectedPositions.contains(position)) {
                    selectedPositions.remove(position)
                } else {
                    selectedPositions.add(position)
                }
                onMultiSelectModeChanged?.invoke(true, selectedPositions.size)
                notifyItemChanged(position)
            } else {
                // 展开态下点一下先收起（不上屏），收起后再点才输入
                if (expandedSet.contains(position)) {
                    expandedSet.remove(position)
                    notifyItemChanged(position)
                } else {
                    onItemClickListener?.invoke(position)
                }
            }
        }
        // 点击/长按要同时挂在「行内容」和「外壳」上：
        // 展开后行内容会撑高，点击落点常常在行内容上，只挂外壳时第一下会被 SwipeMenuLayout
        // 的触摸处理吃掉，表现成「点一下只折叠、再点一下才上屏」
        val rowLongClick = View.OnLongClickListener {
            // 常用语：长按弹「生效布局」排除弹窗，不进入多选
            if (mode == SkbMenuMode.Phrases && !isMultiSelectMode) {
                onPhrasesLongClick?.invoke(position)
                return@OnLongClickListener true
            }
            // 行内菜单正打开时，长按只负责收起菜单，不进入多选：两种手势不叠在一起
            val swipeLayout = holder.itemView.parent as? SwipeMenuLayout
            if (swipeLayout != null && (swipeLayout.isMenuOpen || swipeLayout.isMenuOpenNotEqual)) {
                swipeLayout.smoothCloseMenu()
                true
            } else if (!isMultiSelectMode) {
                isMultiSelectMode = true
                selectedPositions.add(position)
                onMultiSelectModeChanged?.invoke(true, selectedPositions.size)
                notifyDataSetChanged()
                true
            } else {
                false
            }
        }

        holder.rowContainer.setOnClickListener(rowClick)
        holder.rowContainer.setOnLongClickListener(rowLongClick)
        if (holder.itemView !== holder.rowContainer) {
            holder.itemView.setOnClickListener(rowClick)
            holder.itemView.setOnLongClickListener(rowLongClick)
        }

        holder.ivExpand.setOnClickListener {
            if (!isMultiSelectMode) {
                if (expandedSet.contains(position)) {
                    expandedSet.remove(position)
                } else {
                    expandedSet.add(position)
                }
                notifyItemChanged(position)
            }
        }
    }

    override fun getItemCount(): Int {
        return mDatas.size
    }

    fun getDatas(): MutableList<Clipboard> = mDatas

    inner class SymbolHolder(view: RelativeLayout, val circleCheck: ImageView, val ivExpand: ImageView, val ivMore: ImageView) : RecyclerView.ViewHolder(view) {
        /** 行内容容器：高亮底色贴在这里，边界与分割线一致 */
        val rowContainer: RelativeLayout = view
        var textView: TextView = view.findViewById(R.id.clipboard_adapter_content)
        var ivTopTips: ImageView = view.findViewById(R.id.clipboard_adapter_top_tips)
        init {
            textView.setTextColor(textColor)
            textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        }
    }
}
