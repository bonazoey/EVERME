-- 수동 적용용. 기존 서버의 분석 작업을 종료한 뒤 적용하고 새 서버를 실행한다.
BEGIN;
-- 이미 3개 테이블 버전을 적용했다면 데이터 보존 전환 SQL을 먼저 사용한다.
DO $$
BEGIN
    IF to_regclass('analysis_job_items') IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema=current_schema() AND table_name='analysis_job_items' AND column_name='kind'
    ) THEN
        RAISE EXCEPTION '기존 분리 스키마입니다. analysis-jobs-merge-items.sql을 실행하세요.';
    END IF;
END $$;
CREATE TABLE IF NOT EXISTS analysis_jobs (
    id bigserial PRIMARY KEY,
    owner_email varchar(254) NOT NULL REFERENCES member(email),
    status text NOT NULL DEFAULT 'running' CHECK(status IN ('running','failed','completed')),
    analysis_total int NOT NULL,
    assessment_total int NOT NULL,
    remainder int NOT NULL DEFAULT 0,
    follow_up boolean NOT NULL DEFAULT false,
    revision bigint NOT NULL DEFAULT 0,
    analysis_token uuid,
    analysis_until timestamptz,
    assessment_token uuid,
    assessment_until timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS analysis_jobs_active_owner ON analysis_jobs(owner_email) WHERE status <> 'completed';
CREATE TABLE IF NOT EXISTS analysis_job_items (
    id bigserial PRIMARY KEY,
    job_id bigint NOT NULL REFERENCES analysis_jobs(id),
    kind text NOT NULL CHECK(kind IN ('ANALYSIS','ASSESSMENT')),
    ordinal int NOT NULL,
    payload jsonb NOT NULL,
    result jsonb,
    status text NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','completed','failed','skipped')),
    reason text,
    UNIQUE(job_id,kind,ordinal)
);
ALTER TABLE clone_assessments ADD COLUMN IF NOT EXISTS assessment_item_id bigint REFERENCES analysis_job_items(id);
CREATE UNIQUE INDEX IF NOT EXISTS clone_assessments_item ON clone_assessments(assessment_item_id) WHERE assessment_item_id IS NOT NULL;
-- UNIQUE(job_id,kind,ordinal) 인덱스로 레인별 순서 조회도 지원한다.
COMMIT;
