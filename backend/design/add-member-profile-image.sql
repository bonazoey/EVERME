ALTER TABLE public.member
  ADD COLUMN IF NOT EXISTS profile_image bytea,
  ADD COLUMN IF NOT EXISTS profile_image_content_type varchar(20);

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'member_profile_image_content_type_check') THEN
    ALTER TABLE public.member ADD CONSTRAINT member_profile_image_content_type_check
      CHECK ((profile_image IS NULL AND profile_image_content_type IS NULL)
          OR (profile_image IS NOT NULL AND profile_image_content_type IN ('image/png', 'image/jpeg')));
  END IF;
END $$;
