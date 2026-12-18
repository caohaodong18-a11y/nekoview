package io.nekoview.player

import io.nekoview.player.core.scraper.BangumiCandidate
import io.nekoview.player.core.scraper.DualSourceScraper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BangumiMatcherTest {

    // Real response entries captured from api.bgm.tv/v0/search/subjects for "暗杀教室".
    private val assassinationClassroomCandidates = listOf(
        BangumiCandidate("91868", 2, "暗杀教室 修学旅行篇", "暗殺教室 修学旅行編", "", null, 6.6, 2013),
        BangumiCandidate("108494", 2, "暗杀教室 Episode:0 相遇的时间", "暗殺教室 Episode:0 出会いの時間", "", null, 6.6, 2015),
        BangumiCandidate("131891", 2, "暗杀教室 第二季", "暗殺教室 第2期", "", null, 7.7, 2016),
        BangumiCandidate("186099", 2, "剧场版 暗杀教室 365天的时间", "劇場版 暗殺教室 365日の時間", "", null, 6.7, 2016),
        BangumiCandidate("328313", 2, "世界顶尖的暗杀者转生为异世界贵族", "世界最高の暗殺者、異世界貴族に転生する", "", null, 6.1, 2021),
        BangumiCandidate("106818", 2, "暗杀教室", "暗殺教室", "", null, 7.4, 2015),
    )

    @Test
    fun selectsExactMainTvEntryEvenWhenOutOfOrder() {
        val picked = DualSourceScraper.pickBestBangumiCandidate(
            query = "暗杀教室",
            expectedYear = null,
            candidates = assassinationClassroomCandidates,
        )
        assertEquals("106818", picked?.id)
    }

    @Test
    fun selectsSeasonTwoWhenQuerySpecifiesSecondSeason() {
        val picked = DualSourceScraper.pickBestBangumiCandidate(
            query = "暗杀教室 第二季",
            expectedYear = 2016,
            candidates = assassinationClassroomCandidates,
        )
        assertEquals("131891", picked?.id)
    }

    @Test
    fun fallsBackToParentFolderNameForEpisodeOnlyFilenames() {
        assertEquals(
            "暗杀教室",
            DualSourceScraper.chooseBestQueryTitle(
                parsedTitle = "01",
                parentFolderName = "《暗杀教室》1080p",
                isLikelyAnime = true,
            ),
        )
        assertEquals(
            "葬送的芙莉莲",
            DualSourceScraper.chooseBestQueryTitle(
                parsedTitle = "葬送的芙莉莲",
                parentFolderName = "全部文件",
                isLikelyAnime = true,
            ),
        )
    }

    @Test
    fun splitsBilingualTitlesAndPrefersCjkFolderOverRomajiFilename() {
        val bilingual = DualSourceScraper.buildQueryCandidates(
            parsedTitle = "葬送的芙莉莲 / Sousou no Frieren",
            parentFolderName = null,
            isLikelyAnime = true,
        )
        assertEquals("葬送的芙莉莲", bilingual.first())

        val romajiWithCjkFolder = DualSourceScraper.buildQueryCandidates(
            parsedTitle = "Ansatsu Kyoushitsu",
            parentFolderName = "暗杀教室",
            isLikelyAnime = true,
        )
        assertEquals("暗杀教室", romajiWithCjkFolder.first())
    }

    @Test
    fun rejectsUnrelatedBangumiCandidatesBelowThreshold() {
        val unrelated = listOf(
            BangumiCandidate("999", 2, "完全不相关的冷门番", "Totally Unrelated", "", null, 6.0, 2020),
        )
        assertNull(DualSourceScraper.pickBestBangumiCandidate("进击的巨人", null, unrelated))
    }
}
