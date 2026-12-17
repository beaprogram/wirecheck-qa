@BR-04
Feature: Value dates follow the Halifax cutoff
  A wire received before 16:00 in Halifax on a business day gets that day's
  value date. Any other wire gets the next business day's date.

  Scenario Outline: A wire received <case>
    Given a CAD account with 100.00 available
    And the time in Halifax is <received>
    When the maker submits a wire for 5.00 CAD
    Then the value date is <value date>

    @WC-12
    Examples: Cutoff in summer and winter
      | case                        | received            | value date |
      | just before a summer cutoff | 2026-07-02 15:59:59 | 2026-07-02 |
      | at a summer cutoff          | 2026-07-02 16:00:00 | 2026-07-03 |
      | just before a winter cutoff | 2026-12-15 15:59:59 | 2026-12-15 |
      | at a winter cutoff          | 2026-12-15 16:00:00 | 2026-12-16 |

    @WC-13
    Examples: Weekends
      | case                  | received            | value date |
      | after Friday's cutoff | 2026-07-03 16:30:00 | 2026-07-06 |
      | on a Saturday         | 2026-07-04 11:00:00 | 2026-07-06 |

    @WC-14
    Examples: Holidays
      | case                        | received            | value date |
      | on Canada Day               | 2026-07-01 11:00:00 | 2026-07-02 |
      | at the Christmas Eve cutoff | 2026-12-24 16:00:00 | 2026-12-29 |
