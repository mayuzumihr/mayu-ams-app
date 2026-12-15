package net.mayuzumi.ams.tenant;

import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import jakarta.servlet.http.HttpServletRequest;

/**
 * すべての画面のモデルに、ログインしている人を {@code currentUser} の名前で入れる。
 *
 * <p>ヘッダー（名前・立場・メニュー）の表示に使う。メニューは {@code currentUser.can('USERS_MANAGE')} などで出し分ける。
 */
@ControllerAdvice
class CurrentUserAdvice {

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     */
    CurrentUserAdvice() {
    }

    /**
     * 画面のモデルに入れる、ログインしている人を返す。
     *
     * @param request 今のリクエスト
     * @return ログインしている人。ログインしていない画面（「利用できません」画面など）では {@code null}
     */
    @ModelAttribute("currentUser")
    CurrentUser currentUser(HttpServletRequest request) {
        return request.getAttribute(TenantArgumentResolver.ATTRIBUTE) instanceof CurrentUser user ? user : null;
    }
}
