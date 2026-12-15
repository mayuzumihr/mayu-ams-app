package net.mayuzumi.ams.tenant;

import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;

/**
 * ログインしている人のテナント。
 *
 * <p>テナントはログインからだけ決まり、画面の入力からは決めない。そのため、ログインの処理（開発中は local の設定）から、
 * このパッケージの中でだけ作る（コンストラクターは package-private）。
 * リポジトリのメソッドは、必ずこれを引数で受け取り、{@link TenantJdbc#sql(TenantContext, String)} に渡す。
 *
 * <p>セッション（{@code SPRING_SESSION}）に保存するので {@link Serializable} にする。
 */
public final class TenantContext implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** テナントコード（{@code t_tenants.tenant_code}）。セッションに保存する値。 */
    private final String tenantCode;

    /**
     * テナントを作る（ログインの処理からだけ呼ぶ）。
     *
     * @param tenantCode テナントコード（{@code t_tenants.tenant_code}）
     * @throws NullPointerException {@code tenantCode} が {@code null} のとき
     */
    TenantContext(String tenantCode) {
        this.tenantCode = Objects.requireNonNull(tenantCode, "tenantCode");
    }

    /**
     * テナントコードを返す。
     *
     * @return テナントコード（SQL の {@code :tenant} に入る値）
     */
    public String tenantCode() {
        return tenantCode;
    }

    /**
     * ログなどに出す形の文字を返す。
     *
     * @return 「TenantContext[テナントコード]」の形の文字
     */
    @Override
    public String toString() {
        return "TenantContext[" + tenantCode + "]";
    }
}
