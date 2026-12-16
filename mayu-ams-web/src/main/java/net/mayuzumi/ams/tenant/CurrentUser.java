package net.mayuzumi.ams.tenant;

import java.io.Serializable;
import java.util.Optional;

import org.springframework.security.core.Authentication;

import jakarta.servlet.http.HttpServletRequest;

import net.mayuzumi.ams.web.ForbiddenException;

/**
 * ログインしているユーザー。
 *
 * <p>コントローラーのメソッドの引数に書くと、ログインしている人が渡される（{@link TenantArgumentResolver}）。
 * 立場でできることは、立場の列を直接読まず、{@link #can(Permission)}・{@link #require(Permission)} で聞く。
 *
 * <p>セッション（{@code SPRING_SESSION}）に保存するので {@link Serializable} にする。
 * 名前と立場は、リクエストのたびに DB から読み直した値を使う（{@link LoginService#reload}）。
 *
 * @param tenant      ログインしたテナント
 * @param userId      ユーザー ID（{@code t_users.user_id}）
 * @param displayName 画面に出す名前（略称。なければ姓）
 * @param email       {@code t_users} の連絡用のメールアドレス
 * @param idpCode     ログインに使った ID サービスのコード（{@code t_tenant_idps.idp_code}。開発用の local では {@link #LOCAL_IDP}）
 * @param role        立場
 */
public record CurrentUser(TenantContext tenant, String userId, String displayName, String email, String idpCode,
        Role role) implements Serializable {

    /** 開発用（local）のログインの {@code idpCode}。{@code t_tenant_idps} にはない値。 */
    public static final String LOCAL_IDP = "LOCAL";

    /**
     * リクエストのログインしている人を返す（コントローラー以外の部品用。アクセスログなど）。
     *
     * <p>コントローラーは引数で受け取る（{@link TenantArgumentResolver}）。値は、ログインの確認（{@code CurrentUserFilter}）が入れたものだけ。
     *
     * @param request 今のリクエスト
     * @return ログインしている人。ログインしていなければ空
     */
    public static Optional<CurrentUser> of(HttpServletRequest request) {
        return request.getAttribute(TenantArgumentResolver.ATTRIBUTE) instanceof CurrentUser user
                ? Optional.of(user) : Optional.empty();
    }

    /**
     * ログインが済んだときの認証の情報から、ログインしている人を返す（ログインのイベントを受ける部品用）。
     *
     * @param authentication 認証の情報
     * @return ログインしている人。このアプリのログイン（{@link LoginUser}）でなければ空
     */
    public static Optional<CurrentUser> of(Authentication authentication) {
        return authentication != null && authentication.getPrincipal() instanceof LoginUser loginUser
                ? Optional.of(loginUser.currentUser()) : Optional.empty();
    }

    /**
     * この操作ができる立場かを判定する。
     *
     * @param permission 操作
     * @return できれば {@code true}（判定は {@link Role#can(Permission)}）
     */
    public boolean can(Permission permission) {
        return role.can(permission);
    }

    /**
     * この操作ができる立場かを確かめ、できなければ 403 にする。
     *
     * @param permission 操作
     * @throws ForbiddenException できない立場のとき
     */
    public void require(Permission permission) {
        if (!can(permission)) {
            throw new ForbiddenException();
        }
    }

    /**
     * 講義を絞るユーザー ID を返す。
     *
     * <p>講義の一覧・詳細・リストの SQL に渡し、{@code null} でなければ、そのユーザーが講義担当の講義だけにする。
     *
     * @return 担当以外の講義も見られるなら {@code null}（テナントのすべて）、そうでなければ自分のユーザー ID（担当の講義だけ）
     */
    public String lectureViewerId() {
        return can(Permission.ALL_LECTURES_VIEW) ? null : userId;
    }

    /**
     * 学生を絞るユーザー ID を返す。
     *
     * <p>学生の一覧・詳細の SQL に渡し、{@code null} でなければ、そのユーザーが担当の講義の履修者だけにする。
     *
     * @return すべての学生を見られるなら {@code null}、そうでなければ自分のユーザー ID（担当の講義の履修者だけ）
     */
    public String studentViewerId() {
        return can(Permission.ALL_STUDENTS_VIEW) ? null : userId;
    }
}
