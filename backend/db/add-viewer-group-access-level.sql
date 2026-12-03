-- 그룹 접근 범위: 그룹원의 개인 최대 접근 등급은 이 값을 넘을 수 없다.
BEGIN;

ALTER TABLE public.viewer_groups
    ADD COLUMN IF NOT EXISTS max_access_level int NOT NULL DEFAULT 1;
ALTER TABLE public.viewer_groups DROP CONSTRAINT IF EXISTS viewer_groups_max_access_level_range;
ALTER TABLE public.viewer_groups
    ADD CONSTRAINT viewer_groups_max_access_level_range CHECK (max_access_level BETWEEN 1 AND 4);

-- 기존 그룹은 현재 구성원(이용 중 권한·응답 대기 초대) 중 가장 높은 등급으로 채워 기존 권한을 낮추지 않는다.
UPDATE public.viewer_groups vg
SET max_access_level = members.level, updated_at = now()
FROM (
    SELECT group_id, GREATEST(1, LEAST(4, max(max_access_level))) AS level
    FROM (
        SELECT group_id, max_access_level FROM public.access_grants
        WHERE status = 'active' AND group_id IS NOT NULL
        UNION ALL
        SELECT group_id, max_access_level FROM public.invitations
        WHERE status = 'pending' AND group_id IS NOT NULL
    ) grouped
    GROUP BY group_id
) members
WHERE vg.id = members.group_id;

COMMIT;
