package com.liskovsoft.youtubeapi.websignin

import com.google.gson.JsonParser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebRequestsTest {
    @Test
    fun guestAnswerIsLoggedOut() {
        assertTrue(isLoggedOut("""{"responseContext": {"mainAppWebResponseContext": {"loggedOut": true}}}"""))
        assertTrue(isLoggedOut("""{"responseContext": {"serviceTrackingParams": [
            {"service": "CSI", "params": [{"key": "c", "value": "MWEB"}]},
            {"service": "GFEEDBACK", "params": [{"key": "logged_in", "value": "0"}]}]}}"""))
    }

    @Test
    fun accountsAnswerIsNot() {
        assertFalse(isLoggedOut("""{"responseContext": {"mainAppWebResponseContext": {"loggedOut": false},
            "serviceTrackingParams": [{"service": "GFEEDBACK", "params": [{"key": "logged_in", "value": "1"}]}]}}"""))
        assertFalse(isLoggedOut("{}"))
    }

    private fun isLoggedOut(answer: String) = WebRequests.isLoggedOut(JsonParser.parseString(answer).asJsonObject)
}
