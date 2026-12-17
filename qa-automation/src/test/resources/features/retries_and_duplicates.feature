Feature: Retries and suspected duplicates
  Resending a request must never pay twice. A matching payment sent as a new
  request may be intentional, so its maker has to confirm it.

  Background:
    Given a CAD account with 30000.00 available

  @WC-17 @BR-06
  Scenario: Resending a request returns the original wire
    Given the maker submitted a wire for 7.00 CAD
    When the maker resends the same request
    Then the original wire is returned
    And the account has 29993.00 available and 7.00 reserved

  @WC-18 @BR-06
  Scenario: A request key cannot be reused for a different amount
    Given the maker submitted a wire for 7.00 CAD
    When the maker tries to reuse the request key for 8.00 CAD
    Then the attempt is refused with IDEMPOTENCY_CONFLICT
    And the account has 29993.00 available and 7.00 reserved

  @WC-20 @BR-07
  Scenario: A suspected duplicate needs the maker's confirmation
    Given the maker submitted a wire for 12.00 CAD
    When the maker submits the same payment as a new request
    Then the wire is awaiting duplicate confirmation
    And the account has 29988.00 available and 12.00 reserved
    When the checker tries to release the wire
    Then the attempt is refused with DUPLICATE_SUSPECTED
    When the maker confirms the duplicate
    Then the wire is approved
    And the account has 29976.00 available and 24.00 reserved

  @WC-21 @BR-07
  Scenario Outline: Matching payments are suspected for 24 hours
    Given the time in Halifax is 2026-07-02 11:00:00
    And the maker submitted a wire for 12.00 CAD
    When <hours> hours and <seconds> seconds pass
    And the maker submits the same payment as a new request
    Then the wire is <outcome>

    Examples:
      | hours | seconds | outcome                         |
      | 24    | 0       | awaiting duplicate confirmation |
      | 24    | 1       | approved                        |
