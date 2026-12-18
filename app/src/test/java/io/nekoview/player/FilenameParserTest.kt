package io.nekoview.player

import io.nekoview.player.core.media.FilenameParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilenameParserTest {

    @Test
    fun parsesClassicAnimeReleaseWithSubgroupAndSpecs() {
        val info = FilenameParser.parse(
            "[Lilith-Raws] Sousou no Frieren - 01 [Baha][WEB-DL][1080p][AVC AAC][CHT].mkv",
        )
        assertEquals("Lilith-Raws", info.releaseGroup)
        assertEquals("Sousou no Frieren", info.title)
        assertNull(info.season)
        assertEquals(1, info.episode)
        assertEquals("E01", info.episodeLabel)
        assertEquals("1080p", info.resolution)
        assertEquals("H.264", info.videoCodec)
        assertTrue(info.isLikelyAnime)
    }

    @Test
    fun parses4kDolbyVisionMovie() {
        val info = FilenameParser.parse(
            "Dune.Part.Two.2024.2160p.UHD.BluRay.REMUX.DV.HDR10+.HEVC.TrueHD.7.1.Atmos.mkv",
        )
        assertEquals("Dune Part Two", info.title)
        assertEquals(2024, info.year)
        assertNull(info.episode)
        assertEquals("4K", info.resolution)
        assertEquals("DV", info.dynamicRange)
        assertEquals("HEVC", info.videoCodec)
        assertFalse(info.isLikelyAnime)
    }

    @Test
    fun parsesSeasonAndEpisodeSeries() {
        val info = FilenameParser.parse("Severance.S02E07.2160p.ATVP.WEB-DL.DDP5.1.Atmos.HDR.H.265.mkv")
        assertEquals("Severance", info.title)
        assertEquals(2, info.season)
        assertEquals(7, info.episode)
        assertEquals("S02E07", info.episodeLabel)
        assertEquals("4K", info.resolution)
        assertEquals("HDR", info.dynamicRange)
        assertEquals("HEVC", info.videoCodec)
    }

    @Test
    fun parsesChineseEpisodeNumber() {
        val info = FilenameParser.parse("[喵萌奶茶屋] 葬送的芙莉莲 第12话 1080p BDRip HEVC FLAC.mkv")
        assertEquals("喵萌奶茶屋", info.releaseGroup)
        assertEquals("葬送的芙莉莲", info.title)
        assertEquals(12, info.episode)
        assertTrue(info.isLikelyAnime)
    }

    @Test
    fun parsesMultiBracketSubgroupAnimeRelease() {
        val info = FilenameParser.parse("[Nekomoe kissaten][7月新番][败犬女主太多了！][04][1080p][JPSC].mp4")
        assertEquals("Nekomoe kissaten", info.releaseGroup)
        assertEquals("败犬女主太多了！", info.title)
        assertEquals(4, info.episode)
        assertEquals("1080p", info.resolution)
        assertTrue(info.isLikelyAnime)
    }

    @Test
    fun detectsVideoAndSubtitleExtensions() {
        assertTrue(FilenameParser.isVideoFile("movie.MKV"))
        assertTrue(FilenameParser.isVideoFile("clip.mp4"))
        assertFalse(FilenameParser.isVideoFile("notes.txt"))
        assertTrue(FilenameParser.isSubtitleFile("sub.ass"))
        assertTrue(FilenameParser.isSubtitleFile("sub.srt"))
        assertFalse(FilenameParser.isSubtitleFile("video.mkv"))
    }
}
