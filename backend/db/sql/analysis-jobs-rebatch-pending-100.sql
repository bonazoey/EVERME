-- 작업 2·3의 분석 완료 후 대기 중인 기존 20쌍 평가를 최대 100쌍 묶음으로 전환한다.
-- 백엔드 중지 필수. 완료 평가와 원문·분석 결과는 유지하며 실행 전 원본 백업을 권장한다.
-- 이 파일은 해당 작업의 일회성 전환 기록이다. 신규 작업에는 서버의 20~100쌍 정책을 사용한다.
BEGIN;
LOCK TABLE analysis_jobs, analysis_job_items, clone_assessments IN ACCESS EXCLUSIVE MODE;

CREATE TEMP TABLE assessment_rebatch_targets ON COMMIT DROP AS
    SELECT id FROM analysis_jobs WHERE id IN (2,3) AND status IN ('running','failed');

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM analysis_job_items i JOIN assessment_rebatch_targets t ON t.id=i.job_id
        WHERE i.kind='ANALYSIS' AND i.status NOT IN ('completed','skipped')
    ) THEN
        RAISE EXCEPTION '분석이 아직 완료되지 않은 작업입니다. 평가 전환을 중단합니다.';
    END IF;
END $$;

-- 결과 저장 직후 서버가 종료된 항목은 완료로 정산하고 재평가하지 않는다.
UPDATE analysis_job_items i SET status='completed',reason=NULL
    FROM assessment_rebatch_targets t
    WHERE i.job_id=t.id AND i.kind='ASSESSMENT' AND i.status IN ('pending','failed')
        AND EXISTS(SELECT 1 FROM clone_assessments a WHERE a.assessment_item_id=i.id);

CREATE TEMP TABLE assessment_rebatch_candidates ON COMMIT DROP AS
WITH baseline AS (
    SELECT t.id AS job_id, COALESCE((
        SELECT jsonb_array_length(i.payload->'analyzedSourceIds') FROM analysis_job_items i
        WHERE i.job_id=t.id AND i.kind='ASSESSMENT' AND i.status='completed'
        ORDER BY i.ordinal DESC LIMIT 1
    ),0) AS evaluated_pairs,
    COALESCE((SELECT max(i.ordinal) FROM analysis_job_items i
        WHERE i.job_id=t.id AND i.kind='ASSESSMENT' AND i.status='completed'),-1) AS completed_ordinal
    FROM assessment_rebatch_targets t
), pending AS (
    SELECT i.id,i.job_id,i.ordinal,i.payload,b.evaluated_pairs,b.completed_ordinal,
        row_number() OVER(PARTITION BY i.job_id ORDER BY i.ordinal) AS position,
        count(*) OVER(PARTITION BY i.job_id) AS total,
        jsonb_array_length(i.payload->'analyzedSourceIds') AS pairs,
        lag(jsonb_array_length(i.payload->'analyzedSourceIds')) OVER(PARTITION BY i.job_id ORDER BY i.ordinal) AS previous_pairs
    FROM analysis_job_items i JOIN baseline b ON b.job_id=i.job_id
    WHERE i.kind='ASSESSMENT' AND i.status IN ('pending','failed')
)
SELECT *, pairs-COALESCE(previous_pairs,evaluated_pairs) AS pair_increment,
    (position%5=0 OR position=total) AS keep_item
FROM pending;

DO $$
BEGIN
    IF EXISTS(SELECT 1 FROM assessment_rebatch_candidates
        WHERE pair_increment IS NULL OR pair_increment<>20 OR ordinal<=completed_ordinal) THEN
        RAISE EXCEPTION '20쌍씩 증가하는 FIFO 대기열이 아닙니다. 데이터 변경 없이 롤백하세요.';
    END IF;
    IF EXISTS(SELECT 1 FROM clone_assessments a JOIN assessment_rebatch_candidates c
        ON c.id=a.assessment_item_id WHERE NOT c.keep_item) THEN
        RAISE EXCEPTION '삭제 대상에 저장된 평가가 연결되어 있습니다.';
    END IF;
END $$;

-- 100쌍 경계와 마지막 20~80쌍 경계의 기존 스냅샷만 남긴다. 스냅샷 본문은 변경하지 않는다.
DELETE FROM analysis_job_items i USING assessment_rebatch_candidates c
    WHERE i.id=c.id AND NOT c.keep_item;
UPDATE analysis_job_items i SET status='pending',reason=NULL
    FROM assessment_rebatch_candidates c WHERE i.id=c.id AND c.keep_item;

UPDATE analysis_jobs j SET
    assessment_total=(SELECT count(*) FROM analysis_job_items i WHERE i.job_id=j.id AND i.kind='ASSESSMENT'),
    status='running',analysis_token=NULL,analysis_until=NULL,
    assessment_token=NULL,assessment_until=NULL,revision=revision+1,updated_at=now()
    FROM assessment_rebatch_targets t WHERE j.id=t.id;

SELECT j.id AS job_id,j.assessment_total,
    count(*) FILTER(WHERE i.status='completed') AS completed,
    count(*) FILTER(WHERE i.status='pending') AS pending
FROM analysis_jobs j JOIN assessment_rebatch_targets t ON t.id=j.id
JOIN analysis_job_items i ON i.job_id=j.id AND i.kind='ASSESSMENT'
GROUP BY j.id,j.assessment_total ORDER BY j.id;
COMMIT;
