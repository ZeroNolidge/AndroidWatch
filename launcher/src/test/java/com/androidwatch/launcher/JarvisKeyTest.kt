package com.androidwatch.launcher

import com.androidwatch.launcher.jarvis.JarvisKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JarvisKeyTest {
    private val key = "sk-ant-api03-" + "x".repeat(40)

    @Test fun readsPhoneQr() = assertEquals(key, JarvisKey.parse("""{"jarvis_key":"$key"}"""))
    @Test fun readsBareKey() = assertEquals(key, JarvisKey.parse("  $key \n"))
    @Test fun rejectsOtherCodes() = assertNull(JarvisKey.parse("""{"routine":"trig_1","token":"t"}"""))
    @Test fun rejectsShortJunk() = assertNull(JarvisKey.parse("sk-ant-123"))
}
