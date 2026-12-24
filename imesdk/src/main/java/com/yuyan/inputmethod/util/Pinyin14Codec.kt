package com.yuyan.inputmethod.util

/**
 * 14 键全拼（合并键）编解码。
 *
 * 键位（与 KeyboardData.layoutPinyin14Cn 的键码一一对应）：
 *   QW ER TY UI OP / AS DF GH JK L / ZX CV BN M
 * 每格管两个字母，按一次键只上报「这一格的代表字母」：
 *   QW→q ER→e TY→t UI→u OP→o AS→a DF→d GH→g JK→j L→l ZX→z CV→c BN→b M→m
 * 合并码与拼音等长（zhong 与 z g o b g 都是一串五个字母），
 * 所以「合并码 → 拼音」可以逐位展开，重码（ba / na、ni / bu、hao / gao …）交给主词库的词频来分。
 *
 * 本类只做纯计算：合并码 → 若干条可能的拼音串（读数）。
 * 引擎侧对每条读数各查一遍候选、按名次交叉合并，由词库决定谁排前面。
 */
object Pinyin14Codec {

    /**
     * 14 格上的字母组，顺序与 [com.yuyan.imemodule.keyboard.KeyboardData.layoutPinyin14Cn] 一致。
     * 每组第一个字母就是这一格上报的代表字母，其余字母并入同一格。
     * 这里按「格」写而不是按 a..z 写 26 个代表字母：只要格内首字母不变，
     * 就不会出现代表字母串写错一位、把 o/m/n 映射到别的格上、导致部分音节永远打不出来的问题。
     */
    private val KEY_GROUPS = arrayOf(
        "qw", "er", "ty", "ui", "op",
        "as", "df", "gh", "jk", "l",
        "zx", "cv", "bn", "m"
    )

    private val REP: CharArray = CharArray(128).also { arr ->
        for (i in arr.indices) arr[i] = i.toChar()
        for (group in KEY_GROUPS) {
            val rep = group[0]
            for (c in group) arr[c.code] = rep
        }
    }

    /**
     * 汉语 399 个音节按真实使用频次从高到低排列（来源：Jun Da 现代汉语字频表的音节统计）。
     * 只用来决定「同一个合并码有多种读法时谁排前面」：多个音节的读法按各自名次相加比较，
     * 相当于用音节频次相乘做粗略打分，用得多的音节自然靠前。
     */
    private const val SYLLABLE_FREQ =
        "de shi yi zhi ji bu you zhe ta ren li zai le zhong wei guo dao qi wo ge di yu he zi xiang da jian " +
            "men wu xing er shang ke ye chu jing hui xian jiu jin sheng lai jie fa xi gong fu si jia yuan shen " +
            "yao zheng zhu mei xin tong zuo shuo qu fang dui xiao shu cheng chang na ni hua shou yan guan hai " +
            "qing yin hou duo xia ti dong huo jiao dan ying yang ming wen nian xie ju ba bei ru neng ci yong " +
            "liang qian bao suo bian zhan dian hao xue xu fen dang ran wang dou bing ding jiang mian quan dai yue " +
            "tian me gao hu kan jun fan ling wan she gu ban fei cai gan bi an zhen tai ben mu cong tou kai zui " +
            "lian ma jue pi ri lu deng nan min liu san bai zu tu zhang gai hen que biao su ting chi wai lao ze " +
            "chan zhao feng ya chen qie shan ping luo chuan gui shui lv mo zao zong lun kong shao cha du duan qiu " +
            "sui tiao te zhou lei guang huan qiang nei mi gou bo tan zhuang yun gei zhuan ai kou zou han geng qin " +
            "gen xuan lin man bie nv huang pin la pai po cun mao xun diao che lie rong chao kuai pian se tui " +
            "kuang song hong tao sha chong a ceng lan can gang pu mai rang ku meng nong liao kao xiu ce chuang " +
            "tang tuo suan mou pei zhun zen ne e pan qiao xiong tuan zeng peng pao huai pa hun cuo long nao kang " +
            "ruo dun bang chou cao hei kuo chun shuang reng qun lang re nai sun miao zha nu kuan mang fou ou piao " +
            "tie leng shei lue ao ka zan zhui heng pang zang guai luan sai kun niu ha lou juan hang nin zhuo zhai " +
            "sa wa ken fo cu rou za ning gua shun niang nuo cui en mie die zun zhua kui rao sang chui ruan sen " +
            "sou niao rui cang sao teng shuai bin qiong qia kua gun run pen ca tun shua nie beng diu ang zuan " +
            "nuan weng chai zei keng seng nang eng cou pie ga cuan o miu shai chuo jiong pou nen yo shuan nue " +
            "chuai zhuai cen"

    private val commonRank: Map<String, Int> by lazy {
        SYLLABLE_FREQ.split(' ').filter { it.isNotEmpty() }
            .withIndex().associate { it.value to it.index }
    }

    /** 全部汉语拼音音节（含 v 记法的 ü） */
    private const val SYLLABLE_TEXT =
        "a ai an ang ao " +
            "ba bai ban bang bao bei ben beng bi bian biao bie bin bing bo bu " +
            "ca cai can cang cao ce cen ceng cha chai chan chang chao che chen cheng chi chong chou chu chua chuai chuan chuang chui chun chuo ci cong cou cu cuan cui cun cuo " +
            "da dai dan dang dao de dei den deng di dia dian diao die ding diu dong dou du duan dui dun duo " +
            "e ei en eng er " +
            "fa fan fang fei fen feng fo fou fu " +
            "ga gai gan gang gao ge gei gen geng gong gou gu gua guai guan guang gui gun guo " +
            "ha hai han hang hao he hei hen heng hong hou hu hua huai huan huang hui hun huo " +
            "ji jia jian jiang jiao jie jin jing jiong jiu ju juan jue jun " +
            "ka kai kan kang kao ke kei ken keng kong kou ku kua kuai kuan kuang kui kun kuo " +
            "la lai lan lang lao le lei leng li lia lian liang liao lie lin ling liu lo long lou lu luan lue lun luo lv lve " +
            "ma mai man mang mao me mei men meng mi mian miao mie min ming miu mo mou mu " +
            "na nai nan nang nao ne nei nen neng ni nian niang niao nie nin ning niu nong nou nu nuan nve nuo nv " +
            "o ou " +
            "pa pai pan pang pao pei pen peng pi pian piao pie pin ping po pou pu " +
            "qi qia qian qiang qiao qie qin qing qiong qiu qu quan que qun " +
            "ran rang rao re ren reng ri rong rou ru rua ruan rui run ruo " +
            "sa sai san sang sao se sen seng sha shai shan shang shao she shei shen sheng shi shou shu shua shuai shuan shuang shui shun shuo si song sou su suan sui sun suo nun zhei " +
            "ta tai tan tang tao te teng ti tian tiao tie ting tong tou tu tuan tui tun tuo " +
            "wa wai wan wang wei wen weng wo wu " +
            "xi xia xian xiang xiao xie xin xing xiong xiu xu xuan xue xun " +
            "ya yan yang yao ye yi yin ying yo yong you yu yuan yue yun " +
            "za zai zan zang zao ze zei zen zeng zha zhai zhan zhang zhao zhe zhen zheng zhi zhong zhou zhu zhua zhuai zhuan zhuang zhui zhun zhuo zi zong zou zu zuan zui zun zuo"

    private val syllables: List<String> by lazy {
        SYLLABLE_TEXT.split(' ').filter { it.isNotEmpty() }
    }

    /** 与 [syllables] 一一对应的合并码，避免每次都重新算 */
    private val syllableCodes: List<String> by lazy { syllables.map { merged(it) } }

    /** 合并码 → 该码对应的全部音节（一个码本来就有多种读法，比如 ba 就是 ba 与 na） */
    private val codeToSyllables: Map<String, List<String>> by lazy {
        val map = HashMap<String, MutableList<String>>(512)
        syllableCodes.forEachIndexed { idx, code ->
            map.getOrPut(code) { ArrayList(2) }.add(syllables[idx])
        }
        // ü 的 v 写法（xv / xve / xvan / xvn）在引擎里是独立拼写，读音和 u 写法一样。
        // 这里只补「回显用」的读数，让预编辑显示 xu / xue 而不是 zc / zce。
        UMLAUT_ALIAS.forEach { (code, pinyin) ->
            val list = map.getOrPut(code) { ArrayList(1) }
            if (pinyin !in list) list.add(pinyin)
        }
        map
    }

    /**
     * ü 系音节的 v 写法合并码 → 应显示的拼音。
     * 只列 j/q/x/y 四组：lü/nü 本来就以 lv/nv 记，不需要另立读数。
     */
    private val UMLAUT_ALIAS: Map<String, String> by lazy {
        listOf(
            "jv" to "ju", "jve" to "jue", "jvan" to "juan", "jvn" to "jun",
            "qv" to "qu", "qve" to "que", "qvan" to "quan", "qvn" to "qun",
            "xv" to "xu", "xve" to "xue", "xvan" to "xuan", "xvn" to "xun",
            "yv" to "yu", "yve" to "yue", "yvan" to "yuan", "yvn" to "yun"
        ).associate { merged(it.first) to it.second }
    }

    /** 合并码前缀 → 该前缀为末段时最合适的一个音节（末位半个音节时用） */
    private val partialSyllable: Map<String, String> by lazy {
        val map = HashMap<String, String>(512)
        syllableCodes.forEachIndexed { idx, code ->
            for (len in 1..code.length) {
                val prefix = code.substring(0, len)
                val old = map[prefix]
                if (old == null || rank(syllables[idx]) < rank(old)) map[prefix] = syllables[idx]
            }
        }
        map
    }

    /** 合并码 → 读数结果缓存（打错一位回退、切换布局时能直接命中） */
    private val readingCache = object : LinkedHashMap<String, List<String>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?) = size > 64
    }

    /** 首次调用会建码表（约几十毫秒），在输入法启动时空跑一次，别让第一下按键承担 */
    fun prewarm() {
        codeToSyllables.size
        partialSyllable.size
    }

    /** 音节 → 合并码 */
    fun merged(pinyin: String): String {
        val sb = StringBuilder(pinyin.length)
        for (c in pinyin) {
            val i = c.code
            sb.append(if (i < REP.size) REP[i] else c)
        }
        return sb.toString()
    }

    /** 合并码 → 排第一的那条读数（分词 ' 原样保留） */
    fun reading(code: String): String = readings(code, 1).firstOrNull() ?: ""

    /** 一个合并段（折叠码）对应的全部真实音节，按常用度排；无则空表 */
    fun syllablesOfFolded(folded: String): List<String> =
        codeToSyllables[folded] ?: emptyList()

    /**
     * 预编辑里显示的拼音串，和九键同一种写法：
     * 取首选候选的读音（引擎给的 comment，段间用 '），按每段实际打了几格做截断，
     * 例：code "t'm" + 首选「他们」comment "ta'men" → "t'm"。
     * 段数对不上（比如整串一口气打 bugao，候选是 bu'gao 两段）时退回按合并码展开的读数。
     */
    fun composition(code: String, comment: String): String {
        val codes = code.split('\'')
        val parts = comment.split(' ', '\'').filter { it.isNotEmpty() }
        if (comment.isEmpty() || parts.size != codes.size) return reading(code)
        return codes.indices.joinToString("'") { parts[it].take(codes[it].length) }
    }

    /**
     * 合并码 → 若干条可能的拼音串，越常用的排越前。
     * 例："ba" → [ba, na]；"bugao" → [bu'gao, bu'hao, ni'gao, ni'hao …]；
     * 末位只打了半个音节时按已打长度截断（"b" → [b, n]）。
     */
    fun readings(code: String, max: Int = 6): List<String> {
        if (code.isEmpty()) return listOf("")
        val cacheKey = "$max|$code"
        synchronized(readingCache) { readingCache[cacheKey] }?.let { return it }
        var acc: List<Path>? = null
        for (seg in code.split('\'')) {
            val opts = segmentOptions(seg, max * 3)
            val prev = acc
            acc = if (prev == null) {
                // 只有一段：segmentOptions 已经排好（单音节按键盘字母优先，多音节按常用度）
                opts
            } else {
                prev.flatMap { a ->
                    val head = a.text
                    opts.map { o ->
                        val ot = o.text
                        val sep = if (head.isEmpty() || ot.isEmpty()) "" else "'"
                        Path(null, head + sep + ot, a.score + o.score, a.foreign + o.foreign)
                    }
                }.sortedBy { it.score }
            }
            if (acc.size > max) acc = acc.take(max)
        }
        val result = acc?.map { it.text }?.ifEmpty { listOf("") } ?: listOf("")
        synchronized(readingCache) { readingCache[cacheKey] = result }
        return result
    }

    /**
     * 一条读法：用父链挂着音节，只有真正要输出时才拼字符串。
     * 之前每扩展一步就拼一次整串，7 个字母时要拼上千次，是打字卡顿的大头。
     */
    private class Path(val parent: Path?, val syl: String, val score: Int, val foreign: Int) {
        val sylCount: Int = (parent?.sylCount ?: 0) + 1
        val letterCount: Int = (parent?.letterCount ?: 0) + syl.length
        val text: String by lazy {
            val head = parent?.text ?: ""
            when {
                head.isEmpty() -> syl
                syl.isEmpty() -> head
                else -> head + "'" + syl
            }
        }
    }

    /** 一个分词段的所有可能读数（DP，最多保留 [max] 条；音节之间补 ' 避免引擎切错） */
    private fun segmentOptions(seg: String, max: Int): List<Path> {
        if (seg.isEmpty()) return listOf(Path(null, "", 0, 0))
        val n = seg.length
        val best = Array(n + 1) { ArrayList<Path>(max) }
        best[0].add(Path(null, "", 0, 0))
        for (i in 0 until n) {
            val here = best[i]
            if (here.isEmpty()) continue
            val limit = minOf(6, n - i)
            for (len in 1..limit) {
                val code = seg.substring(i, i + len)
                val full = codeToSyllables[code]
                if (full != null) {
                    for (s in full) {
                        val sc = rank(s)
                        val fo = if (s == code) 0 else 1
                        for (p in here) {
                            if (p.sylCount >= max) continue
                            best[i + len].add(Path(p, s, p.score + sc, p.foreign + fo))
                        }
                    }
                } else if (i + len == n) {
                    // 末位半个音节：按已打长度截断，字母本身就是代表码，不算外来读音
                    val partial = partialSyllable[code]
                    if (partial != null) {
                        val sc = rank(partial)
                        for (p in here) {
                            if (p.sylCount >= max) continue
                            best[i + len].add(Path(p, code, p.score + sc, p.foreign))
                        }
                    }
                }
            }
            val next = best[i + 1]
            if (next.size > 1) {
                next.sortWith(PATH_ORDER)
                if (next.size > max) {
                    val trimmed = ArrayList(next.subList(0, max))
                    next.clear()
                    next.addAll(trimmed)
                }
            }
        }
        val out = best[n]
        if (out.isEmpty()) return listOf(Path(null, seg, rank(seg), 0))
        // 单音节（整个段就是一次按键的展开）优先取键盘上写着的那两个字母；
        // 多音节按常用度排，音节数少的优先——「ni'hao」要压住「ni'ha'o」这种把一个音节拆两半的凑数读法，
        // 否则它们会把真正的两音节读法挤出候选名额（试/是/体/育这种字就永远轮不到）。
        val single = out.all { it.sylCount <= 1 }
        return out.sortedWith(
            if (single) compareBy({ it.foreign }, { it.score }, { it.sylCount }) else compareBy({ it.score }, { it.sylCount })
        ).take(max)
    }

    /** 同名次比较：键盘字母更贴合 > 常用度 > 音节更少 */
    private val PATH_ORDER = compareBy<Path>({ it.foreign }, { it.score }, { it.sylCount })

    /** 末段合并码的所有可能读音（含首选），最多 [max] 个 */
    fun tailVariants(tailCode: String, max: Int = 4): List<String> = readings(tailCode, max)

    /**
     * 音节名次（越小越常用）；表外音节统一排到最后，不影响它能不能被读到。
     * 再加上每音节固定成本 [SYLLABLE_COST]：同名次时音节数少的读法优先，
     * 否则「ni'ha'o」这种把一个音节拆两半的凑数读法会把真正的两音节读法挤出候选名额。
     */
    private fun rank(syllable: String): Int =
        (commonRank[syllable] ?: 400 + syllable.length) + SYLLABLE_COST

    /** 每个音节的固定成本，纯粹用来惩罚多切一刀的读法 */
    private const val SYLLABLE_COST = 60
}
