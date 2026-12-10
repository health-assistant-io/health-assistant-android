package io.healthassistant.shared.source

import org.junit.Assert.assertEquals
import org.junit.Test

class HcAvailabilityTest {
    @Test
    fun `no provider when the SDK status is unavailable`() {
        assertEquals(HcAvailability.NO_PROVIDER, HcAvailabilityProbe.resolve(1, hasReadPermission = true))
        assertEquals(HcAvailability.NO_PROVIDER, HcAvailabilityProbe.fromStatus(-1))
    }

    @Test
    fun `update required when the provider needs an update`() {
        assertEquals(HcAvailability.UPDATE_REQUIRED, HcAvailabilityProbe.resolve(2, hasReadPermission = true))
    }

    @Test
    fun `permission denied when the provider is available without a grant`() {
        assertEquals(HcAvailability.PERMISSION_DENIED, HcAvailabilityProbe.resolve(3, hasReadPermission = false))
    }

    @Test
    fun `available only with a provider and a grant`() {
        assertEquals(HcAvailability.AVAILABLE, HcAvailabilityProbe.resolve(3, hasReadPermission = true))
    }
}
