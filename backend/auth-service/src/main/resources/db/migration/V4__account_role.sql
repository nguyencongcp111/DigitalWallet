-- Admin console: one administrator role. Registration never sets it; the first administrator is created at startup.
ALTER TABLE accounts ADD COLUMN role VARCHAR(10) NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'ADMIN'));
