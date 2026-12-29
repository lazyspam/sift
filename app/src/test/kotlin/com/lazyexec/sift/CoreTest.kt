package com.lazyexec.sift

import com.lazyexec.sift.ai.Digest
import com.lazyexec.sift.ai.looseRefs
import com.lazyexec.sift.ai.refsIn
import com.lazyexec.sift.core.Clock
import com.lazyexec.sift.core.texts
import com.lazyexec.sift.crash.CrashAssembler
import com.lazyexec.sift.crash.CrashReport
import com.lazyexec.sift.crash.CrashType
import com.lazyexec.sift.crash.Trace
import com.lazyexec.sift.crash.TraceRow
import com.lazyexec.sift.crash.brief
import com.lazyexec.sift.crash.meaning
import com.lazyexec.sift.crash.problem
import com.lazyexec.sift.crash.trace
import com.lazyexec.sift.logs.Buffers
import com.lazyexec.sift.logs.Filter
import com.lazyexec.sift.logs.LogLine
import com.lazyexec.sift.logs.Matcher
import com.lazyexec.sift.logs.alike
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class CoreTest {
    private var id = 0L

    @Before
    fun words() {
        texts = English
    }

    private fun line(
        tag: String,
        msg: String,
        prio: Int = 4,
        pid: Int = 1,
        uid: Int = 10100,
        buffer: Int = 0,
        time: Long = 1000,
    ) = LogLine(++id, time, buffer, prio, pid, pid, uid, tag, msg)

    private val pk = { uid: Int -> if (uid == 10100) listOf("com.a") else listOf("com.b") }

    @Test
    fun filtersShowAndHide() {
        val show = Filter(1, tag = "Net")
        val hide = Filter(2, including = false, content = "noise")
        val app = Filter(3, pkg = "com.b")
        val m = Matcher(listOf(show, hide, app), "", 2, pk)
        assertTrue(m.matches(line("net", "hello")))
        assertFalse(m.matches(line("net", "some NOISE")))
        assertFalse(m.matches(line("other", "hello")))
        assertTrue(m.matches(line("other", "hello", uid = 10200)))
        assertTrue(Matcher(listOf(show.copy(enabled = false)), "HEL", 2, pk).matches(line("x", "hello")))
        assertFalse(Matcher(emptyList(), "", 5, pk).matches(line("x", "y")))
        assertTrue(Matcher(listOf(Filter(1, tag = "^N.t$", regex = true)), "", 2, pk).matches(line("Net", "")))
        assertFalse(Matcher(listOf(Filter(1, tag = "([", regex = true)), "", 2, pk).matches(line("Net", "")))
    }

    @Test
    fun assemblesInterleavedCrashes() {
        val got = ArrayList<CrashReport>()
        val a = CrashAssembler({ "by.uid" }) { got += it }
        a.add(line("AndroidRuntime", "FATAL EXCEPTION: main\nProcess: com.one, PID: 7", 6, 7, buffer = 4), 0)
        a.add(line("DEBUG", "*** *** *** *** ***", 7, 9, buffer = 4), 0)
        a.add(
            line(
                "AndroidRuntime",
                "java.lang.IllegalStateException: boom\n\tat com.one.A.b(A.java:1)",
                6,
                7,
                buffer = 4,
            ),
            0,
        )
        a.add(line("DEBUG", "pid: 8, tid: 8, name: x  >>> com.two:remote <<<", 7, 9, buffer = 4), 0)
        a.add(line("DEBUG", "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0", 7, 9, buffer = 4), 0)
        assertTrue(a.settle(100))
        assertEquals(0, got.size)
        assertFalse(a.settle(5000))
        assertEquals(listOf("com.one", "com.two"), got.map { it.pkg })
        assertEquals("java.lang.IllegalStateException: boom", got[0].title)
        assertTrue(got[1].title.startsWith("signal 11"))
        a.add(
            line("am_anr", "[0,123,com.three:ui,5,Input dispatching timed out, waited 5s]", buffer = Buffers.EVENTS),
            0,
        )
        assertEquals("com.three", got[2].pkg)
        assertEquals("Input dispatching timed out, waited 5s", got[2].title)
    }

    @Test
    fun hidesPersonalData() {
        val r =
            Digest.redact(
                "mail bob.x@mail.co from 192.168.0.7 mac aa:bb:cc:dd:ee:ff Bearer abcdef123456 api_key=\"hunter22\" sk-ant-abcdefghijkl fe80::1ff:fe23:4567:890a imei=123456789012345 +880 1712 345678 lat=23.81"
            )
        for (s in
            listOf(
                "bob",
                "192.168",
                "aa:bb",
                "abcdef123456",
                "hunter22",
                "abcdefghijkl",
                "fe80",
                "12345678901",
                "1712",
                "23.81",
            )) assertFalse("$s in $r", s in r)
    }

    @Test
    fun leavesUsefulTextAlone() {
        for (s in
            listOf(
                "at com.a.B.c(B.java:120)",
                "signal 11 (SIGSEGV), code 1, fault addr 0x0000000000000010",
                "Start proc 1234:com.a/u0a100",
                "12:30:45.123 took 1500ms",
                "android.view.View::draw",
                "token expired",
            )) assertEquals(s, Digest.redact(s))
    }

    @Test
    fun digestFoldsRepeatsAndKeepsErrors() {
        val l =
            (1..5000).map { line("spam", "tick $it") } +
                line("app", "it broke", 6) +
                (1..5000).map { line("spam", "tick $it") }
        val d = Digest.of(l, 4000, { "a" }, { "t" })
        assertTrue(d.text.contains("it broke"))
        assertTrue(d.text.contains("×10000"))
        assertTrue(d.text.length < 5000)
        assertEquals("it broke", d.refs.values.first { it.prio == 6 }.msg)
    }

    @Test
    fun hidesMessagesThatDifferOnlyInNumbers() {
        val m = Matcher(listOf(alike(line("a.b", "took (12) ms, 3 of 4"))), "", 2) { emptyList() }
        assertFalse(m.matches(line("a.b", "took (980) ms, 77 of 4")))
        assertTrue(m.matches(line("a.b", "took long")))
        assertTrue(m.matches(line("aXb", "took (12) ms, 3 of 4")))
    }

    @Test
    fun crashNamesAreShort() {
        assertEquals(
            "CrashedByAdbException: shell-induced crash",
            brief("android.app.RemoteServiceException\$CrashedByAdbException: shell-induced crash"),
        )
        assertEquals(
            "SecurityException: vibrate: no.such.Thing",
            brief("java.lang.SecurityException: vibrate: no.such.Thing\nmore"),
        )
        assertEquals("signal 11 (SIGSEGV), code 1", brief("signal 11 (SIGSEGV), code 1"))
        assertEquals("Input dispatching timed out", brief("Input dispatching timed out"))
    }

    @Test
    fun crashesSayWhatWentWrong() {
        fun p(t: CrashType, s: String) = problem(t, s).let { it.name + " / " + it.why }
        assertEquals("SecurityException / vibrate: no", p(CrashType.JAVA, "java.lang.SecurityException: vibrate: no"))
        assertEquals("NullPointerException / No reason given", p(CrashType.JAVA, "java.lang.NullPointerException"))
        assertEquals(
            "Not responding / Did not react to a touch or key in time",
            p(CrashType.ANR, "Input dispatching timed out (9c95d7b a.b/a.b.C is not responding. Waited 5000ms"),
        )
        assertEquals(
            "Native crash / Another process ended it (SIGSEGV)",
            p(CrashType.NATIVE, "signal 11 (SIGSEGV), code 0 (SI_USER from pid 18865, uid 0), fault addr --------"),
        )
        assertEquals(
            "Native crash / Used memory it may not touch (SIGSEGV)",
            p(CrashType.NATIVE, "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x10"),
        )
        assertEquals("Native crash / bad size", p(CrashType.NATIVE, "Abort message: 'bad size'"))
        fun k(s: String) = problem(CrashType.JAVA, s).key
        assertEquals(k("a.B: index 5 of 0x7f12"), k("a.B: index 71 of 0x8abc"))
        assertNotEquals(k("a.B: one"), k("a.B: two"))
    }

    @Test
    fun lineNumbersLoseTheirBrackets() {
        assertEquals("Closed L3. Also L5 L8 and L9-L12.", looseRefs("Closed [L3]. Also [L5, L8] and [L9-L12]."))
        assertEquals("Closed", looseRefs("Closed [L1"))
        assertEquals("Closed", looseRefs("Closed ["))
        assertEquals("keep [this] and arr[0]", looseRefs("keep [this] and arr[0]"))
        assertEquals(listOf(5, 8), refsIn("L5 L8 L5 HTML5"))
    }

    private fun Trace.brief() = rows.joinToString("\n") { "${it.kind} ${it.text}" }

    @Test
    fun javaReportsKeepWhatMatters() {
        val t =
            trace(
                CrashType.JAVA,
                "com.one.app",
                "FATAL EXCEPTION: main\nProcess: com.one.app, PID: 7\njava.lang.RuntimeException: outer\n\tat android.app.A.a(A.java:1)\n\tat android.app.A.b(A.java:2)\n\tat android.os.B.c(B.java:3)\n" +
                    "Caused by: java.lang.IllegalStateException: boom\n\tat okhttp3.Call.go(Call.kt:9)\n\tat com.one.app.Main\$1.onClick(Main.kt:42)\n\tat com.one.app.Main.x(Main.kt:50)\n\tat android.view.View.click(View.java:1)\n\t... 9 more",
            )
        assertEquals(
            "HEAD java.lang.RuntimeException: outer\nPLAIN at android.app.A.a(A.java:1)\nFOLD Show 2 lines from Android\nHEAD Caused by: java.lang.IllegalStateException: boom\nPLAIN at okhttp3.Call.go(Call.kt:9)\n" +
                "OWN at com.one.app.Main\$1.onClick(Main.kt:42)\nOWN at com.one.app.Main.x(Main.kt:50)\nFOLD Show 2 lines from Android",
            t.brief(),
        )
        assertEquals("Main.kt:42, in onClick", t.where)
        assertEquals("main", t.thread)
        assertEquals(
            "Inside Android, not in the app's own code",
            trace(
                    CrashType.JAVA,
                    "com.one.app",
                    "FATAL EXCEPTION: main\njava.lang.SecurityException: x\n\tat android.os.P.q(P.java:1)",
                )
                .where,
        )
        // The place is kept when the last cause never touches the app's code.
        assertEquals(
            "a.b",
            trace(
                    CrashType.JAVA,
                    "com.one.app",
                    "a.X: o\n\tat com.one.app.a.b(Unknown Source:3)\nCaused by: a.Y: i\n\tat java.io.F.g(F.java:1)",
                )
                .where,
        )
    }

    @Test
    fun nativeReportsKeepWhatMatters() {
        val t =
            trace(
                CrashType.NATIVE,
                "com.two",
                "*** ***\nABI: 'arm64'\npid: 8, tid: 9, name: worker one  >>> com.two <<<\nsignal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0\n    x0  00  x1  00\n    lr  00\nbacktrace:\n" +
                    "      #00 pc 00000000000e25cc  /apex/x/libc.so (__epoll+12) (BuildId: 48c4)\n      #01 pc 0000000000017cfc  /data/app/com.two/lib/arm64/libtwo.so (offset 0x10) (two::Run::go(int, char*)+244) (BuildId: 81)",
            )
        assertEquals(
            "FOLD Show 3 technical lines\nHEAD signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0\nFOLD Show 3 technical lines\nPLAIN #00 libc.so  __epoll+12\nOWN #01 libtwo.so  two::Run::go(int, char*)+244",
            t.brief(),
        )
        assertEquals("libtwo.so, in two::Run::go", t.where)
        assertEquals("worker one", t.thread)
        val sent =
            trace(
                CrashType.NATIVE,
                "com.two",
                "signal 11 (SIGSEGV), code 0 (SI_USER from pid 1, uid 0)\n  #00 pc 00aa  /data/misc/apexdata/com.android.art/dalvik-cache/arm64/boot.oat (x+1)",
            )
        assertEquals(TraceRow.Kind.PLAIN, sent.rows[1].kind)
        assertNull(sent.where)
    }

    @Test
    fun saysWhatACrashMeans() {
        assertEquals(
            "The app did something that needs the VIBRATE permission, and it does not have it.",
            meaning(
                CrashType.JAVA,
                "java.lang.SecurityException: vibrate: Neither user 1 nor current process has android.permission.VIBRATE.",
            ),
        )
        assertNotNull(meaning(CrashType.JAVA, "android.content.res.Resources\$NotFoundException: x"))
        assertNull(meaning(CrashType.JAVA, "a.b.OddException: x"))
    }

    @Test
    fun clockMatchesSimpleDateFormat() {
        val f = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)
        for (t in longArrayOf(0, 1, 999, 1798531368284, 1798531999999, 1774751399999, 1774751400000)) assertEquals(
            f.format(java.util.Date(t)),
            Clock.time(t),
        )
    }
}
