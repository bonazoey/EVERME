-- 기존에 삭제된 대화방에 남아 있는 활성 문맥을 비활성화한다.
UPDATE public.context c
SET is_active=false
FROM public.sessions s
WHERE c.conversation_id=s.memory_key
  AND s.is_active=false
  AND c.is_active=true;
