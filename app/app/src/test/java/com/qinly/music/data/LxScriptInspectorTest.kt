package com.qinly.music.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LxScriptInspectorTest {
    private val preamble = "const { EVENT_NAMES } = globalThis.lx; "

    @Test fun multipleDeclarationsAndUpdateAreDistinctFromDownload() {
        val text = preamble + """
            const a = { actions: ["musicUrl", /* note */ 'lyric',] }
            const b = { 'actions': ['musicSearch', 'pic'] }
            send(EVENT_NAMES.updateAlert, {})
        """
        assertEquals(
            LxScriptInfo(musicUrl = true, musicSearch = true, lyric = true, pic = true, updateAlert = true),
            LxScriptInspector.inspect(text),
        )
    }

    @Test fun ignoresCommentsStringsAndInternalHelpers() {
        val text = preamble + """
            // actions: ["musicSearch"]
            /* EVENT_NAMES.updateAlert */
            const help = "actions: ['download']"
            const download = () => internalSearch()
            const a = {actions: ["musicUrl"]}
        """
        assertEquals(LxScriptInfo(musicUrl = true), LxScriptInspector.inspect(text))
    }

    @Test fun quoteInRegexDoesNotHideLaterDeclarations() {
        val script = preamble + """
            const clean = /['"]/g
            const pattern = /actions: ['download']/
            const a = {actions: ["musicUrl"]}
        """
        assertEquals(LxScriptInfo(musicUrl = true), LxScriptInspector.inspect(script))
    }

    @Test fun dynamicTruncatedOrObfuscatedScriptsStayUnknown() {
        for (body in listOf("actions: build()", "actions: ['musicUrl' + x]", "actions: ['lyric'", "/*")) {
            assertEquals(LxScriptInfo(), LxScriptInspector.inspect(preamble + body))
        }
        assertEquals(
            LxScriptInfo(),
            LxScriptInspector.inspect("/** @name Demo @version 2 */ const data = ['lx','EVENT_NAMES','actions','pic']"),
        )
    }

    @Test fun unknownFilesAndOversizedInputDoNotYieldACapabilityReport() {
        for (text in listOf(
            """{"actions":["musicUrl"]}""", "/* globalThis.lx EVENT_NAMES */", "window.other.actions = ['pic']",
            preamble + " ".repeat(LxScriptInspector.MAX_BYTES), preamble + '\u0000',
        )) assertNull(LxScriptInspector.inspect(text))
    }

    @Test fun explicitDownloadIsReportedEvenWhenNoPlayUrlIsDeclared() {
        assertEquals(
            LxScriptInfo(download = true),
            LxScriptInspector.inspect("const {EVENT_NAMES} = window.lx; const actions = ['downloadUrl']"),
        )
    }
}
