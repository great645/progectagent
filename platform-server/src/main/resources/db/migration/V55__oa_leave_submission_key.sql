-- Old clients and non-leave submissions keep their existing behavior.
ALTER TABLE oa.request ADD COLUMN submission_key uuid;
CREATE UNIQUE INDEX ux_oa_leave_submission ON oa.request (applicant_id, submission_key)
    WHERE submission_key IS NOT NULL;
