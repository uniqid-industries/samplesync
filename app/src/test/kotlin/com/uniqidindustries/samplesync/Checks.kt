package com.uniqidindustries.samplesync

import java.io.ByteArrayInputStream
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

/** Says what was checked, also when it went well. */
fun check(what: String, ok: Boolean) {
    assertTrue(what, ok)
    println("ok   $what")
}

fun same(what: String, want: String, got: String) {
    assertEquals(what, want, got)
    println("ok   $what")
}

/** Checks that this fails, and how. */
inline fun <reified E : Throwable> fails(what: String, also: (E) -> Boolean = { true }, job: () -> Unit) {
    try {
        job()
    } catch (e: Throwable) {
        if (e !is E) throw AssertionError("$what: other failure", e)
        check(what, also(e))
        return
    }
    fail("$what: no failure")
}

fun bytes(size: Int, seed: Long) = ByteArray(size).also { Random(seed).nextBytes(it) }

fun sha(b: ByteArray): String = Hash.sha256(ByteArrayInputStream(b))
