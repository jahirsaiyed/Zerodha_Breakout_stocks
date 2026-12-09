-- When each user last signed in (web or mobile app). NULL until their first sign-in after this release.
ALTER TABLE users ADD COLUMN last_login_at TIMESTAMPTZ;
