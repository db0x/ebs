package de.db0x.ebs.sensor;

import lombok.Getter;
import lombok.Setter;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;

public class StatusRecord {

    @Getter
    private HashMap<String, SensorValue> sensorValues = new LinkedHashMap<>();

    @Getter @Setter
    private String batteryStatus = "";

    @Getter @Setter
    private String wallboxStatus = "";

    @Getter
    private ZonedDateTime timeOfCreation = ZonedDateTime.now(ZoneId.of("Europe/Berlin"));

    public SensorValue bySensor(Sensor sensor) {
        return sensorValues.get(sensor.name());
    }
    
}
