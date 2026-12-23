package com.jarvis.perso

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
class FineEarTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun sum(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    @Test fun `n'extrait que les fichiers prevus et verifie leur empreinte`() {
        // La même archive que dans ArchiveTest : README.md, ../../modele/encoder.onnx et tokens.txt.
        val archive = java.util.Base64.getDecoder().decode(
            "QlpoOTFBWSZTWcmEPFsAAJHfgNqAQAP3ACaCUARuJ55QBAggAJIJUU2iejQAAaRgMglCk8k9RpkwnqeoYQ0Yf/XM2gYvAKSB1FGnoFHAKBOZkxrtZYSe3wXiQRDsoIeb6ALkBBSpyAg8ZozNGTrlU4" +
            "ZECynNuqtU3XyAIIBx334jw3I0uUpoxsq+YfrGDkrcRdPJx5G9AIIrA9F3JFOFCQyYQ8WwQlpoMTFBWSZTWURcZT4ABCb/////////////////////////////////////////////0AR+89WbvHN7" +
            "e72stZTvJNDaajNTyTyg9TTamRpoGm01PKeSM1GnqA9TagaaBo0NimgaBow1M0JmobKD1NpHqYnqHlA0bKHo0j1M1M1PQ1GnqaeU8mpp5IeoPU9R6npPUeo2EmnpNEj09UaNDyTEfqh6IbKafqmjep" +
            "GepNpGhtEHpqNGgfqQNqNPUGnqNA0MaT0jTJtT0nkhhqZPU0Y1HqeKaNPTJ6TU2akeo9TIaPUyMnqaNAeoDTTTQbUHlNCCZkQaemmoyZNPQE09RtTEY0IwABPRpqPUzR6hMQGACZkaE8p6GmQAE2kw" +
            "mjEYmNRhGTExGjBMEDCaYEyZoADQIwyp6TI0yG0n6p6TCGm0nimj01PRoym1Myno9U9I9RtqjRhMIyYT0NJhNDaRtRmiBoeoeoD1GT1HqaGnpNGRk8o0MEGjJk2gg02gmj1PQajEwnlGgyohI0bUNP" +
            "UaNN6oAaAAA/VNHqHomg2oAAADE0aHqH6oaep6jTTQAA0A9I0DygNMmmRvVNBoAyBk9RppoAAAAAA/WSr6NRQhUAQRBuwBAL2/IpvATeaC5dg1bIySAJIhc5HxOPV7tCkq/YiMgggZF+lQQXfGuiNt" +
            "PuXMcmB7vs03M/6cYONYS9A6lr94aMnG2Y+4nwJHlkVawgMF6oFNAg2D7YYTLlzpIxgRxIeRYulM3pN7XIT9PXvy1gnksRhLxwhBLoVNbheYOLizcUc/HD6y54hiPAy1mguZdBtJfsgfGUKZ5xRCng" +
            "EO07YCuzu4KY4FG4cs3mJxvZlpKy70zjMsOKbEzh5sykK312cdS4THFjUHBCVkJQ1MPjWxtBQye9GiqK+3tec4rjXjkwfBjhEj6kXkiWATuGxORNUxODKl5ukKsh8jGOOgd6vgfIR5ConmuFdJWgHl" +
            "FMqopedMwrMX52jrYTbKxQES79SWecso59kNBRvqlmdeImUARZWIDMkAgEISS0kAgEPkzroPnLpOXrD6s/lokJ/AY6nJRjh3b9pxtIbFVN/cJq+cNQ7wkDUwD7ginBsFm87CQA41+bbsWfZTjYjJj/" +
            "5xxQteof1MxBiAKNueCw8LqCYB6zJd106wQ3Yo4E3PBum7d7xF5RjvZt1o5p9HBYVlRdR26/k2wIRU7UodO4ftWKyCXFFYTAha+YqRXua44hR69UkJlZBu0bWlDqPOye2thSQGWQzkACaUxdTHeAGW" +
            "eXB2mBHr5JYJMcqaRVU3LRdu7uiYxP0FFs7tBGgKdHDP3WNCa5VDV24XmO1UQjP8x5ao9Awlk67+vVm6ONRg777PKHVjGXQs1fy+IYh7ToxltMhC1hNID4kqBs7Fx4h/1gIBAIR1dPkaP33vNx4h2z" +
            "OLtX24HY167KEkgAsNylBJaOK4wABAKU8AAQD8l/rjb3NKztgw2CWsNVx5PzOrjyaN4GmneJtNCcc8rYw/38v6M0s3pI4jO5z0cEWxXPp6cumxCgflFGpE18/dBVqp/hNQoGg7egUDz7RGCh6Mn8H/" +
            "8uRlhEZaBCzCHUkDI4UEzg1YB42ceQJMBgfjqT2tP9PMileKjBp/buxEGLnjXtpUUytkrQ5htAp2YqS4A/0IyWTSBapVxj1iQCAR72K4L26IsMDHLKH+iAAX+iVY7yGwgWpDRz3Nz/z7gdFSS0X9DB" +
            "VCJ5K9qd6s4bNw2xGEnxFSdCbLHzNMI50+MxxJG9vLDvJnNUsRl6rzdzYAxT5Cl6KJvX9JBRcZI2jSzaG79x32rUegsl/PeLoODqwnD6PB8NHPMLvDUB8c3+seEQvU6ZI1pPl2ps9OaJ97bLJ0cqdt" +
            "PlJu5o6qipuup6U6nC03EyCkspmrdvIsn3wNSEJAbUw4Iw7cCPDevBnKqzB2pktyEuKcPDSEcSsv5c4svf/ryV4pJYtQN4iRxKfj0Xe3mepVECoPi1kUcTRPwPu3MT4Fw1mp7+wh4PshQFubTRWhK3" +
            "YPW0ypOrPrEzGut6yXE43VQA+UD4BfSG/GNyRNmlu5N1MQ03EGRjD+nuA0Mi5oNtnIKzMmM6ifqStBEeZWmm52qbkNXyubYjsoq606zCXKuSeNpaY4M+8LKfZS9nqmXkeul6soJBJHKHknywp2bFcc" +
            "+etmyykCBLxUz15287gEuhbtmJVFUjg5rBnyZNW1FCLy1++F4U7Qb0C5qFkotnbsbqF04TXbw0eO7lYzFXpHCpC/+VKxs1cw9N9CjDDyd1oDaghkVQt974Vjcdm4RAOWm4ielpFsJebpMHbOKkehAy" +
            "QwdcRjrz8nnk8o9cih3y+whnPIIF4jyB40kUeSjRCiuCrJbw/VMp30BLKTUV7ITDeEsFTRICj+9ClbMo1PIQPLhS8OxmKdf8tPay/GuDFck3VOonEKCQZCIstfibJhi0rGpusyeUmRbd1SyL09tBFr" +
            "Sxq/31aojWsO6zj0rn1L9KpLNGSKFA4kwifH5KePHYzBE5P3Afjlwj1WkDy/UOnFPtamBoWiQ2tt78yCdwTdgzuavFHHwdz6wM2J/gBaLQn8kiaq5lUTn0uCIHGUPXbXv7j1xyKq4OlNaDfqSjskGc" +
            "YSPmpWfQH4OZAWjFYVXdCojGqcg6kXpH3N5S5X2EfF9pnld+jMdWdpM5HNH2hRnBiPJUCCQ/0UrZVV6qvNbZEkELFHk3IDwQ0SGhSw5tC4db7Bm+LuSKcKEgiLjKfA",
        )
        val sums = mapOf("encoder.onnx" to "5e126aa3b8b917ff25eafb8be91c44bb3e9ffd70ea4bb533395fc9ff0fab686d", "tokens.txt" to sum("a b".toByteArray()))
        val dir = Files.createTempDirectory("oreille").toFile()
        FineEarStore.unpack(archive.inputStream(), dir, sums)
        assertEquals(setOf("encoder.onnx", "tokens.txt"), dir.list()!!.toSet())
        assertThrows(IllegalStateException::class.java) { FineEarStore.unpack(archive.inputStream(), dir, sums + ("tokens.txt" to sum("autre".toByteArray()))) }
        assertThrows(IllegalStateException::class.java) { FineEarStore.unpack(archive.inputStream(), dir, sums + ("joiner.onnx" to "x")) }
    }

    @Test fun `le telechargement attend le Wi-Fi et se laisse annuler`() {
        val store = FineEarStore(app)
        store.remove()
        store.refresh(); assertEquals(FineEarStore.Status.Absent, FineEarStore.current.value)
        // L'espace libre simulé peut être nul : on inscrit alors le téléchargement comme le ferait l'application.
        store.download()
        if (FineEarStore.current.value is FineEarStore.Status.Failed) { assertTrue((FineEarStore.current.value as FineEarStore.Status.Failed).message.contains("1,5 Go")); return }
        val downloads = shadowOf(app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager)
        assertEquals(1, downloads.requestCount)
        assertEquals(FineEarStore.URL, shadowOf(downloads.getRequest(downloads.lastId())).uri.toString())
        store.remove()
        assertEquals(FineEarStore.Status.Absent, FineEarStore.current.value)
        assertEquals(0, downloads.requestCount)
    }

    private fun org.robolectric.shadows.ShadowDownloadManager.lastId(): Long = (0L..1_000L).first { getRequest(it) != null }

    @Test fun `l'enregistrement envoye est un vrai WAV`() {
        val data = ByteBuffer.wrap(wav(floatArrayOf(0f, 1f, -1f, 2f))).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44 + 8, data.capacity())
        assertEquals("RIFF", String(data.array(), 0, 4)); assertEquals("WAVEfmt ", String(data.array(), 8, 8))
        assertEquals(16_000, data.getInt(24)); assertEquals(8, data.getInt(40))
        assertEquals(listOf<Short>(0, 32767, -32767, 32767), (0..3).map { data.getShort(44 + 2 * it) })
        assertFalse(data.array().isEmpty())
    }
}
