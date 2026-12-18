\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout = '5s';
LOCK TABLE databasechangelog, quiz_enrichment_receipt, quiz_enrichment_outbox,
  quiz_enrichment_media_denial, species_enrichment, gbif_batch, gbif_batch_species
  IN ACCESS EXCLUSIVE MODE;

DO $$
DECLARE
  trial_batch uuid := '28898cc5-5737-457d-8264-1f12cda75f8f';
  trial_source text := 'fe7dc0f2-1eb8-4d31-8f5a-1742d0a1d670';
BEGIN
  IF (SELECT count(*) FROM databasechangelog WHERE author = 'plantaludum' AND
      (id, filename, md5sum) IN (
        ('observation-9-quiz-enrichment', 'db/changelog/observation/db.changelog-observation.yaml', '9:14db02d48ac6f93e3b2c71c2270ae8d4'),
        ('quiz-9-enrichment-outbox', 'db/changelog/quiz/db.changelog-quiz.yaml', '9:9af0e3deaf66de4d333338ce35ba9d95')
      )) <> 2 THEN
    RAISE EXCEPTION 'Les deux changesets de l’essai ne correspondent pas aux empreintes attendues.';
  END IF;
  IF NOT EXISTS (
    SELECT FROM gbif_batch WHERE id = trial_batch AND state = 'DONE'
      AND download_key = '0006517-261214114630708' AND remote_status = 'SUCCEEDED'
      AND zip_sha256 = 'ee236c8ff05a6969f04af051dd457519068139eb109bcfbe54b7d331e2b16604'
      AND species_ids = ARRAY['58ZNY','64GRK','64GS9','64GTG','64H3P']::varchar[]
  ) OR NOT EXISTS (SELECT FROM quiz_enrichment_receipt WHERE quiz_id = trial_source)
     OR (SELECT count(*) FROM gbif_batch_species WHERE batch_id = trial_batch AND outcome = 'EMPTY'
           AND reason = 'ALL_REJECTED' AND last_gbif_id IS NULL AND added_count = 0) <> 5
     OR EXISTS (SELECT FROM gbif_batch WHERE id <> trial_batch AND state NOT IN ('DONE','FAILED','ARCHIVE_HELD'))
     OR EXISTS (SELECT FROM species_enrichment WHERE fast_state = 'RUNNING' OR batch_waiting_since IS NOT NULL) THEN
    RAISE EXCEPTION 'La base ne correspond plus à l’état de l’essai attendu.';
  END IF;
END $$;

ALTER TABLE quiz_enrichment_outbox RENAME TO quiz_taxons_observations_enrichment_outbox;
ALTER INDEX quiz_enrichment_outbox_due RENAME TO quiz_taxons_observations_enrichment_outbox_due;
ALTER INDEX quiz_enrichment_outbox_pkey RENAME TO quiz_taxons_observations_enrichment_outbox_pkey;
ALTER TABLE quiz_taxons_observations_enrichment_outbox RENAME CONSTRAINT quiz_enrichment_outbox_attempts_check TO quiz_taxons_observations_enrichment_outbox_attempts_check;
ALTER TABLE quiz_taxons_observations_enrichment_outbox RENAME CONSTRAINT quiz_enrichment_outbox_check TO quiz_taxons_observations_enrichment_outbox_check;
ALTER TABLE quiz_taxons_observations_enrichment_outbox RENAME CONSTRAINT quiz_enrichment_outbox_taxon_ids_check TO quiz_taxons_observations_enrichment_outbox_taxon_ids_check;
ALTER TABLE quiz_enrichment_media_denial RENAME TO observation_media_permanent_denial;
ALTER INDEX quiz_enrichment_media_denial_pkey RENAME TO observation_media_permanent_denial_pkey;
ALTER TABLE quiz_enrichment_receipt RENAME TO taxon_observations_enrichment_request;
ALTER TABLE taxon_observations_enrichment_request RENAME COLUMN quiz_id TO source_id;
ALTER TABLE taxon_observations_enrichment_request ADD COLUMN trigger_type varchar(32);
UPDATE taxon_observations_enrichment_request SET trigger_type = 'QUIZ_CREATED';
ALTER TABLE taxon_observations_enrichment_request DROP CONSTRAINT quiz_enrichment_receipt_pkey;
ALTER TABLE taxon_observations_enrichment_request ADD CONSTRAINT taxon_observations_enrichment_request_pkey PRIMARY KEY (trigger_type, source_id);

CREATE TABLE taxon_observations_enrichment_fast_diagnostic (
  species_id varchar(32) NOT NULL REFERENCES species_enrichment(species_id),
  dimension text NOT NULL CHECK (dimension IN ('STATUS', 'REJECT')),
  value text NOT NULL,
  records bigint NOT NULL CHECK (records > 0),
  PRIMARY KEY (species_id, dimension, value)
);
ALTER TABLE gbif_batch_species
  ADD COLUMN raw_status_counts jsonb NOT NULL DEFAULT '{}',
  ADD COLUMN rejection_counts jsonb NOT NULL DEFAULT '{}';

CREATE TABLE taxon_observations_enrichment_request_species (
  trigger_type varchar(32) NOT NULL,
  source_id varchar(255) NOT NULL,
  species_id varchar(32) NOT NULL REFERENCES species_enrichment(species_id) ON DELETE CASCADE,
  awaiting_batch boolean NOT NULL DEFAULT false,
  PRIMARY KEY (trigger_type, source_id, species_id),
  FOREIGN KEY (trigger_type, source_id) REFERENCES taxon_observations_enrichment_request ON DELETE CASCADE
);
CREATE INDEX taxon_observations_enrichment_request_species_pending
  ON taxon_observations_enrichment_request_species(species_id) WHERE awaiting_batch;
CREATE TABLE taxon_observations_enrichment_request_batch (
  trigger_type varchar(32) NOT NULL,
  source_id varchar(255) NOT NULL,
  species_id varchar(32) NOT NULL,
  batch_id uuid NOT NULL,
  PRIMARY KEY (trigger_type, source_id, species_id, batch_id),
  FOREIGN KEY (trigger_type, source_id, species_id) REFERENCES taxon_observations_enrichment_request_species ON DELETE CASCADE,
  FOREIGN KEY (batch_id, species_id) REFERENCES gbif_batch_species ON DELETE CASCADE
);

INSERT INTO taxon_observations_enrichment_request_species(trigger_type, source_id, species_id)
SELECT 'QUIZ_CREATED', 'fe7dc0f2-1eb8-4d31-8f5a-1742d0a1d670', species_id
FROM gbif_batch_species WHERE batch_id = '28898cc5-5737-457d-8264-1f12cda75f8f';

INSERT INTO taxon_observations_enrichment_request_batch(trigger_type, source_id, species_id, batch_id)
SELECT trigger_type, source_id, species_id, '28898cc5-5737-457d-8264-1f12cda75f8f'
FROM taxon_observations_enrichment_request_species WHERE source_id = 'fe7dc0f2-1eb8-4d31-8f5a-1742d0a1d670';

UPDATE gbif_batch_species
SET source_count = 0, importable_count = 0, added_count = 0, written_media = 0,
    last_gbif_id = NULL, projection_sha256 = NULL, final_observations = NULL,
    deficit = NULL, outcome = NULL, reason = NULL, finished_at = NULL,
    import_attempts = 0, import_next_attempt_at = NULL
WHERE batch_id = '28898cc5-5737-457d-8264-1f12cda75f8f';

UPDATE species_enrichment s
SET batch_id = b.batch_id, batch_outcome = NULL, batch_reason = NULL, batch_finished_at = NULL,
    batch_eligible_at = NULL, fast_state = 'READY', fast_created_at = clock_timestamp(),
    fast_finished_at = NULL, fast_next_action_at = clock_timestamp(), fast_last_get_at = NULL,
    fast_pace_until = NULL, fast_offset = 0, fast_initial_media = NULL,
    fast_final_media = NULL, fast_added_media = 0
FROM gbif_batch_species b
WHERE b.batch_id = '28898cc5-5737-457d-8264-1f12cda75f8f' AND b.species_id = s.species_id;

UPDATE gbif_batch SET state = 'READY_TO_SAVE', finished_at = NULL, error = NULL,
    next_action_at = clock_timestamp(), lease_token = NULL, lease_until = NULL,
    attempts = 0, operator_actor = current_user, operator_proof = 'PLANT-66: archive SHA-256 verified',
    operator_decision = 'RESUME_KNOWN_KEY', operator_decided_at = clock_timestamp()
WHERE id = '28898cc5-5737-457d-8264-1f12cda75f8f';

-- Liquibase recalculates only the two checksums whose schema changes were applied above.
UPDATE databasechangelog SET md5sum = NULL WHERE author = 'plantaludum' AND
  (id, filename) IN (
    ('observation-9-quiz-enrichment', 'db/changelog/observation/db.changelog-observation.yaml'),
    ('quiz-9-enrichment-outbox', 'db/changelog/quiz/db.changelog-quiz.yaml')
  );
COMMIT;
