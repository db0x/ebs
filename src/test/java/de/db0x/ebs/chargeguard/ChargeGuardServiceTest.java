package de.db0x.ebs.chargeguard;

import de.db0x.ebs.sensor.Sensor;
import de.db0x.ebs.sensor.SensorService;
import de.db0x.ebs.sensor.SensorValue;
import de.db0x.ebs.sensor.StatusRecord;
import de.db0x.ebs.wallbox.WallboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChargeGuardServiceTest {

    private SensorService sensorService;
    private WallboxService wallboxService;
    private ChargeGuardService service;

    @BeforeEach
    void setUp() {
        sensorService = mock(SensorService.class);
        wallboxService = mock(WallboxService.class);
        service = new ChargeGuardService(sensorService, wallboxService);
    }

    @Test
    void defaultsToOffAtForty() {
        assertFalse(service.settings().enabled());
        assertEquals(40, service.settings().thresholdPercent());
    }

    @Test
    void rejectsThresholdOutsideRange() {
        assertThrows(IllegalArgumentException.class, () -> service.update(new ChargeGuardSettings(true, 9)));
        assertThrows(IllegalArgumentException.class, () -> service.update(new ChargeGuardSettings(true, 91)));
        assertFalse(service.settings().enabled());

        assertTrue(service.update(new ChargeGuardSettings(true, 10)).enabled());
        assertEquals(90, service.update(new ChargeGuardSettings(true, 90)).thresholdPercent());
    }

    @Test
    void doesNothingWhileDisabled() {
        page("Charging", 5f);

        service.check();

        verify(wallboxService, never()).stopCharging();
    }

    @Test
    void stopsChargingBelowThreshold() {
        service.update(new ChargeGuardSettings(true, 40));
        page("Charging", 39f);

        service.check();

        verify(wallboxService).stopCharging();
    }

    @Test
    void keepsChargingAtOrAboveThreshold() {
        service.update(new ChargeGuardSettings(true, 40));
        page("Charging", 40f);

        service.check();

        verify(wallboxService, never()).stopCharging();
    }

    @Test
    void ignoresBatteryLevelWhileNotCharging() {
        service.update(new ChargeGuardSettings(true, 40));
        page("SuspendedEV", 5f);

        service.check();

        verify(wallboxService, never()).stopCharging();
    }

    @Test
    void stopsOnlyOnceWhileTheWallboxWindsDown() {
        service.update(new ChargeGuardSettings(true, 40));
        page("Charging", 20f);

        service.check();
        service.check();

        verify(wallboxService, times(1)).stopCharging();
    }

    @Test
    void guardsAgainAfterTheNextCharge() {
        service.update(new ChargeGuardSettings(true, 40));
        page("Charging", 20f);
        service.check();

        page("Available", 20f);
        service.check();

        page("Charging", 20f);
        service.check();

        verify(wallboxService, times(2)).stopCharging();
    }

    @Test
    void leavesChargeRunningWithoutABatteryReading() {
        service.update(new ChargeGuardSettings(true, 40));
        when(wallboxService.status()).thenReturn("Charging");
        when(sensorService.readStatus()).thenReturn(new StatusRecord());

        service.check();

        verify(wallboxService, never()).stopCharging();
    }

    @Test
    void survivesAFailingPage() {
        service.update(new ChargeGuardSettings(true, 40));
        when(wallboxService.status()).thenThrow(new IllegalStateException("no browser"));

        service.check();

        verify(wallboxService, never()).stopCharging();
    }

    private void page(String wallboxStatus, float batteryLevel) {
        when(wallboxService.status()).thenReturn(wallboxStatus);
        StatusRecord record = new StatusRecord();
        record.getSensorValues().put(Sensor.BATTERY_CHARGE_LEVEL.name(),
                new SensorValue(Sensor.BATTERY_CHARGE_LEVEL, String.valueOf(batteryLevel)));
        when(sensorService.readStatus()).thenReturn(record);
    }
}
