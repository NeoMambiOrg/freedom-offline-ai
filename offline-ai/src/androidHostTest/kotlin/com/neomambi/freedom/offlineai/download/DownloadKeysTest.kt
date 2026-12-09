// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

import kotlin.test.Test
import kotlin.test.assertEquals

class DownloadKeysTest {

    @Test
    fun theModelIdTagWinsOverTheWorkerClassName() {
        val tags = linkedSetOf(
            DownloadWorker::class.java.name,
            DownloadKeys.WORK_TAG,
            DownloadKeys.sizeTag(10),
            DownloadKeys.modelIdTag("qwen"),
            "qwen",
        )
        assertEquals("qwen", DownloadKeys.modelIdFromTags(tags))
    }

    @Test
    fun requestsFromOlderVersionsStillMapToTheirModel() {
        val tags = linkedSetOf(DownloadWorker::class.java.name, DownloadKeys.WORK_TAG, DownloadKeys.sizeTag(10), "gemma")
        assertEquals("gemma", DownloadKeys.modelIdFromTags(tags))
    }
}
