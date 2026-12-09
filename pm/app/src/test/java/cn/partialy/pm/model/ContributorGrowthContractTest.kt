package cn.partialy.pm.model

import cn.partialy.pm.network.api.MusicContributionLeaderboard
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class ContributorGrowthContractTest {
    private val gson = Gson()

    @Test fun oldAccountPayloadRemainsCompatible() {
        val user = gson.fromJson("""{"id":"u","username":"test","email":"","isContributor":true}""", AccountUser::class.java)
        assertTrue(user.isContributor)
        assertNull(user.contributorGrowth)
    }

    @Test fun maxLevelAndFractionalGrowthRoundTrip() {
        val growth = gson.fromJson("""{"level":10,"levelName":"萤火","growthValue":200000.125,"totalRequestCount":200000,"totalDownloadsEarned":99,"progress":1,"maxLevel":10,"isMaxLevel":true}""", ContributorGrowth::class.java)
        assertEquals(200000.125, growth.growthValue, 0.0)
        assertNull(growth.nextLevel)
        assertNull(growth.nextLevelGrowth)
        assertTrue(growth.isMaxLevel)
        assertEquals(growth, gson.fromJson(gson.toJson(growth), ContributorGrowth::class.java))
    }

    @Test fun inactiveSelfRankKeepsRankButHasNoLevel() {
        val result = gson.fromJson("""{"list":[{"rank":1,"displayName":"忆***","avatarUrl":null,"isContributor":false,"level":null,"levelName":null,"totalDownloadsEarned":100,"isSelf":true}],"limit":10}""", MusicContributionLeaderboard::class.java)
        val rank = result.list.single()
        assertTrue(rank.isSelf)
        assertFalse(rank.isContributor)
        assertNull(rank.level)
        assertNull(rank.avatarUrl)
        assertEquals(100L, rank.totalDownloadsEarned)
    }
}
