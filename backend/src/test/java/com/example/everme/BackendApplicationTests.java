package com.example.everme;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "knowledge.index.enabled=false")
class BackendApplicationTests {

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired
    com.example.everme.dao.AnalysisJobDao jobs;
    @org.springframework.beans.factory.annotation.Autowired
    org.mybatis.spring.SqlSessionTemplate sql;

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistentJobMigrationLeaseRecoveryAndRetryAreTransactional() throws Exception {
        // 독립 스키마와 DDL까지 롤백해 실행 DB의 작업·평가 자료를 변경하지 않는다.
        String schema = "job_test_" + java.util.UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE SCHEMA " + schema);
        jdbc.execute("SET LOCAL search_path TO " + schema + ", public");
        jdbc.execute("CREATE TABLE member(email varchar(254) PRIMARY KEY,is_active boolean DEFAULT true)");
        jdbc.execute("CREATE TABLE clone_assessments(id bigserial PRIMARY KEY)");
        jdbc.update("INSERT INTO member(email) VALUES('test@example.invalid')");
        var resource = new org.springframework.core.io.FileSystemResource("db/sql/analysis-jobs.sql");
        String migration = resource.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                .replace("BEGIN;", "").replace("COMMIT;", "");
        jdbc.execute(migration);
        org.junit.jupiter.api.Assertions.assertTrue(jobs.selectReady());
        Long id = jobs.insertJob("test@example.invalid", 1, 1, 0);
        jobs.insertAnalysisItem(id, 0, "{\"turns\":[]}");
        jobs.insertAssessmentItem(id, 0, "{\"profile\":{\"version\":1}}");
        var oldToken = java.util.UUID.randomUUID();
        var newToken = java.util.UUID.randomUUID();
        org.junit.jupiter.api.Assertions.assertEquals(1, jobs.updateClaimAnalysis(id, oldToken));
        org.junit.jupiter.api.Assertions.assertEquals(0, jobs.updateClaimAnalysis(id, newToken));
        jdbc.update("UPDATE analysis_jobs SET analysis_until=now()-interval '1 second' WHERE id=?", id);
        sql.clearCache();
        org.junit.jupiter.api.Assertions.assertEquals(1, jobs.updateClaimAnalysis(id, newToken));
        jobs.updateRelease(id, oldToken);
        org.junit.jupiter.api.Assertions.assertEquals(newToken, jobs.selectJobForUpdate(id).get("analysis_token"));
        org.junit.jupiter.api.Assertions.assertNull(jobs.selectJob(id, "other@example.invalid"));
        var analysisItem = jobs.selectAllAnalysisItems(id).get(0);
        Long analysisId = ((Number) analysisItem.get("id")).longValue();
        jobs.updateAnalysisResult(analysisId, "{\"observations\":[]}");
        jobs.updateAnalysisStatus(analysisId, "completed", null);
        var evaluationItem = jobs.selectAllAssessmentItems(id).get(0);
        Long evaluationId = ((Number) evaluationItem.get("id")).longValue();
        jobs.updateAssessmentStatus(evaluationId, "failed", "simulated_failure");
        jobs.updateFailed(id);
        org.junit.jupiter.api.Assertions.assertEquals(0, jobs.updateCompleted(id));
        jobs.updateResume(id);
        org.junit.jupiter.api.Assertions.assertTrue(jobs.selectAllAnalysisItems(id).isEmpty());
        org.junit.jupiter.api.Assertions.assertEquals("pending", jobs.selectAllAssessmentItems(id).get(0).get("status"));
        jobs.updateAssessmentStatus(evaluationId, "completed", null);
        jdbc.update("INSERT INTO clone_assessments(assessment_item_id) VALUES(?)", evaluationId);
        org.junit.jupiter.api.Assertions.assertNotNull(jobs.selectAssessmentId(evaluationId));
        org.junit.jupiter.api.Assertions.assertEquals(1, jobs.updateCompleted(id));
        org.junit.jupiter.api.Assertions.assertEquals(0, jobs.updateCompleted(id));
        org.junit.jupiter.api.Assertions.assertNull(jobs.selectActive("test@example.invalid"));
        org.junit.jupiter.api.Assertions.assertEquals("completed", jobs.selectLatest("test@example.invalid").get("status"));
    }

	@Test
	void contextLoads() {
	}

}
