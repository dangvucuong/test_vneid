package com.rs.ca2.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Ca2ConfigTest {
    @Test
    fun rejectsBlankCredentials() {
        assertIllegal { Ca2Config(spId = " ", spPassword = "pin") }
        assertIllegal { Ca2Config(spId = "sp", spPassword = "") }
    }

    @Test
    fun rejectsBadBaseUrl() {
        assertIllegal {
            Ca2Config(spId = "sp", spPassword = "secret", rmsBaseUrl = "khong-phai-url")
        }
    }

    @Test
    fun buildsServiceUrls() {
        val config = Ca2Config(spId = "sp", spPassword = "secret")

        assertEquals(
            "https://apidkmobilesign.nacencomm.vn/api/data/upload?mst=010&idcts=99&filename=a%20b.jpg",
            config.registrationUrl(
                "upload",
                mapOf("mst" to "010", "idcts" to "99", "filename" to "a b.jpg"),
            ),
        )
        assertEquals(
            "https://apisign.nacencomm.vn/api/APISigncore/Ky_Mobilesign?Code=1&device_id=may-1",
            config.signCoreUrl("Ky_Mobilesign", mapOf("Code" to "1", "device_id" to "may-1")),
        )
        assertEquals(
            "https://rmsca2.nacencomm.vn/rssp/v2/neac/get_certificate",
            config.rmsUrl("/rssp/v2/neac/get_certificate"),
        )
        assertEquals("http://tsa.cavn.vn/get.aspx", config.tsaUrl)
    }

    @Test
    fun toStringHidesPassword() {
        val config = Ca2Config(spId = "sp-cong-khai", spPassword = "mat-khau-bi-mat")
        val text = config.toString()
        assertTrue(text.contains("sp-cong-khai"))
        assertFalse(text.contains("mat-khau-bi-mat"))
    }

    private fun assertIllegal(block: () -> Unit) {
        try {
            block()
        } catch (error: IllegalArgumentException) {
            return
        }
        throw AssertionError("Cần từ chối tham số không hợp lệ")
    }
}
