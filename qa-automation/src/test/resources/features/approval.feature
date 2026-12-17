@BR-05
Feature: Independent approval of large wires
  Wires over 10000.00 need a second person, so that one person's error or
  unauthorized action cannot release money. Approval reserves the funds.

  Background:
    Given a CAD account with 30000.00 available

  @WC-08 @WC-15 @BR-02
  Scenario: A wire at the limit is approved on submission
    When the maker submits a wire for 10000.00 CAD
    Then the wire is approved
    And the account has 20000.00 available and 10000.00 reserved

  @WC-15 @WC-16
  Scenario: A wire over the limit waits for a checker
    When the maker submits a wire for 10000.01 CAD
    Then the wire is awaiting approval
    And the account has 30000.00 available and 0.00 reserved
    When the checker approves the wire
    Then the wire is approved
    And the account has 19999.99 available and 10000.01 reserved

  @WC-16 @SYS-03
  Scenario: A maker cannot approve a large wire
    Given the maker submitted a wire for 10000.01 CAD
    When the maker tries to approve the wire
    Then the attempt is refused with ACCESS_DENIED
    And the wire is awaiting approval

  @WC-16 @SYS-03
  Scenario: Holding both roles does not allow self-approval
    Given the dual-role user submitted a wire for 10000.01 CAD
    When the dual-role user tries to approve the wire
    Then the attempt is refused with SELF_APPROVAL
    And the wire is awaiting approval
    And the account has 30000.00 available and 0.00 reserved

  @WC-33 @SYS-01
  Scenario: A wire cannot be released before it is approved
    Given the maker submitted a wire for 12000.00 CAD
    When the checker tries to release the wire
    Then the attempt is refused with INVALID_TRANSITION
    And the wire is awaiting approval

  @WC-33 @SYS-01
  Scenario: A checker turns down a large wire
    Given the maker submitted a wire for 12000.00 CAD
    When the checker rejects the wire
    Then the wire is rejected
    And the account has 30000.00 available and 0.00 reserved
