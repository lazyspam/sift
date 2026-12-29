package com.lazyexec.sift.core

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import android.text.format.Formatter
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import com.lazyexec.sift.R
import com.lazyexec.sift.app
import java.text.NumberFormat
import java.util.Locale

/** Where the words come from. Unit tests have no Android, so they bring their own. */
interface Texts {
    val locale: Locale

    fun one(id: Int, args: Array<out Any>): String

    fun many(id: Int, n: Int, args: Array<out Any>): String
}

/**
 * The texts in the resources. On a phone in a language Sift does not have, the texts are English: then the numbers,
 * dates and plurals must be English too, and not those of the phone.
 */
private object AppTexts : Texts {
    private var phone: LocaleList? = null
    private lateinit var words: Context
    override val locale: Locale
        get() = words().resources.configuration.locales[0]

    @Synchronized
    fun words(): Context {
        val now = app.resources.configuration.locales
        if (now != phone) {
            val has = Locale.forLanguageTag(app.getString(R.string.language))
            words =
                if (has.language.isEmpty() || has.language == now[0].language) app
                else app.createConfigurationContext(Configuration().apply { setLocale(has) })
            phone = now
        }
        return words
    }

    override fun one(id: Int, args: Array<out Any>): String =
        words().run { if (args.isEmpty()) getString(id) else getString(id, *args) }

    override fun many(id: Int, n: Int, args: Array<out Any>): String = words().resources.getQuantityString(id, n, *args)
}

var texts: Texts = AppTexts

/** A text in the language of the app. Whole sentences only: other languages order their words differently. */
fun str(@StringRes id: Int, vararg args: Any): String = texts.one(id, args)

/** A text that depends on a number, which is its first argument. */
fun many(@PluralsRes id: Int, n: Int, vararg args: Any): String = texts.many(id, n, arrayOf(n, *args))

/** 12,345 the way the language writes it. */
fun num(n: Number): String = "%,d".format(texts.locale, n)

fun percent(n: Int): String = NumberFormat.getPercentInstance(texts.locale).format(n / 100.0)

fun fileSize(bytes: Long): String = Formatter.formatShortFileSize(AppTexts.words(), bytes)
