package com.lazyexec.sift.reader

import com.lazyexec.sift.R
import com.lazyexec.sift.core.str
import com.lazyexec.sift.logs.Buffers
import com.lazyexec.sift.logs.LogLine
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/** Decodes the collector's output; blocks until it ends. */
class Frames(private val input: InputStream) {
    private var buf = ByteArray(64 shl 10)
    private val tags = HashMap<String, String>()

    fun read(lines: (List<LogLine>) -> Unit, dropped: (Int) -> Unit, status: (String) -> Unit) {
        var have = 0
        while (true) {
            val n = input.read(buf, have, buf.size - have)
            if (n < 0) return
            have += n
            var at = 0
            val batch = ArrayList<LogLine>()
            val b = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
            while (have - at >= 4) {
                val len = b.getInt(at)
                if (len < 1 || len > 1 shl 20) throw IOException(str(R.string.collector_garbled))
                if (have - at - 4 < len) {
                    if (len + 4 > buf.size) {
                        buf = buf.copyOf(len + 4)
                    }
                    break
                }
                val p = at + 4
                when (b.get(p).toInt()) {
                    1 -> {
                        val tagLen = b.getShort(p + 23).toInt() and 0xffff
                        val tag = String(buf, p + 25, tagLen, Charsets.UTF_8)
                        batch +=
                            LogLine(
                                ids.incrementAndGet(),
                                b.getLong(p + 15),
                                b.get(p + 1).toInt().let { if (it == 7) Buffers.KERNEL else it },
                                b.get(p + 2).toInt().coerceIn(2, 7),
                                b.getInt(p + 3),
                                b.getInt(p + 7),
                                b.getInt(p + 11),
                                tags.getOrPut(tag) {
                                    if (tags.size > 4000) tags.clear()
                                    tag
                                },
                                String(buf, p + 25 + tagLen, len - 25 - tagLen, Charsets.UTF_8),
                            )
                    }
                    2 -> dropped(b.getInt(p + 1))
                    3 -> {
                        if (batch.isNotEmpty()) {
                            lines(ArrayList(batch))
                            batch.clear()
                        }
                        status(String(buf, p + 1, len - 1))
                    }
                }
                at += 4 + len
            }
            if (batch.isNotEmpty()) lines(batch)
            if (at > 0) {
                System.arraycopy(buf, at, buf, 0, have - at)
                have -= at
            }
        }
    }

    private companion object {
        val ids = AtomicLong()
    }
}
