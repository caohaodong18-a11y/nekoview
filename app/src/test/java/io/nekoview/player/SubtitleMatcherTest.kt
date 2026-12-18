package io.nekoview.player

import io.nekoview.player.core.cloud.CloudFileEntry
import io.nekoview.player.core.media.SubtitleMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleMatcherTest {

    @Test
    fun prefersBilingualAndAssOverPlainSrt() {
        val video = "[Lilith-Raws] Frieren - 01 [1080p].mkv"
        val entries = listOf(
            CloudFileEntry(id = "1", name = "[Lilith-Raws] Frieren - 01 [1080p].eng.srt", isDirectory = false),
            CloudFileEntry(id = "2", name = "[Lilith-Raws] Frieren - 01 [1080p].chs.ass", isDirectory = false),
            CloudFileEntry(id = "3", name = "[Lilith-Raws] Frieren - 01 [1080p].jpsc.ass", isDirectory = false),
            CloudFileEntry(id = "4", name = "OtherAnime - 02.chs.ass", isDirectory = false),
            CloudFileEntry(id = "5", name = "Subfolder", isDirectory = true),
        )
        val matches = SubtitleMatcher.findMatches(video, entries)
        assertEquals(3, matches.size)
        assertEquals("3", matches[0].entry.id)
        assertEquals("简日双语", matches[0].languageHint)
        assertEquals("2", matches[1].entry.id)
        assertEquals("1", matches[2].entry.id)
    }

    @Test
    fun matchesDifferentReleaseSubtitleBySameEpisodeAndTitle() {
        val video = "Sousou.no.Frieren.S01E05.2160p.HEVC.mkv"
        val entries = listOf(
            CloudFileEntry(id = "a", name = "Sousou no Frieren S01E05.tc.ass", isDirectory = false),
            CloudFileEntry(id = "b", name = "Sousou no Frieren S01E06.sc.ass", isDirectory = false),
        )
        val matches = SubtitleMatcher.findMatches(video, entries)
        assertEquals(1, matches.size)
        assertEquals("a", matches[0].entry.id)
        assertTrue(matches[0].score > 0)
    }
}
