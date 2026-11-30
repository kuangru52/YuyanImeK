# 百度皮肤（.bds）视觉导入说明

这一版把 `.bds` 只当成**一套 PNG 皮肤素材**：

- 键位、行列、触摸区域、字母/符号/功能键，全部继续用 YuyanImeK 自己的；
- 从 `.bds` 里取面板图、键帽 PNG；
- 不再用百度 `py_26.ini` / `py_9.ini` 的 `VIEW_RECT` 摆键，也不把百度烘焙的字母当布局；
- 键帽图本身已经画了字时，隐藏系统文字，避免重影。

## 渲染流程

1. `KeyboardLoaderUtil` 先按本输入法的 `skbValue` 加载 26 / 9 / 17 键布局。
2. `BdsSkinApplier` 按每个 `SoftKey` 的键值，去百度皮肤里找一张“同义键帽”：
   - 字母键：按 `KEYCODE_A..Z` 找 `CENTER` 为单字母的键；
   - 九宫格：按 `SHOW=1..9` 映射；
   - 功能键：退格 `F36`、空格 `F38`、回车 `F39`、符号 `F1`、数字 `F6`、中英 `F15/F16`、重输 `F40`；
   - 找不到就退回按键 label 匹配。
3. 命中后只给 `SoftKey` 记一个 `bdsBackStyle`，不改动它的位置和尺寸。
4. `BdsSkinRenderer` 先铺面板图，再按每个 `SoftKey` 的实际矩形画命中到的键帽 PNG；按下时优先用 `HL_IMG`。
5. `hasBakedGlyph` 检查键帽图中心区域是否已有文字：
   - 有文字 → `bdsSuppressText=true`，不再画系统文字；
   - 只有底框/渐变 → 保留系统文字。

没匹配到键帽的键，仍按原生圆角键帽 + 原生文字绘制，不会出现空白键。

## 代码结构

| 文件 | 职责 |
| --- | --- |
| `BdsArchiveReader.kt` | 读取“假加密” zip 的本地头，raw inflate |
| `BdsIni.kt` | INI 解析，兼容 BOM/CRLF |
| `BdsCss.kt` | `default.css` 的 `STYLE*`：`NM_IMG` / `HL_IMG` / 颜色 / 字号 |
| `BdsTile.kt` | `.til` 图集切片 |
| `BdsSkin.kt` | 加载 `gen.ini`、`port/`、`land/`、`.til`、布局；`layoutFor()` 只用于挑视觉模板 |
| `BdsSkinApplier.kt` | 本输入法键值 → 百度键帽样式 |
| `BdsSkinRenderer.kt` | 面板 + 键帽绘制，烘焙文字检测 |
| `BdsThemeImporter.kt` | 解包成 `Theme.Custom` |
| `BdsSkinRepository.kt` | 皮肤缓存 |

## 使用

1. 安装 Debug APK（签名和旧包不同，先卸载旧版）。
2. 主题页菜单 `📦 导入皮肤 (.yus/.bds)`，选 `.bds`。
3. 应用该主题。
4. 皮肤键帽按**键义**匹配，所以最好让当前布局和皮肤布局键数一致：
   - 26 键皮肤 → 用 26 键布局；
   - 9 键皮肤 → 用九宫格；
   - 17 键皮肤（如 `纯净-蓝_浅色-乱序17.bds`）→ 切到乱序 17 布局。
   否则皮肤里没有的字母只能保留原生键帽，会出现混搭。

## 已知限制

- 只处理“假加密”包，真正加密的 `.bds` 不破解。
- 不使用皮肤的滑动/长按规则。
- 键帽图直接按本输入法键矩形绘制；宽键（空格、回车）会横向拉伸。
- 键数不一致时，未命中的键保留原生外观。
- 候选栏只取颜色，没有逐像素还原候选栏图片。
