package net.mayuzumi.ams.lecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/**
 * 見るだけの講義（権限レベル 4 の担当以外の講義、レベル 6 の担当の講義）。
 * 画面は 200 で入力欄・ボタンを出さず、送ると 403。見られない講義は今までどおり 404。
 * 出席データのダウンロードは、レベル 4 なら見るだけの講義でもできる（レベル 6 は 403。2026-12-04）。
 * 講義担当の名前には、担当の講義の出席を変えられない人（レベル 6）に「（参照のみ）」を付ける。
 */
class ReadOnlyAccessIntegrationTest extends IntegrationTestBase {

    private static final String L1 = "/lectures/L000000001";
    private static final String L2 = "/lectures/L000000002";
    private static final String P1 = L1 + "/periods/2026-10-05/1";
    private static final String P2 = L2 + "/periods/2026-10-05/1";

    // vw：レベル 4（L000000002 の担当）、rd：レベル 6（L000000001 の担当）。どちらも講義担当にできる役割
    @BeforeEach
    void readOnlyUsers() throws Exception {
        jdbc.sql("""
                INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, assignable_as_instructor, display_order) VALUES
                  ('NEEC', 'VIEWER', '参照できる教員', 4, TRUE, 5),
                  ('NEEC', 'READER', '参照だけの教員', 6, TRUE, 6)
                """).update();
        jdbc.sql("""
                INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name) VALUES
                  ('NEEC', 'vw', 'VIEWER', '閲覧', '四郎'),
                  ('NEEC', 'rd', 'READER', '参照', '六郎')
                """).update();
        jdbc.sql("""
                INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id) VALUES
                  ('NEEC', 'L000000002', 'vw'),
                  ('NEEC', 'L000000001', 'rd')
                """).update();
        jdbc.sql("""
                INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on) VALUES
                  ('NEEC', 'S00000001', 'L000000002', 2026, '2026-10-01')
                """).update();
        postAs("adm", L1 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1");
        postAs("adm", L2 + "/periods", "lectureDate", "2026-10-05", "periodNo", "1");
    }

    // 出席の CSV（S00000001 を 002 にする 1 行）
    private static final String CSV = "講義コード,実施日,時限,学籍番号,出席区分\r\n"
            + "L000000001,2026-10-05,1,S00000001,002\r\n";

    // 出席の CSV ファイルのアップロード（手順 1：ファイルの選択から送る）
    private ResultActions uploadAs(String userId, String url) throws Exception {
        return mvc.perform(multipart(url)
                .file(new MockMultipartFile("file", "attendances.csv", "text/csv", CSV.getBytes(StandardCharsets.UTF_8)))
                .with(TestLogin.as("NEEC", userId)).with(csrf()));
    }

    private String statusOf(String lectureCode, String studentCode) {
        return jdbc.sql("SELECT status_code FROM t_attendances WHERE tenant_code = 'NEEC' AND lecture_code = ?"
                + " AND student_code = ? AND lecture_date = '2026-10-05' AND period_no = 1")
                .param(lectureCode).param(studentCode).query(String.class).single();
    }

    @Test
    void levelFourSeesOtherLecturesButCannotChangeThem() throws Exception {
        // 一覧はすべての講義・すべての学生（担当だけの注意は出さない）
        getAs("vw", "/lectures").andExpect(status().isOk())
                .andExpect(content().string(containsString("L000000001")))
                .andExpect(content().string(containsString("L000000002")))
                .andExpect(content().string(not(containsString("担当の講義だけを表示しています"))));
        getAs("vw", "/students").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("担当の講義の履修者だけを表示しています"))));
        getAs("vw", "/students/S00000003").andExpect(status().isOk());
        getAs("vw", "/lists").andExpect(content().string(not(containsString("担当している講義の出席だけを数えます"))));

        // 担当以外の講義（L000000001）：見るだけ
        getAs("vw", L1).andExpect(status().isOk())
                .andExpect(content().string(containsString("この講義は参照のみです。")))
                .andExpect(content().string(not(containsString("履修者に追加"))))
                .andExpect(content().string(not(containsString("日付・時限を追加"))))
                .andExpect(content().string(containsString("/lectures/L000000001/attendances/csv\">出席データのダウンロード")))
                .andExpect(content().string(not(containsString("CSV ファイルのアップロード"))))
                .andExpect(content().string(not(containsString("テンプレートファイルのダウンロード"))))
                .andExpect(content().string(not(containsString("delete-periods"))))
                .andExpect(content().string(not(containsString("delete-students"))));
        getAs("vw", P1).andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"status-label\" data-status=\"000\"")))
                .andExpect(content().string(not(containsString("この出席を保存する"))))
                .andExpect(content().string(not(containsString("この日付・時限を削除"))))
                .andExpect(content().string(not(containsString("name=\"status_S00000001\""))));
        getAs("vw", L1 + "/attendances").andExpect(status().isOk())
                .andExpect(content().string(containsString("この講義は参照のみです。")))
                .andExpect(content().string(not(containsString("出席を保存する"))))
                .andExpect(content().string(not(containsString("class=\"set-column\""))))
                .andExpect(content().string(not(containsString("class=\"cell-status\""))))
                .andExpect(content().string(containsString("class=\"status-label\"")));
        getAs("vw", L1 + "/attendances/months/2026-10").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("cell-status"))))
                .andExpect(content().string(not(containsString("quick-copy-button"))));

        // 送っても 403 で、何も変わらない
        postAs("vw", P1, "status_S00000001", "001").andExpect(status().isForbidden());
        postAs("vw", P1 + "/copy", "status_S00000001", "001", "scope", "all").andExpect(status().isForbidden());
        postAs("vw", P1 + "/edit", "newDate", "2026-10-06", "newPeriodNo", "1").andExpect(status().isForbidden());
        postAs("vw", P1 + "/delete").andExpect(status().isForbidden());
        postAs("vw", L1 + "/periods", "lectureDate", "2026-10-07", "periodNo", "1").andExpect(status().isForbidden());
        postAs("vw", L1 + "/periods/selected/delete", "periods", "2026-10-05:1").andExpect(status().isForbidden());
        postAs("vw", L1 + "/attendances", "a_2026-10-05_1_S00000001", "001").andExpect(status().isForbidden());
        postAs("vw", L1 + "/students", "studentCodes", "S00000003").andExpect(status().isForbidden());
        postAs("vw", L1 + "/students/selected/delete", "studentCodes", "S00000001").andExpect(status().isForbidden());
        getAs("vw", L1 + "/attendances/upload").andExpect(status().isForbidden());
        getAs("vw", L1 + "/attendances/upload/template").andExpect(status().isForbidden());
        uploadAs("vw", L1 + "/attendances/upload").andExpect(status().isForbidden());
        postAs("vw", L1 + "/attendances/upload/register", "csv", CSV).andExpect(status().isForbidden());
        // 講義担当の追加・削除もできない（役割に「講義担当者を操作できる」がない）
        postAs("vw", L1 + "/instructors", "userIds", "tch2").andExpect(status().isForbidden());
        postAs("vw", L1 + "/instructors/selected/delete", "userIds", "rd").andExpect(status().isForbidden());
        assertThat(count("SELECT COUNT(*) FROM t_lecture_instructors WHERE tenant_code = 'NEEC'"
                + " AND lecture_code = 'L000000001' AND user_id = 'rd'")).isEqualTo(1);
        assertThat(statusOf("L000000001", "S00000001")).isEqualTo("000");
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000001'"))
                .isEqualTo(1);
        // 出席データのダウンロードは、見るだけの講義でもできる（中身は事務職員と同じ。2026-12-04）
        String file = getAs("vw", L1 + "/attendances/csv").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(file).contains("L000000001,2026-10-05,1,S00000001,000")
                .isEqualTo(getAs("stf", L1 + "/attendances/csv").andReturn().getResponse()
                        .getContentAsString(StandardCharsets.UTF_8));

        // 担当の講義（L000000002）：今までどおり変えられる
        getAs("vw", L2).andExpect(status().isOk())
                .andExpect(content().string(containsString("履修者に追加")))
                .andExpect(content().string(not(containsString("この講義は参照のみです。"))));
        getAs("vw", P2).andExpect(content().string(containsString("この出席を保存する")));
        postAs("vw", P2, "status_S00000001", "001").andExpect(status().is3xxRedirection());
        assertThat(statusOf("L000000002", "S00000001")).isEqualTo("001");
        getAs("vw", L2 + "/attendances/csv").andExpect(status().isOk());
    }

    @Test
    void levelSixOnlySeesOwnLectures() throws Exception {
        getAs("rd", "/lectures").andExpect(status().isOk())
                .andExpect(content().string(containsString("L000000001")))
                .andExpect(content().string(not(containsString("L000000002"))));
        getAs("rd", L2).andExpect(status().isNotFound());
        getAs("rd", P2).andExpect(status().isNotFound());
        postAs("rd", P2, "status_S00000001", "001").andExpect(status().isNotFound());
        getAs("rd", "/lists").andExpect(content().string(containsString("担当している講義の出席だけを数えます")));
        // 担当の講義の履修者は見られる。担当でない学生は見えない
        getAs("rd", "/students/S00000001").andExpect(status().isOk());
        getAs("rd", "/students/S00000003").andExpect(status().isNotFound());

        // 担当の講義も見るだけ
        getAs("rd", L1).andExpect(status().isOk())
                .andExpect(content().string(containsString("この講義は参照のみです。")))
                .andExpect(content().string(not(containsString("履修者に追加"))))
                .andExpect(content().string(not(containsString("出席データのダウンロード"))));
        getAs("rd", P1).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("この出席を保存する"))));
        getAs("rd", L1 + "/attendances").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("出席を保存する"))));
        postAs("rd", P1, "status_S00000001", "001").andExpect(status().isForbidden());
        postAs("rd", L1 + "/attendances", "a_2026-10-05_1_S00000001", "001").andExpect(status().isForbidden());
        postAs("rd", L1 + "/periods", "lectureDate", "2026-10-07", "periodNo", "1").andExpect(status().isForbidden());
        getAs("rd", L1 + "/attendances/csv").andExpect(status().isForbidden());
        uploadAs("rd", L1 + "/attendances/upload").andExpect(status().isForbidden());
        postAs("rd", L1 + "/attendances/upload/register", "csv", CSV).andExpect(status().isForbidden());
        postAs("rd", L1 + "/students/selected/delete", "studentCodes", "S00000001").andExpect(status().isForbidden());
        assertThat(statusOf("L000000001", "S00000001")).isEqualTo("000");
    }

    // レベル 5（一般教員）・3（管理職教員）は今までどおり
    @Test
    void otherLevelsAreUnchanged() throws Exception {
        getAs("tch", L2).andExpect(status().isNotFound());
        postAs("tch", P1, "status_S00000001", "001").andExpect(status().is3xxRedirection());
        assertThat(statusOf("L000000001", "S00000001")).isEqualTo("001");
        // 見るだけの人に 403 だった同じ CSV は、変えられる人（tch は L000000001 の担当）なら登録できる
        postAs("tch", L1 + "/attendances/upload/register", "csv", CSV).andExpect(status().is3xxRedirection());
        assertThat(statusOf("L000000001", "S00000001")).isEqualTo("002");
        postAs("mgr", P2, "status_S00000001", "002").andExpect(status().is3xxRedirection());
        assertThat(statusOf("L000000002", "S00000001")).isEqualTo("002");
    }

    // 講義担当の名前：担当の講義の出席を変えられない人（レベル 6）に「（参照のみ）」。講義名は変えない
    @Test
    void readOnlyInstructorsAreMarked() throws Exception {
        getAs("adm", "/lectures").andExpect(content().string(containsString("参照（参照のみ）、教員")))
                .andExpect(content().string(containsString(">閲覧<")))
                .andExpect(content().string(containsString(">プログラミング<")));
        getAs("adm", L1).andExpect(content().string(containsString("<td>参照（参照のみ）</td>")))
                .andExpect(content().string(containsString("<td>教員</td>")));
        getAs("vw", L1).andExpect(content().string(containsString("<h1>プログラミング</h1>")));
    }

    // 「講義担当者を操作できる」は権限レベルと別に決まり、操作できるのは見られる講義だけ
    @Test
    void managesInstructorsWorksOnlyOnVisibleLectures() throws Exception {
        getAs("rd", L1).andExpect(content().string(not(containsString("担当に追加"))));
        jdbc.sql("UPDATE t_user_roles SET manages_instructors = TRUE WHERE tenant_code = 'NEEC' AND role_code = 'READER'")
                .update();

        // レベル 6 でも、見られる講義（担当の L000000001）では追加・削除ができる（出席などは見るだけのまま）
        getAs("rd", L1).andExpect(status().isOk())
                .andExpect(content().string(containsString("担当に追加")))
                .andExpect(content().string(containsString("この講義は参照のみです。")));
        postAs("rd", L1 + "/instructors", "userIds", "tch2").andExpect(status().is3xxRedirection());
        assertThat(instructor("L000000001", "tch2")).isEqualTo(1);
        postAs("rd", L1 + "/instructors/selected/delete", "userIds", "tch2").andExpect(status().is3xxRedirection());
        assertThat(instructor("L000000001", "tch2")).isZero();
        postAs("rd", P1, "status_S00000001", "001").andExpect(status().isForbidden());

        // 見られない講義（L000000002）には、自分も含めて足せない（存在を知らせない 404）
        postAs("rd", L2 + "/instructors", "userIds", "rd").andExpect(status().isNotFound());
        postAs("rd", L2 + "/instructors/selected/delete", "userIds", "vw").andExpect(status().isNotFound());
        assertThat(instructor("L000000002", "rd")).isZero();
        assertThat(instructor("L000000002", "vw")).isEqualTo(1);

        // チェックのない役割（レベル 4 の vw）は、今までどおり 403
        postAs("vw", L1 + "/instructors", "userIds", "tch2").andExpect(status().isForbidden());
    }

    private int instructor(String lectureCode, String userId) {
        return count("SELECT COUNT(*) FROM t_lecture_instructors WHERE tenant_code = 'NEEC' AND lecture_code = ?"
                + " AND user_id = ?", lectureCode, userId);
    }
}
