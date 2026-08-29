package de.db0x.ebs.sensor;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.EqualsAndHashCode;
import lombok.Getter;

@EqualsAndHashCode(of = {"sensor"})
public class SensorValue {

    @Getter @JsonIgnore
    private final Sensor sensor;

    @Getter
    private Float value;

    @Getter
    private String unit;

    public SensorValue( Sensor sensor, String value) {
        this.sensor = sensor;
        this.unit = sensor.getUnit();
        this.value = Float.valueOf(value
                .replace("W","")
                .replace("%","")
                .replace("k","")
                .replace("h",""));
    }
}
