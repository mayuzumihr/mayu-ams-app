package net.mayuzumi.ams.user;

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

/** ユーザーの CSV ファイルのアップロードとテンプレートファイル（システム管理者だけ） */
class UserCsvIntegrationTest extends IntegrationTestBase {

    // integration-data.sql の NEEC の ID サービスは Google（メールアドレスで照合）と学認（アカウント ID）
    private static final String HEADER = "ユーザーID,役割,姓,名,姓のフリガナ,名のフリガナ,略称,メールアドレス,"
            + "証明情報（IdP: Google / Claim Type: email）,証明情報（IdP: 学認 / Subject）";

    private ResultActions upload(String userId, String text) throws Exception {
        return mvc.perform(multipart("/users/upload")
                .file(new MockMultipartFile("file", "users.csv", "text/csv", text.getBytes(StandardCharsets.UTF_8)))
                .with(TestLogin.as("NEEC", userId)).with(csrf()));
    }

    @Test
    void templateUploadAndRegister() throws Exception {
        getAs("adm", "/users")
                .andExpect(content().string(containsString("href=\"/users/upload\">CSV ファイルのアップロード</a>")))
                .andExpect(content().string(
                        containsString("href=\"/users/upload/template\">テンプレートファイルのダウンロード</a>")));

        String template = getAs("adm", "/users/upload/template")
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("users-template.csv")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        // 立場は表示順の最後（一般教員）。Google の欄は 1 行目だけ書き、2・3 行目は空（メールアドレスを使う）
        assertThat(template).isEqualTo("﻿" + HEADER + "\r\n"
                + "sample.user1,TEACHER,サンプル,太郎,サンプル,タロウ,サンプル 太郎,sample.user1@example.com,sample.user1@example.com,\r\n"
                + "sample.user2,TEACHER,サンプル,花子,サンプル,ハナコ,サンプル 花子,sample.user2@example.com,,\r\n"
                + "sample.user3,TEACHER,サンプル,次郎,サンプル,ジロウ,サンプル 次郎,sample.user3@example.com,,\r\n");

        upload("adm", template)
                .andExpect(content().string(containsString("次の 3 件を登録します。")))
                .andExpect(content().string(containsString("<td>一般教員</td>")))
                .andExpect(content().string(containsString("<td>sample.user3@example.com</td>")));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id LIKE 'sample.%'")).isZero();

        postAs("adm", "/users/upload/register", "csv", template)
                .andExpect(redirectedUrl("/users"))
                .andExpect(flash().attribute("message", "CSV ファイルから 3 件のユーザーを登録しました。"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', u.user_id, u.role_code, u.short_name, u.email, i.idp_code,"
                + " i.match_value, COALESCE(i.idp_subject, '-'), COALESCE(i.linked_at, '-'))"
                + " FROM t_users u JOIN t_user_identities i ON i.tenant_code = u.tenant_code AND i.user_id = u.user_id"
                + " WHERE u.tenant_code = 'NEEC' AND u.user_id LIKE 'sample.%' ORDER BY u.user_id")
                .query(String.class).list()).containsExactly(
                        "sample.user1/TEACHER/サンプル 太郎/sample.user1@example.com/GOOGLE/sample.user1@example.com/-/-",
                        "sample.user2/TEACHER/サンプル 花子/sample.user2@example.com/GOOGLE/sample.user2@example.com/-/-",
                        "sample.user3/TEACHER/サンプル 次郎/sample.user3@example.com/GOOGLE/sample.user3@example.com/-/-");
    }

    @Test
    void identitiesAndRoles() throws Exception {
        // 立場のコードは大文字・小文字を区別しない。学認のアカウント ID はそのまま。メールアドレスがなければ Google は登録しない
        String csv = HEADER + "\n"
                + "new.a,manager,新,花子,,,,ａ@example.jp,,Subj-A\n"
                + "new.b,STAFF,新,次郎,,,,,,\n"
                + "new.c,TEACHER,新,三郎,,,,c@example.jp,other@example.jp,\n";
        upload("adm", csv).andExpect(content().string(containsString("次の 3 件を登録します。")))
                .andExpect(content().string(containsString("<td>管理職教員</td>")));
        postAs("adm", "/users/upload/register", "csv", csv).andExpect(redirectedUrl("/users"));
        assertThat(jdbc.sql("SELECT CONCAT_WS('/', u.user_id, u.role_code, COALESCE(u.email, '-'), i.idp_code,"
                + " COALESCE(i.match_value, '-'), COALESCE(i.idp_subject, '-'))"
                + " FROM t_users u JOIN t_user_identities i ON i.tenant_code = u.tenant_code AND i.user_id = u.user_id"
                + " WHERE u.tenant_code = 'NEEC' AND u.user_id LIKE 'new.%' ORDER BY u.user_id, i.idp_code")
                .query(String.class).list()).containsExactly(
                        "new.a/MANAGER/a@example.jp/GAKUNIN/-/Subj-A",
                        "new.a/MANAGER/a@example.jp/GOOGLE/a@example.jp/-",
                        "new.c/TEACHER/c@example.jp/GOOGLE/other@example.jp/-");
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE tenant_code = 'NEEC' AND user_id = 'new.b'")).isEqualTo(1);
    }

    @Test
    void anyErrorRegistersNothing() throws Exception {
        jdbc.sql("""
                INSERT INTO t_user_identities (tenant_code, user_id, idp_code, match_value, idp_subject) VALUES
                  ('NEEC', 'tch', 'GOOGLE', 'tch@example.jp', NULL),
                  ('NEEC', 'tch', 'GAKUNIN', NULL, 'Subj-T')
                """).update();
        String csv = HEADER + "\n"
                + "new.a,TEACHER,正しい,行,,,,a@example.jp,,\n"
                + "TCH,TEACHER,既存,ユーザー,,,,,,\n"
                + "New.A,TEACHER,重複,ユーザー,,,,,,\n"
                + "new b,TEACHER,ID,空白,,,,,,\n"
                + "new.c,BOSS,立場,ない,,,,,,\n"
                // メールアドレスが、ほかの人の Google のアカウントと同じ（大文字・小文字は区別しない）
                + "new.d,TEACHER,使用中,メール,,,,TCH@example.jp,,\n"
                + "new.e,TEACHER,ファイル内,重複,,,,x@example.jp,A@example.jp,\n"
                + "new.f,TEACHER,学認,使用中,,,,,,Subj-T\n"
                // 学認のアカウント ID は大文字・小文字を区別するので、使われていない
                + "new.g,TEACHER,学認,別の値,,,,,,subj-t\n"
                + "new.h,TEACHER,メール,形,,,,no-at-mark,,\n";
        upload("adm", csv)
                .andExpect(content().string(containsString("次のエラーがあるため、1 件も登録していません。")))
                .andExpect(content().string(containsString("3 行目：ユーザー ID「TCH」は、すでに登録されています。")))
                .andExpect(content().string(containsString("4 行目：ユーザー ID「New.A」は、2 行目と同じです。")))
                .andExpect(content().string(containsString("5 行目：ユーザー ID「new b」は、半角英数字と . _ - で 30 文字以内で書いてください。")))
                .andExpect(content().string(containsString("6 行目：役割「BOSS」は、登録されている役割のコードにありません。")))
                .andExpect(content().string(containsString("7 行目：証明情報（IdP: Google / Claim Type: email）「TCH@example.jp」は、ほかのユーザーが使っています。")))
                .andExpect(content().string(containsString("8 行目：証明情報（IdP: Google / Claim Type: email）「A@example.jp」は、2 行目と同じです。")))
                .andExpect(content().string(containsString("9 行目：証明情報（IdP: 学認 / Subject）「Subj-T」は、ほかのユーザーが使っています。")))
                .andExpect(content().string(containsString("11 行目：メールアドレスの形が正しくありません。")))
                .andExpect(content().string(not(containsString("10 行目："))))
                .andExpect(content().string(not(containsString("2 行目："))));
        postAs("adm", "/users/upload/register", "csv", csv)
                .andExpect(content().string(containsString("6 行目：役割「BOSS」は、登録されている役割のコードにありません。")));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE tenant_code = 'NEEC' AND user_id LIKE 'new.%'")).isZero();
    }

    @Test
    void onlyAdminsCanUpload() throws Exception {
        for (String userId : List.of("stf", "mgr", "tch")) {
            getAs(userId, "/users/upload").andExpect(status().isForbidden());
            getAs(userId, "/users/upload/template").andExpect(status().isForbidden());
            upload(userId, HEADER + "\nnew.a,TEACHER,新,人,,,,,,\n").andExpect(status().isForbidden());
            postAs(userId, "/users/upload/register", "csv", HEADER + "\nnew.a,TEACHER,新,人,,,,,,\n")
                    .andExpect(status().isForbidden());
        }
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'new.a'")).isZero();
    }

    @Test
    void controlCharactersAreRejected() throws Exception {
        String csv = HEADER + "\n"
                + "new.a,TEACHER,正しい,行,,,,a@example.jp,,\n"
                + "new.b,TEACHER,タブの\t姓,名,,,,,,\n"
                + "new.c,TEACHER,姓,名,,,\"改行の\n略称\",,,\n"
                + "new.d,TEACHER,姓,名,,,,\"d@exa\nmple.jp\",,\n"
                + "new.e,TEACHER,姓,名,,,,,,Subj\tE\n";
        upload("adm", csv)
                .andExpect(content().string(containsString("3 行目：氏名に、改行・タブなどの制御文字は使えません。")))
                .andExpect(content().string(containsString("4 行目：略称に、改行・タブなどの制御文字は使えません。")))
                .andExpect(content().string(containsString("5 行目：メールアドレスの形が正しくありません。")))
                .andExpect(content().string(containsString(
                        "6 行目：証明情報（IdP: 学認 / Subject）に、改行・タブなどの制御文字は使えません。")))
                .andExpect(content().string(not(containsString("2 行目："))));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE tenant_code = 'NEEC' AND user_id LIKE 'new.%'")).isZero();
    }

    @Test
    void valuesTheDatabaseTreatsAsSameShowTheLine() throws Exception {
        // アクセントだけが違うメールアドレス。アプリのチェックでは別の値だが、DB の照合順序（utf8mb4_unicode_ci）では同じ
        String csv = HEADER + "\n"
                + "new.a,TEACHER,正しい,行,,,,a@example.jp,,\n"
                + "new.b,TEACHER,アクセント,あり,,,,é@example.jp,,\n"
                + "new.c,TEACHER,アクセント,なし,,,,e@example.jp,,\n";
        upload("adm", csv).andExpect(content().string(containsString("次の 3 件を登録します。")));
        postAs("adm", "/users/upload/register", "csv", csv)
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("4 行目：証明情報（IdP: Google / Claim Type: email）「e@example.jp」は、"
                        + "ファイルのほかの行か、ほかのユーザーの値と同じとみなされるため、登録できませんでした")))
                .andExpect(content().string(not(containsString("チェックのあとで登録されている内容"))));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE tenant_code = 'NEEC' AND user_id LIKE 'new.%'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE tenant_code = 'NEEC' AND user_id LIKE 'new.%'"))
                .isZero();
    }
}
