package earth.plugin.android

import org.junit.Assert.*
import org.junit.Test

class EnrollmentStepTest {
    @Test fun permissionResultsAdvanceOnlyAfterAuthorityChanges() {
        var enabled = false
        var attempts = 0
        var voice = false
        var typing = false
        val settings = EnrollmentStep(1, 2, { enabled }, { attempts++ })
        val runtime = EnrollmentStep(3, 4, { voice }, { attempts++ }, 5, { typing }, { typing = true })
        val steps = listOf(settings, runtime)
        assertSame(settings, steps.nextOutstanding(false))
        settings.request()
        assertSame(settings, steps.nextOutstanding(false))
        assertEquals(1, attempts)
        settings.request()
        enabled = true
        assertSame(runtime, steps.nextOutstanding(false))
        runtime.defer()
        assertNull(steps.nextOutstanding(false))
        assertSame(runtime, steps.nextOutstanding(true))
        voice = true
        assertNull(steps.nextOutstanding(true))
        enabled = false
        assertSame(settings, steps.nextOutstanding(false))
        assertEquals(2, attempts)
        assertNull(emptyList<EnrollmentStep>().nextOutstanding(false))
    }
}
