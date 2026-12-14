INSERT INTO accounts (id, institution, transit, account_number, holder_name, currency, available_balance, status)
VALUES
('00000000-0000-4000-8000-000000000101', '000', '00001', '00000001', 'MHB Fixture CAD', 'CAD', 5000000.00, 'ACTIVE'),
('00000000-0000-4000-8000-000000000102', '000', '00001', '00000002', 'MHB Fixture USD', 'USD', 5000000.00, 'ACTIVE'),
('00000000-0000-4000-8000-000000000103', '000', '00001', '00000003', 'MHB Fixture Frozen', 'CAD', 5000.00, 'FROZEN'),
('00000000-0000-4000-8000-000000000104', '000', '00001', '00000004', 'MHB Fixture Low Balance', 'CAD', 25.00, 'ACTIVE');

INSERT INTO sanctions_watchlist (normalized_name) VALUES ('fixture screening match');

INSERT INTO business_holidays (holiday_date, name) VALUES
('2026-01-01','New Year’s Day'), ('2026-04-03','Good Friday'),
('2026-05-18','Victoria Day'), ('2026-07-01','Canada Day'),
('2026-09-07','Labour Day'), ('2026-09-30','National Day for Truth and Reconciliation'),
('2026-10-12','Thanksgiving Day'), ('2026-11-11','Remembrance Day'),
('2026-12-25','Christmas Day'), ('2026-12-26','Boxing Day'), ('2026-12-28','Boxing Day observed'),
('2027-01-01','New Year’s Day'), ('2027-03-26','Good Friday'),
('2027-05-24','Victoria Day'), ('2027-07-01','Canada Day'),
('2027-09-06','Labour Day'), ('2027-09-30','National Day for Truth and Reconciliation'),
('2027-10-11','Thanksgiving Day'), ('2027-11-11','Remembrance Day'),
('2027-12-25','Christmas Day'), ('2027-12-26','Boxing Day'),
('2027-12-27','Christmas Day observed'), ('2027-12-28','Boxing Day observed');

INSERT INTO demo_users (username,password_hash,role) VALUES
('maker','$2y$10$JX8LYngE9WFIacViXuPxT.4muzjj6ClxVZBvp1pE8BTmCBqYAil2m','MAKER'),
('checker','$2y$10$hkUiNSN5pEVzfaeIxUkENuba03qGjfofKB6FzXRzeb/Zem9Go0e7S','CHECKER'),
('compliance','$2y$10$FlEK.H9mbAPY0kiII6hH2O4mrQIcKFJiXos1tRcpVpoSyCTPaxvf.','COMPLIANCE');
