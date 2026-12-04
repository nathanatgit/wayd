package com.nathanhanapps.wayd.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityNamesTest {
    @Test fun relativeClassIsPrefixedWithThePackage() {
        assertEquals("com.example.app.AdActivity", ActivityNames.full("com.example.app", ".AdActivity"))
        assertEquals("com.example.app.MainActivity", ActivityNames.full("com.example.app", "com.example.app.MainActivity"))
    }

    @Test fun rejectsNamesThatAreNotAClass() {
        assertNull(ActivityNames.full("com.example.app", "com.example.app.Ad;rm"))
        assertNull(ActivityNames.full("com.example.app", ""))
        assertNull(ActivityNames.full("not a package", ".Ad"))
    }
}
