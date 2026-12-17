package com.wirecheck.qa;

import io.qameta.allure.Allure;
import io.qameta.allure.AttachmentOptions;
import org.openqa.selenium.By;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.logging.LogEntry;
import org.openqa.selenium.logging.LogType;
import org.openqa.selenium.logging.LoggingPreferences;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.io.ByteArrayInputStream;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.time.Duration;
import java.util.List;
import java.util.logging.Level;

/**
 * One headless Chrome session. Each signed-in role uses its own instance.
 * Set browser.mode=remote to use a Selenium server instead of the local Chrome.
 */
final class Browser implements AutoCloseable {
    /** A slow host needs more seconds to load a page. Assertions are never repeated. */
    private static final Duration TIMEOUT = Duration.ofSeconds(Integer.getInteger("browser.timeout", 10));
    private final RemoteWebDriver driver;
    private final String origin;

    Browser(String origin) {
        this.origin = System.getProperty("browser.base.url", origin);
        var options = new ChromeOptions().addArguments("--headless=new", "--window-size=1280,1000");
        var logs = new LoggingPreferences();
        logs.enable(LogType.BROWSER, Level.ALL);
        options.setCapability(ChromeOptions.LOGGING_PREFS, logs);
        driver = switch (System.getProperty("browser.mode", "local")) {
            case "local" -> new ChromeDriver(options);
            case "remote" -> new RemoteWebDriver(remoteUrl(), options);
            default -> throw new IllegalArgumentException("browser.mode must be local or remote.");
        };
        driver.manage().timeouts().pageLoadTimeout(TIMEOUT);
    }

    void open(String path) {
        driver.get(origin + path);
    }

    String path() {
        return driver.getCurrentUrl().substring(origin.length());
    }

    String bodyText() {
        return driver.findElement(By.tagName("body")).getText();
    }

    WebElement find(String testId) {
        return driver.findElement(testId(testId));
    }

    List<WebElement> findAll(String testId) {
        return driver.findElements(testId(testId));
    }

    boolean shows(String testId) {
        return !findAll(testId).isEmpty();
    }

    /**
     * Clicks a link or button and waits until the browser has loaded another page. The mark lives on
     * the old page's window. Polling an old element instead can hit a ChromeDriver error mid-change.
     */
    void follow(String testId) {
        driver.executeScript("window.leavingPage = true");
        find(testId).click();
        new WebDriverWait(driver, TIMEOUT).ignoring(WebDriverException.class)
                .withMessage("No new page loaded after clicking " + testId)
                .until(current -> driver.executeScript(
                        "return !window.leavingPage && document.readyState === 'complete'").equals(true));
    }

    /** Adds what this session shows to the running Allure test. Hides the CSRF token in the page source. */
    void attachEvidence(String name) {
        Allure.attachment(name + " screenshot", "image/png",
                new ByteArrayInputStream(driver.getScreenshotAs(OutputType.BYTES)), AttachmentOptions.withFileExtension("png"));
        Allure.attachment(name + " page source", "text/html",
                driver.getPageSource().replaceAll("(name=\"_csrf\"[^>]*value=\")[^\"]*", "$1hidden"), AttachmentOptions.withFileExtension("html"));
        var console = driver.manage().logs().get(LogType.BROWSER).getAll().stream().map(LogEntry::toString).toList();
        Allure.attachment(name + " browser console", "text/plain",
                console.isEmpty() ? "The browser console is empty." : String.join("\n", console), AttachmentOptions.withFileExtension("txt"));
    }

    @Override
    public void close() {
        driver.quit();
    }

    private static URL remoteUrl() {
        try {
            return URI.create(System.getProperty("browser.remote.url", "http://127.0.0.1:4444")).toURL();
        } catch (MalformedURLException exception) {
            throw new IllegalArgumentException("browser.remote.url must be a URL.", exception);
        }
    }

    private static By testId(String value) {
        return By.cssSelector("[data-testid='" + value + "']");
    }
}
