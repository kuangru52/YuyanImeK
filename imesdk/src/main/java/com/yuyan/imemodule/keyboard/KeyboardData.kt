package com.yuyan.imemodule.keyboard

import android.view.KeyEvent
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.prefs.behavior.SkbStyleMode

object KeyboardData {
    val layoutQwertyCn: Map<SkbStyleMode, ArrayList<Array<Int>>> = linkedMapOf(
        SkbStyleMode.Yuyan to arrayListOf(
            arrayOf(45, 51, 33, 46, 48, 53, 49, 37, 43, 44),
            arrayOf(29, 47, 32, 34, 35, 36, 38, 39, 40),
            arrayOf(75, 54, 52, 31, 50, 30, 42, 41, KeyEvent.KEYCODE_DEL))
    )

    val layoutT9Cn: Map<SkbStyleMode, ArrayList<Array<Int>>> = linkedMapOf(
        SkbStyleMode.Yuyan to arrayListOf(
            arrayOf(InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL, KeyEvent.KEYCODE_APOSTROPHE, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_DEL),
            arrayOf(KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_CLEAR),
            arrayOf(KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_W))
    )

    val layoutStrokeCn: Map<SkbStyleMode, ArrayList<Array<Int>>> = linkedMapOf(
        SkbStyleMode.Yuyan to arrayListOf(
            arrayOf(InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL, KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_DEL),
            arrayOf(KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_CLEAR),
            arrayOf(KeyEvent.KEYCODE_APOSTROPHE, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_EQUALS))
    )

    val layoutLX17Cn: Map<SkbStyleMode, ArrayList<Array<Int>>> = linkedMapOf(
        SkbStyleMode.Yuyan to arrayListOf(
            arrayOf(36, 47, 54, 30, 52, 41),
            arrayOf(40, 32, 53, 51, 38, 42),
            arrayOf(31, 45, 35, 34, 48, 67))
    )



    val layoutLX17CnWithLeftPrefix: Map<SkbStyleMode, ArrayList<Array<Int>>> = linkedMapOf(
        SkbStyleMode.Yuyan to arrayListOf(
            arrayOf(InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL, 36, 47, 54, 30, 52, 41),
            arrayOf(40, 32, 53, 51, 38, 42),
            arrayOf(31, 45, 35, 34, 48, 67))
    )

    /**
     * 格道17键：物理格子与乱序17 完全相同（3 行 6/6/5+删除），只是 17 个字母换了位置。
     * 表里放的是字母自己的键码，敲键上屏给引擎的就是格道方案的字母；
     * 左删、顶筛、侧栏预览等交互沿用同一套分支。
     */
    val layoutLX17GedaoCn: Map<SkbStyleMode, ArrayList<Array<Int>>> = linkedMapOf(
        SkbStyleMode.Yuyan to arrayListOf(
            arrayOf(54, 47, 31, 34, 51, 41),    // Z S C F W M
            arrayOf(40, 32, 53, 42, 38, 48),    // L D Y N J T
            arrayOf(44, 45, 35, 30, 52, 67))    // P Q G B X 删
    )

    val layoutLX17GedaoCnWithLeftPrefix: Map<SkbStyleMode, ArrayList<Array<Int>>> = linkedMapOf(
        SkbStyleMode.Yuyan to arrayListOf(
            arrayOf(InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL, 54, 47, 31, 34, 51, 41),
            arrayOf(40, 32, 53, 42, 38, 48),
            arrayOf(44, 45, 35, 30, 52, 67))
    )

    /** 17 键键盘当前方案的键位表（乱序17 / 格道17） */
    fun lx17Layout(mode: SkbStyleMode): ArrayList<Array<Int>>? =
        if (Lx17Scheme.isGedao) layoutLX17GedaoCn[mode] else layoutLX17Cn[mode]

    /** 17 键键盘当前方案 + 左筛（左侧多一个符号键）时的键位表 */
    fun lx17LayoutWithLeftPrefix(mode: SkbStyleMode): ArrayList<Array<Int>>? =
        if (Lx17Scheme.isGedao) layoutLX17GedaoCnWithLeftPrefix[mode] else layoutLX17CnWithLeftPrefix[mode]

    val layoutQwertyEn: Map<SkbStyleMode, ArrayList<Array<Int>>> = linkedMapOf(
        SkbStyleMode.Yuyan to arrayListOf(
            arrayOf(45, 51, 33, 46, 48, 53, 49, 37, 43, 44),
            arrayOf(29, 47, 32, 34, 35, 36, 38, 39, 40),
            arrayOf(54, 52, 31, 50, 30, 42, 41, KeyEvent.KEYCODE_DEL))
    )

    val layoutT9Number: Map<SkbStyleMode, ArrayList<Array<Int>>> = linkedMapOf(
        SkbStyleMode.Yuyan to arrayListOf(
            arrayOf(InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL, 8, 9, 10, KeyEvent.KEYCODE_DEL),
            arrayOf(11, 12, 13, KeyEvent.KEYCODE_PLUS),
            arrayOf(14, 15, 16, InputModeSwitcher.USER_KEYCODE_LEFT_PERIOD))
    )

    val layoutTextEdit: Map<SkbStyleMode, ArrayList<Array<Int>>> = linkedMapOf(
        SkbStyleMode.Yuyan to arrayListOf(
            arrayOf(KeyEvent.KEYCODE_DPAD_UP, InputModeSwitcher.USER_KEYCODE_SELECT_ALL, KeyEvent.KEYCODE_DEL),
            arrayOf(KeyEvent.KEYCODE_DPAD_LEFT, InputModeSwitcher.USER_KEYCODE_SELECT_MODE, KeyEvent.KEYCODE_DPAD_RIGHT, InputModeSwitcher.USER_KEYCODE_COPY, KeyEvent.KEYCODE_ENTER),
            arrayOf(KeyEvent.KEYCODE_DPAD_DOWN, InputModeSwitcher.USER_KEYCODE_MOVE_START, InputModeSwitcher.USER_KEYCODE_MOVE_END, InputModeSwitcher.USER_KEYCODE_PASTE, InputModeSwitcher.USER_KEYCODE_CUT))
    )
}
