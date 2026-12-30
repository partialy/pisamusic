package cn.partialy.pm.download.task

import android.content.Context
import cn.partialy.pm.download.storage.*

/** Use the destination snapshot, not the current settings, for recorded provider objects. */
object DownloadTaskAvailability {
    internal fun findCompleted(context: Context, reference: String, tasks: List<DownloadTask>): DownloadTask? {
        val completed = tasks.filter { it.status == DownloadTaskStatus.COMPLETED && it.finalReference != null }
        if (completed.isEmpty()) return null
        completed.firstOrNull { it.finalReference == reference }?.let { return it }
        val key = DownloadReadAccess.referenceKey(context, reference)
        completed.firstOrNull { DownloadReadAccess.referenceKey(context, requireNotNull(it.finalReference)) == key }
            ?.let { return it }
        val physical = DownloadReadAccess.physicalKey(context, reference) ?: return null
        return completed.firstOrNull { DownloadReadAccess.physicalKey(context, requireNotNull(it.finalReference)) == physical }
    }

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
