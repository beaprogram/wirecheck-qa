package com.wirecheck.qa;

import org.openqa.selenium.By;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** One headless Chrome session. Each signed-in role uses its own instance. */
final class Browser implements AutoCloseable {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private final ChromeDriver driver;
    private final String origin;

    Browser(String origin) {
        this.origin = origin;
        driver = new ChromeDriver(new ChromeOptions().addArguments("--headless=new", "--window-size=1280,1000"));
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

    void screenshot(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, driver.getScreenshotAs(OutputType.BYTES));
    }

    @Override
    public void close() {
        driver.quit();
    }

    private static By testId(String value) {
        return By.cssSelector("[data-testid='" + value + "']");
    }
}
