package com.lazyexec.sift.core

import java.io.File

fun File.writeSafely(text: String) {
    val t = File(path + ".tmp")
    t.writeText(text)
    if (!t.renameTo(this)) {
        delete()
        t.renameTo(this)
    }
}
