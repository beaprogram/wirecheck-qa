@BR-09
Feature: Settlement, rejection and return
  Released money leaves the account. It comes back once, and only if the
  receiving side rejects the wire or returns the full amount.

  Background:
    Given a CAD account with 30000.00 available
    And the maker submitted a wire for 99.25 CAD
    And the checker released the wire

  @WC-27 @WC-29 @BR-02 @SYS-01
  Scenario: A settled wire is returned in full
    When the compliance officer files a settlement report
    Then the wire is settled
    And the account has 29900.75 available and 0.00 reserved
    When the compliance officer files a return for 99.25 CAD
    Then the wire is returned
    And the account has 30000.00 available and 0.00 reserved
    And the wire history is "RECEIVED, VALIDATED, APPROVED, RELEASED, SETTLED, RETURNED"

  @WC-29 @BR-02
  Scenario: Filing the same return twice credits the account once
    Given the compliance officer filed a settlement report
    And the compliance officer filed a return for 99.25 CAD
    When the compliance officer files a return for 99.25 CAD
    Then the wire is returned
    And the account has 30000.00 available and 0.00 reserved
    And the wire history is "RECEIVED, VALIDATED, APPROVED, RELEASED, SETTLED, RETURNED"

  @WC-28 @BR-02
  Scenario: Filing the same rejection twice credits the account once
    Given the compliance officer filed a rejection report
    When the compliance officer files a rejection report
    Then the wire is rejected
    And the account has 30000.00 available and 0.00 reserved
    And the wire history is "RECEIVED, VALIDATED, APPROVED, RELEASED, REJECTED"

  @WC-30
  Scenario: A return must match the full wire amount
    Given the compliance officer filed a settlement report
    When the compliance officer tries to file a return for 99.26 CAD
    Then the attempt is refused with RETURN_AMOUNT_MISMATCH
    And the wire is settled
    And the account has 29900.75 available and 0.00 reserved
