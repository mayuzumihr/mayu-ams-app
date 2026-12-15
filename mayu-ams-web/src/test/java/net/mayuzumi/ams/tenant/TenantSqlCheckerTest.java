package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** TenantSqlChecker が、テナントの条件の書き忘れを見つけ、正しい SQL は通すこと */
class TenantSqlCheckerTest {

    private static void ok(String sql) {
        assertThat(TenantSqlChecker.problems(sql)).as(sql).isEmpty();
    }

    private static void ng(String sql) {
        assertThat(TenantSqlChecker.problems(sql)).as(sql).isNotEmpty();
    }

    @Test
    void sharedTablesAreReadFromDdl() {
        assertThat(TenantSqlChecker.sharedTables())
                .contains("t_tenant_idp_types")
                .doesNotContain("t_tenants", "t_lectures", "t_users");
    }

    @Test
    void simpleSelect() {
        ok("SELECT lecture_code FROM t_lectures WHERE tenant_code = :tenant");
        ok("SELECT l.lecture_code FROM t_lectures l WHERE l.tenant_code = :tenant AND l.lecture_code = :code");
        ng("SELECT lecture_code FROM t_lectures WHERE lecture_code = :tenant");
        ng("SELECT lecture_code FROM t_lectures WHERE tenant_code = :tenantCode");
    }

    @Test
    void lockingRead() {
        ok("SELECT user_id FROM t_lecture_instructors WHERE tenant_code = :tenant AND lecture_code = :code ORDER BY user_id FOR SHARE");
        ng("SELECT user_id FROM t_lecture_instructors WHERE lecture_code = :code FOR SHARE");
    }

    @Test
    void orDoesNotRestrict() {
        ng("SELECT l.lecture_code FROM t_lectures l WHERE l.tenant_code = :tenant OR l.lecture_code = 'X'");
        ok("SELECT l.lecture_code FROM t_lectures l WHERE l.tenant_code = :tenant AND (l.lecture_code = 'X' OR l.lecture_code = 'Y')");
    }

    @Test
    void joinNeedsTenantCondition() {
        ok("""
                SELECT e.student_code FROM t_enrollments e
                  JOIN t_students s ON s.tenant_code = e.tenant_code AND s.student_code = e.student_code
                 WHERE e.tenant_code = :tenant
                """);
        // JOIN の ON に tenant_code がない
        ng("""
                SELECT e.student_code FROM t_enrollments e
                  JOIN t_students s ON s.student_code = e.student_code
                 WHERE e.tenant_code = :tenant
                """);
        ok("""
                SELECT e.student_code FROM t_enrollments e
                  JOIN t_students s USING (tenant_code, student_code)
                 WHERE e.tenant_code = :tenant
                """);
    }

    @Test
    void leftJoinOnDoesNotRestrictLeftTable() {
        ok("""
                SELECT l.lecture_code FROM t_lectures l
                  LEFT JOIN t_lecture_attributes la ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code
                 WHERE l.tenant_code = :tenant
                """);
        // LEFT JOIN の ON に :tenant があっても、左の表は絞られない
        ng("""
                SELECT l.lecture_code FROM t_lectures l
                  LEFT JOIN t_lecture_attributes la ON la.tenant_code = :tenant AND l.tenant_code = :tenant
                """);
    }

    @Test
    void sharedTableNeedsNoTenant() {
        ok("""
                SELECT i.idp_code FROM t_tenant_idps i
                  JOIN t_tenant_idp_types t ON t.idp_type = i.idp_type
                 WHERE i.tenant_code = :tenant
                """);
    }

    @Test
    void subqueries() {
        ok("""
                SELECT s.student_code FROM t_students s
                 WHERE s.tenant_code = :tenant
                   AND EXISTS (SELECT 1 FROM t_enrollments e WHERE e.tenant_code = s.tenant_code AND e.student_code = s.student_code)
                """);
        // サブクエリーの表に tenant_code の条件がない
        ng("""
                SELECT s.student_code FROM t_students s
                 WHERE s.tenant_code = :tenant
                   AND EXISTS (SELECT 1 FROM t_enrollments e WHERE e.student_code = s.student_code)
                """);
        ng("""
                SELECT s.student_code FROM t_students s
                 WHERE s.tenant_code = :tenant
                   AND s.student_code IN (SELECT e.student_code FROM t_enrollments e WHERE e.lecture_code = :code)
                """);
        // サブクエリーの中の条件は、外の表を絞らない
        ng("""
                SELECT s.student_code FROM t_students s
                 WHERE NOT EXISTS (SELECT 1 FROM t_enrollments e WHERE e.tenant_code = :tenant AND e.tenant_code = s.tenant_code)
                """);
    }

    @Test
    void derivedTablesAndUnion() {
        ok("""
                SELECT x.value_code, COUNT(*) FROM (
                  SELECT attr_01 AS value_code FROM t_lecture_attributes WHERE tenant_code = :tenant
                  UNION ALL SELECT value_code FROM t_attribute_nodes WHERE tenant_code = :tenant) x
                 GROUP BY x.value_code
                """);
        ng("""
                SELECT x.value_code FROM (
                  SELECT attr_01 AS value_code FROM t_lecture_attributes WHERE tenant_code = :tenant
                  UNION ALL SELECT value_code FROM t_attribute_nodes) x
                """);
    }

    @Test
    void updateAndDelete() {
        ok("UPDATE t_lectures SET lecture_name = :name WHERE tenant_code = :tenant AND lecture_code = :code");
        ng("UPDATE t_lectures SET lecture_name = :name WHERE lecture_code = :code AND :tenant IS NOT NULL");
        ng("UPDATE t_lectures SET tenant_code = 'OTHER' WHERE tenant_code = :tenant");
        ok("DELETE FROM t_enrollments WHERE tenant_code = :tenant AND lecture_code = :code");
        ng("DELETE FROM t_enrollments WHERE lecture_code = :code OR tenant_code = :tenant");
    }

    @Test
    void insert() {
        ok("INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name) VALUES (:tenant, :code, :name)");
        ok("INSERT INTO t_enrollments (tenant_code, student_code, lecture_code) VALUES (:tenant, 'A', 'L'), (:tenant, 'B', 'L')");
        ng("INSERT INTO t_enrollments (tenant_code, student_code, lecture_code) VALUES (:tenant, 'A', 'L'), ('OTHER', 'B', 'L')");
        ng("INSERT INTO t_lectures (lecture_code, lecture_name) VALUES (:code, :tenant)");
        ok("""
                INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, enrolled_on)
                SELECT s.tenant_code, s.student_code, :code, CURDATE() FROM t_students s
                 WHERE s.tenant_code = :tenant AND s.student_code IN (:codes)
                """);
        ng("""
                INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, enrolled_on)
                SELECT :tenant, s.student_code, :code, CURDATE() FROM t_students s
                 WHERE s.student_code IN (:codes)
                """);
        ok("""
                INSERT INTO t_lecture_attributes (tenant_code, lecture_code, attr_01) VALUES (:tenant, :code, :a1)
                ON DUPLICATE KEY UPDATE attr_01 = VALUES(attr_01)
                """);
        ng("""
                INSERT INTO t_lecture_attributes (tenant_code, lecture_code, attr_01) VALUES (:tenant, :code, :a1)
                ON DUPLICATE KEY UPDATE tenant_code = 'OTHER'
                """);
    }
}
