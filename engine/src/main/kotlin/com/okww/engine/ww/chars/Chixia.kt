package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Chixia.py (uses the generic rotation; the custom do_perform is commented out in Python). */
class Chixia(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    var bullets = 0

    // def do_perform(self):
    //     if self.resonance_available():
    //         if self.bullets > 35:
    //             self.task.send_key_down(self.get_resonance_key())
    //             self.sleep(3)
    //             self.click
    //         else:
    //             self.task.send_key_up(self.get_resonance_key())
    //     self.switch_next_char()
}
