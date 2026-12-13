package com.nurseflow.app.feature.roster

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nurseflow.app.core.network.*
import com.nurseflow.app.core.session.MemoryTokenStore
import com.nurseflow.app.core.session.SessionManager
import com.nurseflow.app.core.session.SessionState
import com.nurseflow.app.ui.theme.NurseFlowTheme
import java.io.ByteArrayOutputStream
import java.time.YearMonth
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Same live Spring publications the web client has just read. Only external OIDC is fictional. */
@RunWith(AndroidJUnit4::class)
class B12CrossClientDeviceTest {
    @get:Rule val rule = createComposeRule()

    @Test fun completePublicationMatchesWeb() = verify("complete")
    @Test fun shortagePublicationMatchesWeb() = verify("shortage")

    private fun verify(name: String) = runBlocking {
        assumeTrue("Run scripts/e2e/b12-cross-client.mjs", InstrumentationRegistry.getArguments().getString("b12E2e") == "true")
        val fixture = withContext(Dispatchers.IO) {
            OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build()
                .newCall(Request.Builder().url("http://127.0.0.1:18121/fixture").build()).execute().use {
                    check(it.isSuccessful)
                    JSONObject(requireNotNull(it.body).string())
                }
        }
        val cases = fixture.getJSONArray("cases")
        val expected = (0 until cases.length()).map { cases.getJSONObject(it) }.single { it.getString("name") == name }
        val base = fixture.getString("baseUrl") + "/"
        val ward = fixture.getString("wardId")
        val month = expected.getString("month")
        val store = MemoryTokenStore()
        store.write(fixture.getJSONObject("androidSession").getString("refreshToken"))
        // The existing runtime session is restored through the real refresh endpoint, without SDK login or disk tokens.
        val direct = okhttp3.Interceptor { chain -> chain.proceed(chain.request()) }
        val oldProxy = java.net.ProxySelector.getDefault()
        java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
            override fun select(uri: java.net.URI) = if (uri.host == "127.0.0.1") listOf(java.net.Proxy.NO_PROXY) else oldProxy?.select(uri) ?: listOf(java.net.Proxy.NO_PROXY)
            override fun connectFailed(uri: java.net.URI, address: java.net.SocketAddress, error: java.io.IOException) = Unit
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val session = SessionManager(ApiFactory.authApi(base, direct), store)
            session.restore()
            assertTrue(session.state.value is SessionState.SignedIn)
            val api = ApiFactory.nurseFlowApi(base, session)
            val personal = api.publishedMine(ward, month)
            val calendar = api.publishedWard(ward, month)
            assertEquals(expected.getInt("revision"), personal.revision)
            assertEquals(personal.revision, calendar.revision)
            assertEquals(month, personal.month)
            assertEquals(ward, personal.wardId)
            assertEquals(expected.getInt("required"), calendar.slots.size)
            assertEquals(expected.getInt("unfilled"), calendar.slots.count { it.assignment == null })
            val assignments = expected.getJSONObject("personal").getJSONArray("assignments")
            assertEquals(assignments.length(), personal.assignments.size)
            personal.assignments.forEachIndexed { i, actual ->
                val wanted = assignments.getJSONObject(i)
                assertEquals(wanted.getString("date"), actual.date)
                assertEquals(wanted.getString("shiftType"), actual.shiftType)
                assertEquals(wanted.getString("startsAt"), actual.startsAt)
                assertEquals(wanted.getString("endsAt"), actual.endsAt)
            }
            val model = PublishedRosterViewModel(api, ward, true, scope, YearMonth.parse(month))
            withTimeout(15_000) { model.state.first { it.content !is RosterContent.Loading } }
            assertTrue(model.state.value.content is RosterContent.Mine)
            rule.setContent { NurseFlowTheme { PublishedRosterScreen(fixture.getString("wardName"), 0, model, onBack = {}) } }
            rule.waitUntil(15_000) { rule.onAllNodesWithText("내 근무", substring = false).fetchSemanticsNodes().isNotEmpty() }
            rule.waitUntil(15_000) { rule.onAllNodesWithText("D", substring = false).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("병동 전체", substring = false).performClick()
            rule.waitUntil(15_000) { model.state.value.content is RosterContent.Ward }
            assertEquals(expected.getInt("unfilled"), (model.state.value.content as RosterContent.Ward).days.sumOf { day -> day.groups.sumOf { it.unfilled } })
            rule.onNodeWithContentDescription(dateLabel(YearMonth.parse(month).atDay(9)) + " D", substring = true).performScrollTo().performClick()
            if (expected.getInt("unfilled") > 0) rule.onNodeWithText("미충원 1", substring = false).performScrollTo().assertIsDisplayed()
            rule.waitForIdle()
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val screenshot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
            val bytes = ByteArrayOutputStream().use {
                check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
                it.toByteArray()
            }
            screenshot.recycle()
            // Gradle uninstalls the test app after connected tests. Send only the fictional screenshot before that.
            withContext(Dispatchers.IO) {
                OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build().newCall(Request.Builder()
                    .url("http://127.0.0.1:18121/proof/$name")
                    .post(bytes.toRequestBody("image/png".toMediaType())).build()).execute().use { check(it.code == 204) }
            }
            model.leave()
        } finally {
            scope.cancel()
            java.net.ProxySelector.setDefault(oldProxy)
        }
    }
}
