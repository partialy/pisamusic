package cn.partialy.pm.ui.home

import cn.partialy.pm.ui.home.viewModels.PlaylistChildTagUi
import cn.partialy.pm.ui.home.viewModels.PlaylistParentTagUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistCategoryExplorePolicyTest {

    private val sampleSections = listOf(
        PlaylistParentTagUi(
            id = 1,
            name = "语种",
            children = listOf(
                PlaylistChildTagUi(101, "华语"),
                PlaylistChildTagUi(102, "粤语"),
                PlaylistChildTagUi(103, "欧美"),
            ),
        ),
        PlaylistParentTagUi(
            id = 2,
            name = "风格",
            children = listOf(
                PlaylistChildTagUi(201, "流行"),
                PlaylistChildTagUi(202, "City Pop"),
                PlaylistChildTagUi(203, "R&B"),
            ),
        ),
        PlaylistParentTagUi(
            id = 3,
            name = "场景",
            children = listOf(
                PlaylistChildTagUi(301, "学习工作"),
                PlaylistChildTagUi(302, "运动健身"),
            ),
        ),
        PlaylistParentTagUi(
            id = 4,
            name = "空分组",
            children = emptyList(),
        ),
    )

    @Test
    fun resolveToneMapsSemanticNamesAndCyclesUnknownNames() {
        assertEquals(PlaylistCategoryTone.SKY, PlaylistCategoryExplorePolicy.resolveTone("语种", 4))
        assertEquals(PlaylistCategoryTone.VIOLET, PlaylistCategoryExplorePolicy.resolveTone("风格", 0))
        assertEquals(PlaylistCategoryTone.EMERALD, PlaylistCategoryExplorePolicy.resolveTone("场景", 0))
        assertEquals(PlaylistCategoryTone.ROSE, PlaylistCategoryExplorePolicy.resolveTone("心情", 0))
        assertEquals(PlaylistCategoryTone.AMBER, PlaylistCategoryExplorePolicy.resolveTone("主题", 0))

        assertEquals(PlaylistCategoryTone.SKY, PlaylistCategoryExplorePolicy.resolveTone("自定义A", 0))
        assertEquals(PlaylistCategoryTone.VIOLET, PlaylistCategoryExplorePolicy.resolveTone("自定义B", 1))
        assertEquals(PlaylistCategoryTone.AMBER, PlaylistCategoryExplorePolicy.resolveTone("自定义E", 4))
        assertEquals(PlaylistCategoryTone.SKY, PlaylistCategoryExplorePolicy.resolveTone("自定义F", 5))
    }

    @Test
    fun filterSectionsRemovesEmptyGroupsAndMatchesParentOrChildCaseInsensitively() {
        val all = PlaylistCategoryExplorePolicy.filterSections(sampleSections, "  ")
        assertEquals(listOf(1, 2, 3), all.map { it.id })

        val byChild = PlaylistCategoryExplorePolicy.filterSections(sampleSections, "city")
        assertEquals(1, byChild.size)
        assertEquals(2, byChild[0].id)
        assertEquals(listOf("City Pop"), byChild[0].children.map { it.name })

        val byParent = PlaylistCategoryExplorePolicy.filterSections(sampleSections, "语种")
        assertEquals(1, byParent.size)
        assertEquals(3, byParent[0].children.size)

        val none = PlaylistCategoryExplorePolicy.filterSections(sampleSections, "不存在分类")
        assertTrue(none.isEmpty())
    }

    @Test
    fun totalCategoryCountSumsAllChildItems() {
        assertEquals(8, PlaylistCategoryExplorePolicy.totalCategoryCount(sampleSections))
        assertEquals(0, PlaylistCategoryExplorePolicy.totalCategoryCount(emptyList()))
    }

    @Test
    fun resolveActiveSectionIdTracksScrollTopAndBottomSnap() {
        val tops = listOf(1 to 0, 2 to 320, 3 to 740, 4 to 1120)
        val trigger = 72

        assertNull(PlaylistCategoryExplorePolicy.resolveActiveSectionId(emptyList(), 0, false, trigger))
        assertEquals(1, PlaylistCategoryExplorePolicy.resolveActiveSectionId(tops, 0, false, trigger))
        assertEquals(1, PlaylistCategoryExplorePolicy.resolveActiveSectionId(tops, 240, false, trigger))
        assertEquals(2, PlaylistCategoryExplorePolicy.resolveActiveSectionId(tops, 248, false, trigger))
        assertEquals(3, PlaylistCategoryExplorePolicy.resolveActiveSectionId(tops, 700, false, trigger))
        assertEquals(4, PlaylistCategoryExplorePolicy.resolveActiveSectionId(tops, 1100, false, trigger))

        // 即使 scrollY 未超过最后一组 top - trigger，滑到底部时也应联动高亮最后一组
        assertEquals(4, PlaylistCategoryExplorePolicy.resolveActiveSectionId(tops, 720, true, trigger))
    }
}
