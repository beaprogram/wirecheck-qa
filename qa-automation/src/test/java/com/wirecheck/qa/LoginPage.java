package com.wirecheck.qa;

final class LoginPage {
    private final Browser browser;

    LoginPage(Browser browser) {
        this.browser = browser;
    }

    LoginPage open() {
        browser.open("/login");
        return this;
    }

    WireListPage signIn(ApiEnvironment.Credentials user) {
        submit(user.username(), user.password());
        return new WireListPage(browser);
    }

    LoginPage submit(String username, String password) {
        browser.find("login-username").sendKeys(username);
        browser.find("login-password").sendKeys(password);
        browser.follow("login-submit");
        return this;
    }

    String error() {
        return browser.find("login-error").getText();
    }
}
