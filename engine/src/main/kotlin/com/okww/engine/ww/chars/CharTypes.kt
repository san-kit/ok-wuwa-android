package com.okww.engine.ww.chars

import com.okww.engine.core.ColorRange

const val SKILL_TIME_OUT = 15.0
/** stop pressing E once it has stayed ready this long after the first press */
const val RESONANCE_STILL_READY_TIME_OUT = 2.0

/** Team role (Python StrEnum CharType; [value] is the Python string value). */
enum class CharType(val value: String) {
    MAIN_DPS("MainDps"),
    SUB_DPS("SubDps"),
    HEALER("Healer");

    override fun toString() = value
}

/** Python IntEnum SwitchPriority. Plain Ints so characters can return e.g. `SwitchPriority.HIGH + 1`. */
object SwitchPriority {
    const val NO = 0
    const val LOW = 100
    const val NORMAL = 200
    const val HIGH = 300
    const val MUST = 400
}

/** Python IntEnum Elements (concerto ring colour index). */
object Elements {
    const val SPECTRO = 0
    const val ELECTRIC = 1
    const val FIRE = 2
    const val ICE = 3
    const val WIND = 4
    const val HAVOC = 5
}

val DEFAULT_BUFF_TIME_BY_TYPE: Map<CharType, Double> = mapOf(
    CharType.MAIN_DPS to 14.0,
    CharType.SUB_DPS to 14.0,
    CharType.HEALER to 28.0,
)

fun getDefaultBuffTime(charType: CharType? = CharType.MAIN_DPS): Double =
    DEFAULT_BUFF_TIME_BY_TYPE[charType ?: CharType.MAIN_DPS] ?: 0.0

/** White range used to detect the forte gauge being full. */
val forteWhiteColor = ColorRange.rgb(244, 255, 246, 255, 250, 255)

/** Skill CD hint dot colour. */
val dotColor = ColorRange.rgb(195, 255, 195, 255, 195, 255)

/** Python click_resonance() tuple: (clicked, duration, animated). */
data class ResonanceResult(val clicked: Boolean, val duration: Double, val animated: Boolean)
