-- Only new decisions are recorded. No historical rows are reclassified.
CREATE TABLE fin.review_case (
 id bigserial PRIMARY KEY, kind text NOT NULL, source_key text NOT NULL,
 area text NOT NULL, period text NOT NULL, evidence jsonb NOT NULL,
 proposed numeric(16,2), reference text NOT NULL, description text NOT NULL,
 recipient bigint REFERENCES public.sys_user, signed_at timestamptz, handover_items text,
 creator bigint NOT NULL REFERENCES public.sys_user, assignee bigint NOT NULL REFERENCES public.sys_user,
 state text NOT NULL DEFAULT 'ASSIGNED', created_at timestamptz NOT NULL DEFAULT now(),
 diagnosis text, advice jsonb NOT NULL
);
CREATE UNIQUE INDEX review_open ON fin.review_case(kind,source_key) WHERE state NOT IN ('CLOSED','CANCELLED');
CREATE UNIQUE INDEX receipt_reference ON fin.review_case(reference) WHERE kind='AR' AND state <> 'CANCELLED';
CREATE TABLE fin.review_event (
 id bigserial PRIMARY KEY, case_id bigint NOT NULL REFERENCES fin.review_case,
 actor bigint NOT NULL REFERENCES public.sys_user, action text NOT NULL, note text NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE fin.period_lock (
 period text PRIMARY KEY, case_id bigint UNIQUE NOT NULL REFERENCES fin.review_case,
 locked_at timestamptz NOT NULL DEFAULT now(), snapshot jsonb NOT NULL
);
CREATE FUNCTION fin.check_period() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE before_month text; after_month text;
BEGIN
 IF TG_OP <> 'INSERT' THEN before_month := left(to_jsonb(OLD)->>TG_ARGV[0],7); END IF;
 IF TG_OP <> 'DELETE' THEN after_month := left(to_jsonb(NEW)->>TG_ARGV[0],7); END IF;
 IF EXISTS (SELECT FROM fin.period_lock WHERE period IN (before_month,after_month)) THEN
   RAISE EXCEPTION '财务期间已锁定，请提交更正申请' USING ERRCODE='23514', CONSTRAINT='period_locked';
 END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 RETURN NEW;
END $$;
DO $$
DECLARE entry text[];
BEGIN
 FOREACH entry SLICE 1 IN ARRAY ARRAY[
 ['public.fin_invoice','issue_date'],['public.fin_payment','payment_date'],
 ['public.fin_expense','expense_date'],['fin.credit_note','credit_date'],
 ['fin.ap_payment','payment_date'],['fin.ap_payable','created_at'],
 ['fin.payroll_batch','period_month'],['perf.department_bonus','period_month'],
 ['perf.bonus_clawback_ledger','applied_period'],['fin.payroll_adjustment','period_month'],['perf.monthly_bonus','period_month']
 ] LOOP
 EXECUTE format('CREATE TRIGGER prevent_locked_write BEFORE INSERT OR UPDATE OR DELETE ON %s FOR EACH ROW EXECUTE FUNCTION fin.check_period(%L)',entry[1],entry[2]);
 END LOOP;
END $$;

CREATE FUNCTION fin.check_batch_period() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF EXISTS (SELECT 1 FROM fin.payroll_batch b JOIN fin.period_lock p ON p.period=to_char(b.period_month,'YYYY-MM')
            WHERE b.id IN (OLD.batch_id,NEW.batch_id)) THEN
   RAISE EXCEPTION '财务期间已锁定，请提交更正申请' USING ERRCODE='23514';
 END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER prevent_locked_line BEFORE INSERT OR UPDATE OR DELETE ON fin.payroll_batch_line
 FOR EACH ROW EXECUTE FUNCTION fin.check_batch_period();
