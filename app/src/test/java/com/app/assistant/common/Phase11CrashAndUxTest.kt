package com.app.assistant.common

import com.app.assistant.db.ConversationSearchMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase11CrashAndUxTest {

    @Test
    fun crashHandler_redactsSecretsEmailsAndPhones_whilePreservingDiagnostics() {
        val boom = IllegalStateException(
            "Failed calling https://api.example.com?key=AIzaSySecretValue123456 " +
                "with Bearer eyJhbGciOiJIUzI1NiJ9.secret and sk-proj-9876543210abcdef " +
                "for owner@example.org (+91 98765 43210)"
        )
        val report = BubblyCrashHandler.formatCrashReport("worker-1", boom)

        assertTrue(report.contains("thread=worker-1"))
        assertTrue(report.contains("type=java.lang.IllegalStateException"))
        assertTrue(report.contains("trace=["))
        assertFalse(report.contains("AIzaSySecretValue123456"))
        assertFalse(report.contains("eyJhbGciOiJIUzI1NiJ9.secret"))
        assertFalse(report.contains("sk-proj-9876543210abcdef"))
        assertFalse(report.contains("owner@example.org"))
        assertFalse(report.contains("98765 43210"))
        assertTrue(report.contains("[REDACTED_KEY]"))
        assertTrue(report.contains("[REDACTED_EMAIL]"))
        assertTrue(report.contains("[REDACTED_PHONE]"))
    }

    @Test
    fun crashHandler_installDelegatesToPreviousHandlerWithoutSwallowing() {
        val original = Thread.getDefaultUncaughtExceptionHandler()
        var delegatedThread: Thread? = null
        var delegatedThrowable: Throwable? = null
        try {
            Thread.setDefaultUncaughtExceptionHandler { t, e ->
                delegatedThread = t
                delegatedThrowable = e
            }
            BubblyCrashHandler.install()
            val handler = Thread.getDefaultUncaughtExceptionHandler()
            val sample = RuntimeException("diagnostic boom")
            handler?.uncaughtException(Thread.currentThread(), sample)
            assertEquals(Thread.currentThread(), delegatedThread)
            assertEquals(sample, delegatedThrowable)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original)
        }
    }

    @Test
    fun conversationSearchMatcher_matchesTitlesAndDecryptedBodiesCaseInsensitively() {
        assertTrue(ConversationSearchMatcher.matches("", "Trip", emptyList()))
        assertTrue(ConversationSearchMatcher.matches("   ", "Trip", emptyList()))
        assertTrue(ConversationSearchMatcher.matches("trip", "Weekend Trip", emptyList()))
        assertTrue(
            ConversationSearchMatcher.matches(
                query = "passport",
                title = "General Chat",
                messageBodies = listOf("Remember to renew your Passport before May.")
            )
        )
        assertFalse(
            ConversationSearchMatcher.matches(
                query = "dentist",
                title = "General Chat",
                messageBodies = listOf("Buy groceries", "Call Leela")
            )
        )
    }
}
