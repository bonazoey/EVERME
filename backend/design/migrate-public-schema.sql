-- EVERME: 기존 데이터를 유지하면서 일반 백엔드 테이블·enum을 public으로 이동한다.
-- 공유 DB 백업 후 명시적으로 실행한다. Lab 전용 DB에서는 실행하지 않는다.
BEGIN;
SET LOCAL lock_timeout = '10s';

DO $$
DECLARE item record;
BEGIN
  -- 타입 이름은 바꾸지 않고 스키마만 이동한다. 컬럼은 기존 타입 OID를 유지한다.
  FOR item IN
    SELECT t.typname FROM pg_type t JOIN pg_namespace n ON n.oid=t.typnamespace
    WHERE n.nspname='clone_lab' AND t.typtype='e'
  LOOP
    EXECUTE format('ALTER TYPE clone_lab.%I SET SCHEMA public', item.typname);
  END LOOP;

  -- FK·인덱스·소유 시퀀스는 테이블과 함께 유지되므로 행을 복사하거나 재생성하지 않는다.
  FOR item IN SELECT tablename FROM pg_tables WHERE schemaname='clone_lab'
  LOOP
    EXECUTE format('ALTER TABLE clone_lab.%I SET SCHEMA public', item.tablename);
  END LOOP;

  -- 테이블에 소유되지 않은 시퀀스가 남은 경우에도 데이터를 유지하며 이동한다.
  FOR item IN
    SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
    WHERE n.nspname='clone_lab' AND c.relkind='S'
  LOOP
    EXECUTE format('ALTER SEQUENCE clone_lab.%I SET SCHEMA public', item.relname);
  END LOOP;
END $$;

-- 예상하지 못한 객체가 남아 있으면 삭제하지 않고 전체 작업을 롤백한다.
DROP SCHEMA IF EXISTS clone_lab RESTRICT;
COMMIT;
