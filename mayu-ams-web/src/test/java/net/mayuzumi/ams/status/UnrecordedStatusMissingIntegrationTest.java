package net.mayuzumi.ams.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/**
 * テナントの未入力の区分（{@code t_tenants.unrecorded_status_code}）が出席区分に登録されていないとき。
 *
 * <p>NEEC の未入力を 999（出席区分にない）にする。000 はふつうの区分として残る。
 * 未入力の行を作る操作は、書き込む前に止めて理由を出し（500 にしない）、DB を変えない。
 * 未入力の行を作らない操作（時限の変更・出席の保存）は、今までどおりできる。
 */
class UnrecordedStatusMissingIntegrationTest extends IntegrationTestBase {

    private static final String L1 = "/lectures/L000000001";
    private static final String MISSING = "未入力の出席区分（999）が出席区分に登録されていないため、";
    private static final String CONTACT = "。システム管理者に連絡してください。";

    // L000000001 の履修者は S00000001・S00000002。2026-10-05 1 限に S00000001 の行だけがある
    @BeforeEach
    void unregisteredUnrecordedCode() {
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)"
                + " VALUES ('NEEC', 'L000000001', '2026-10-05', 1), ('NEEC', 'L000000001', '2026-10-05', 2)").update();
        jdbc.sql("INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code)"
                + " VALUES ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000001', '001')").update();
        jdbc.sql("UPDATE t_tenants SET unrecorded_status_code = '999' WHERE tenant_code = 'NEEC'").update();
    }

    private int rowsOf(String table) {
        return count("SELECT COUNT(*) FROM " + table + " WHERE tenant_code = 'NEEC'");
    }

    @Test
    void addingPeriodsIsRefusedWithAReason() throws Exception {
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-06", "periodNo", "1", "periodCount", "2")
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("periodError", MISSING + "時限を追加していません" + CONTACT));
        assertThat(rowsOf("t_lecture_periods")).isEqualTo(2);
    }

    @Test
    void changingAPeriodStillWorksAndMovesTheRows() throws Exception {
        // 時限の変更は未入力の行を作らない（もとの行を移すだけ。行のなかった S00000002 は、移したあとも行がない）
        postAs("tch", L1 + "/periods/2026-10-05/1/edit", "newDate", "2026-10-07", "newPeriodNo", "3")
                .andExpect(flash().attribute("message", "2026-10-07 3 限 に変更しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'NEEC' AND lecture_date = '2026-10-07'"
                + " AND period_no = 3 AND student_code = 'S00000001' AND status_code = '001'")).isEqualTo(1);
        assertThat(rowsOf("t_attendances")).isEqualTo(1);
    }

    @Test
    void addingStudentsToALectureWithPeriodsIsRefused() throws Exception {
        jdbc.sql("""
                INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
                  ('NEEC', 'S00000003', 2026, 'K', 'D1')
                ON DUPLICATE KEY UPDATE attr_01 = VALUES(attr_01), attr_02 = VALUES(attr_02)
                """).update();
        int enrollments = rowsOf("t_enrollments");
        postAs("tch", L1 + "/students", "studentCodes", "S00000003")
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("studentErrors",
                        java.util.List.of(MISSING + "1 名も登録していません" + CONTACT)));
        assertThat(rowsOf("t_enrollments")).isEqualTo(enrollments);
    }

    @Test
    void attendanceCsvThatAddsPeriodsIsRefusedButOtherRowsCanBeSaved() throws Exception {
        String header = "講義コード,実施日,時限,学籍番号,出席区分\r\n";
        // 講義ごと：講義にない時限を含むと、確認の画面に進まない
        upload(L1 + "/attendances/upload", header + "L000000001,2026-10-09,1,S00000001,001\r\n")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(MISSING + "講義にない実施日・時限を追加できません" + CONTACT)));
        // 一括：同じ理由で、その講義は登録しない
        upload("/bulk/attendances/upload", header + "L000000001,2026-10-09,1,S00000001,001\r\n")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(MISSING + "講義にない実施日・時限を追加できません" + CONTACT)));
        assertThat(rowsOf("t_lecture_periods")).isEqualTo(2);
        // ある時限だけなら、今までどおり確認の画面に進む
        upload(L1 + "/attendances/upload", header + "L000000001,2026-10-05,2,S00000001,002\r\n")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("attendances/upload/register")));
    }

    @Test
    void copyIsRefusedButTheSheetIsSaved() throws Exception {
        postAs("tch", L1 + "/periods/2026-10-05/1/copy", "status_S00000001", "002", "targets", "2")
                .andExpect(flash().attribute("message", "出席を保存しました（1 名を変更）。"))
                .andExpect(flash().attribute("copyError", MISSING + "コピーはしていません" + CONTACT));
        assertThat(count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'NEEC' AND status_code = '002'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'NEEC' AND period_no = 2")).isZero();
    }

    @Test
    void attendanceScreensWarn() throws Exception {
        // 時限ごとの画面：行のない学生はプルダウンで正しく出せないので、保存したときのことも書く
        getAs("tch", L1 + "/periods/2026-10-05/1").andExpect(status().isOk())
                .andExpect(content().string(containsString(MISSING + "出席を入力していない学生の区分を正しく表示できません"
                        + CONTACT + "このまま保存すると、出席を入力していない学生は、表示されている区分で保存されます。")));
        // 講義・学生の出席の一覧（保存は変えたマスだけなので、警告だけ）
        String grid = MISSING + "出席を入力していないマスの区分を正しく表示できません" + CONTACT;
        getAs("tch", L1 + "/attendances").andExpect(status().isOk()).andExpect(content().string(containsString(grid)));
        getAs("tch", "/students/S00000001/attendances").andExpect(status().isOk())
                .andExpect(content().string(containsString(grid)));
        // 登録されていれば出さない
        jdbc.sql("UPDATE t_tenants SET unrecorded_status_code = '000' WHERE tenant_code = 'NEEC'").update();
        getAs("tch", L1 + "/attendances")
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("出席区分に登録されていない"))));
        getAs("tch", L1 + "/periods/2026-10-05/1")
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("出席区分に登録されていない"))));
    }

    @Test
    void settingsScreenWarnsUntilTheStatusIsAdded() throws Exception {
        String warning = "未入力の出席区分（999）が登録されていません。時限の追加など、未入力の出席を作る操作ができません。"
                + "コード 999 の出席区分を追加してください。";
        getAs("adm", "/settings/attendance-statuses").andExpect(content().string(containsString(warning)));
        // 999 を足すと警告は消え、時限も追加できる
        postAs("adm", "/settings/attendance-statuses", "statusCode", "999", "statusName", "未記入",
                "countsAsUnrecorded", "true", "displayOrder", "9");
        getAs("adm", "/settings/attendance-statuses")
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString(warning))));
        postAs("tch", L1 + "/periods", "lectureDate", "2026-10-06", "periodNo", "1")
                .andExpect(flash().attribute("message", "2026-10-06 1 限 を追加しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'NEEC' AND status_code = '999'"))
                .isEqualTo(2);
    }

    private ResultActions upload(String url, String text) throws Exception {
        return mvc.perform(multipart(url)
                .file(new MockMultipartFile("file", "a.csv", "text/csv", text.getBytes(StandardCharsets.UTF_8)))
                .with(TestLogin.as("NEEC", "tch")).with(csrf()));
    }
}
