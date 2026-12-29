package com.capsopasme.scanner.core.vision

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BasinsTest {
    private fun fill(vararg rows: String): List<String> {
        val levels = rows.joinToString("").map { (it - '0').toByte() }.toByteArray()
        return fillBasins(levels, rows[0].length, rows.size).map { '0' + it.toInt() }.joinToString("").chunked(rows[0].length)
    }

    @Test
    fun `an enclosed area is filled to the lowest point of its rim`() {
        assertThat(
            fill(
                "9999999",
                "9111599",
                "9101599",
                "9111599",
                "9999799",
                "9999999",
            ),
        ).containsExactly(
            "9999999",
            "9999999",
            "9999999",
            "9999999",
            "9999999",
            "9999999",
        ).inOrder()
        assertThat(fill("99699", "91119", "91119", "99999")).containsExactly("99699", "96669", "96669", "99999").inOrder()
    }

    @Test
    fun `an area that reaches the border stays, with what is enclosed in it filled`() {
        assertThat(fill("99999", "33339", "31339", "33339", "99999"))
            .containsExactly("99999", "33339", "33339", "33339", "99999").inOrder()
    }

    @Test
    fun `values above 127 are not taken for negative ones`() {
        val levels = ByteArray(25) { 200.toByte() }
        levels[12] = 150.toByte()
        assertThat(fillBasins(levels, 5, 5).toSet()).containsExactly(200.toByte())
    }
}
