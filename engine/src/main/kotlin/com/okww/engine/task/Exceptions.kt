package com.okww.engine.task

/** Thrown at the next cooperative check point (sleep / frame / input) when the task was stopped. Never swallow it. */
class TaskDisabledException(msg: String = "task disabled") : RuntimeException(msg)

/** Raised by task code when an expected UI element cannot be found. */
class CannotFindException(msg: String) : RuntimeException(msg)

/** wait_until(..., raise_if_not_found=true) timed out. */
open class WaitFailedException(msg: String = "wait condition failed") : RuntimeException(msg)

/** The executor is shutting down. */
class FinishedException : RuntimeException("finished")

class CaptureException(msg: String) : RuntimeException(msg)

/** Used by combat code to break out of rotations when combat ends. */
open class FlowException(msg: String) : RuntimeException(msg)
