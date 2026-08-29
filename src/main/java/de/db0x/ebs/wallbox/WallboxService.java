package de.db0x.ebs.wallbox;

import de.db0x.ebs.brainsnail.BrainSnailPage;
import de.db0x.ebs.brainsnail.HeadlessChrome;
import de.db0x.ebs.config.EbsProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.springframework.stereotype.Service;

/**
 * Everything the wallbox can be asked and told: its connector status (a row
 * on the shared monitoring page) and the two charging actions (buttons on the
 * app's own /wallbox page).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class WallboxService {

    private static final String CONNECTOR_STATUS_KEY = "Status.Wallbox.Connector.1";
    private static final String WALLBOX_PATH = "/wallbox";
    private static final String BUTTON_START_CHARGING_TEXT = "Start Charging";
    private static final String BUTTON_STOP_CHARGING_TEXT = "Stop Charging";

    private final BrainSnailPage page;
    private final EbsProperties properties;

    /**
     * The connector status as reported by the monitoring page (e.g.
     * "Charging"), empty if the page currently doesn't carry the row.
     */
    public String status() {
        for (Element row : page.snapshot().select("tr")) {
            Elements cells = row.select("td");
            if (cells.size() >= 2 && CONNECTOR_STATUS_KEY.equals(cells.get(0).text())) {
                return cells.get(1).text();
            }
        }
        return "";
    }

    public void startCharging() {
        clickWallboxButton(BUTTON_START_CHARGING_TEXT);
    }

    public void stopCharging() {
        clickWallboxButton(BUTTON_STOP_CHARGING_TEXT);
    }

    /**
     * Uses a short-lived, dedicated Chrome session instead of the shared
     * scraping session, so an action click can never disrupt the ongoing
     * table polling (and vice versa) - the two pages are separate Blazor
     * circuits anyway, so sharing a driver would just force a
     * reload/re-unlock of the scraping session.
     */
    private void clickWallboxButton(String buttonText) {
        WebDriver actionDriver = HeadlessChrome.start();
        try {
            actionDriver.get(wallboxUrl());
            HeadlessChrome.disableAnimations(actionDriver);
            By locator = By.xpath(String.format("//button[.//span[text()='%s']]", buttonText));
            new WebDriverWait(actionDriver, HeadlessChrome.DEFAULT_TIMEOUT)
                    .until(ExpectedConditions.elementToBeClickable(locator))
                    .click();
            log.info("🔋 wallbox action '{}' clicked", buttonText);
        } finally {
            actionDriver.quit();
        }
    }

    private String wallboxUrl() {
        return properties.url(WALLBOX_PATH);
    }
}
