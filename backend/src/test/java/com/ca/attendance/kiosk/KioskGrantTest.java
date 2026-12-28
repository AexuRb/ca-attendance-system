package com.ca.attendance.kiosk;

import com.ca.attendance.common.ApiException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class KioskGrantTest {
    private final DeviceRegistry registry = mock(DeviceRegistry.class);
    private final DeviceProofs proofs = mock(DeviceProofs.class);
    private final KioskService service = new KioskService(registry, proofs, null, new ObjectMapper(),
            null, null, Clock.systemUTC());
    private final DeviceProofs.Signed request = new DeviceProofs.Signed("device", "nonce",
            "{\"op\":\"VERIFY\",\"revision\":2}", "signature");

    @Test
    void verificationDoesNotAcquireLeaseOrWriteHeartbeatEvenWhenNoTaskIsAssigned() {
        var active = new DeviceRegistry.Device("device", "name", "ACTIVE", null, 1, null,
                "UNASSIGNED", null, null, null, false, 2);
        when(registry.verify(request)).thenReturn(active);
        assertThat(service.execute(request)).isEqualTo(new KioskService.Grant("device", null));
        verify(registry).verify(request);
        verifyNoMoreInteractions(registry);
        verifyNoInteractions(proofs);
    }

    @Test
    void failedDeviceProofCannotRevealGrant() {
        when(registry.verify(request)).thenThrow(ApiException.forbidden("设备授权暂停或已失效"));
        assertThatThrownBy(() -> service.execute(request)).isInstanceOf(ApiException.class);
        verifyNoInteractions(proofs);
    }
}
