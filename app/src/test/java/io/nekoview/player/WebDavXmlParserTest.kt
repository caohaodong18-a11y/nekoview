package io.nekoview.player

import io.nekoview.player.core.cloud.WebDavProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavXmlParserTest {

    @Test
    fun parsesMultiStatusDirectoriesAndVideoFilesAndSkipsSelf() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/dav/Movies/</D:href>
                <D:propstat><D:prop>
                  <D:displayname>Movies</D:displayname>
                  <D:resourcetype><D:collection/></D:resourcetype>
                </D:prop></D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Movies/Sci-Fi/</D:href>
                <D:propstat><D:prop>
                  <D:displayname>Sci-Fi &amp; Space</D:displayname>
                  <D:resourcetype><D:collection/></D:resourcetype>
                </D:prop></D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Movies/Dune%202.mkv</D:href>
                <D:propstat><D:prop>
                  <D:getcontentlength>4294967296</D:getcontentlength>
                  <D:resourcetype/>
                </D:prop></D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()

        val entries = WebDavProvider.parseMultiStatusXml(
            xml = xml,
            baseUrl = "http://192.168.1.5:5244/dav",
            currentFolderUrl = "http://192.168.1.5:5244/dav/Movies/",
        )
        assertEquals(2, entries.size)
        // Directories sorted before files
        assertTrue(entries[0].isDirectory)
        assertEquals("Sci-Fi & Space", entries[0].name)
        assertEquals("http://192.168.1.5:5244/dav/Movies/Sci-Fi/", entries[0].id)

        assertFalse(entries[1].isDirectory)
        assertEquals("Dune 2.mkv", entries[1].name)
        assertEquals(4294967296L, entries[1].sizeBytes)
        assertEquals("http://192.168.1.5:5244/dav/Movies/Dune%202.mkv", entries[1].id)
    }

    @Test
    fun preservesPlusSignsUnescapesAmpersandsAndSkipsUnencodedSelf() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/dav/Anime + Specials/</D:href>
                <D:propstat><D:prop>
                  <D:resourcetype><D:collection/></D:resourcetype>
                </D:prop></D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/Anime%20+%20Specials/Fate+Stay%20&amp;%20Night.mkv</D:href>
                <D:propstat><D:prop>
                  <D:getcontentlength>1024</D:getcontentlength>
                  <D:resourcetype/>
                </D:prop></D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()

        val entries = WebDavProvider.parseMultiStatusXml(
            xml = xml,
            baseUrl = "http://192.168.1.5:5244/dav",
            currentFolderUrl = "http://192.168.1.5:5244/dav/Anime + Specials/",
        )
        assertEquals(1, entries.size)
        assertEquals("Fate+Stay & Night.mkv", entries[0].name)
        assertEquals("http://192.168.1.5:5244/dav/Anime%20+%20Specials/Fate+Stay%20&%20Night.mkv", entries[0].id)
    }
}
