package net.mayuzumi.ams.home;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * ログインが続いているかを画面が問い合わせる URL（{@code GET /session}）。
 *
 * <p>同じブラウザーのほかの画面でログアウトしたときと、タブに戻ってきたときに、{@code session-watch.js} が問い合わせる。
 * ログインしていれば 204（中身なし）を返す。ログインが切れていれば、ほかの URL と同じく Spring Security がログイン画面へ移すので、
 * 画面はそれを見てログイン画面に移る（ログアウトしたあとに、ほかの画面に学生の情報などを残さないため。2026-12-10。利用者の指示）。
 * DB は読まない（ログインしている人は、ほかのリクエストと同じくフィルターが読み直す）。
 */
@Controller
class SessionCheckController {

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     */
    SessionCheckController() {
    }

    /**
     * ログインが続いていることを返す。
     *
     * @return 204（中身なし）
     */
    @GetMapping("/session")
    ResponseEntity<Void> check() {
        return ResponseEntity.noContent().build();
    }
}
