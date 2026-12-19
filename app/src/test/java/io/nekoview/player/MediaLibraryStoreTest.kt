package io.nekoview.player

import io.nekoview.player.core.scraper.LibraryEpisode
import io.nekoview.player.core.scraper.MediaCategory
import io.nekoview.player.core.scraper.MediaLibraryStore
import io.nekoview.player.core.scraper.ScrapedMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class MediaLibraryStoreTest {

    @Test
    fun groupsEpisodesAndPersistsAcrossReload() {
        val tempFile = Files.createTempFile("nekoview-lib-", ".json").toFile()
        try {
            val store = MediaLibraryStore(tempFile)
            val meta = ScrapedMetadata(
                source = "bangumi",
                externalId = "400602",
                title = "葬送的芙莉莲",
                originalTitle = "葬送のフリーレン",
                rating = 8.9,
                year = 2023,
                category = MediaCategory.ANIME,
            )

            store.upsertEpisode(
                meta,
                LibraryEpisode(
                    id = "quark:f2",
                    fileName = "Frieren - 02.mkv",
                    sourceType = "quark",
                    fileRef = "f2",
                    episode = 2,
                ),
            )
            store.upsertEpisode(
                meta,
                LibraryEpisode(
                    id = "quark:f1",
                    fileName = "Frieren - 01.mkv",
                    sourceType = "quark",
                    fileRef = "f1",
                    episode = 1,
                ),
            )

            val reloaded = MediaLibraryStore(tempFile)
            val all = reloaded.getAll()
            assertEquals(1, all.size)
            assertEquals(2, all[0].episodes.size)
            assertEquals(1, all[0].episodes[0].episode)
            assertEquals(2, all[0].episodes[1].episode)
            assertTrue(all[0].isSeries)

            val found = reloaded.searchAndFilter("フリーレン", MediaCategory.ANIME)
            assertEquals(1, found.size)
            val empty = reloaded.searchAndFilter("フリーレン", MediaCategory.MOVIE)
            assertTrue(empty.isEmpty())
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun replaceMetadataMergesEpisodesIntoExistingTargetGroup() {
        val tempFile = Files.createTempFile("nekoview-merge-", ".json").toFile()
        try {
            val store = MediaLibraryStore(tempFile)
            val correctMeta = ScrapedMetadata(
                source = "bangumi",
                externalId = "400602",
                title = "葬送的芙莉莲",
                category = MediaCategory.ANIME,
            )
            val wrongMeta = ScrapedMetadata(
                source = "local",
                externalId = "wrong-key",
                title = "误识别番剧",
                category = MediaCategory.ANIME,
            )
            store.upsertEpisode(
                correctMeta,
                LibraryEpisode(id = "quark:e1", fileName = "EP01.mkv", sourceType = "quark", fileRef = "e1", episode = 1),
            )
            store.upsertEpisode(
                wrongMeta,
                LibraryEpisode(id = "quark:e2", fileName = "EP02.mkv", sourceType = "quark", fileRef = "e2", episode = 2),
            )

            val wrongKey = store.getAll().first { it.title == "误识别番剧" }.groupKey
            store.replaceMetadata(wrongKey, correctMeta)

            val all = store.getAll()
            assertEquals(1, all.size)
            assertEquals(2, all[0].episodes.size)
            assertEquals(listOf(1, 2), all[0].episodes.map { it.episode })
        } finally {
            tempFile.delete()
        }
    }
}
