// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.document

import com.neomambi.freedom.offlineai.platform.IosFiles
import kotlin.test.Test
import kotlin.test.assertTrue
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.UIKit.UIGraphicsPDFRenderer
import platform.UIKit.drawAtPoint

class PdfTextExtractorTest {

    @Test
    fun extractsTextFromPdf() {
        val path = "${IosFiles.tmpDir}/pdf_extractor_test.pdf"
        val renderer = UIGraphicsPDFRenderer(bounds = CGRectMake(0.0, 0.0, 612.0, 792.0))
        renderer.writePDFToURL(NSURL.fileURLWithPath(path), withActions = { ctx ->
            ctx?.beginPage()
            @Suppress("CAST_NEVER_SUCCEEDS")
            ("El presupuesto anual es de 4500 pesos." as NSString).drawAtPoint(CGPointMake(72.0, 72.0), withAttributes = null)
        }, error = null)

        assertTrue(PdfTextExtractor.isPdf(path))
        val text = PdfTextExtractor.extract(path, maxChars = 10_000)
        assertTrue(text.contains("presupuesto anual es de 4500"), text)
        IosFiles.delete(path)
    }
}
