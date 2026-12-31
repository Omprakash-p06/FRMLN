package com.frmln.camera.ui

enum class LookId(val label: String) {
    NEUT("NEUT"),
    CHRM("CHRM"),
    MONO("MONO"),
    ;

    fun next(): LookId = entries[(ordinal + 1) % entries.size]
}
