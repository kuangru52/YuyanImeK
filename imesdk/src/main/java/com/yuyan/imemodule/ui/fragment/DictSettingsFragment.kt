package com.yuyan.imemodule.ui.fragment

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import com.yuyan.imemodule.R
import com.yuyan.imemodule.utils.DialogStyleUtils
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent

/**
 * "用户词库" 顶层 Tab 页面：【常用语】/【导入词库】两个分栏 (完全对齐主题页面设计)
 *
 * 自造词（中文的、英文的）都不单独占分栏：它们就是"用户自己打过的词"，由引擎 userdb /
 * 英文自动学习在后台记着，直接在候选栏长按删除即可，单独列一个页面对用户没有实际价值（用户反馈）。
 */
class DictSettingsFragment : Fragment() {

    private lateinit var tabLayout: TabLayout
    private lateinit var viewPager: ViewPager2
    private lateinit var fab: FloatingActionButton

    override fun onResume() {
        super.onResume()
        (activity as AppCompatActivity).supportActionBar?.title = "用户词库"
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = with(requireContext()) {

        tabLayout = TabLayout(this)
        viewPager = ViewPager2(this).apply {
            adapter = object : FragmentStateAdapter(this@DictSettingsFragment) {
                override fun getItemCount() = 2
                override fun createFragment(position: Int): Fragment = when (position) {
                    0 -> PhrasesListFragment()
                    else -> ImportedDictsFragment()
                }
            }
        }

        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            tab.text = when (position) {
                0 -> "常用语"
                else -> "导入词库"
            }
        }.attach()

        val tabWrapper = constraintLayout {
            add(tabLayout, lParams(matchParent, wrapContent) {
                centerHorizontally()
                topOfParent()
                bottomOfParent()
            })
            elevation = dp(4f)
        }

        // 两个分栏共用一个悬浮按钮，按当前分栏决定是"加短语"还是"选文件导入词库"
        fab = FloatingActionButton(this).apply {
            setImageResource(R.drawable.ic_menu_plus)
            backgroundTintList = ColorStateList.valueOf(
                if (DialogStyleUtils.isDarkUiMode(this@DictSettingsFragment.requireContext()))
                    Color.parseColor("#10B981") else Color.parseColor("#047857")
            )
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            setOnClickListener { onFabClick() }
        }
        updateFabForPage(viewPager.currentItem)

        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateFabForPage(position)
            }
        })

        val content = constraintLayout {
            add(tabWrapper, lParams(matchParent, wrapContent) {
                topOfParent()
                startOfParent()
                endOfParent()
            })
            add(viewPager, lParams(matchParent, 0) {
                below(tabWrapper)
                startOfParent()
                endOfParent()
                bottomOfParent()
            })
        }

        FrameLayout(this).apply {
            addView(content, ViewGroup.LayoutParams(matchParent, matchParent))
            addView(
                fab,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.BOTTOM or Gravity.END
                    bottomMargin = dp(24)
                    rightMargin = dp(24)
                }
            )
        }
    }

    private fun updateFabForPage(position: Int) {
        if (!::fab.isInitialized) return
        fab.contentDescription = when (position) {
            0 -> "添加常用语"
            else -> "从手机文件管理器选择词库文件导入"
        }
    }

    private fun onFabClick() {
        when (viewPager.currentItem) {
            0 -> (childFragmentManager.findFragmentByTag("f0") as? PhrasesListFragment)?.showAddPhraseDialog()
            else -> (childFragmentManager.findFragmentByTag("f1") as? ImportedDictsFragment)?.launchImport()
        }
    }
}
