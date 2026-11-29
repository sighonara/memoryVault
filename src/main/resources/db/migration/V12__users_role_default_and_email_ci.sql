ALTER TABLE users ALTER COLUMN role SET DEFAULT 'VIEWER';

CREATE UNIQUE INDEX users_email_lower_uq ON users (lower(email));
