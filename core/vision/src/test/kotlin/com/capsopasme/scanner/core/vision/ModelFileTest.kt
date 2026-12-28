package com.capsopasme.scanner.core.vision

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.security.MessageDigest
import org.junit.Test

class ModelFileTest {
    @Test
    fun `the corner network is the file recorded in THIRD_PARTY`() {
        val bytes = File("src/main/assets/${CornerModel.ASSET}").readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertThat(hash).isEqualTo("f4117b786e3a18470f3865c93f3c2bd69d9b998edd60f385574a5c665e79594e")
    }
}
