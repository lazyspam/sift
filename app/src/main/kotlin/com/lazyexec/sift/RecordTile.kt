package com.lazyexec.sift

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.lazyexec.sift.core.Prefs
import com.lazyexec.sift.core.str
import com.lazyexec.sift.reader.Access
import com.lazyexec.sift.record.Floating
import com.lazyexec.sift.record.Plan
import com.lazyexec.sift.record.Recorder

/** Quick settings: start the last kind of recording, or stop. */
class RecordTile : TileService() {
    override fun onStartListening() = draw()

    private fun draw() {
        val t = qsTile ?: return
        val on = Recorder.file != null
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = if (on) str(R.string.stop_recording) else str(R.string.tile_record)
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (on) Recorder.plan.label else Plan.last.label
        t.updateTile()
    }

    override fun onClick() {
        if (Recorder.file != null) {
            Recorder.stop()
            toast(str(R.string.recording_saved))
        }
        // Without root or Shizuku, Android gives logs only to an app that is on screen.
        else if (Prefs.access == Access.NONE || Prefs.access == Access.DIRECT) {
            val i = Intent(this, MainActivity::class.java).setAction("record").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34)
                startActivityAndCollapse(
                    android.app.PendingIntent.getActivity(this, 9, i, android.app.PendingIntent.FLAG_IMMUTABLE)
                )
            else @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated") startActivityAndCollapse(i)
        } else {
            Recorder.start(Plan.last.copy(launch = false))
            if (Plan.last.floating) Floating.show()
        }
        draw()
    }
}
