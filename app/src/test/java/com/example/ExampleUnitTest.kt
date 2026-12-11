package com.example

import com.example.assistant.friendlyAiErrorMessage
import com.example.assistant.isTransientGeminiFailure
import com.example.data.model.ADMIN_EMAIL_ADDRESS
import com.example.data.model.SubscriptionPlan
import com.example.data.model.THIRTY_DAYS_MILLIS
import com.example.data.model.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ExampleUnitTest {

    @Test
    fun subscriptionPricing_matchesConfiguredAmounts() {
        assertEquals(0L, SubscriptionPlan.FREE.priceNpr)
        assertEquals(199L, SubscriptionPlan.PLUS.priceNpr)
        assertEquals(499L, SubscriptionPlan.PRO.priceNpr)
        assertEquals("sagartmagar05@gmail.com", ADMIN_EMAIL_ADDRESS)
    }

    @Test
    fun userProfile_autoExpiresAfterThirtyDays_andAdminStaysPro() {
        val now = 1_750_000_000_000L
        val activePlus = UserProfile(
            plan = "PLUS",
            planExpiresAtMillis = now + THIRTY_DAYS_MILLIS
        )
        assertFalse(activePlus.isPlanExpired(now))
        assertEquals("PLUS", activePlus.effectivePlan(isAdminUser = false, nowMillis = now))
        assertEquals(30, activePlus.daysRemaining(now))

        val expiredPlus = UserProfile(
            plan = "PLUS",
            planExpiresAtMillis = now - 1_000L
        )
        assertTrue(expiredPlus.isPlanExpired(now))
        assertEquals("FREE", expiredPlus.effectivePlan(isAdminUser = false, nowMillis = now))
        assertEquals("PRO", expiredPlus.effectivePlan(isAdminUser = true, nowMillis = now))
    }

    @Test
    fun geminiFailover_retriesTransientErrors_andBlocksAuthOrAppCheck() {
        assertTrue(isTransientGeminiFailure(SocketTimeoutException("Read timed out")))
        assertTrue(isTransientGeminiFailure(UnknownHostException("Unable to resolve host")))
        assertTrue(isTransientGeminiFailure(IllegalStateException("HTTP 503 service overloaded")))
        assertTrue(isTransientGeminiFailure(IllegalStateException("HTTP 429 quota exceeded")))

        assertFalse(isTransientGeminiFailure(IllegalStateException("HTTP 403 App Check token is invalid")))
        assertFalse(isTransientGeminiFailure(IllegalStateException("HTTP 401 unauthorized API key")))
        assertFalse(isTransientGeminiFailure(IllegalArgumentException("HTTP 400 invalid argument")))
    }

    @Test
    fun friendlyAiError_mapsCommonServerAndNetworkIssuesCleanly() {
        val appCheckMsg = friendlyAiErrorMessage(
            IllegalStateException("HTTP 403 Forbidden: App Check attestation failed"),
            "Fallback"
        )
        assertTrue(appCheckMsg.contains("App Check", ignoreCase = true))

        val timeoutMsg = friendlyAiErrorMessage(
            SocketTimeoutException("timeout"),
            "Fallback"
        )
        assertTrue(timeoutMsg.contains("too long", ignoreCase = true))

        val quotaMsg = friendlyAiErrorMessage(
            IllegalStateException("429 resource exhausted"),
            "Fallback"
        )
        assertTrue(quotaMsg.contains("busy", ignoreCase = true))
    }
}
