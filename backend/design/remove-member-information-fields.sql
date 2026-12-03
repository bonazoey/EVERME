-- 기존 회원 정보에서 더 이상 사용하지 않는 항목을 제거한다.
UPDATE public.member
SET information = information - 'keyFacts' - 'recurringTopics'
WHERE information IS NOT NULL AND (information ? 'keyFacts' OR information ? 'recurringTopics');
