package cn.partialy.pm.download.task

import android.content.Context
import cn.partialy.pm.download.storage.*

/** Use the destination snapshot, not the current settings, for recorded provider objects. */
object DownloadTaskAvailability {
    fun stat(context: Context, task: DownloadTask): DownloadArtifactStat {
        val ref = task.finalReference ?: return DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
        if (!task.usesStaging) return DownloadReadAccess.stat(context, ref)
        return try {
            val artifact = requireNotNull(task.finalArtifact)
            val destination = DownloadDestination.decode(requireNotNull(task.destinationSnapshotJson))
            DownloadStorageRegistry(context).backend(destination).stat(artifact)
        } catch (_: SecurityException) {
            DownloadArtifactStat(DownloadArtifactAvailability.PERMISSION_REQUIRED)
        } catch (_: Exception) {
            DownloadArtifactStat(DownloadArtifactAvailability.UNKNOWN)
        }
    }
}
