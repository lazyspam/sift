package com.lazyexec.sift

import com.lazyexec.sift.core.Texts
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

private val RES = File("src/main/res")
private val CODE = File("src/main/kotlin/com/lazyexec/sift")

/** A strings.xml: name to its text, or to one text for every quantity. */
private class Strings(f: File) {
    val fixed = HashSet<String>()
    val all = LinkedHashMap<String, Map<String, String>>()

    init {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).documentElement
        for (e in elements(root)) {
            val name = e.getAttribute("name")
            if (e.getAttribute("translatable") == "false") fixed += name
            all[name] =
                if (e.tagName == "plurals") elements(e).associate { it.getAttribute("quantity") to plain(it) }
                else mapOf("" to plain(e))
        }
    }

    private fun elements(e: Element) = (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }

    private fun plain(e: Element) =
        Regex("""\\(.)""").replace(e.textContent) { if (it.groupValues[1] == "n") "\n" else it.groupValues[1] }
}

/** The English texts, straight from the file, for tests that run without Android. */
object English : Texts {
    override val locale: Locale = Locale.US
    private val strings by lazy { Strings(File(RES, "values/strings.xml")).all }

    private fun name(type: Class<*>, id: Int) = type.fields.first { it.getInt(null) == id }.name

    override fun one(id: Int, args: Array<out Any>): String {
        val s = strings.getValue(name(R.string::class.java, id)).getValue("")
        return if (args.isEmpty()) s else s.format(Locale.US, *args)
    }

    override fun many(id: Int, n: Int, args: Array<out Any>) =
        strings
            .getValue(name(R.plurals::class.java, id))
            .getValue(if (n == 1) "one" else "other")
            .format(Locale.US, *args)
}

/** Everything people read must be in strings.xml, or it can not be translated. */
class TextsTest {
    /** Looks like something to read, but is not: what Android writes into the log, and what goes to a computer. */
    private val notForPeople =
        listOf(
            "Deprecated in Java",
            "Content-Type",
            "Authorization",
            "Bearer ",
            "FATAL EXCEPTION",
            "*** FATAL EXCEPTION",
            "^Process: ",
            "Process: ",
            "PID: ",
            "SYSTEM PROCESS",
            "Abort message:",
            "ANR in ",
            "Input dispatching timed out",
            "Broadcast of",
            "executing service",
            "Caused by: ",
            "Suppressed: ",
            "Cause: ",
            "yyyy-MM-dd ",
            "adb shell pm grant ",
            // the example line in Settings
            "Player",
            "Playback started after ",
        )

    /** Reports for developers stay in English, and so do the instructions for the AI. */
    private val notForPeopleAtAll = setOf("Export.kt")

    @Test
    fun noTextInTheCode() {
        val found = ArrayList<String>()
        for (f in CODE.walk().filter { it.extension == "kt" && it.name !in notForPeopleAtAll }) {
            val src = f.readText()
            val prompt =
                src.indexOf("const val SYSTEM =").let { if (it < 0) IntRange.EMPTY else it..src.indexOf("\n\n", it) }
            for ((at, s) in literals(src)) {
                if (at in prompt || notForPeople.any(s::startsWith)) continue
                val t = s.replace(Regex("""\\[nt]"""), " ")
                if (CAPITAL.containsMatchIn(t) || WORDS.containsMatchIn(t))
                    found += "${f.name}:${src.take(at).count { it == '\n' } + 1} \"$s\""
            }
        }
        assertEquals("Move these to strings.xml", "", found.joinToString("\n"))
    }

    @Test
    fun noTextInTheManifestAndResources() {
        val hard = Regex("""android:(label|description|title|summary|text|hint|\w+Label|\w+Message)="[^@"]""")
        val files = RES.walk().filter { it.extension == "xml" } + File("src/main/AndroidManifest.xml")
        assertEquals(emptyList<String>(), files.filter { hard.containsMatchIn(it.readText()) }.map { it.name }.toList())
    }

    @Test
    fun everyTextIsUsed() {
        val used =
            (CODE.walk() + RES.walk() + File("src/main/AndroidManifest.xml"))
                .filter { it.isFile && it.extension in setOf("kt", "xml") }
                .flatMap { Regex("""(?:R\.string\.|R\.plurals\.|@string/)(\w+)""").findAll(it.readText()) }
                .map { it.groupValues[1] }
                .toSet()
        assertEquals(emptySet<String>(), Strings(File(RES, "values/strings.xml")).all.keys - used)
    }

    /** Runs over every values-xx folder: nothing missing, nothing extra, and the same %1$s in each text. */
    @Test
    fun translationsAreComplete() {
        val base = Strings(File(RES, "values/strings.xml"))
        fun marks(s: String) = Regex("""%\d+\$,?[sd]""").findAll(s).map { it.value.replace(",", "") }.toSortedSet()
        for ((name, forms) in base.all) for (s in forms.values) {
            val loose = s.replace(Regex("""%\d+\$,?[sd]"""), "")
            assertEquals("$name: number the arguments, like %1\$s", false, Regex("%[a-z,\\d]").containsMatchIn(loose))
        }
        for (f in
            RES.listFiles()!!.map { File(it, "strings.xml") }.filter { it.isFile && it.parentFile.name != "values" }) {
            val t = Strings(f)
            val lang = f.parentFile.name
            val tag = t.all["language"]?.get("").orEmpty()
            assertEquals(
                "$lang: its language text",
                lang.split('-')[1].removePrefix("b+").substringBefore('+'),
                tag.substringBefore('-'),
            )
            assertEquals("$lang: missing or extra", base.all.keys - base.fixed, t.all.keys.toSet())
            for ((name, forms) in t.all) {
                val want = marks(base.all.getValue(name).values.last())
                // "one" and "zero" may leave the number out.
                for ((q, s) in forms) if (q !in setOf("one", "zero")) assertEquals("$lang: $name", want, marks(s))
            }
        }
    }

    private companion object {
        val CAPITAL = Regex("""^\W*[A-Z][a-z]+(\W|$)""")
        /** Two words, or a word next to a value (which [literals] turns into a zero character). */
        val WORDS = Regex("""[A-Za-z]{2,}[,:;.]? +([A-Za-z]{2,}|\x00)|\x00 +[A-Za-z]{2,}""")

        /** Every "..." in Kotlin code with its place. Values inside become a zero character; """...""" is skipped. */
        fun literals(src: String): List<Pair<Int, String>> {
            val out = ArrayList<Pair<Int, String>>()
            fun code(from: Int, inside: Boolean): Int {
                var i = from
                var depth = 0
                while (i < src.length) {
                    val c = src[i]
                    when {
                        src.startsWith("//", i) -> i = src.indexOf('\n', i).let { if (it < 0) src.length else it }
                        src.startsWith("/*", i) -> i = src.indexOf("*/", i) + 2
                        c == '\'' -> i = src.indexOf('\'', if (src[i + 1] == '\\') i + 3 else i + 2) + 1
                        c == '"' -> {
                            val quote = if (src.startsWith("\"\"\"", i)) "\"\"\"" else "\""
                            val start = i
                            val s = StringBuilder()
                            i += quote.length
                            while (!src.startsWith(quote, i)) {
                                if (src[i] == '\\' && quote.length == 1) {
                                    s.append(src, i, i + 2)
                                    i += 2
                                } else if (src.startsWith("\${", i)) {
                                    s.append('\u0000')
                                    i = code(i + 2, true)
                                } else if (src[i] == '$' && src[i + 1].isLetter()) {
                                    s.append('\u0000')
                                    i++
                                    while (src[i].isLetterOrDigit() || src[i] == '_') i++
                                } else s.append(src[i++])
                            }
                            i += quote.length
                            if (quote.length == 1) out += start to s.toString()
                        }
                        c == '{' && inside -> {
                            depth++
                            i++
                        }
                        c == '}' && inside -> {
                            i++
                            if (depth-- == 0) return i
                        }
                        else -> i++
                    }
                }
                return i
            }
            code(0, false)
            return out
        }
    }
}
