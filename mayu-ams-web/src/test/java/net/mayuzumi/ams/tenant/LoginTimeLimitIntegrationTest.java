package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import jakarta.servlet.http.Cookie;
import net.mayuzumi.ams.IntegrationTestBase;

/**
 * ログインが切れる時間：操作がなければ 30 分（SPRING_SESSION.MAX_INACTIVE_INTERVAL）、
 * 操作を続けていてもログインから 8 時間（LoginTimeLimitFilter。本番と同じセキュリティの設定で確かめる）
 */
class LoginTimeLimitIntegrationTest extends IntegrationTestBase {

    private Cookie sessionCookie;

    /** 同じセッションで GET する（返ってきた SESSION の cookie を次に付ける） */
    private ResultActions get(String url) throws Exception {
        var request = MockMvcRequestBuilders.get(url).with(TestLogin.as("NEEC", "stf"));
        if (sessionCookie != null) {
            request = request.cookie(sessionCookie);
        }
        ResultActions result = mvc.perform(request);
        Cookie cookie = result.andReturn().getResponse().getCookie("SESSION");
        if (cookie != null) {
            sessionCookie = cookie;
        }
        return result;
    }

    private static byte[] serialize(Object value) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
        }
        return bytes.toByteArray();
    }

    @Test
    void logsOutAfterIdleOrEightHours() throws Exception {
        get("/lectures").andExpect(status().isOk());
        get("/lectures").andExpect(status().isOk());

        // 操作がなければ 30 分で切れる
        assertThat(count("SELECT COUNT(*) FROM SPRING_SESSION WHERE MAX_INACTIVE_INTERVAL = 1800")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM SPRING_SESSION WHERE MAX_INACTIVE_INTERVAL <> 1800")).isZero();
        // ログインの時刻を記録している
        assertThat(count("SELECT COUNT(*) FROM SPRING_SESSION_ATTRIBUTES WHERE ATTRIBUTE_NAME = ?",
                LoginTimeLimitFilter.LOGIN_AT)).isEqualTo(1);

        // ログインの時刻を 8 時間と 1 分前にすると、次のリクエストでログイン画面へ戻し、セッションを消す
        long loginAt = System.currentTimeMillis() - Duration.ofHours(8).plusMinutes(1).toMillis();
        jdbc.sql("UPDATE SPRING_SESSION_ATTRIBUTES SET ATTRIBUTE_BYTES = ? WHERE ATTRIBUTE_NAME = ?")
                .params(serialize(loginAt), LoginTimeLimitFilter.LOGIN_AT).update();
        get("/lectures").andExpect(status().isFound()).andExpect(redirectedUrl("/login/NEEC"));
        assertThat(count("SELECT COUNT(*) FROM SPRING_SESSION")).isZero();
    }
}
