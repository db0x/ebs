package de.db0x.ebs.sensor;

import lombok.Getter;

public enum Sensor {

    INVALID(""),
    SOLAR_A("W"),
    SOLAR_B("W"),
    SOLAR_TOTAL("W"),

    BATTERY_CHARGE_LEVEL("%"),
    BATTERY_CHARGE_DISCHARGE("W"),

    PRODUCTION_TOTAL_DAY("kWh"),
    POWER_CONSUMPTION_TOTAL_DAY("kWh"),
    POWER_EXPORT_TOTAL_DAY("kWh"),
    POWER_IMPORT_TOTAL_DAY("kWh"),
    POWER_CONSUMPTION("W"),
    POWER_EXPORT("W")
    ;

    @Getter
    private final String unit;

    Sensor(String unit) {
        this.unit = unit;
    }

    static Sensor byKey( String key ) {
        return switch (key) {
            case "Energy.Battery.Charge.Level" ->  BATTERY_CHARGE_LEVEL;
            case "Power.Battery.Charge.Discharge" -> BATTERY_CHARGE_DISCHARGE;
            case "Power.DC.String.1" -> SOLAR_A;
            case "Power.DC.String.2" -> SOLAR_B;
            case "Power.DC.Total" -> SOLAR_TOTAL;
            case "Power.Grid.Export" -> POWER_EXPORT;
            case "Power.Consumption.Total" -> POWER_CONSUMPTION;
            case "Energy.Production.Total.Day" -> PRODUCTION_TOTAL_DAY;
            case "Energy.Consumption.Total.Day" -> POWER_CONSUMPTION_TOTAL_DAY;
            case "Energy.Grid.Export.Day" -> POWER_EXPORT_TOTAL_DAY;
            case "Energy.Grid.Import.Day" -> POWER_IMPORT_TOTAL_DAY;
            default -> INVALID;
        };
    }
}
