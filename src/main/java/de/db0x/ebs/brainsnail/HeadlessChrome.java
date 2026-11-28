package de.db0x.ebs.brainsnail;

import org.openqa.selenium.By;
import org.openqa.selenium.ElementNotInteractableException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.time.Duration;

/**
 * Browser plumbing shared by every domain that has to talk to the enpal
 * monitoring app - it is a Blazor Server app, so a plain HTTP GET only
 * returns an empty shell and values/actions only exist inside a live
 * SignalR circuit.
 */
public final class HeadlessChrome {

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(15);

    /**
     * The page flashes a cell green on every value update via a CSS
     * animation, on every one of potentially hundreds of table rows. Chrome
     * has to keep compositing all of those (even headless, even off-screen),
     * which alone accounts for the large majority of this driver's CPU use.
     * We only ever read getPageSource(), never a rendered pixel, so there's
     * nothing lost by killing all animations/transitions outright.
     */
    private static final String DISABLE_ANIMATIONS_CSS = "*,*::before,*::after{animation:none !important;transition:none !important;}";

    private HeadlessChrome() {
    }

    public static WebDriver start() {
        ChromeOptions options = new ChromeOptions();
        options.addArguments("--headless=new", "--disable-gpu", "--no-sandbox", "--disable-dev-shm-usage", "--window-size=1920,4000");
        return new ChromeDriver(options);
    }

    public static void disableAnimations(WebDriver driver) {
        ((JavascriptExecutor) driver).executeScript(
                "const s = document.createElement('style'); s.textContent = arguments[0]; document.head.appendChild(s);",
                DISABLE_ANIMATIONS_CSS);
    }

    /**
     * SignalR pushes a fresh render batch on every interaction, which can
     * replace the DOM subtree between locating and clicking an element.
     * Re-locate and retry on staleness instead of caching elements.
     *
     * <p>Since the enpal update of 2026-11 the device messages page is far
     * taller (more device sections), and the lower checkboxes end up covered
     * by another element at the point WebDriver wants to click. A native
     * click then fails with "element click intercepted" (an ElementNotInteractableException). We never need a
     * real mouse event, so fall back to a DOM click, which fires the same
     * click/change events Blazor listens to.
     */
    public static void clickWithRetry(WebDriver driver, By locator) {
        WebDriverWait wait = new WebDriverWait(driver, DEFAULT_TIMEOUT);
        StaleElementReferenceException lastFailure = null;
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                WebElement element = wait.until(ExpectedConditions.presenceOfElementLocated(locator));
                try {
                    element.click();
                } catch (ElementNotInteractableException e) {
                    ((JavascriptExecutor) driver).executeScript("arguments[0].click();", element);
                }
                return;
            } catch (StaleElementReferenceException e) {
                lastFailure = e;
            }
        }
        throw lastFailure;
    }

    public static void quitQuietly(WebDriver driver) {
        if (driver == null) {
            return;
        }
        try {
            driver.quit();
        } catch (Exception ignored) {
        }
    }
}
