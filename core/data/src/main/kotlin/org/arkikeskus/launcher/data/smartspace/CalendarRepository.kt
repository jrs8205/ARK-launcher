package org.arkikeskus.launcher.data.smartspace

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.provider.CalendarContract
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.arkikeskus.launcher.data.di.ApplicationScope
import java.util.TimeZone
import javax.inject.Inject

/** How far ahead the smartspace widget looks for the next calendar event. */
private const val LOOKAHEAD_MS = 7L * 24 * 60 * 60 * 1000

/** Upper bound on loaded instances PER BUCKET (timed / all-day) — the picker only ever needs the
 *  front of the window, and bucketing keeps a wall of all-day rows from starving a real meeting. */
private const val MAX_INSTANCES = 50

private const val DAY_MS = 24L * 60 * 60 * 1000

/**
 * Where the provider's instance window begins. All-day instances are stored as UTC midnights and
 * the provider compares the window against those raw values: west of UTC, today's all-day event
 * "ends" at 19:00 (New York) or 16:00 (Los Angeles) local time and fell out of a window starting
 * now, hours before the day was over. The all-day bucket starts a day earlier; [NextEventPicker]
 * drops what has really ended after the local shift.
 */
internal fun instanceWindowStart(now: Long, allDay: Boolean): Long = if (allDay) now - DAY_MS else now

/**
 * Calendar-event instances for the smartspace widget: the next [LOOKAHEAD_MS] window from the
 * calendar provider, re-queried when the calendar data changes (ContentObserver) or [refresh] is
 * called (resume / permission grant). Emits an empty list while READ_CALENDAR isn't granted.
 */
class CalendarRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _events = MutableStateFlow<List<CalendarEvent>>(emptyList())
    val events: StateFlow<List<CalendarEvent>> = _events.asStateFlow()

    private val lock = Any()
    private var profile: Long? = null
    private var generation = 0L
    private var observer: ContentObserver? = null
    private val refreshMutex = Mutex()

    fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** An in-flight provider call can return long after a switch, even back to the same profile. */
    fun selectProfile(selected: Long?) {
        synchronized(lock) {
            if (selected == profile) return
            profile = selected
            generation++
            stopObserving()
            _events.value = emptyList()
        }
        if (selected != null) refresh()
    }

    private fun stopObserving() {
        observer?.let { context.contentResolver.unregisterContentObserver(it) }
        observer = null
    }

    fun refresh(): Job {
        val requested = synchronized(lock) { generation }
        return scope.launch(Dispatchers.IO) {
            refreshMutex.withLock {
                synchronized(lock) {
                    if (profile == null || generation != requested) return@launch
                    if (!hasPermission()) {
                        stopObserving()
                        _events.value = emptyList()
                        return@launch
                    }
                    if (observer == null) {
                        val listener = object : ContentObserver(null) {
                            override fun onChange(selfChange: Boolean) { refresh() }
                        }
                        runCatching { context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, listener) }
                            .onSuccess { observer = listener }
                    }
                }
                // Provider I/O never holds the switch lock. Keep a good snapshot on transient errors.
                val timed = runCatching { queryInstances(allDay = false) }.getOrNull() ?: return@launch
                if (synchronized(lock) { generation != requested }) return@launch
                val allDay = runCatching { queryInstances(allDay = true) }.getOrNull() ?: return@launch
                synchronized(lock) {
                    if (generation == requested && hasPermission()) _events.value = timed + allDay
                }
            }
        }
    }

    private fun queryInstances(allDay: Boolean): List<CalendarEvent> {
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(instanceWindowStart(now, allDay).toString())
            .appendPath((now + LOOKAHEAD_MS).toString())
            .build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
        )
        // Bucketed by ALL_DAY so a window-front full of all-day instances can never truncate a
        // timed event out of the load before NextEventPicker prioritizes in memory.
        val selection = "${CalendarContract.Instances.VISIBLE} = 1 AND " +
            "${CalendarContract.Instances.ALL_DAY} = ${if (allDay) 1 else 0} AND " +
            "(${CalendarContract.Instances.STATUS} IS NULL OR " +
            "${CalendarContract.Instances.STATUS} != ${CalendarContract.Events.STATUS_CANCELED})"
        val list = ArrayList<CalendarEvent>()
        context.contentResolver.query(
            uri, projection, selection, null, "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { c ->
            val zone = TimeZone.getDefault()
            while (list.size < MAX_INSTANCES && c.moveToNext()) {
                val isAllDay = c.getInt(4) == 1
                var begin = c.getLong(2)
                var end = c.getLong(3)
                // All-day instances are stored as UTC midnights; shift to LOCAL midnights so the
                // picker's ongoing/upcoming decisions and the rendered day are the user's day.
                if (isAllDay) {
                    begin -= zone.getOffset(begin)
                    end -= zone.getOffset(end)
                }
                // The widened all-day window also returns yesterday's instances: ended, never shown,
                // and they must not fill the load's size limit ahead of today's event.
                if (end <= now) continue
                list += CalendarEvent(c.getLong(0), c.getString(1).orEmpty(), begin, end, isAllDay)
            }
        }
        return list
    }
}
