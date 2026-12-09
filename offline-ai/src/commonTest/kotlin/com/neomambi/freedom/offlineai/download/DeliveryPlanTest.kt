// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class DeliveryPlanTest {

    private val hub = CavsSource("https://models.example.org", "iachat", "models/m.litertlm", 3)

    private fun request(cavs: CavsSource? = hub, mirrors: List<String> = listOf("https://hf.example/m.litertlm")) =
        ModelDownloadRequest(
            id = "m",
            name = "M",
            fileName = "m.litertlm",
            url = "https://r2.example/m.litertlm",
            cavs = cavs,
            mirrors = mirrors,
        )

    @Test
    fun cavsComesFirstThenTheUrlThenTheMirrors() {
        assertEquals(
            listOf(
                DeliveryRoute.Cavs(hub),
                DeliveryRoute.Https("https://r2.example/m.litertlm"),
                DeliveryRoute.Https("https://hf.example/m.litertlm"),
            ),
            DeliveryPlan.routes(request(), cavsAvailable = true),
        )
    }

    @Test
    fun withoutACavsImplementationOnlyHttpsIsUsed() {
        val routes = DeliveryPlan.routes(request(), cavsAvailable = false)
        assertTrue(routes.all { it is DeliveryRoute.Https })
        assertEquals(2, routes.size)
    }

    @Test
    fun anOldCatalogueWithoutHubOrMirrorsKeepsTheSingleUrl() {
        assertEquals(
            listOf(DeliveryRoute.Https("https://r2.example/m.litertlm")),
            DeliveryPlan.routes(request(cavs = null, mirrors = emptyList()), cavsAvailable = true),
        )
    }

    @Test
    fun duplicateAndBlankUrlsAreDropped() {
        val routes = DeliveryPlan.routes(
            request(cavs = null, mirrors = listOf("", "https://r2.example/m.litertlm", " https://hf.example/m ")),
            cavsAvailable = true,
        )
        assertEquals(
            listOf(DeliveryRoute.Https("https://r2.example/m.litertlm"), DeliveryRoute.Https("https://hf.example/m")),
            routes,
        )
    }

    @Test
    fun aHubThatIsNotHttpIsIgnored() {
        val routes = DeliveryPlan.routes(request(cavs = hub.copy(hub = "ftp://x")), cavsAvailable = true)
        assertTrue(routes.none { it is DeliveryRoute.Cavs })
    }

    @Test
    fun onlyNetworkFailuresRetryTheHubAndOnlyTwice() {
        assertTrue(DeliveryPlan.retryCavs(CavsFailure.NETWORK, 1))
        assertFalse(DeliveryPlan.retryCavs(CavsFailure.NETWORK, DeliveryPlan.MAX_CAVS_NETWORK_ATTEMPTS))
        CavsFailure.entries.filter { it != CavsFailure.NETWORK }.forEach {
            assertFalse(DeliveryPlan.retryCavs(it, 0), "$it must fall back to HTTPS")
        }
    }

    @Test
    fun theWorkRepositoryLivesInsideTheModelDirectory() {
        assertEquals("/data/models/m/.cavs", DeliveryPlan.cavsWorkDir("/data/models/m/"))
    }

    @Test
    fun requestsSavedByVersion010StillDecode() {
        // WorkManager inputs and iOS background-session metadata outlive an app update.
        val old = """{"id":"m","name":"M","fileName":"m.litertlm","url":"https://x/m"}"""
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString(ModelDownloadRequest.serializer(), old)
        assertEquals(null, decoded.cavs)
        assertEquals(emptyList(), decoded.mirrors)
    }
}
