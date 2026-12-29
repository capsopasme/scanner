package com.capsopasme.scanner.core.vision

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.security.MessageDigest
import org.junit.Test

/** The models are the files recorded in THIRD_PARTY.md. */
class ModelFileTest {
    private fun hash(asset: String): String =
        MessageDigest.getInstance("SHA-256").digest(File("src/main/assets/$asset").readBytes()).joinToString("") { "%02x".format(it) }

    @Test
    fun `the corner network`() {
        assertThat(hash(CornerModel.ASSET)).isEqualTo("f4117b786e3a18470f3865c93f3c2bd69d9b998edd60f385574a5c665e79594e")
    }

    @Test
    fun `the text networks and their alphabet`() {
        assertThat(hash(TextModels.FINDER)).isEqualTo("d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e")
        assertThat(hash(TextModels.READER)).isEqualTo("5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634")
        assertThat(hash(TextModels.ALPHABET)).isEqualTo("42e8a0edc6ce53421aee16ff2c668b42d38a9e32a2b0056ffdcfaaeaf06f1b46")
        val alphabet = TextModels { File("src/main/assets/$it").inputStream() }.alphabet
        // As many as the network has outputs.
        assertThat(alphabet.size).isEqualTo(18_710)
        assertThat(alphabet.toSet()).hasSize(alphabet.size)
    }
}
