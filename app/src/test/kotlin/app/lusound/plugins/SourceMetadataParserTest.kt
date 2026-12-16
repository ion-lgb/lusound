package app.lusound.plugins

import app.lusound.core.model.PluginKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceMetadataParserTest {
    @Test
    fun parsesHeaderTagsAndStripsColonsAndCommentEnd() {
        val script = """
            /*!
             * @name: LX 测试音源 */
             * @description 一条包含说明的插件脚本
             * @version: 2.3.4
             * @author   Tester
             * @homepage https://example.com/plugin
             * @sourceKey kw
             */
            const { on } = globalThis.lx;
        """.trimIndent()

        val meta = SourceMetadataParser.parseMetadata(script, fallbackName = "fallback")
        assertEquals("LX 测试音源", meta.name)
        assertEquals("一条包含说明的插件脚本", meta.description)
        assertEquals("2.3.4", meta.version)
        assertEquals("Tester", meta.author)
        assertEquals("https://example.com/plugin", meta.homepage)
        assertEquals("kw", meta.sourceKey)
        assertEquals(PluginKind.LX_CUSTOM_SOURCE, SourceMetadataParser.detectKind(script))
    }

    @Test
    fun fallsBackWhenTagsAbsentAndDetectsCatalogKind() {
        val script = """
            globalThis.sonoraPlugin = {
              id: 'cat',
              async search(q) { return { tracks: [], total: 0, hasMore: false }; }
            };
        """.trimIndent()

        val meta = SourceMetadataParser.parseMetadata(script, fallbackName = "fallback.js")
        assertEquals("fallback.js", meta.name)
        assertEquals("1.0.0", meta.version)
        assertNull(meta.sourceKey)
        assertEquals(PluginKind.SONORA_CATALOG, SourceMetadataParser.detectKind(script))
    }
}
