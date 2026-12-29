package com.lazyexec.sift

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.str
import com.lazyexec.sift.crash.CrashPage
import com.lazyexec.sift.crash.Crashes
import com.lazyexec.sift.crash.CrashesPage
import com.lazyexec.sift.crash.Notify
import com.lazyexec.sift.crash.WatchService
import com.lazyexec.sift.home.HomePage
import com.lazyexec.sift.logs.LogsPage
import com.lazyexec.sift.record.RecordPage
import com.lazyexec.sift.record.Recorder
import com.lazyexec.sift.record.RecordingPage
import com.lazyexec.sift.record.recordSheet
import com.lazyexec.sift.settings.SettingsPage
import com.lazyexec.sift.ui.EASE
import com.lazyexec.sift.ui.Page
import com.lazyexec.sift.ui.TabBar
import com.lazyexec.sift.ui.Ui
import com.lazyexec.sift.ui.bottom
import com.lazyexec.sift.ui.top

class MainActivity : Activity() {
    lateinit var ui: Ui
    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var bar: TabBar
    private lateinit var tabs: List<Page>
    private val stack = ArrayList<Page>()
    private var tab = 0
    private var resumed = false
    private var top = 0
    private var bottom = 0
    private var placed = false
    private val insetViews = java.util.WeakHashMap<View, (Int, Int) -> Unit>()
    private val results = HashMap<Int, (Uri) -> Unit>()

    private val current
        get() = stack.lastOrNull() ?: tabs[tab]

    override fun onCreate(state: Bundle?) {
        super.onCreate(null)
        ui = Ui(this)
        ui.edge(window)
        window.decorView.setBackgroundColor(ui.bg)
        root = FrameLayout(this)
        content = FrameLayout(this)
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        bar =
            TabBar(
                ui,
                content,
                listOf(
                    Triple(R.drawable.ic_home, R.drawable.ic_home_on, str(R.string.tab_home)),
                    Triple(R.drawable.ic_logs, R.drawable.ic_logs_on, str(R.string.tab_logs)),
                    Triple(R.drawable.ic_record, R.drawable.ic_record_on, str(R.string.tab_record)),
                    Triple(R.drawable.ic_crash, R.drawable.ic_crash_on, str(R.string.tab_crashes)),
                ),
            ) {
                open(it)
            }
        // The page fades out under the bar instead of being cut by the edge of the screen.
        val fade =
            View(this).apply {
                background =
                    android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                        intArrayOf(ui.bg, ui.tint(ui.bg, 0)),
                    )
            }
        root.addView(fade, FrameLayout.LayoutParams(-1, ui.dp(110), Gravity.BOTTOM))
        root.addView(
            bar,
            FrameLayout.LayoutParams(
                ui.dp(minOf(324, resources.configuration.screenWidthDp - 24)),
                ui.dp(62),
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ),
        )
        root.setOnApplyWindowInsetsListener { _, i ->
            val keyboard = Build.VERSION.SDK_INT >= 30 && i.isVisible(android.view.WindowInsets.Type.ime())
            // Sent again and again on some phones: laying everything out each time costs a lot.
            if (placed && top == i.top() && bottom == i.bottom() && keyboard == (bar.visibility == View.GONE))
                return@setOnApplyWindowInsetsListener i
            top = i.top()
            bottom = i.bottom()
            placed = true
            bar.visibility = if (keyboard) View.GONE else View.VISIBLE
            fade.visibility = bar.visibility
            fade.layoutParams.height = bottom + ui.dp(110)
            fade.requestLayout()
            (bar.layoutParams as FrameLayout.LayoutParams).bottomMargin = bottom + ui.dp(12)
            bar.requestLayout()
            insetViews.values.toList().forEach { it(top, bottom) }
            i
        }
        root.viewTreeObserver.addOnScrollChangedListener { bar.refresh() }
        root.viewTreeObserver.addOnGlobalLayoutListener { bar.refresh() }
        setContentView(root)
        ui.edge(window) // HyperOS forgets the bar colours when they are set before there is any content
        tabs = listOf(HomePage(this), LogsPage(this), RecordPage(this), CrashesPage(this))
        tab = (state?.getInt("tab") ?: 0).coerceIn(tabs.indices)
        content.addView(tabs[tab].view)
        bar.select(tab, false)
        if (Prefs.watch && !WatchService.isRunning) WatchService.start(this)
        if (state == null) route(intent)
        else if (state.getBoolean("settings")) push(SettingsPage(this)) // a new theme starts the screen again
    }

    override fun onSaveInstanceState(s: Bundle) {
        s.putInt("tab", tab)
        s.putBoolean("settings", stack.any { it is SettingsPage })
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        route(i)
    }

    private fun route(i: Intent) {
        when (i.action) {
            "record" -> {
                i.action = null
                open(2)
                root.post { recordSheet(this) }
            }
            "logs" -> {
                i.action = null
                openLogs()
            }
        }
        i.getStringExtra("recording")?.let { n ->
            i.removeExtra("recording")
            java.io
                .File(Recorder.dir, java.io.File(n).name)
                .takeIf { it.exists() }
                ?.let { push(RecordingPage(this, it)) }
        }
        val id = i.getLongExtra("crash", 0)
        if (id == 0L) return
        i.removeExtra("crash")
        Crashes.all().firstOrNull { it.id == id }?.let { push(CrashPage(this, it)) }
    }

    /** Calls back now and whenever the bars change. */
    fun insets(v: View, f: (Int, Int) -> Unit) {
        insetViews[v] = f
        f(top, bottom)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        visible = true
        WatchService.nudge()
        Recorder.nudge()
        current.shown()
    }

    override fun onPause() {
        resumed = false
        visible = false
        current.hidden()
        super.onPause()
    }

    fun open(i: Int) {
        if (i == tab) return
        hideKeyboard()
        val old = tabs[tab]
        tab = i
        if (resumed) old.hidden()
        content.removeAllViews()
        content.addView(
            tabs[i].view.apply {
                alpha = 0f
                animate().alpha(1f).setDuration(140).setUpdateListener { bar.refresh() }.start()
            }
        )
        bar.select(i, true)
        if (resumed) tabs[i].shown()
    }

    /** Opens the Logs tab from anywhere. */
    fun openLogs() {
        while (stack.isNotEmpty()) pop(false)
        open(1)
    }

    fun push(p: Page) {
        hideKeyboard()
        if (resumed) current.hidden()
        stack += p
        p.view.isClickable = true
        root.addView(p.view, FrameLayout.LayoutParams(-1, -1))
        p.view.elevation = ui.dp(12f + stack.size).toFloat()
        p.view.outlineProvider = null
        p.view.translationX = root.width * .3f
        p.view.alpha = 0f
        p.view.animate().translationX(0f).alpha(1f).setDuration(260).setInterpolator(EASE).start()
        if (resumed) p.shown()
    }

    fun pop(animate: Boolean = true) {
        val p = stack.removeLastOrNull() ?: return
        hideKeyboard()
        if (resumed) p.hidden()
        if (animate)
            p.view
                .animate()
                .translationX(root.width * .3f)
                .alpha(0f)
                .setDuration(200)
                .setInterpolator(EASE)
                .withEndAction { root.removeView(p.view) }
                .start()
        else root.removeView(p.view)
        if (resumed) current.shown()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (current.back()) return
        if (stack.isNotEmpty()) pop() else if (tab != 0) open(0) else @Suppress("DEPRECATION") super.onBackPressed()
    }

    /** A search field stays out of the way until its icon is tapped; closing it clears it. */
    fun toggleSearch(e: android.widget.EditText, closed: () -> Unit = {}) {
        if (e.visibility == View.VISIBLE) {
            hideKeyboard()
            e.visibility = View.GONE
            if (e.text.isNotEmpty()) e.setText("")
            closed()
        } else {
            e.visibility = View.VISIBLE
            e.requestFocus()
            getSystemService(InputMethodManager::class.java).showSoftInput(e, 0)
        }
    }

    fun showKeyboard(e: android.widget.EditText) {
        e.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(e, 0)
    }

    fun hideKeyboard() {
        currentFocus?.let {
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
            it.clearFocus()
        }
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        root.requestApplyInsets()
    }

    // ---- files

    fun create(name: String, type: String = "application/octet-stream", done: (Uri) -> Unit) =
        file(Intent(Intent.ACTION_CREATE_DOCUMENT).setType(type).putExtra(Intent.EXTRA_TITLE, name), done)

    fun choose(type: String = "*/*", done: (Uri) -> Unit) =
        file(Intent(Intent.ACTION_OPEN_DOCUMENT).setType(type), done)

    private fun file(i: Intent, done: (Uri) -> Unit) {
        val code = 100 + results.size
        results[code] = done
        runCatching { @Suppress("DEPRECATION") startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), code) }
            .onFailure { toast(str(R.string.no_file_picker)) }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val f = results[code] ?: return
        data?.data?.takeIf { result == RESULT_OK }?.let(f)
    }

    companion object {
        @Volatile
        var visible = false
            private set
    }

    private var afterAsk: (() -> Unit)? = null

    /**
     * Runs [then] once the phone lets us see the installed apps, or has said no. Only Xiaomi and a few others ask at
     * all.
     */
    fun withApps(then: () -> Unit) {
        val p = "com.android.permission.GET_INSTALLED_APPS"
        val asks = runCatching {
            @Suppress("DEPRECATION") (packageManager.getPermissionInfo(p, 0).protectionLevel and 0xf) ==
                android.content.pm.PermissionInfo.PROTECTION_DANGEROUS
        }
            .getOrDefault(false)
        if (!asks || checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED) then()
        else {
            afterAsk = then
            requestPermissions(arrayOf(p), 2)
        }
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, results: IntArray) {
        if (code == 2) {
            afterAsk?.invoke()
            afterAsk = null
        }
    }

    fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !Notify.allowed)
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
    }
}
