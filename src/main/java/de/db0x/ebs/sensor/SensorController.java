package de.db0x.ebs.sensor;

import de.db0x.ebs.wallbox.WallboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The combined status document clients poll: sensor readings and battery
 * state from this domain, the wallbox state contributed by the wallbox
 * domain.
 */
@RestController
@RequiredArgsConstructor
public class SensorController {

    private final SensorService sensorService;
    private final WallboxService wallboxService;

    @GetMapping("/")
    public StatusRecord get() {
        StatusRecord result = sensorService.readStatus();
        result.setWallboxStatus(wallboxService.status());
        return result;
    }
}
