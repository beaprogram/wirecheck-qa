@BR-02
Feature: Wires are limited to available funds
  A wire can only draw on money that is in an active account and has not
  already been reserved for another wire.

  @WC-09
  Scenario: A wire larger than the balance is refused
    Given a CAD account with 8.00 available
    When the maker tries to submit a wire for 9.00 CAD
    Then the attempt is refused with INSUFFICIENT_FUNDS
    And the account has 8.00 available and 0.00 reserved

  @WC-10
  Scenario: Funds are checked again when a large wire is approved
    Given a CAD account with 11000.00 available
    And the maker submitted a wire for 10000.01 CAD
    And another wire for 1500.00 CAD has reserved funds
    When the checker tries to approve the wire
    Then the attempt is refused with INSUFFICIENT_FUNDS
    And the wire is awaiting approval
    And the account has 9500.00 available and 1500.00 reserved

  @WC-11 @BR-03
  Scenario: A frozen account cannot send a wire
    Given a frozen CAD account with 100.00 available
    When the maker tries to submit a wire for 1.00 CAD
    Then the attempt is refused with ACCOUNT_FROZEN
    And the account has 100.00 available and 0.00 reserved
