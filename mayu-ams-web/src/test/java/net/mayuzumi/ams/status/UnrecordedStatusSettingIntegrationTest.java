package net.mayuzumi.ams.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;

/**
 * 未入力の出席区分を、テナントの設定（{@code t_tenants.unrecorded_status_code}）で決めること。
 *
 * <p>NEEC の未入力を 000 から N00 に変え、000 の行は消す（000 をどこかで使えば、出席の外部キーで失敗する）。
 * 出席の初期値・入力済みの判定・出席率・リストの赤字・設定の画面の決まりが、どれも N00 で動くことを確かめる。
 */
class UnrecordedStatusSettingIntegrationTest extends IntegrationTestBase {

    private static final String L1 = "/lectures/L000000001";
    private static final String STATUSES = "/settings/attendance-statuses";

    @BeforeEach
    void switchUnrecordedCode() {
        jdbc.sql("""
                INSERT INTO t_attendance_statuses
                  (tenant_code, status_code, status_name, counts_as_attended, counts_as_required, counts_as_unrecorded, display_order)
                VALUES ('NEEC', 'N00', '未記入', FALSE, FALSE, TRUE, 0)
                """).update();
        jdbc.sql("UPDATE t_tenants SET unrecorded_status_code = 'N00' WHERE tenant_code = 'NEEC'").update();
        jdbc.sql("DELETE FROM t_attendance_statuses WHERE tenant_code = 'NEEC' AND status_code = '000'").update();
        // 履修者の追加のため、S00000003 を L000000001（蒲田・情報処理科）と合う属性にしておく
        jdbc.sql("""
                INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
                  ('NEEC', 'S00000003', 2026, 'K', 'D1')
                ON DUPLICATE KEY UPDATE attr_01 = VALUES(attr_01), attr_02 = VALUES(attr_02)
                """).update();
    }

    private int rows(String statusCode) {
        return count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'NEEC' AND status_code = ?", statusCode);
    }

    @Test
    void periodsAndStudentsAreAddedWithTheTenantsUnrecordedCode() throws Exception {
        // 時限を追加すると、履修者 2 名の出席を N00 で作る
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1")
                .andExpect(flash().attribute("message", "2026-10-05 1 限 を追加しました。"));
        assertThat(rows("N00")).isEqualTo(2);
        // 履修者を足すと、その学生の出席も N00 で作る
        postAs("tch", L1 + "/students", "studentCodes", "S00000003");
        assertThat(rows("N00")).isEqualTo(3);
        // 入力済みの人数は N00 以外で数える
        getAs("tch", L1).andExpect(content().string(containsString("0 / 3 名")));
        // N00 のままなら履修者を削除できる（入力済みではない）
        postAs("tch", L1 + "/periods/2026-10-05/1", "status_S00000001", "001", "status_S00000002", "N00",
                "status_S00000003", "N00");
        getAs("tch", L1).andExpect(content().string(containsString("1 / 3 名")));
    }

    @Test
    void cellsWithoutRowsShowAndKeepTheTenantsUnrecordedCode() throws Exception {
        // 出席の行がない時限：画面には N00 を出し、N00 のまま保存しても行は作らない
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)"
                + " VALUES ('NEEC', 'L000000001', '2026-10-08', 1)").update();
        getAs("tch", L1 + "/periods/2026-10-08/1").andExpect(status().isOk())
                .andExpect(content().string(containsString("<option value=\"N00\" selected=\"selected\">未記入</option>")));
        postAs("tch", L1 + "/attendances", "a_2026-10-08_1_S00000001", "N00", "a_2026-10-08_1_S00000002", "001");
        assertThat(rows("N00")).isZero();
        assertThat(rows("001")).isEqualTo(1);
        getAs("tch", L1 + "/attendances").andExpect(status().isOk())
                .andExpect(content().string(containsString("data-o=\"N00\"")));
    }

    @Test
    void ratesCountMissingRowsWithTheTenantsUnrecordedStatus() throws Exception {
        // 行のない 2 時限。S00000001 だけ 1 つ目を出席にする
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)"
                + " VALUES ('NEEC', 'L000000001', '2026-10-08', 1), ('NEEC', 'L000000001', '2026-10-08', 2)").update();
        postAs("tch", L1 + "/periods/2026-10-08/1", "status_S00000001", "001", "status_S00000002", "N00");
        // 未入力の区分 N00 を「出席すべき時限に数える」にすると、行のない時限も数える（どの画面でも同じ）
        jdbc.sql("UPDATE t_attendance_statuses SET counts_as_required = TRUE"
                + " WHERE tenant_code = 'NEEC' AND status_code = 'N00'").update();
        getAs("tch", L1).andExpect(content().string(containsString("1 / 2（50%）")))
                .andExpect(content().string(containsString("0 / 2（0%）")));
        getAs("stf", "/students/S00000001").andExpect(content().string(containsString("1 / 2（50%）")));
        String csv = getAs("stf", "/lists/student-lectures/csv").andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv.lines().filter(l -> l.startsWith("S00000001,") && l.contains(",L000000001,"))
                .findFirst().orElseThrow()).endsWith(",50");
        // リストの赤字は、未入力の区分 N00 の数に付ける
        getAs("mgr", "/lists/lectures-summary?run=1")
                .andExpect(content().string(containsString("<td class=\"num unrecorded\">3</td>")));
    }

    @Test
    void settingsProtectTheTenantsUnrecordedStatus() throws Exception {
        getAs("adm", STATUSES).andExpect(status().isOk())
                .andExpect(content().string(containsString("未入力（<span>N00</span>）は出席の初期値なので削除できません。")));
        // 削除できない（小文字でも）
        postAs("adm", STATUSES + "/selected/delete", "statusCodes", "n00");
        assertThat(count("SELECT COUNT(*) FROM t_attendance_statuses WHERE tenant_code = 'NEEC' AND status_code = 'N00'"))
                .isEqualTo(1);
        // 「未入力として数える」は外せない
        postAs("adm", STATUSES + "/N00", "statusName", "未記入X", "displayOrder", "0")
                .andExpect(flash().attribute("error", "未入力（N00）の「未入力として数える」は外せません。"));
        assertThat(jdbc.sql("SELECT status_name FROM t_attendance_statuses WHERE tenant_code = 'NEEC' AND status_code = 'N00'")
                .query(String.class).single()).isEqualTo("未記入");
        // 前の 000 と同じコードの区分を足しても、ただの区分（削除でき、フラグも外せる）
        postAs("adm", STATUSES, "statusCode", "000", "statusName", "旧未入力", "displayOrder", "9");
        postAs("adm", STATUSES + "/000", "statusName", "旧未入力", "displayOrder", "9")
                .andExpect(flash().attribute("message", "000 を変更しました。"));
        postAs("adm", STATUSES + "/selected/delete", "statusCodes", "000");
        assertThat(count("SELECT COUNT(*) FROM t_attendance_statuses WHERE tenant_code = 'NEEC' AND status_code = '000'"))
                .isZero();
    }
}
