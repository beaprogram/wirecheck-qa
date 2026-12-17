@BR-08
Feature: Screening holds
  A possible watchlist match pauses a wire until the compliance officer
  decides. Clearing a match does not replace the checker's approval.

  Background:
    Given a CAD account with 30000.00 available

  @WC-22
  Scenario Outline: A watchlist match is held whatever its case, spacing, accents, or character forms
    When the maker submits a wire for 50.00 CAD to "<name>"
    Then the wire is on hold
    And the account has 30000.00 available and 0.00 reserved
    When the checker tries to release the wire
    Then the attempt is refused with INVALID_TRANSITION

    Examples:
      | name                       |
      | fIXTURE SCREENING match    |
      | Fixture  Scréening‐Match.  |
      | Ｆixture Screening Match    |

  @WC-23 @BR-05
  Scenario: A cleared large wire still needs a checker
    Given the maker submitted a wire for 11000.00 CAD to "Fixture Screening Match"
    When the compliance officer clears the hold
    Then the wire is awaiting approval
    And the account has 30000.00 available and 0.00 reserved
    When the checker approves the wire
    Then the wire is approved
    And the account has 19000.00 available and 11000.00 reserved

  @WC-24
  Scenario: The compliance officer rejects a confirmed match
    Given the maker submitted a wire for 50.00 CAD to "Fixture Screening Match"
    When the compliance officer rejects the hold
    Then the wire is rejected
    And the account has 30000.00 available and 0.00 reserved

  @WC-25 @BR-02 @BR-05
  Scenario: A creditor listed after submission is held at approval
    Given the maker submitted a wire for 11000.00 CAD to a new creditor
    And the wire is awaiting approval
    And the watchlist is updated to include the creditor name
    When the checker approves the wire
    Then the wire is on hold
    And the account has 30000.00 available and 0.00 reserved
    When the compliance officer clears the hold
    Then the wire is awaiting approval
    When the checker approves the wire
    Then the wire is approved
    And the account has 19000.00 available and 11000.00 reserved

  @WC-25 @BR-02
  Scenario: A creditor listed after approval is held at release
    Given the maker submitted a wire for 50.00 CAD to a new creditor
    And the wire is approved
    And the watchlist is updated to include the creditor name
    When the checker releases the wire
    Then the wire is on hold
    And the account has 29950.00 available and 50.00 reserved
    When the compliance officer rejects the hold
    Then the wire is rejected
    And the account has 30000.00 available and 0.00 reserved
