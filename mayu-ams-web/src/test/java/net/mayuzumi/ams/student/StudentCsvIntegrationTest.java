package net.mayuzumi.ams.student;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/** 学生の CSV ファイルのアップロードとテンプレートファイル（事務職員・管理者だけ） */
class StudentCsvIntegrationTest extends IntegrationTestBase {

    // integration-data.sql の NEEC の学生の属性は 学校・学科。学籍番号は 9 文字の固定長
    private static final String HEADER = "学籍番号,姓,名,姓のフリガナ,名のフリガナ,備考,年度,属性：学校,属性：学科";

    private ResultActions upload(String userId, String text) throws Exception {
        return mvc.perform(multipart("/students/upload")
                .file(new MockMultipartFile("file", "students.csv", "text/csv", text.getBytes(StandardCharsets.UTF_8)))
                .with(TestLogin.as("NEEC", userId)).with(csrf()));
    }

    @Test
    void templateUploadAndRegister() throws Exception {
        getAs("stf", "/students")
                .andExpect(content().string(containsString("href=\"/students/upload\">CSV ファイルのアップロード</a>")))
                .andExpect(content().string(
                        containsString("href=\"/students/upload/template\">テンプレートファイルのダウンロード</a>")));
        getAs("tch", "/students").andExpect(content().string(not(containsString("/students/upload"))));

        int year = count("SELECT YEAR(CURDATE() - INTERVAL 3 MONTH)");
        String template = getAs("stf", "/students/upload/template")
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("students-template.csv")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(template).isEqualTo("﻿" + HEADER + "\r\n"
                + "SAMPLE001,サンプル,太郎,サンプル,タロウ,," + year + ",K,D1\r\n"
                + "SAMPLE002,サンプル,花子,サンプル,ハナコ,," + year + ",H,D2\r\n"
                + "SAMPLE003,サンプル,次郎,サンプル,ジロウ,," + year + ",K,D1\r\n");

        upload("stf", template)
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("次の 3 件を登録します。")))
                .andExpect(content().string(containsString("<td>機械科</td>")));
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE student_code LIKE 'SAMPLE%'")).isZero();

        postAs("stf", "/students/upload/register", "csv", template)
                .andExpect(redirectedUrl("/students"))
                .andExpect(flash().attribute("message", "CSV ファイルから 3 件の学生を登録しました。"));
        // 学生と、最初の年度の属性の行
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', s.student_code, s.family_name, s.given_name, s.family_name_kana,"
                + " s.given_name_kana, COALESCE(s.note, '-'), a.fiscal_year, a.attr_01, a.attr_02)"
                + " FROM t_students s JOIN t_student_attributes a"
                + " ON a.tenant_code = s.tenant_code AND a.student_code = s.student_code"
                + " WHERE s.tenant_code = 'NEEC' AND s.student_code LIKE 'SAMPLE%' ORDER BY s.student_code")
                .query(String.class).list()).containsExactly(
                        "SAMPLE001/サンプル/太郎/サンプル/タロウ/-/" + year + "/K/D1",
                        "SAMPLE002/サンプル/花子/サンプル/ハナコ/-/" + year + "/H/D2",
                        "SAMPLE003/サンプル/次郎/サンプル/ジロウ/-/" + year + "/K/D1");
    }

    @Test
    void noteWithLineBreaksIsRegistered() throws Exception {
        // 備考は " で囲めば改行を使える（CR LF は LF にそろえる）。フリガナは文字を制限しない
        String csv = HEADER + "\n"
                + "S00000009,高橋,次郎,Takahashi,ジロウ,\"1 行目\r\n2 行目, \"\"引用\"\"\",2026,,\n";
        upload("stf", csv)
                .andExpect(content().string(containsString("次の 1 件を登録します。")));
        postAs("stf", "/students/upload/register", "csv", csv).andExpect(redirectedUrl("/students"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', family_name_kana, given_name_kana, note) FROM t_students"
                + " WHERE tenant_code = 'NEEC' AND student_code = 'S00000009'").query(String.class).single())
                .isEqualTo("Takahashi/ジロウ/1 行目\n2 行目, \"引用\"");
        // データのダウンロードでも、改行のある備考は " で囲んで出す
        String data = getAs("stf", "/students/upload/data?q=S00000009")
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(data).contains("S00000009,高橋,次郎,Takahashi,ジロウ,\"1 行目\n2 行目, \"\"引用\"\"\",2026,,\r\n");
        // 改行のほかの制御文字と、1000 文字を超える備考は登録しない
        String bad = HEADER + "\n"
                + "S00000010,姓,名,,,タブの\t備考,2026,,\n"
                + "S00000011,姓,名,,," + "あ".repeat(1001) + ",2026,,\n";
        upload("stf", bad)
                .andExpect(content().string(containsString("2 行目：備考に、タブなどの制御文字は使えません（改行は使えます）。")))
                .andExpect(content().string(containsString("3 行目：備考は 1000 文字までです。")));
    }

    @Test
    void anyErrorRegistersNothing() throws Exception {
        String csv = HEADER + "\n"
                + "S00000009,正しい,行,,,,2026,k,d1\n"
                + "s00000001,既存,学生,,,,2026,,\n"
                + "S00000009,重複,学生,,,,2026,,\n"
                + "S0000001,短い,学籍番号,,,,2026,,\n"
                + "S00000010,,名だけ,,,,2026,,\n"
                + "S00000011,年度,なし,,,,,,\n"
                // 学科の欄に学校のコード
                + "S00000012,別の,属性,,,,2026,,K\n";
        upload("stf", csv)
                .andExpect(content().string(containsString("次のエラーがあるため、1 件も登録していません。")))
                .andExpect(content().string(containsString("3 行目：学籍番号「s00000001」は、すでに登録されています。")))
                .andExpect(content().string(containsString("4 行目：学籍番号「S00000009」は、2 行目と同じです。")))
                .andExpect(content().string(containsString("5 行目：学籍番号「S0000001」は、半角英数字と - _ の 9 文字で書いてください。")))
                .andExpect(content().string(containsString("6 行目：姓と名を入力してください（それぞれ 50 文字まで）。")))
                .andExpect(content().string(containsString("7 行目：年度は 2000〜2100 の数字で入力してください。")))
                .andExpect(content().string(containsString("8 行目：属性：学科「K」は、この属性の選択肢にありません。")))
                .andExpect(content().string(not(containsString("2 行目："))));
        postAs("stf", "/students/upload/register", "csv", csv)
                .andExpect(content().string(containsString("3 行目：学籍番号「s00000001」は、すでに登録されています。")));
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE tenant_code = 'NEEC'")).isEqualTo(3);
        // もとのデータの 2 行（履修している学生の 2026 年度の行）だけ
        assertThat(count("SELECT COUNT(*) FROM t_student_attributes WHERE tenant_code = 'NEEC'")).isEqualTo(2);
    }

    @Test
    void onlyEditorsCanUpload() throws Exception {
        for (String userId : List.of("tch", "mgr")) {
            getAs(userId, "/students/upload").andExpect(status().isForbidden());
            getAs(userId, "/students/upload/template").andExpect(status().isForbidden());
            upload(userId, HEADER + "\nS00000009,新,学生,,,,2026,,\n").andExpect(status().isForbidden());
            postAs(userId, "/students/upload/register", "csv", HEADER + "\nS00000009,新,学生,,,,2026,,\n")
                    .andExpect(status().isForbidden());
        }
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE student_code = 'S00000009'")).isZero();
    }

    @Test
    void controlCharactersInNamesAreRejected() throws Exception {
        String csv = HEADER + "\n"
                + "S00000009,正しい,行,,,,2026,,\n"
                + "S00000010,タブの\t姓,名,,,,2026,,\n"
                + "S00000011,姓,\"改行の\n名\",,,,2026,,\n"
                + "S00000012,姓,NUL の" + (char) 0 + "名,,,,2026,,\n"
                + "S00000013,姓,名,\"改行の\nフリガナ\",,,2026,,\n";
        upload("stf", csv)
                .andExpect(content().string(containsString("3 行目：氏名に、改行・タブなどの制御文字は使えません。")))
                .andExpect(content().string(containsString("4 行目：氏名に、改行・タブなどの制御文字は使えません。")))
                .andExpect(content().string(containsString("5 行目：氏名に、改行・タブなどの制御文字は使えません。")))
                .andExpect(content().string(containsString("6 行目：フリガナに、改行・タブなどの制御文字は使えません。")))
                .andExpect(content().string(not(containsString("2 行目："))));
        postAs("stf", "/students/upload/register", "csv", csv).andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE tenant_code = 'NEEC'")).isEqualTo(3);
    }
}
