package com.wirecheck.qa;

import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.Select;

final class NewWirePage {
    private final Browser browser;

    NewWirePage(Browser browser) {
        this.browser = browser;
    }

    NewWirePage open() {
        browser.follow("new-wire-link");
        return this;
    }

    NewWirePage international() {
        browser.follow("international-tab");
        return this;
    }

    NewWirePage domestic() {
        browser.follow("domestic-tab");
        return this;
    }

    NewWirePage debtor(String accountId) {
        new Select(browser.find("debtor-account")).selectByValue(accountId);
        return this;
    }

    NewWirePage currency(String currency) {
        new Select(browser.find("wire-currency")).selectByValue(currency);
        return this;
    }

    NewWirePage type(String testId, String value) {
        WebElement field = browser.find(testId);
        field.clear();
        field.sendKeys(value);
        return this;
    }

    NewWirePage domesticWire(String debtor, String amount, String creditor) {
        return debtor(debtor).type("creditor-name", creditor).type("creditor-institution", "000")
                .type("creditor-transit", "00002").type("creditor-account", Fixtures.creditorAccount())
                .type("wire-amount", amount).type("wire-purpose", "Synthetic browser transfer");
    }

    /** Submits a form that is expected to come back with errors. */
    NewWirePage submitInvalid() {
        browser.follow("submit-wire");
        return this;
    }

    WirePage submit() {
        browser.follow("submit-wire");
        return new WirePage(browser);
    }

    boolean offers(String testId) {
        return browser.shows(testId);
    }

    String value(String testId) {
        return browser.find(testId).getDomProperty("value");
    }

    /** Returns the message only if the field is marked invalid and points to it. */
    String errorFor(String testId, String field) {
        WebElement input = browser.find(testId);
        boolean linked = "true".equals(input.getDomAttribute("aria-invalid"))
                && ("error-" + field).equals(input.getDomAttribute("aria-describedby"));
        return linked ? browser.find("error-" + field).getText() : "";
    }
}
