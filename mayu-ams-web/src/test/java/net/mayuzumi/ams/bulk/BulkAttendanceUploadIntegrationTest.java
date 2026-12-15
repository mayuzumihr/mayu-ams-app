package net.mayuzumi.ams.bulk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/** ファイル操作の出席の一括アップロード（講義ごとに確かめ、エラーのない講義だけを登録する） */
class BulkAttendanceUploadIntegrationTest extends IntegrationTestBase {

    private static final String BASE = "/bulk/attendances/upload";
    private static final String HEADER = "講義コード,実施日,時限,学籍番号,出席区分";

    @Autowired
    DataSource dataSource;

    // L000000001（tch の担当。履修者 S00000001・S00000002）には 2026-10-05 1 限がある。
    // L000000002（担当なし）には S00000001 を履修させ、時限はない
    @BeforeEach
    void data() {
        jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)"
                + " VALUES ('NEEC', 'L000000001', '2026-10-05', 1)").update();
        jdbc.sql("INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code)"
                + " VALUES ('NEEC', 'L000000001', '2026-10-05', 1, 'S00000001', '002')").update();
        jdbc.sql("INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on)"
                + " VALUES ('NEEC', 'S00000001', 'L000000002', 2026, '2026-10-01')").update();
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
    void lecturesWithoutErrorsAreRegisteredAndErrorRowsCanBeDownloaded() throws Exception {
        // 並び順はばらばら。L000000001 はエラーなし（2 行。講義コードの書き方も違う）、L000000002 は tch の担当でない（変えられない）、
        // L000000099 はない講義。事務職員（stf）は L000000002 も変えられるが、2 行目の学籍番号が履修者でない
        String csv = HEADER + "\r\n"
                + "L000000001,2026-10-05,1,S00000001,001\r\n"
                + "L000000002,2026-10-06,1,S00000001,001\r\n"
                + "l000000001,2026-10-07,2,S00000002,002\r\n"
                + "L000000099,2026-10-05,1,S00000001,001\r\n"
                + "L000000002,2026-10-06,1,S00000002,001\r\n";
        // 確かめ（tch）：L000000001 だけ登録できる。変えられない講義は、理由を分けずに 1 つの文
        upload("tch", csv).andExpect(status().isOk())
                .andExpect(content().string(containsString("登録できる講義は 1 件、エラーのため登録しない講義は 2 件")))
                .andExpect(content().string(containsString("講義コード「L000000002」の講義は、見つからないか、出席を変更できません。")))
                .andExpect(content().string(containsString("講義コード「L000000099」の講義は、見つからないか、出席を変更できません。")))
                .andExpect(content().string(containsString("エラーのない 1 件の講義を登録")))
                // ファイルの文字を送り直すフォームは multipart（ふつうのフォームは Tomcat の 2 MB の上限で、CSRF の欄ごと捨てられる）
                .andExpect(content().string(containsString(
                        "enctype=\"multipart/form-data\" action=\"/bulk/attendances/upload/register\"")));
        // 確かめでは、まだ登録しない
        assertThat(statusOf("L000000001", "S00000001", "2026-10-05", 1)).isEqualTo("002");

        String result = postAs("tch", BASE + "/register", "csv", csv).andExpect(status().isOk())
                .andExpect(content().string(containsString("1 件の講義の出席を登録しました。")))
                // 結果の画面からは、ファイルの選択の画面に戻る（2026-12-10）。登録した講義の結果は「登録完了」
                .andExpect(content().string(containsString("<a href=\"/bulk/attendances/upload\">← 出席の一括アップロード</a>")))
                .andExpect(content().string(not(containsString("← ファイル操作"))))
                .andExpect(content().string(containsString("<span>登録完了</span>")))
                .andExpect(content().string(containsString("2 件の講義は登録していません")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        // L000000001 は登録した（上書きと、講義にない時限の追加）。L000000002 は何も変わらない
        assertThat(statusOf("L000000001", "S00000001", "2026-10-05", 1)).isEqualTo("001");
        assertThat(statusOf("L000000001", "S00000002", "2026-10-07", 2)).isEqualTo("002");
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000002'"))
                .isZero();

        // エラーの行の CSV：登録しなかった講義のすべての行に、理由を付ける
        assertThat(result).contains("name=\"errors\"")
                .contains("enctype=\"multipart/form-data\" action=\"/bulk/attendances/upload/errors\"");
        String errors = HEADER + ",エラーの理由\r\n"
                + "L000000002,2026-10-06,1,S00000001,001,講義コード「L000000002」の講義は、見つからないか、出席を変更できません。\r\n"
                + "L000000002,2026-10-06,1,S00000002,001,講義コード「L000000002」の講義は、見つからないか、出席を変更できません。\r\n"
                + "L000000099,2026-10-05,1,S00000001,001,講義コード「L000000099」の講義は、見つからないか、出席を変更できません。\r\n";
        String downloaded = postAs("tch", BASE + "/errors", "errors", errors.replace("\r\n", "\n"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attendances-errors_")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(downloaded).startsWith("﻿" + HEADER + ",エラーの理由");
        // エラーの行の CSV の形でないものは返さない
        postAs("tch", BASE + "/errors", "errors", "a,b\nc,d\n").andExpect(status().isBadRequest());

        // 「エラーの理由」の列が付いたまま、事務職員がアップロードできる。L000000002 は、履修者でない行があるので登録しない（講義の単位で止める）
        upload("stf", errors).andExpect(status().isOk())
                .andExpect(content().string(containsString("登録できる講義は 0 件")))
                .andExpect(content().string(containsString("3 行目：学籍番号「S00000002」は、この講義の履修者ではありません。")))
                .andExpect(content().string(not(containsString("エラーのない 0 件"))));
    }

    @Test
    void errorRowsKeepTheWholeLectureAndReasonOnlyOnBadRows() throws Exception {
        // L000000001 の 1 行だけが履修者でない → L000000001 の 2 行とも登録しない。理由は悪い行にだけ書く
        String csv = HEADER + "\r\n"
                + "L000000001,2026-10-05,1,S00000001,001\r\n"
                + "L000000001,2026-10-05,1,S00000003,001\r\n";
        String result = postAs("tch", BASE + "/register", "csv", csv).andExpect(status().isOk())
                .andExpect(content().string(containsString("0 件の講義の出席を登録しました。")))
                .andExpect(content().string(containsString("<span>登録未完了</span>")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(statusOf("L000000001", "S00000001", "2026-10-05", 1)).isEqualTo("002");
        assertThat(result).containsPattern("S00000001,001,(\\r|&#13;)?(\\n|&#10;)")
                .contains("L000000001,2026-10-05,1,S00000003,001,学籍番号「S00000003」は、この講義の履修者ではありません。");
    }

    @Test
    void fileProblemsAndPermissions() throws Exception {
        // 見出しが違う・空のファイル
        upload("tch", "講義コード,講義名\nL1,英語\n")
                .andExpect(content().string(containsString("1 行目の見出しが、テンプレートファイルと違います。")));
        // 講義コードのない行
        upload("tch", HEADER + "\n,2026-10-05,1,S00000001,001\n")
                .andExpect(content().string(containsString("2 行目：講義コードを書いてください。")));
        // テンプレート：見出しと見本の 3 行
        String template = getAs("tch", BASE + "/template").andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attendances-bulk-template.csv")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(template).startsWith("﻿" + HEADER + "\r\n").hasLineCount(4);

        // 権限レベル 6（出席を変えられる講義がない）は、どれも 403
        jdbc.sql("INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, assignable_as_instructor,"
                + " display_order) VALUES ('NEEC', 'READER', '参照', 6, TRUE, 6)").update();
        jdbc.sql("INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name)"
                + " VALUES ('NEEC', 'rd', 'READER', '参照', '六郎')").update();
        getAs("rd", BASE).andExpect(status().isForbidden());
        getAs("rd", BASE + "/template").andExpect(status().isForbidden());
        upload("rd", HEADER + "\nL000000001,2026-10-05,1,S00000001,001\n").andExpect(status().isForbidden());
        postAs("rd", BASE + "/register", "csv", HEADER + "\nL000000001,2026-10-05,1,S00000001,001\n")
                .andExpect(status().isForbidden());
        assertThat(statusOf("L000000001", "S00000001", "2026-10-05", 1)).isEqualTo("002");
    }

    @Test
    void levelFourCannotChangeLecturesItOnlyViews() throws Exception {
        // 権限レベル 4（担当以外の講義は見るだけ）：担当の L000000001 は登録し、見るだけの L000000002 は「見つからないか、変更できません」
        jdbc.sql("INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, assignable_as_instructor,"
                + " display_order) VALUES ('NEEC', 'VIEWER', '参照つき教員', 4, TRUE, 6)").update();
        jdbc.sql("INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name)"
                + " VALUES ('NEEC', 'v4', 'VIEWER', '参照', '四郎')").update();
        jdbc.sql("INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id) VALUES ('NEEC', 'L000000001', 'v4')")
                .update();
        getAs("v4", "/lectures/L000000002").andExpect(status().isOk());
        String csv = HEADER + "\n"
                + "L000000001,2026-10-05,1,S00000001,001\n"
                + "L000000002,2026-10-06,1,S00000001,001\n";
        postAs("v4", BASE + "/register", "csv", csv).andExpect(status().isOk())
                .andExpect(content().string(containsString("1 件の講義の出席を登録しました。")))
                .andExpect(content().string(containsString("講義コード「L000000002」の講義は、見つからないか、出席を変更できません。")));
        assertThat(statusOf("L000000001", "S00000001", "2026-10-05", 1)).isEqualTo("001");
        assertThat(count("SELECT COUNT(*) FROM t_lecture_periods WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000002'"))
                .isZero();
    }

    @Test
    void sameUserCannotRunTwoAtOnce() throws Exception {
        // 同じ人のロック（出席率リストの CSV と共通）をほかの接続が持っているあいだは、アップロードできない（赤字は、前の処理が終わったら消す）
        try (Connection other = dataSource.getConnection()) {
            assertThat(lock(other, "GET_LOCK")).isEqualTo(1);
            try {
                upload("tch", HEADER + "\nL000000001,2026-10-05,1,S00000001,001\n").andExpect(status().isOk())
                        .andExpect(content().string(containsString(
                                "data-csv-busy=\"/csv/busy\" data-csv-message>前の CSV の処理（作成・ダウンロード・アップロード）が終わるまで、アップロードはできません。")));
                postAs("tch", BASE + "/register", "csv", HEADER + "\nL000000001,2026-10-05,1,S00000001,001\n")
                        .andExpect(content().string(containsString("アップロードはできません。")));
                assertThat(statusOf("L000000001", "S00000001", "2026-10-05", 1)).isEqualTo("002");
            } finally {
                assertThat(lock(other, "RELEASE_LOCK")).isEqualTo(1);
            }
        }
        postAs("tch", BASE + "/register", "csv", HEADER + "\nL000000001,2026-10-05,1,S00000001,001\n")
                .andExpect(content().string(containsString("1 件の講義の出席を登録しました。")));
    }

    // アプリと同じ名前のロック（tch）を、テストの接続で取る・外す（GET_LOCK は待たない）
    private static int lock(Connection connection, String function) throws Exception {
        String args = "GET_LOCK".equals(function) ? ", 0" : "";
        try (PreparedStatement statement = connection.prepareStatement("SELECT " + function
                + "(CONCAT('ams-rate-csv-', MD5(CONCAT('NEEC', '/', LOWER(?))))" + args + ")")) {
            statement.setString(1, "tch");
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }
}
