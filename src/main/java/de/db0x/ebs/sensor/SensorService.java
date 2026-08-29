package de.db0x.ebs.sensor;

import de.db0x.ebs.brainsnail.BrainSnailPage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reads the sensor rows off the monitoring page and turns them into typed
 * {@link SensorValue}s. Rows that belong to another domain (e.g. the wallbox
 * connector status) or that we have no {@link Sensor} for are skipped.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SensorService {

    private final BrainSnailPage page;

    /**
     * The current readings plus the derived battery state, empty if the page
     * currently yields no values at all.
     */
    public StatusRecord readStatus() {
        StatusRecord result = new StatusRecord();
        Map<String, SensorValue> values = read();
        if (values.isEmpty()) {
            return result;
        }
        result.getSensorValues().putAll(values);
        SensorValue chargeDischarge = result.bySensor(Sensor.BATTERY_CHARGE_DISCHARGE);
        if (chargeDischarge != null) {
            result.setBatteryStatus(switch (Float.compare(chargeDischarge.getValue(), 0f)) {
                case 1 -> "charge";
                case -1 -> "discharge";
                default -> "static";
            });
        }
        return result;
    }

    /**
     * The current readings, keyed by {@link Sensor#name()}.
     */
    public Map<String, SensorValue> read() {
        Map<String, SensorValue> result = new LinkedHashMap<>();
        for (Element row : page.snapshot().select("tr")) {
            Elements cells = row.select("td");
            if (cells.size() < 2) {
                continue;
            }
            Sensor sensor = Sensor.byKey(cells.get(0).text());
            if (sensor == Sensor.INVALID) {
                continue;
            }
            try {
                result.put(sensor.name(), new SensorValue(sensor, cells.get(1).text()));
            } catch (NumberFormatException e) {
                log.warn(String.format("🧪 unparsable value for %s: '%s'", sensor.name(), cells.get(1).text()));
            }
        }
        return result;
    }
}
