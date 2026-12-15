package net.mayuzumi.ams.bulk;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;

/**
 * 上部メニュー「ファイル操作」のメニューの画面（{@code GET /bulk}）。
 *
 * <p>担当の講義の出席を変えられない人（権限レベル 6）には、メニューを出さず、開くと 403。
 */
@Controller
@RequestMapping("/bulk")
class BulkController {

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     */
    BulkController() {
    }

    /**
     * ファイル操作のメニューの画面を出す（{@code GET /bulk}）。
     *
     * @param user ログインしている人
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @GetMapping
    String index(CurrentUser user) {
        user.require(Permission.OWN_LECTURES_EDIT);
        return "bulk/index";
    }
}
