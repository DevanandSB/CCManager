package com.devanandsb.ccmanager.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupCryptoTest {
    @Test
    fun `backup seal and open round-trip and reject wrong password or tampered header`() {
        val payload = """{"format":1,"cards":[{"last4":"1234"}]}""".toByteArray()
        val pw = "StrongVaultPass!2026".toCharArray()
        val sealed = Backup.seal(payload, pw.copyOf())

        val opened = Backup.open(sealed, pw.copyOf())
        assertArrayEquals(payload, opened)

        assertThrows(Backup.WrongPassword::class.java) {
            Backup.open(sealed, "WrongPassword!2026".toCharArray())
        }

        // Flip a byte in the authenticated header (salt/iv/iterations) -> GCM AAD rejects.
        val tamperedHeader = sealed.copyOf()
        tamperedHeader[15] = (tamperedHeader[15].toInt() xor 0xFF).toByte()
        assertThrows(Backup.WrongPassword::class.java) {
            Backup.open(tamperedHeader, pw.copyOf())
        }
    }
}
