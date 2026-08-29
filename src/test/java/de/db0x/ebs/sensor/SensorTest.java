package de.db0x.ebs.sensor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SensorTest {

    @Test
    void byKey() {
        assertEquals(Sensor.BATTERY_CHARGE_LEVEL, Sensor.byKey("Energy.Battery.Charge.Level"));
        assertEquals(Sensor.BATTERY_CHARGE_DISCHARGE, Sensor.byKey("Power.Battery.Charge.Discharge"));
        assertEquals(Sensor.SOLAR_A, Sensor.byKey("Power.DC.String.1"));
        assertEquals(Sensor.SOLAR_B, Sensor.byKey("Power.DC.String.2"));
        assertEquals(Sensor.SOLAR_TOTAL, Sensor.byKey("Power.DC.Total"));
        assertEquals(Sensor.POWER_EXPORT, Sensor.byKey("Power.Grid.Export"));
        assertEquals(Sensor.POWER_CONSUMPTION, Sensor.byKey("Power.Consumption.Total"));
        assertEquals(Sensor.INVALID, Sensor.byKey("Mümpelbrümpf"));
    }

    @Test
    void getUnit() {
        assertEquals("", Sensor.INVALID.getUnit());
        assertEquals("W", Sensor.SOLAR_A.getUnit());
        assertEquals("W", Sensor.SOLAR_B.getUnit());
        assertEquals("W", Sensor.SOLAR_TOTAL.getUnit());
        assertEquals("%", Sensor.BATTERY_CHARGE_LEVEL.getUnit());
        assertEquals("W", Sensor.BATTERY_CHARGE_DISCHARGE.getUnit());
        assertEquals("W", Sensor.POWER_CONSUMPTION.getUnit());
        assertEquals("W", Sensor.POWER_EXPORT.getUnit());
    }
}