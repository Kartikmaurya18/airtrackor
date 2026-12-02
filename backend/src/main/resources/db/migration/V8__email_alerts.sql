-- Week 8: e-mail alerts are opt-in per account (off until the user turns them on in the app).
ALTER TABLE app_user ADD COLUMN email_alerts boolean NOT NULL DEFAULT false;
