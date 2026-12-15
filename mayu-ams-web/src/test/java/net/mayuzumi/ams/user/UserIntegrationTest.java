package net.mayuzumi.ams.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;

/** ユーザーの管理（システム管理者だけ） */
class UserIntegrationTest extends IntegrationTestBase {

    private String role(String userId) {
        return jdbc.sql("SELECT role_code FROM t_users WHERE tenant_code = 'NEEC' AND user_id = ?")
                .param(userId).query(String.class).single();
    }

    @Test
    void adminManagesUsers() throws Exception {
        getAs("adm", "/users").andExpect(status().isOk())
                .andExpect(content().string(containsString("5 件")))
                .andExpect(content().string(not(containsString("oadm"))));
        getAs("adm", "/users?role=TEACHER").andExpect(content().string(containsString("2 件")));
        getAs("adm", "/users?role=MANAGER").andExpect(content().string(containsString("1 件")));
        getAs("adm", "/users/new").andExpect(status().isOk());

        // 追加
        postAs("adm", "/users", "userId", "new.user", "role", "STAFF", "familyName", "新人", "givenName", "職員",
                "shortName", "", "email", "new@example.jp")
                .andExpect(redirectedUrl("/users/new.user"));
        assertThat(role("new.user")).isEqualTo("STAFF");
        postAs("adm", "/users", "userId", "new.user", "role", "STAFF", "familyName", "新人", "givenName", "職員")
                .andExpect(content().string(containsString("すでに登録されています")));
        postAs("adm", "/users", "userId", "bad id", "role", "STAFF", "familyName", "新人", "givenName", "職員")
                .andExpect(content().string(containsString("ユーザー ID は半角英数字")));
        postAs("adm", "/users", "userId", "x1", "role", "BOSS", "familyName", "新人", "givenName", "職員")
                .andExpect(content().string(containsString("役割を選んでください")));

        // 変更
        getAs("adm", "/users/new.user").andExpect(status().isOk());
        postAs("adm", "/users/new.user", "role", "TEACHER", "familyName", "新人", "givenName", "教員",
                "shortName", "新人先生", "email", "")
                .andExpect(flash().attribute("message", "変更しました。"));
        assertThat(role("new.user")).isEqualTo("TEACHER");
        assertThat(jdbc.sql("SELECT CONCAT(short_name, '/', COALESCE(email, 'NULL')) FROM t_users"
                + " WHERE user_id = 'new.user'").query(String.class).single()).isEqualTo("新人先生/NULL");
        // フリガナ（文字は制限しない）。一覧に出し、キーワードでも探す
        postAs("adm", "/users/new.user", "role", "TEACHER", "familyName", "新人", "givenName", "教員",
                "familyNameKana", "しんじん", "givenNameKana", "Kyouin", "shortName", "新人先生")
                .andExpect(flash().attribute("message", "変更しました。"));
        getAs("adm", "/users?q=しんじん kyouin").andExpect(content().string(containsString("1 件")))
                .andExpect(content().string(containsString("<td>しんじん Kyouin</td>")));
        postAs("adm", "/users/new.user", "role", "TEACHER", "familyName", "新人", "givenName", "教員",
                "familyNameKana", "か".repeat(101))
                .andExpect(flash().attribute("message", "フリガナは、それぞれ 100 文字までです。"));

        // ID サービスのアカウント：Google は照合の値（メールアドレス）、学認はアカウント ID
        postAs("adm", "/users/new.user/identities", "idpCode", "GOOGLE", "value", "new@example.jp")
                .andExpect(flash().attribute("message", "Google のアカウントを登録しました。"));
        postAs("adm", "/users/new.user/identities", "idpCode", "GAKUNIN", "value", "subject-123")
                .andExpect(flash().attribute("message", "学認 のアカウントを登録しました。"));
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE user_id = 'new.user'"
                + " AND ((idp_code = 'GOOGLE' AND match_value = 'new@example.jp' AND idp_subject IS NULL)"
                + " OR (idp_code = 'GAKUNIN' AND idp_subject = 'subject-123' AND match_value IS NULL))")).isEqualTo(2);
        // 同じメールアドレスを別の人には登録できない
        postAs("adm", "/users/tch2/identities", "idpCode", "GOOGLE", "value", "NEW@example.jp")
                .andExpect(flash().attribute("message",
                        "Google のアカウントは、このユーザーに登録済みか、同じ値を別のユーザーが使っています。"));
        postAs("adm", "/users/new.user/identities/selected/delete", "idpCodes", "GAKUNIN")
                .andExpect(flash().attribute("message",
                        "1 件の ID サービスのアカウントの登録を削除しました。そのアカウントではログインできなくなります。"));
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE user_id = 'new.user'")).isEqualTo(1);

        // 削除（ID サービスのアカウントもいっしょに消える）
        postAs("adm", "/users/new.user/delete").andExpect(redirectedUrl("/users"));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'new.user'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE user_id = 'new.user'")).isZero();
    }

    @Test
    void userIsRegisteredInTwoPages() throws Exception {
        // 1 ページ目はユーザーの情報だけ。ID サービスのアカウントの欄は出さない
        getAs("adm", "/users/new").andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"userId\"")))
                .andExpect(content().string(not(containsString("name=\"idp_GOOGLE\""))))
                .andExpect(content().string(containsString("次へ →")));
        // 「次へ」で 2 ページ目に、ID サービスごとの欄を出す。メールアドレスで照合する Google には、1 ページ目のメールアドレスを入れておく。
        // DB にはまだ書き込まない
        postAs("adm", "/users/new", "userId", "new.user", "role", "STAFF", "familyName", "新人", "givenName", "職員",
                "email", "new@example.jp")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"idp_GOOGLE\" value=\"new@example.jp\"")))
                .andExpect(content().string(containsString("name=\"idp_GAKUNIN\" value=\"\"")))
                // 手順は「1. 基本情報」「2. 認証情報」。欄のラベルは ID サービスの名前と照合の項目（t_tenant_idps の値）から作る
                .andExpect(content().string(containsString("2. 認証情報")))
                .andExpect(content().string(containsString("証明情報（IdP: Google / Claim Type: email）")))
                .andExpect(content().string(containsString("証明情報（IdP: 学認 / Subject）")))
                .andExpect(content().string(containsString("type=\"hidden\" name=\"role\" value=\"STAFF\"")));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'new.user'")).isZero();

        // 1 ページ目の項目が正しくなければ、2 ページ目に進ませない。すでにあるユーザー ID（大文字・小文字だけが違うものも）も
        postAs("adm", "/users/new", "userId", "ADM", "role", "STAFF", "familyName", "新人", "givenName", "職員")
                .andExpect(content().string(containsString("ユーザー ID ADM はすでに登録されています。")))
                .andExpect(content().string(not(containsString("name=\"idp_GOOGLE\""))));
        postAs("adm", "/users/new", "userId", "x1", "role", "BOSS", "familyName", "新人", "givenName", "職員")
                .andExpect(content().string(containsString("役割を選んでください")));
        // "new"・"upload" は詳細の画面の URL とぶつかるので使えない。全角の英数字・記号は半角にしてから確かめる。入力欄に pattern は付けない
        postAs("adm", "/users/new", "userId", "upload", "role", "STAFF", "familyName", "新人", "givenName", "職員")
                .andExpect(content().string(containsString("ユーザー ID「upload」は、画面の URL に使うため使えません（new・upload）。")));
        // 先頭は半角英数字だけ
        for (String id : new String[] { "-user", ".user", "_user" }) {
            postAs("adm", "/users/new", "userId", id, "role", "STAFF", "familyName", "新人", "givenName", "職員")
                    .andExpect(content().string(containsString(
                            "ユーザー ID「" + id + "」は、先頭を半角英数字にしてください（記号では始められません）。")));
        }
        getAs("adm", "/users/new").andExpect(content().string(not(containsString("pattern="))));
        postAs("adm", "/users/new", "userId", "ｗｉｄｅ．ｕｓｅｒ", "role", "STAFF", "familyName", "新人", "givenName", "職員")
                .andExpect(content().string(containsString("type=\"hidden\" name=\"userId\" value=\"wide.user\"")));

        // 「← 戻る」で、2 ページ目のアカウントを残して 1 ページ目に戻る。もう一度「次へ」で、変えたアカウントのまま 2 ページ目を出す
        postAs("adm", "/users/new/back", "userId", "new.user", "role", "STAFF", "familyName", "新人", "givenName", "職員",
                "email", "new@example.jp", "idp_GOOGLE", "other@example.jp", "idp_GAKUNIN", "")
                .andExpect(content().string(containsString("次へ →")))
                .andExpect(content().string(containsString("type=\"hidden\" name=\"idp_GOOGLE\" value=\"other@example.jp\"")));
        postAs("adm", "/users/new", "userId", "new.user", "role", "STAFF", "familyName", "新人", "givenName", "職員",
                "email", "new@example.jp", "idp_GOOGLE", "other@example.jp", "idp_GAKUNIN", "")
                .andExpect(content().string(containsString("name=\"idp_GOOGLE\" value=\"other@example.jp\"")));

        // 2 ページ目の「登録」で、ユーザーと ID サービスのアカウントをいっしょに登録する
        postAs("adm", "/users", "userId", "new.user", "role", "STAFF", "familyName", "新人", "givenName", "職員",
                "email", "new@example.jp", "idp_GOOGLE", " new@example.jp ", "idp_GAKUNIN", "subject-123")
                .andExpect(redirectedUrl("/users/new.user"))
                .andExpect(flash().attribute("message", "new.user を登録しました。"));
        assertThat(role("new.user")).isEqualTo("STAFF");
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE user_id = 'new.user'"
                + " AND ((idp_code = 'GOOGLE' AND match_value = 'new@example.jp' AND idp_subject IS NULL)"
                + " OR (idp_code = 'GAKUNIN' AND idp_subject = 'subject-123' AND match_value IS NULL))")).isEqualTo(2);

        // アカウントを入れなければ、ユーザーだけを登録する（ログインできないことを知らせる）
        postAs("adm", "/users", "userId", "new.user2", "role", "TEACHER", "familyName", "新人", "givenName", "教員",
                "idp_GOOGLE", "", "idp_GAKUNIN", "")
                .andExpect(redirectedUrl("/users/new.user2"))
                .andExpect(flash().attribute("message",
                        "new.user2 を登録しました。ログインできるようにするには、ID サービスのアカウントを登録してください。"));
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE user_id = 'new.user2'")).isZero();

        // ほかのユーザーが使っているアカウントなら、ユーザーも登録しない（2 ページ目に戻す）
        postAs("adm", "/users", "userId", "new.user3", "role", "TEACHER", "familyName", "新人", "givenName", "教員",
                "idp_GOOGLE", "x@example.jp", "idp_GAKUNIN", "subject-123")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("学認 のアカウントは、同じ値をほかのユーザーが使っています。")))
                .andExpect(content().string(containsString("name=\"idp_GAKUNIN\" value=\"subject-123\"")));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'new.user3'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE user_id = 'new.user3'")).isZero();

        // 2 ページ目の hidden の値を書き換えて送っても、もう一度チェックして 1 ページ目に戻す
        postAs("adm", "/users", "userId", "bad id", "role", "STAFF", "familyName", "新人", "givenName", "職員",
                "idp_GOOGLE", "bad@example.jp")
                .andExpect(content().string(containsString("ユーザー ID は半角英数字")))
                .andExpect(content().string(containsString("次へ →")));
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE match_value = 'bad@example.jp'")).isZero();
    }

    @Test
    void adminCannotLockThemselvesOut() throws Exception {
        postAs("adm", "/users/adm", "role", "TEACHER", "familyName", "管理", "givenName", "太郎")
                .andExpect(flash().attribute("message", "自分自身の役割は変えられません。"));
        assertThat(role("adm")).isEqualTo("ADMIN");
        postAs("adm", "/users/adm/delete").andExpect(flash().attribute("message", "自分自身は削除できません。"));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'adm'")).isEqualTo(1);

        // ユーザー ID の大文字・小文字が違っても自分自身とみなす
        postAs("adm", "/users/ADM", "role", "TEACHER", "familyName", "管理", "givenName", "太郎")
                .andExpect(flash().attribute("message", "自分自身の役割は変えられません。"));
        assertThat(role("adm")).isEqualTo("ADMIN");
        postAs("adm", "/users/ADM/delete").andExpect(flash().attribute("message", "自分自身は削除できません。"));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'adm'")).isEqualTo(1);

        // DB が同じとみなす別の書き方（末尾の空白・全角・アクセント付き）でも自分自身とみなす
        for (String id : new String[] { "adm ", "ａｄｍ", "ádm" }) {
            postAs("adm", "/users/" + id + "/delete")
                    .andExpect(flash().attribute("message", "自分自身は削除できません。"));
            assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'adm'")).isEqualTo(1);
        }
    }

    @Test
    void instructorIsNotRemoved() throws Exception {
        postAs("adm", "/users/tch/delete").andExpect(redirectedUrl("/users/tch"));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'tch'")).isEqualTo(1);
    }

    @Test
    void onlyAdminManagesUsers() throws Exception {
        for (String userId : new String[] { "stf", "tch" }) {
            getAs(userId, "/users").andExpect(status().isForbidden());
            getAs(userId, "/users/adm").andExpect(status().isForbidden());
            postAs(userId, "/users", "userId", "x1", "role", "ADMIN", "familyName", "a", "givenName", "b")
                    .andExpect(status().isForbidden());
            postAs(userId, "/users/new", "userId", "x1", "role", "ADMIN", "familyName", "a", "givenName", "b")
                    .andExpect(status().isForbidden());
            postAs(userId, "/users/new/back", "userId", "x1").andExpect(status().isForbidden());
            postAs(userId, "/users/" + userId, "role", "ADMIN", "familyName", "a", "givenName", "b")
                    .andExpect(status().isForbidden());
            getAs(userId, "/lectures").andExpect(content().string(not(containsString("href=\"/users\""))));
        }
        assertThat(role("stf")).isEqualTo("STAFF");
        assertThat(role("tch")).isEqualTo("TEACHER");
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'x1'")).isZero();
    }

    @Test
    void otherTenantUserIsNotFound() throws Exception {
        getAs("adm", "/users/oadm").andExpect(status().isNotFound());
        postAs("adm", "/users/oadm", "role", "TEACHER", "familyName", "a", "givenName", "b")
                .andExpect(status().isNotFound());
        postAs("adm", "/users/oadm/delete").andExpect(status().isNotFound());
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'oadm' AND role_code = 'ADMIN'")).isEqualTo(1);
    }
}
