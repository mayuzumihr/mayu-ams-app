package net.mayuzumi.ams.bulk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.csvjob.CsvAdmission;
import net.mayuzumi.ams.csvjob.CsvProgress;
import net.mayuzumi.ams.csvjob.CsvRun;
import net.mayuzumi.ams.tenant.TestLogin;

/** ファイル操作の出席の一括ダウンロード【学生ごと】（条件に合う学生の、見られる講義の、入力してある出席の行。2026-12-07） */
class BulkStudentDownloadIntegrationTest extends IntegrationTestBase {

    private static final String BASE = "/bulk/attendances/download/students";
    private static final String HEADER = "講義コード,実施日,時限,学籍番号,出席区分";

    @Autowired
    BulkAttendanceRepository repository;

    // 講義ごとのテストと同じ出席：L000000001（tch の担当）に 3 行、L000000002（担当なし）に S00000001 の 1 行。OTHER にも 1 行。
    // 学生の属性は S00000001 だけ 蒲田 K・情報処理科 D1
    @BeforeEach
    void data() {
        jdbc.sql("INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on)"
                + " VALUES ('NEEC', 'S00000001', 'L000000002', 2026, '2026-10-01')").update();
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                  ('NEEC', 'L000000001', '2026-10-05', 1), ('NEEC', 'L000000001', '2026-10-12', 2),
                  ('NEEC', 'L000000002', '2026-10-06', 1), ('OTHER', 'LX00000001', '2026-10-05', 1)
                """).update();
        jdbc.sql("""
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code) VALUES
                  ('NEEC', 'L000000001', '2026-10-12', 2, 'S00000001', '001'),
                  ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000002', '002'),
                  ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000001', '001'),
                  ('NEEC', 'L000000002', '2026-10-06', 1, 'S00000001', '002'),
                  ('OTHER', 'LX00000001', '2026-10-05', 1, 'SX0000001', '901')
                """).update();
        jdbc.sql("UPDATE t_student_attributes SET attr_01 = 'K', attr_02 = 'D1'"
                + " WHERE tenant_code = 'NEEC' AND student_code = 'S00000001'").update();
    }

    private String csv(String userId, String query) throws Exception {
        return getAs(userId, BASE + "/csv" + query).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attendances-bulk-students_")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void rowsInStudentOrderWithinViewableLectures() throws Exception {
        // すべての講義を見られる立場は、別のテナントの行を入れずに全部。並びは学籍番号・講義コード・実施日・時限
        getAs("stf", BASE + "?run=1").andExpect(status().isOk())
                .andExpect(content().string(containsString("<h1>出席の一括ダウンロード【学生ごと】</h1>")))
                .andExpect(content().string(containsString("4 行（学生 2 人）")))
                .andExpect(content().string(containsString("data-csv-download")));
        assertThat(csv("stf", "")).isEqualTo("﻿" + HEADER + "\r\n"
                + "L000000001,2026-10-05,1,S00000001,001\r\n"
                + "L000000001,2026-10-12,2,S00000001,001\r\n"
                + "L000000002,2026-10-06,1,S00000001,002\r\n"
                + "L000000001,2026-10-05,1,S00000002,002\r\n");
        // 一般教員（レベル 5）は、担当の講義の履修者の、担当の講義の出席だけ
        getAs("tch", BASE + "?run=1").andExpect(content().string(containsString("3 行（学生 2 人）")))
                .andExpect(content().string(containsString("担当している講義（出席を変更できる講義）の履修者の、その講義の出席だけ")));
        assertThat(csv("tch", "")).doesNotContain("L000000002");
        assertThat(csv("tch", "").lines().count()).isEqualTo(4);
        // 条件：学生の属性・キーワード（学籍番号・フリガナ）・期間
        assertThat(csv("stf", "?attr_01=k").lines().count()).isEqualTo(4);
        assertThat(csv("stf", "?attr_01=K&attr_02=D2").lines().count()).isEqualTo(1);
        assertThat(csv("stf", "?q=s00000002").lines().count()).isEqualTo(2);
        assertThat(csv("stf", "?q=はなこ").lines().count()).isEqualTo(2);
        assertThat(csv("stf", "?from=2026-10-06&to=2026-10-12").lines().count()).isEqualTo(3);
        // そのまま一括アップロードできる（アップロードは行の順を問わない）
        postAs("tch", "/bulk/attendances/upload/register", "csv", csv("tch", "").substring(1)).andExpect(status().isOk())
                .andExpect(content().string(containsString("1 件の講義の出席を登録しました。")));
    }

    @Test
    void chunksDoNotSkipOrRepeatRows() {
        // 区切りの大きさがどれでも（1 人の学生の途中で切れても、何人かが 1 つの区切りに入っても）、行が重ならず抜けない
        BulkDownloadCondition all = new BulkDownloadCondition("", Map.of(), null, null, null);
        for (int size = 1; size <= 5; size++) {
            assertThat(read(all, size)).as("区切り %d 行", size).containsExactly(
                    "S00000001/L000000001/2026-10-05/1", "S00000001/L000000001/2026-10-12/2",
                    "S00000001/L000000002/2026-10-06/1", "S00000002/L000000001/2026-10-05/1");
        }
        BulkDownloadCondition own = new BulkDownloadCondition("", Map.of(), LocalDate.of(2026, 10, 5),
                LocalDate.of(2026, 10, 6), "tch");
        for (int size = 1; size <= 3; size++) {
            assertThat(read(own, size)).as("担当・期間・区切り %d 行", size).containsExactly(
                    "S00000001/L000000001/2026-10-05/1", "S00000002/L000000001/2026-10-05/1");
        }
    }

    private List<String> read(BulkDownloadCondition condition, int size) {
        List<String> rows = new ArrayList<>();
        assertThat(repository.forEachAlone(TestLogin.tenant("NEEC"), "stf", BulkDownload.STUDENTS, condition, CsvProgress.fixed(size),
                total -> CsvAdmission.Room.OK,
                r -> rows.add(r.studentCode() + "/" + r.lectureCode() + "/" + r.lectureDate() + "/" + r.periodNo())))
                .isEqualTo(CsvRun.DONE);
        return rows;
    }

    @Test
    void requiredStudentAttributesAndPermissions() throws Exception {
        // 役割の「一括ダウンロード【学生ごと】の属性レベル」で必ず選ぶ学生の属性（テストの学生の属性は attr_no 1 学校・2 学科）。
        // 【講義ごと】の値は効かない
        jdbc.sql("UPDATE t_user_roles SET required_attr_level_bulk_download = 10 WHERE tenant_code = 'NEEC' AND role_code = 'TEACHER'")
                .update();
        getAs("tch", BASE + "?run=1").andExpect(content().string(containsString("3 行（学生 2 人）")));
        jdbc.sql("UPDATE t_user_roles SET required_attr_level_bulk_download = 0, required_attr_level_bulk_download_students = 1"
                + " WHERE tenant_code = 'NEEC' AND role_code = 'TEACHER'").update();
        getAs("tch", BASE).andExpect(content().string(containsString("<span>学校（必須）</span>")))
                .andExpect(content().string(not(containsString("学科（必須）"))));
        getAs("tch", BASE + "?run=1").andExpect(content().string(containsString("学校を選んでください。")));
        getAs("tch", BASE + "/csv").andExpect(status().isBadRequest());
        assertThat(csv("tch", "?attr_01=K").lines().count()).isEqualTo(3);
        // 講義ごとの画面には効かない
        getAs("tch", "/bulk/attendances/download?run=1").andExpect(content().string(containsString("3 行（講義 1 件）")));
        // 期間の日付の形
        getAs("stf", BASE + "?run=1&from=2026/10/01").andExpect(content().string(containsString("期間の日付は")));

        // 権限レベル 6 は 403
        jdbc.sql("INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, assignable_as_instructor,"
                + " display_order) VALUES ('NEEC', 'READER', '参照', 6, TRUE, 6)").update();
        jdbc.sql("INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name)"
                + " VALUES ('NEEC', 'rd', 'READER', '参照', '六郎')").update();
        getAs("rd", BASE).andExpect(status().isForbidden());
        getAs("rd", BASE + "/csv").andExpect(status().isForbidden());
    }
}
