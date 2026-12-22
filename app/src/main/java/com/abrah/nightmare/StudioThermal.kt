package com.abrah.nightmare

// Android thermal status is independent of battery temperature. These are
// Studio's conservative cutoffs, not device ratings. A missing sensor has no vote.
internal object StudioThermal {
    fun stop(level: Int, tenths: Int?) = level >= 3 || (tenths != null && tenths >= 450)
    fun rest(level: Int, tenths: Int?) = level >= 2 || (tenths != null && tenths >= 420)
    fun cooled(level: Int, tenths: Int?) = level <= 1 && (tenths == null || tenths <= 400)
}
