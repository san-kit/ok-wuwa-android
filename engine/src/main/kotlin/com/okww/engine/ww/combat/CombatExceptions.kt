package com.okww.engine.ww.combat

import com.okww.engine.task.FlowException

/** Not in combat (any more). */
open class NotInCombatException(message: String) : FlowException(message)

/** A character died (revive popup). */
open class CharDeadException(message: String) : NotInCombatException(message)

/** The team was revived; interrupts the current combat context so the task can re-enter. */
open class CharRevivedException(message: String) : CharDeadException(message)

/** Phone: the whole team was defeated in a team challenge, and its "Challenge Failed" screen was left through Exit. */
open class ChallengeFailedException(message: String) : CharDeadException(message)
