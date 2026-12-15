package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;

/**
 * 講義・学生・ユーザーのデータのダウンロード（{@code /lectures/upload/data} など）。
 * 列はテンプレートファイルと同じで、一覧と同じ条件のすべての行。使えるのは、アップロードと同じ立場だけ。
 */
class DataDownloadIntegrationTest extends IntegrationTestBase {

    private static final String BOM = "﻿";

    private String download(String userId, String url, String fileName) throws Exception {
        return getAs(userId, url)
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv; charset=UTF-8"))
                .andExpect(header().string("Content-Disposition", containsString(fileName + "_")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void lectureDataUsesTemplateColumnsAndListConditions() throws Exception {
        // 並びは「CSV ファイルのアップロード」「講義データのダウンロード」「テンプレートファイルのダウンロード」。
        // URL は一覧の条件（キーワード・属性）のまま、ページ・記憶のチェックを除いたもの
        String list = getAs("stf", "/lectures?q=&attr_03=K&remember_attrs=1&page=1")
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(list).contains("<a href=\"/lectures/upload\">CSV ファイルのアップロード</a>\n"
                + "    <a href=\"/lectures/upload/data?q=&amp;attr_03=K\">講義データのダウンロード</a>\n"
                + "    <a href=\"/lectures/upload/template\">テンプレートファイルのダウンロード</a>");

        // 別のテナント（OTHER）の講義は出ない。年度・属性のない欄は空。改行のある備考は " で囲む
        jdbc.sql("UPDATE t_lectures SET note = '1 行目\n2 行目' WHERE tenant_code = 'NEEC' AND lecture_code = 'L000000002'")
                .update();
        assertThat(download("stf", "/lectures/upload/data", "lectures")).isEqualTo(BOM
                + "講義コード,講義名,備考,年度,属性：学校,属性：学科\r\n"
                + "L000000001,プログラミング,,2026,K,D1\r\n"
                + "L000000002,数学,\"1 行目\n2 行目\",2026,,\r\n");
        assertThat(download("adm", "/lectures/upload/data?q=&attr_03=K", "lectures")).isEqualTo(BOM
                + "講義コード,講義名,備考,年度,属性：学校,属性：学科\r\n"
                + "L000000001,プログラミング,,2026,K,D1\r\n");
        assertThat(download("stf", "/lectures/upload/data?q=l000000002", "lectures"))
                .endsWith("\r\nL000000002,数学,\"1 行目\n2 行目\",2026,,\r\n");

        for (String userId : new String[] {"mgr", "tch"}) {
            getAs(userId, "/lectures/upload/data").andExpect(status().isForbidden());
        }
    }

    @Test
    void studentDataUsesTemplateColumnsAndListConditions() throws Exception {
        jdbc.sql("UPDATE t_student_attributes SET attr_01 = 'K', attr_02 = 'D1' WHERE tenant_code = 'NEEC' AND student_code = 'S00000001'")
                .update();
        getAs("stf", "/students?q=&attr_01=K").andExpect(content().string(containsString(
                "<a href=\"/students/upload\">CSV ファイルのアップロード</a>\n"
                        + "    <a href=\"/students/upload/data?q=&amp;attr_01=K\">学生データのダウンロード</a>\n"
                        + "    <a href=\"/students/upload/template\">テンプレートファイルのダウンロード</a>")));

        // 属性の行のない学生（S00000003）は、年度と属性が空
        assertThat(download("stf", "/students/upload/data", "students")).isEqualTo(BOM
                + "学籍番号,姓,名,姓のフリガナ,名のフリガナ,備考,年度,属性：学校,属性：学科\r\n"
                + "S00000001,山田,太郎,やまだ,たろう,,2026,K,D1\r\n"
                + "S00000002,佐藤,花子,さとう,はなこ,,2026,,\r\n"
                + "S00000003,鈴木,一郎,,,,,,\r\n");
        assertThat(download("adm", "/students/upload/data?q=&attr_01=K", "students")).isEqualTo(BOM
                + "学籍番号,姓,名,姓のフリガナ,名のフリガナ,備考,年度,属性：学校,属性：学科\r\n"
                + "S00000001,山田,太郎,やまだ,たろう,,2026,K,D1\r\n");

        for (String userId : new String[] {"mgr", "tch"}) {
            getAs(userId, "/students/upload/data").andExpect(status().isForbidden());
        }
    }

    @Test
    void userDataIncludesIdentities() throws Exception {
        jdbc.sql("""
                INSERT INTO t_user_identities (tenant_code, user_id, idp_code, match_value, idp_subject) VALUES
                  ('NEEC', 'adm', 'GOOGLE', 'adm@example.com', NULL),
                  ('NEEC', 'tch', 'GAKUNIN', NULL, 'sub-tch')
                """).update();
        jdbc.sql("UPDATE t_users SET family_name_kana = 'きょういん', given_name_kana = 'いちろう'"
                + " WHERE tenant_code = 'NEEC' AND user_id = 'tch'").update();
        getAs("adm", "/users?q=t&role=TEACHER&page=1").andExpect(content().string(containsString(
                "<a href=\"/users/upload\">CSV ファイルのアップロード</a>\n"
                        + "    <a href=\"/users/upload/data?q=t&amp;role=TEACHER\">ユーザーデータのダウンロード</a>\n"
                        + "    <a href=\"/users/upload/template\">テンプレートファイルのダウンロード</a>")));

        String header = "ユーザーID,役割,姓,名,姓のフリガナ,名のフリガナ,略称,メールアドレス,"
                + "証明情報（IdP: Google / Claim Type: email）,証明情報（IdP: 学認 / Subject）\r\n";
        // 照合の値で結び付ける ID サービスは照合の値、ほかはアカウント ID
        assertThat(download("adm", "/users/upload/data", "users")).isEqualTo(BOM + header
                + "adm,ADMIN,管理,太郎,,,,,adm@example.com,\r\n"
                + "mgr,MANAGER,主任,三郎,,,,,,\r\n"
                + "stf,STAFF,事務,花子,,,,,,\r\n"
                + "tch,TEACHER,教員,一郎,きょういん,いちろう,,,,sub-tch\r\n"
                + "tch2,TEACHER,教員,二郎,,,,,,\r\n");
        assertThat(download("adm", "/users/upload/data?q=t&role=TEACHER", "users")).isEqualTo(BOM + header
                + "tch,TEACHER,教員,一郎,きょういん,いちろう,,,,sub-tch\r\n"
                + "tch2,TEACHER,教員,二郎,,,,,,\r\n");

        for (String userId : new String[] {"stf", "mgr", "tch"}) {
            getAs(userId, "/users/upload/data").andExpect(status().isForbidden());
        }
    }
}
