package com.wirecheck.qa;

import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.Select;

import java.util.List;

/** The wire list and the two role queues, which share a template. */
final class WireListPage {
    private final Browser browser;

    WireListPage(Browser browser) {
        this.browser = browser;
    }

    String heading() {
        return browser.find("wire-list-heading").getText();
    }

    String signedInUser() {
        return browser.find("signed-in-user").getText();
    }

    WireListPage openQueue(String linkTestId) {
        browser.follow(linkTestId);
        return this;
    }

    WireListPage filter(String status) {
        new Select(browser.find("status-filter")).selectByValue(status);
        browser.follow("apply-filters");
        return this;
    }

    WireListPage next() {
        browser.follow("next-page");
        return this;
    }

    WireListPage previous() {
        browser.follow("previous-page");
        return this;
    }

    String pageNumber() {
        return browser.find("page-number").getText();
    }

    List<String> references() {
        return browser.findAll("wire-detail-link").stream().map(WebElement::getText).toList();
    }

    List<String> statuses() {
        return browser.findAll("wire-row").stream()
                .map(row -> row.findElement(By.cssSelector(".status")).getText()).toList();
    }
}
