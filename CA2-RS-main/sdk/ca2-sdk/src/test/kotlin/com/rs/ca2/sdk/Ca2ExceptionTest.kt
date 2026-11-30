package com.rs.ca2.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Ca2ExceptionTest {
    @Test
    fun mobilesignSuccessIsNotAnError() {
        assertNull(Ca2Exception.fromMobilesignCode(1))
    }

    @Test
    fun mobilesignKnownFailures() {
        assertEquals("Mã không hợp lệ", Ca2Exception.fromMobilesignCode(-2)?.message)
        assertEquals("Sai PIN", Ca2Exception.fromMobilesignCode(-3)?.message)
        assertEquals("Hủy yêu cầu", Ca2Exception.fromMobilesignCode(-4)?.message)
        assertEquals("-3", Ca2Exception.fromMobilesignCode(-3)?.code)
    }

    @Test
    fun mobilesignOtherCodesKeepTheNumber() {
        val error = Ca2Exception.fromMobilesignCode(0)
        assertEquals("0", error?.code)
        assertEquals("Ky_Mobilesign trả mã 0", error?.message)
    }
}
