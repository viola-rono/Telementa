package telefam.company.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import telefam.company.app.TelefamApplication
import telefam.company.data.local.TelefamDatabase
import java.util.concurrent.TimeUnit

/**
 * WorkManager worker that flushes pending offline logouts, settings/privacy ops,
 * chat messages/edits/unsends/deletes/receipts/batch actions, and security flags
 * whenever network connectivity returns — even while the app is closed.
 */
class TelefamBackgroundSyncWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val app = applicationContext as? TelefamApplication ?: return Result.failure()
    val repo = app.repository
    val chatRepo = repo.chatRepository
    val dao = TelefamDatabase.getInstance(app).telefamDao()

    return runCatching {
      repo.flushPendingOfflineLogouts()
      repo.flushPendingSettingsOps()
      chatRepo.flushPendingChatOps()

      val hasPendingChat = dao.getAllPendingChatOps().isNotEmpty()
      val hasPendingSettings = dao.countAllPendingSettingsOps() > 0
      val hasUnsyncedFlags = dao.getAllSecurityFlags().any { !it.isSynced }

      if (hasPendingChat || hasPendingSettings || hasUnsyncedFlags) {
        Result.retry()
      } else {
        Result.success()
      }
    }.getOrElse {
      if (runAttemptCount < 5) Result.retry() else Result.failure()
    }
  }
}

object TelefamBackgroundSyncScheduler {
  private const val UNIQUE_PERIODIC_NAME = "telefam_bg_sync_periodic"
  private const val UNIQUE_IMMEDIATE_NAME = "telefam_bg_sync_immediate"

  private fun connectedConstraints(): Constraints =
    Constraints.Builder()
      .setRequiredNetworkType(NetworkType.CONNECTED)
      .build()

  fun schedulePeriodic(context: Context) {
    runCatching {
      val req = PeriodicWorkRequestBuilder<TelefamBackgroundSyncWorker>(15, TimeUnit.MINUTES)
        .setConstraints(connectedConstraints())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        .build()
      WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        UNIQUE_PERIODIC_NAME,
        ExistingPeriodicWorkPolicy.KEEP,
        req,
      )
    }
  }

  fun enqueueImmediate(context: Context) {
    runCatching {
      val req = OneTimeWorkRequestBuilder<TelefamBackgroundSyncWorker>()
        .setConstraints(connectedConstraints())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
        .build()
      WorkManager.getInstance(context).enqueueUniqueWork(
        UNIQUE_IMMEDIATE_NAME,
        ExistingWorkPolicy.REPLACE,
        req,
      )
    }
  }

  fun cancelAll(context: Context) {
    runCatching {
      val wm = WorkManager.getInstance(context)
      wm.cancelUniqueWork(UNIQUE_PERIODIC_NAME)
      wm.cancelUniqueWork(UNIQUE_IMMEDIATE_NAME)
    }
  }
}
