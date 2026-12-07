-- 기존 3개 테이블 버전에서 2개 테이블 버전으로 전환한다.
-- 백엔드를 중지하고 대상 DB에서 이 파일 전체를 한 번 실행한 뒤 새 서버를 실행한다.
-- 기존 작업·분석 결과·평가 스냅샷을 보존한다. 신규 설치에는 analysis-jobs.sql을 사용한다.
BEGIN;

DO $$
DECLARE
    foreign_key record;
    migrated_count bigint;
    original_count bigint;
BEGIN
    IF to_regclass('analysis_jobs') IS NULL OR to_regclass('analysis_job_items') IS NULL
        OR to_regclass('clone_assessments') IS NULL THEN
        RAISE EXCEPTION '기존 analysis-jobs.sql 스키마가 필요합니다.';
    END IF;

    -- 이미 전환한 DB에서는 재실행해도 데이터·식별자를 변경하지 않는다.
    IF to_regclass('assessment_job_items') IS NULL THEN
        IF NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema=current_schema() AND table_name='analysis_job_items' AND column_name='kind'
        ) THEN
            RAISE EXCEPTION '평가 항목 테이블과 통합 kind 컬럼이 모두 없습니다. 스키마를 확인하세요.';
        END IF;
        RAISE NOTICE '이미 항목 테이블 통합이 완료되어 있습니다.';
        RETURN;
    END IF;

    LOCK TABLE analysis_jobs, analysis_job_items, assessment_job_items, clone_assessments IN ACCESS EXCLUSIVE MODE;

    ALTER TABLE analysis_job_items ADD COLUMN IF NOT EXISTS kind text NOT NULL DEFAULT 'ANALYSIS';
    ALTER TABLE analysis_job_items ALTER COLUMN kind DROP DEFAULT;
    ALTER TABLE analysis_job_items DROP CONSTRAINT IF EXISTS analysis_job_items_job_id_ordinal_key;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='analysis_job_items'::regclass AND conname='analysis_job_items_kind_check') THEN
        ALTER TABLE analysis_job_items ADD CONSTRAINT analysis_job_items_kind_check CHECK(kind IN ('ANALYSIS','ASSESSMENT'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='analysis_job_items'::regclass AND conname='analysis_job_items_job_id_kind_ordinal_key') THEN
        ALTER TABLE analysis_job_items ADD CONSTRAINT analysis_job_items_job_id_kind_ordinal_key UNIQUE(job_id,kind,ordinal);
    END IF;

    -- 두 테이블의 ID가 겹칠 수 있으므로 평가 항목에 새 ID를 부여하고 참조도 변경한다.
    SELECT count(*) INTO original_count FROM assessment_job_items;
    INSERT INTO analysis_job_items(job_id,kind,ordinal,payload,status,reason)
        SELECT job_id,'ASSESSMENT',ordinal,snapshot,status,reason FROM assessment_job_items ORDER BY id;

    SELECT count(*) INTO migrated_count
    FROM assessment_job_items old_item
    JOIN analysis_job_items new_item ON new_item.job_id=old_item.job_id
        AND new_item.kind='ASSESSMENT' AND new_item.ordinal=old_item.ordinal
    WHERE new_item.payload=old_item.snapshot AND new_item.status=old_item.status
        AND new_item.reason IS NOT DISTINCT FROM old_item.reason;
    IF migrated_count<>original_count THEN
        RAISE EXCEPTION '평가 항목 복사 검증 실패: 기존 %, 복사 %', original_count, migrated_count;
    END IF;

    -- 원본 평가 항목을 참조하는 외래 키만 제거한다. 다른 참조는 CASCADE로 삭제하지 않는다.
    FOR foreign_key IN
        SELECT conname FROM pg_constraint
        WHERE conrelid='clone_assessments'::regclass AND confrelid='assessment_job_items'::regclass AND contype='f'
    LOOP
        EXECUTE format('ALTER TABLE clone_assessments DROP CONSTRAINT %I', foreign_key.conname);
    END LOOP;

    -- ID 교체 중 다른 원본 ID와 일시적으로 겹칠 수 있어 유니크 인덱스는 교체 후 재생성한다.
    DROP INDEX IF EXISTS clone_assessments_item;
    UPDATE clone_assessments assessment SET assessment_item_id=new_item.id
    FROM assessment_job_items old_item
    JOIN analysis_job_items new_item ON new_item.job_id=old_item.job_id
        AND new_item.kind='ASSESSMENT' AND new_item.ordinal=old_item.ordinal
    WHERE assessment.assessment_item_id=old_item.id;

    ALTER TABLE clone_assessments ADD CONSTRAINT clone_assessments_assessment_item_id_fkey
        FOREIGN KEY(assessment_item_id) REFERENCES analysis_job_items(id);
    CREATE UNIQUE INDEX clone_assessments_item ON clone_assessments(assessment_item_id) WHERE assessment_item_id IS NOT NULL;

    -- 유니크 인덱스가 동일한 조회 접두사를 제공하므로 기존 보조 인덱스는 불필요하다.
    DROP INDEX IF EXISTS analysis_job_items_pending;
    DROP INDEX IF EXISTS assessment_job_items_pending;
    -- 테이블 소유 PK·UNIQUE 인덱스와 ID 시퀀스는 테이블 제거 시 함께 정리된다.
    DROP TABLE assessment_job_items;

    -- 서버가 중지된 상태에서 기존 실행 토큰을 해제한다. pending·failed 상태는 보존한다.
    UPDATE analysis_jobs SET analysis_token=NULL,analysis_until=NULL,
        assessment_token=NULL,assessment_until=NULL,revision=revision+1,updated_at=now();
    RAISE NOTICE '평가 항목 %개를 통합했습니다. 작업 상태와 기존 분석 항목 ID는 유지했습니다.', migrated_count;
END $$;

COMMIT;
