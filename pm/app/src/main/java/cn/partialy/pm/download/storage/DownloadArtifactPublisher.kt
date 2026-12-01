package cn.partialy.pm.download.storage

import cn.partialy.pm.download.downloadTargetBasename
import java.io.File
import java.util.UUID

data class PublishedDownloadArtifacts(val audio: DownloadArtifactRef, val sidecars: List<DownloadArtifactRef>)

/**
 * Publishes verified app-owned staging files, without a network dependency.
 * Caller must hold the destination mutex and the task/generation lease.
 * COMPLETED commit and staging cleanup belong to the task repository.
 */
class DownloadArtifactPublisher(private val journal: DownloadSaveJournal) {
    fun publish(
        taskId: String,
        generation: Long,
        directory: File,
        manifest: DownloadStagingManifest,
        backend: DownloadStorageBackend,
        requestedName: String,
        checkActive: () -> Unit,
    ): PublishedDownloadArtifacts {
        checkActive()
        backend.checkDirectory()
        val artifacts = manifest.sidecars + manifest.audio
        val existing = journal.entries(taskId, generation)
        val basename = if (existing.isEmpty()) {
            allocateBasename(requestedName, backend.listNames())
        } else {
            require(existing.all { it.destination == backend.destination })
            require(existing.map { it.artifactId }.all { id -> artifacts.any { it.id == id } })
            val bases = existing.map { File(it.expectedName).nameWithoutExtension }.distinct()
            check(bases.size == 1) { "保存事务文件名不一致" }
            bases.single()
        }
        val refs = linkedMapOf<String, DownloadArtifactRef>()
        for (artifact in artifacts) {
            checkActive()
            val finalName = DownloadStorageNames.requireSafe("$basename.${File(artifact.fileName).extension}")
            val old = existing.firstOrNull { it.artifactId == artifact.id }
            val initial = if (old != null) {
                require(old.expectedName == finalName && old.expectedSize == artifact.size && old.sha256 == artifact.sha256)
                old
            } else {
                val nonce = UUID.randomUUID().toString()
                DownloadPublishEntry(taskId, generation, artifact.id, backend.destination,
                    DownloadPublishState.INTENT, "pm-stage-$nonce.${File(artifact.fileName).extension}",
                    finalName, artifact.size, artifact.sha256).also { journal.insertIntent(it) }
            }
            refs[artifact.id] = publishOne(initial, old != null, artifact, directory, backend, checkActive)
        }
        // Verify the actual complete audio/lyric group before returning the references.
        artifacts.forEach {
            checkActive()
            val ref = requireNotNull(refs[it.id])
            val stat = backend.stat(ref)
            check(stat.availability == DownloadArtifactAvailability.AVAILABLE &&
                stat.displayName == "$basename.${File(it.fileName).extension}") { "保存文件不可访问或名称不一致" }
            verify(backend, ref, it)
        }
        return PublishedDownloadArtifacts(requireNotNull(refs["audio"]), manifest.sidecars.map { requireNotNull(refs[it.id]) })
    }

    private fun publishOne(
        initial: DownloadPublishEntry,
        resumed: Boolean,
        artifact: StagedDownloadArtifact,
        directory: File,
        backend: DownloadStorageBackend,
        checkActive: () -> Unit,
    ): DownloadArtifactRef {
        var entry = initial
        fun transition(state: DownloadPublishState, ref: DownloadArtifactRef? = entry.ref) {
            val next = entry.copy(state = state, ref = ref)
            journal.transition(entry, next)
            entry = next
        }
        // A provider operation might have succeeded without returning a URI. Never guess ownership.
        if (resumed && entry.state == DownloadPublishState.INTENT) {
            transition(DownloadPublishState.UNKNOWN)
            error("保存事务创建结果不确定，需检查目标目录")
        }
        if (entry.state == DownloadPublishState.PUBLISHING) {
            val recorded = requireNotNull(entry.ref)
            val recovered = backend.recoverPublished(recorded, entry.expectedName)
            if (recovered != null) {
                verify(backend, recovered, artifact)
                transition(DownloadPublishState.PUBLISHED, recovered)
            } else if (backend.stat(recorded).let { it.availability == DownloadArtifactAvailability.AVAILABLE && it.displayName == entry.temporaryName }) {
                verify(backend, recorded, artifact)
                check(backend.listNames().none { it.equals(entry.expectedName, ignoreCase = true) }) { "目标文件已存在" }
                checkActive()
                transition(DownloadPublishState.PUBLISHED, backend.publish(recorded, entry.expectedName))
            } else {
                transition(DownloadPublishState.UNKNOWN)
                error("保存事务发布结果不确定，需检查目标目录")
            }
        }
        check(entry.state !in setOf(DownloadPublishState.UNKNOWN, DownloadPublishState.CLEANED, DownloadPublishState.COMMITTED, DownloadPublishState.DISCARDED, DownloadPublishState.DELETING, DownloadPublishState.DELETED)) {
            "保存事务状态不可重试"
        }
        if (entry.state == DownloadPublishState.INTENT) {
            checkActive()
            val ref = backend.create(entry.temporaryName, artifact.mimeType)
            transition(DownloadPublishState.CREATED, ref)
        }
        val ref = requireNotNull(entry.ref)
        if (entry.state == DownloadPublishState.CREATED) {
            checkActive()
            val source = artifact.verifiedFile(directory)
            source.inputStream().use { input ->
                backend.openOutput(ref).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count > 0) output.write(buffer, 0, count)
                    }
                    output.flush()
                }
            }
            transition(DownloadPublishState.WRITTEN)
        }
        if (entry.state == DownloadPublishState.WRITTEN) {
            checkActive()
            verify(backend, ref, artifact)
            transition(DownloadPublishState.VERIFIED)
        }
        if (entry.state == DownloadPublishState.VERIFIED) {
            checkActive()
            check(backend.listNames().none { it.equals(entry.expectedName, ignoreCase = true) }) { "目标文件已存在" }
            transition(DownloadPublishState.PUBLISHING)
            val published = backend.publish(ref, entry.expectedName)
            // Persist the returned URI before querying or verifying it.
            transition(DownloadPublishState.PUBLISHED, published)
        }
        checkActive()
        val result = requireNotNull(entry.ref)
        check(entry.state == DownloadPublishState.PUBLISHED)
        return result
    }

    private fun verify(backend: DownloadStorageBackend, ref: DownloadArtifactRef, artifact: StagedDownloadArtifact) {
        val value = DownloadArtifactDigest.read(backend.openInput(ref))
        check(value == DownloadArtifactDigest.Value(artifact.size, artifact.sha256)) { "保存文件完整性校验失败" }
    }

    private fun allocateBasename(requestedName: String, names: Set<String>): String {
        val name = DownloadStorageNames.requireSafe(requestedName)
        val base = File(name).nameWithoutExtension
        require(base.isNotBlank())
        val occupied = names.map(::downloadTargetBasename).toHashSet()
        if (base.lowercase() !in occupied) return base
        for (index in 2..10_000) {
            val candidate = "$base ($index)"
            if (candidate.lowercase() !in occupied) return candidate
        }
        error("无法分配下载文件名")
    }
}
