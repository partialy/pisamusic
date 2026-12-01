package cn.partialy.pm.download

import cn.partialy.pm.download.storage.DownloadPublishState
import cn.partialy.pm.download.storage.DownloadPublishTransitions
import cn.partialy.pm.download.task.DownloadTaskStatus
import org.junit.Assert.*
import org.junit.Test

class DownloadSaveStateTest {
    @Test fun saveOnlyStatesDoNotJoinNetworkPauseResume() {
        val states = listOf(DownloadTaskStatus.SAVE_QUEUED, DownloadTaskStatus.SAVING, DownloadTaskStatus.SAVE_FAILED)
        states.forEach {
            assertTrue(it.isActive)
            assertTrue(it.hasUnfinishedIntent)
            assertTrue(it.isSavePhase)
            assertFalse(it.isTerminal)
            assertFalse(it.canPause)
            assertFalse(it.canResume)
            assertFalse(DownloadResumePolicy.canRequeue(it.name, false))
        }
        assertFalse(DownloadTaskStatus.SAVE_QUEUED.ownsWorker)
        assertTrue(DownloadTaskStatus.SAVING.ownsWorker)
        assertFalse(DownloadTaskStatus.SAVE_FAILED.ownsWorker)
    }

    @Test fun committedAndUnknownArtifactsCannotBeRolledBack() {
        assertFalse(DownloadPublishTransitions.allows(DownloadPublishState.COMMITTED, DownloadPublishState.DISCARDED))
        assertFalse(DownloadPublishTransitions.allows(DownloadPublishState.UNKNOWN, DownloadPublishState.DISCARDED))
        assertFalse(DownloadPublishTransitions.allows(DownloadPublishState.PUBLISHING, DownloadPublishState.DISCARDED))
        assertTrue(DownloadPublishTransitions.allows(DownloadPublishState.PUBLISHED, DownloadPublishState.COMMITTED))
        assertTrue(DownloadPublishTransitions.allows(DownloadPublishState.PUBLISHED, DownloadPublishState.DISCARDED))
        assertTrue(DownloadPublishTransitions.allows(DownloadPublishState.COMMITTED, DownloadPublishState.CLEANED))
    }
}
