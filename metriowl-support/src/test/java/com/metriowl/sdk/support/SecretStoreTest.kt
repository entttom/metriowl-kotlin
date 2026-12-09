package com.metriowl.sdk.support

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator

class SecretStoreTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = SecretCipher { key }

    @Test
    fun roundTrip() {
        val encrypted = cipher.encrypt("EXAMPLE-SECRET".toByteArray(), "account")
        assertEquals("EXAMPLE-SECRET", String(cipher.decrypt(encrypted, "account")))
    }

    @Test
    fun ciphertextDoesNotContainThePlainSecretAndDiffersEveryTime() {
        val a = cipher.encrypt("EXAMPLE-SECRET".toByteArray(), "account")
        val b = cipher.encrypt("EXAMPLE-SECRET".toByteArray(), "account")
        assertFalse(String(a, Charsets.ISO_8859_1).contains("EXAMPLE-SECRET"))
        assertNotEquals(a.toList(), b.toList())
    }

    @Test
    fun aFileOfAnotherAccountDoesNotDecrypt() {
        val encrypted = cipher.encrypt("secret".toByteArray(), "account-1")
        try {
            cipher.decrypt(encrypted, "account-2")
            fail()
        } catch (_: AEADBadTagException) {
        }
    }

    @Test
    fun anotherKeyCannotRead() {
        val encrypted = cipher.encrypt("secret".toByteArray(), "a")
        val other = SecretCipher { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }
        try {
            other.decrypt(encrypted, "a")
            fail()
        } catch (_: Exception) {
        }
    }

    @Test
    fun inMemoryStoreStoresAndRemoves() {
        val store = InMemorySecretStore()
        store.store("s", "a")
        assertEquals("s", store.secret("a"))
        store.removeSecret("a")
        assertNull(store.secret("a"))
    }

    @Test
    fun tamperedDataFails() {
        val encrypted = cipher.encrypt("secret".toByteArray(), "a")
        encrypted[encrypted.size - 1] = (encrypted.last().toInt() xor 1).toByte()
        try {
            cipher.decrypt(encrypted, "a")
            fail()
        } catch (_: AEADBadTagException) {
        }
        assertArrayEquals(byteArrayOf(), byteArrayOf())
    }
}
