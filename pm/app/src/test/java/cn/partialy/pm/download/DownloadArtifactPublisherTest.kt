package cn.partialy.pm.download

import cn.partialy.pm.download.storage.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class DownloadArtifactPublisherTest {
    @get:Rule val temporary = TemporaryFolder()

    private class Journal : DownloadSaveJournal {
        val data = linkedMapOf<String, DownloadPublishEntry>()
        override fun entries(taskId: String, generation: Long) = data.values.filter {
            it.taskId == taskId && it.generation == generation
        }
        override fun insertIntent(entry: DownloadPublishEntry) {
            check(data.putIfAbsent(entry.artifactId, entry) == null)
        }
        override fun transition(previous: DownloadPublishEntry, next: DownloadPublishEntry) {
            check(data[previous.artifactId] == previous)
            check(DownloadPublishTransitions.allows(previous.state, next.state))
            data[previous.artifactId] = next
        }
    }

    private class Backend : DownloadStorageBackend {
        override val destination = DownloadDestination.LegacyFile("/test")
        val contents = linkedMapOf<String, ByteArray>()
        val published = mutableListOf<String>()
        var createCount = 0
        var failWrites = false
        override fun checkDirectory() = Unit
        override fun listNames() = contents.keys.toSet()
        override fun create(name: String, mimeType: String): DownloadArtifactRef {
            check(name !in contents)
            createCount++
            contents[name] = byteArrayOf()
            return DownloadArtifactRef(DownloadArtifactKind.LEGACY_FILE, name, name, mimeType)
        }
        override fun openInput(ref: DownloadArtifactRef) = ByteArrayInputStream(contents.getValue(ref.reference))
        override fun openOutput(ref: DownloadArtifactRef) = object : ByteArrayOutputStream() {
            override fun close() {
                if (failWrites) error("storage failure")
                contents[ref.reference] = toByteArray()
                super.close()
            }
        }
        override fun stat(ref: DownloadArtifactRef) = contents[ref.reference]?.let {
            DownloadArtifactStat(DownloadArtifactAvailability.AVAILABLE, it.size.toLong(), ref.displayName)
        } ?: DownloadArtifactStat(DownloadArtifactAvailability.MISSING)
        override fun publish(ref: DownloadArtifactRef, finalName: String): DownloadArtifactRef {
            check(finalName !in contents)
            contents[finalName] = requireNotNull(contents.remove(ref.reference))
            published += finalName
            return ref.copy(reference = finalName, displayName = finalName)
        }
        override fun delete(ref: DownloadArtifactRef) = contents.remove(ref.reference) != null
    }

    private fun artifact(directory: File, name: String, id: String, mime: String): StagedDownloadArtifact {
        val file = File(directory, name).apply { writeText(name) }
        val digest = DownloadArtifactDigest.read(file.inputStream())
        return StagedDownloadArtifact(id, name, mime, digest.size, digest.sha256)
    }

    @Test fun publishesLyricsFirstAndKeepsExistingFile() {
        val dir = temporary.newFolder()
        val audio = artifact(dir, "song.mp3", "audio", "audio/mpeg")
        val lyric = artifact(dir, "song.lrc", "lyric:lrc", "text/plain")
        val manifest = DownloadStagingManifest(audio, listOf(lyric))
        val backend = Backend().apply { contents["song.flac"] = byteArrayOf(9) }
        val journal = Journal()
        val publisher = DownloadArtifactPublisher(journal)
        val result = publisher.publish("task", 0, dir, manifest, backend, "song.mp3") {}
        assertEquals(listOf("song (2).lrc", "song (2).mp3"), backend.published)
        assertEquals("song (2).mp3", result.audio.displayName)
        assertArrayEquals(byteArrayOf(9), backend.contents["song.flac"])
        assertTrue(journal.data.values.all { it.state == DownloadPublishState.PUBLISHED })
        assertEquals(result, publisher.publish("task", 0, dir, manifest, backend, "song.mp3") {})
        assertEquals(2, backend.createCount)
    }

    @Test fun retriesKnownCreatedArtifactWithoutCreatingDuplicate() {
        val dir = temporary.newFolder()
        val audio = artifact(dir, "song.mp3", "audio", "audio/mpeg")
        val manifest = DownloadStagingManifest(audio, emptyList())
        val backend = Backend().apply { failWrites = true }
        val journal = Journal()
        val publisher = DownloadArtifactPublisher(journal)
        assertTrue(runCatching { publisher.publish("task", 0, dir, manifest, backend, "song.mp3") {} }.isFailure)
        assertEquals(DownloadPublishState.CREATED, journal.data["audio"]?.state)
        backend.failWrites = false
        assertEquals("song.mp3", publisher.publish("task", 0, dir, manifest, backend, "song.mp3") {}.audio.displayName)
        assertEquals(1, backend.createCount)
    }

    @Test fun unknownCreateResultNeverCreatesOrDeletesGuessedObject() {
        val dir = temporary.newFolder()
        val audio = artifact(dir, "song.mp3", "audio", "audio/mpeg")
        val backend = Backend()
        val journal = Journal()
        journal.insertIntent(DownloadPublishEntry("task", 0, "audio", backend.destination,
            DownloadPublishState.INTENT, "temporary.mp3", "song.mp3", audio.size, audio.sha256))
        backend.contents["temporary.mp3"] = byteArrayOf(3)
        val publisher = DownloadArtifactPublisher(journal)
        assertTrue(runCatching {
            publisher.publish("task", 0, dir, DownloadStagingManifest(audio, emptyList()), backend, "song.mp3") {}
        }.isFailure)
        assertEquals(DownloadPublishState.UNKNOWN, journal.data["audio"]?.state)
        assertEquals(0, backend.createCount)
        assertArrayEquals(byteArrayOf(3), backend.contents["temporary.mp3"])
    }

    @Test fun probeVerifiesRenameAndRemovesOnlyItsOwnObject() {
        val backend = Backend().apply { contents["manual.txt"] = byteArrayOf(42) }
        val result = DownloadDirectoryProbe.run(backend)
        assertTrue(result.usable)
        assertEquals(true, result.renamed)
        assertEquals(setOf("manual.txt"), backend.contents.keys)
        assertArrayEquals(byteArrayOf(42), backend.contents["manual.txt"])
    }

    @Test fun publishingIntentWithVerifiedOriginalRefCanResume() {
        val dir = temporary.newFolder()
        val audio = artifact(dir, "song.mp3", "audio", "audio/mpeg")
        val backend = Backend()
        val ref = backend.create("temporary.mp3", "audio/mpeg")
        backend.contents[ref.reference] = File(dir, audio.fileName).readBytes()
        val journal = Journal()
        journal.data["audio"] = DownloadPublishEntry("task", 0, "audio", backend.destination,
            DownloadPublishState.PUBLISHING, "temporary.mp3", "song.mp3", audio.size, audio.sha256, ref)
        val output = DownloadArtifactPublisher(journal).publish("task", 0, dir,
            DownloadStagingManifest(audio, emptyList()), backend, "song.mp3") {}
        assertEquals("song.mp3", output.audio.reference)
        assertEquals(1, backend.createCount)
        assertEquals(DownloadPublishState.PUBLISHED, journal.data["audio"]?.state)
    }

    @Test fun basenameRespectsUtf8ByteLimit() {
        val name = DownloadStorageNames.fitBasename("歌曲😀".repeat(100))
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= 180)
        assertFalse(name.last().isHighSurrogate())
    }

    @Test fun rejectsUnsafeNamesAndChecksDigest() {
        assertTrue(runCatching { DownloadStorageNames.requireSafe("../other.mp3") }.isFailure)
        assertTrue(runCatching { DownloadStorageNames.requireSafe("a\\b.mp3") }.isFailure)
        assertEquals("歌名 - 歌手.mp3", DownloadStorageNames.requireSafe("歌名 - 歌手.mp3"))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            DownloadArtifactDigest.read(ByteArrayInputStream("abc".toByteArray())).sha256)
    }
}
