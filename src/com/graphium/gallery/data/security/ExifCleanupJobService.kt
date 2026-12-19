package com.graphium.gallery.data.security

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.graphium.gallery.GalleryApplication
import com.graphium.gallery.data.model.ExifRemovalMode
import com.graphium.gallery.data.model.ExifScheduleInterval
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Zero-dependency, 100% offline scheduled JobService that scans for photos with EXIF/GPS metadata
 * and creates privacy-clean EXIF-free copies on the user's configured schedule.
 */
class ExifCleanupJobService : JobService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val app = application as? GalleryApplication ?: run {
            jobFinished(params, false)
            return false
        }
        activeJob = serviceScope.launch {
            try {
                val prefs = app.preferencesRepository.preferencesFlow.first()
                if (prefs.exifRemovalMode != ExifRemovalMode.SCHEDULED &&
                    prefs.exifRemovalMode != ExifRemovalMode.AUTO
                ) {
                    return@launch
                }

                val media = app.mediaRepository.loadAllMedia()
                val dao = app.database.galleryDao()
                val existing = dao.observeAllMetadata().first().associateBy { it.mediaId }

                // First scan any new photos for EXIF metadata
                app.intelligenceEngine.scanExifMetadata(
                    items = media,
                    existingMetadata = existing,
                    forceRescan = false
                )

                val uncleanedIds = dao.getUncleanedExifMetadata().map { it.mediaId }.toSet()
                val targets = media.filter { !it.isVideo && it.id in uncleanedIds }
                var cleanedCount = 0
                for (item in targets) {
                    val saved = app.mediaRepository.stripLocationAndExifToCopy(item)
                    if (saved != null) {
                        dao.markExifCleaned(item.id)
                        cleanedCount++
                    }
                }
                if (cleanedCount > 0) {
                    app.preferencesRepository.setLastExifCleanupMs(System.currentTimeMillis())
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        activeJob?.cancel()
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}

object ExifCleanupScheduler {

    private const val JOB_ID = 4407

    fun syncSchedule(
        context: Context,
        mode: ExifRemovalMode,
        interval: ExifScheduleInterval
    ) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            ?: return
        if (mode != ExifRemovalMode.SCHEDULED) {
            scheduler.cancel(JOB_ID)
            return
        }
        val component = ComponentName(context, ExifCleanupJobService::class.java)
        val builder = JobInfo.Builder(JOB_ID, component)
            .setPeriodic(interval.intervalMs.coerceAtLeast(15L * 60L * 1000L))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setRequiresBatteryNotLow(true)
        }
        scheduler.schedule(builder.build())
    }
}
