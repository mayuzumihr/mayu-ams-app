package net.mayuzumi.ams.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/** 学生の詳細から使う出席の CSV ファイル（アップロード・出席データのダウンロード・テンプレート。2026-12-08） */
class StudentAttendanceCsvIntegrationTest extends IntegrationTestBase {

    private static final String S1 = "/students/S00000001";
    private static final String BASE = S1 + "/attendances/upload";
    private static final String HEADER = "講義コード,実施日,時限,学籍番号,出席区分";

    // L000000001（tch の担当。履修者 S00000001・S00000002）と L000000002（担当なし。S00000001 を履修させる）に 2026-10-05 1 限。
    // rd はレベル 6（L000000001 の担当）
    @BeforeEach
    void data() {
        jdbc.sql("INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on)"
                + " VALUES ('NEEC', 'S00000001', 'L000000002', 2026, '2026-10-01')").update();
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES"
                + " ('NEEC', 'L000000001', '2026-10-05', 1), ('NEEC', 'L000000002', '2026-10-05', 1)").update();
        jdbc.sql("INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code) VALUES"
                + " ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000001', '002'),"
                + " ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000002', '002'),"
                + " ('NEEC', 'L000000002', '2026-10-05', 1, 'S00000001', '001')").update();
        jdbc.sql("INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, assignable_as_instructor, display_order)"
                + " VALUES ('NEEC', 'READER', '参照だけの教員', 6, TRUE, 6)").update();
        jdbc.sql("INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name)"
                + " VALUES ('NEEC', 'rd', 'READER', '参照', '六郎')").update();
        jdbc.sql("INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id) VALUES ('NEEC', 'L000000001', 'rd')")
                .update();
    }

    private ResultActions upload(String userId, String text) throws Exception {
        return mvc.perform(multipart(BASE)
                .file(new MockMultipartFile("file", "a.csv", "text/csv", text.getBytes(StandardCharsets.UTF_8)))
                .with(TestLogin.as("NEEC", userId)).with(csrf()));
    }

    private String statusOf(String lecture, String student, String date, int period) {
        return jdbc.sql("SELECT status_code FROM t_attendances WHERE tenant_code = 'NEEC' AND lecture_code = ?"
                + " AND student_code = ? AND lecture_date = ? AND period_no = ?")
                .param(lecture).param(student).param(date).param(period)
                .query(String.class).optional().orElse(null);
    }

    @Test
    void detailShowsTheThreeLinksOnlyToThoseWhoCanEditAttendance() throws Exception {
        getAs("tch", S1).andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/students/S00000001/attendances/upload\"")))
                .andExpect(content().string(containsString("href=\"/students/S00000001/attendances/csv\"")))
                .andExpect(content().string(containsString("href=\"/students/S00000001/attendances/upload/template\"")));
        // レベル 6 にはリンクを出さず、送っても 403
        getAs("rd", S1).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/attendances/upload"))))
                .andExpect(content().string(not(containsString("/attendances/csv"))));
        getAs("rd", BASE).andExpect(status().isForbidden());
        getAs("rd", S1 + "/attendances/csv").andExpect(status().isForbidden());
        getAs("rd", BASE + "/template").andExpect(status().isForbidden());
        postAs("rd", BASE + "/register", "csv", HEADER + "\nL000000001,2026-10-05,1,S00000001,001\n")
                .andExpect(status().isForbidden());
        // 見られない学生（tch の担当の講義の履修者でない）は 404
        getAs("tch", "/students/S00000003/attendances/upload").andExpect(status().isNotFound());
        getAs("tch", "/students/S00000003/attendances/csv").andExpect(status().isNotFound());
        assertThat(statusOf("L000000001", "S00000001", "2026-10-05", 1)).isEqualTo("002");
    }

    @Test
    void uploadAcceptsOnlyThisStudentAndExistingPeriods() throws Exception {
        // L000000001：この学生の 1 行は登録できる。ほかの学生の行・講義にない時限の行・担当でない講義はエラー
        String ok = HEADER + "\r\nl000000001,2026-10-05,1,s00000001,001\r\n";
        getAs("tch", BASE).andExpect(status().isOk())
                .andExpect(content().string(containsString("学生「")))
                .andExpect(content().string(containsString("href=\"/students/S00000001\"")))
                .andExpect(content().string(containsString("action=\"/students/S00000001/attendances/upload\"")))
                // 選択肢のコード（出席区分）を下に出す。ファイル操作の一括アップロードの画面には出さない
                .andExpect(content().string(containsString("<h2>選択肢のコード</h2>")))
                .andExpect(content().string(containsString("<summary>出席区分</summary>")))
                // 実施日・時限は追加しないので、追加するとは書かない
                .andExpect(content().string(containsString("講義にない実施日・時限の行は、エラーになります。")))
                .andExpect(content().string(not(containsString("登録のときに追加"))));
        getAs("tch", "/bulk/attendances/upload").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("選択肢のコード"))))
                .andExpect(content().string(containsString("講義にない実施日・時限は、登録のときに追加します。")));
        upload("tch", ok).andExpect(status().isOk())
                .andExpect(content().string(containsString("登録できる講義は 1 件")))
                .andExpect(content().string(containsString(
                        "enctype=\"multipart/form-data\" action=\"/students/S00000001/attendances/upload/register\"")));
        assertThat(statusOf("L000000001", "S00000001", "2026-10-05", 1)).isEqualTo("002");

        upload("tch", HEADER + "\n"
                + "L000000001,2026-10-05,1,S00000001,001\n"
                + "L000000001,2026-10-05,1,S00000002,001\n").andExpect(status().isOk())
                .andExpect(content().string(containsString("3 行目：学籍番号は、この学生の S00000001 だけを書いてください。")))
                .andExpect(content().string(containsString("登録できる講義は 0 件")));
        upload("tch", HEADER + "\nL000000001,2026-10-08,2,S00000001,001\n").andExpect(status().isOk())
                .andExpect(content().string(containsString(
                        "2 行目：2026-10-08 2 限 は、この講義の実施日・時限にありません（学生の詳細からは実施日・時限を追加できません。")));
        upload("tch", HEADER + "\nL000000002,2026-10-05,1,S00000001,001\n").andExpect(status().isOk())
                .andExpect(content().string(containsString("講義コード「L000000002」の講義は、見つからないか、出席を変更できません。")));

        // 登録：エラーのない講義だけ。ほかの学生・講義にない時限は変わらない
        String result = postAs("tch", BASE + "/register", "csv", ok + "L000000001,2026-10-08,2,S00000001,001\r\n"
                + "L000000002,2026-10-05,1,S00000001,002\r\n").andExpect(status().isOk())
                .andExpect(content().string(containsString("0 件の講義の出席を登録しました。")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result).contains("action=\"/students/S00000001/attendances/upload/errors\"");
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods WHERE tenant_code = 'NEEC' AND lecture_date = '2026-10-08'"))
                .isZero();
        postAs("tch", BASE + "/register", "csv", ok).andExpect(status().isOk())
                .andExpect(content().string(containsString("1 件の講義の出席を登録しました。")))
                // 学生の詳細からの結果の画面は、今までどおり学生の詳細に戻る
                .andExpect(content().string(containsString("<a href=\"/students/S00000001\">← ")))
                .andExpect(content().string(containsString("<span>登録完了</span>")));
        assertThat(statusOf("L000000001", "S00000001", "2026-10-05", 1)).isEqualTo("001");
        assertThat(statusOf("L000000001", "S00000002", "2026-10-05", 1)).isEqualTo("002");
        assertThat(statusOf("L000000002", "S00000001", "2026-10-05", 1)).isEqualTo("001");

        // エラーの行の CSV は一括と同じ形で返す
        postAs("tch", BASE + "/errors", "errors", HEADER + ",エラーの理由\nL000000002,2026-10-05,1,S00000001,001,理由\n")
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attendances-S00000001-errors_")));
    }

    @Test
    void downloadHasThisStudentsVisibleLecturesAndTemplateHasThisStudent() throws Exception {
        // 一般教員（レベル 5）は担当の講義だけ、事務職員はすべての講義
        String tch = getAs("tch", S1 + "/attendances/csv").andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attendances-student-S00000001_")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(tch).isEqualTo("﻿" + HEADER + "\r\nL000000001,2026-10-05,1,S00000001,002\r\n");
        String stf = getAs("stf", S1 + "/attendances/csv").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(stf).isEqualTo("﻿" + HEADER + "\r\nL000000001,2026-10-05,1,S00000001,002\r\n"
                + "L000000002,2026-10-05,1,S00000001,001\r\n");
        // ダウンロードしたファイルは、そのままアップロードできる（事務職員は 2 講義とも）
        upload("stf", stf.substring(1)).andExpect(status().isOk())
                .andExpect(content().string(containsString("登録できる講義は 2 件")));

        String template = getAs("tch", BASE + "/template").andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attendances-student-S00000001-template.csv")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(template).startsWith("﻿" + HEADER).contains(",S00000001,001");
    }
}
