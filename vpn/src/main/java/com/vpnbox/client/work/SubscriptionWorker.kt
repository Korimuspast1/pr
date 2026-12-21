package com.vpnbox.client.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.vpnbox.client.data.ServerRepository
import java.util.concurrent.TimeUnit

/**
 * Periodic subscription refresh (v2rayNG / Hiddify auto-update). Scheduled
 * by SettingsScreen / SubscriptionsScreen according to per-subscription
 * intervals; this worker updates every subscription that is due.
 */
class SubscriptionWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repo = ServerRepository(applicationContext)
        val list = repo.allSubscriptions()
        var updated = 0
        for (sub in list) {
            if (System.currentTimeMillis() - sub.lastUpdatedAt >= sub.updateIntervalHours * 3600_000L) {
                val res = repo.updateSubscription(sub)
                if (res.isSuccess) updated++
            }
        }
        return if (updated >= 0) Result.success() else Result.retry()
    }

    companion object {
        const val NAME = "vpnbox_subscription_refresh"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<SubscriptionWorker>(6, TimeUnit.HOURS)
                .setInitialDelay(1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME, androidx.work.ExistingPeriodicWorkPolicy.UPDATE, req
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(NAME)
        }
    }
}
