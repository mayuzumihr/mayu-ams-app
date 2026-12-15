package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

import net.mayuzumi.ams.IntegrationTestBase;

/** 立場（t_user_roles）の名前と、立場でできることを、テナントごとに DB から読む */
class RoleIntegrationTest extends IntegrationTestBase {

    private void updateRole(String sql) {
        jdbc.sql(sql).update();
    }

    @Test
    void roleNamesComeFromDatabase() throws Exception {
        getAs("adm", "/").andExpect(content().string(containsString("システム管理者")));
        updateRole("UPDATE t_user_roles SET role_name = '管理の担当' WHERE tenant_code = 'NEEC' AND role_code = 'ADMIN'");
        getAs("adm", "/").andExpect(content().string(containsString("管理の担当")));
        getAs("adm", "/users").andExpect(content().string(containsString("管理の担当")));

        // 別のテナントは、そのテナントの立場の名前と選択肢になる
        mvc.perform(get("/").with(TestLogin.as("OTHER", "oadm")))
                .andExpect(content().string(containsString("他校の管理者")));
        mvc.perform(get("/users/new").with(TestLogin.as("OTHER", "oadm")))
                .andExpect(content().string(containsString("他校の職員")))
                .andExpect(content().string(not(containsString("教員"))));
    }

    @Test
    void otherTenantRoleCannotBeUsed() throws Exception {
        // OTHER には TEACHER の立場がないので、選んでも登録しない
        mvc.perform(post("/users").with(TestLogin.as("OTHER", "oadm")).with(csrf())
                .param("userId", "x1").param("role", "TEACHER").param("familyName", "a").param("givenName", "b"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("役割を選んでください")));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'x1'")).isZero();
    }

    @Test
    void permissionsComeFromDatabase() throws Exception {
        getAs("stf", "/students").andExpect(status().isOk());
        getAs("stf", "/lectures/L000000002").andExpect(status().isOk());

        // 事務職員を「担当の講義だけ」（一般教員と同じ）にすると、講義・学生の登録と担当以外の講義・学生は扱えない。
        // 学生の一覧は開けるが、担当の講義がないので 0 件
        updateRole("""
                UPDATE t_user_roles SET permission_level = 5
                 WHERE tenant_code = 'NEEC' AND role_code = 'STAFF'
                """);
        getAs("stf", "/students").andExpect(status().isOk()).andExpect(content().string(containsString("0 件")));
        getAs("stf", "/students/S00000001").andExpect(status().isNotFound());
        getAs("stf", "/students/new").andExpect(status().isForbidden());
        getAs("stf", "/lectures/L000000002").andExpect(status().isNotFound());

        // 一般教員に設定を扱わせる
        getAs("tch", "/users").andExpect(status().isForbidden());
        updateRole("""
                UPDATE t_user_roles SET permission_level = 1
                 WHERE tenant_code = 'NEEC' AND role_code = 'TEACHER'
                """);
        getAs("tch", "/users").andExpect(status().isOk());
    }

    @Test
    void levelOutsideOneToSixIsRejectedByDatabase() {
        // 権限レベルは 1〜6 だけ（chk_user_roles_level）
        assertThatThrownBy(() -> updateRole("""
                UPDATE t_user_roles SET permission_level = 0 WHERE tenant_code = 'NEEC' AND role_code = 'ADMIN'
                """)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> updateRole("""
                UPDATE t_user_roles SET permission_level = 7 WHERE tenant_code = 'NEEC' AND role_code = 'STAFF'
                """)).isInstanceOf(DataAccessException.class);
    }

    @Test
    void instructorDependsOnRole() throws Exception {
        String sql = "SELECT COUNT(*) FROM t_lecture_instructors WHERE lecture_code = 'L000000001' AND user_id = 'stf'";
        getAs("adm", "/lectures/L000000001?iq=stf").andExpect(content().string(not(containsString("name=\"userIds\" value=\"stf\""))));
        postAs("adm", "/lectures/L000000001/instructors", "userIds", "stf");
        assertThat(count(sql)).isZero();

        updateRole("UPDATE t_user_roles SET assignable_as_instructor = TRUE WHERE tenant_code = 'NEEC' AND role_code = 'STAFF'");
        getAs("adm", "/lectures/L000000001?iq=stf").andExpect(content().string(containsString("name=\"userIds\" value=\"stf\"")));
        postAs("adm", "/lectures/L000000001/instructors", "userIds", "stf");
        assertThat(count(sql)).isEqualTo(1);
    }

    @Test
    void unknownTenantIsRejectedWithoutDirectTenantKey() {
        // t_users・t_attribute_nodes は t_tenants への外部キーを持たないが、
        // 立場・選択肢への外部キー（先頭が tenant_code）で、ないテナントや別のテナントの行を拒否する
        assertThatThrownBy(() -> updateRole("""
                INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name)
                VALUES ('NOPE', 'x1', 'ADMIN', 'a', 'b')
                """)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> updateRole("""
                INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name)
                VALUES ('OTHER', 'x1', 'TEACHER', 'a', 'b')
                """)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> updateRole("""
                INSERT INTO t_attribute_nodes (tenant_code, node_code, parent_node_code, value_code, display_order)
                VALUES ('OTHER', 'K', NULL, 'K', 1)
                """)).isInstanceOf(DataAccessException.class);
    }
}
