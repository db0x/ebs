package de.db0x.ebs.chargeguard;

import de.db0x.ebs.sensor.Sensor;
import de.db0x.ebs.sensor.SensorService;
import de.db0x.ebs.sensor.SensorValue;
import de.db0x.ebs.store.SettingsStore;
import de.db0x.ebs.wallbox.WallboxService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Stops a running charge once the house battery has fallen below a chosen
 * level, so the car does not empty the house.
 *
 * <p>Its own package: the check needs the battery reading from the
 * {@code sensor} domain <em>and</em> the stop action from {@code wallbox},
 * and {@code sensor} already depends on {@code wallbox} for the status
 * document - living in either domain would close that circle.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ChargeGuardService {

    public static final int MIN_THRESHOLD_PERCENT = 10;
    public static final int MAX_THRESHOLD_PERCENT = 90;
    static final int DEFAULT_THRESHOLD_PERCENT = 40;

    private static final String STATUS_CHARGING = "Charging";
    private static final long CHECK_INTERVAL_MILLIS = 30_000;

    private static final String KEY_ENABLED = "chargeguard.enabled";
    private static final String KEY_THRESHOLD = "chargeguard.threshold-percent";

    private final SensorService sensorService;
    private final WallboxService wallboxService;
    private final SettingsStore store;

    private ChargeGuardSettings settings = new ChargeGuardSettings(false, DEFAULT_THRESHOLD_PERCENT);

    /**
     * Set once a stop has been sent, cleared as soon as the wallbox no longer
     * reports "Charging". Without it the guard would click stop again on every
     * tick while the wallbox is still winding the charge down.
     */
    private boolean stopIssued;

    /**
     * Brings back whatever was set last. The line is deliberately INFO and
     * written on every start: an armed guard should be visible in the log
     * after a restart, not only in the menu.
     */
    @PostConstruct
    synchronized void restore() {
        settings = new ChargeGuardSettings(
                Boolean.parseBoolean(store.read(KEY_ENABLED).orElse("false")),
                storedThreshold());
        log.info("🪫 charge guard restored: {} (threshold {} %)",
                settings.enabled() ? "armed" : "disarmed", settings.thresholdPercent());
    }

    /**
     * The file can be edited by hand, so it is not trusted: anything
     * unusable falls back to the default instead of preventing the start.
     */
    private int storedThreshold() {
        String stored = store.read(KEY_THRESHOLD).orElse(null);
        if (stored == null) {
            return DEFAULT_THRESHOLD_PERCENT;
        }
        try {
            int threshold = Integer.parseInt(stored.trim());
            if (threshold < MIN_THRESHOLD_PERCENT || threshold > MAX_THRESHOLD_PERCENT) {
                throw new IllegalArgumentException("outside the allowed range");
            }
            return threshold;
        } catch (RuntimeException e) {
            log.warn("🪫 stored threshold '{}' unusable ({}) - falling back to {} %",
                    stored, e.getMessage(), DEFAULT_THRESHOLD_PERCENT);
            return DEFAULT_THRESHOLD_PERCENT;
        }
    }

    public synchronized ChargeGuardSettings settings() {
        return settings;
    }

    /**
     * @throws IllegalArgumentException if the threshold is outside
     *         {@value #MIN_THRESHOLD_PERCENT}-{@value #MAX_THRESHOLD_PERCENT} percent
     */
    public synchronized ChargeGuardSettings update(ChargeGuardSettings requested) {
        int threshold = requested.thresholdPercent();
        if (threshold < MIN_THRESHOLD_PERCENT || threshold > MAX_THRESHOLD_PERCENT) {
            throw new IllegalArgumentException(String.format(
                    "threshold %d %% outside %d-%d %%", threshold, MIN_THRESHOLD_PERCENT, MAX_THRESHOLD_PERCENT));
        }
        settings = requested;
        stopIssued = false;
        // The setting takes effect first, then it is stored: if persisting
        // fails the guard still works - just only until the next restart.
        store.write(Map.of(
                KEY_ENABLED, String.valueOf(requested.enabled()),
                KEY_THRESHOLD, String.valueOf(threshold)));
        log.info("🪫 charge guard {} (threshold {} %)", requested.enabled() ? "armed" : "disarmed", threshold);
        return settings;
    }

    /**
     * Both readings come from the same page snapshot, so status and battery
     * level always describe the same moment.
     */
    @Scheduled(fixedDelay = CHECK_INTERVAL_MILLIS, initialDelay = CHECK_INTERVAL_MILLIS)
    synchronized void check() {
        if (!settings.enabled()) {
            stopIssued = false;
            return;
        }
        try {
            if (!STATUS_CHARGING.equals(wallboxService.status())) {
                stopIssued = false;
                return;
            }
            if (stopIssued) {
                return;
            }
            SensorValue level = sensorService.readStatus().bySensor(Sensor.BATTERY_CHARGE_LEVEL);
            if (level == null) {
                log.warn("🪫 charge guard: no battery level on the page, leaving the charge running");
                return;
            }
            if (level.getValue() >= settings.thresholdPercent()) {
                log.debug("🪫 charge guard: battery at {} %, above the {} % threshold", level.getValue(), settings.thresholdPercent());
                return;
            }
            log.info("🪫 house battery at {} %, below the {} % threshold - stopping the charge",
                    level.getValue(), settings.thresholdPercent());
            wallboxService.stopCharging();
            stopIssued = true;
        } catch (Exception e) {
            log.warn("🪫 charge guard check failed", e);
        }
    }
}
