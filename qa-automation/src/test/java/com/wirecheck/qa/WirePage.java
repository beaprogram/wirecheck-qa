package com.wirecheck.qa;

import org.openqa.selenium.By;

import java.util.List;

final class WirePage {
    private final Browser browser;

    WirePage(Browser browser) {
        this.browser = browser;
    }

    WirePage open(String id) {
        browser.open("/wires/" + id);
        return this;
    }

    String id() {
        return browser.path().replaceFirst("^/wires/", "");
    }

    String status() {
        return browser.find("wire-status").getText();
    }

    boolean offers(String actionTestId) {
        return browser.shows(actionTestId);
    }

    WirePage act(String actionTestId) {
        browser.follow(actionTestId);
        return this;
    }

    WirePage decideHold(String actionTestId, String reason) {
        browser.find("compliance-reason").sendKeys(reason);
        return act(actionTestId);
    }

    String approvedBy() {
        return browser.find("approved-by").getText();
    }

    String duplicateFlag() {
        return browser.find("duplicate-flag").getText();
    }

    String actionError() {
        return browser.find("wire-action-error").getText();
    }

    String xml() {
        return browser.find("pacs008-xml").getText();
    }

    List<String> history() {
        return browser.findAll("wire-event").stream().map(event -> event.findElement(By.tagName("b")).getText()).toList();
    }

    String lastReason() {
        return browser.findAll("wire-event").getLast().findElement(By.tagName("span")).getText();
    }
}
