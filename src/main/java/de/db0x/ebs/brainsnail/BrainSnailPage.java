package de.db0x.ebs.brainsnail;

import de.db0x.ebs.config.EbsProperties;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The single live view onto the enpal monitoring page. Values are pushed via
 * a SignalR websocket after the circuit connects, so a plain HTTP GET only
 * returns an empty shell. One headless Chrome tab is kept open instead, with
 * the "unsupported"/"internal" filters unlocked once, so every call just
 * reads the live-updating DOM.
 *
 * <p>This is shared infrastructure, not a domain: the same table carries both
 * the sensor rows and the wallbox connector status, so each domain parses the
 * snapshot it needs out of {@link #snapshot()} instead of opening a browser
 * session of its own.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class BrainSnailPage {

    private static final String DEVICE_MESSAGES_PATH = "/deviceMessages";

    private static final List<String> DEVICES_TO_UNLOCK = List.of("Inverter", "Battery");

    /**
     * Always present in the live table (even as 0W at night), so it doubles
     * as the marker for "this circuit is still pushing data" - see
     * {@link #isStale(Document)}.
     */
    private static final String LIVE_MARKER_KEY = "Power.DC.Total";

    /**
     * A single client request is served by several domains (sensors and
     * wallbox status both come off this one page), and reading plus parsing
     * the whole DOM is by far the most expensive thing we do. Handing out the
     * same snapshot for a moment lets every domain read independently without
     * paying for the DOM twice - far below the polling interval of any client.
     */
    private static final long SNAPSHOT_TTL_MILLIS = 1000;

    private final EbsProperties properties;

    private WebDriver driver;
    private Document snapshot;
    private long snapshotTakenAt;

    /**
     * The current page as parsed HTML, empty if the page is unreachable.
     */
    public synchronized Document snapshot() {
        long now = System.currentTimeMillis();
        if (snapshot != null && now - snapshotTakenAt < SNAPSHOT_TTL_MILLIS) {
            return snapshot;
        }
        Document document = read();
        if (isStale(document)) {
            log.warn("🔌 stale browser session detected (no {} in page, likely a dropped SignalR circuit) - restarting Chrome session", LIVE_MARKER_KEY);
            resetDriver();
            document = read();
        }
        snapshot = document;
        snapshotTakenAt = now;
        return document;
    }

    private Document read() {
        try {
            return Jsoup.parse(ensureDriver().getPageSource());
        } catch (Exception e) {
            log.warn(String.format("🚧 no data from enpal.one at %s: %s", deviceMessagesUrl(), e.getMessage()), e);
            resetDriver();
            return Jsoup.parse("");
        }
    }

    /**
     * The monitoring page's SignalR circuit can be dropped server-side after
     * a while (e.g. overnight); the headless tab stays "alive" and
     * getPageSource() keeps succeeding, it just renders an empty/frozen page
     * with no data rows. No exception is thrown in that case, so the absence
     * of the marker row is the only signal that the session needs to be
     * thrown away and rebuilt.
     */
    private boolean isStale(Document document) {
        return document.select("td").stream().noneMatch(cell -> LIVE_MARKER_KEY.equals(cell.text()));
    }

    private WebDriver ensureDriver() {
        if (driver == null) {
            driver = startDriver();
        }
        return driver;
    }

    private String deviceMessagesUrl() {
        return properties.url(DEVICE_MESSAGES_PATH);
    }

    private WebDriver startDriver() {
        WebDriver newDriver = HeadlessChrome.start();
        try {
            newDriver.get(deviceMessagesUrl());
            for (String device : DEVICES_TO_UNLOCK) {
                unlock(newDriver, "showUnsupported_" + device);
                unlock(newDriver, "showInternal_" + device);
            }
            new WebDriverWait(newDriver, HeadlessChrome.DEFAULT_TIMEOUT)
                    .until(ExpectedConditions.presenceOfElementLocated(By.xpath("//td[text()='" + LIVE_MARKER_KEY + "']")));
            HeadlessChrome.disableAnimations(newDriver);
        } catch (Exception e) {
            newDriver.quit();
            throw e;
        }
        return newDriver;
    }

    /**
     * Best effort: every value we read is also shown without the extra
     * filters, so a filter that cannot be toggled (renamed, moved, covered
     * after a firmware update) must not throw the whole session away - the
     * wait for {@link #LIVE_MARKER_KEY} decides whether the page is usable.
     */
    private void unlock(WebDriver driver, String checkboxId) {
        try {
            HeadlessChrome.clickWithRetry(driver, By.id(checkboxId));
        } catch (Exception e) {
            log.warn("🔒 could not toggle filter {}: {}", checkboxId, e.getMessage());
        }
    }

    @PreDestroy
    public synchronized void shutdown() {
        resetDriver();
    }

    private void resetDriver() {
        HeadlessChrome.quitQuietly(driver);
        driver = null;
        snapshot = null;
    }
}
