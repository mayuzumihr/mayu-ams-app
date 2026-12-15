package net.mayuzumi.ams.home;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.StaleFormAccessDeniedHandler;
import net.mayuzumi.ams.tenant.TenantContext;

/**
 * トップ画面（{@code /}）。ログインしたあとに最初に開く画面で、メニューの入口のカードと、ログインしているアカウントを出す。
 *
 * <p>カードは上部のメニューと同じもので、できる操作（{@code Permission}）で出すかを決める（テンプレート {@code index.html}）。
 * ここでは、テナント名とログインに使った ID サービスの名前を読む。
 *
 * <p>古くなった画面から送ったフォームを戻したとき（{@link StaleFormAccessDeniedHandler}）は、
 * {@code ?stale=1} なら赤字「画面が古くなっていたため…」を、{@code ?stale=logout}（ログアウトのフォーム）なら、赤字の代わりに
 * ログアウトのダイアログ「ログアウトはまだ完了していません」を出す。
 */
@Controller
class HomeController {

    private final TenantNameRepository tenantNames;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param tenantNames テナント名と ID サービスの名前を読むリポジトリ
     */
    HomeController(TenantNameRepository tenantNames) {
        this.tenantNames = tenantNames;
    }

    /**
     * トップ画面を出す。
     *
     * <p>ログインしている人（{@code currentUser}）は、{@code CurrentUserAdvice} がモデルに入れる。
     *
     * @param tenant ログインしている人のテナント
     * @param user   ログインしている人
     * @param stale  古くなった画面から送ったフォームを戻したときの印（{@code ?stale=1}、ログアウトのフォームなら {@code ?stale=logout}。
     *               なければ {@code null}）
     * @param model  画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     */
    @GetMapping("/")
    String index(TenantContext tenant, CurrentUser user,
            @RequestParam(name = StaleFormAccessDeniedHandler.STALE_PARAM, required = false) String stale, Model model) {
        model.addAttribute("tenantName", tenantNames.findName(tenant));
        // 古くなった画面から送ったフォームを戻したとき（StaleFormAccessDeniedHandler）：ログアウトのフォームならログアウトのダイアログ、
        // ほかのフォームなら「画面が古くなっていたため…」を出す（ログアウトのときは、この赤字は出さない）
        boolean staleLogout = StaleFormAccessDeniedHandler.STALE_LOGOUT.equals(stale);
        model.addAttribute("staleLogout", staleLogout);
        model.addAttribute("stale", stale != null && !staleLogout);
        // ログインに使った ID サービスは名前（idp_name）で出す。表にないもの（開発用の LOCAL）はコードのまま
        model.addAttribute("idpName", tenantNames.findIdpName(tenant, user.idpCode()).orElse(user.idpCode()));
        return "index";
    }
}
