package net.mayuzumi.ams.bulk;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;

/** 上部メニュー「ファイル操作」とメニューの画面（担当の講義の出席を変えられる人〈権限レベル 1〜5〉だけ） */
class BulkMenuIntegrationTest extends IntegrationTestBase {

    @Test
    void menuIsShownToThoseWhoCanEditAttendance() throws Exception {
        for (String userId : new String[] { "adm", "stf", "mgr", "tch" }) {
            getAs(userId, "/").andExpect(status().isOk())
                    .andExpect(content().string(containsString("<a href=\"/bulk\">ファイル操作</a>")))
                    .andExpect(content().string(containsString("<a href=\"/bulk/attendances/upload\">出席の一括アップロード</a>")))
                    .andExpect(content().string(containsString("<a href=\"/bulk/attendances/download\">出席の一括ダウンロード【講義ごと】</a>")))
                    .andExpect(content().string(containsString("<a href=\"/bulk/attendances/download/students\">出席の一括ダウンロード【学生ごと】</a>")))
                    .andExpect(content().string(containsString("<span class=\"home-card-title\">ファイル操作</span>")));
            getAs(userId, "/bulk").andExpect(status().isOk())
                    .andExpect(content().string(containsString("<h1>ファイル操作</h1>")))
                    .andExpect(content().string(containsString("<h2>出席データ</h2>")))
                    .andExpect(content().string(containsString("<a href=\"/bulk/attendances/upload\">一括アップロード</a>：")))
                    .andExpect(content().string(containsString("<a href=\"/bulk/attendances/download\">一括ダウンロード【講義ごと】</a>：")))
                    .andExpect(content().string(containsString("<a href=\"/bulk/attendances/download/students\">一括ダウンロード【学生ごと】</a>：")));
        }
    }

    @Test
    void readOnlyLevelSeesNoMenuAndIsForbidden() throws Exception {
        // 権限レベル 6（担当の講義を見るだけ）は、出席を変えられる講義がないので、メニューを出さず 403
        jdbc.sql("""
                INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, assignable_as_instructor, display_order)
                VALUES ('NEEC', 'READER', '参照だけの教員', 6, TRUE, 6)
                """).update();
        jdbc.sql("INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name)"
                + " VALUES ('NEEC', 'rd', 'READER', '参照', '六郎')").update();
        getAs("rd", "/").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("ファイル操作"))));
        getAs("rd", "/bulk").andExpect(status().isForbidden());
    }
}
