-- Immutable baseline established in the world creation transaction.
ALTER TABLE worlds ADD COLUMN compatibility_json TEXT;
CREATE TRIGGER worlds_compatibility_immutable
BEFORE UPDATE OF compatibility_json ON worlds
WHEN OLD.compatibility_json IS NOT NEW.compatibility_json
BEGIN
    SELECT RAISE(ABORT, 'world compatibility is immutable');
END;
