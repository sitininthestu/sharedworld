ALTER TABLE worlds ADD COLUMN hosting_protocol INTEGER NOT NULL DEFAULT 1 CHECK(hosting_protocol IN (1, 2));
CREATE TRIGGER worlds_hosting_protocol_immutable
BEFORE UPDATE OF hosting_protocol ON worlds
WHEN OLD.hosting_protocol IS NOT NEW.hosting_protocol
BEGIN
    SELECT RAISE(ABORT, 'world hosting protocol is immutable');
END;
