/** Az Android-app JUnit-tesztjei változtatás nélkül futnak az iPhone-szimulátorban is. */
package org.junit

typealias Test = kotlin.test.Test
typealias Before = kotlin.test.BeforeTest

object Assert {
    fun assertEquals(expected: Any?, actual: Any?) = kotlin.test.assertEquals(expected, actual)
    fun assertEquals(message: String, expected: Any?, actual: Any?) = kotlin.test.assertEquals(expected, actual, message)
    fun assertEquals(expected: Double, actual: Double, delta: Double) = kotlin.test.assertEquals(expected, actual, delta)
    fun assertEquals(message: String, expected: Double, actual: Double, delta: Double) = kotlin.test.assertEquals(expected, actual, delta, message)
    fun assertEquals(expected: Float, actual: Float, delta: Float) = kotlin.test.assertEquals(expected, actual, delta)
    fun assertTrue(value: Boolean) = kotlin.test.assertTrue(value)
    fun assertTrue(message: String, value: Boolean) = kotlin.test.assertTrue(value, message)
    fun assertFalse(value: Boolean) = kotlin.test.assertFalse(value)
    fun assertFalse(message: String, value: Boolean) = kotlin.test.assertFalse(value, message)
    fun assertNull(value: Any?) = kotlin.test.assertNull(value)
    fun assertNotNull(value: Any?) { kotlin.test.assertNotNull(value) }
    fun assertNotEquals(unexpected: Any?, actual: Any?) = kotlin.test.assertNotEquals(unexpected, actual)
    fun assertSame(expected: Any?, actual: Any?) = kotlin.test.assertSame(expected, actual)
    fun assertArrayEquals(expected: IntArray, actual: IntArray) = kotlin.test.assertContentEquals(expected, actual)
    fun assertArrayEquals(expected: FloatArray, actual: FloatArray, delta: Float) {
        kotlin.test.assertEquals(expected.size, actual.size)
        for (i in expected.indices) kotlin.test.assertEquals(expected[i], actual[i], delta)
    }
    fun fail(message: String): Nothing = kotlin.test.fail(message)
}
