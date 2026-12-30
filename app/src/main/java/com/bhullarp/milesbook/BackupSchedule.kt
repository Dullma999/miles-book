package com.bhullarp.milesbook

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.first
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Auto-backup scheduling (Off / Daily / Weekly).
 *
 * Honest limit: Android cannot silently upload to Prem's Google Drive
 * without Google sign-in / Drive API setup in the app. So the scheduled
 * job creates the backup files on time and posts a notification;
 * Prem taps it and chooses Drive to finish saving. Nothing is faked —
 * the UI says exactly this.
 */
enum class BackupFrequency(val label: String, val days: Long) {
    OFF("Off", 0), DAILY("Daily", 1), WEEKLY("Weekly", 7)
}

object BackupPrefs {
    private const val PREFS = "backup"
    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun frequency(ctx: Context): BackupFrequency =
        runCatching { BackupFrequency.valueOf(p(ctx).getString("frequency", "OFF")!!) }
            .getOrDefault(BackupFrequency.OFF)

    fun lastBackupAt(ctx: Context): Long = p(ctx).getLong("lastBackupAt", 0L)
    fun lastExportAt(ctx: Context): Long = p(ctx).getLong("lastExportAt", 0L)
    fun nextDueAt(ctx: Context): Long = p(ctx).getLong("nextDueAt", 0L)

    fun markBackupSaved(ctx: Context) {
        val now = System.currentTimeMillis()
        val f = frequency(ctx)
        p(ctx).edit().putLong("lastBackupAt", now).putLong("lastExportAt", now)
            .putLong("nextDueAt", if (f == BackupFrequency.OFF) 0L else now + TimeUnit.DAYS.toMillis(f.days))
            .apply()
    }

    fun markExportCreated(ctx: Context) {
        p(ctx).edit().putLong("lastExportAt", System.currentTimeMillis()).apply()
    }

    /** Apply Off/Daily/Weekly: (re)schedule or cancel the periodic backup job. */
    fun setFrequency(ctx: Context, f: BackupFrequency) {
        val now = System.currentTimeMillis()
        p(ctx).edit().putString("frequency", f.name)
            .putLong("nextDueAt", if (f == BackupFrequency.OFF) 0L else now + TimeUnit.DAYS.toMillis(f.days))
            .apply()
        val wm = WorkManager.getInstance(ctx.applicationContext)
        if (f == BackupFrequency.OFF) {
            wm.cancelUniqueWork(BackupWorker.UNIQUE_NAME)
        } else {
            val request = PeriodicWorkRequestBuilder<BackupWorker>(f.days, TimeUnit.DAYS)
                .setInitialDelay(f.days, TimeUnit.DAYS)
                .addTag(BackupWorker.UNIQUE_NAME)
                .build()
            wm.enqueueUniquePeriodicWork(
                BackupWorker.UNIQUE_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
            )
        }
    }

    fun fmt(ts: Long): String =
        if (ts <= 0L) "never" else SimpleDateFormat("MMM d, yyyy h:mm a", Locale.CANADA).format(Date(ts))
}

/** Writes the current backup files into app storage; returns (json, csv). */
suspend fun writeBackupFiles(ctx: Context): Pair<File, File> {
    val trips = AppDb.get(ctx).trips().all().first()
    val dir = File(ctx.filesDir, "backup").apply { mkdirs() }
    val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.CANADA).format(Date())
    val json = File(dir, "milesbook-backup-$stamp.json").apply { writeText(BackupCodec.toJson(trips)) }
    val csv = File(dir, "milesbook-backup-$stamp.csv").apply { writeText(BackupCodec.toCsv(trips)) }
    BackupPrefs.markExportCreated(ctx)
    return json to csv
}

class BackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (BackupPrefs.frequency(ctx) == BackupFrequency.OFF) return Result.success()
        val trips = AppDb.get(ctx).trips().all().first()
        // Roll the next-due date forward even if there is nothing to back up.
        val f = BackupPrefs.frequency(ctx)
        ctx.getSharedPreferences("backup", Context.MODE_PRIVATE).edit()
            .putLong("nextDueAt", System.currentTimeMillis() + TimeUnit.DAYS.toMillis(f.days)).apply()
        if (trips.isEmpty()) return Result.success()
        writeBackupFiles(ctx)
        notifyBackupReady(ctx, trips.size)
        return Result.success()
    }

    private fun notifyBackupReady(ctx: Context, tripCount: Int) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "MilesBook backup", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "Scheduled backup ready to save to Google Drive" }
            )
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return // backup file is still created; Settings shows it is ready
        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_BACKUP, true)
        }
        val pending = PendingIntent.getActivity(
            ctx, 1, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("MilesBook backup ready")
            .setContentText("$tripCount trips exported — tap to save to Google Drive")
            .setStyle(NotificationCompat.BigTextStyle()
                .bigText("$tripCount trips exported. Tap to open MilesBook and save the backup to Google Drive."))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(ctx).notify(1, notification)
    }

    companion object {
        const val UNIQUE_NAME = "milesbook-auto-backup"
        private const val CHANNEL = "milesbook-backup"
    }
}
