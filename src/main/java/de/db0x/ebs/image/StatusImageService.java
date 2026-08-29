package de.db0x.ebs.image;

import de.db0x.ebs.sensor.Sensor;
import de.db0x.ebs.sensor.SensorService;
import de.db0x.ebs.sensor.SensorValue;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Renders the current readings into the status.svg template - a view onto the
 * sensor domain, e.g. for a dashboard that can only embed an image.
 */
@Service
@RequiredArgsConstructor
public class StatusImageService {

    private static final String TEMPLATE = "status.svg";

    private final SensorService sensorService;

    public String render() throws IOException {
        Map<String, SensorValue> values = sensorService.read();
        String chargeLevel = value(values, Sensor.BATTERY_CHARGE_LEVEL).getValue().toString();
        float solarTotal = value(values, Sensor.SOLAR_TOTAL).getValue();

        Resource resource = new ClassPathResource(TEMPLATE);
        String svg = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return svg
                .replace("${BATTERY_CHARGE_LEVEL}", chargeLevel + " %")
                .replace("${SOLAR_TOTAL}", formatWatts(solarTotal))
                .replace("${CHARGE_STATE}", "visibility:visible");
    }

    private SensorValue value(Map<String, SensorValue> values, Sensor sensor) throws IOException {
        SensorValue value = values.get(sensor.name());
        if (value == null) {
            throw new IOException(String.format("no reading for %s", sensor.name()));
        }
        return value;
    }

    private String formatWatts(float watts) {
        if (watts > 999) {
            return String.format("%.1f kW", watts / 1000);
        }
        return ((int) watts) + " W";
    }
}
