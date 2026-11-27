package com.tvlive.tv

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class RemotePlaylistWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        RemotePlaylistStore.due(applicationContext).forEach { playlist ->
            runCatching { PlaylistStore.refreshRemotePlaylist(applicationContext, playlist) }
        }
        return Result.success()
    }
}

object RemotePlaylistScheduler {
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<RemotePlaylistWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            "remote_playlists",
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}
