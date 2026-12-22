package de.gnos.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {

    @Test
    fun findetHttpsUndHttp() {
        val text = "Mehr unter https://example.org/pfad?x=1 und http://test.example.de"
        val links = findLinks(text)
        assertEquals(2, links.size)
        assertEquals("https://example.org/pfad?x=1", links[0].url)
        assertEquals("http://test.example.de", links[1].url)
        assertEquals("https://example.org/pfad?x=1", text.substring(links[0].start, links[0].end))
    }

    @Test
    fun ergaenztSchemaBeiWww() {
        val links = findLinks("Besuche www.example.org heute")
        assertEquals(1, links.size)
        assertEquals("https://www.example.org", links[0].url)
        assertEquals("www.example.org", "Besuche www.example.org heute".substring(links[0].start, links[0].end))
    }

    @Test
    fun schneidetSatzzeichenAb() {
        val text = "Link: https://example.org/a, danach (https://example.org/b)."
        val links = findLinks(text)
        assertEquals(2, links.size)
        assertEquals("https://example.org/a", links[0].url)
        assertEquals("https://example.org/b", links[1].url)
    }

    @Test
    fun behaeltKlammernInDerAdresse() {
        val text = "Siehe https://de.wikipedia.org/wiki/Foo_(Bar) danach"
        val links = findLinks(text)
        assertEquals(1, links.size)
        assertEquals("https://de.wikipedia.org/wiki/Foo_(Bar)", links[0].url)
    }

    @Test
    fun ignoriertRufzeichenUndIpAdressen() {
        assertTrue(findLinks("Von DL4QB-2 an DF4QB-5 um 192.168.8.129").isEmpty())
        assertTrue(findLinks("").isEmpty())
        assertTrue(findLinks("http://").isEmpty())
    }

    @Test
    fun mehrereLinksMehrzeilig() {
        val text = "Zeile 1: https://a.example\nZeile 2: www.b.example/x\nEnde"
        val links = findLinks(text)
        assertEquals(2, links.size)
        assertEquals("https://a.example", links[0].url)
        assertEquals("https://www.b.example/x", links[1].url)
    }
}
