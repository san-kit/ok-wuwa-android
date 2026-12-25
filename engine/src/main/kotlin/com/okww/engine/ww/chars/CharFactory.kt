package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.ww.Labels
import com.okww.engine.ww.combat.BaseCombatTask

/** Constructor shape shared by BaseChar and every character subclass. */
typealias CharConstructor = (
    task: BaseCombatTask, index: Int, charName: String?, confidence: Double, ringIndex: Int, charType: CharType,
    buffTime: Double?,
) -> BaseChar

/** A character implementation: its class (for isinstance checks) and constructor. */
data class CharClass(val cls: Class<out BaseChar>, val create: CharConstructor)

/** One row of the Python `_char_dict_raw` table, expanded like `char_dict`. */
data class CharInfo(
    /** Python class name in src/char (resolved through [CharFactory.charClasses]). */
    val className: String,
    val charType: CharType = CharType.MAIN_DPS,
    val ringIndex: Int = -1,
    val buffTime: Double = getDefaultBuffTime(charType),
    val targetBoxShortCombatCheck: Boolean = false,
    val canonicalName: String = "",
    val templateNames: List<String> = emptyList(),
)

/** Port of src/char/CharFactory.py: portrait template -> character class / role / element / buff time. */
object CharFactory {
    private val BASE = CharClass(BaseChar::class.java) { t, i, n, c, r, ct, b -> BaseChar(t, i, n, c, r, ct, b) }

    /**
     * Implemented character classes by Python class name. Every name not registered here maps to [BaseChar]
     * (generic rotation) until its subclass is ported, e.g. `"Anna" to CharClass(Anna::class.java, ::Anna)`.
     */
    val charClasses: MutableMap<String, CharClass> = linkedMapOf<String, CharClass>().also {
        CharRegistry1.register(it)
        CharRegistry2.register(it)
        CharRegistry3.register(it)
    }

    fun classFor(className: String): CharClass = charClasses[className] ?: BASE

    private fun row(keys: Any, className: String, charType: CharType = CharType.MAIN_DPS, ringIndex: Int = -1,
                    buffTime: Double? = null, targetBoxShortCombatCheck: Boolean = false): Pair<List<String>, CharInfo> {
        val names = if (keys is List<*>) keys.map { it.toString() } else listOf(keys.toString())
        return names to CharInfo(className, charType, ringIndex, buffTime ?: getDefaultBuffTime(charType),
            targetBoxShortCombatCheck, names[0], names)
    }

    private val charDictRaw: List<Pair<List<String>, CharInfo>> = listOf(
        row(Labels.char_anna, "Anna", CharType.SUB_DPS, Elements.FIRE, buffTime = 16.0),
        row(Labels.char_aalto, "Aalto", CharType.SUB_DPS, Elements.WIND),
        row(Labels.char_yangyang, "Yangyang", CharType.SUB_DPS, Elements.WIND),
        row(Labels.yangyang_sp, "YangYangSp", CharType.MAIN_DPS, Elements.HAVOC),
        row(Labels.char_yinlin, "Yinlin", CharType.SUB_DPS, Elements.ELECTRIC),
        row(Labels.char_verina, "Verina", CharType.HEALER, Elements.SPECTRO),
        row(Labels.char_shorekeeper, "ShoreKeeper", CharType.HEALER, Elements.SPECTRO),
        row(Labels.char_suisui, "Suisui", CharType.HEALER),
        row(Labels.char_taoqi, "Taoqi", CharType.HEALER, Elements.HAVOC),
        row(listOf(Labels.char_rover, Labels.char_rover_male), "Rover", CharType.MAIN_DPS),
        row(Labels.char_encore, "Encore", CharType.MAIN_DPS, Elements.FIRE),
        row(Labels.char_jianxin, "Jianxin", CharType.HEALER, Elements.WIND),
        row(listOf(Labels.char_sanhua, Labels.char_sanhua2), "Sanhua", CharType.SUB_DPS, Elements.ICE),
        row(listOf(Labels.char_jinhsi, Labels.char_jinhsi2), "Jinhsi", CharType.MAIN_DPS, Elements.SPECTRO),
        row(Labels.char_yuanwu, "Yuanwu", CharType.SUB_DPS, Elements.ELECTRIC),
        row(listOf(Labels.chang_changli, Labels.char_changli2), "Changli", CharType.MAIN_DPS, Elements.FIRE),
        row(Labels.char_chixia, "Chixia", CharType.MAIN_DPS, Elements.FIRE),
        row(Labels.char_danjin, "Danjin", CharType.SUB_DPS, Elements.HAVOC),
        row(Labels.char_baizhi, "Baizhi", CharType.HEALER, Elements.ICE),
        row(Labels.char_calcharo, "Calcharo", CharType.MAIN_DPS, Elements.ELECTRIC),
        row(Labels.char_jiyan, "Jiyan", CharType.MAIN_DPS, Elements.WIND),
        row(Labels.char_lingyang, "Lingyang", CharType.MAIN_DPS, Elements.ICE),
        row(Labels.char_mortefi, "Mortefi", CharType.SUB_DPS, Elements.FIRE),
        row(Labels.char_zhezhi, "Zhezhi", CharType.SUB_DPS, Elements.ICE),
        row(Labels.char_xiangliyao, "Xiangliyao", CharType.MAIN_DPS, Elements.ELECTRIC),
        row(Labels.char_camellya, "Camellya", CharType.MAIN_DPS, Elements.HAVOC),
        row(Labels.char_youhu, "Youhu", CharType.HEALER, Elements.ICE),
        row(listOf(Labels.char_carlotta, Labels.char_carlotta2), "Carlotta", CharType.MAIN_DPS, Elements.ICE),
        row(Labels.char_roccia, "Roccia", CharType.SUB_DPS, Elements.HAVOC),
        row(Labels.char_phoebe, "Phoebe", CharType.SUB_DPS, Elements.SPECTRO),
        row(Labels.char_brant, "Brant", CharType.HEALER, Elements.FIRE),
        row(Labels.char_cantarella, "Cantarella", CharType.HEALER, Elements.HAVOC),
        row(listOf(Labels.char_zani, Labels.char_zani2), "Zani", CharType.MAIN_DPS, Elements.SPECTRO),
        row(Labels.char_ciaccona, "Ciaccona", CharType.SUB_DPS, Elements.WIND),
        row(Labels.char_cartethyia, "Cartethyia", CharType.MAIN_DPS, Elements.WIND),
        row(Labels.char_lupa, "Lupa", CharType.SUB_DPS, Elements.FIRE),
        row(Labels.char_phrolova, "Phrolova", CharType.MAIN_DPS, Elements.HAVOC),
        row(Labels.Augusta, "Augusta", CharType.MAIN_DPS, Elements.ELECTRIC),
        row(Labels.char_iuno, "Iuno", CharType.SUB_DPS, Elements.WIND),
        row(Labels.char_galbrena, "Galbrena", CharType.MAIN_DPS, Elements.FIRE),
        row(Labels.char_chouyuan, "Qiuyuan", CharType.SUB_DPS, Elements.WIND),
        row(listOf(Labels.char_chisa, Labels.char_chisa2), "Chisa", CharType.HEALER, Elements.HAVOC, buffTime = 20.0),
        row(Labels.char_denia, "Denia", CharType.SUB_DPS, Elements.FIRE, buffTime = 14.0),
        row(Labels.char_douling, "Douling", CharType.HEALER, Elements.ELECTRIC),
        row(listOf(Labels.char_linnai, Labels.char_linnai2), "Linnai", CharType.SUB_DPS, Elements.SPECTRO),
        row(listOf(Labels.char_moning, Labels.char_moning_new), "Mornye", CharType.HEALER, Elements.FIRE),
        row(Labels.char_aemeath, "Aemeath", CharType.MAIN_DPS, Elements.FIRE),
        row(Labels.char_xigelika, "Xigelika", CharType.MAIN_DPS, Elements.WIND),
        row(Labels.char_luhesi, "Luhesi", CharType.MAIN_DPS, Elements.SPECTRO),
        row(listOf(Labels.char_hiyuki, Labels.char_hiyuki2), "Hiyuki", CharType.MAIN_DPS, Elements.ICE),
        row(Labels.char_lucilla, "Lucilla", CharType.SUB_DPS, Elements.ICE, targetBoxShortCombatCheck = true),
        row(Labels.char_lucy, "Lucy", CharType.MAIN_DPS, Elements.SPECTRO),
        row(Labels.char_lumi, "Lumi", CharType.SUB_DPS, Elements.ELECTRIC),
        row(Labels.char_rebecca, "Rebecca", CharType.SUB_DPS, Elements.ELECTRIC),
        row(Labels.char_qingxiao, "Qingxiao", CharType.MAIN_DPS, Elements.WIND),
        row(Labels.char_jingran, "JingRan", CharType.MAIN_DPS, Elements.FIRE),
        row(Labels.char_hsin, "Hsin", CharType.MAIN_DPS, Elements.ELECTRIC),
        row(Labels.char_suoming, "Suoming", CharType.SUB_DPS, Elements.ELECTRIC, buffTime = 8.0),
        row(Labels.char_lily, "Lily", CharType.HEALER, Elements.SPECTRO, buffTime = 30.0),
    )

    /** template name -> info (Python char_dict). */
    val charDict: Map<String, CharInfo> = LinkedHashMap<String, CharInfo>().apply {
        for ((names, info) in charDictRaw) for (n in names) put(n, info)
    }

    /** Python char_names (all portrait template names). */
    val charNames: List<String> get() = charDict.keys.toList()

    private fun getCharType(task: BaseCombatTask, info: CharInfo): CharType = info.charType
    private fun getBuffTime(task: BaseCombatTask, info: CharInfo): Double = info.buffTime

    private fun applyCharConfig(task: BaseCombatTask, char: BaseChar, info: CharInfo?): BaseChar {
        if (info != null) {
            char.charName = info.canonicalName
            char.setCharType(getCharType(task, info))
            char.setBuffTime(getBuffTime(task, info))
            char.targetBoxShortCombatCheck = info.targetBoxShortCombatCheck
        }
        return char
    }

    /** MOBILE-HUD: matches the PC portrait templates of one character inside [box]. */
    private fun findRegisteredChar(task: BaseCombatTask, box: Box, info: CharInfo): Box? {
        val templateNames = info.templateNames
        if (templateNames.size == 1) return task.findOne(templateNames[0], box = box, threshold = 0.6)
        return task.findBestMatchInBox(box, templateNames, threshold = 0.6)
    }

    internal fun createByInfo(task: BaseCombatTask, index: Int, info: CharInfo, confidence: Double): BaseChar = create(task, index, info, confidence)

    private fun create(task: BaseCombatTask, index: Int, info: CharInfo, confidence: Double): BaseChar =
        applyCharConfig(
            task, classFor(info.className).create(
                task, index, info.canonicalName, confidence, info.ringIndex, getCharType(task, info), getBuffTime(task, info)
            ), info
        )

    /**
     * MOBILE-HUD: identifies the character whose PC portrait is inside [box] (team slot [index]); keeps [oldChar]
     * when it still matches or nothing matches.
     */
    fun getCharByPos(task: BaseCombatTask, box: Box, index: Int, oldChar: BaseChar?): BaseChar {
        val highestConfidence = 0
        var info: CharInfo? = null
        var name = "unknown"
        var char: Box? = null
        if (oldChar != null && oldChar.confidence > 0.92 && oldChar.charName in charDict) {
            info = charDict[oldChar.charName]!!
            char = findRegisteredChar(task, box, info)
            if (char != null) {
                val cls = classFor(info.className).cls
                if (!cls.isInstance(oldChar)) return create(task, index, info, char.confidence)
                applyCharConfig(task, oldChar, info)
                return oldChar
            }
        }
        if (char == null) {
            char = task.findBestMatchInBox(box, charNames, threshold = 0.6)
            if (char != null) {
                info = charDict[char.name]!!
                name = char.name ?: name
                return create(task, index, info, char.confidence)
            }
        }
        task.logInfo("could not find char $index $info $highestConfidence")
        if (oldChar != null) return oldChar
        if (task.debug) task.screenshot("could not find char $index")
        return BaseChar(task, index, charName = name)
    }
}

/**
 * Mobile: the character of a party-tracker member identified by its portrait template [templateName] (null =
 * not identified yet). Keeps [oldChar] when it is the same character.
 */
fun CharFactory.getCharByName(task: BaseCombatTask, templateName: String?, index: Int, oldChar: BaseChar?, confidence: Double): BaseChar {
    val info = templateName?.let { charDict[it] }
    if (info == null) {
        if (oldChar != null && oldChar.charName == "unknown") return oldChar.also { it.index = index }
        return BaseChar(task, index, charName = "unknown")
    }
    if (oldChar != null && oldChar.charName == info.canonicalName && classFor(info.className).cls.isInstance(oldChar)) {
        oldChar.index = index
        return oldChar
    }
    return createByInfo(task, index, info, confidence)
}

fun isFloat(s: String): Boolean = s.toDoubleOrNull() != null
