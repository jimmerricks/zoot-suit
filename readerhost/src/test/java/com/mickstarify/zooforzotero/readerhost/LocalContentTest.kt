package com.mickstarify.zooforzotero.readerhost

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalContentTest {
    @Test
    fun modulesAreJavaScript() {
        // Chrome refuses ES modules (pdf.js) served with any other type
        assertEquals("text/javascript", LocalContent.mimeType("reader/pdf/build/pdf.worker.mjs"))
        assertEquals("text/javascript", LocalContent.mimeType("reader/view.js"))
    }

    @Test
    fun wasmAndFonts() {
        assertEquals("application/wasm", LocalContent.mimeType("reader/pdf/web/wasm/openjpeg.wasm"))
        assertEquals("application/x-font-type1", LocalContent.mimeType("reader/pdf/web/standard_fonts/FoxitSans.pfb"))
        assertEquals("application/octet-stream", LocalContent.mimeType("reader/pdf/web/cmaps/Adobe-GB1-UCS2.bcmap"))
    }
}
