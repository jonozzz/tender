package nl.wiebenieuwenhuis.tender.widget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Refreshes the camera widgets once the device has network access again, after an update that Doze or a lost network blocked. */
class CameraWidgetRefreshJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        CameraWidgets.debug("job: start")
        val context = applicationContext
        work = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { coroutineScope { CameraWidgets.ids(context).map { async { CameraWidgets.refresh(context, it) } }.awaitAll() } }
            if (isActive) jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        CameraWidgets.debug("job: stopped by the system")
        work?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 3401

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, CameraWidgetRefreshJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build()
            scheduler.schedule(job)
        }
    }
}
