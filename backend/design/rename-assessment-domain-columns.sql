-- 분류별 충분성 평가 컬럼명을 변경한다. 기존 데이터와 제약·인덱스는 유지한다.
BEGIN;
SET LOCAL lock_timeout = '10s';
ALTER TABLE public.clone_assessment_domains RENAME COLUMN domain_code TO domain;
ALTER TABLE public.clone_assessment_domains RENAME COLUMN readiness_score TO score;
COMMIT;
